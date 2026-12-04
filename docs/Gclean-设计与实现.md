# Gclean 设计与实现

## 1. 宿主侧广告判定链路（静态取证）

目标 APK：`com.phoenix.read` 7.2.5.32（72532），27 个 dex，解包在 `apk/extract/`，
`classes3.dex` / `classes10.dex` 已用 jadx 反编译到 `refs/decoded/`。

调用链（`refs/decoded/d3/sources/`）：

```
业务侧
 └─ NsAdImpl#checkAdAvailable(String, String)            component/biz/impl/NsAdImpl.java:1933
     └─ ri2.a#checkAdAvailable(String, String)           ri2/a.java:235
         └─ ri2.a#b(ri2.c)                               ri2/a.java:66（jadx 反编译失败，看 smali 逻辑）
             ├─ NsAdApi.IMPL.getAdConfigModel()
             │    ├─ isGlobalAdAvailable                 —— 全局总闸，不能动（会连激励一起关掉）
             │    └─ adAvailableConfig.get(position)
             │         ├─ isEnabled                      —— 位置级开关
             │         └─ availableSources.contains(source)
             ├─ c(position)                              —— 各广告位的 AB 开关
             └─ f(position)                              —— 短故事场景判定
```

`ri2.a` 是 `com.dragon.read.ad.manager.NsAdConfigManagerApi` 的唯一实现（类名被混淆）。

关键配置模型（`com.dragon.read.base.ssconfig.model`）：

```java
// AdConfigModel.java
public final Map<String, AdAvailableConfig> adAvailableConfig;   // @SerializedName("ad_available_config")
public final boolean isGlobalAdAvailable;                        // @SerializedName("is_global_ad_available")

public static class AdAvailableConfig {
    public final List<String> availableSources;                  // @SerializedName("available_sources")
    public final boolean isEnabled;                              // @SerializedName("is_enabled")
}

// ShortSeriesAdConfig.java
@SerializedName("short_video_ad_enable") public boolean shortVideoAdEnable = true;

// ShortSeriesLandscapeInsertAdConfig.java
@SerializedName("landscape_insert_ad_enable") public boolean landscapeInsertAdEnable = false;

// SeriesAdConfig.java
@SerializedName("enable_multi_series_flow_ad") public boolean enableMultiSeriesFlowAd;
```

两个要点决定了实现方式：

1. **`isEnabled` / `isGlobalAdAvailable` 是 `final`**，反射改字段在 ART 上不可靠（且字段被内联）。
   可行做法是**替换 Map 里的 value 对象**（用同类构造器造一个 `isEnabled=false` 的），
   构造不出来就**删掉这个 key**——`b()` 里 `map.get(pos) == null` 同样走 false 分支。
2. **`shortVideoAdEnable` 是普通 `public boolean`**，可以直接置 false。

## 2. 两层拦截

### 2.1 配置层（主）

`AdConfigHook` hook `com.google.gson.Gson` 的所有 `fromJson(x, Class|Type)` 重载
（String / Reader / JsonReader / JsonElement 四种输入都覆盖），在 `proceed()` 拿到结果后交给
`AdConfigRewriter` 原地改写。

`AdConfigRewriter` 做有界 BFS（最大 20000 节点 / 深度 10 / IdentityHashMap 去重），
对每个对象按**字段名**识别：

| 字段名 | 动作 |
|---|---|
| `shortVideoAdEnable` | 置 false |
| `landscapeInsertAdEnable` | 置 false |
| `enableMultiSeriesFlowAd` | 置 false |
| `adAvailableConfig`（Map） | 对 `Const.BLOCKED_POSITIONS` 里的 key，替换为 disabled 实例；失败则删 key |

不认类名、不认包名、不写死嵌套路径——宿主把 `shortSeriesAdConfig` 挂在 `CommonAdConfig` 还是
`adSdkConfig.commonAdConfig` 下都无所谓，只要能从解析结果走到。

**命中缓存**：只有在「完整走完一遍且零命中」时才记住这个根类（`mNoHit`），
避免重复解析同一份配置时被跳过。这个 bug 是离线测试抓出来的（见 §5）。

### 2.2 位置层（兜底）

`AdGateHook` 对每个目标类 hook `checkAdAvailable(String, String)`：
位置命中黑名单直接返回 `Boolean.FALSE`，否则 `proceed()`。
hook 前先 `deoptimize(method)`——ART 会把高频小方法内联，内联副本不经过 hook，
表现为“大部分时候拦住了、偶尔漏一条”。

目标类两类：

- `com.dragon.read.component.biz.impl.NsAdImpl`（类名稳定，同步安装）；
- `NsAdConfigManagerApi` 的实现类（混淆名，运行时反查，1.5 s 后在后台线程安装）。

## 3. DEX 反查实现（`dex/DexIndex.java`）

不引入 DexKit（一个接口反查不值得带 native 库），自己解析 dex 的 `class_def`：

1. 从 `ApplicationInfo.sourceDir` / `splitSourceDirs` 打开 APK（ZipFile），逐 `classes*.dex` 读取；
2. **剪枝**：先在字节流里搜接口描述符 `Lcom/dragon/read/ad/manager/NsAdConfigManagerApi;`，
   没有就整份跳过——目标 App 27 个 dex 里只有 3 个含这个串；
