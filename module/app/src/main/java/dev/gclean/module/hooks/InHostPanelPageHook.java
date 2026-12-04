package dev.gclean.module.hooks;

import android.app.Activity;
import android.content.Intent;
import android.view.View;

import java.lang.reflect.Method;

import dev.gclean.module.Constants;
import dev.gclean.module.GcleanLog;
import dev.gclean.module.InHostPanel;
import io.github.libxposed.api.XposedInterface;

/**
 * 让「净果设置」以**整页**形式打开，而不是弹窗。
 *
 * <p>做法：点入口时启动宿主设置页的一个新实例，Intent 里带 {@link InHostPanel#EXTRA_PANEL}；
 * 这里 hook 它的 {@code onCreate}，发现标记就把内容换成我们的面板。
 * 因为是一个真正的 Activity，返回键、状态栏、转场动画全部是原生的——
 * 观感上和红果自己写的二级页面一样。
 *
 * <p>宿主是 Compose 页面，可能在 onResume 时重画，所以每次 onResume 都补一次，
 * 保证内容始终是我们的。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class InHostPanelPageHook {

    private InHostPanelPageHook() {
    }

    public static int install(XposedInterface xposed, ClassLoader cl) {
        Class<?> activity = HookUtil.load(cl, Constants.CLS_KMP_SETTINGS);
        if (activity == null) {
            GcleanLog.d("整页面板: 找不到设置页类");
            return 0;
        }
        Method onCreate = HookUtil.methodOf(activity, "onCreate", "android.os.Bundle");
        Method onResume = HookUtil.methodOf(activity, "onResume");
        int n = 0;
        if (onCreate != null) {
            n += hook(xposed, onCreate, "gclean.panelPage.onCreate", true);
        }
        if (onResume != null) {
            n += hook(xposed, onResume, "gclean.panelPage.onResume", false);
        }
        if (n > 0) {
            GcleanLog.i("整页面板: 已接管设置页（" + n + " 个入口）");
        }
        return n;
    }

    private static int hook(XposedInterface xposed, Method method, String id, boolean afterCreate) {
        try {
            xposed.deoptimize(method);
        } catch (Throwable ignored) {
            // 取不到就退化成普通 hook
        }
        try {
            xposed.hook(method)
                    .setId(id)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        Object self = chain.getThisObject();
                        if (!(self instanceof Activity)) {
                            return result;
                        }
                        Activity a = (Activity) self;
                        if (!isPanelLaunch(a)) {
                            return result;
                        }
                        // 等宿主这一帧的 Compose 建完再覆盖，否则会被它盖回去
                        View decor = a.getWindow().getDecorView();
                        Runnable replace = () -> {
                            try {
                                a.setContentView(InHostPanel.buildPage(a, a::finish));
                            } catch (Throwable t) {
                                GcleanLog.d("整页面板: 替换内容失败 " + t);
                            }
                        };
                        decor.post(replace);
                        if (!afterCreate) {
                            // onResume 可能被宿主重建内容，再补一次
                            decor.postDelayed(replace, 120L);
                        }
                        return result;
                    });
            return 1;
        } catch (Throwable t) {
            GcleanLog.d("整页面板 hook 失败 " + id + " " + t);
            return 0;
        }
    }

    private static boolean isPanelLaunch(Activity a) {
        try {
            Intent intent = a.getIntent();
            return intent != null && intent.getBooleanExtra(InHostPanel.EXTRA_PANEL, false);
        } catch (Throwable t) {
            return false;
        }
    }
}
