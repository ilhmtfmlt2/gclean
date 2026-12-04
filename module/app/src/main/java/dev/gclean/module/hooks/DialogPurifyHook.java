package dev.gclean.module.hooks;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import dev.gclean.module.GcleanLog;
import dev.gclean.module.HookPrefs;
import io.github.libxposed.api.XposedInterface;

/**
 * 通用弹窗净化：拦掉所有**推广类** Dialog。
 *
 * <h3>为什么走 Dialog.show</h3>
 * 红果的整屏促销、底部弹层（BottomSheet）、金币奖励弹窗，底层都是 {@link android.app.Dialog}。
 * 不管上层包装成 Fragment 还是 silk subwindow，最后总要落到 {@code Dialog.show()}。
 * 所以 hook 这一个点，覆盖面比逐个类名 hook 广得多——**包括以后新加的弹窗**。
 *
 * <h3>判定名单的来源</h3>
 * 判定规则照搬 mytomato（com.tomatocleaner）的 {@code isAdFragmentClass}——那是实测出来的
 * 类名特征，不是猜的。要点：
 * <ul>
 *   <li>番茄/红果内部 ad 包整体拦（{@code ad.} / {@code ads.} / {@code admodule.}）</li>
 *   <li>阅读器激励、中断广告（{@code inspire} / {@code interruptad}）</li>
 *   <li>名字里同时有 ad 和 dialog/pop/unlock 的</li>
 *   <li>赚金币浮层（{@code rewardpopup} / {@code polaristaskfragment}）</li>
 * </ul>
 *
 * <h3>防误伤</h3>
 * 只拦名字命中规则的；每个被拦的类名记一次日志，出问题能立刻看出拦错了谁。
 * 开关跟着「屏蔽首页弹窗」（{@code purify.mainFloat}）走。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class DialogPurifyHook {

    /** 已经记过日志的类名，避免刷屏。 */
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private DialogPurifyHook() {
    }

    public static int install(XposedInterface xposed, ClassLoader cl) {
        Class<?> dialog;
        try {
            // 系统类用默认 ClassLoader 加载（不走宿主的，避免某些 ROM 的定制 classloader 干扰）
            dialog = Class.forName("android.app.Dialog");
        } catch (Throwable t) {
            GcleanLog.w("弹窗净化: 找不到 Dialog 类");
            return 0;
        }
        Method show = HookUtil.methodOf(dialog, "show");
        if (show == null) {
            GcleanLog.w("弹窗净化: Dialog 没有 show()");
            return 0;
        }
        try {
            xposed.deoptimize(show);
        } catch (Throwable ignored) {
            // 取不到就退化成普通 hook
        }
        try {
            xposed.hook(show)
                    .setId("gclean.purify.dialog")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        try {
                            if (!HookPrefs.isOn("purify.mainFloat")) {
                                return chain.proceed();
                            }
                            Object self = chain.getThisObject();
                            if (self != null) {
                                String name = self.getClass().getName();
                                if (isAdDialogClass(name)) {
                                    if (LOGGED.add(name)) {
                                        GcleanLog.i("弹窗净化: 已拦截 " + name);
                                    }
                                    return null;   // 不调 proceed = 不显示
                                }
                            }
                        } catch (Throwable ignored) {
                            // 判定出错就放行，绝不影响正常弹窗
                        }
                        return chain.proceed();
                    });
            GcleanLog.i("弹窗净化: 已安装（拦截推广类 Dialog）");
            return 1;
        } catch (Throwable t) {
            GcleanLog.w("弹窗净化安装失败: " + t);
            return 0;
        }
    }

    /**
     * 是不是推广类弹窗。
     *
     * <p>规则来自 mytomato 的 {@code isAdFragmentClass}（实测过的类名特征）。
     */
    private static boolean isAdDialogClass(String n) {
        if (n == null) {
            return false;
        }
        String l = n.toLowerCase();
        // 宿主内部广告包整体拦
        if (l.contains("com.dragon.read.ad.")
                || l.contains("com.dragon.read.ads.")
                || l.contains("com.dragon.read.admodule.")) {
            return true;
        }
        // 阅读器激励 / 中断广告
        if (l.contains("inspire") || l.contains("interruptad") || l.contains("interrupt_ad")) {
            return true;
        }
        // 名字里同时有 ad 和 dialog/pop/unlock —— 限定组合，避免误伤普通 Activity
        if ((l.contains("ad") || l.contains("advert"))
                && (l.contains("dialog") || l.contains("pop") || l.contains("unlock"))) {
            return true;
        }
        // 金币/奖励体系
        if (l.contains("luckycat")) {
            return true;
        }
        if (l.contains("reward") && l.contains("dialog")) {
            return true;
        }
        // 赚金币任务浮层（字节 polaris 组件）
        if (l.startsWith("com.bytedance.polaris.impl.rewardpopup.")) {
            return true;
        }
        if (l.startsWith("com.bytedance.polaris.impl.view.polaristaskfragment")) {
            return true;
        }
        return false;
    }
}