3. 命中后解析头部：`string_ids` 0x38/0x3C、`type_ids` 0x40/0x44、`class_defs` 0x60/0x64；
4. 每个 `class_def_item`（32 字节）取 `interfaces_off`（+12），`type_list` 里逐项比对 type 描述符；
5. 命中则把 `class_idx` 转成 `ri2.a` 这样的类名。

不加载宿主类、不调隐藏 API，纯字节解析。

## 4. 版本适配与降级

| 环节 | 依赖的东西 | 宿主改动后的后果 | 兜底 |
|---|---|---|---|
| 配置层 | Gson 类名 + 字段名 | 换解析器 → `config=0` | 位置层仍生效 |
| 位置层（门面） | `NsAdImpl` 类名 | 改名 → 跳过 | DEX 反查的实现类仍生效 |
| 位置层（反查） | 接口名 `NsAdConfigManagerApi` | 接口改名 → 跳过 | 配置层仍生效 |
| 广告位名单 | 位置字符串 | 新增位置 → 不拦（符合“只做中插”的定位） | — |

启动日志会给出一行汇总，用来判断升级后有没有破功：

```
install summary: config=4 gate=1
位置层: 反查到实现类 [ri2.a]，安装 1 条 hook
```

## 5. 验证记录

### 5.1 DEX 反查（离线，真实 dex）

```
> java -cp "tools\probe;android.jar" DexProbe apk\extract\classes3.dex com.dragon.read.ad.manager.NsAdConfigManagerApi
classes3.dex       18ms  [ri2.a]
合计实现类 1 个
```

与 jadx 反编译结果一致（`ri2/a.java:17 public class a implements NsAdConfigManagerApi`）。

### 5.2 配置改写（离线，JVM）

`tools/test/RewriterTest.java` 用与宿主同形的假模型跑十项断言，结果：

```
[PASS] 有改写发生
[PASS] 竖屏中插关掉
[PASS] 连播插入关掉
[PASS] 无关开关不动
[PASS] 全局广告位开关不动
[PASS] 竖屏中插位置被置为不可用
[PASS] 横屏中插位置被置为不可用
[PASS] 激励位保持可用
[PASS] 激励位的 source 列表保留
[PASS] 重复解析仍然拦截
```

第 10 项第一次跑是 **FAIL**：原实现按「根节点没命中」就缓存，导致同一份 JSON 二次解析被跳过。
已改为「整轮零命中才缓存，且遍历被截断时不缓存」。

### 5.3 构建产物

```
app-release.apk   140,681 B
SHA256            3c744ad31a8b14c10319bf412e86963d893480c549bee7330540ca313c060634
签名              CN=Gclean（apksigner verify 通过）
```

> 构建带时间戳，重新构建后哈希会变；以 `certutil -hashfile` 现算为准。

## 6. 真机验证（2026-12-04）

设备：小米 `2206122SC`，Android 12（SDK 31），arm64-v8a，KernelSU 提权；
框架 **Vector v2.2 (3080)**；宿主 **com.phoenix.read 7.4.7.32 (74732)**。

安装方式（无管理器 UI 时走 Vector CLI）：

```bat
adb install -r -g app-release.apk
adb shell su -c '/data/adb/lspd/cli modules enable dev.gclean.module'
adb shell su -c '/data/adb/lspd/cli scope add dev.gclean.module com.phoenix.read/0'
```

冷启后的日志（已去重）：

```
gclean-1.0.0 loaded in com.phoenix.read, framework=Vector 2.2, api=102
配置层 hook 已安装: Gson.fromJson(...)  ×7
位置层 hook 已安装: com.dragon.read.component.biz.impl.NsAdImpl#checkAdAvailable
install summary: config=3 gate=1 refresh=1
配置改写: com.dragon.read.base.ssconfig.model.ShortSeriesAdConfig.shortVideoAdEnable -> false
配置改写: com.dragon.read.base.ssconfig.model.ShortSeriesLandscapeInsertAdConfig.landscapeInsertAdEnable -> false
配置改写: com.dragon.read.base.ssconfig.model.SeriesAdConfig.enableMultiSeriesFlowAd -> false
配置改写: com.bytedance.tomato.onestop.config.model.SeriesAdConfig.enableMultiSeriesFlowAd -> false
配置改写: AdConfigModel.adAvailableConfig 关闭 4 个广告位
位置层 hook 已安装: eg3.a#checkAdAvailable
位置层: 反查到实现类 [eg3.a]，安装 1 条 hook
```

进入《剑神归来》第 156 集播放器、连续切集后的拦截记录：

```
15:35:49 拦截广告位: landscape_short_series_ad (via eg3.a)
15:36:05 拦截广告位: landscape_short_series_ad (via eg3.a)
15:36:09 拦截广告位: landscape_short_series_ad (via eg3.a)
15:36:14 拦截广告位: landscape_short_series_ad (via eg3.a)
15:36:18 拦截广告位: landscape_short_series_ad (via eg3.a)
```

每次切集宿主询问 3 次（对应不同 source），全部返回 false；期间无崩溃，进程存活。

**版本漂移验证**：7.2.5.32 上实现类是 `ri2.a`，7.4.7.32 上是 `eg3.a`——与我们写死的类名无关，
DEX 反查自动跟上，这正是该设计的价值。

## 7. 性能整改（2026-12-04 第二轮）

现象：进 App 感觉卡。先量化，再改。

### 7.1 先排除刷新率

```
dumpsys SurfaceFlinger --latency "<主窗口 layer>"
→ 8333333        # 8.33ms = 120Hz
```

