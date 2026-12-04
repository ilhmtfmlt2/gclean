package dev.gclean.module.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.ParcelFileDescriptor;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import dev.gclean.module.ConfigProvider;
import dev.gclean.module.HookPrefs;
import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * 模块 App 侧的远程配置读写。
 *
 * <p>文件是 key=value 纯文本，注入进程与 App 共用同一份（libxposed 的 Remote File）。
 * 键名格式 {@code <scope>.<key>}，scope 为 {@code shared} 或目标包名。
 *
 * <p>细粒度开关的 key 不带 scope（如 {@code ad.short_series_ad}），由
 * {@link HookPrefs#SWITCH_KEYS} 统一定义；读写都遵循同一套回落顺序
 * （当前 scope → shared → 无前缀旧键）。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class SettingsStore {

    /** 当前 UI 正在编辑的 scope。 */
    private static volatile String sScope = HookPrefs.SCOPE_SHARED;

    private static volatile Context sApp;
    private static volatile XposedService sService;
    private static volatile boolean sInited;

    private SettingsStore() {
    }

    public static void init(Context ctx) {
        sApp = ctx.getApplicationContext();
        if (sInited) {
            return;
        }
        sInited = true;
        XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
            @Override
            public void onServiceBind(XposedService service) {
                sService = service;
            }

            @Override
            public void onServiceDied(XposedService service) {
                if (sService == service) {
                    sService = null;
                }
            }
        });
    }

    public static boolean connected() {
        return sService != null;
    }

    public static String frameworkInfo() {
        XposedService s = sService;
        if (s == null) {
            return "未连接";
        }
        try {
            return s.getFrameworkName() + " " + s.getFrameworkVersion();
        } catch (Throwable t) {
            return "已连接";
        }
    }

    public static String scope() {
        return sScope;
    }

    public static void setScope(String scope) {
        sScope = scope == null || scope.isEmpty() ? HookPrefs.SCOPE_SHARED : scope;
    }

    /** 是否分应用配置（全局项，不带 scope 前缀）。 */
    public static boolean readSeparate() {
        String v = readRaw().get(HookPrefs.KEY_SEPARATE);
        return v != null && "1".equals(v);
    }

    public static boolean writeSeparate(boolean value) {
        Map<String, String> raw = readRaw();
        raw.put(HookPrefs.KEY_SEPARATE, value ? "1" : "0");
        return writeRaw(raw);
    }

    /**
     * 读全部开关（缺失默认开）。
     *
     * <p>**必须覆盖 UI 上出现的每一个开关**——`bindValues()` 拿这张表刷新页面，
     * 表里没有的键会被当成 false 刷掉（「强制高刷」开关曾经因此关掉后再进来又变回关）。
     */
    public static Map<String, Boolean> readSwitches() {
        Map<String, String> raw = readRaw();
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (String key : HookPrefs.SWITCH_KEYS) {
            String v = value(raw, key);
            out.put(key, v == null || "1".equals(v));
        }
        // 隐藏图标是模块级设置，固定读 shared 前缀，不跟 scope
        String hide = raw.get(HookPrefs.SCOPE_SHARED + "." + HookPrefs.KEY_HIDE_ICON);
        if (hide == null) {
            hide = raw.get(HookPrefs.KEY_HIDE_ICON);
        }
        out.put(HookPrefs.KEY_HIDE_ICON, hide != null && "1".equals(hide));
        return out;
    }

    public static boolean writeSwitch(String key, boolean value) {
        // 隐藏图标固定写 shared.*，不随分应用 scope 走
        if (HookPrefs.KEY_HIDE_ICON.equals(key)) {
            return writeGlobalSwitch(key, value);
        }
        return put(key, value ? "1" : "0");
    }

    /**
     * 写全局项（不随 scope 变），如「隐藏桌面图标」——图标是模块级的，
     * 不存在"红果的图标"和"漫剧的图标"之分，所以固定写 {@code shared.*}。
     */
    public static boolean writeGlobalSwitch(String key, boolean value) {
        Map<String, String> raw = readRaw();
        raw.put(HookPrefs.SCOPE_SHARED + "." + key, value ? "1" : "0");
        return writeRaw(raw);
    }

    public static boolean readRefresh() {
        String v = value(readRaw(), HookPrefs.KEY_REFRESH);
        return v == null || "1".equals(v);
    }

    public static boolean readHideIcon() {
        String v = value(readRaw(), HookPrefs.KEY_HIDE_ICON);
        return v != null && "1".equals(v);
    }

    public static Set<String> readHiddenTabs() {
        Set<String> set = new LinkedHashSet<>();
        String v = value(readRaw(), HookPrefs.KEY_TABS_HIDDEN);
        if (v == null) {
            return set;
        }
        for (String s : v.split(",")) {
            String t = s.trim();
            if (!t.isEmpty()) {
                set.add(t);
            }
        }
        return set;
    }

    public static boolean writeHiddenTabs(Set<String> tabs) {
        return put(HookPrefs.KEY_TABS_HIDDEN, String.join(",", tabs));
    }

    /** 写入当前 scope 下的键。 */
    private static boolean put(String base, String value) {
        Map<String, String> raw = readRaw();
        raw.put(sScope + "." + base, value);
        return writeRaw(raw);
    }

    /** 与 HookPrefs#value 一致的回落顺序。 */
    private static String value(Map<String, String> raw, String base) {
        String v = raw.get(sScope + "." + base);
        if (v == null && !HookPrefs.SCOPE_SHARED.equals(sScope)) {
            v = raw.get(HookPrefs.SCOPE_SHARED + "." + base);
        }
        if (v == null) {
            v = raw.get(base);
        }
        return v;
    }

    /**
     * 读全部配置。
     *
     * <p>**真源是模块 App 的 SharedPreferences**（宿主内的面板通过 {@link ConfigProvider}
     * 改的也是这一份）；本地为空时回落到 remote file，用于接住升级上来的老配置。
     */
    private static Map<String, String> readRaw() {
        Map<String, String> map = new LinkedHashMap<>();
        Context ctx = sApp;
        if (ctx != null) {
            for (Map.Entry<String, ?> e : prefs(ctx).getAll().entrySet()) {
                Object v = e.getValue();
                map.put(e.getKey(), v == null ? "" : String.valueOf(v));
            }
            if (!map.isEmpty()) {
                return map;
            }
        }
        String text = readText();
        if (text == null) {
            return map;
        }
        for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            map.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
        }
        return map;
    }

    private static boolean writeRaw(Map<String, String> map) {
        Context ctx = sApp;
        if (ctx == null) {
            return false;
        }
        SharedPreferences.Editor ed = prefs(ctx).edit().clear();
        for (Map.Entry<String, String> e : map.entrySet()) {
            ed.putString(e.getKey(), e.getValue());
        }
        boolean ok = ed.commit();
        if (ok) {
            // 顺手同步一份到 remote file，注入进程读 provider 失败时还有得兜
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : map.entrySet()) {
                sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
            }
            writeText(sb.toString());
        }
        return ok;
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(ConfigProvider.PREF_NAME, Context.MODE_PRIVATE);
    }

    private static String readText() {
        XposedService s = sService;
        if (s == null) {
            return null;
        }
        try {
            ParcelFileDescriptor pfd = s.openRemoteFile(HookPrefs.FILE);
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(in, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append('\n');
                }
                return sb.toString();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean writeText(String text) {
        XposedService s = sService;
        if (s == null) {
            return false;
        }
        try {
            ParcelFileDescriptor pfd = s.openRemoteFile(HookPrefs.FILE);
            try (ParcelFileDescriptor.AutoCloseOutputStream out =
                         new ParcelFileDescriptor.AutoCloseOutputStream(pfd)) {
                out.getChannel().truncate(0);
                OutputStreamWriter writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
                writer.write(text);
                writer.flush();
                out.getChannel().force(true);
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
