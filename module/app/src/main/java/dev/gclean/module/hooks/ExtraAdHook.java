package dev.gclean.module.hooks;

import dev.gclean.module.HookPrefs;
import dev.gclean.module.GcleanLog;
import io.github.libxposed.api.XposedInterface;

/**
 * 不走 {@code checkAdAvailable} 的补充广告闸门：短剧 banner、听书。
 *
 * <p>这两类都是「开关式请求」——宿主先问一个 boolean「要不要请求这条广告」，
 * 我们再请求。和位置过滤互补：
 * <ul>
 *   <li>位置过滤管「这次展示给不给」</li>
 *   <li>这里管「连请求都不发起」，省流量也更彻底</li>
 * </ul>
 *
 * <p>只在对应分类开关开启时安装（重启应用后生效）。
 *
 * <p>实现思路参考 FanqieHook（MIT）。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class ExtraAdHook {

    private static final String CLS_NS_AD = "com.dragon.read.component.biz.impl.NsAdImpl";
    private static final String CLS_SERIES_BANNER =
            "com.dragon.read.ad.onestop.seriesbanner.config.SeriesBannerAdConfig";
    private static final String CLS_HONGGUO_BANNER =
            "com.dragon.read.ad.banner.impl.HongguoBannerServiceImpl";

    private ExtraAdHook() {
    }

    public static int install(XposedInterface xposed, ClassLoader cl) {
        int n = 0;

        // 短剧 banner：宿主侧「要不要请求 banner」的总开关
        if (HookPrefs.isOn("ad.series")) {
            n += HookUtil.hookFalse(xposed, cl, CLS_SERIES_BANNER, "enableBanner",
                    "gclean.seriesBanner.enable");
            n += HookUtil.hookFalse(xposed, cl, CLS_SERIES_BANNER, "enableSdkSettings",
                    "gclean.seriesBanner.sdk");
            // 红果专属的 banner 服务；番茄系没有这个类，找不到属于正常
            n += HookUtil.hookFalse(xposed, cl, CLS_HONGGUO_BANNER, "enableShortSeriesAdJoinRevert",
                    "gclean.seriesBanner.joinRevert");
        }

        // 听书：信息流 / 贴片
        if (HookPrefs.isOn("ad.audio")) {
            n += HookUtil.hookFalse(xposed, cl, CLS_NS_AD, "enableRequestAudioInfoFlowAd",
                    "gclean.audio.infoFlow");
            n += HookUtil.hookFalse(xposed, cl, CLS_NS_AD, "enableRequestAudioPatchAd",
                    "gclean.audio.patch");
        }

        if (n > 0) {
            GcleanLog.i("补充广告闸门: 安装 " + n + " 条 hook");
        }
        return n;
    }
}