主窗口与视频 Surface 都是 120Hz，`settings get system peak_refresh_rate` = 120，
系统没有锁 60。掉帧率实测 7.00%（模块开）/ 7.76%（模块关）——宿主自己就掉，与模块无关。

宿主唯一会主动降档的地方是阅读器：`com.dragon.read.reader.ui.g2` 按 AB 配置挑 Display.Mode，
仿真翻页时挑**最低**刷新率那档，写 `preferredDisplayModeId`。于是加了 `RefreshRateHook`：
hook `Window#setAttributes`，见到 `preferredDisplayModeId != 0` 就清成 0（不指定），
让系统按峰值跑。不硬抬刷新率，避免和系统自适应打架。

### 7.2 三处真实开销

| 问题 | 数据 | 修法 |
|---|---|---|
| `WeakHashMap` 被多线程并发读写 | Gson 解析在多线程；旧代码用 `Collections.newSetFromMap(new WeakHashMap<>())` 做缓存 | 换 `ConcurrentHashMap`（Java 8 的 HashMap 并发写会损坏结构） |
| 每个 Gson 结果都全量 BFS | 8s 内 1115 次深遍历，1.3 万次调用 | 加 `interesting(Class)` 按类缓存的廉价预判，只对“类上直接挂着目标字段”的对象深走 |
| DEX 扫描压在启动窗口 | 找到 `eg3.a` 前读了 12 个 dex / 118MB，耗时 1.9s，落在启动后 1.2–3.1s | 结果按 APK 指纹（大小+修改时间）缓存到 `dataDir/gclean_dex.cache`；首次扫描推迟到 10s 后，线程降到 `THREAD_PRIORITY_BACKGROUND`，找到即停 |

整改前后（同一台机、同一版本、冷启后 8s 采样）：

```
修前  perf: gson=30309 walks=1115 avg=13us max=16206us total=185ms | dex=1922ms/12files/118MB
修后  perf: gson=29712 walks=18   avg=2us  max=4706us  total=77ms  | dex=0ms/0files/0MB
```

慢路径埋点（`rewrite` 超过 5ms 打一行类名）抓到的典型样本是
`com.dragon.read.base.ssconfig.model.LibraAdConfig`（10ms、0 命中）和
`com.aweme.im.saas.business.account.model.OpenUser`（16ms、0 命中）——前者已靠收紧前缀干掉，
后者是首次反射的一次性成本，跑在后台解析线程，不影响 UI。

### 7.3 侧边栏入口：技术上做不了（有实证）

目标：在「常用功能 / 我的预约 / 我的下载」下面加一项。

- 7.2.5.32 的路径是 `HongguoMineViewModel.A1(List<MyTabCellData>)` → `new l(type, name, ...)`，
  可以在入参的 `myTabSubCellData` 里插一条。此方案已实现并编译通过。
- 真机（7.4.7.32）上 `mine=0`，一查：该版本「我的」页重写为 **Compose + KMP**，
  `kmp.mine.model.l` 从数据类变成了 ViewModel。
- 用 uiautomator 抓抽屉控件树，关键行是
  `class="androidx.compose.ui.platform.ComposeView"`——**没有 RecyclerView/adapter**，
  `getItemCount+1` 这类注入方式全部失效。
- 又写了运行时探针 hook `SidebarPageDataManager.a(MyTabCellData)`，打开抽屉时**零输出**，
  说明这条数据路径也不再走。

结论：要在抽屉里精确插一项，得改 KMP 状态流（`x96.c` StateFlow）的构造，成本与风险都不匹配收益。
最终改为模块自带的独立说明页（`ui/AboutActivity`，桌面图标进入），干净、不受宿主重构影响。
网上也没有找到「往宿主 Compose 抽屉插项」的先例可抄。

### 7.4 顺带修掉的可用性问题

- `minSdk 26 → 29`：`onPackageReady` 是 API 29 才有，26/27/28 上模块会静默不生效。
- 模块简介：现代 API 的 `module.prop` 只认 `minApiVersion`/`targetApiVersion`/`staticScope`，
  名称取 `android:label`、简介取 `android:description`。之前写在 module.prop 里的
  `name/author/description` 全被忽略，导致管理器里显示为空——已改为资源声明（中英双语）。

## 8. 分发给别人能不能用

能装、能用，但有四个前提必须写清楚，否则对方会觉得“装了没反应”：

| 项 | 状态 | 说明 |
|---|---|---|
| 架构 | 全兼容 | 纯 Java，无 `.so`，arm64/arm32/x86 通吃 |
| Android 版本 | 10+ | `minSdk=29`；低于 10 装不上（会提示不兼容，不会静默失败） |
| 框架 | LSPosed 2.x / Vector | 必须支持 libxposed API 102。LSPosed 1.9.x 读不到 `META-INF/xposed/*`，模块可能根本不出现 |
| 红果版本 | 7.2.5.32 / 7.4.7.32 已验证 | 开关按字段名、混淆类按 dex 反查，小版本升级一般无需改模块 |

其它注意：

- **签名是自签**（`CN=Gclean`）。对方如果装过别人类似模块的同包名改包版，要先卸载，否则报签名冲突。
- **作用域锁定**：`staticScope=true`，用户不能把模块扩展到你声明之外的应用（这是有意的，避免误伤）。
- **首启有一次性开销**：第一次（或红果升级后）会在启动 10 秒后扫一遍 APK 找混淆实现类，
  低端机约 1–3 秒，扫完写缓存，之后每次启动 0 毫秒。
