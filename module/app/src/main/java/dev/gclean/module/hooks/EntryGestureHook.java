package dev.gclean.module.hooks;

import android.app.Activity;
import android.content.Intent;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;

import java.lang.reflect.Method;
import java.util.WeakHashMap;

import dev.gclean.module.Constants;
import dev.gclean.module.GcleanLog;
import dev.gclean.module.HookPrefs;
import io.github.libxposed.api.XposedInterface;

/**
 * 宿主内入口：**长按顶部中央**唤出模块设置页。
 *
 * <p>为什么不用「长按底栏首页」：宿主的底栏自己占用了长按（触发换集），
 * {@code setOnLongClickListener} 会被覆盖或抢不过宿主的触摸处理，实测按了只会切视频。
 *
 * <p>这里改成**旁路监听**：hook {@code Activity#dispatchTouchEvent}，
 * 把事件同时喂给一个 {@link GestureDetector}，检测到「顶部中央长按」才打开设置页——
 * 不覆盖任何监听、不消费事件、宿主行为完全不受影响。
 * 思路参考 readguo（长按顶部中央区域唤出面板）。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class EntryGestureHook {

    /** 每个 Activity 一个 detector，Activity 销毁后随 WeakHashMap 释放。 */
    private static final WeakHashMap<Activity, GestureDetector> DETECTORS = new WeakHashMap<>();

    private EntryGestureHook() {
    }

    public static int install(XposedInterface xposed, ClassLoader cl) {
        Method dispatch;
        try {
            dispatch = Activity.class.getDeclaredMethod("dispatchTouchEvent", MotionEvent.class);
        } catch (Throwable t) {
            GcleanLog.d("入口手势: 找不到 dispatchTouchEvent，跳过");
            return 0;
        }
        try {
            xposed.deoptimize(dispatch);
        } catch (Throwable ignored) {
            // 取不到就退化成普通 hook
        }
        try {
            xposed.hook(dispatch)
                    .setId("gclean.entry.dispatchTouch")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object self = chain.getThisObject();
                        Object arg = chain.getArg(0);
                        if (self instanceof Activity && arg instanceof MotionEvent) {
                            try {
                                detector((Activity) self).onTouchEvent((MotionEvent) arg);
                            } catch (Throwable ignored) {
                                // 手势检测失败不能影响宿主的事件分发
                            }
                        }
                        return chain.proceed();
                    });
            GcleanLog.i("入口手势: 已安装（长按顶部中央打开设置页）");
            return 1;
        } catch (Throwable t) {
            GcleanLog.w("入口手势安装失败: " + t);
            return 0;
        }
    }

    private static GestureDetector detector(final Activity activity) {
        synchronized (DETECTORS) {
            GestureDetector cached = DETECTORS.get(activity);
            if (cached != null) {
                return cached;
            }
            GestureDetector gd = new GestureDetector(activity,
                    new GestureDetector.SimpleOnGestureListener() {
                        @Override
                        public void onLongPress(MotionEvent e) {
                            if (!isTopCenter(activity, e.getRawX(), e.getRawY())) {
                                return;
                            }
                            openSettings(activity);
                        }
                    });
            DETECTORS.put(activity, gd);
            return gd;
        }
    }

    /**
     * 顶部中央：横向 30%~70%，纵向 0~8%。
     *
     * <p>避开左上角（侧边栏）、右上角（搜索）和中间的内容区，冲突概率最低。
     */
    private static boolean isTopCenter(Activity activity, float x, float y) {
        try {
            View decor = activity.getWindow().getDecorView();
            int w = decor.getWidth();
            int h = decor.getHeight();
            if (w <= 0 || h <= 0) {
                w = activity.getResources().getDisplayMetrics().widthPixels;
                h = activity.getResources().getDisplayMetrics().heightPixels;
            }
            return x >= w * 0.30f && x <= w * 0.70f && y >= 0 && y <= h * 0.08f;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void openSettings(Activity activity) {
        try {
            Intent intent = new Intent();
            intent.setClassName(Constants.MODULE_PKG, Constants.SETTINGS_CLASS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
            GcleanLog.i("入口手势: 已打开设置页");
        } catch (Throwable t) {
            GcleanLog.d("入口手势: 打开设置页失败 " + t);
        }
    }
}
