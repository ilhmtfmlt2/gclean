package dev.gclean.module.hooks;

import android.content.pm.ApplicationInfo;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Set;

import dev.gclean.module.dex.DexIndex;
import dev.gclean.module.HookPrefs;
import dev.gclean.module.GcleanLog;
import io.github.libxposed.api.XposedInterface;

/**
 * 开屏 / 全屏福利广告拦截。
 *
 * <p>这两类广告**不走** {@code checkAdAvailable} 位置过滤，所以位置层拦不到，必须单独 hook：
 * <ul>
 *   <li>红果走 {@code OpeningScreenADActivity}：启动入口是
 *       {@code NsAdImpl.openOpeningScreenAdActivity(Context, PageRecorder)}，
 *       该 Activity 用 {@code showBrandAdView / showImcSplashView / showNaturalAdView} 挂广告视图。
 *       入口 no-op + 三个挂载方法 no-op 双保险。</li>
 *   <li>全屏福利广告由 {@code IActivityScreenAdManager} 的实现类决策，
 *       实现类上的零参 boolean 方法即展示判定；依赖层还有公共闸门
 *       {@code NsUtilsDependImpl.canShowScreenAd(Object)}。</li>
 * </ul>
 *
 * <p>类名/方法名都是混淆的，所以「按接口反查实现类 + 按参数类型匹配」，
 * 不写死混淆名；任何一个目标找不到就跳过并打日志，不影响其它功能。
 *
 * <p>实现思路参考 FanqieHook（MIT）。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class SplashAdHook {

    private static final String CLS_NS_AD = "com.dragon.read.component.biz.impl.NsAdImpl";
    private static final String CLS_SPLASH_ACT = "com.dragon.read.ad.openingscreenad.OpeningScreenADActivity";
    private static final String CLS_DEPEND = "com.dragon.read.component.NsUtilsDependImpl";
    private static final String IFACE_SCREEN_AD = "com.dragon.read.ad.screen.IActivityScreenAdManager";
    private static final String CLS_BRAND_TOPVIEW = "com.dragon.read.ad.splash.BrandTopViewDisplayStrategy";

    private SplashAdHook() {
    }

    /**
     * 同步安装「不依赖 dex 反查」的部分。
     *
     * <p>这些按类名就能找到，开销可以忽略；而按接口反查实现类要扫 APK（实测 1 秒），
     * 放在这里会把冷启动拖慢，所以拆到 {@link #installManagerHooks} 后台跑。
     */
    public static int install(XposedInterface xposed, ClassLoader cl) {
        if (!HookPrefs.isOn("ad.splash")) {
            return 0;
        }
        int n = 0;

        // 1) 依赖层公共闸门：所有开屏/全屏广告都会问它
        n += hookReturnFalse(xposed, methodOf(load(cl, CLS_DEPEND), "canShowScreenAd",
                "java.lang.Object"), "gclean.splash.dependGate");

        // 3) 红果的开屏 Activity 路径：先掐启动入口
        n += hookNoOp(xposed, methodOf(load(cl, CLS_NS_AD), "openOpeningScreenAdActivity",
                "android.content.Context", "com.dragon.read.report.PageRecorder"),
                "gclean.splash.openActivity");

        // 4) 再掐三个广告视图挂载点（防止 Activity 被其它路径拉起）
        Class<?> splash = load(cl, CLS_SPLASH_ACT);
        n += hookNoOp(xposed, methodOf(splash, "showBrandAdView", "android.view.View"),
                "gclean.splash.brand");
        n += hookNoOp(xposed, methodOf(splash, "showImcSplashView", "android.view.View"),
                "gclean.splash.imc");
        n += hookNoOp(xposed, methodOf(splash, "showNaturalAdView", "android.view.View"),
                "gclean.splash.natural");

        // 5) 品牌 TopView 与系列 TopView 总开关
        n += hookReturnFalse(xposed, methodOf(load(cl, CLS_BRAND_TOPVIEW), "c",
                "com.dragon.read.base.AbsActivity"), "gclean.splash.brandTopView");
        n += hookReturnFalse(xposed, methodOf(load(cl, CLS_NS_AD), "enableSeriesFeedTopViewAd"),
                "gclean.splash.seriesTopView");

        GcleanLog.i("开屏/全屏广告: 安装 " + n + " 条 hook");
        return n;
    }

    /**
     * 后台安装：需要反查 {@code IActivityScreenAdManager} 的实现类，要扫一遍 APK。
     *
     * <p>开屏广告在冷启动第一秒就展示，这条晚一点装也没关系——同步部分里的
     * {@code canShowScreenAd} 闸门已经能拦住绝大多数开屏。
     */
    public static int installManagerHooks(XposedInterface xposed, ClassLoader cl, ApplicationInfo ai) {
        if (!HookPrefs.isOn("ad.splash")) {
            return 0;
        }
        return hookScreenAdManager(xposed, cl, ai);
    }

    /** 按接口反查实现类，把它身上的零参 boolean 方法全部置 false。 */
    private static int hookScreenAdManager(XposedInterface xposed, ClassLoader cl, ApplicationInfo ai) {
        Set<String> impls;
        try {
            impls = new DexIndex(ai).implementationsOf(IFACE_SCREEN_AD, true);
        } catch (Throwable t) {
            GcleanLog.d("全屏广告: 反查实现类失败 " + t);
            return 0;
        }
        if (impls.isEmpty()) {
            GcleanLog.d("全屏广告: 没找到 " + IFACE_SCREEN_AD + " 的实现类");
            return 0;
        }
        int n = 0;
        for (String name : impls) {
            Class<?> clazz = load(cl, name);
            if (clazz == null) {
                continue;
            }
            for (Method m : clazz.getDeclaredMethods()) {
                if (m.getParameterCount() != 0
                        || m.getReturnType() != boolean.class
                        || Modifier.isStatic(m.getModifiers())) {
                    continue;
                }
                n += hookReturnFalse(xposed, m, "gclean.splash.manager:" + name + "#" + m.getName());
            }
        }
        GcleanLog.i("全屏广告: 实现类 " + impls + "，判定方法 " + n + " 条");
        return n;
    }

    // 小工具统一放在 {@link HookUtil}，这里只做参数适配
    private static Class<?> load(ClassLoader cl, String name) {
        return HookUtil.load(cl, name);
    }

    private static Method methodOf(Class<?> clazz, String name, String... paramNames) {
        return HookUtil.methodOf(clazz, name, paramNames);
    }

    private static int hookReturnFalse(XposedInterface xposed, Method method, String id) {
        return HookUtil.hookReturnFalse(xposed, method, id);
    }

    private static int hookNoOp(XposedInterface xposed, Method method, String id) {
        return HookUtil.hookNoOp(xposed, method, id);
    }
}