- **失效自查**：`adb logcat -s Gclean`，看到 `install summary: config=3 gate=1 refresh=1` 就是好的；
  `config=0` 说明宿主换了 JSON 解析方式，`gate-discovered=0` 说明 dex 反查没命中。

## 9. 第三轮：入口页与细节优化（2026-12-04 收尾）

### 9.0 可调开关（跨进程配置）

原来是纯只读说明页，没有能调的开关。补上：

**机制**：libxposed API 102 的 **Remote File**——模块 App 用
`XposedServiceHelper` 拿到框架服务 → `XposedService.openRemoteFile("gclean.conf")` 读写；
注入进程用 `XposedModule.openRemoteFile("gclean.conf")` 只读同一份文件。
不需要 ContentProvider，不需要 `MODE_WORLD_READABLE`，改完即时生效。

**坑**：`io.github.libxposed:service:102.0.0` 要求 `compileSdk 37`（本机只有 36），
`service:101.0.0` 只要求 36 —— 用 101，框架向下兼容 101 的 service 协议。

**配置格式**（纯文本，省掉 JSON 解析依赖）：

```
midroll=1
pause=1
refresh=1
```

**读取端**：`Prefs.refreshIfStale()`，2 秒 TTL 惰性刷新，避免每次 hook 都读盘。

**生效验证**（真机）：

```
关掉「暂停位广告」后重启红果：
install summary: config=3 gate=1 refresh=1 | midroll=true pause=false refresh=true
配置改写: AdConfigModel.adAvailableConfig 关闭 3 个广告位      ← 少了 series_pause_ad
```

开关与功能的对应：

| 开关 | 影响 |
|---|---|
| 中插广告 | `short_series_ad` / `landscape_short_series_ad` / `landscape_short_series_pause_ad`，以及 3 个 boolean 字段的改写 |
| 暂停位广告 | `series_pause_ad` |
| 强制高刷 | `RefreshRateHook` 是否清 `preferredDisplayModeId` |

| 项 | 说明 |
|---|---|
| 桌面入口 | 新增 `ui/SettingsActivity`（早期叫 AboutActivity）+ 图标，页面内容含功能范围、生效条件、适用版本 |
| 配置层 hook 收敛 | 7 个 `fromJson` 重载 → 3 个（`String+Class`、`String+Type`、`JsonReader+Type`）。Gson 内部 String→Reader→JsonReader 会收敛，Reader/JsonElement 重载是多余的；`JsonReader+Class` 这个重载本身不存在 |
| 位置层计数 | 日志打满（20/30 条）后不再走原子自增，稳定态只剩一次 `Set.contains` |
| 图标 | 之前 `icon=''`，MIUI 桌面上是个空白占位，很难找；现在有 adaptive-icon + 纯矢量兜底 |

桌面图标在 MIUI 上不会出现在第一页（第一页只放常用），需要打开应用抽屉搜「净果」，
或直接 `adb shell am start -n dev.gclean.module/.ui.SettingsActivity`。

## 10. 第四轮：界面净化与隐藏图标（2026-12-04）

### 10.1 界面净化（照抄 clear-tomato）

参考 `refs/src/clear-tomato/.../FloatingBall.kt`（GPL-3.0）。它的思路是不拦 View 创建
（会误伤正常界面），而是关「要不要显示」的开关或让挂载方法返回 null。

类名在红果 7.4.7.32 上逐个核对过：

| 目标 | 类 | 命中方式 |
|---|---|---|
| 金币 / 红包挂件 | `com.bytedance.ug.sdk.kmp.novel.pendant.manager.PendantController` | `(ViewGroup, int, Context)` 参数表 |
| 继续看悬浮球 | `com.dragon.read.kmp.bookmall.floatview.FloatViewShowManager` | `(Context)` 参数表 |
| 首页悬浮窗 | `com.dragon.read.pages.main.z` | `h(Activity)` |
| 一键领红包 | `com.bytedance.ug.sdk.novel.pendant.PendantFloatTipsServiceImpl` | `tryShowFloatTips` |
| 冷启动增长条 | `com.dragon.read.polaris.cold.start.l` | `m` / `tryShowLowTakeCashFloatingView` |

红果实测 `purify=6`（6 个点全中）；漫剧 `purify=3`（漫剧本来没那么多悬浮件）。

### 10.2 隐藏桌面图标

照抄 hongguo 的做法：把 LAUNCHER 入口从 Activity 挪到 `activity-alias`（`.LauncherAlias`），
用 `PackageManager.setComponentEnabledSetting` 启用/停用。

真机验证：

```
隐藏后  cmd package query-activities ... LAUNCHER | grep gclean   → 无输出
恢复后  → name=dev.gclean.module.LauncherAlias
```

隐藏后可以从 **LSPosed/Vector 的模块列表**直接打开（管理器里点模块能启动它），
也可以用 `adb shell am start -n dev.gclean.module/.ui.SettingsActivity`；
设置页文案已按这个说法改过。这个开关**默认关闭**。

### 10.3 开关与默认值

| 开关 | 默认 | 说明 |
|---|---|---|
| 中插广告 | 开 | |
| 暂停位广告 | 开 | |
| 强制高刷 | 开 | |
| 界面净化 | **开** | 用户明确要求屏蔽红包；纯引流组件，误伤可手动关 |
| 隐藏桌面图标 | **关** | 隐藏后不好恢复 |

### 10.4 漫剧（com.kylin.read）初测

