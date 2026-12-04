package dev.gclean.module;

import android.content.Context;
import android.content.pm.ApplicationInfo;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 能力探测：扫宿主 APK 的 dex，判断哪些功能在当前版本上真的可用。
 *
 * <p>不做硬编码的"支持/不支持"假设——宿主升级把类删了，这里就能探出来，
 * UI 相应隐藏该功能，而不是给用户一个按了没反应的开关。
 *
 * <p>实现方式是**字节包含**（类名字符串是否出现在 dex 里），不解析结构：
 * 只为回答"这类存在吗"，够用且比完整解析快一个量级。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class CapabilityProbe {

    private CapabilityProbe() {
    }

    /** 能力名 → 是否可用。能力名同时也是 UI 显示开关的依据。 */
    public static final String CAP_AD_GATE = "ad.gate";
    public static final String CAP_AD_CONFIG = "ad.config";
    public static final String CAP_TABS = "tabs";
    public static final String CAP_PURIFY_PENDANT = "purify.pendant";
    public static final String CAP_PURIFY_PENDANT_TIPS = "purify.pendantTips";
    public static final String CAP_PURIFY_MAIN_FLOAT = "purify.mainFloat";
    public static final String CAP_PURIFY_CONTINUE_BALL = "purify.continueBall";
    public static final String CAP_PURIFY_GROWTH_M = "purify.growth.m";
    public static final String CAP_PURIFY_GROWTH_CASH = "purify.growth.cash";

    /**
     * 能力锚点：能力名 → 判定它存在所需的类名（在 dex 里能搜到就认为可用）。
     * 类名取自 7.4.7.32 实测，宿主改名会探出来（该能力自动隐藏）。
     */
    private static final String[][] CAP_ANCHORS = {
            {CAP_AD_GATE, "com.dragon.read.component.biz.impl.NsAdImpl"},
            {CAP_AD_CONFIG, "com.google.gson.Gson"},
            {CAP_TABS, "com.dragon.read.widget.BottomTabBarLayout"},
            {CAP_PURIFY_PENDANT, "com.bytedance.ug.sdk.kmp.novel.pendant.manager.PendantController"},
            {CAP_PURIFY_PENDANT_TIPS, "com.bytedance.ug.sdk.novel.pendant.PendantFloatTipsServiceImpl"},
            {CAP_PURIFY_MAIN_FLOAT, "com.dragon.read.pages.main.z"},
            {CAP_PURIFY_CONTINUE_BALL, "com.dragon.read.kmp.bookmall.floatview.FloatViewShowManager"},
            {CAP_PURIFY_GROWTH_M, "com.dragon.read.polaris.cold.start.l"},
            {CAP_PURIFY_GROWTH_CASH, "com.dragon.read.polaris.cold.start.l"},
    };

    /**
     * 探测目标包的能力。
     *
     * <p>**按包分别缓存**——红果和漫剧的类不一定一样，只缓存一个会让另一个的探测结果串味。
     */
    /**
     * 按能力 key 拿到锚点类名，供**注入进程**用 {@code Class.forName} 判能力。
     *
     * <p>注入进程里扫不了 APK（那是模块 App 的事），但它在宿主进程内，
     * 直接 {@code Class.forName} 比扫 dex 更快也更准——类真能加载才算支持。
     *
     * @return 类名；该能力没有锚点（无条件可用）时返回 null
     */
    public static String anchorClass(String capKey) {
        for (String[] entry : CAP_ANCHORS) {
            if (entry[0].equals(capKey)) {
                return entry[1];
            }
        }
        return null;
    }

    public static synchronized Map<String, Boolean> probe(Context ctx, String pkg) {
        Map<String, Boolean> hit = sCache.get(pkg);
        if (hit != null) {
            return hit;
        }
        Map<String, Boolean> caps = new LinkedHashMap<>();
        boolean[] found = scanApk(ctx, pkg);
        for (int i = 0; i < CAP_ANCHORS.length; i++) {
            caps.put(CAP_ANCHORS[i][0], found[i]);
        }
        Map<String, Boolean> out = Collections.unmodifiableMap(caps);
        sCache.put(pkg, out);
        return out;
    }

    private static final Map<String, Map<String, Boolean>> sCache = new ConcurrentHashMap<>();

    /** 扫一遍 dex，返回每个锚点类是否被找到。 */
    private static boolean[] scanApk(Context ctx, String pkg) {
        boolean[] found = new boolean[CAP_ANCHORS.length];
        String apkPath;
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            apkPath = ai.sourceDir;
        } catch (Throwable t) {
            return found;
        }
        File apk = new File(apkPath);
        if (!apk.isFile()) {
            return found;
        }
        // 把每个锚点类名转成 dex 描述符形式（Lcom/foo/Bar;），搜起来准
        byte[][] needles = new byte[CAP_ANCHORS.length][];
        int remaining = CAP_ANCHORS.length;
        for (int i = 0; i < CAP_ANCHORS.length; i++) {
            String desc = "L" + CAP_ANCHORS[i][1].replace('.', '/') + ";";
            needles[i] = desc.getBytes(StandardCharsets.US_ASCII);
        }

        try (ZipFile zip = new ZipFile(apk)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements() && remaining > 0) {
                ZipEntry e = entries.nextElement();
                String name = e.getName();
                if (!name.endsWith(".dex")) {
                    continue;
                }
                byte[] data = readAll(zip.getInputStream(e), (int) e.getSize());
                if (data == null) {
                    continue;
                }
                for (int i = 0; i < needles.length; i++) {
                    if (!found[i] && contains(data, needles[i])) {
                        found[i] = true;
                        remaining--;
                    }
                }
            }
        } catch (Throwable ignored) {
            // 探测失败按"不支持"处理，UI 会隐藏对应项，不影响已支持的功能
        }
        return found;
    }

    private static boolean contains(byte[] data, byte[] needle) {
        if (needle.length == 0 || data.length < needle.length) {
            return false;
        }
        outer:
        for (int i = 0; i <= data.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (data[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static byte[] readAll(InputStream in, int size) {
        try (InputStream s = in) {
            int cap = size > 0 ? size : 65536;
            byte[] buf = new byte[cap];
            int len = 0;
            int n;
            while ((n = s.read(buf, len, buf.length - len)) > 0) {
                len += n;
                if (len == buf.length) {
                    byte[] bigger = new byte[buf.length * 2];
                    System.arraycopy(buf, 0, bigger, 0, len);
                    buf = bigger;
                }
            }
            byte[] out = new byte[len];
            System.arraycopy(buf, 0, out, 0, len);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }
}
