package dev.gclean.module;

import android.os.ParcelFileDescriptor;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.libxposed.api.XposedInterface;

/**
 * 注入进程侧的配置读取。
 *
 * <p>开关由模块 App 写进「远程文件」（libxposed API 102 的 Remote File：
 * App 侧 {@code XposedService.openRemoteFile}，注入进程侧 {@code XposedModule.openRemoteFile}，
 * 两边是同一份文件，不需要 ContentProvider）。
 *
 * <p>读取做了 2 秒 TTL 惰性刷新：中插/暂停/高刷这类**持续调用**的判定点能跟着开关走；
 * 但界面净化、底部导航的 hook 只在创建时跑一次，改开关后已创建的不回炉，要重启应用。
 *
 * <h3>配置作用域</h3>
 * 红果短剧（com.phoenix.read）和红果漫剧（com.kylin.read）是两个 App，配置支持两种模式：
 * <ul>
 *   <li>{@code separate=0}（默认）：两个 App 共用 {@code shared.*} 一套配置；</li>
 *   <li>{@code separate=1}：各读各的 {@code <包名>.*}，互不影响。</li>
 * </ul>
 * 键名格式固定为 {@code <scope>.<key>}，scope 是 {@code shared} 或包名；
 * 找不到时回落到无前缀的旧键，保证老配置不丢。
 *
 * <p>为避免每次 hook 都读盘，这里做了 2 秒 TTL 的惰性刷新。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class HookPrefs {

    public static final String FILE = "gclean.conf";

    public static final String KEY_SEPARATE = "separate";
    public static final String KEY_MIDROLL = "midroll";
    public static final String KEY_PAUSE = "pause";
    public static final String KEY_REFRESH = "refresh";
    public static final String KEY_PURIFY = "purify";
    public static final String KEY_HIDE_ICON = "hide_icon";
    public static final String KEY_TABS_HIDDEN = "tabs_hidden";

    /** 共用配置的 scope 名。 */
    public static final String SCOPE_SHARED = "shared";

    /** 是否分应用配置。 */
    public static volatile boolean separate = false;

    /** 中插广告（竖屏 / 横屏 / 连播）。 */
    public static volatile boolean midroll = true;
    /** 暂停位广告。 */
    public static volatile boolean pause = true;
    /** 强制高刷（解除宿主对刷新率的锁定）。 */
    public static volatile boolean refresh = true;
    /** 界面净化：红包、金币挂件、悬浮条。 */
    public static volatile boolean purify = true;
    /** 隐藏桌面图标（只影响 launcher 入口，不影响注入）。 */
    public static volatile boolean hideIcon = false;
    /** 要隐藏的底部 tab 文案。 */
    public static final Set<String> hiddenTabs = ConcurrentHashMap.newKeySet();

    private static final long TTL_MS = 2000L;
    private static volatile long sLastCheck;
    private static volatile XposedInterface sXposed;
    private static volatile boolean sEverRead;
    private static volatile String sPackage = "";

    private HookPrefs() {
    }

    public static void attach(XposedInterface xposed) {
        sXposed = xposed;
    }

    /** 由模块入口在 onPackageReady 时告知当前进程属于哪个 App。 */
    public static void setPackage(String pkg) {
        sPackage = pkg == null ? "" : pkg;
    }

    /** 当前进程生效的 scope。 */
    public static String scope() {
        return separate && !sPackage.isEmpty() ? sPackage : SCOPE_SHARED;
    }

    /** 超过 TTL 才真正读一次文件。 */
    public static void refreshIfStale() {
        long now = SystemClock.elapsedRealtime();
        if (sEverRead && now - sLastCheck < TTL_MS) {
            return;
        }
        sLastCheck = now;
        readNow();
    }

    public static void readNow() {
        XposedInterface x = sXposed;
        if (x == null) {
            return;
        }
        Map<String, String> raw = new LinkedHashMap<>();
        try {
            ParcelFileDescriptor pfd = x.openRemoteFile(FILE);
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int eq = line.indexOf('=');
                    if (eq > 0) {
                        raw.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
                    }
                }
                sEverRead = true;
            }
        } catch (FileNotFoundException e) {
            // App 还没写过配置，用默认值
            sEverRead = true;
        } catch (Throwable t) {
            // 框架不支持远程文件时也不该影响拦截
            return;
        }
        apply(raw);
    }

    private static void apply(Map<String, String> raw) {
        // separate 是全局开关，只能读裸键：走 value() 会先按 scope() 找，
        // 而 scope() 本身依赖上一次的 separate 值，读自己的状态用自己，自引用。
        separate = "1".equals(raw.get(KEY_SEPARATE));
        midroll = bool(raw, KEY_MIDROLL, true);
        pause = bool(raw, KEY_PAUSE, true);
        refresh = bool(raw, KEY_REFRESH, true);
        purify = bool(raw, KEY_PURIFY, true);
        hideIcon = bool(raw, KEY_HIDE_ICON, false);

        hiddenTabs.clear();
        String tabs = value(raw, KEY_TABS_HIDDEN);
        if (tabs != null) {
            for (String tab : tabs.split(",")) {
                String t = tab.trim();
                if (!t.isEmpty()) {
                    hiddenTabs.add(t);
                }
            }
        }
    }

    /** 取值顺序：当前 scope → 共用 → 无前缀（兼容旧配置）。 */
    private static String value(Map<String, String> raw, String base) {
        String scoped = scope() + "." + base;
        String v = raw.get(scoped);
        if (v == null && !SCOPE_SHARED.equals(scope())) {
            v = raw.get(SCOPE_SHARED + "." + base);
        }
        if (v == null) {
            v = raw.get(base);
        }
        return v;
    }

    private static boolean bool(Map<String, String> raw, String base, boolean def) {
        String v = value(raw, base);
        return v == null ? def : "1".equals(v);
    }

    public static String summary() {
        return "scope=" + scope() + " midroll=" + midroll + " pause=" + pause
                + " refresh=" + refresh + " purify=" + purify + " tabs=" + hiddenTabs;
    }
}
