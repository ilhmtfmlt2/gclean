package dev.gclean.module;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 配置存在**宿主自己的 SharedPreferences** 里。
 *
 * <h3>为什么不用 ContentProvider</h3>
 * 模块 App 的 provider 在红果进程里根本找不到：
 * <pre>
 * E ActivityThread: Failed to find provider info for io.github.ilhmtfmlt2.gclean.config
 * </pre>
 * 这是 Android 11+ 的包可见性限制——宿主没声明要查我们的包，PackageManager 就解析不到。
 * 而宿主的 manifest 我们改不了。
 *
 * <h3>为什么这个方案可行</h3>
 * 注入代码、宿主内面板都跑在**宿主进程**里，读写宿主自己的 SharedPreferences 不需要任何权限，
 * 也不需要跨进程。remote file 只读的问题也就不存在了。
 *
 * <p>代价：配置跟着宿主走，清除宿主数据会丢。这是模块圈的常见取舍
 * （XSharedPreferences 系方案也是类似性质）。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class HostConfig {

    /** 宿主里那份配置的文件名。 */
    public static final String PREF_NAME = "gclean_conf";

    private HostConfig() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    /** 读全部配置（key = {@code <scope>.<key>}）。 */
    public static Map<String, String> readAll(Context ctx) {
        Map<String, String> map = new LinkedHashMap<>();
        if (ctx == null) {
            return map;
        }
        try {
            for (Map.Entry<String, ?> e : prefs(ctx).getAll().entrySet()) {
                Object v = e.getValue();
                map.put(e.getKey(), v == null ? "" : String.valueOf(v));
            }
        } catch (Throwable ignored) {
            // 读不到就按空配置走（全部默认开启）
        }
        return map;
    }

    public static boolean put(Context ctx, String key, String value) {
        if (ctx == null) {
            return false;
        }
        try {
            return prefs(ctx).edit().putString(key, value).commit();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean putAll(Context ctx, Map<String, String> values) {
        if (ctx == null) {
            return false;
        }
        try {
            SharedPreferences.Editor ed = prefs(ctx).edit();
            for (Map.Entry<String, String> e : values.entrySet()) {
                ed.putString(e.getKey(), e.getValue());
            }
            return ed.commit();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 单个键的布尔值（缺省用 def）。 */
    public static boolean getBool(Context ctx, String key, boolean def) {
        if (ctx == null) {
            return def;
        }
        try {
            String v = prefs(ctx).getString(key, null);
            return v == null ? def : "1".equals(v);
        } catch (Throwable t) {
            return def;
        }
    }
}
