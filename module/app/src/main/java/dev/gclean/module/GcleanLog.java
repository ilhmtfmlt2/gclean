package dev.gclean.module;

import android.util.Log;

import io.github.libxposed.api.XposedInterface;

/**
 * 日志出口。
 *
 * <p>框架已挂上时只写框架日志——Vector/LSPosed 会把它转进 logcat 并带上 "模块包名: " 前缀；
 * 若再直接写一次 Log 就会出现每行两条。框架未挂（理论上不会发生）时才退回 logcat。
 */
public final class GcleanLog {

    private static volatile XposedInterface sXposed;
    private static volatile boolean sVerbose = true;

    private GcleanLog() {
    }

    public static void attach(XposedInterface xposed) {
        sXposed = xposed;
    }

    public static void setVerbose(boolean verbose) {
        sVerbose = verbose;
    }

    public static void i(String msg) {
        emit(Log.INFO, msg, null);
    }

    public static void d(String msg) {
        if (sVerbose) {
            emit(Log.DEBUG, msg, null);
        }
    }

    public static void w(String msg) {
        emit(Log.WARN, msg, null);
    }

    public static void e(String msg, Throwable tr) {
        emit(Log.ERROR, msg, tr);
    }

    private static void emit(int priority, String msg, Throwable tr) {
        XposedInterface x = sXposed;
        if (x != null) {
            x.log(priority, Constants.TAG, msg, tr);
            return;
        }
        switch (priority) {
            case Log.DEBUG:
                Log.d(Constants.TAG, msg);
                break;
            case Log.WARN:
                Log.w(Constants.TAG, msg);
                break;
            case Log.ERROR:
                Log.e(Constants.TAG, msg, tr);
                break;
            default:
                Log.i(Constants.TAG, msg);
                break;
        }
    }
}
