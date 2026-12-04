package dev.gclean.module;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 常量与广告位名单。
 *
 * <p>设计原则：只针对「非用户主动触发」的短剧中插广告位，激励视频/金币/看广告解锁等
 * 用户主动点击的入口一律不碰。
 */
public final class Constants {

    private Constants() {
    }

    public static final String TAG = "Gclean";

    /** 红果免费短剧 */
    public static final String PKG_HONGGUO = "com.phoenix.read";
    /** 红果免费漫剧（同一套代码基线） */
    public static final String PKG_MANJU = "com.kylin.read";

    public static final Set<String> TARGET_PACKAGES = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(PKG_HONGGUO, PKG_MANJU)));

    /** 广告位判定接口（实现类被混淆，靠 DEX 反查）。 */
    public static final String IFACE_AD_CONFIG_MANAGER = "com.dragon.read.ad.manager.NsAdConfigManagerApi";
    /** 广告能力门面，类名稳定，可作为兜底 hook 点。 */
    public static final String CLS_NS_AD_IMPL = "com.dragon.read.component.biz.impl.NsAdImpl";
    public static final String METHOD_CHECK_AD_AVAILABLE = "checkAdAvailable";

    /**
     * 竖屏中插：连续看剧、切下一集时插进来的全屏广告。
     */
    public static final String POS_SHORT_SERIES_AD = "short_series_ad";
    /**
     * 横屏中插：横屏播放器里插进来的广告。
     */
    public static final String POS_LANDSCAPE_SHORT_SERIES_AD = "landscape_short_series_ad";
    /**
     * 横屏中插（暂停/切集形态）。
     */
    public static final String POS_LANDSCAPE_SHORT_SERIES_PAUSE_AD = "landscape_short_series_pause_ad";
    /**
     * 竖屏暂停位：暂停时压在画面上的广告。
     */
    public static final String POS_SERIES_PAUSE_AD = "series_pause_ad";

    /** 中插组（默认拦截）。 */
    public static final Set<String> BLOCK_MIDROLL = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(
                    POS_SHORT_SERIES_AD,
                    POS_LANDSCAPE_SHORT_SERIES_AD,
                    POS_LANDSCAPE_SHORT_SERIES_PAUSE_AD)));

    /** 暂停位组（默认拦截，可单独关）。 */
    public static final Set<String> BLOCK_PAUSE = Collections.unmodifiableSet(
            new LinkedHashSet<>(Collections.singletonList(POS_SERIES_PAUSE_AD)));

    /** 全部拦截位置 = 中插组 + 暂停组（静态全集，实际判定看开关）。 */
    public static final Set<String> BLOCKED_POSITIONS;

    static {
        LinkedHashSet<String> all = new LinkedHashSet<>();
        all.addAll(BLOCK_MIDROLL);
        all.addAll(BLOCK_PAUSE);
        BLOCKED_POSITIONS = Collections.unmodifiableSet(all);
    }

    /** 按当前开关判断某个广告位要不要拦。 */
    public static boolean isBlocked(String position) {
        HookPrefs.refreshIfStale();
        if (HookPrefs.midroll && BLOCK_MIDROLL.contains(position)) {
            return true;
        }
        return HookPrefs.pause && BLOCK_PAUSE.contains(position);
    }

    /** 按当前开关返回需要处理的广告位。 */
    public static java.util.List<String> activePositions() {
        HookPrefs.refreshIfStale();
        java.util.ArrayList<String> list = new java.util.ArrayList<>();
        if (HookPrefs.midroll) {
            list.addAll(BLOCK_MIDROLL);
        }
        if (HookPrefs.pause) {
            list.addAll(BLOCK_PAUSE);
        }
        return list;
    }

    /**
     * 需要强制置 false 的配置字段（按字段名识别，不认类名，抗混淆）。
     */
    public static final String[] FALSE_BOOLEAN_FIELDS = {
            "shortVideoAdEnable",           // 竖屏中插总开关
            "landscapeInsertAdEnable",      // 横屏插入广告开关
            "enableMultiSeriesFlowAd",      // 连续看剧插入广告开关
    };

    /** 承载「广告位是否可用」的字段名（Map&lt;String, AdAvailableConfig&gt;）。 */
    public static final String FIELD_AD_AVAILABLE_CONFIG = "adAvailableConfig";

    /** 该 Map value 上的开关字段名。 */
    public static final String FIELD_IS_ENABLED = "isEnabled";
}