```
install summary: config=3 gate=1 refresh=1 purify=3 | midroll=true pause=true refresh=true purify=true
install summary: gate-discovered=1 | perf: ... hits=12 ...
```

注入、配置改写、DEX 反查都正常；播放链路里广告是否真被拦没有逐一观察。

## 11. 第五轮：底部导航 / 版本检测 / 命名规范（2026-12-04）

### 11.1 底部导航精简

参考 clear-tomato 的 `BottomTabs.kt` 和 hongguo 的 `BottomTabControls.kt`。前者走
`com.dragon.read.pages.main.m#c(ViewGroup, BottomTabBarItemType)` 返回 null，
但**在 7.4.7.32 上这个方法根本不被调用**（hook 装上、运行期零命中）。

真正的入口在底栏控件自己身上：

```java
// com.dragon.read.widget.BottomTabBarLayout extends ConstraintLayout
public final void r3(ex7.g gVar) {
    ((ArrayList) this.f336124g).add(gVar);   // getTabButtonList()
    gVar.getView().setLayoutParams(getDefaultLayoutParams());
    ViewUtil.removeViewParent(gVar.getView());
    addView(gVar.getView());
}
```

hook 掉 `r3` 整个方法不执行 = 这颗 tab 从未被添加。判断用**tab 上的文本**
（首页/剧场/商城/福利/我的），比枚举名直观；取不到文本就放行。

真机验证：关掉「福利」重启红果，底栏从 5 颗变 4 颗且自动均分；
配置 `tabs=[福利]`；恢复后 5 颗回来。

### 11.2 已安装目标应用的版本

设置页「目标应用」直接查 `PackageManager`：

```
红果短剧   7.4.7.32 (74732)
红果漫剧   7.4.7.32 (74732)
```

Android 11+ 需要包可见性声明，否则查不到：

```xml
<queries>
    <package android:name="com.phoenix.read" />
    <package android:name="com.kylin.read" />
</queries>
```

### 11.3 隐藏图标后的恢复方式（修正）

之前写「只能 adb 或重装」不准确：**LSPosed/Vector 管理器的模块列表里可以直接打开模块**，
设置页文案已改成这个说法。

### 11.4 命名规范整改

| 旧 | 新 | 原因 |
|---|---|---|
| `AboutActivity` | `SettingsActivity` | 早就是设置页了，不是"关于" |
| `AdGateHook` | `AdPositionHook` | "Gate" 含义不明，它拦的是广告位判定 |
| `GLog` | `GcleanLog` | 缩写不规范，且容易与 `android.util.Log` 混 |
| `Const` | `Constants` | 单数名装多个常量 |
| `Perf` | `PerfStats` | 缩写不规范 |
| `Prefs` | `HookPrefs` | 与 App 侧 `RemoteStore` 不对称 |
| `RemoteStore` | `SettingsStore` | 说清是"设置存取" |

批量替换用 `tools/rename.ps1`（正则 `\b旧名\b`，避免误伤 `Constants` 里的 `Const` 片段）。

## 12. 分应用配置（红果 / 漫剧 各自一套）

原来只有一份全局配置：`tabs_hidden=福利` 这种 key 不带包名，红果短剧和红果漫剧读的是同一份，
改一个两个都变。这不对——它们是两个 App。

**调研**：LockPerm（`io.github.sunilxsk.lockperm`，同 libxposed 102）是"每 App 独立配置"的现成例子，
它靠 LSPosed 管理器「应用」页给每个已勾选作用域的应用一个「配置」按钮。那个入口需要模块在
manifest 声明 meta-data，在 Vector 上不一定有——所以**不依赖它**，自己实现一套，两种模式都支持。

**键名格式**（`<scope>.<key>`）：

```
separate=0                  # 0=共用，1=分应用（全局项，不带前缀）
shared.midroll=1            # 共用配置
shared.tabs_hidden=福利
com.phoenix.read.midroll=0  # 分应用模式下的覆盖
com.kylin.read.midroll=1
```

**读取顺序**（`HookPrefs.value`）：当前 scope → `shared` → 无前缀旧键。
第三级是为了兼容上一版写下的 `midroll=1` 这种老配置，升级不会丢设置。

**注入侧**：`GcleanModule.onPackageReady` 里 `HookPrefs.setPackage(pkg)`，
`scope()` 返回 `separate ? 当前包名 : "shared"`。

**UI**：设置页「配置范围」卡片一个「分应用配置」开关；打开后出现
`共用 / 红果短剧 / 红果漫剧` 三个 chip，切换即重建页面，所有开关读写对应 scope。
「隐藏桌面图标」属于模块本身而不是目标 App，只在「共用」页显示。

**真机验证**（同一份配置文件，两个 App 读到不同值）：

```
配置文件：separate=1, com.phoenix.read.midroll=0, com.kylin.read.midroll=1
红果  install summary: ... | scope=com.phoenix.read midroll=false ...
漫剧  install summary: ... | scope=com.kylin.read     midroll=true  ...
```

UI 写入方向也验证过：在「红果漫剧」页关掉界面净化，文件里出现 `com.kylin.read.purify=0`。
切回共用后两个 App 都变成 `scope=shared midroll=true`。

> 顺带发现旧配置残留：`tabs_hidden=剧场,商城,福利` 是之前测试多次点击累积的，已清理。

### 12.1 修掉的 UI 逻辑 bug

