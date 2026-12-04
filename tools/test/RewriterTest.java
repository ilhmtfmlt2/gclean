import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.gclean.module.hooks.AdConfigRewriter;

/**
 * 离线验证 AdConfigRewriter：
 * 用与宿主同名的字段/构造器形状搭假模型，确认改写行为符合预期。
 */
public class RewriterTest {

    // ---- 假模型：字段名与宿主一致 ----

    public static class AdAvailableConfig {
        public final List<String> availableSources;
        public final boolean isEnabled;

        public AdAvailableConfig(boolean z, List<String> list) {
            this.isEnabled = z;
            this.availableSources = list;
        }

        @Override
        public String toString() {
            return "AdAvailableConfig{isEnabled=" + isEnabled + "}";
        }
    }

    public static class AdConfigModel {
        public final Map<String, AdAvailableConfig> adAvailableConfig;
        public final boolean isGlobalAdAvailable;

        public AdConfigModel(Map<String, AdAvailableConfig> map) {
            this.adAvailableConfig = map;
            this.isGlobalAdAvailable = true;
        }
    }

    public static class ShortSeriesAdConfig {
        public boolean shortVideoAdEnable = true;
        public boolean seriesBannerSwitch = true;
    }

    public static class ShortSeriesLandscapeInsertAdConfig {
        public boolean landscapeInsertAdEnable = false;
    }

    public static class SeriesAdConfig {
        public boolean enableMultiSeriesFlowAd = true;
    }

    public static class CommonAdConfig {
        public ShortSeriesAdConfig shortSeriesAdConfig = new ShortSeriesAdConfig();
        public SeriesAdConfig seriesAdConfig = new SeriesAdConfig();
        public ShortSeriesLandscapeInsertAdConfig shortSeriesLandscapeInsertAdConfig =
                new ShortSeriesLandscapeInsertAdConfig();
    }

    public static class Root {
        public CommonAdConfig commonAdConfig = new CommonAdConfig();
        public AdConfigModel adConfigModel;
        public String name = "settings";
    }

    private static int failures;

    public static void main(String[] args) {
        AdConfigRewriter rewriter = new AdConfigRewriter();
        Root root = buildRoot();

        int hits = rewriter.rewrite(root);
        check("有改写发生", hits > 0);
        check("竖屏中插关掉", !root.commonAdConfig.shortSeriesAdConfig.shortVideoAdEnable);
        check("连播插入关掉", !root.commonAdConfig.seriesAdConfig.enableMultiSeriesFlowAd);
        check("无关开关不动", root.commonAdConfig.shortSeriesAdConfig.seriesBannerSwitch);
        check("全局广告位开关不动", root.adConfigModel.isGlobalAdAvailable);

        AdAvailableConfig mid = root.adConfigModel.adAvailableConfig.get("short_series_ad");
        check("竖屏中插位置被置为不可用", mid != null && !mid.isEnabled);
        AdAvailableConfig landscape = root.adConfigModel.adAvailableConfig.get("landscape_short_series_ad");
        check("横屏中插位置被置为不可用", landscape != null && !landscape.isEnabled);
        AdAvailableConfig reward = root.adConfigModel.adAvailableConfig.get("video_reward_gift_ad");
        check("激励位保持可用", reward != null && reward.isEnabled);
        check("激励位的 source 列表保留",
                reward != null && reward.availableSources.contains("CSJ"));

        // 同一份 JSON 再解析一次也应命死
        Root again = buildRoot();
        rewriter.rewrite(again);
        check("重复解析仍然拦截",
                !again.commonAdConfig.shortSeriesAdConfig.shortVideoAdEnable);

        if (failures == 0) {
            System.out.println("全部通过");
        } else {
            System.out.println("失败 " + failures + " 项");
            System.exit(1);
        }
    }

    private static Root buildRoot() {
        Root root = new Root();
        Map<String, AdAvailableConfig> map = new LinkedHashMap<>();
        List<String> sources = new ArrayList<>();
        sources.add("CSJ");
        sources.add("Brand");
        map.put("short_series_ad", new AdAvailableConfig(true, sources));
        map.put("landscape_short_series_ad", new AdAvailableConfig(true, sources));
        map.put("series_pause_ad", new AdAvailableConfig(true, sources));
        map.put("video_reward_gift_ad", new AdAvailableConfig(true, sources));
        map.put("recommend_video", new AdAvailableConfig(true, sources));
        root.adConfigModel = new AdConfigModel(map);
        return root;
    }

    private static void check(String name, boolean ok) {
        System.out.println((ok ? "[PASS] " : "[FAIL] ") + name);
        if (!ok) {
            failures++;
        }
    }
}
