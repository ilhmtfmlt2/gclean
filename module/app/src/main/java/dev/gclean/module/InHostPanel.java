package dev.gclean.module;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 在**宿主进程内**弹出的设置面板，分级结构。
 *
 * <p>一级是 4 张分组卡片（广告拦截 / 界面净化 / 底部导航 / 显示），点进去二级看细粒度开关，
 * 顶部有返回。和模块 App 内的设置页共用 {@link UiSchema} 的结构定义，所以两级的内容、
 * 文案、能力判断完全一致。
 *
 * <h3>为什么是弹窗不是二级页</h3>
 * 红果设置页是 Compose，列表项全是自绘的，没有可供外部构造的原生开关组件。
 * 参考项目（红果综合模块 xyz.kejiyu.hongguo）同样是自绘弹窗，靠配色和 Switch 轨道色调准来"像"。
 *
 * <h3>两个 App 各自独立</h3>
 * 配置存在**宿主自己的 SharedPreferences**（{@link HostConfig}），红果和漫剧各存各的，
 * 天然分开；弹窗跑在各自主进程里，读到的就是自己那份。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class InHostPanel {

    private InHostPanel() {
    }

    /** 整页模式用的标记（保留兼容）。 */
    public static final String EXTRA_PANEL = "gclean.panel";

    // ───────────────────────── 入口 ─────────────────────────

    /** 弹出面板（一级）。 */
    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        try {
            // 先触发一次读取：老配置的迁移（remote file → 宿主 SharedPreferences）发生在
            // HookPrefs.readNow 里，不先跑一遍，面板会读到空配置、把状态全显示成"开"。
            HookPrefs.forceReload();

            Dialog dialog = new Dialog(activity);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            // window 背景必须透明：系统默认给的是白色矩形，会盖住我们的圆角，
            // 深色模式下更会露出一圈白边。**只**设背景，不动 layout ——
            // 动过 layout 会导致窗口触摸区域和显示区域对不上（看得见点不动）。
            Window w = dialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            }
            // 用一个固定容器，切页面时只换里面的 View。
            // 直接 dialog.setContentView(...) 换内容会让窗口不重新布局，
            // 表现就是新页面看得见但点不动。
            LinearLayout container = new LinearLayout(activity);
            container.setOrientation(LinearLayout.VERTICAL);
            // 宽度靠内容的最小宽度撑开，不动 window 的 LayoutParams——
            // 后者会让窗口触摸区域和显示区域对不上（看得见点不动）。
            container.setMinimumWidth((int) (activity.getResources().getDisplayMetrics().widthPixels * 0.92f));

            // 返回键：二级页返回一级，一级页正常关闭。
            // 不拦的话，按返回会把整个面板关掉（用户进二级后想回上一级没地方回）。
            dialog.setOnKeyListener((d, keyCode, event) -> {
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                        && event.getAction() == android.view.KeyEvent.ACTION_UP) {
                    if (sCurrentGroup.get() != null) {
                        swap(container, buildLevel1(activity, dialog, container));
                        sCurrentGroup.set(null);
                        return true;   // 吃掉这次返回，不让它关面板
                    }
                }
                return false;
            });
            dialog.setContentView(container);
            container.addView(buildLevel1(activity, dialog, container), matchWidth());
            dialog.setCanceledOnTouchOutside(true);
            dialog.show();
        } catch (Throwable t) {
            GcleanLog.d("面板弹出失败: " + t);
            Toast.makeText(activity, "净果面板打开失败", Toast.LENGTH_SHORT).show();
        }
    }

    /** 换页面：只换容器里的内容，Dialog 本身不动。 */
    private static void swap(ViewGroup container, View content) {
        try {
            container.removeAllViews();
            container.addView(content, matchWidth());
        } catch (Throwable t) {
            GcleanLog.d("切换页面失败: " + t);
        }
    }

    /** 当前在哪个二级页（null = 一级），返回键靠它判断要不要回退。 */
    private static final java.util.concurrent.atomic.AtomicReference<UiSchema.Group> sCurrentGroup =
            new java.util.concurrent.atomic.AtomicReference<>(null);

    static void markLevel2(UiSchema.Group g) {
        sCurrentGroup.set(g);
    }

    static void markLevel1() {
        sCurrentGroup.set(null);
    }

    /** 子页面撑满容器宽度（配合 container 的 minimumWidth 决定弹窗宽度）。 */
    private static LinearLayout.LayoutParams matchWidth() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** 切到某个分组的二级页。 */
    private static void openGroup(Activity activity, Dialog dialog, ViewGroup container,
                                  UiSchema.Group group) {
        sCurrentGroup.set(group);
        swap(container, buildLevel2(activity, dialog, container, group));
    }

    /** 回到一级。 */
    private static void backToRoot(Activity activity, Dialog dialog, ViewGroup container) {
        sCurrentGroup.set(null);
        swap(container, buildLevel1(activity, dialog, container));
    }

    // ───────────────────────── 一级：分组卡片 ─────────────────────────

    private static View buildLevel1(Activity a, Dialog dialog, ViewGroup container) {
        Palette p = Palette.of(a);
        LinearLayout root = shell(a, p);

        // 标题栏：标题 + 右上角「×」关闭（替代原来的底部「完成」按钮）
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(a, 20), dp(a, 24), dp(a, 16), dp(a, 6));

        TextView title = new TextView(a);
        title.setText("净果设置");
        title.setTextSize(21);
        title.setTextColor(p.text);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(title);

        TextView close = new TextView(a);
        close.setText("×");
        close.setTextSize(24);
        close.setTextColor(p.textSecondary);
        close.setPadding(dp(a, 8), dp(a, 4), dp(a, 4), dp(a, 4));
        close.setOnClickListener(v -> dialog.dismiss());
        bar.addView(close);
        root.addView(bar);

        TextView sub = new TextView(a);
        sub.setText("改动后重启应用生效");
        sub.setTextSize(12);
        sub.setTextColor(p.textSecondary);
        sub.setPadding(dp(a, 20), 0, dp(a, 20), dp(a, 20));
        root.addView(sub);

        ScrollView sv = new ScrollView(a);
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(a, 16), 0, dp(a, 16), dp(a, 16));
        sv.addView(list);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 400)));
        root.addView(sv);

        for (UiSchema.Group g : UiSchema.GROUPS) {
            int n = UiSchema.supportedCount(g, a2 -> supported(a, a2));
            list.addView(groupCard(a, p, g, n, () -> {
                if (n == 0) {
                    Toast.makeText(a, "当前版本不支持该功能", Toast.LENGTH_SHORT).show();
                    return;
                }
                openGroup(a, dialog, container, g);
            }));
        }

        // 关闭入口在右上角「×」，底部不再放按钮
        return root;
    }

    private static View groupCard(Activity a, Palette p, UiSchema.Group g,
                                  int supported, Runnable onClick) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(a, 16), dp(a, 16), dp(a, 16), dp(a, 16));
        // 带 ripple 的圆角背景：点按有涟漪反馈，更像原生
        GradientDrawable cardBg = round(p.surface, dp(a, 16));
        card.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(p.accentSoft), cardBg, cardBg));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(a, 12);
        card.setLayoutParams(lp);

        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView t = new TextView(a);
        t.setText(g.title);
        t.setTextSize(15);
        t.setTextColor(p.text);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t);

        TextView d = new TextView(a);
        d.setText(supported == 0 ? "当前版本不支持" : g.desc);
        d.setTextSize(12);
        d.setTextColor(supported == 0 ? p.warn : p.textSecondary);
        d.setPadding(0, dp(a, 4), 0, 0);
        texts.addView(d);
        card.addView(texts);

        TextView arrow = new TextView(a);
        arrow.setText("›");
        arrow.setTextSize(20);
        arrow.setTextColor(p.textSecondary);
        card.addView(arrow);

        card.setOnClickListener(v -> onClick.run());
        return card;
    }

    // ───────────────────────── 二级：细粒度开关 ─────────────────────────

    private static View buildLevel2(Activity a, Dialog dialog, ViewGroup container, UiSchema.Group group) {
        Palette p = Palette.of(a);
        LinearLayout root = shell(a, p);

        // 标题栏：← 返回 + 分组名
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(a, 12), dp(a, 16), dp(a, 16), dp(a, 8));

        TextView back = new TextView(a);
        back.setText("←");
        back.setTextSize(20);
        back.setTextColor(p.text);
        back.setPadding(dp(a, 8), dp(a, 4), dp(a, 12), dp(a, 4));
        back.setOnClickListener(v -> backToRoot(a, dialog, container));
        bar.addView(back);

        LinearLayout titleBox = new LinearLayout(a);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView t = new TextView(a);
        t.setText(group.title);
        t.setTextSize(19);
        t.setTextColor(p.text);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        titleBox.addView(t);
        TextView d = new TextView(a);
        d.setText(group.desc);
        d.setTextSize(11);
        d.setTextColor(p.textSecondary);
        d.setPadding(0, dp(a, 3), 0, 0);
        titleBox.addView(d);
        bar.addView(titleBox);

        // 右上角一个「全选 / 全不选」切换按钮：文案跟着当前状态走，
        // 比底部两个按钮省事，也不用滚到底。
        TextView batch = new TextView(a);
        batch.setTextSize(13);
        batch.setTextColor(p.accent);
        batch.setPadding(dp(a, 12), dp(a, 8), dp(a, 4), dp(a, 8));
        bar.addView(batch);
        root.addView(bar);

        ScrollView sv = new ScrollView(a);
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(a, 16), dp(a, 4), dp(a, 16), dp(a, 16));
        sv.addView(list);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 480)));
        root.addView(sv);

        Map<String, String> conf = HostConfig.readAll(a);
        Set<String> hiddenTabs = parseTabs(value(conf, HookPrefs.KEY_TABS_HIDDEN));

        // 当前这一组里有多少项是开的，决定右上角按钮显示「全选」还是「全不选」
        int onCount = 0;
        for (UiSchema.Item it : group.items) {
            if (!supported(a, it.cap)) {
                continue;
            }
            boolean on = "tab".equals(it.kind)
                    ? !hiddenTabs.contains(it.keys[0])
                    : allOn(conf, it.keys);
            if (on) {
                onCount++;
            }
        }
        final int total = UiSchema.supportedCount(group, cap -> supported(a, cap));
        final boolean allOn = total > 0 && onCount >= total;

        // 右上角按钮的文案跟开关实时联动：每次拨开关都重算一次。
        // 不做的话，你拨了几个开关后它还显示「全不选」，看着像没反应。
        final Runnable refreshBatch = () -> {
            Map<String, String> c = HostConfig.readAll(a);
            Set<String> ht = parseTabs(value(c, HookPrefs.KEY_TABS_HIDDEN));
            int on = 0;
            for (UiSchema.Item it : group.items) {
                if (!supported(a, it.cap)) {
                    continue;
                }
                boolean v = "tab".equals(it.kind)
                        ? !ht.contains(it.keys[0])
                        : allOn(c, it.keys);
                if (v) {
                    on++;
                }
            }
            boolean all = total > 0 && on >= total;
            batch.setText(all ? "全不选" : "全选");
            batch.setOnClickListener(v -> setGroup(a, dialog, container, group, !all));
        };

        // 「底部导航」不给全选：全选 = 隐藏所有 tab，用户误操作就回不来了。
        // 其它组的全选是「启用全部」，语义安全。
        if ("tabs".equals(group.id)) {
            batch.setVisibility(View.GONE);
        } else {
            batch.setText(allOn ? "全不选" : "全选");
            batch.setOnClickListener(v -> setGroup(a, dialog, container, group, !allOn));
        }

        boolean first = true;
        int shown = 0;
        for (UiSchema.Item item : group.items) {
            if (!supported(a, item.cap)) {
                continue;   // 能力探测：不支持的项直接不显示
            }
            if (!first) {
                list.addView(divider(a, p));
            }
            first = false;
            shown++;
            if ("tab".equals(item.kind)) {
                list.addView(tabRow(a, p, item, hiddenTabs.contains(item.keys[0]), refreshBatch));
            } else {
                list.addView(switchRow(a, p, item, allOn(conf, item.keys), refreshBatch));
            }
        }

        if (shown == 0) {
            // 一项都不支持时，右上角那个「全选」按钮没意义，藏掉
            batch.setVisibility(View.GONE);
            TextView tip = new TextView(a);
            tip.setText("当前版本不支持此功能");
            tip.setTextSize(13);
            tip.setTextColor(p.textSecondary);
            tip.setGravity(Gravity.CENTER);
            tip.setPadding(0, dp(a, 24), 0, dp(a, 24));
            list.addView(tip);
            return root;
        }

        // 全选/全不选已挪到标题栏右上角（一个按钮切换），底部不再放
        return root;
    }

    private static View switchRow(Activity a, Palette p, UiSchema.Item item, boolean on,
                                  Runnable onChanged) {
        LinearLayout row = rowShell(a, item.title, item.desc, p);

        Switch sw = new Switch(a);
        sw.setChecked(on);
        tintSwitch(a, p, sw);
        sw.setOnCheckedChangeListener((button, checked) -> {
            boolean ok = true;
            for (String k : item.keys) {
                ok &= HostConfig.put(a, HookPrefs.SCOPE_SHARED + "." + k, checked ? "1" : "0");
            }
            if (ok) {
                HookPrefs.forceReload();
                GcleanLog.i("面板: " + item.title + " -> " + checked);
                if (onChanged != null) {
                    onChanged.run();   // 让右上角按钮的文案跟着变
                }
            } else {
                button.setChecked(!checked);
                Toast.makeText(a, "保存失败", Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(sw);
        return row;
    }

    /** 底部导航：开 = 隐藏（文案「隐藏首页」与开关语义一致）。 */
    private static View tabRow(Activity a, Palette p, UiSchema.Item item, boolean hidden,
                               Runnable onChanged) {
        LinearLayout row = rowShell(a, item.title, item.desc, p);

        Switch sw = new Switch(a);
        sw.setChecked(hidden);
        tintSwitch(a, p, sw);
        sw.setOnCheckedChangeListener((button, checked) -> {
            String label = item.keys[0];
            Set<String> set = parseTabs(valueOf(a, HookPrefs.KEY_TABS_HIDDEN));
            if (checked) {
                set.add(label);
            } else {
                set.remove(label);
            }
            boolean ok = HostConfig.put(a, HookPrefs.SCOPE_SHARED + "." + HookPrefs.KEY_TABS_HIDDEN,
                    String.join(",", set));
            if (ok) {
                HookPrefs.forceReload();
                GcleanLog.i("面板: 隐藏" + label + " -> " + checked);
                if (onChanged != null) {
                    onChanged.run();
                }
            } else {
                button.setChecked(!checked);
                Toast.makeText(a, "保存失败", Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(sw);
        return row;
    }

    /** 批量设置该组里所有「支持」的项。 */
    private static void setGroup(Activity a, Dialog dialog, ViewGroup container, UiSchema.Group group, boolean on) {
        int n = 0;
        for (UiSchema.Item item : group.items) {
            if (!supported(a, item.cap)) {
                continue;
            }
            n++;
            if ("tab".equals(item.kind)) {
                Set<String> set = parseTabs(valueOf(a, HookPrefs.KEY_TABS_HIDDEN));
                if (on) {
                    set.add(item.keys[0]);
                } else {
                    set.remove(item.keys[0]);
                }
                HostConfig.put(a, HookPrefs.SCOPE_SHARED + "." + HookPrefs.KEY_TABS_HIDDEN,
                        String.join(",", set));
            } else {
                for (String k : item.keys) {
                    HostConfig.put(a, HookPrefs.SCOPE_SHARED + "." + k, on ? "1" : "0");
                }
            }
        }
        HookPrefs.forceReload();
        Toast.makeText(a, (on ? "已全选 " : "已全不选 ") + n + " 项，重启应用后生效",
                Toast.LENGTH_SHORT).show();
        swap(container, buildLevel2(a, dialog, container, group));
    }

    // ───────────────────────── 通用小件 ─────────────────────────

    private static LinearLayout shell(Activity a, Palette p) {
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = round(p.page, dp(a, 26));
        bg.setStroke(Math.max(1, dp(a, 1)), p.divider);
        root.setBackground(bg);
        root.setClipToOutline(true);
        return root;
    }

    private static LinearLayout rowShell(Activity a, String title, String desc, Palette p) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(a, 12), 0, dp(a, 12));

        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(14);
        t.setTextColor(p.text);
        texts.addView(t);

        if (desc != null) {
            TextView d = new TextView(a);
            d.setText(desc);
            d.setTextSize(11);
            d.setTextColor(p.textSecondary);
            d.setPadding(0, dp(a, 4), dp(a, 8), 0);
            texts.addView(d);
        }
        row.addView(texts);
        return row;
    }

    private static TextView text(Activity a, Palette p, String s, int size, int color) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private static TextView text(Activity a, Palette p, String s, int size, int color,
                                 Runnable onClick) {
        TextView t = text(a, p, s, size, color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setOnClickListener(v -> onClick.run());
        return t;
    }

    /** 行间分隔线：左右内缩到和卡片文字对齐，颜色稍深一点才看得见。 */
    private static View divider(Activity a, Palette p) {
        View v = new View(a);
        v.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(a, 1)));
        lp.setMargins(dp(a, 16), dp(a, 2), dp(a, 16), dp(a, 2));
        v.setLayoutParams(lp);
        return v;
    }

    /** Switch 轨道/滑块色跟宿主深浅色走，是「看着像自带」的关键。 */
    private static void tintSwitch(Activity a, Palette p, Switch sw) {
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
            // 某些 ROM 的 Switch 不支持 tint，保留默认
        }
    }

    // ───────────────────────── 能力判断 ─────────────────────────

    /**
     * 注入进程里的能力判断：直接 {@code Class.forName}。
     *
     * <p>模块 App 那边扫 APK（{@link CapabilityProbe#probe}），这里在宿主进程内直接加载类——
     * 更快也更准（类真能加载才算支持）。两边的锚点表是同一份。
     *
     * <p>**结果缓存**：同一个进程内类能不能加载是稳定的，不用每次渲染都反射。
     */
    private static boolean supported(Activity a, String capKey) {
        if (capKey == null) {
            return true;   // 无锚点 = 无条件可用
        }
        Boolean cached = CAP_CACHE.get(capKey);
        if (cached != null) {
            return cached;
        }
        String cls = CapabilityProbe.anchorClass(capKey);
        if (cls == null) {
            CAP_CACHE.put(capKey, Boolean.TRUE);
            return true;
        }
        // 净化类的能力：**优先看 hook 是否真的装上**。
        // 类能加载不代表 hook 装上了（漫剧的类都在但方法签名不同，只有 3 个 hook 真装上，
        // UI 却照着类能加载显示 4 项可用——开关按了没反应）。
        Boolean installed = dev.gclean.module.hooks.FloatCleanHook.INSTALL_RESULT.get(capKey);
        if (installed != null) {
            CAP_CACHE.put(capKey, installed);
            return installed;
        }
        boolean ok;
        try {
            Class.forName(cls, false, a.getClassLoader());
            ok = true;
        } catch (Throwable t) {
            ok = false;
        }
        CAP_CACHE.put(capKey, ok);
        return ok;
    }

    private static final java.util.Map<String, Boolean> CAP_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    // ───────────────────────── 配置读写 ─────────────────────────

    /** 多个 key 全开才算开。 */
    private static boolean allOn(Map<String, String> conf, String[] keys) {
        for (String k : keys) {
            String v = value(conf, k);
            if (v != null && "0".equals(v)) {
                return false;
            }
        }
        return true;
    }

    private static String value(Map<String, String> conf, String key) {
        String v = conf.get(HookPrefs.SCOPE_SHARED + "." + key);
        return v != null ? v : conf.get(key);
    }

    private static String valueOf(Context ctx, String key) {
        return value(HostConfig.readAll(ctx), key);
    }

    private static Set<String> parseTabs(String raw) {
        Set<String> set = new LinkedHashSet<>();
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

    // ───────────────────────── 样式 ─────────────────────────

    /** 深浅色两套 token，照抄红果综合模块的 panelPalette（MIT）。 */
    private static final class Palette {
        int page;
        int surface;
        int text;
        int textSecondary;
        int accent;
        int accentSoft;
        int warn;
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
                p.warn = rgb(255, 138, 112);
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
                p.warn = rgb(214, 69, 69);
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