1. **分应用开关关不掉（用户报的）**：`readSwitches()` 里没有 `separate` 这个键，
   而 `bindValues()` 对所有开关统一刷新，取不到值落到默认 `true`——
   于是每次点「关」→ 写盘成功 → 页面重建 → 又被刷成「开」。
   修法：`bindValues()` 跳过 `KEY_SEPARATE`（它由 scopeCard 自己管理）。

2. **交互改成用户要求的样子**：分应用开启后只显示 `红果短剧 / 红果漫剧` 两个 chip，
   「共用」chip 移除——关掉开关就是共用，开着就一定是某个 App。
   关掉开关时 scope 自动回到 `shared`；打开时自动落到红果（避免停在共用）。

3. **服务未绑定时 chip 不出现**：首帧渲染读不到配置，按「共用」画了；
   服务连上后发现 `separate` 与渲染时不一致才重建。加了
   `mRenderedSeparate/mRenderedScope` 对比。

4. **切 scope 后滚动位置跳回顶部**：切 chip 会重建页面，加了 `mScrollY` 保持；
   但切 scope 时主动回顶部（下面的开关变了，停在原地反而看不到）。

5. **onResume 轮询叠加**：每次 onResume 都起一条 6 次的轮询链，反复进出会叠加；
   加 `mPolling` 门闩。

6. **`HookPrefs.sRaw` 死字段**：声明赋值但从未读取，删除。

### 12.2 全盘复查（用户报"按钮闪一下 + 怀疑覆盖值没失效"）

**按钮闪一下**：`build()` 造出来的 Switch 是默认值，等 `bindValues()` 才设成实际值——那一帧就是闪。
改成 `switchRow/tabRow` 构造时就用真实值渲染，`bindValues()` 只负责连接状态和外部同步。

**覆盖值失效怀疑**（用户场景：漫剧中插/暂停关掉 → 关闭分应用 → 应读共用值）：
先查代码，`value()` 的回落顺序是对的（当前 scope → shared → 裸键）；`separate=0` 时
`scope()=shared`，`com.kylin.read.midroll=0` 不会被读到。真机验证：

```
配置：separate=0, shared.midroll=1, com.kylin.read.midroll=0, com.kylin.read.pause=0
漫剧  install summary: ... | scope=shared midroll=true pause=true ...
```

覆盖值确实不生效，**不是老逻辑**。但之前只验证过红果、没验证过"漫剧有覆盖值"这个组合，验证缺口是真的。

**本轮另修 3 处**：

7. **`HookPrefs.apply()` 自引用**：读 `separate` 走 `value()` → `scope()` → 依赖**上一次**的 `separate`。
   自己读自己的状态用自己，语义错误（目前没暴露是因为没人写过 `<包名>.separate`）。改为直接读裸键。
8. **`FloatCleanHook` 同名重载只 hook 第一个**：`hookMountMethod/hookNamedMethod` 命中即返回。
   改为 hook 全部匹配方法，同名重载不再漏。
9. **`BottomTabHook.findText` 深度 6 → 8**：tab 按钮嵌套深时取不到文案，导致无法隐藏。

### 12.3 按设备实际状态渲染（用户报"漫剧没装还显示 chip"）

**问题本质**：UI 和配置逻辑都假设了「红果 + 漫剧一定都存在」，没有从设备真实安装状态出发。
同类问题不止这一个，一起扫了：

| 问题 | 类别 | 修法 |
|---|---|---|
| 分应用 chip 显示已卸载的 App | 假设 App 存在 | chip 只列 `installedTargets()` |
| 只装一个 App 时「分应用配置」开关没意义 | 同上 | `multiApp = installed.size() >= 2`，不足就不显示开关 |
| scope 可能指向已卸载的包（卸载后残留） | 同上 | `build()` 里纠正到第一个已安装包 |
| 「强制高刷」在 60Hz 设备上没意义 | 假设设备能力 | `supportsHighRefresh()` 取 `Display.getSupportedModes()` 最高刷新率，≤60 就不显示该开关 |
| 底栏 tab 列了 11 个（书架/会员/消息…） | 假设 tab 集合 | 缩回两个 App 都可能出现的 6 个；不存在的 tab 写进 tabs_hidden 无副作用 |
| 两个 App 都没装时还在显示开关 | 同上 | 直接显示「设备上没装目标应用，开关暂时无效」并返回 |

真机验证（当前设备只装红果、漫剧已卸载）：

```
配置范围
当前只装了一个目标应用，配置直接对它生效      ← 无开关、无 chips
...
目标应用
红果短剧   7.4.7.32 (74732)                 ← 没装的不占位置
```

**同类问题的判据**：凡是"按某个外部状态分支"的地方（设备装了什么、屏幕支持什么、
框架连没连、配置存不存在），都要先问一句「这个状态如果不存在会怎样」——
之前只处理了框架连接和配置缺失，漏了设备侧。

### 12.4 生效时机（用户质疑"2 秒后生效"是不是真的）

**不全是。** 查各 hook 的调用时机：

| 开关 | hook 调用时机 | 实际生效 |
|---|---|---|
| 中插 / 暂停 / 高刷 | `checkAdAvailable` / `setAttributes` 每次都调 | 即时 |
| 界面净化 | 挂件**创建/显示**时一次 | 已显示的不回炉 → 重启 |
| 底部导航 | tab **创建**时（Activity 创建一次） | 已创建的不回炉 → 重启 |

用户拍板：**统一按「重启红果后生效」**，不搞两套说法（区分反而复杂、也没意义）。
UI 全部改为「已保存，重启红果后生效」，页面底部加一句「改完设置强停红果一次」。

