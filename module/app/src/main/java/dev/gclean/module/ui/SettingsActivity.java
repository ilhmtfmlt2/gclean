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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.gclean.module.CapabilityProbe;
import dev.gclean.module.HookPrefs;
import dev.gclean.module.R;

/**
 * 设置页：一级是分组卡片，点进去二级看该组的细粒度开关。
 *
 * <p>哪些功能显示出来不是写死的——{@link CapabilityProbe} 扫宿主 APK 判断能力，
 * 宿主把某个类删了，对应开关就自动隐藏，不会给用户一个按了没反应的东西。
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
    private static final int CHIP_OFF = 0xFFEFEFF2;

    /**
     * 广告拦截项：按**用户能感知的广告场景**分，不按技术实现分。
     *
     * <p>格式 {@code {标题, 副标题, 能力锚点, 物理 key...}}。一个 UI 开关可能对应多个物理 key
     * （位置层拦截 + 配置层改写要一起关才彻底），这是实现细节，用户不需要知道。
     */
    private static final String[][] GROUP_AD = {
            {"拦截短剧广告", "切集插播 / 横屏插入 / 暂停位 / 短剧 banner", CapabilityProbe.CAP_AD_GATE,
                    "ad.series", "ad.shortVideoAdEnable", "ad.landscapeInsertAdEnable"},
            {"拦截推荐流广告", "首页信息流里混进来的广告卡", CapabilityProbe.CAP_AD_GATE,
                    "ad.feed"},
            {"拦截开屏广告", "启动 App 时全屏展示的广告", CapabilityProbe.CAP_AD_GATE,
                    "ad.splash"},
            {"拦截评论区广告", "评论列表里插入的推广", CapabilityProbe.CAP_AD_GATE,
                    "ad.comment"},
            {"拦截内容广告", "故事插页 / 创作者广告 / 短视频进度条插入", CapabilityProbe.CAP_AD_GATE,
                    "ad.content"},
            {"拦截听书广告", "听书信息流与贴片", CapabilityProbe.CAP_AD_GATE,
                    "ad.audio"},
            {"拦截阅读器广告", "阅读页内的 banner、文字链、翻页间隙", CapabilityProbe.CAP_AD_GATE,
                    "ad.reader"},
            {"拦截未知广告位", "清单外由宿主新增的被动广告（自动兜底）", CapabilityProbe.CAP_AD_GATE,
                    "ad.unknown"},
    };

    /** 界面净化项：按用户看到的「什么东西」分。 */
    private static final String[][] GROUP_PURIFY = {
            {"屏蔽金币红包挂件", "首页和播放页浮着的金币 / 红包 / 签到入口", CapabilityProbe.CAP_PURIFY_PENDANT,
                    "purify.pendant", "purify.pendantTips"},
            {"屏蔽首页弹窗", "进首页时弹出的活动 / 福利浮层", CapabilityProbe.CAP_PURIFY_MAIN_FLOAT,
                    "purify.mainFloat"},
            {"屏蔽继续观看悬浮球", "退出播放页后浮在屏幕上的「继续观看」球", CapabilityProbe.CAP_PURIFY_CONTINUE_BALL,
                    "purify.continueBall"},
            {"屏蔽提现引导条", "冷启动时冒出来的提现 / 做任务提示", CapabilityProbe.CAP_PURIFY_GROWTH_M,
                    "purify.growth.m", "purify.growth.cash"},
    };

    private final Map<String, Switch> mSwitches = new LinkedHashMap<>();
    private final Map<String, Switch> mTabSwitches = new LinkedHashMap<>();
    private TextView mStatus;
    private int mScrollY;
    private boolean mPolling;
    private boolean mRenderedSeparate;
    private String mRenderedScope = HookPrefs.SCOPE_SHARED;
    private String mGroup;  // null = 一级页面
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        SettingsStore.init(this);
        setContentView(build());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!mPolling) {
            mPolling = true;
            pollService(0);
        }
    }

    @Override
    public void onBackPressed() {
        if (mGroup != null) {
            mGroup = null;
            reload(false);
        } else {
            super.onBackPressed();
        }
    }

    private void pollService(int attempt) {
        boolean connected = SettingsStore.connected();
        updateStatus(connected);
        if (connected) {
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
        if (mStatus != null) {
            if (connected) {
                mStatus.setText("已连接 " + SettingsStore.frameworkInfo());
                mStatus.setTextColor(ACCENT);
            } else {
                mStatus.setText("未连接框架：请在 LSPosed/Vector 里启用并勾选目标应用");
                mStatus.setTextColor(WARN);
            }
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
            String tag = e.getKey();
            if (HookPrefs.KEY_SEPARATE.equals(tag)) {
                continue;
            }
            // tag 可能是 "key1,key2" 这种多物理 key 的组合：全开才算开。
            // 表里没有的 key 说明它不归 readSwitches 管（比如分应用开关），跳过——
            // 否则会被当成 false 刷掉，表现就是"开关打开后重进又变回关"。
            boolean on = true;
            boolean managed = true;
            for (String k : tag.split(",")) {
                Boolean v = values.get(k);
                if (v == null) {
                    managed = false;
                    break;
                }
                if (!v) {
                    on = false;
                    break;
                }
            }
            if (!managed) {
                continue;
            }
            Switch s = e.getValue();
            s.setOnCheckedChangeListener(null);
            s.setChecked(on);
            s.setOnCheckedChangeListener(mListener);
        }
        Set<String> hidden = SettingsStore.readHiddenTabs();
        for (Map.Entry<String, Switch> e : mTabSwitches.entrySet()) {
            Switch s = e.getValue();
            s.setOnCheckedChangeListener(null);
            // 开关开 = 隐藏该 tab
            s.setChecked(hidden.contains(e.getKey()));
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
                List<String> installed = installedTargets();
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
            if (SettingsStore.writeGlobalSwitch(HookPrefs.KEY_HIDE_ICON, checked)) {
                setLauncherVisible(!checked);
                Toast.makeText(this, checked ? "图标已隐藏" : "图标已恢复", Toast.LENGTH_LONG).show();
            } else {
                button.setChecked(!checked);
                Toast.makeText(this, "保存失败，图标未改动", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (HookPrefs.KEY_REFRESH.equals(key)) {
            boolean ok = SettingsStore.writeSwitch(key, checked);
            Toast.makeText(this, ok ? "已保存，重启应用后生效" : "保存失败", Toast.LENGTH_SHORT).show();
            if (!ok) {
                button.setChecked(!checked);
            }
            return;
        }
        // tag 可能是多个物理 key（逗号分隔），一起写
        boolean ok = true;
        for (String k : key.split(",")) {
            ok &= SettingsStore.writeSwitch(k, checked);
        }
        if (ok) {
            Toast.makeText(this, "已保存，重启应用后生效", Toast.LENGTH_SHORT).show();
        } else {
            button.setChecked(!checked);
            Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show();
        }
    };

    /** 底部导航开关：开 = 隐藏该 tab（与文案「隐藏首页」语义一致）。 */
    private final CompoundButton.OnCheckedChangeListener mTabListener = (button, checked) -> {
        String label = (String) button.getTag();
        Set<String> hidden = SettingsStore.readHiddenTabs();
        if (checked) {
            hidden.add(label);
        } else {
            hidden.remove(label);
        }
        if (SettingsStore.writeHiddenTabs(hidden)) {
            Toast.makeText(this, label + (checked ? " 已隐藏" : " 已恢复显示") + "，重启应用后生效",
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

    private void reload(boolean keepScroll) {
        if (!keepScroll) {
            mScrollY = 0;
        }
        setContentView(build());
        mPolling = true;
        pollService(0);
    }

    // ---------- 页面构建 ----------

    private ScrollView build() {
        mSwitches.clear();
        mTabSwitches.clear();

        List<String> installed = installedTargets();
        boolean multiApp = installed.size() >= 2;
        boolean highRefresh = supportsHighRefresh();

        if (!multiApp && SettingsStore.readSeparate()) {
            SettingsStore.writeSeparate(false);
        }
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

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(16) + statusBarHeight(), dp(18), dp(28));
        scroll.addView(root);

        if (mGroup == null) {
            buildHome(root, installed, multiApp, highRefresh);
        } else {
            buildGroup(root);
        }

        scroll.post(() -> scroll.scrollTo(0, mScrollY));
        mRenderedSeparate = separate;
        mRenderedScope = SettingsStore.scope();
        return scroll;
    }

    /** 一级页面：分组卡片。 */
    private void buildHome(LinearLayout root, List<String> installed,
                           boolean multiApp, boolean highRefresh) {
        mStatus = text("正在连接框架…", 12, SUB, false);
        mStatus.setPadding(0, dp(8), 0, dp(12));
        root.addView(mStatus);

        if (installed.isEmpty()) {
            LinearLayout none = card("目标应用");
            TextView tip = text("设备上没装红果短剧或红果漫剧，下面的开关暂时无效", 13, WARN, false);
            tip.setPadding(0, dp(8), 0, dp(8));
            none.addView(tip);
            root.addView(none);
            return;
        }

        root.addView(scopeCard(multiApp, installed));

        // 分组卡片（点进去看细项）。副标题列出覆盖范围，照 zen 的写法
        root.addView(groupCard("广告拦截", "切集 · 横屏 · 暂停 · 连播", "ad"));
        root.addView(groupCard("界面净化", "红包挂件 · 弹窗 · 悬浮球 · 提现条", "purify"));
        root.addView(groupCard("底部导航", "逐项勾选要隐藏的 tab", "tabs"));

        if (highRefresh) {
            LinearLayout display = card("显示");
            display.addView(switchRow("强制高刷", "解除宿主对刷新率的锁定",
                    HookPrefs.KEY_REFRESH, SettingsStore.readRefresh()));
            root.addView(display);
        }

        // 目标应用
        LinearLayout apps = card("目标应用");
        boolean first = true;
        for (String pkg : installed) {
            if (!first) {
                apps.addView(divider());
            }
            first = false;
            apps.addView(infoRow(pkg.equals(PKG_HONGGUO) ? "红果短剧" : "红果漫剧", appVersion(pkg)));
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

        // 隐藏图标（模块级，常驻）
        LinearLayout hide = card("模块");
        hide.addView(switchRow("隐藏桌面图标", "隐藏后从 LSPosed/Vector 的模块列表仍可打开",
                HookPrefs.KEY_HIDE_ICON, SettingsStore.readHideIcon()));
        root.addView(hide);

        root.addView(actionButton("复制诊断信息", v -> copyDiagnostics()));

        TextView tip = text("改动后需重启应用生效。出问题可复制诊断信息贴到 GitHub issue",
                11, SUB, false);
        tip.setPadding(0, dp(12), 0, 0);
        root.addView(tip);
    }

    /** 二级页面：某组的细粒度开关。 */
    private void buildGroup(LinearLayout root) {
        // 返回条
        LinearLayout back = new LinearLayout(this);
        back.setOrientation(LinearLayout.HORIZONTAL);
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setPadding(0, dp(4), 0, dp(12));
        TextView backBtn = text("← 返回", 15, ACCENT, true);
        backBtn.setOnClickListener(v -> {
            mGroup = null;
            reload(false);
        });
        back.addView(backBtn);
        root.addView(back);

        Map<String, Boolean> caps = capsForCurrentScope();
        Map<String, Boolean> values = SettingsStore.readSwitches();
        boolean enabled = SettingsStore.connected();

        if ("ad".equals(mGroup)) {
            root.addView(text("广告拦截", 20, TITLE, true));
            LinearLayout box = card("按需开关，不支持的项已隐藏");
            addGroupItems(box, GROUP_AD, caps, values, enabled);
            root.addView(box);
        } else if ("purify".equals(mGroup)) {
            root.addView(text("界面净化", 20, TITLE, true));
            LinearLayout box = card("红包挂件 · 弹窗 · 悬浮球 · 提现条");
            addGroupItems(box, GROUP_PURIFY, caps, values, enabled);
            root.addView(box);
        } else if ("tabs".equals(mGroup)) {
            root.addView(text("底部导航", 20, TITLE, true));
            LinearLayout box = card("逐项勾选要隐藏的 tab，勾选即隐藏");
            Set<String> hidden = SettingsStore.readHiddenTabs();
            String[] labels = {"首页", "剧场", "商城", "福利", "我的", "书架"};
            for (int i = 0; i < labels.length; i++) {
                if (i > 0) {
                    box.addView(divider());
                }
                box.addView(tabRow(labels[i], hidden.contains(labels[i]), enabled));
            }
            root.addView(box);
        }
    }

    /**
     * 当前 scope 下的能力表。
     *
     * <p>共用模式要探测**两个包取并集**——红果和漫剧的类不一定一样，
     * 只看一个会漏掉另一个才有的功能；分应用模式只看当前那个包。
     */
    private Map<String, Boolean> capsForCurrentScope() {
        if (HookPrefs.SCOPE_SHARED.equals(SettingsStore.scope())) {
            Map<String, Boolean> h = CapabilityProbe.probe(this, PKG_HONGGUO);
            Map<String, Boolean> k = CapabilityProbe.probe(this, PKG_KYLIN);
            Map<String, Boolean> union = new LinkedHashMap<>();
            for (Map.Entry<String, Boolean> e : h.entrySet()) {
                Boolean kv = k.get(e.getKey());
                union.put(e.getKey(), e.getValue() || Boolean.TRUE.equals(kv));
            }
            return union;
        }
        return CapabilityProbe.probe(this, SettingsStore.scope());
    }

    /**
     * 共用模式下标注该项只对哪个 App 生效。
     *
     * <p>只在**两个 App 都装了**时才标——只装一个时标"仅短剧"毫无意义，反而吵。
     */
    private String capAnnotation(String capKey) {
        if (!HookPrefs.SCOPE_SHARED.equals(SettingsStore.scope())) {
            return "";
        }
        if (!isInstalled(PKG_HONGGUO) || !isInstalled(PKG_KYLIN)) {
            return "";
        }
        boolean inH = Boolean.TRUE.equals(CapabilityProbe.probe(this, PKG_HONGGUO).get(capKey));
        boolean inK = Boolean.TRUE.equals(CapabilityProbe.probe(this, PKG_KYLIN).get(capKey));
        if (inH && !inK) {
            return "（仅短剧）";
        }
        if (!inH && inK) {
            return "（仅漫剧）";
        }
        return "";
    }

    private void addGroupItems(LinearLayout box, String[][] items,
                               Map<String, Boolean> caps, Map<String, Boolean> values,
                               boolean enabled) {
        boolean first = true;
        int shown = 0;
        for (String[] item : items) {
            String title = item[0], desc = item[1], capKey = item[2];
            // 能力探测：不支持的项直接不显示
            if (!Boolean.TRUE.equals(caps.get(capKey))) {
                continue;
            }
            String[] keys = Arrays.copyOfRange(item, 3, item.length);
            if (!first) {
                box.addView(divider());
            }
            first = false;
            shown++;
            // 一个 UI 项对应多个物理 key：全开才算开，关的时候一起关
            boolean on = true;
            for (String k : keys) {
                if (!Boolean.TRUE.equals(values.get(k))) {
                    on = false;
                    break;
                }
            }
            box.addView(switchRow(title + capAnnotation(capKey), desc, keys, on, enabled));
        }
        if (shown == 0) {
            TextView tip = text("当前版本不支持此功能", 13, SUB, false);
            tip.setPadding(0, dp(10), 0, dp(10));
            box.addView(tip);
            return;
        }
        // 全选 / 全不选
        box.addView(divider());
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(4));
        TextView allOn = text("全选", 14, ACCENT, true);
        allOn.setOnClickListener(v -> setGroup(items, caps, true));
        row.addView(allOn);
        row.addView(text("　", 14, TITLE, false));
        TextView allOff = text("全不选", 14, WARN, true);
        allOff.setOnClickListener(v -> setGroup(items, caps, false));
        row.addView(allOff);
        box.addView(row);
    }

    /** 批量开关该组里所有"支持"的项（每项会展开成多个物理 key）。 */
    private void setGroup(String[][] items, Map<String, Boolean> caps, boolean on) {
        int n = 0;
        for (String[] item : items) {
            String capKey = item[2];
            if (!Boolean.TRUE.equals(caps.get(capKey))) {
                continue;
            }
            n++;
            for (int i = 3; i < item.length; i++) {
                SettingsStore.writeSwitch(item[i], on);
            }
        }
        reload(true);
        Toast.makeText(this, (on ? "已全选 " : "已全不选 ") + n + " 项，重启应用后生效",
                Toast.LENGTH_SHORT).show();
    }

    /** 分组卡片（一级页面用）。 */
    private LinearLayout groupCard(String title, String desc, String groupId) {
        LinearLayout box = card(title);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(11));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(text(title, 15, TITLE, false));
        TextView d = text(desc, 12, SUB, false);
        d.setPadding(0, dp(3), 0, 0);
        texts.addView(d);
        row.addView(texts);
        row.addView(text("›", 18, SUB, false));

        row.setOnClickListener(v -> {
            mGroup = groupId;
            reload(false);
        });
        box.addView(row);
        return box;
    }

    /** 配置范围卡片。 */
    private LinearLayout scopeCard(boolean multiApp, List<String> installed) {
        LinearLayout box = card("配置范围");

        if (!multiApp) {
            TextView tip = text("当前只装了一个目标应用，配置直接对它生效", 13, SUB, false);
            tip.setPadding(0, dp(8), 0, dp(8));
            box.addView(tip);
            return box;
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(11));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(text("分应用配置", 15, TITLE, false));
        TextView desc = text(SettingsStore.readSeparate()
                ? "下面所有开关只作用于选中的那个 App"
                : "两个 App 共用同一套配置", 12, SUB, false);
        desc.setPadding(0, dp(3), 0, 0);
        texts.addView(desc);
        row.addView(texts);

        Switch sw = new Switch(this);
        sw.setTag(HookPrefs.KEY_SEPARATE);
        sw.setChecked(SettingsStore.readSeparate());
        sw.setOnCheckedChangeListener(mListener);
        row.addView(sw);
        mSwitches.put(HookPrefs.KEY_SEPARATE, sw);
        box.addView(row);

        if (SettingsStore.readSeparate()) {
            box.addView(divider());
            LinearLayout chips = new LinearLayout(this);
            chips.setOrientation(LinearLayout.HORIZONTAL);
            chips.setPadding(0, dp(12), 0, dp(12));
            for (String pkg : installed) {
                addChip(chips, pkg, pkg.equals(PKG_HONGGUO) ? "红果短剧" : "红果漫剧");
            }
            box.addView(chips);
        }
        return box;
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

    // ---------- 控件 ----------

    private LinearLayout switchRow(String title, String key, boolean value, boolean enabled) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(11));

        TextView t = text(title, 15, TITLE, false);
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(t);

        Switch sw = new Switch(this);
        sw.setTag(key);
        sw.setChecked(value);
        sw.setEnabled(enabled);
        sw.setOnCheckedChangeListener(mListener);
        row.addView(sw);
        mSwitches.put(key, sw);
        return row;
    }

    /** 带副标题的开关行，tag 存的是**多个物理 key**（逗号分隔）。 */
    private LinearLayout switchRow(String title, String desc, String[] keys,
                                   boolean value, boolean enabled) {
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

        String tag = String.join(",", keys);
        Switch sw = new Switch(this);
        sw.setTag(tag);
        sw.setChecked(value);
        sw.setEnabled(enabled);
        sw.setOnCheckedChangeListener(mListener);
        row.addView(sw);
        mSwitches.put(tag, sw);
        return row;
    }

    /** 单 key 的开关行（强制高刷、隐藏图标这类）。 */
    private LinearLayout switchRow(String title, String desc, String key, boolean value) {
        return switchRow(title, desc, new String[]{key}, value, SettingsStore.connected());
    }

    /** @param hidden true 表示这个 tab 现在被隐藏（开关打开） */
    private LinearLayout tabRow(String label, boolean hidden, boolean enabled) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(11));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(text("隐藏" + label, 15, TITLE, false));
        TextView d = text("打开后底栏不再显示「" + label + "」", 12, SUB, false);
        d.setPadding(0, dp(3), 0, 0);
        texts.addView(d);
        row.addView(texts);

        Switch sw = new Switch(this);
        sw.setTag(label);
        sw.setChecked(hidden);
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

    private View actionButton(String label, View.OnClickListener onClick) {
        TextView btn = text(label, 15, TITLE, true);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(0, dp(13), 0, dp(13));

        GradientDrawable d = new GradientDrawable();
        d.setColor(LINE);
        d.setCornerRadius(dp(12));
        btn.setBackground(d);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(onClick);
        return btn;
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

    // ---------- 工具 ----------

    private String activeTargetPkg() {
        String scope = SettingsStore.scope();
        return HookPrefs.SCOPE_SHARED.equals(scope) ? PKG_HONGGUO : scope;
    }

    private boolean isInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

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

    private boolean supportsHighRefresh() {
        try {
            Display d = getWindowManager().getDefaultDisplay();
            float max = 0f;
            for (Display.Mode m : d.getSupportedModes()) {
                max = Math.max(max, m.getRefreshRate());
            }
            return max > 60.5f;
        } catch (Throwable t) {
            return true;
        }
    }

    private String appVersion(String pkg) {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(pkg, 0);
            return info.versionName + " (" + info.getLongVersionCode() + ")";
        } catch (Throwable t) {
            return "未安装";
        }
    }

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
        sb.append("\n能力探测（两个包分别探测，共用模式取并集）:\n");
        for (String[] entry : new String[][]{{PKG_HONGGUO, "短剧"}, {PKG_KYLIN, "漫剧"}}) {
            sb.append("  [").append(entry[1]).append("]\n");
            Map<String, Boolean> caps = CapabilityProbe.probe(this, entry[0]);
            for (Map.Entry<String, Boolean> e : caps.entrySet()) {
                sb.append("    ").append(e.getKey()).append('=').append(e.getValue() ? 1 : 0).append('\n');
            }
        }
        sb.append("\n配置:\n");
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

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
