package dev.gclean.module;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 常量、广告位清单与判定逻辑。
 *
 * <h3>为什么是「黑名单放行」而不是「白名单拦截」</h3>
 * 早期版本只拦 4 个已知位置（白名单），宿主新增一个广告位就漏一个。
 * 现在改成：**被动广告位默认全部拦，只有显式登记为「用户主动触发」的位置放行**——宿主
 * 以后新增的任何广告位都会自动被拦，不需要改代码。
 *
 * <p>两份位置清单来自于对宿主全量调用图的静态复核（参考 FanqieHook，MIT），
 * 每条都标注了调用点依据，不是靠名字猜的。
 *
 * <p>用户主动位（{@link #PRESERVED_POSITIONS}）永远放行，不受任何开关影响：
 * 那是用户点「看视频得金币」「看视频免广告」自己换来的，拦了等于断功能。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class Constants {

    private Constants() {
    }

    public static final String TAG = "Gclean";

    /**
     * 模块自身的包名与设置页类名。
     *
     * <p>注入进程用它拉起模块的设置页（长按底栏「首页」）。改 applicationId 时要同步
     * {@code module/app/build.gradle.kts} 里的值。
     */
    public static final String MODULE_PKG = "io.github.ilhmtfmlt2.gclean";
    public static final String SETTINGS_CLASS = "dev.gclean.module.ui.SettingsActivity";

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

    /**
     * 红果设置页。
     *
     * <p>{@code KmpRootSettingsActivity} 是实际生效的那个（Compose 渲染，整页一个
     * {@code ComposeView}）；{@code SettingsActivity} 是早期版本的原生 RecyclerView 实现，
     * 留着作为兼容锚点。两个都挂，谁在就插谁。
     */
    public static final String CLS_KMP_SETTINGS =
            "com.dragon.read.component.biz.impl.mine.settings.KmpRootSettingsActivity";
    public static final String CLS_HONGGUO_SETTINGS =
            "com.dragon.read.component.biz.impl.mine.settings.SettingsActivity";
    public static final String METHOD_CHECK_AD_AVAILABLE = "checkAdAvailable";

    // ───────────────────────── 广告位分类 ─────────────────────────

    /** 短剧：切集、横屏、暂停、banner。 */
    public static final String CAT_SERIES = "series";
    /** 推荐流 / 信息流里的广告卡。 */
    public static final String CAT_FEED = "feed";
    /** 开屏。 */
    public static final String CAT_SPLASH = "splash";
    /** 评论区广告。 */
    public static final String CAT_COMMENT = "comment";
    /** 故事插页、创作者广告、进度条插入。 */
    public static final String CAT_CONTENT = "content";
    /** 听书信息流 / 贴片。 */
    public static final String CAT_AUDIO = "audio";
    /** 阅读器内广告（番茄系形态；红果命中与否都无害）。 */
    public static final String CAT_READER = "reader";
    /** 宿主新增、清单里没有的位置。 */
    public static final String CAT_UNKNOWN = "unknown";

    /**
     * 被动广告位 → 分类。**只用于 UI 分组和日志**，拦截判定不看这张表。
     *
     * <p>来源：对宿主（73532 / 73732 / 73932）全量调用图做常量流分析，
     * 把真正会到达 {@code checkAdAvailable} 的 position 常量全部提取出来，
     * 再逐个调用点判定「被动展示」还是「用户主动」。
     */
    private static final Map<String, String> POSITION_CATEGORY;

    static {
        Map<String, String> m = new LinkedHashMap<>();
        // 短剧
        for (String p : new String[]{
                "short_series_ad", "landscape_short_series_ad",
                "landscape_short_series_pause_ad", "series_pause_ad", "short_series_banner"}) {
            m.put(p, CAT_SERIES);
        }
        // 推荐流
        m.put("recommend_video", CAT_FEED);
        // 开屏
        m.put("splash_ad", CAT_SPLASH);
        // 评论区
        for (String p : new String[]{"comment_list_ad", "series_comment_ad"}) {
            m.put(p, CAT_COMMENT);
        }
        // 故事插页 / 创作者 / 短视频进度条
        for (String p : new String[]{"story_ad", "creator_ad", "processed_ad"}) {
            m.put(p, CAT_CONTENT);
        }
        // 听书
        for (String p : new String[]{"audio_info_flow_ad", "audio_patch_ad"}) {
            m.put(p, CAT_AUDIO);
        }
        // 阅读器
        for (String p : new String[]{
                "page_front_ad", "page_middle_ad", "page_end_ad", "reader_banner",
                "reader_text_link_ad", "reader_disconnected_ad", "reader_ad_for_sati",
                "video_reader_ad"}) {
            m.put(p, CAT_READER);
        }
        POSITION_CATEGORY = Collections.unmodifiableMap(m);
    }

    /**
     * 用户主动触发的激励 / 金币广告位 —— **永远放行**。
     *
     * <p>判据是调用点证据，不是名字：这些位置都是由「看视频得金币」「看视频免广告」
     * 「看视频解锁章节」这类用户点击进入的流程发起。放行后宿主的发奖流程照原样跑，
     * 发不发奖仍由服务端校验。
     */
    public static final Set<String> PRESERVED_POSITIONS = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(
                    // 金币弹窗 / 听书激励 / 礼包 / 催更
                    "reader_gold_coin_popup",
                    "video_tts_ad",
                    "video_voice_ad",
                    "video_reward_gift_ad",
                    "video_reader_end_urge_update",
                    // AB 表里的金币 / 奖励位
                    "gold_coin_reward_box_other",
                    "gold_coin_reward_box_welfare",
                    "gold_coin_reward_dialog_ad_audio_page",
                    "gold_coin_reward_dialog_ad_general",
                    "gold_coin_reward_dialog_ad_open_treasure",
                    "video_gold_coin_reward_dialog_audio_page",
                    "video_gold_coin_reward_dialog_general",
                    "video_gold_coin_reward_dialog_open_treasure",
                    "listen_coin",
                    "video_coin_ad",
                    // 「看视频解锁 / 换取某功能」的用户主动流程
                    "video_chapter_front",
                    "video_chapter_middle",
                    "video_book_download",
                    "video_comic_book_download",
                    "video_reader_ad_free_dialog",
                    "video_reader_auto_page_turn",
                    "video_reader_offline_reading",
                    "video_reading_latest_chapter",
                    "video_short_story")));

    /** 全部被动广告位（清单，仅用于展示与统计）。 */
    public static final Set<String> PASSIVE_POSITIONS =
            Collections.unmodifiableSet(new LinkedHashSet<>(POSITION_CATEGORY.keySet()));

    /** 某个位置属于哪个分类（未知位置返回 {@link #CAT_UNKNOWN}）。 */
    public static String categoryOf(String position) {
        String cat = POSITION_CATEGORY.get(position);
        return cat == null ? CAT_UNKNOWN : cat;
    }

    /**
     * 是否拦截这个广告位。
     *
     * <p>规则：空值放行 → 用户主动位放行 → 其余按分类开关判断（未知位置归 unknown）。
     */
    public static boolean shouldBlock(String position) {
        if (position == null || position.isEmpty()) {
            return false;
        }
        if (PRESERVED_POSITIONS.contains(position)) {
            return false;
        }
        HookPrefs.refreshIfStale();
        return HookPrefs.isOn("ad." + categoryOf(position));
    }

    // ───────────────────────── 配置字段改写 ─────────────────────────

    /**
     * 需要强制置 false 的配置字段（按字段名识别，不认类名，抗混淆）。
     * 作为位置过滤的第二道保险：位置层漏了，配置层还能拦住。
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