### 12.5 本轮另修

10. **`separate=1` 残留导致死循环**：只装一个 App 时配置里若残留 `separate=1`，
    `build()` 渲染成 false（`readSeparate() && multiApp`），但 `pollService` 读到 true
    → 不一致 → 无限 reload。`build()` 里就地清理无效状态。
11. **写失败不回滚**：开关写入失败时 UI 状态已变但配置没变，视觉上"生效了"。
    统一在写失败时 `button.setChecked(!checked)` 回滚。

### 12.6 已知限制（不打算现在做）

- `TAB_LABELS` 是常见 tab 的集合，宿主升级改文案会匹配失效（不匹配就放行，无副作用）。
- 配置层改写只做 `true → false`，关闭开关后字段不会自动恢复 true，要等下次配置解析
  （下拉刷新/重启）；但兜底层会立即放行，用户感知是即时的。
- 混淆类名随版本变：接口实现类靠 dex 反查兜底，挂件/tab 靠方法签名兜底，都做了"找不到就跳过"。

### 12.7 第八轮：全量审计（2026-12-04）

用户要求"只做旧逻辑审核、旧页面审核，不新增功能"，并明确：**生效时机统一按「重启应用后生效」**，
不区分即时/重启（模块圈通用做法，简单不误导）。同时删掉上一轮加的「重启应用」按钮——
没 root 杀不了进程，两个 App 都在运行时也不该乱杀，这个功能没意义。

审计发现并修掉：

| 问题 | 性质 | 修法 |
|---|---|---|
| 「隐藏桌面图标」只在共用页显示 | 设计矛盾 | 图标是模块级的，改常驻；写入用 `writeGlobalSwitch` 固定写 `shared.*`，不随分应用 scope 变 |
| `pollService` 比较 `readSeparate()` 原始值，`build()` 渲染用 `readSeparate() && multiApp` | **会死循环** | 两边统一用「生效值」比较；只装一个 App 时残留的 `separate=1` 不再触发无限 reload |
| `findText` 深度优先取第一个 TextView | 误判 | tab 按钮可能有角标（「签到」红点），改成取**最长**文本（tab 名几乎总比角标长） |
| `EFFECT_HINT` 常量声明未用 | 死代码 | 删除 |
| README/SUMMARY 引用「重启应用」按钮 | 文档与代码不一致 | 同步改为"改动后需重启应用生效" |

**验证方式的教训**：手动 `cp` 配置文件到 `/data/adb/lspd/modules/<pkg>/files/` 来构造测试场景，
然后 `cat` 验证——这个方法**不可靠**。框架的 remote file 与磁盘文件不同步，
`cat` 看到的可能是旧内容。验证必须走模块 App 自己的读写路径（设置页开关、诊断导出）。

真机验证（只装红果、漫剧未装）：

```
install summary: config=3 gate=1 refresh=1 purify=6 tabs=1 | scope=shared midroll=true ...
配置改写: AdConfigModel.adAvailableConfig 关闭 4 个广告位
诊断: scope=shared separate=0        ← 残留的 separate=1 已被自动清理
```

边界推理（漫剧单独存在，逻辑与红果对称）：`installedTargets()` 只含 kylin → `multiApp=false`
→ 不显示分应用开关、scope 落 shared、「目标应用」只列漫剧；残留的 `separate=1` 会被清理。

### 12.8 开源

仓库：<https://github.com/ilhmtfmlt2/gclean>（public，署名 HarrySuta）。

入库范围：`module/`（源码）、`docs/`、`tools/`（自有脚本）、`README.md`。
排除：`refs/`（第三方参考项目源码，版权不属于本项目）、`apk/`、
`module/keystore/`（签名私钥）、`tools/` 里的第三方 jar/zip（apktool、jadx、libxposed 解包）。

## 13. 能力探测与细粒度配置（2026-12-04）

用户要求：不要硬编码功能列表，要**动态从系统提取**、按能力显示，每一级做细。
参考了抖音某个模块的做法（进去先扫接口状态，支持才给开）。

### 13.1 能力探测

模块 App 侧扫宿主 APK 的 dex（字节包含，不解析结构），判断关键类是否存在：

| 能力 | 锚点类 | 控制 |
|---|---|---|
| `ad.gate` | `NsAdImpl` | 位置层 4 个广告位开关 |
| `ad.config` | `Gson` | 配置层 3 个字段开关 |
| `tabs` | `BottomTabBarLayout` | 底部导航 |
| `purify.pendant` | `PendantController` | 金币挂件 |
| `purify.pendantTips` | `PendantFloatTipsServiceImpl` | 一键领红包 |
| `purify.mainFloat` | `pages.main.z` | 首页悬浮窗 |
| `purify.continueBall` | `FloatViewShowManager` | 继续看悬浮球 |
| `purify.growth.m` / `purify.growth.cash` | `polaris.cold.start.l` | 两条增长条 |

宿主升级把类删了 → 探测结果 false → UI 自动隐藏该开关，不会给用户一个按了没反应的东西。

**为什么不写进 remote file 给 hook 侧用**：注入进程的 `openRemoteFile` 是只读的，写不了。
能力表只给 UI 用（决定显示），hook 侧自己判断 hook 装没装上。

### 13.2 细粒度配置

粗粒度的 `midroll`/`pause`/`purify` 总开关拆成 13 个独立 key：

