package dev.gclean.module.hooks;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import dev.gclean.module.GcleanLog;
import dev.gclean.module.HookPrefs;
import io.github.libxposed.api.XposedInterface;

/**
 * 界面净化：红包、金币挂件、继续看悬浮球、冷启动增长条。
 *
 * <p>实现照抄 clear-tomato（GPL-3.0）的 {@code FloatingBall.kt}：
 * 不去拦 View 的创建（会误伤正常界面），而是关掉「要不要显示」的开关，
 * 或者让挂载方法直接返回 null。
 *
 * <p>类名与签名在红果 7.4.7.32 上逐个核对过；找不到就跳过并打日志，不影响其它功能。
 * 每个 hook 内部都判断 {@link HookPrefs#purify}。
 *
 * <p>生效时机：这些 hook 只在挂件**创建/显示**时跑一次，改开关后已经显示的挂件不会回炉，
 * 所以要重启应用才完全生效（UI 文案也是这么写的）。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class FloatCleanHook {

    /** UG SDK 的金币/红包挂件控制器（KMP 版）。 */
    private static final String CLS_PENDANT = "com.bytedance.ug.sdk.kmp.novel.pendant.manager.PendantController";
    /** 老式「一键领」挂件入口。 */
    private static final String CLS_PENDANT_TIPS = "com.bytedance.ug.sdk.novel.pendant.PendantFloatTipsServiceImpl";
    /** 首页悬浮窗（继续看旧实现）。 */
    private static final String CLS_MAIN_FLOAT = "com.dragon.read.pages.main.z";
    /** KMP 继续看悬浮球。 */
    private static final String CLS_CONTINUE_BALL = "com.dragon.read.kmp.bookmall.floatview.FloatViewShowManager";
    /**
     * 冷启动增长条（提现、引导）。**红果短剧和漫剧是两个类**：
     * 短剧是 {@code l}，漫剧是 {@code qQgGq}（反编译漫剧 7.4.7.32 确认，
     * 方法名 {@code tryShowLowTakeCashFloatingView} 两边同名，只是类名混淆不同）。
     */
    private static final String[] GROWTH_CANDIDATES = {
            "com.dragon.read.polaris.cold.start.l",      // 红果短剧
            "com.dragon.read.polaris.cold.start.qQgGq",  // 红果漫剧
    };

    /** 增长条入口方法名，7.4.x 只剩这两个（漫画引导已被宿主删除）。 */
    private static final String[] GROWTH_ENTRIES = {"m", "tryShowLowTakeCashFloatingView"};

    private FloatCleanHook() {
    }

    /**
     * 每个净化开关的 hook 是否真的装上。
     *
     * <p>UI 面板据此显示开关——**类能加载不代表 hook 装上了**（漫剧的类都在，
     * 但方法签名不同，只有 3 个 hook 真装上，UI 却显示 4 项可用）。
     */
    public static final java.util.Map<String, Boolean> INSTALL_RESULT =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static int install(XposedInterface xposed, ClassLoader cl) {
        int installed = 0;

        installed += record("purify.pendant", hookMountMethod(xposed, cl, CLS_PENDANT,
                new Class<?>[]{ViewGroup.class, int.class, Context.class},
                "金币挂件", "purify.pendant"));
        installed += record("purify.continueBall", hookMountMethod(xposed, cl, CLS_CONTINUE_BALL,
                new Class<?>[]{Context.class}, "继续看悬浮球", "purify.continueBall"));
        installed += record("purify.mainFloat", hookNamedMethod(xposed, cl, CLS_MAIN_FLOAT, "h",
                new Class<?>[]{Activity.class}, "首页悬浮窗", "purify.mainFloat"));
        installed += record("purify.pendantTips", hookNamedMethod(xposed, cl, CLS_PENDANT_TIPS, "tryShowFloatTips",
                null, "一键领红包", "purify.pendantTips"));

        // 漫剧的金币挂件 View：**com.dragon.read.goldcoinbox.widget.GoldCoinBox***（勘察漫剧 7.4.7.32）。
        // 「1576金币 + 立即领取」那个悬浮件就是 GoldCoinBoxTextView（在 GoldCoinBoxControlLayout 里）。
        // 控制层 PendantRewardDisplay 结构太绕，直接 **hook 挂件 View 的 onAttachedToWindow**：
        // 挂到窗口就设 GONE，不管宿主从哪条路把它塞进来都能拦住。
        try {
            int hidden = 0;
            for (String widget : new String[]{
                    "GoldCoinBoxControlLayout", "GoldCoinBoxTextView", "GoldCoinBoxCircleTipView"}) {
                Class<?> c = load(cl, "com.dragon.read.goldcoinbox.widget." + widget);
                if (c == null) {
                    continue;
                }
                Method attach = HookUtil.methodOf(c, "onAttachedToWindow");
                if (attach == null) {
                    continue;
                }
                final String name = widget;
                try {
                    xposed.deoptimize(attach);
                } catch (Throwable ignored) {
                    // 退化
                }
                try {
                    xposed.hook(attach)
                            .setId("gclean.purify.kylin_gold_" + widget)
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                Object self = chain.getThisObject();
                                if (self instanceof View && HookPrefs.isOn("purify.pendant")) {
                                    ((View) self).setVisibility(View.GONE);
                                    if (LOGGED.add(name)) {
                                        GcleanLog.i("净化: 已隐藏漫剧金币挂件 " + name);
                                    }
                                }
                                return chain.proceed();   // 照常走完（只是看不见了）
                            });
                    hidden++;
                } catch (Throwable t) {
                    GcleanLog.d("净化: hook " + widget + " 失败 " + t);
                }
            }
            if (hidden > 0) {
                GcleanLog.i("净化: 漫剧金币挂件 View hook " + hidden + " 个类");
            }
        } catch (Throwable t) {
            GcleanLog.d("漫剧金币挂件 View hook 失败（不影响其它）: " + t);
        }

        // 漫剧的计划挂件（Hgzen 的做法）：PlanPendantServiceImpl.triggerEvent 全部重载返回 null
        try {
            Class<?> planPendant = load(cl, "com.bytedance.ug.sdk.novel.pendant.PlanPendantServiceImpl");
            if (planPendant != null) {
                int n = 0;
                for (Method m : planPendant.getDeclaredMethods()) {
                    if ("triggerEvent".equals(m.getName())) {
                        n += hookNull(xposed, m, "计划挂件", "purify.pendant");
                    }
                }
                if (n > 0) {
                    GcleanLog.i("净化: 计划挂件 triggerEvent hook " + n + " 条");
                }
            }
        } catch (Throwable t) {
            GcleanLog.d("漫剧计划挂件 hook 失败（不影响其它）: " + t);
        }

        // 漫剧的金币宝面板（点金币按钮后弹的）也是 Compose（GoldCoinBoxPanelKt），
        // hook 它的主面板 Composable（第一个参数是 GoldCoinBoxViewModel 的那个），
        // 返回 null = 面板根本不渲染。Composable hook 有崩的风险，包 try/catch 单独试。
        try {
            Class<?> panel = load(cl, "com.dragon.read.ug.kmp.goldcoinbox.GoldCoinBoxPanelKt");
            if (panel != null) {
                int panelHooks = 0;
                for (Method m : panel.getDeclaredMethods()) {
                    if (!Modifier.isStatic(m.getModifiers())) {
                        continue;
                    }
                    Class<?>[] p = m.getParameterTypes();
                    if (p.length < 2 || !p[0].getName().endsWith("GoldCoinBoxViewModel")) {
                        continue;
                    }
                    panelHooks += hookNull(xposed, m, "漫剧金币宝盒", "purify.pendant");
                }
                if (panelHooks > 0) {
                    GcleanLog.i("净化: 漫剧金币宝面板 hook " + panelHooks + " 条");
                }
            }
        } catch (Throwable t) {
            GcleanLog.d("漫剧金币宝面板 hook 失败（不影响其它）: " + t);
        }

        // 两个增长条入口各对应一个开关；候选类逐个试（短剧/漫剧的混淆名不同）
        int growthM = 0;
        int growthCash = 0;
        for (String cls : GROWTH_CANDIDATES) {
            growthM += hookNamedMethod(xposed, cl, cls, "m", null, "增长条 m", "purify.growth.m");
            growthCash += hookNamedMethod(xposed, cl, cls,
                    "tryShowLowTakeCashFloatingView", null,
                    "增长条 cash", "purify.growth.cash");
        }
        installed += growthM + growthCash;
        // UI 上「屏蔽提现引导条」对应两个 key（growth.m + growth.cash），
        // 任一装上就算可用——不然漫剧只有 cash 能装上时开关会被隐藏
        if (growthCash > 0) {
            INSTALL_RESULT.put("purify.growth.m", Boolean.TRUE);
        }

        return installed;
    }

    /** 记录 hook 是否装上，供 UI 的能力探测用。 */
    private static int record(String purifyKey, int n) {
        INSTALL_RESULT.put(purifyKey, n > 0);
        return n;
    }

    /** 已经记过日志的类名，避免刷屏。 */
    private static final java.util.Set<String> LOGGED =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 按参数类型找并 hook 全部匹配的方法（同名重载时不会漏）。 */
    private static int hookMountMethod(XposedInterface xposed, ClassLoader cl,
                                       String className, Class<?>[] params,
                                       String label, String purifyKey) {
        Class<?> clazz = load(cl, className);
        if (clazz == null) {
            return 0;
        }
        int n = 0;
        for (Method m : clazz.getDeclaredMethods()) {
            if (matches(m, null, params)) {
                n += hookNull(xposed, m, label, purifyKey);
            }
        }
        if (n == 0) {
            GcleanLog.d("净化: " + className + " 里没找到 " + label + " 的挂载方法");
        }
        return n;
    }

    private static int hookNamedMethod(XposedInterface xposed, ClassLoader cl,
                                       String className, String methodName,
                                       Class<?>[] params, String label, String purifyKey) {
        Class<?> clazz = load(cl, className);
        if (clazz == null) {
            return 0;
        }
        int n = 0;
        for (Method m : clazz.getDeclaredMethods()) {
            if (!m.getName().equals(methodName)) {
                continue;
            }
            if (params != null && !matches(m, methodName, params)) {
                continue;
            }
            n += hookNull(xposed, m, label, purifyKey);
        }
        if (n == 0) {
            GcleanLog.d("净化: " + className + "#" + methodName + " 不存在（" + label + "）");
        }
        return n;
    }

    private static int hookNull(XposedInterface xposed, Method method, String label, String purifyKey) {
        // 防内联：挂件展示判定一般很小，被内联后 hook 不生效
        try {
            xposed.deoptimize(method);
        } catch (Throwable ignored) {
            // 取不到就退化成普通 hook
        }
        try {
            xposed.hook(method)
                    .setId("gclean.purify." + purifyKey)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (!HookPrefs.isOn(purifyKey)) {
                            return chain.proceed();
                        }
                        GcleanLog.i("净化: 屏蔽" + label);
                        return null;
                    });
            GcleanLog.d("净化 hook 已安装: " + label);
            return 1;
        } catch (Throwable t) {
            GcleanLog.w("净化 hook 安装失败(" + label + "): " + t);
            return 0;
        }
    }

    private static boolean matches(Method m, String name, Class<?>[] params) {
        if (name != null && !m.getName().equals(name)) {
            return false;
        }
        Class<?>[] actual = m.getParameterTypes();
        if (actual.length != params.length) {
            return false;
        }
        for (int i = 0; i < params.length; i++) {
            if (actual[i] != params[i]) {
                return false;
            }
        }
        return true;
    }

    private static Class<?> load(ClassLoader cl, String name) {
        try {
            return Class.forName(name, false, cl);
        } catch (Throwable t) {
            return null;
        }
    }
}
