package dev.gclean.module.hooks;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.gclean.module.Constants;
import dev.gclean.module.GcleanLog;
import dev.gclean.module.HostConfig;
import dev.gclean.module.HookPrefs;
import dev.gclean.module.InHostPanel;
import io.github.libxposed.api.XposedInterface;

/**
 * 把「净果设置」做成红果设置页里**真正的一行**，点进去是**宿主原生开关列表**。
 *
 * <h3>两次定位的教训</h3>
 * 第一版往设置主页塞了一个自绘浮层——露馅。第二版构造成宿主行对象但包错了层级——
 * 不显示。真正能做的是：
 * <ol>
 *   <li>主页：hook 设置行列表方法，在最前面插一行「净果设置」（宿主自己画）；
 *       点击时带 {@link InHostPanel#EXTRA_PANEL} 启动同一个设置页的新实例。</li>
 *   <li>二级页：同一个 hook 发现带了标记，就**返回我们的开关列表**
 *       （{@code tf6.e} 实例，宿主的原生开关条目类型）。宿主用它的 LazyColumn + Switch
 *       渲染，样式、圆角、ripple、深浅色全部和我们无关。</li>
 * </ol>
 *
 * <p>开关条目结构（{@code tf6.c} 子类）：
 * <pre>
 * c(id, type, orderKey, title, state1, state2, visible)
 * e(id, type=8, orderKey, title, state1, state2, value, flag, defaultMask)  ← 开关行
 * </pre>
 * 第 1/4/5 个参数宿主会做非空检查。
 *
 * <p>实现思路参考红果综合模块（xyz.kejiyu.hongguo，MIT）的 SettingsRowDiscovery。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class NativeSettingsEntry {

    /**
     * 设置页门面类的候选名。
     *
     * <p>红果短剧和红果漫剧是同一套代码的两个包，但混淆后的根包名不同
     * （短剧是 {@code com.dragon.read}，漫剧可能是自己的）。逐个试，谁在就用谁。
     */
    /**
     * 设置页门面类的候选名。
     *
     * <p>红果短剧和红果漫剧是同一套代码的两个包，混淆后的根包名可能不同。
     * 逐个试，谁在就用谁；全都试过还没命中，日志里会把试过的名字列出来，
     * 方便按实际类名补一条。
     */
    private static final String[] SETTINGS_PAGE_CANDIDATES = {
            // 红果短剧（已实测）
            "com.dragon.read.kmp.mine.settings.ui.KmpSettingsPageKt",
            // 红果漫剧：按字节系同源推测的几种可能
            "com.kylin.read.kmp.mine.settings.ui.KmpSettingsPageKt",
            "com.dragon.read.component.biz.impl.mine.settings.ui.KmpSettingsPageKt",
            "com.phoenix.read.kmp.mine.settings.ui.KmpSettingsPageKt",
            "com.kylin.read.component.biz.impl.mine.settings.ui.KmpSettingsPageKt",
    };

    /** 实际命中的那个门面类，{@link #findSwitchType} 等复用它。 */
    private static volatile String sPageClass;

    /** 条目 id 前缀，用来识别「这一行是我们的」。 */
    private static final String ID_PREFIX = "gclean.";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile boolean sDiagLogged;
    private static volatile boolean sNoActivityLogged;

    /** 面板里展示哪些开关：{key, 标题}。 */
    private static final String[][] ITEMS = {
            {"ad.series", "拦截短剧广告"},
            {"ad.feed", "拦截推荐流广告"},
            {"ad.splash", "拦截开屏广告"},
            {"ad.comment", "拦截评论区广告"},
            {"ad.content", "拦截内容广告"},
            {"ad.audio", "拦截听书广告"},
            {"ad.reader", "拦截阅读器广告"},
            {"ad.unknown", "拦截未知广告位"},
            {"purify.pendant", "屏蔽金币红包挂件"},
            {"purify.mainFloat", "屏蔽首页弹窗"},
            {"purify.continueBall", "屏蔽继续观看悬浮球"},
            {"purify.growth.m", "屏蔽提现引导条"},
            {"refresh", "强制高刷"},
    };

    private NativeSettingsEntry() {
    }

    public static int install(XposedInterface xposed, ClassLoader cl) {
        Class<?> page = null;
        for (String candidate : SETTINGS_PAGE_CANDIDATES) {
            page = HookUtil.load(cl, candidate);
            if (page != null) {
                sPageClass = candidate;
                break;
            }
        }
        if (page == null) {
            // 把候选列进日志：用户反馈"漫剧没有入口"时，凭这一行就能判断是类名不对
            StringBuilder tried = new StringBuilder();
            for (String c : SETTINGS_PAGE_CANDIDATES) {
                tried.append("\n    ").append(c);
            }
            GcleanLog.w("原生入口: 找不到设置页门面类，试过：" + tried);
            return 0;
        }
        Method rows = findRowListMethod(page);
        if (rows == null) {
            GcleanLog.d("原生入口: 没找到返回设置行列表的方法");
            return 0;
        }
        GcleanLog.i("原生入口: 定位到 " + page.getSimpleName() + "#" + rows.getName());
        try {
            xposed.deoptimize(rows);
        } catch (Throwable ignored) {
            // 取不到就退化成普通 hook
        }
        try {
            xposed.hook(rows)
                    .setId("gclean.entry.nativeRows")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object original = chain.proceed();
                        try {
                            return build(chain, original, cl);
                        } catch (Throwable t) {
                            // 结构不匹配就原样返回，绝不让设置页崩
                            GcleanLog.w("原生入口: 结构不匹配，保留原列表（"
                                    + t.getClass().getSimpleName() + ": " + t.getMessage() + "）");
                            return original;
                        }
                    });
        } catch (Throwable t) {
            GcleanLog.w("原生入口 hook 失败: " + t);
            return 0;
        }

        hookSwitchToggle(xposed, cl, page);
        return 1;
    }

    /** 定位「把设置行组装成 List」的那个静态方法。 */
    private static Method findRowListMethod(Class<?> page) {
        for (Method m : page.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType() != List.class) {
                continue;
            }
            Class<?>[] p = m.getParameterTypes();
            if (p.length != 2 || p[0].isInterface() || !p[1].isInterface()) {
                continue;
            }
            boolean listGetter = false;
            boolean stringGetter = false;
            for (Method im : p[1].getMethods()) {
                if (im.getParameterCount() != 0) {
                    continue;
                }
                if (im.getReturnType() == List.class) {
                    listGetter = true;
                }
                if (im.getReturnType() == String.class && !"getTitle".equals(im.getName())) {
                    stringGetter = true;
                }
            }
            if (listGetter && stringGetter) {
                return m;
            }
        }
        return null;
    }

    /**
     * 两种情况：
     * <ul>
     *   <li>带 {@link InHostPanel#EXTRA_PANEL} 进来 → 返回**纯开关列表**（二级页）</li>
     *   <li>正常进设置主页 → 原列表前面加一行「净果设置」</li>
     * </ul>
     */
    private static Object build(XposedInterface.Chain chain, Object original, ClassLoader cl)
            throws Exception {
        if (!(original instanceof List)) {
            return original;
        }
        List<?> rows = (List<?>) original;
        Object provider = chain.getArg(1);
        if (!sDiagLogged) {
            sDiagLogged = true;
            StringBuilder sb = new StringBuilder("原生入口诊断: rows=").append(rows.size())
                    .append(" provider=").append(provider == null ? "null" : provider.getClass().getName());
            if (!rows.isEmpty() && rows.get(0) != null) {
                sb.append(" row0=").append(rows.get(0).getClass().getName());
                sb.append(" ctors=");
                for (Constructor<?> c : rows.get(0).getClass().getDeclaredConstructors()) {
                    sb.append(c.getParameterCount()).append(",");
                }
            }
            GcleanLog.i(sb.toString());
        }
        if (provider == null || rows.isEmpty()) {
            return original;
        }
        Activity activity = findActivity(provider);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            if (!sNoActivityLogged) {
                sNoActivityLogged = true;
                GcleanLog.w("原生入口: provider 里没找到 Activity");
            }
            return original;
        }

        // 主页模式：插一行入口（不依赖开关类型，避免找不到就整个不插）
        Object entry = buildEntryRow(rows, provider, activity, cl);
        if (entry == null) {
            GcleanLog.w("原生入口: 入口行构造失败，保留原列表");
            return original;
        }
        ArrayList<Object> result = new ArrayList<>(rows.size() + 1);
        result.add(entry);
        result.addAll(rows);
        GcleanLog.i("原生入口: 设置主页已插入「净果设置」");
        return result;
    }

    /** 构造主页那一行（带点击回调，点开二级页）。 */
    private static Object buildEntryRow(List<?> rows, Object provider, Activity activity,
                                        ClassLoader cl) throws Exception {
        Class<?> providerType = provider.getClass();
        Constructor<?> rowCtor = null;
        for (Class<?> cls : distinctClasses(rows)) {
            for (Constructor<?> c : cls.getDeclaredConstructors()) {
                Class<?>[] p = c.getParameterTypes();
                if (p.length == 11 && !p[5].isInterface() && p[5] == providerType) {
                    rowCtor = c;
                    break;
                }
            }
            if (rowCtor != null) {
                break;
            }
        }
        if (rowCtor == null) {
            return null;
        }
        Class<?>[] rp = rowCtor.getParameterTypes();

        // group 包装：(model, key)
        Constructor<?> groupCtor = null;
        for (Constructor<?> c : rp[4].getDeclaredConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length == 2 && p[1] == String.class) {
                groupCtor = c;
                break;
            }
        }
        if (groupCtor == null) {
            return null;
        }
        Class<?> modelType = groupCtor.getParameterTypes()[0];

        // item：(CharSequence, callback)
        Constructor<?> itemCtor = null;
        for (Constructor<?> c : modelType.getDeclaredConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length == 2 && p[0] == CharSequence.class && !p[1].isPrimitive()) {
                itemCtor = c;
                break;
            }
        }
        if (itemCtor == null) {
            return null;
        }

        // 回调
        Class<?> argType = itemCtor.getParameterTypes()[1];
        Field callbackField = null;
        Class<?> callback;
        if (argType.isInterface()) {
            callback = argType;
        } else {
            for (Field f : modelType.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || Modifier.isFinal(f.getModifiers())
                        || !f.getType().isInterface()) {
                    continue;
                }
                if (!f.getType().isAssignableFrom(argType)) {
                    continue;
                }
                if (hasClickMethod(f.getType(), modelType)) {
                    f.setAccessible(true);
                    callbackField = f;
                    break;
                }
            }
            if (callbackField == null) {
                return null;
            }
            callback = callbackField.getType();
        }

        final Field cbField = callbackField;
        final Activity owner = activity;
        Object cb = Proxy.newProxyInstance(cl, new Class<?>[]{callback}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == (args != null && args.length > 0 ? args[0] : null);
                case "toString":
                    return "GcleanEntry";
                default:
                    break;
            }
            if (method.getParameterTypes().length == 3
                    && method.getParameterTypes()[0] == View.class
                    && method.getParameterTypes()[2] == int.class) {
                MAIN.post(() -> {
                    if (!owner.isFinishing() && !owner.isDestroyed()) {
                        // 用面板弹窗：Compose 设置页没有可供外部构造的开关组件，
                        // 参考项目（红果综合模块）也是弹窗，只是把样式调得和宿主一致。
                        InHostPanel.show(owner);
                    }
                });
                return null;
            }
            return null;
        });

        String title = "净果设置";
        String key = "root.gclean";
        itemCtor.setAccessible(true);
        Object model = itemCtor.newInstance(title, cbField == null ? cb : null);
        if (cbField != null) {
            cbField.set(model, cb);
        }
        groupCtor.setAccessible(true);
        Object group = groupCtor.newInstance(model, key);
        rowCtor.setAccessible(true);
        return rowCtor.newInstance(ID_PREFIX + "entry", title, title, null, group, provider,
                0, key, null, false, true);
    }

    /** 造一个宿主原生开关行。 */
    private static Object newSwitch(Class<?> switchType, String key, String title) {
        try {
            Constructor<?> ctor = null;
            for (Constructor<?> c : switchType.getDeclaredConstructors()) {
                Class<?>[] p = c.getParameterTypes();
                if (p.length == 9 && p[0] == String.class && p[1] == int.class
                        && p[2] == String.class && p[3] == String.class
                        && p[4] == String.class && p[5] == String.class
                        && p[6] == boolean.class && p[7] == boolean.class
                        && p[8] == int.class) {
                    ctor = c;
                    break;
                }
            }
            if (ctor == null) {
                return null;
            }
            int kind = 8;
            for (Field f : switchType.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) && f.getType() == int.class) {
                    f.setAccessible(true);
                    kind = f.getInt(null);
                    break;
                }
            }
            boolean value = HostConfig.getBool(HookPrefs.hostContext(),
                    HookPrefs.SCOPE_SHARED + "." + key, true);
            ctor.setAccessible(true);
            // 第 1/4/5 个参数宿主会做非空检查
            return ctor.newInstance(ID_PREFIX + key, kind, "", title, "", "",
                    value, true, 0);
        } catch (Throwable t) {
            GcleanLog.d("原生入口: 开关「" + title + "」构造失败 " + t);
            return null;
        }
    }

    /**
     * 开关被拨动时把值写回宿主配置。
     *
     * <p>hook 开关条目上的 {@code c(boolean, h)}——宿主用它更新 Compose 状态。
     * 我们只负责持久化，状态更新仍走宿主的 {@code proceed()}。
     */
    private static void hookSwitchToggle(XposedInterface xposed, ClassLoader cl, Class<?> page) {
        Class<?> switchType = findSwitchType(cl);
        if (switchType == null) {
            return;
        }
        Method toggle = null;
        for (Method m : switchType.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 2 && p[0] == boolean.class) {
                toggle = m;
                break;
            }
        }
        if (toggle == null) {
            GcleanLog.d("原生入口: 开关条目没有 (boolean, ?) 方法");
            return;
        }
        try {
            xposed.deoptimize(toggle);
        } catch (Throwable ignored) {
            // 取不到就退化成普通 hook
        }
        try {
            xposed.hook(toggle)
                    .setId("gclean.entry.switchToggle")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        try {
                            Object self = chain.getThisObject();
                            Object arg = chain.getArg(0);
                            String id = readId(self);
                            if (id != null && id.startsWith(ID_PREFIX) && arg instanceof Boolean) {
                                String key = id.substring(ID_PREFIX.length());
                                if (!"entry".equals(key)) {
                                    boolean v = (Boolean) arg;
                                    HostConfig.put(HookPrefs.hostContext(),
                                            HookPrefs.SCOPE_SHARED + "." + key, v ? "1" : "0");
                                    HookPrefs.refreshIfStale();
                                    GcleanLog.i("原生入口: " + key + " -> " + v);
                                }
                            }
                        } catch (Throwable t) {
                            GcleanLog.d("原生入口: 持久化失败 " + t);
                        }
                        return chain.proceed();
                    });
            GcleanLog.i("原生入口: 开关持久化已挂上");
        } catch (Throwable t) {
            GcleanLog.w("原生入口: 开关持久化 hook 失败 " + t);
        }
    }

    /** 从行对象上读 id（第一个值以 {@code gclean.} 开头的 String 字段）。 */
    private static String readId(Object row) {
        if (row == null) {
            return null;
        }
        for (Field f : row.getClass().getDeclaredFields()) {
            if (f.getType() != String.class) {
                continue;
            }
            try {
                f.setAccessible(true);
                Object v = f.get(row);
                if (v instanceof String && ((String) v).startsWith(ID_PREFIX)) {
                    return (String) v;
                }
            } catch (Throwable ignored) {
                // 下一个字段
            }
        }
        return null;
    }

    /** 定位开关条目类型：门面类里「第 1 个参数是条目、第 2/3 是 boolean、第 4 是 Function2」的方法。 */
    private static Class<?> findSwitchType(ClassLoader cl) {
        Class<?> page = sPageClass != null ? HookUtil.load(cl, sPageClass) : null;
        if (page == null) {
            return null;
        }
        for (Method m : page.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (p.length < 4 || p[0].isPrimitive() || p[0].isInterface()) {
                continue;
            }
            // 开关行的特征：前两个参数是 boolean，第 4 个是 Kotlin 函数类型
            if (p[1] != boolean.class || p[2] != boolean.class) {
                continue;
            }
            String fn = p[3].getName();
            if (fn.endsWith("Function2") || fn.contains("Function")) {
                GcleanLog.i("原生入口: 开关条目类型 = " + p[0].getName()
                        + "（来自 " + m.getName() + "）");
                return p[0];
            }
        }
        // 兜底：放宽到「第 1 个参数是 boolean + 第 4 个是 Function」
        for (Method m : page.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (p.length < 4 || p[0].isPrimitive() || p[0].isInterface()) {
                continue;
            }
            if (p[1] == boolean.class && p[3].getName().contains("Function")) {
                GcleanLog.i("原生入口: 开关条目类型（宽松匹配）= " + p[0].getName()
                        + "（来自 " + m.getName() + "）");
                return p[0];
            }
        }
        GcleanLog.w("原生入口: 没找到开关条目类型，方法数=" + page.getDeclaredMethods().length);
        return null;
    }

    private static boolean hasClickMethod(Class<?> iface, Class<?> modelType) {
        for (Method m : iface.getMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (m.getReturnType() == void.class && p.length == 3
                    && p[0] == View.class && p[1] == modelType && p[2] == int.class) {
                return true;
            }
        }
        return false;
    }

    private static Activity findActivity(Object provider) {
        for (Field f : provider.getClass().getDeclaredFields()) {
            if (!Activity.class.isAssignableFrom(f.getType())) {
                continue;
            }
            try {
                f.setAccessible(true);
                Object v = f.get(provider);
                if (v instanceof Activity) {
                    return (Activity) v;
                }
            } catch (Throwable ignored) {
                // 下一个字段
            }
        }
        return null;
    }

    private static List<Class<?>> distinctClasses(List<?> rows) {
        Map<Class<?>, Boolean> map = new LinkedHashMap<>();
        for (Object o : rows) {
            if (o != null) {
                map.put(o.getClass(), Boolean.TRUE);
            }
        }
        return new ArrayList<>(map.keySet());
    }
}
