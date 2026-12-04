package dev.gclean.module.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import dev.gclean.module.CapabilityProbe;
import dev.gclean.module.GcleanLog;
import dev.gclean.module.HookPrefs;

/**
 * 模块自身的 Activity：**只做状态展示与诊断，不提供任何功能开关**。
 *
 * <p>所有净化配置都在宿主 App 内完成——红果/漫剧的「我的 → 设置 → 净果设置」。
 * 这样只有一处可改，不会出现"模块里关了、宿主里还开着"的两套状态。
 *
 * <p>唯一保留的开关是「隐藏桌面图标」，它是模块自己的存在方式，不属于功能配置。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public class SettingsActivity extends Activity {

    private static final String PKG_HONGGUO = "com.phoenix.read";
    private static final String PKG_KYLIN = "com.kylin.read";

    private static final int BG = 0xFFF5F5F7;
    private static final int CARD = 0xFFFFFFFF;
    private static final int TITLE = 0xFF141414;
    private static final int SUB = 0xFF9A9AA0;
    private static final int LINE = 0xFFEFEFF2;
    private static final int ACCENT = 0xFF1F8A4C;
    private static final int WARN = 0xFFC0392B;

    private TextView mStatus;
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SettingsStore.init(this);
        setContentView(build());
        pollService(0);
    }

    @Override
    protected void onDestroy() {
        mHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ───────────────────────── 服务状态 ─────────────────────────

    private void pollService(int attempt) {
        if (isFinishing()) {
            return;
        }
        boolean connected = SettingsStore.connected();
        updateStatus(connected);
        if (!connected && attempt < 20) {
            mHandler.postDelayed(() -> pollService(attempt + 1), 250);
        }
    }

    private void updateStatus(boolean connected) {
        if (mStatus == null) {
            return;
        }
        mStatus.setText(connected ? "框架已连接 · " + SettingsStore.frameworkInfo() : "框架未连接");
        mStatus.setTextColor(connected ? ACCENT : WARN);
    }

    // ───────────────────────── 页面 ─────────────────────────

    private ScrollView build() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(24), dp(18), dp(28));
        scroll.addView(root);

        TextView title = text("净果 Gclean", 24, TITLE, true);
        root.addView(title);

        mStatus = text("正在连接框架…", 12, SUB, false);
        mStatus.setPadding(0, dp(6), 0, dp(18));
        root.addView(mStatus);

        // 配置入口说明——这是本页的核心，告诉用户去哪改
        LinearLayout guide = card("配置入口");
        guide.addView(infoRow("红果短剧", "我的 → 设置 → 净果设置"));
        guide.addView(divider());
        guide.addView(infoRow("红果漫剧", "我的 → 设置 → 净果设置"));
        TextView tip = text("开关都在 App 内，模块这边不再提供配置，避免两边状态不一致。",
                11, SUB, false);
        tip.setPadding(0, dp(12), 0, 0);
        guide.addView(tip);
        root.addView(guide);

        // 目标应用与版本
        LinearLayout apps = card("作用域应用");
        List<String> installed = installedTargets();
        if (installed.isEmpty()) {
            apps.addView(infoRow("未检测到", "红果短剧 / 红果漫剧都没装"));
        } else {
            for (int i = 0; i < installed.size(); i++) {
                String pkg = installed.get(i);
                if (i > 0) {
                    apps.addView(divider());
                }
                apps.addView(infoRow(labelOf(pkg), appVersion(pkg)));
            }
        }
        root.addView(apps);

        // 能力探测（排查用）。**必须放后台**——扫两个 APK 的 dex 是重活，
        // 在 UI 线程做会把模块自己的设置页卡住（表现为"打开就卡一下"）。
        LinearLayout caps = card("能力探测");
        final java.util.List<TextView> capViews = new ArrayList<>();
        boolean first = true;
        for (String[] entry : new String[][]{{PKG_HONGGUO, "红果短剧"}, {PKG_KYLIN, "红果漫剧"}}) {
            if (!isInstalled(entry[0])) {
                continue;
            }
            if (!first) {
                caps.addView(divider());
            }
            first = false;
            TextView v = new TextView(this);
            v.setText("探测中…");
            v.setTextSize(13);
            v.setTextColor(SUB);
            v.setGravity(Gravity.END);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(11), 0, dp(11));
            TextView k = text(entry[1], 14, TITLE, false);
            k.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(k);
            row.addView(v);
            caps.addView(row);
            capViews.add(v);
        }
        if (first) {
            caps.addView(infoRow("—", "装好应用后再看"));
        }
        root.addView(caps);
        final List<String> capPkgs = installedTargets();
        if (!capPkgs.isEmpty()) {
            new Thread(() -> {
                final java.util.List<String> results = new ArrayList<>();
                for (String pkg : capPkgs) {
                    results.add(capSummary(pkg));
                }
                runOnUiThread(() -> {
                    for (int i = 0; i < capViews.size() && i < results.size(); i++) {
                        capViews.get(i).setText(results.get(i));
                    }
                });
            }, "gclean-capprobe").start();
        }

        // 隐藏图标：模块自身的存在方式，不算功能配置
        LinearLayout misc = card("模块");
        misc.addView(switchRow());
        misc.addView(divider());
        misc.addView(infoRow("版本", "v1.0.0"));
        misc.addView(divider());
        misc.addView(infoRow("GitHub", "github.com/ilhmtfmlt2"));
        root.addView(misc);

        root.addView(actionButton("复制诊断信息", v -> copyDiagnostics()));

        TextView foot = text("出问题时复制诊断信息贴到 GitHub issue", 11, SUB, false);
        foot.setPadding(0, dp(14), 0, 0);
        root.addView(foot);
        return scroll;
    }

    /** 能力探测摘要：支持的项数 / 总项数。 */
    private String capSummary(String pkg) {
        try {
            Map<String, Boolean> caps = CapabilityProbe.probe(this, pkg);
            int ok = 0;
            for (Boolean v : caps.values()) {
                if (Boolean.TRUE.equals(v)) {
                    ok++;
                }
            }
            return ok + " / " + caps.size() + " 项功能可用";
        } catch (Throwable t) {
            return "探测失败";
        }
    }

    private LinearLayout switchRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(text("隐藏桌面图标", 15, TITLE, false));
        TextView d = text("隐藏后仍可从 LSPosed / Vector 的模块列表进入", 11, SUB, false);
        d.setPadding(0, dp(3), 0, 0);
        texts.addView(d);
        row.addView(texts);

        boolean hidden = !isLauncherEnabled();
        Switch sw = new Switch(this);
        sw.setChecked(hidden);
        sw.setOnCheckedChangeListener((button, checked) -> {
            if (setLauncherVisible(!checked)) {
                Toast.makeText(this, checked ? "已隐藏桌面图标" : "已恢复桌面图标",
                        Toast.LENGTH_SHORT).show();
            } else {
                button.setChecked(!checked);
                Toast.makeText(this, "切换失败", Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(sw);
        return row;
    }

    // ───────────────────────── 桌面图标 ─────────────────────────

    private boolean isLauncherEnabled() {
        try {
            ComponentName alias = new ComponentName(this, getPackageName() + ".LauncherAlias");
            int state = getPackageManager().getComponentEnabledSetting(alias);
            return state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        } catch (Throwable t) {
            return true;
        }
    }

    private boolean setLauncherVisible(boolean visible) {
        try {
            ComponentName alias = new ComponentName(this, getPackageName() + ".LauncherAlias");
            getPackageManager().setComponentEnabledSetting(alias,
                    visible ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // ───────────────────────── 诊断 ─────────────────────────

    private void copyDiagnostics() {
        String text = diagText();
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("gclean-diag", text));
            }
        } catch (Throwable ignored) {
            // 剪贴板不可用也继续提示
        }
        Toast.makeText(this, "诊断信息已复制", Toast.LENGTH_SHORT).show();
    }

    private String diagText() {
        StringBuilder sb = new StringBuilder("=== 净果 Gclean 诊断 ===\n");
        sb.append("模块: v1.0.0\n");
        sb.append("框架: ").append(SettingsStore.frameworkInfo()).append('\n');
        sb.append("设备: ").append(android.os.Build.MANUFACTURER).append(' ')
                .append(android.os.Build.MODEL)
                .append(" / Android ").append(android.os.Build.VERSION.RELEASE)
                .append(" (").append(android.os.Build.VERSION.SDK_INT).append(")\n");
        sb.append("\n作用域应用:\n");
        List<String> installed = installedTargets();
        if (installed.isEmpty()) {
            sb.append("  （未检测到红果短剧/漫剧）\n");
        } else {
            for (String pkg : installed) {
                sb.append("  ").append(labelOf(pkg)).append(' ').append(appVersion(pkg)).append('\n');
            }
        }
        sb.append("\n能力探测:\n");
        for (String[] entry : new String[][]{{PKG_HONGGUO, "短剧"}, {PKG_KYLIN, "漫剧"}}) {
            if (!isInstalled(entry[0])) {
                continue;
            }
            sb.append("  [").append(entry[1]).append("]\n");
            Map<String, Boolean> caps = CapabilityProbe.probe(this, entry[0]);
            for (Map.Entry<String, Boolean> e : caps.entrySet()) {
                sb.append("    ").append(e.getKey()).append('=')
                        .append(e.getValue() ? 1 : 0).append('\n');
            }
        }
        // 自检：UI 上有、但 HookPrefs 没登记的 key（会导致"开关按了没反应"）
        java.util.List<String> missing = dev.gclean.module.UiSchema.unregisteredKeys();
        if (!missing.isEmpty()) {
            sb.append("\n⚠ 未登记的开关 key（开关会失效）:\n");
            for (String k : missing) {
                sb.append("  ").append(k).append('\n');
            }
        }
        sb.append("\n配置位置: 宿主私有目录 shared_prefs/gclean_conf.xml\n");
        sb.append("（用 root 查看，或在宿主设置页里改）\n");
        return sb.toString();
    }

    // ───────────────────────── 小工具 ─────────────────────────

    private List<String> installedTargets() {
        List<String> list = new ArrayList<>();
        if (isInstalled(PKG_HONGGUO)) {
            list.add(PKG_HONGGUO);
        }
        if (isInstalled(PKG_KYLIN)) {
            list.add(PKG_KYLIN);
        }
        return list;
    }

    private boolean isInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private String labelOf(String pkg) {
        return PKG_HONGGUO.equals(pkg) ? "红果短剧" : "红果漫剧";
    }

    private String appVersion(String pkg) {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(pkg, 0);
            return info.versionName != null ? info.versionName : "未知";
        } catch (Throwable t) {
            return "未安装";
        }
    }

    private LinearLayout infoRow(String key, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(11));

        TextView k = text(key, 14, TITLE, false);
        k.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(k);

        TextView v = text(value, 13, SUB, false);
        v.setGravity(Gravity.END);
        row.addView(v);
        return row;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return v;
    }

    private LinearLayout card(String title) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(CARD, dp(14)));
        box.setPadding(dp(16), dp(14), dp(16), dp(10));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        box.setLayoutParams(lp);

        if (title != null) {
            TextView t = text(title, 12, SUB, true);
            t.setPadding(0, 0, 0, dp(4));
            box.addView(t);
        }
        return box;
    }

    private View actionButton(String label, View.OnClickListener onClick) {
        TextView btn = text(label, 15, 0xFFFFFFFF, true);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(0, dp(13), 0, dp(13));
        btn.setBackground(round(ACCENT, dp(12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(onClick);
        return btn;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return t;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
