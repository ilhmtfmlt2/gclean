package dev.gclean.module.hooks;

import java.lang.reflect.Method;
import java.net.InetAddress;

import dev.gclean.module.GcleanLog;
import dev.gclean.module.HookPrefs;
import io.github.libxposed.api.XposedInterface;

/**
 * 网络层广告拦截：广告 SDK 域名解析失败，广告静默加载不出来。
 *
 * <p>FanqieHook 的请求出口方案只观测不拦截（返回 Call/Response，短路有 NPE 风险）；
 * zen 的「广告域名 DNS 拦截」在漫剧上被验证过，照这个思路做：hook
 * {@link InetAddress#getAllByName(String)}，广告域名返回空数组，调用方收到标准
 * {@code UnknownHostException}，等同 DNS 失败——宿主对广告加载失败本来就有容错。
 *
 * <p>只拦纯广告 SDK 域名（穿山甲/巨量/字节投放域），不拦宿主主域（snssdk 等），
 * feed 广告由已有的位置层和配置层负责。开关 ad.net，默认开启。
 */
public final class NetAdBlockHook {

    /** 纯广告 SDK 域名片段。清单保守：宁可漏拦不可误杀。 */
    private static final String[] AD_HOST_FRAGMENTS = {
            "pangle.io", "pangle.cn", "pangolin", "csj.adhostsite",
            "oceanengine", "gromore",
            "ad.toutiao.com", "tad.sp.toutiao", "log-ads", "toblog",
            "adashx",
    };

    private static final java.util.Set<String> LOGGED =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    private NetAdBlockHook() {
    }

    public static int install(XposedInterface xposed, ClassLoader cl) {
        try {
            Method m = InetAddress.class.getDeclaredMethod("getAllByName", String.class);
            try {
                xposed.deoptimize(m);
            } catch (Throwable ignored) {
            }
            xposed.hook(m)
                    .setId("netadblock.dns")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object arg = chain.getArg(0);
                        String host = arg instanceof String ? (String) arg : null;
                        if (host != null && HookPrefs.isOn("ad.net") && isAdHost(host)) {
                            if (LOGGED.add(host)) {
                                GcleanLog.i("网络层: 拒绝解析广告域名 " + host);
                            }
                            return new InetAddress[0];
                        }
                        return chain.proceed();
                    });
            GcleanLog.i("网络层: 广告域名拦截已安装");
            return 1;
        } catch (Throwable t) {
            GcleanLog.d("网络层: DNS hook 失败 " + t);
            return 0;
        }
    }

    static boolean isAdHost(String host) {
        String h = host.toLowerCase();
        for (String frag : AD_HOST_FRAGMENTS) {
            if (h.contains(frag)) {
                return true;
            }
        }
        return false;
    }
}
