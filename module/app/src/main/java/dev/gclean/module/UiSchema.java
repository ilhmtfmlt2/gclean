package dev.gclean.module;

/**
 * 界面结构的**唯一来源**：分组、标题、副标题、能力锚点、物理 key。
 *
 * <p>模块 App 和宿主内弹窗都读这一份，避免两边文案/分组对不上。
 *
 * <h3>设计原则（踩过坑的结论）</h3>
 * <ul>
 *   <li>分组名用**用户能感知的场景**（广告拦截 / 界面净化），不用技术实现</li>
 *   <li>项标题 = 动词 + 对象（拦截短剧广告 / 隐藏首页）</li>
 *   <li>项副标题 = 具体拦什么、什么场景出现</li>
 *   <li>**一个 UI 项可对应多个物理 key**（位置层拦截 + 配置层改写一起关才彻底），
 *       这是实现细节，不暴露给用户</li>
 * </ul>
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class UiSchema {

    private UiSchema() {
    }

    /** 一个可开关的条目。 */
    public static final class Item {
        public final String title;
        public final String desc;
        /** 能力锚点 key，见 {@link CapabilityProbe}。为 null 表示无条件可用。 */
        public final String cap;
        /** 物理配置 key，可能多个。 */
        public final String[] keys;
        /** 特殊类型：null=普通开关，tab=底部导航（语义反转：开=隐藏） */
        public final String kind;

        Item(String title, String desc, String cap, String kind, String... keys) {
            this.title = title;
            this.desc = desc;
            this.cap = cap;
            this.kind = kind;
            this.keys = keys;
        }
    }

    /** 一个分组。 */
    public static final class Group {
        public final String id;
        public final String title;
        public final String desc;
        public final Item[] items;

        Group(String id, String title, String desc, Item... items) {
            this.id = id;
            this.title = title;
            this.desc = desc;
            this.items = items;
        }
    }

    private static Item sw(String title, String desc, String cap, String... keys) {
        return new Item(title, desc, cap, null, keys);
    }

    /** 广告拦截：按广告出现的位置分。 */
    public static final Group AD = new Group("ad", "广告拦截", "按广告出现的位置分类", new Item[]{
            sw("拦截短剧广告",
                    "切集插播 · 横屏插入 · 暂停位 · 连播插入",
                    CapabilityProbe.CAP_AD_GATE,
                    "ad.series", "ad.shortVideoAdEnable", "ad.landscapeInsertAdEnable",
                    "ad.enableMultiSeriesFlowAd"),
            sw("拦截推荐流广告",
                    "首页信息流里混进来的广告卡",
                    CapabilityProbe.CAP_AD_GATE,
                    "ad.feed"),
            sw("拦截开屏广告",
                    "启动 App 时全屏展示的广告",
                    CapabilityProbe.CAP_AD_GATE,
                    "ad.splash"),
            sw("拦截评论区广告",
                    "评论列表里插入的推广",
                    CapabilityProbe.CAP_AD_GATE,
                    "ad.comment"),
            sw("拦截内容广告",
                    "故事插页 · 创作者广告 · 短视频进度条插入",
                    CapabilityProbe.CAP_AD_GATE,
                    "ad.content"),
            sw("拦截听书广告",
                    "听书信息流与贴片",
                    CapabilityProbe.CAP_AD_GATE,
                    "ad.audio"),
            sw("拦截阅读器广告",
                    "阅读页内的 banner、文字链、翻页间隙",
                    CapabilityProbe.CAP_AD_GATE,
                    "ad.reader"),
            sw("拦截未知广告位",
                    "清单外由宿主新增的被动广告（自动兜底）",
                    CapabilityProbe.CAP_AD_GATE,
                    "ad.unknown"),
            sw("拦截广告 SDK 网络请求",
                    "让穿山甲 / 巨量引擎等广告域解析失败，广告拉不到就不显示",
                    CapabilityProbe.CAP_AD_GATE,
                    "ad.net"),
    });

    /** 界面净化：按用户看到的「什么东西」分。 */
    public static final Group PURIFY = new Group("purify", "界面净化", "浮在界面上的推广元素", new Item[]{
            sw("屏蔽金币红包挂件",
                    "首页和播放页浮着的金币 / 红包 / 签到入口",
                    CapabilityProbe.CAP_PURIFY_PENDANT,
                    "purify.pendant", "purify.pendantTips"),
            sw("屏蔽首页弹窗",
                    "进首页时弹出的活动 / 福利浮层",
                    CapabilityProbe.CAP_PURIFY_MAIN_FLOAT,
                    "purify.mainFloat"),
            sw("屏蔽继续观看悬浮球",
                    "退出播放页后浮在屏幕上的「继续观看」球",
                    CapabilityProbe.CAP_PURIFY_CONTINUE_BALL,
                    "purify.continueBall"),
            sw("屏蔽提现引导条",
                    "冷启动时冒出来的提现 / 做任务提示",
                    CapabilityProbe.CAP_PURIFY_GROWTH_M,
                    "purify.growth.m", "purify.growth.cash"),
            sw("精简我的页推广入口",
                    "「我的」页里的金币 / 提现 / 小游戏推广格",
                    CapabilityProbe.CAP_PURIFY_PENDANT,
                    "purify.mine"),
    });

    /** 底部导航：开 = 隐藏。 */
    public static final String[] TAB_LABELS = {"首页", "剧场", "商城", "福利", "我的", "书架"};

    public static final Group TABS = buildTabs();

    private static Group buildTabs() {
        Item[] items = new Item[TAB_LABELS.length];
        for (int i = 0; i < TAB_LABELS.length; i++) {
            String label = TAB_LABELS[i];
            items[i] = new Item("隐藏" + label,
                    "打开后底栏不再显示「" + label + "」",
                    CapabilityProbe.CAP_TABS, "tab", label);
        }
        return new Group("tabs", "底部导航", "逐项勾选要隐藏的 tab", items);
    }

    /** 显示：跟性能/外观有关。 */
    public static final Group DISPLAY = new Group("display", "显示", "屏幕刷新率", new Item[]{
            sw("强制高刷",
                    "让红果跑满屏幕刷新率，滑动更跟手",
                    null,
                    HookPrefs.KEY_REFRESH),
    });

    /** 一级页面按这个顺序显示。 */
    public static final Group[] GROUPS = {AD, PURIFY, TABS, DISPLAY};

    public static Group byId(String id) {
        for (Group g : GROUPS) {
            if (g.id.equals(id)) {
                return g;
            }
        }
        return null;
    }

    /** 该组里「当前宿主支持」的项数——为 0 时一级卡片显示"当前版本不支持"。 */
    public static int supportedCount(Group group, Capability capChecker) {
        int n = 0;
        for (Item item : group.items) {
            if (capChecker.supported(item.cap)) {
                n++;
            }
        }
        return n;
    }

    /** 能力判断的抽象：模块 App 扫 APK，注入进程用 Class.forName。 */
    public interface Capability {
        boolean supported(String capKey);
    }

    /**
     * 自检：UI 里出现的每一个物理 key 都必须在 {@link HookPrefs#SWITCH_KEYS} 里登记。
     *
     * <p>漏登记的后果：那个开关在界面上存在、也能写，但 `HookPrefs` 读配置时不会包含它，
     * hook 侧拿到的永远是默认值 —— 表面上"开关没反应"。
     *
     * @return 未登记的 key 列表；为空表示一致
     */
    public static java.util.List<String> unregisteredKeys() {
        java.util.Set<String> known = new java.util.HashSet<>();
        for (String k : HookPrefs.SWITCH_KEYS) {
            known.add(k);
        }
        java.util.List<String> missing = new java.util.ArrayList<>();
        for (Group g : GROUPS) {
            for (Item item : g.items) {
                if ("tab".equals(item.kind)) {
                    continue;   // tab 的 keys 存的是文案，不是配置键
                }
                for (String k : item.keys) {
                    if (!known.contains(k) && !missing.contains(k)) {
                        missing.add(k);
                    }
                }
            }
        }
        return missing;
    }
}
