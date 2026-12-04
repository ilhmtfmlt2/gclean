package dev.gclean.module.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import dev.gclean.module.HookPrefs;
import dev.gclean.module.R;

/**
 * 设置页。
 *
 * <p>红果短剧和红果漫剧是两个 App，配置支持「共用一套」和「分开调」两种模式：
 * 打开「分应用配置」后，顶部可以在共用 / 红果 / 漫剧之间切换，各自写入
 * {@code <scope>.<key>}，注入进程按当前进程包名读对应那组。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public class SettingsActivity extends Activity {

    private static final String PKG_HONGGUO = "com.phoenix.read";
    private static final String PKG_KYLIN = "com.kylin.read";

    /**
     * 底栏 tab 的文案，同时也是配置里存的值。
     * 红果和漫剧的底栏不完全一样，这里列两个 App 都可能出现的；
     * 不存在的 tab 即使被写进 tabs_hidden 也不会有副作用。
     */
    private static final String[] TAB_LABELS = {
            "首页", "剧场", "商城", "福利", "我的", "书架",
    };

    private static final int BG = 0xFFF5F5F7;
    private static final int CARD = 0xFFFFFFFF;
    private static final int TITLE = 0xFF141414;
    private static final int SUB = 0xFF9A9AA0;
    private static final int LINE = 0xFFEFEFF2;
    private static final int ACCENT = 0xFF1F8A4C;
    private static final int WARN = 0xFFC0392B;
    private static final int CHIP_OFF = 0xFFEFEFF2;

    private final Map<String, Switch> mSwitches = new LinkedHashMap<>();
    private final Map<String, Switch> mTabSwitches = new LinkedHashMap<>();
    private TextView mStatus;
    private int mScrollY;
    private boolean mPolling;
    private boolean mRenderedSeparate;
    private String mRenderedScope = HookPrefs.SCOPE_SHARED;
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        SettingsStore.init();
        setContentView(build());
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 每次 onResume 都起一条轮询链会叠加，加个门闩
        if (!mPolling) {
            mPolling = true;
            pollService(0);
        }
    }

    private void pollService(int attempt) {
        boolean connected = SettingsStore.connected();
        updateStatus(connected);
        if (connected) {
            // 首帧渲染时服务可能还没绑定，配置读不到就按「共用」画了；
            // 连上之后如果实际状态不一致，重建一次，否则 chip 永远不出现。
            // 比较用「生效值」（readSeparate && multiApp）而不是原始值，
            // 否则只装一个 App 时残留的 separate=1 会让两边永远不一致、反复 reload。
            boolean effSeparate = SettingsStore.readSeparate() && installedTargets().size() >= 2;
            String scope = SettingsStore.scope();
            if (effSeparate != mRenderedSeparate || !scope.equals(mRenderedScope)) {
                mPolling = false;
                reload(true);
                return;
            }
            mPolling = false;
            bindValues();
            return;
        }
        if (attempt < 6) {
            mHandler.postDelayed(() -> pollService(attempt + 1), 300L);
        } else {
            mPolling = false;
        }
    }

    private void updateStatus(boolean connected) {
        if (mStatus == null) {
            return;
        }
        if (connected) {
            mStatus.setText("已连接 " + SettingsStore.frameworkInfo());
            mStatus.setTextColor(ACCENT);
        } else {
            mStatus.setText("未连接框架：请在 LSPosed/Vector 里启用并勾选目标应用");
            mStatus.setTextColor(WARN);
        }
        for (Switch s : mSwitches.values()) {
            s.setEnabled(connected);
        }
        for (Switch s : mTabSwitches.values()) {
            s.setEnabled(connected);
        }
    }

    private void bindValues() {
        Map<String, Boolean> values = SettingsStore.readSwitches();
        for (Map.Entry<String, Switch> e : mSwitches.entrySet()) {
            // 「分应用配置」由 scopeCard 自己管，这里不能刷 —— 它不在 readSwitches 的键里，
            // 取不到值会落到默认值，把开关强行设回去（之前那个"关不掉"的 bug）。
            if (HookPrefs.KEY_SEPARATE.equals(e.getKey())) {
                continue;
            }
            Switch s = e.getValue();
            Boolean v = values.get(e.getKey());
            s.setOnCheckedChangeListener(null);
            s.setChecked(v == null || v);
            s.setOnCheckedChangeListener(mListener);
        }
        Set<String> hidden = SettingsStore.readHiddenTabs();
        for (Map.Entry<String, Switch> e : mTabSwitches.entrySet()) {
            Switch s = e.getValue();
            s.setOnCheckedChangeListener(null);
            s.setChecked(!hidden.contains(e.getKey()));
            s.setOnCheckedChangeListener(mTabListener);
        }
        for (Switch s : mSwitches.values()) {
            s.setEnabled(SettingsStore.connected());
        }
        for (Switch s : mTabSwitches.values()) {
            s.setEnabled(SettingsStore.connected());
        }
    }

    private final CompoundButton.OnCheckedChangeListener mListener = (button, checked) -> {
        String key = (String) button.getTag();
        if (HookPrefs.KEY_SEPARATE.equals(key)) {
            if (SettingsStore.writeSeparate(checked)) {
                // 关掉就是共用；打开时不能停在"共用"，默认落到第一个已安装的包
                java.util.List<String> installed = installedTargets();
                SettingsStore.setScope(checked && !installed.isEmpty()
                        ? installed.get(0) : HookPrefs.SCOPE_SHARED);
                reload(true);
            } else {
                button.setChecked(!checked);
                Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (HookPrefs.KEY_HIDE_ICON.equals(key)) {
            // 图标是模块级的，固定写 shared.*（不随分应用 scope 变）
            // 写失败就不能动图标，否则配置和实际状态对不上
            if (SettingsStore.writeGlobalSwitch(HookPrefs.KEY_HIDE_ICON, checked)) {
                setLauncherVisible(!checked);
                Toast.makeText(this, checked ? "图标已隐藏" : "图标已恢复", Toast.LENGTH_LONG).show();
            } else {
                button.setChecked(!checked);
                Toast.makeText(this, "保存失败，图标未改动", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        boolean ok = SettingsStore.writeSwitch(key, checked);
        if (ok) {
            Toast.makeText(this, "已保存，重启应用后生效", Toast.LENGTH_SHORT).show();
        } else {
            button.setChecked(!checked); // 写不进去就把开关拨回去，别让人以为生效了
            Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show();
        }
    };

    private final CompoundButton.OnCheckedChangeListener mTabListener = (button, checked) -> {
        String label = (String) button.getTag();
        Set<String> hidden = SettingsStore.readHiddenTabs();
        if (checked) {
            hidden.remove(label);
        } else {
            hidden.add(label);
        }
        if (SettingsStore.writeHiddenTabs(hidden)) {
            // 底部 tab 在 Activity 创建时生成一次，改完必须重启
            Toast.makeText(this, label + (checked ? " 已恢复" : " 已隐藏") + "，重启应用后生效",
                    Toast.LENGTH_SHORT).show();
        } else {
            button.setChecked(!checked);
            Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show();
        }
    };

    private void setLauncherVisible(boolean visible) {
        try {
            ComponentName alias = new ComponentName(this, getPackageName() + ".LauncherAlias");
            getPackageManager().setComponentEnabledSetting(alias,
                    visible ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Throwable t) {
            Toast.makeText(this, "切换图标失败: " + t, Toast.LENGTH_LONG).show();
        }
    }

    /** 圆角按钮。 */
    private View actionButton(String label, int bg, View.OnClickListener onClick) {
        TextView btn = text(label, 15, bg == ACCENT ? 0xFFFFFFFF : TITLE, true);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(0, dp(13), 0, dp(13));

        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(dp(12));
        btn.setBackground(d);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(onClick);
        return btn;
    }

    // 生效时机统一按「重启应用后生效」提示——不区分即时/重启，既省事也不误导（模块圈通用做法）。

    /** 诊断文本：版本、框架、设备、目标应用、配置，用户可直接贴到 GitHub issue。 */
    private String diagText() {
        StringBuilder sb = new StringBuilder();
        sb.append("=== 净果 Gclean 诊断 ===\n");
        sb.append("时间: ").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                java.util.Locale.US).format(new java.util.Date())).append('\n');
        sb.append("模块: v1.0.0\n");
        sb.append("框架: ").append(SettingsStore.frameworkInfo()).append('\n');
        sb.append("设备: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" / Android ").append(Build.VERSION.RELEASE)
                .append(" (").append(Build.VERSION.SDK_INT).append(")\n");
        for (String pkg : installedTargets()) {
            sb.append(pkg.equals(PKG_HONGGUO) ? "红果短剧" : "红果漫剧").append(": ")
                    .append(appVersion(pkg)).append('\n');
        }
        sb.append('\n').append("配置:\n");
        sb.append("scope=").append(SettingsStore.scope())
                .append(" separate=").append(SettingsStore.readSeparate() ? 1 : 0).append('\n');
        for (Map.Entry<String, Boolean> e : SettingsStore.readSwitches().entrySet()) {
            sb.append(e.getKey()).append('=').append(e.getValue() ? 1 : 0).append(' ');
        }
        sb.append('\n').append("tabs_hidden=")
                .append(String.join(",", SettingsStore.readHiddenTabs())).append('\n');
        sb.append("\n抓日志: adb logcat -s Gclean\n");
        return sb.toString();
    }

    /** 复制到剪贴板，并顺手存一份到下载目录，方便附件。 */
    private void copyDiagnostics() {
        String text = diagText();
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("gclean-diag", text));
        }
        String saved = saveDiagFile(text);
        Toast.makeText(this, saved != null ? "已复制，另存到下载/" + saved : "已复制到剪贴板",
                Toast.LENGTH_LONG).show();
    }

    /** @return 文件名，失败返回 null */
    private String saveDiagFile(String text) {
        String name = "gclean-diag-" + System.currentTimeMillis() + ".txt";
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
            v.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) {
                return null;
            }
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os != null) {
                    os.write(text.getBytes(StandardCharsets.UTF_8));
                }
            }
            return name;
        } catch (Throwable t) {
            return null;
        }
    }

    private ScrollView build() {
        mSwitches.clear();
        mTabSwitches.clear();

        // 先看设备上到底装了哪些目标 App，后面所有渲染都基于它
        java.util.List<String> installed = installedTargets();
        boolean multiApp = installed.size() >= 2;
        boolean highRefresh = supportsHighRefresh();

        // 只装一个 App 时，配置里残留的 separate=1 是无效状态，就地清掉，
        // 否则 pollService 会看到「配置 true / 渲染 false」不一致而反复 reload
        if (!multiApp && SettingsStore.readSeparate()) {
            SettingsStore.writeSeparate(false);
        }

        // 分应用模式下不允许停在「共用」；关掉分应用则一定是共用；
        // scope 还得指向一个真实存在的包（卸载后残留的要纠正）
        boolean separate = SettingsStore.readSeparate() && multiApp;
        if (!separate) {
            SettingsStore.setScope(HookPrefs.SCOPE_SHARED);
        } else if (HookPrefs.SCOPE_SHARED.equals(SettingsStore.scope())
                || !installed.contains(SettingsStore.scope())) {
            SettingsStore.setScope(installed.get(0));
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> mScrollY = y);
        scroll.post(() -> scroll.scrollTo(0, mScrollY));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(24) + statusBarHeight(), dp(18), dp(28));
        scroll.addView(root);

        root.addView(header());

        mStatus = text("正在连接框架…", 12, SUB, false);
        mStatus.setPadding(0, dp(12), 0, 0);
        root.addView(mStatus);

        if (installed.isEmpty()) {
            LinearLayout none = card("目标应用");
            TextView tip = text("设备上没装红果短剧或红果漫剧，下面的开关暂时无效",
                    13, WARN, false);
            tip.setPadding(0, dp(8), 0, dp(8));
            none.addView(tip);
            root.addView(none);
            mRenderedSeparate = separate;
            mRenderedScope = SettingsStore.scope();
            return scroll;
        }

        root.addView(scopeCard(multiApp, installed));

        // 开关状态在构造时就用真实值，避免「默认值 → bindValues 纠正」那一瞬间的闪烁
        Map<String, Boolean> values = SettingsStore.readSwitches();
        Set<String> hidden = SettingsStore.readHiddenTabs();
        boolean enabled = SettingsStore.connected();

        // 广告拦截
        LinearLayout ads = card("广告拦截");
        ads.addView(switchRow("中插广告", "竖屏 / 横屏 / 连播插入",
                HookPrefs.KEY_MIDROLL, values, enabled));
        ads.addView(divider());
        ads.addView(switchRow("暂停位广告", "暂停时压在画面上的广告",
                HookPrefs.KEY_PAUSE, values, enabled));
        root.addView(ads);

        // 显示（60Hz 屏上这个开关没意义，不显示）
        if (highRefresh) {
            LinearLayout display = card("显示");
            display.addView(switchRow("强制高刷", "解除宿主对刷新率的锁定，跟随屏幕峰值",
                    HookPrefs.KEY_REFRESH, values, enabled));
            root.addView(display);
        }

        // 界面
        LinearLayout ui = card("界面");
        ui.addView(switchRow("界面净化", "红包、金币挂件、继续看悬浮球、增长条",
                HookPrefs.KEY_PURIFY, values, enabled));
        // 隐藏图标是模块级设置，跟目标 App 无关，所以不管分不分应用都显示
        ui.addView(divider());
        ui.addView(switchRow("隐藏桌面图标", "隐藏后从 LSPosed/Vector 的模块列表仍可打开",
                HookPrefs.KEY_HIDE_ICON, values, enabled));
        root.addView(ui);

        // 底部导航
        LinearLayout tabs = card("底部导航");
        for (int i = 0; i < TAB_LABELS.length; i++) {
            if (i > 0) {
                tabs.addView(divider());
            }
            tabs.addView(tabRow(TAB_LABELS[i], !hidden.contains(TAB_LABELS[i]), enabled));
        }
        root.addView(tabs);

        // 目标应用：只列装了的，没装的不占位置（chips 同理）
        LinearLayout apps = card("目标应用");
        boolean first = true;
        for (String pkg : installed) {
            if (!first) {
                apps.addView(divider());
            }
            first = false;
            apps.addView(infoRow(pkg.equals(PKG_HONGGUO) ? "红果短剧" : "红果漫剧",
                    appVersion(pkg)));
        }
        root.addView(apps);

        // 关于
        LinearLayout about = card("关于");
        about.addView(infoRow("模块版本", "v1.0.0"));
        about.addView(divider());
        about.addView(infoRow("适配版本", "红果短剧 7.2.5.32 / 7.4.7.32 实测"));
        about.addView(divider());
        about.addView(infoRow("GitHub", "github.com/ilhmtfmlt2"));
        root.addView(about);

        root.addView(actionButton("复制诊断信息", LINE, v -> copyDiagnostics()));

        TextView tip = text("改动后需重启应用生效。出问题可复制诊断信息贴到 GitHub issue",
                11, SUB, false);
        tip.setPadding(0, dp(12), 0, 0);
        root.addView(tip);

        // 存「生效值」，与 pollService 的比较口径一致（见那里的注释）
        mRenderedSeparate = separate;
        mRenderedScope = SettingsStore.scope();
        return scroll;
    }

    private LinearLayout header() {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(52), dp(52));
        ilp.rightMargin = dp(14);
        icon.setLayoutParams(ilp);
        head.addView(icon);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text("净果 v1.0.0", 21, TITLE, true));
        texts.addView(text("HarrySuta · github.com/ilhmtfmlt2", 12, SUB, false));
        head.addView(texts);
        return head;
    }

    /** 配置范围：关=共用一套；开=每个 App 各一套。只装一个 App 时不显示这个开关。 */
    private LinearLayout scopeCard(boolean multiApp, java.util.List<String> installed) {
        LinearLayout box = card("配置范围");

        if (!multiApp) {
            TextView tip = text("当前只装了一个目标应用，配置直接对它生效",
                    13, SUB, false);
            tip.setPadding(0, dp(8), 0, dp(8));
            box.addView(tip);
            return box;
        }

        boolean separate = SettingsStore.readSeparate();

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(11));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(text("分应用配置", 15, TITLE, false));
        TextView desc = text(separate
                ? "下面所有开关只作用于选中的那个 App"
                : "两个 App 共用同一套配置，改动同时生效", 12, SUB, false);
        desc.setPadding(0, dp(3), 0, 0);
        texts.addView(desc);
        row.addView(texts);

        Switch sw = new Switch(this);
        sw.setTag(HookPrefs.KEY_SEPARATE);
        sw.setChecked(separate);
        sw.setOnCheckedChangeListener(mListener);
        row.addView(sw);
        mSwitches.put(HookPrefs.KEY_SEPARATE, sw);
        box.addView(row);

        if (separate) {
            box.addView(divider());
            LinearLayout chips = new LinearLayout(this);
            chips.setOrientation(LinearLayout.HORIZONTAL);
            chips.setPadding(0, dp(12), 0, dp(12));
            // 只列装了的，卸载的 App 不该出现在这里
            for (String pkg : installed) {
                addChip(chips, pkg, pkg.equals(PKG_HONGGUO) ? "红果短剧" : "红果漫剧");
            }
            box.addView(chips);
        }
        return box;
    }

    /**
     * 重建页面。
     *
     * @param keepScroll true 保持滚动位置（刷新开关用），false 回到顶部（切配置范围用，
     *                   否则会停在下方看不到上面的变化）
     */
    private void reload(boolean keepScroll) {
        if (!keepScroll) {
            mScrollY = 0;
        }
        setContentView(build());
        mPolling = true;
        pollService(0);
    }

    private void addChip(LinearLayout parent, String scope, String label) {
        boolean selected = scope.equals(SettingsStore.scope());
        TextView chip = text(label, 13, selected ? 0xFFFFFFFF : TITLE, selected);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(14), dp(8), dp(14), dp(8));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(selected ? ACCENT : CHIP_OFF);
        bg.setCornerRadius(dp(18));
        chip.setBackground(bg);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        chip.setLayoutParams(lp);

        chip.setOnClickListener(v -> {
            SettingsStore.setScope(scope);
            reload(false);
        });
        parent.addView(chip);
    }

    private LinearLayout switchRow(String title, String desc, String key,
                                   Map<String, Boolean> values, boolean enabled) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(11));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(text(title, 15, TITLE, false));
        if (desc != null) {
            TextView d = text(desc, 12, SUB, false);
            d.setPadding(0, dp(3), 0, 0);
            texts.addView(d);
        }
        row.addView(texts);

        Boolean v = values.get(key);
        Switch sw = new Switch(this);
        sw.setTag(key);
        sw.setChecked(v == null || v);
        sw.setEnabled(enabled);
        sw.setOnCheckedChangeListener(mListener);
        row.addView(sw);
        mSwitches.put(key, sw);
        return row;
    }

    private LinearLayout tabRow(String label, boolean shown, boolean enabled) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(11));

        TextView t = text(label, 15, TITLE, false);
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(t);

        Switch sw = new Switch(this);
        sw.setTag(label);
        sw.setChecked(shown);
        sw.setEnabled(enabled);
        sw.setOnCheckedChangeListener(mTabListener);
        row.addView(sw);
        mTabSwitches.put(label, sw);
        return row;
    }

    private LinearLayout infoRow(String k, String v) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));

        TextView key = text(k, 14, TITLE, false);
        key.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(key);
        row.addView(text(v, 12, SUB, false));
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
        box.setPadding(dp(16), dp(12), dp(16), dp(8));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(14));
        box.setBackground(bg);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        box.setLayoutParams(lp);

        box.addView(text(title, 12, SUB, false));
        return box;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) {
            tv.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return tv;
    }

    private String appVersion(String pkg) {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(pkg, 0);
            return info.versionName + " (" + info.getLongVersionCode() + ")";
        } catch (Throwable t) {
            return "未安装";
        }
    }

    /** 目标 App 是否真的装在设备上。 */
    private boolean isInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 实际装了的目标应用（顺序固定：红果在前）。 */
    private java.util.List<String> installedTargets() {
        java.util.List<String> list = new java.util.ArrayList<>();
        if (isInstalled(PKG_HONGGUO)) {
            list.add(PKG_HONGGUO);
        }
        if (isInstalled(PKG_KYLIN)) {
            list.add(PKG_KYLIN);
        }
        return list;
    }

    /** 屏幕是否真的支持高刷。60Hz 设备上「强制高刷」没有意义，就不该显示。 */
    private boolean supportsHighRefresh() {
        try {
            Display d = getWindowManager().getDefaultDisplay();
            float max = 0f;
            for (Display.Mode m : d.getSupportedModes()) {
                max = Math.max(max, m.getRefreshRate());
            }
            return max > 60.5f;
        } catch (Throwable t) {
            return true; // 取不到就显示，别误隐藏
        }
    }

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
