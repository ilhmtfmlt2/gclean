package dev.gclean.module.hooks;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import dev.gclean.module.Constants;
import dev.gclean.module.GcleanLog;
import dev.gclean.module.PerfStats;
import dev.gclean.module.HookPrefs;

/**
 * 配置对象改写器。
 *
 * <p>不认类名、不认包名，只按「字段名」识别目标：
 * <ul>
 *   <li>{@code shortVideoAdEnable} / {@code landscapeInsertAdEnable} /
 *       {@code enableMultiSeriesFlowAd} 置 false；</li>
 *   <li>{@code adAvailableConfig} 这张「广告位 → 是否可用」表里，把短剧中插位置改成 disabled。</li>
 * </ul>
 *
 * <p><b>性能约定</b>（真机上 "刚进去卡" 的整改点）：
 * <ol>
 *   <li>先用 {@link #interesting(Class)} 做一次按类缓存的廉价预判，绝大多数业务 JSON
 *       （信息流、评论、下载列表…）在这里就直接返回，不产生任何反射；</li>
 *   <li>只有配置包内的类才反射字段，普通业务对象只当作容器下钻（Map/Collection/数组）；</li>
 *   <li>节点预算 2000、深度 8，避免被巨型对象图拖死；</li>
 *   <li>所有缓存用 {@link ConcurrentHashMap} —— Gson 解析是多线程的，旧版用 WeakHashMap
 *       并发读写可能损坏结构，属于明确的 bug。</li>
 * </ol>
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class AdConfigRewriter {

    private static final int MAX_NODES = 2000;
    private static final int MAX_DEPTH = 8;

    /**
     * 配置模型所在的包前缀（宿主这两处包名是语义化的、不打混淆）。
     *
     * <p>只保留真正命中过的两个包：早期版本曾把 {@code com.dragon.read.ad.} 也放进来，
     * 结果信息流里每条广告请求/响应模型都要被深遍历一次（实测 8 秒内 1115 次），
     * 纯属浪费。不在名单里的类仍有一次浅层字段名兜底，不会漏。
     */
    private static final String[] CONFIG_PKG_PREFIX = {
            "com.dragon.read.base.ssconfig.",
            "com.bytedance.tomato.onestop.config.",
    };

    /** 用于识别"这是不是一个可能包着广告配置的容器类"的字段名。 */
    private static final String[] CONTAINER_FIELDS = {
            "adSdkConfig",
            "commonAdConfig",
            "shortSeriesAdConfig",
            "shortSeriesLandscapeInsertAdConfig",
            "seriesAdConfig",
            Constants.FIELD_AD_AVAILABLE_CONFIG,
    };

    private final ConcurrentHashMap<Class<?>, Boolean> mInteresting = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Class<?>, Field[]> mFields = new ConcurrentHashMap<>();
    private final Set<Class<?>> mLogged = ConcurrentHashMap.newKeySet();

    /**
     * 原地改写对象图。
     *
     * @return 本次改写的字段/条目数
     */
    public int rewrite(Object root) {
        if (root == null) {
            return 0;
        }
        long start = System.nanoTime();
        int hits = 0;
        boolean walked = false;
        try {
            if (interesting(root.getClass())) {
                walked = true;
                hits = walk(root);
            }
            return hits;
        } catch (Throwable t) {
            return hits;
        } finally {
            long cost = System.nanoTime() - start;
            PerfStats.recordRewrite(cost, hits, walked);
            // 慢路径埋点：只在真的拖了 5ms 以上时打一行，用来定位偶发卡顿
            if (cost > 5_000_000L) {
                GcleanLog.w("慢改写 " + (cost / 1_000_000) + "ms class=" + root.getClass().getName()
                        + " hits=" + hits);
            }
        }
    }

    private int walk(Object root) {
        int hits = 0;
        IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
        ArrayDeque<Node> queue = new ArrayDeque<>();
        queue.add(new Node(root, 0));
        seen.put(root, Boolean.TRUE);

        int visited = 0;
        while (!queue.isEmpty() && visited < MAX_NODES) {
            Node node = queue.poll();
            visited++;
            Object obj = node.value;

            if (drainContainer(obj, node.depth, queue, seen)) {
                continue;
            }
            if (!interesting(obj.getClass())) {
                continue;
            }

            for (Field field : fieldsOf(obj.getClass())) {
                String name = field.getName();
                try {
                    if (isTargetBoolean(name)) {
                        // 细粒度：每个字段一个开关，key 为 ad.<字段名>
                        if (HookPrefs.isOn("ad." + name) && flipBoolean(obj, field)) {
                            hits++;
                            logOnce(obj.getClass(), name);
                        }
                        continue;
                    }
                    if (Constants.FIELD_AD_AVAILABLE_CONFIG.equals(name)) {
                        int n = patchAvailabilityMap(field, obj);
                        if (n > 0) {
                            hits += n;
                            GcleanLog.d("配置改写: " + obj.getClass().getSimpleName()
                                    + ".adAvailableConfig 关闭 " + n + " 个广告位");
                        }
                        continue;
                    }
                    if (node.depth < MAX_DEPTH) {
                        field.setAccessible(true);
                        Object child = field.get(obj);
                        if (shouldEnqueue(child)) {
                            push(child, node.depth + 1, queue, seen);
                        }
                    }
                } catch (Throwable ignored) {
                    // 单个字段读写失败不影响其它字段
                }
            }
        }
        return hits;
    }

    /** Map / Collection / 数组只下钻，不反射。返回 true 表示已处理。 */
    private boolean drainContainer(Object obj, int depth, ArrayDeque<Node> queue,
                                   IdentityHashMap<Object, Boolean> seen) {
        if (obj instanceof Map) {
            for (Object v : ((Map<?, ?>) obj).values()) {
                push(v, depth + 1, queue, seen);
            }
            return true;
        }
        if (obj instanceof Collection) {
            for (Object v : (Collection<?>) obj) {
                push(v, depth + 1, queue, seen);
            }
            return true;
        }
        Class<?> c = obj.getClass();
        if (c.isArray()) {
            if (!c.getComponentType().isPrimitive()) {
                for (Object v : (Object[]) obj) {
                    push(v, depth + 1, queue, seen);
                }
            }
            return true;
        }
        return false;
    }

    private void push(Object value, int depth, ArrayDeque<Node> queue,
                      IdentityHashMap<Object, Boolean> seen) {
        if (value == null || depth > MAX_DEPTH || seen.put(value, Boolean.TRUE) != null) {
            return;
        }
        queue.add(new Node(value, depth));
    }

    private boolean shouldEnqueue(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Map || value instanceof Collection || value.getClass().isArray()) {
            return true;
        }
        return interesting(value.getClass());
    }

    /**
     * 廉价预判：这个类的对象里"有可能"藏着广告配置吗？
     * 结果按类缓存，正常情况下每个类只算一次。
     */
    private boolean interesting(Class<?> clazz) {
        Boolean cached = mInteresting.get(clazz);
        if (cached != null) {
            return cached;
        }
        // 只认「类上直接挂着目标字段 / 容器字段」，结果按类缓存，每个类只算一次。
        // 早期版本按包前缀放行（com.dragon.read.ad.*），导致 LibraAdConfig 这类
        // 与广告位无关的大配置也被深遍历（实测单次 6~10ms），这里一并收紧。
        boolean hit = false;
        for (Field field : fieldsOf(clazz)) {
            if (isTargetBoolean(field.getName()) || isContainerField(field.getName())) {
                hit = true;
                break;
            }
        }
        mInteresting.put(clazz, hit);
        return hit;
    }

    /** 合并继承链上的非静态字段，按类缓存，避免每次都 getDeclaredFields()。 */
    private Field[] fieldsOf(Class<?> clazz) {
        Field[] cached = mFields.get(clazz);
        if (cached != null) {
            return cached;
        }
        List<Field> list = new ArrayList<>();
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                for (Field f : c.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers())) {
                        continue;
                    }
                    list.add(f);
                }
            } catch (Throwable ignored) {
                // 某些类 getDeclaredFields 会抛，跳过这一层
            }
        }
        Field[] arr = list.toArray(new Field[0]);
        mFields.put(clazz, arr);
        return arr;
    }

    private static boolean isContainerField(String name) {
        for (String f : CONTAINER_FIELDS) {
            if (f.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isTargetBoolean(String name) {
        for (String f : Constants.FALSE_BOOLEAN_FIELDS) {
            if (f.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean flipBoolean(Object target, Field field) {
        Class<?> type = field.getType();
        if (type != boolean.class && type != Boolean.class) {
            return false;
        }
        try {
            field.setAccessible(true);
            if (!field.getBoolean(target)) {
                return false; // 本来就是关的，不算改动
            }
            field.setBoolean(target, false);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 把 Map&lt;position, AdAvailableConfig&gt; 里我们关心的位置置为不可用。
     *
     * <p>宿主该 Map 的 value 是 {@code final boolean isEnabled}，改不了字段，
     * 所以用同一个类新建一个 disabled 实例替换；构造不出来就删掉这个键
     * （{@code checkAdAvailable} 对缺失位置同样返回 false）。
     */
    private static int patchAvailabilityMap(Field field, Object owner) {
        Object raw;
        try {
            field.setAccessible(true);
            raw = field.get(owner);
        } catch (Throwable t) {
            return 0;
        }
        if (!(raw instanceof Map)) {
            return 0;
        }
        @SuppressWarnings("unchecked")
        Map<Object, Object> map = (Map<Object, Object>) raw;
        int patched = 0;
        for (String position : Constants.PASSIVE_POSITIONS) {
            if (!Constants.shouldBlock(position)) {
                continue; // 该类开关关着时不动宿主的配置
            }
            Object entry;
            try {
                entry = map.get(position);
            } catch (Throwable t) {
                continue;
            }
            if (entry == null) {
                continue; // 宿主本来就没给这个位置配广告
            }
            if (!isEnabled(entry)) {
                continue; // 已经是关的，避免重复替换
            }
            Object disabled = newDisabled(entry);
            try {
                if (disabled != null) {
                    map.put(position, disabled);
                } else {
                    map.remove(position);
                }
                patched++;
            } catch (Throwable t) {
                // 不可变 Map：退化成位置层拦截
            }
        }
        return patched;
    }

    private static boolean isEnabled(Object entry) {
        try {
            Field f = findField(entry.getClass(), Constants.FIELD_IS_ENABLED);
            if (f == null) {
                return true; // 找不到就当作可用，强制替换
            }
            f.setAccessible(true);
            return f.getBoolean(entry);
        } catch (Throwable t) {
            return true;
        }
    }

    private static Field findField(Class<?> clazz, String name) {
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // 继续往上找
            }
        }
        return null;
    }

    private static Object newDisabled(Object entry) {
        Class<?> clazz = entry.getClass();
        Object sources = null;
        try {
            Field f = findField(clazz, "availableSources");
            if (f != null) {
                f.setAccessible(true);
                sources = f.get(entry);
            }
        } catch (Throwable ignored) {
            // sources 允许为 null
        }

        for (Constructor<?> ctor : clazz.getDeclaredConstructors()) {
            Class<?>[] p = ctor.getParameterTypes();
            if (p.length < 1 || (p[0] != boolean.class && p[0] != Boolean.class)) {
                continue;
            }
            try {
                ctor.setAccessible(true);
                Object[] args = new Object[p.length];
                args[0] = Boolean.FALSE;
                for (int i = 1; i < p.length; i++) {
                    if (p[i] == List.class && sources instanceof List) {
                        args[i] = sources;
                    } else if (!p[i].isPrimitive()) {
                        args[i] = null;
                    } else if (p[i] == int.class) {
                        args[i] = 0;
                    } else if (p[i] == long.class) {
                        args[i] = 0L;
                    } else {
                        args[i] = false;
                    }
                }
                return ctor.newInstance(args);
            } catch (Throwable ignored) {
                // 换下一个构造器
            }
        }
        return null;
    }

    private void logOnce(Class<?> clazz, String fieldName) {
        if (mLogged.add(clazz)) {
            GcleanLog.d("配置改写: " + clazz.getName() + "." + fieldName + " -> false");
        }
    }

    private static final class Node {
        final Object value;
        final int depth;

        Node(Object value, int depth) {
            this.value = value;
            this.depth = depth;
        }
    }
}
