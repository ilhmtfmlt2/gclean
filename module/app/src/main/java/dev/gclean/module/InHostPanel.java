package dev.gclean.module;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.content.Intent;
import android.widget.TextView;
import android.widget.Toast;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 在**宿主进程内**弹出的设置面板。
 *
 * <p>这就是抖X 那类模块的做法：入口在宿主里，点开直接在宿主里出开关，不跳转到模块 App。
 * 面板用宿主的 Activity 当 Context 建 {@link Dialog}，内容全部代码构建（不依赖模块资源），
 * 所以宿主不需要认识我们的 APK。
 *
 * <p>配置读写走 {@link ConfigProvider}（ContentResolver.call）——注入进程的 remote file 只读，
 * 只有这条路能改。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class InHostPanel {

    private static final int BG = 0xFFFFFFFF;
    private static final int TITLE = 0xFF141414;
    private static final int SUB = 0xFF9A9AA0;
    private static final int LINE = 0xFFEFEFF2;
    private static final int ACCENT = 0xFF1F8A4C;

    /**
     * 配色。照抄红果综合模块的 panelPalette（MIT）——它能把自绘面板做得像宿主，
     * 靠的就是这套深浅色 token 和下面的 Switch 轨道色。
     */
    private static final class Palette {
        int page;
        int surface;
        int text;
        int textSecondary;
        int accent;
        int accentSoft;
        int divider;
        int switchOffThumb;
        int switchOffTrack;
        int switchOnTrack;

        static Palette of(Context ctx) {
            Palette p = new Palette();
            boolean night;
            try {
                night = (ctx.getResources().getConfiguration().uiMode & 0x30) == 0x20;
            } catch (Throwable t) {
                night = false;
            }
            if (night) {
                p.page = rgb(15, 17, 20);
                p.surface = rgb(25, 28, 32);
                p.text = rgb(245, 247, 250);
                p.textSecondary = rgb(167, 175, 186);
                p.accent = rgb(255, 107, 74);
                p.accentSoft = rgb(52, 35, 31);
                p.divider = argb(30, 255, 255, 255);
                p.switchOffThumb = rgb(210, 214, 220);
                p.switchOffTrack = rgb(84, 90, 99);
                p.switchOnTrack = rgb(151, 72, 55);
            } else {
                p.page = rgb(246, 247, 249);
                p.surface = rgb(255, 255, 255);
                p.text = rgb(23, 25, 28);
                p.textSecondary = rgb(91, 99, 111);
                p.accent = rgb(255, 90, 60);
                p.accentSoft = rgb(255, 237, 232);
                p.divider = argb(20, 0, 0, 0);
                p.switchOffThumb = rgb(247, 247, 248);
                p.switchOffTrack = rgb(194, 199, 206);
                p.switchOnTrack = rgb(255, 168, 150);
            }
            return p;
        }

        private static int rgb(int r, int g, int b) {
            return 0xFF000000 | (r << 16) | (g << 8) | b;
        }

        private static int argb(int a, int r, int g, int b) {
            return (a << 24) | (r << 16) | (g << 8) | b;
        }
    }

    /** {分组名, 副标题, "key|标题", ...} */
    private static final String[][] SECTIONS = {
            {"广告拦截", "切集 · 横屏 · 暂停 · 推荐流 · 开屏",
                    "ad.series|拦截短剧广告",
                    "ad.feed|拦截推荐流广告",
                    "ad.splash|拦截开屏广告",
                    "ad.comment|拦截评论区广告",
                    "ad.content|拦截内容广告",
                    "ad.audio|拦截听书广告",
                    "ad.reader|拦截阅读器广告",
                    "ad.unknown|拦截未知广告位"},
            {"界面净化", "红包挂件 · 弹窗 · 悬浮球 · 提现条",
                    "purify.pendant|屏蔽金币红包挂件",
                    "purify.mainFloat|屏蔽首页弹窗",
                    "purify.continueBall|屏蔽继续观看悬浮球",
                    "purify.growth.m|屏蔽提现引导条"},
            {"底部导航", "勾选即隐藏",
                    "tab:首页|隐藏首页",
                    "tab:剧场|隐藏剧场",
                    "tab:商城|隐藏商城",
                    "tab:福利|隐藏福利",
                    "tab:我的|隐藏我的",
                    "tab:书架|隐藏书架"},
            {"显示", null,
                    "refresh|强制高刷"},
    };

    private InHostPanel() {
    }

    /**
     * 整页模式：把面板作为**一个真正的 Activity 页面**显示。
     *
     * <p>做法是启动宿主设置页的一个新实例（合法 Activity，有原生返回键与转场），
     * 再 hook 它的 onCreate 把内容换成我们的面板。比弹窗更像系统自带功能。
     */
    public static void openPage(Activity from) {
        if (from == null || from.isFinishing()) {
            return;
        }
        // 红果的设置页可能是 singleTop/singleTask，再 startActivity 会复用已有实例、
        // 不重新走数据源。所以除了 Intent extra，再放一个进程内标志，双保险。
        sPanelPending = true;
        sPanelAt = SystemClock.elapsedRealtime();
        try {
            Intent intent = new Intent();
            intent.setClassName(from.getPackageName(), Constants.CLS_KMP_SETTINGS);
            intent.putExtra(EXTRA_PANEL, true);
            // CLEAR_TOP 让同类页面重建，这样数据源会重新算一次
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            from.startActivity(intent);
        } catch (Throwable t) {
            sPanelPending = false;
            GcleanLog.d("整页打开失败，退回弹窗: " + t);
            show(from);
        }
    }

    private static volatile boolean sPanelPending;
    private static volatile long sPanelAt;

    /**
     * 取一次「这次要显示净果面板」的标志（取完即清除）。
     *
     * <p>5 秒内有效，防止用户正常进设置页时被误判。
     */
    public static boolean consumePanelFlag() {
        if (!sPanelPending) {
            return false;
        }
        if (SystemClock.elapsedRealtime() - sPanelAt > 5000L) {
            sPanelPending = false;
            return false;
        }
        sPanelPending = false;
        return true;
    }

    /** 整页模式用的标记：Intent 里带这个 extra 就说明是我们要接管的那一次启动。 */
    public static final String EXTRA_PANEL = "gclean.panel";

    /**
     * 构建整页面板的 View（带标题栏 + 返回）。
     *
     * @param onBack 点返回时做什么（通常是 {@code activity.finish()})
     */
    public static View buildPage(Activity activity, Runnable onBack) {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF5F5F7);
        root.setFitsSystemWindows(true);

        // 标题栏：和宿主设置页同一套观感（白底 + 左返回 + 居中标题）
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(BG);
        bar.setPadding(dp(activity, 8), dp(activity, 12), dp(activity, 8), dp(activity, 12));

        TextView back = new TextView(activity);
        back.setText("←");
        back.setTextSize(20);
        back.setTextColor(TITLE);
        back.setPadding(dp(activity, 12), dp(activity, 4), dp(activity, 12), dp(activity, 4));
        back.setOnClickListener(v -> {
            if (onBack != null) {
                onBack.run();
            }
        });
        bar.addView(back);

        TextView title = new TextView(activity);
        title.setText("净果设置");
        title.setTextSize(16);
        title.setTextColor(TITLE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(title);

        // 右侧留白，保证标题视觉居中
        View spacer = new View(activity);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(dp(activity, 44),
                dp(activity, 1)));
        bar.addView(spacer);
        root.addView(bar);

        View line = new View(activity);
        line.setBackgroundColor(LINE);
        root.addView(line, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(activity, 1))));

        ScrollView sv = new ScrollView(activity);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        sv.addView(buildContent(activity));
        root.addView(sv);
        return root;
    }

    /** 弹出面板。重复调用只保留一个。 */
    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        try {
            Dialog dialog = new Dialog(activity);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setContentView(build(activity, dialog));

            // 不做任何 window 定制：默认 Dialog 的触摸分发最可靠。
            // （之前 show 之后 setLayout 会导致窗口看得见但点不动。）
            dialog.setCanceledOnTouchOutside(true);
            dialog.show();
        } catch (Throwable t) {
            GcleanLog.d("面板弹出失败: " + t);
            Toast.makeText(activity, "净果面板打开失败", Toast.LENGTH_SHORT).show();
        }
    }

    // ───────────────────────── UI ─────────────────────────

    private static View build(Activity activity, Dialog dialog) {
        Map<String, String> conf = readAll(activity);
        Set<String> hiddenTabs = parseTabs(conf.get(HookPrefs.SCOPE_SHARED + "." + HookPrefs.KEY_TABS_HIDDEN));

        Palette p = Palette.of(activity);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = round(p.page, dp(activity, 26));
        bg.setStroke(Math.max(1, dp(activity, 1)), p.divider);
        root.setBackground(bg);
        root.setClipToOutline(true);

        // 标题栏（大标题 + 副标题，和参考项目的面板结构一致）
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(dp(activity, 20), dp(activity, 20), dp(activity, 20), dp(activity, 4));

        TextView title = new TextView(activity);
        title.setText("净果设置");
        title.setTextSize(21);
        title.setTextColor(p.text);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(title);

        TextView subtitle = new TextView(activity);
        subtitle.setText("改动后重启应用生效");
        subtitle.setTextSize(12);
        subtitle.setTextColor(p.textSecondary);
        subtitle.setPadding(0, dp(activity, 8), 0, 0);
        bar.addView(subtitle);
        root.addView(bar);

        ScrollView scroll = new ScrollView(activity);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(activity, 16), dp(activity, 16), dp(activity, 16), dp(activity, 8));
        scroll.addView(buildContent(activity));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 400));
        scroll.setLayoutParams(slp);
        root.addView(scroll);

        // 底部固定的「完成」，和参考面板一致：贴在底部、圆角、强调色底
        TextView done = new TextView(activity);
        done.setText("完成");
        done.setTextSize(14);
        done.setTextColor(p.text);
        done.setTypeface(Typeface.DEFAULT_BOLD);
        done.setGravity(Gravity.CENTER);
        done.setPadding(0, dp(activity, 14), 0, dp(activity, 14));
        done.setBackground(round(p.accentSoft, dp(activity, 16)));
        done.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(dp(activity, 16), dp(activity, 8), dp(activity, 16), dp(activity, 16));
        done.setLayoutParams(dlp);
        root.addView(done);
        return root;
    }

    /** 开关内容（弹窗与整页两种模式共用）。 */
    private static View buildContent(Activity activity) {
        Map<String, String> conf = readAll(activity);
        Set<String> hiddenTabs = parseTabs(
                conf.get(HookPrefs.SCOPE_SHARED + "." + HookPrefs.KEY_TABS_HIDDEN));

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(activity, 4), 0, dp(activity, 8));

        for (String[] section : SECTIONS) {
            content.addView(sectionHeader(activity, section[0], section[1]));
            for (int i = 2; i < section.length; i++) {
                String[] kv = section[i].split("\\|", 2);
                String key = kv[0];
                String label = kv.length > 1 ? kv[1] : key;
                boolean on = key.startsWith("tab:")
                        ? !hiddenTabs.contains(key.substring(4))
                        : isOn(conf, key);
                content.addView(switchRow(activity, key, label, on));
            }
        }

        TextView tip = new TextView(activity);
        tip.setText("改动后重启应用生效");
        tip.setTextSize(11);
        tip.setTextColor(SUB);
        tip.setPadding(dp(activity, 20), dp(activity, 8), dp(activity, 20), dp(activity, 12));
        content.addView(tip);
        return content;
    }

    private static View sectionHeader(Activity a, String name, String desc) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 20), dp(a, 14), dp(a, 20), dp(a, 6));

        TextView t = new TextView(a);
        t.setText(name);
        t.setTextSize(13);
        t.setTextColor(SUBTLE());
        t.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(t);

        if (desc != null) {
            TextView d = new TextView(a);
            d.setText(desc);
            d.setTextSize(11);
            d.setTextColor(SUB);
            d.setPadding(0, dp(a, 2), 0, 0);
            box.addView(d);
        }
        return box;
    }

    private static View switchRow(Activity a, String key, String label, boolean checked) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(a, 20), dp(a, 10), dp(a, 16), dp(a, 10));

        TextView t = new TextView(a);
        t.setText(label);
        t.setTextSize(14);
        t.setTextColor(TITLE);
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(t);

        Palette p = Palette.of(a);
        Switch sw = new Switch(a);
        sw.setChecked(checked);
        // 轨道/滑块颜色跟着宿主深浅色走，是「看起来像自带」的关键
        try {
            int[][] states = {
                    {android.R.attr.state_checked},
                    {-android.R.attr.state_checked},
            };
            sw.setThumbTintList(new ColorStateList(states,
                    new int[]{p.accent, p.switchOffThumb}));
            sw.setTrackTintList(new ColorStateList(states,
                    new int[]{p.switchOnTrack, p.switchOffTrack}));
        } catch (Throwable ignored) {
            // 某些 ROM 的 Switch 不支持 tint，保留默认样式
        }
        sw.setOnCheckedChangeListener((button, isChecked) -> {
            boolean ok = key.startsWith("tab:")
                    ? writeTab(a, key.substring(4), isChecked)
                    : write(a, key, isChecked);
            if (!ok) {
                button.setChecked(!isChecked);
                Toast.makeText(a, "保存失败", Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(sw);
        return row;
    }

    // ───────────────────────── 配置读写 ─────────────────────────

    private static Map<String, String> readAll(Context ctx) {
        return HostConfig.readAll(ctx);
    }

    /** 开关是否开着（缺省开）。 */
    private static boolean isOn(Map<String, String> conf, String key) {
        String v = conf.get(HookPrefs.SCOPE_SHARED + "." + key);
        if (v == null) {
            v = conf.get(key);
        }
        return v == null || "1".equals(v);
    }

    private static boolean write(Context ctx, String key, boolean value) {
        boolean ok = HostConfig.put(ctx, HookPrefs.SCOPE_SHARED + "." + key, value ? "1" : "0");
        GcleanLog.i("面板: " + key + " -> " + value + " ok=" + ok);
        if (ok) {
            // 立刻让内存里的开关生效，用户下次触发判定就用新值
            HookPrefs.refreshIfStale();
        }
        return ok;
    }

    /** 底部 tab：写的是 tabs_hidden 这个逗号串。 */
    private static boolean writeTab(Context ctx, String label, boolean show) {
        Map<String, String> conf = readAll(ctx);
        Set<String> hidden = parseTabs(
                conf.get(HookPrefs.SCOPE_SHARED + "." + HookPrefs.KEY_TABS_HIDDEN));
        if (show) {
            hidden.remove(label);
        } else {
            hidden.add(label);
        }
        boolean ok = HostConfig.put(ctx, HookPrefs.SCOPE_SHARED + "." + HookPrefs.KEY_TABS_HIDDEN,
                String.join(",", hidden));
        if (ok) {
            HookPrefs.refreshIfStale();
        }
        return ok;
    }

    private static Set<String> parseTabs(String raw) {
        Set<String> set = new java.util.LinkedHashSet<>();
        if (raw == null) {
            return set;
        }
        for (String s : raw.split(",")) {
            String t = s.trim();
            if (!t.isEmpty()) {
                set.add(t);
            }
        }
        return set;
    }

    // ───────────────────────── 样式小工具 ─────────────────────────

    private static int SUBTLE() {
        return 0xFF6B6B72;
    }

    private static GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private static int dp(Context ctx, int v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }
}
