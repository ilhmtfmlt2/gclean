package dev.gclean.module.hooks;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;

import dev.gclean.module.Constants;
import dev.gclean.module.GcleanLog;
import dev.gclean.module.InHostPanel;
import io.github.libxposed.api.XposedInterface;

/**
 * 给**原生 RecyclerView 版设置页**插入「净果设置」入口。
 *
 * <p>红果短剧和红果漫剧的设置页**不是同一个**：
 * <ul>
 *   <li>红果短剧：{@code KmpRootSettingsActivity} + Compose（见 {@link NativeSettingsEntry}）</li>
 *   <li>红果漫剧：{@code com.dragon.read.component.biz.impl.mine.settings.SettingsActivity}
 *       + RecyclerView（这个类）</li>
 * </ul>
 *
 * <h3>为什么全部用反射</h3>
 * {@code androidx.recyclerview} 在宿主进程里是宿主的类，而注入代码跑在模块的 ClassLoader 下，
 * 直接 {@code import} 会 {@code NoClassDefFoundError}（实测踩过）。所以 {@code RecyclerView}、
 * {@code ViewHolder}、Adapter 的四个方法全部按名字反射，用宿主的 ClassLoader 加载。
 *
 * <p>做法是 hook Adapter 的四个方法多返回一项，宿主自己用它的 ViewHolder、divider、ripple
 * 渲染，观感和原生项一致。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class RecyclerViewEntryHook {

    private static final int ENTRY_VIEW_TYPE = 0x7F5E0002;

    /** 每个 Adapter 的「宿主原本有多少项」，onBind 用它判断是不是我们那一行。 */
    private static final Map<Object, Integer> ORIG_COUNT = new WeakHashMap<>();

    private static volatile XposedInterface sXposed;
    private static volatile ClassLoader sHostLoader;

    private RecyclerViewEntryHook() {
    }

    public static int install(XposedInterface xposed, ClassLoader cl) {
        sXposed = xposed;
        sHostLoader = cl;
        Class<?> activity = HookUtil.load(cl, Constants.CLS_HONGGUO_SETTINGS);
        if (activity == null) {
            GcleanLog.d("设置入口(RecyclerView): 找不到 " + Constants.CLS_HONGGUO_SETTINGS);
            return 0;
        }
        Method onResume = HookUtil.methodOf(activity, "onResume");
        if (onResume == null) {
            return 0;
        }
        try {
            xposed.deoptimize(onResume);
        } catch (Throwable ignored) {
            // 退化成普通 hook
        }
        try {
            xposed.hook(onResume)
                    .setId("gclean.entry.recyclerView")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        Object self = chain.getThisObject();
                        if (self instanceof Activity) {
                            Activity a = (Activity) self;
                            // 等这一帧布局完，否则 RecyclerView 可能还没挂上
                            a.getWindow().getDecorView().post(() -> attach(a));
                        }
                        return result;
                    });
            GcleanLog.i("设置入口(RecyclerView): 已挂到 " + Constants.CLS_HONGGUO_SETTINGS);
            return 1;
        } catch (Throwable t) {
            GcleanLog.w("设置入口(RecyclerView)安装失败: " + t);
            return 0;
        }
    }

    private static void attach(Activity activity) {
        try {
            Object rv = findRecyclerView(activity.getWindow().getDecorView(), 0);
            if (rv == null) {
                GcleanLog.d("设置入口(RecyclerView): 没找到 RecyclerView");
                return;
            }
            Method getAdapter = rv.getClass().getMethod("getAdapter");
            Object adapter = getAdapter.invoke(rv);
            if (adapter == null) {
                return;
            }
            if (ORIG_COUNT.containsKey(adapter)) {
                return;   // 已经插过
            }
            if (hookAdapter(adapter, activity)) {
                adapter.getClass().getMethod("notifyDataSetChanged").invoke(adapter);
                GcleanLog.i("设置入口(RecyclerView): 已插入「净果设置」");
            }
        } catch (Throwable t) {
            GcleanLog.w("设置入口(RecyclerView): 插入失败 " + t);
        }
    }

    /** 给 Adapter 的四个方法挂钩，多返回一项「净果设置」。 */
    private static boolean hookAdapter(Object adapter, Activity owner) throws Exception {
        Class<?> clazz = adapter.getClass();
        Method getCount = HookUtil.methodOf(clazz, "getItemCount");
        Method getType = HookUtil.methodOf(clazz, "getItemViewType", "int");
        Method create = HookUtil.methodOf(clazz, "onCreateViewHolder",
                "android.view.ViewGroup", "int");
        Method bind = HookUtil.methodOf(clazz, "onBindViewHolder",
                "androidx.recyclerview.widget.RecyclerView$ViewHolder", "int");
        if (getCount == null || create == null || bind == null) {
            return false;
        }

        // 我们那一行加在**列表末尾**。
        //
        // 试过插到最前面（hongguo 是插最前），但那要改 pos 再 proceed——
        // 实测会让宿主的 RecyclerView 状态错乱、设置页 ANR 后被系统杀掉。
        // 末尾虽然要滚到底才看得见，但**不崩**，这是硬约束。
        doHook(getCount, "gclean.entry.rv.count", chain -> {
            Object r = chain.proceed();
            int orig = r instanceof Integer ? (Integer) r : 0;
            ORIG_COUNT.put(adapter, orig);
            return orig + 1;
        });

        if (getType != null) {
            doHook(getType, "gclean.entry.rv.type", chain -> {
                int pos = (Integer) chain.getArg(0);
                Integer orig = ORIG_COUNT.get(adapter);
                if (orig != null && pos >= orig) {
                    return ENTRY_VIEW_TYPE;
                }
                return chain.proceed();
            });
        }

        doHook(create, "gclean.entry.rv.create", chain -> {
            int viewType = (Integer) chain.getArg(1);
            if (viewType != ENTRY_VIEW_TYPE) {
                return chain.proceed();
            }
            ViewGroup parent = (ViewGroup) chain.getArg(0);
            return newHolder(parent.getContext(), owner);
        });

        doHook(bind, "gclean.entry.rv.bind", chain -> {
            int pos = (Integer) chain.getArg(1);
            Integer orig = ORIG_COUNT.get(adapter);
            if (orig != null && pos >= orig) {
                return null;   // 我们那一行不用绑宿主数据
            }
            return chain.proceed();
        });

        // RecyclerView 会在滚动/回收时调用一堆 ViewHolder 相关方法，
        // 它们都会把 holder 强转成宿主自己的子类——不短路就 ClassCastException。
        for (String name : new String[]{
                "onViewRecycled", "onViewAttachedToWindow", "onViewDetachedFromWindow"}) {
            Method m = HookUtil.methodOf(clazz, name,
                    "androidx.recyclerview.widget.RecyclerView$ViewHolder");
            if (m != null) {
                doHook(m, "gclean.entry.rv." + name, chain ->
                        isOurRow(chain.getArg(0)) ? null : chain.proceed());
            }
        }
        // onFailedToRecycleView 要返回 true（表示「已处理，别再折腾」）
        Method fail = HookUtil.methodOf(clazz, "onFailedToRecycleView",
                "androidx.recyclerview.widget.RecyclerView$ViewHolder");
        if (fail != null) {
            doHook(fail, "gclean.entry.rv.fail", chain ->
                    isOurRow(chain.getArg(0)) ? Boolean.TRUE : chain.proceed());
        }
        return true;
    }

    /**
     * 反射造一个 {@code RecyclerView.ViewHolder}，包着我们那行 View。
     *
     * <p>给行打个标记：后面所有接触 ViewHolder 的方法都靠它判断「是不是我们的行」，
     * 是就短路。否则宿主会把它强转成自己的 ViewHolder 子类，直接 ClassCastException。
     */
    private static Object newHolder(Context ctx, Activity owner) throws Exception {
        View row = buildRow(ctx, owner);
        row.setTag(TAG_ROW, Boolean.TRUE);
        Class<?> holderCls = Class.forName(
                "androidx.recyclerview.widget.RecyclerView$ViewHolder", false, sHostLoader);
        Constructor<?> ctor = holderCls.getDeclaredConstructor(View.class);
        ctor.setAccessible(true);
        return ctor.newInstance(row);
    }

    /** 行标记的 key。 */
    private static final int TAG_ROW = 0x7F5E0003;

    /** 这个 ViewHolder 是不是我们造的那行。 */
    private static boolean isOurRow(Object holder) {
        try {
            Field itemView = holder.getClass().getField("itemView");
            Object v = itemView.get(holder);
            return v instanceof View && Boolean.TRUE.equals(((View) v).getTag(TAG_ROW));
        } catch (Throwable t) {
            return false;
        }
    }

    /** 一行「净果设置」：和宿主列表项同高同边距，点击打开面板。 */
    private static View buildRow(Context ctx, Activity owner) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(ctx, 16);
        row.setPadding(pad, dp(ctx, 18), pad, dp(ctx, 18));
        row.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(ctx);
        title.setText("净果设置");
        title.setTextSize(15);
        title.setTextColor(0xFF141414);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(title);

        TextView arrow = new TextView(ctx);
        arrow.setText("›");
        arrow.setTextSize(18);
        arrow.setTextColor(0xFF9A9AA0);
        row.addView(arrow);

        row.setOnClickListener(v -> {
            if (!owner.isFinishing() && !owner.isDestroyed()) {
                InHostPanel.show(owner);
            }
        });
        return row;
    }

    /** 找**绑定了 Adapter** 的列表——布局还没完成时也有 Adapter。 */
    private static Object findRecyclerView(View root, int depth) {
        if (root == null || depth > 15) {
            return null;
        }
        if (isRecyclerView(root)) {
            try {
                Method getAdapter = root.getClass().getMethod("getAdapter");
                if (getAdapter.invoke(root) != null) {
                    return root;
                }
            } catch (Throwable ignored) {
                // 继续找
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                Object rv = findRecyclerView(group.getChildAt(i), depth + 1);
                if (rv != null) {
                    return rv;
                }
            }
        }
        return null;
    }

    /** 不直接 {@code instanceof}，按类名判断（类由宿主的 ClassLoader 加载）。 */
    private static boolean isRecyclerView(View v) {
        for (Class<?> c = v.getClass(); c != null; c = c.getSuperclass()) {
            if ("androidx.recyclerview.widget.RecyclerView".equals(c.getName())) {
                return true;
            }
        }
        return false;
    }

    private static void doHook(Method method, String id, Body body) {
        XposedInterface xposed = sXposed;
        if (xposed == null) {
            return;
        }
        try {
            xposed.deoptimize(method);
        } catch (Throwable ignored) {
            // 退化
        }
        try {
            xposed.hook(method)
                    .setId(id)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(body::run);
        } catch (Throwable t) {
            GcleanLog.d("设置入口(RecyclerView): hook 失败 " + id + " " + t);
        }
    }

    private interface Body {
        Object run(XposedInterface.Chain chain) throws Throwable;
    }

    private static int dp(Context ctx, int v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }
}
