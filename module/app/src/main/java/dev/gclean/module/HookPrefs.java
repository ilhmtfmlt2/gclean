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
 * <h3>细粒度开关</h3>
 * 不再用「中插广告 / 界面净化」这种粗粒度总开关，而是每个广告位、每个挂件一个 key：
 * <pre>
 * ad.short_series_ad=1
 * ad.series_pause_ad=1
 * ad.shortVideoAdEnable=1
 * purify.pendant=1
 * purify.growth.m=1
 * </pre>
 * 好处是能单独关掉某一项而不影响其它，也方便按能力探测结果只显示真支持的项。
 *
 * <h3>配置作用域</h3>
 * 红果短剧（com.phoenix.read）和红果漫剧（com.kylin.read）是两个 App，配置支持两种模式：
 * {@code separate=0}（默认）共用 {@code shared.*}；{@code separate=1} 各读各的 {@code <包名>.*}。
 * 键名格式 {@code <scope>.<key>}，读取顺序：当前 scope → {@code shared} → 无前缀旧键。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class HookPrefs {

    public static final String FILE = "gclean.conf";

    public static final String KEY_SEPARATE = "separate";
    public static final String KEY_TABS_HIDDEN = "tabs_hidden";
    public static final String KEY_REFRESH = "refresh";
    public static final String KEY_HIDE_ICON = "hide_icon";

    /** 共用配置的 scope 名。 */
    public static final String SCOPE_SHARED = "shared";

    /** 全部细粒度开关的 key。缺失时默认开启（保持既有行为）。 */
    public static final String[] SWITCH_KEYS = {
            // 广告位（位置层拦截）——按广告类别，不按技术实现
            "ad.series",     // 短剧：切集 / 横屏 / 暂停 / banner
            "ad.feed",       // 推荐流广告卡
            "ad.splash",     // 开屏
            "ad.comment",    // 评论区
            "ad.content",    // 故事插页 / 创作者 / 进度条
            "ad.audio",      // 听书
            "ad.reader",     // 阅读器（番茄系形态，红果命中与否都无害）
            "ad.unknown",    // 宿主新增、清单里没有的位置
            // 广告配置字段（配置层改写，第二道保险）
            "ad.shortVideoAdEnable",
            "ad.landscapeInsertAdEnable",
            "ad.enableMultiSeriesFlowAd",
            // 界面净化
            "purify.pendant",
            "purify.pendantTips",
            "purify.mainFloat",
            "purify.continueBall",
            "purify.growth.m",
            "purify.growth.cash",
            // 显示（跟 scope 走：红果可能锁 60，漫剧不一定）
            KEY_REFRESH,
    };

    /** 是否分应用配置。 */
    public static volatile boolean separate = false;
    /** 强制高刷。 */
    public static volatile boolean refresh = true;
    /** 隐藏桌面图标。 */
    public static volatile boolean hideIcon = false;
    /** 要隐藏的底部 tab 文案。 */
    public static final Set<String> hiddenTabs = ConcurrentHashMap.newKeySet();

    /** 细粒度开关快照（key → 是否开启）。 */
    public static final Map<String, Boolean> switches = new ConcurrentHashMap<>();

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

    /** 某个细粒度开关是否开启（缺失默认开）。 */
    public static boolean isOn(String key) {
        Boolean v = switches.get(key);
        return v == null || v;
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
            sEverRead = true;
        } catch (Throwable t) {
            return;
        }
        apply(raw);
    }

    private static void apply(Map<String, String> raw) {
        // separate 是全局开关，只能读裸键（走 value() 会用上一次的 separate 值，自引用）
        separate = "1".equals(raw.get(KEY_SEPARATE));
        refresh = bool(raw, KEY_REFRESH, true);
        hideIcon = bool(raw, KEY_HIDE_ICON, false);

        for (String key : SWITCH_KEYS) {
            switches.put(key, bool(raw, key, true));
        }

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
        int on = 0;
        for (Boolean v : switches.values()) {
            if (v) {
                on++;
            }
        }
        return "scope=" + scope() + " switches=" + on + "/" + SWITCH_KEYS.length
                + " refresh=" + refresh + " tabs=" + hiddenTabs;
    }
}