```
ad.short_series_ad=1          ← 位置层拦截
ad.landscape_short_series_ad=1
ad.landscape_short_series_pause_ad=1
ad.series_pause_ad=1
ad.shortVideoAdEnable=1       ← 配置层改写
ad.landscapeInsertAdEnable=1
ad.enableMultiSeriesFlowAd=1
purify.pendant=1              ← 界面净化
purify.pendantTips=1
purify.mainFloat=1
purify.continueBall=1
purify.growth.m=1
purify.growth.cash=1
```

好处：能单独关某一项而不影响其它（比如只关竖屏中插、留横屏）。

### 13.3 分级 UI

一级是分组卡片（广告拦截 / 界面净化 / 底部导航 / 显示），点进去二级看该组的细粒度开关，
顶部「← 返回」回一级。不支持的项在二级页里直接不显示。

### 13.4 多包探测与标注（逻辑修正）

用户指出：漫剧装回来后，如果两边类不一样怎么办？原实现 `activeTargetPkg()`
在共用模式下**只探测红果**，漫剧的能力被忽略——这是 bug。

修正后的规则：

| 模式 | 探测范围 | 显示 |
|---|---|---|
| 共用 | 探测**两个包取并集** | 有一个支持就显示；两个都装了时标注「仅短剧 / 仅漫剧」 |
| 分应用 | 只探测当前 scope 的包 | 显示该包支持的 |

标注只在**两个 App 都装了**时出现——只装一个时标"仅短剧"毫无意义。

**UI 与 hook 的口径一致性**：hook 侧（`FloatCleanHook` 等）找不到类就跳过，
锚点类与 `CapabilityProbe.CAP_ANCHORS` 是同一批。所以「UI 显示 = hook 真装上」是对齐的，
不会出现"UI 显示支持但 hook 没装上"。

**为什么能力表不传给 hook 侧**：注入进程的 `openRemoteFile` 只读，写不了；
而且 hook 侧天然知道自己装没装上（`Class.forName` 成不成功），不需要外部告知。
能力表只服务 UI 的显示决策。

### 13.5 全选 / 全不选

二级页底部加「全选」「全不选」，批量设置该组里所有**支持**的项。

### 13.6 文案重构：按用户视角，不按技术实现

用户批评："竖屏中插开关 / 增长条 m / 横屏竖叉开"这些是开发黑话，用户看不懂。

参考 zen 的写法（本地反编译 `z/C6.java` 的设置项定义）：

```
分组：净化与拦截 ｜ 开屏 · 信息流 · 直播 · 弹窗屏蔽
项：  拦截开屏广告 ｜ 跳过开屏页，直接进首页
      屏蔽打扰弹窗 ｜ 推送申请 · 推送引导 · 评分弹窗 · 青少年模式提示
分组：界面精简 ｜ 顶栏分类 · 底栏 tab
项：  隐藏底部 tab 项 ｜ 勾选要隐藏的底栏项
```

**规律**：分组副标题列覆盖范围；项标题是「动词 + 对象」；项副标题说清具体拦什么。

据此重写：

| 原来（技术） | 改成（用户视角） |
|---|---|
| 竖屏中插 + 竖屏中插开关 | **拦截切集广告** ｜ 竖屏看剧切下一集时插入的全屏广告 |
| 横屏中插 + 横屏插入开关 | **拦截横屏广告** ｜ 横屏播放器里插入的广告 |
| 竖屏暂停位 + 横屏插入 | **拦截暂停广告** ｜ 暂停时压在画面上的广告 |
| 连播插入开关 | **拦截连播广告** ｜ 连续看多集时插入的广告 |
| 金币挂件 + 一键领红包 | **屏蔽金币红包挂件** ｜ 首页和播放页浮着的金币 / 红包 / 签到入口 |
| 首页悬浮窗 | **屏蔽首页弹窗** ｜ 进首页时弹出的活动 / 福利浮层 |
| 继续看悬浮球 | **屏蔽继续观看悬浮球** ｜ 退出播放页后浮在屏幕上的「继续观看」球 |
| 增长条 m + 增长条 cash | **屏蔽提现引导条** ｜ 冷启动时冒出来的提现 / 做任务提示 |
| 首页 [开] | **隐藏首页** ｜ 打开后底栏不再显示「首页」 |

**关键设计**：一个 UI 开关对应**多个物理 key**（比如"拦截切集广告"同时控制位置层
`ad.short_series_ad` 和配置层 `ad.shortVideoAdEnable`，两个都关才彻底）。
这是实现细节，不暴露给用户——用户只关心"这个场景的广告拦不拦"。

底部导航语义也翻了：原来开关开=显示，现在**开=隐藏**，与「隐藏首页」文案一致。

### 13.7 真机验证

关掉「竖屏中插」后重启红果：

```
install summary: ... switches=12/13 ...
配置改写: AdConfigModel.adAvailableConfig 关闭 3 个广告位   ← 从 4 个变 3 个
```

`short_series_ad` 不再被改写，其余 3 个照常——细粒度真的生效。

## 14. 未验证项

- 竖屏中插 `short_series_ad`、暂停位 `series_pause_ad` 尚未在真机上观察到调用
  （本次只验证了横屏播放器这一条链路；两个位置已被同一张 `adAvailableConfig` 表关掉）。
- 开屏、推荐流、评论区、创作者广告不在设计范围内，未做任何处理。
- 加固/风控：宿主带 covode、metasec、npth 等，但广告配置解析在 Java 层，未观察到针对性检测。
