## 说明（重要）

我的工具集为只读（`search_file` / `search_content` / `read_file` / `lsp`），**无法创建文件**，因此无法把文档实际写入 `d:\Ai\Gclean\docs\ref-Peeler-hongguo.md`。下面是应写入该文件的完整文档内容（可直接保存），末尾给出 ≤15 行摘要。参考仓库源码未做任何修改。

---

# Peeler 与 hongguo 参考实现对照分析

分析对象：`d:\Ai\Gclean\refs\src\Peeler`、`d:\Ai\Gclean\refs\src\hongguo`

---

## 0. 总览对比

| 维度 | Peeler（削皮刀） | hongguo（红果综合模块） |
|---|---|---|
| applicationId | `io.github.lnzx.peeler`（namespace/源码包 `io.ads.peeler`） | `xyz.kejiyu.hongguo`（同名 namespace） |
| 语言 | Java（单文件） | Kotlin（55 个 kt 文件，`Hooks.kt` 约 571 KB / `DexTargets.kt` 约 108 KB） |
| 入口类 | `io.ads.peeler.HookModule` | `xyz.kejiyu.hongguo.MainHook` |
| 目标包 | `com.phoenix.read`、`com.kylin.read` | `com.phoenix.read`、`com.phoenix.read.oversea.gp`（+ 自身包做 demo） |
| 核心手法 | Gson 反序列化后按字段存在性改配置 | DexKit 自动查询 + 固定适配表 + 大量具名/混淆类 hook + View 树改写 |
| 代码量级 | ~295 行、2 条 hook | ~1.1 万行 + 25 个 installer，~96+ 个 hook 点 |
| 有无 UI | 无（无 Activity，无桌面图标） | 有：模块关于页 + **注入宿主进程内的设置面板** |

---

## 1. 模块入口 / libxposed API 102 框架用法

### 1.1 声明方式：使用 `resources/META-INF/xposed/`，两仓库**均无** `assets/xposed_init`

现代化 API 101/102 模块不使用 `assets/xposed_init`，改用 `META-INF/xposed/` 三件套：

**Peeler**
- `app/src/main/resources/META-INF/xposed/java_init.list:1` → `io.ads.peeler.HookModule`
- `app/src/main/resources/META-INF/xposed/module.prop:1-3` → `minApiVersion=101` / `targetApiVersion=102` / `staticScope=true`
- `app/src/main/resources/META-INF/xposed/scope.list:1-2` → `com.phoenix.read`、`com.kylin.read`

**hongguo**
- `app/src/main/resources/META-INF/xposed/java_init.list:1` → `xyz.kejiyu.hongguo.MainHook`
- `app/src/main/resources/META-INF/xposed/module.prop:1-5` → `minApiVersion=102` / `targetApiVersion=102` / `staticScope=true` / **`exceptionMode=protective`** / **`autoHotReload=true`**
- `app/src/main/resources/META-INF/xposed/scope.list:1-3` → 国版、国际版、模块自身

> 关键点：`java_init.list` 里的类名只是字符串，R8 会当成不可达，必须在 proguard 里 keep（见 5.3）。

### 1.2 XposedModule 子类与生命周期回调

Peeler（`app/src/main/java/io/ads/peeler/HookModule.java`）：
```java
35: public class HookModule extends XposedModule {
54:     @Override
55:     public void onModuleLoaded(@NonNull ModuleLoadedParam param) {
56:         processName = param.getProcessName();      // 记录本进程名
59:     @Override
60:     public void onPackageReady(@NonNull PackageReadyParam param) {
61:         if (!param.isFirstPackage()) return;
64:         String pkg = param.getPackageName();
66:         if (!pkg.equals(processName)) return;      // 只主进程，:push/:downloader 不挂
70:         hookSdkSettings(param.getClassLoader());
```

hongguo（`app/src/main/kotlin/xyz/kejiyu/hongguo/MainHook.kt`）实现了更多回调：
```kotlin
 9: class MainHook : XposedModule() {
16:     private val TARGET_PACKAGES = setOf("com.phoenix.read", "com.phoenix.read.oversea.gp")
22:     override fun onModuleLoaded(param: ModuleLoadedParam)      // 打印框架名/API/日志路径
37:     override fun onPackageLoaded(param: PackageLoadedParam)    // 早于 onPackageReady，只做登记/demo
62:     override fun onPackageReady(param: PackageReadyParam) {
74:             val isWebViewSandbox = proc.contains(":sandboxed_process") || proc.contains(":privileged_process") || proc.contains(":renderer")
77:             if (isWebViewSandbox) { ...return }               // 沙箱/渲染进程跳过业务 hook
83:             Hooks.installBusinessHooks(this, param.classLoader, pkg)
93:     override fun onSystemServerStarting(...)
97:     override fun onHotReloading(param: HotReloadingParam): Boolean = true   // 支持热重载
103:    override fun onHotReloaded(...)
```

### 1.3 hook 写法（API 102 的 `hook(...).setId().setExceptionMode().intercept(Hooker{ chain })`）

Peeler（Java 版，两条）：
```java
102:            Method m = gson.getMethod("fromJson", jsonType, targetType);
103:            m.setAccessible(true);
104:            deopt(id, m);                                   // deoptimize(m)：防 ART 内联
105:            hook(m).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
106:                    .intercept(new XposedInterface.Hooker() {
108:                        public Object intercept(XposedInterface.Chain chain) throws Throwable {
109:                            Class<?> target = rawClass(chain.getArg(1));
110:                            Object out = chain.proceed();
```
```java
277:    private void deopt(String id, Method m) { try { deoptimize(m); } catch (Throwable t) { ... } }
```

hongguo（Kotlin 版，统一封装 `ham` / `hac` 两个局部辅助函数，每个 installer 内各定义一份）：
```kotlin
// Hooks.kt:8399
fun ham(clazz: Class<*>, methodName: String, hookId: String, block: (XposedInterface.Chain) -> Any?) {
    clazz.declaredMethods.filter { it.name == methodName }.forEachIndexed { i, m ->
        try { module.hook(m).setId("${hookId}_$i")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain -> block(chain) }) } catch (_: Exception) {} }
}
fun hac(clazz: Class<*>, hookId: String, ...)   // 构造器版本
```
高级用法还包括：`setPriority(XposedInterface.PRIORITY_DEFAULT)`（`Hooks.kt:8394`）、`chain.args.toTypedArray()` 改参数后 `chain.proceed(args)`（`Hooks.kt:389-391`）、`handle.unhook()` 释放观察者（`DexBootstrap.kt:60`）。

---

## 2. Peeler：字段存在性识别 + Gson 双重重载

### 2.1 “按字段存在性识别配置对象、不按类名匹配”的实现

`HookModule.java:144-157`：
```java
144: private boolean looksLikeAdConfig(Class<?> c) {
145:     Boolean cached = adConfigCache.get(c);          // Class→Boolean 缓存，避免每次解析都反射
146:     if (cached != null) return cached;
149:     boolean hit = hasField(c, "shortVideoAdEnable")
150:             || hasField(c, "shortSeriesAdConfig")
151:             || hasField(c, "adSdkConfig")
152:             || hasField(c, "enableMultiSeriesFlowAd")
153:             || hasField(c, "landscapeInsertAdEnable")
154:             || hasField(c, "shortSeriesLandscapeInsertAdConfig");
155:     adConfigCache.put(c, hit);
```
判定对象是 `chain.getArg(1)`（`fromJson` 的第二个参数）经 `rawClass()` 归一化后的 Class：
```java
202: private static Class<?> rawClass(Object type) {   // Class 或 ParameterizedType.getRawType()
```

### 2.2 Gson 两个重载的 hook

`HookModule.java:87-97`：
```java
89:  Class<?> gson = Class.forName("com.google.gson.Gson", false, cl);   // 用宿主的 ClassLoader
90:  hookGsonSettings(gson, "cfg:sdk",      String.class, java.lang.reflect.Type.class);  // fromJson(String, Type)
92:  hookGsonSettings(gson, "cfg:sdkClass", String.class, Class.class);                   // fromJson(String, Class)
93:  } catch (Throwable t) { skipped.add("cfg:sdk"); ... }                                // 失败只记录，不崩
```
两条互相备份：宿主换解析方式时还有一条生效；每条 hook 都 `deoptimize` + `PROTECTIVE`。

### 2.3 具体被改写的对象路径（真实字段名清单）

`HookModule.java:172-200` `disableAdConfig(model)`：

| # | 对象路径（逐级 get-or-create） | 被置 false 的字段 |
|---|---|---|
| 1 | `adSdkConfig.commonAdConfig.shortSeriesAdConfig` | `shortVideoAdEnable` |
| 2 | `adSdkConfig.commonAdConfig.shortSeriesLandscapeInsertAdConfig` | `landscapeInsertAdEnable` |
| 3 | `adSdkConfig.seriesAdConfig` | `enableMultiSeriesFlowAd` |
| 4 | `shortSeriesAdConfig`（App 侧 CommonAdConfig） | `shortVideoAdEnable` |
| 5 | `shortSeriesAdConfig.shortSeriesLandscapeInsertAdConfig` | `landscapeInsertAdEnable` |
| 6 | `shortSeriesLandscapeInsertAdConfig`（SDK CommonAdConfig 直接字段） | `landscapeInsertAdEnable` |
| 7 | `model` 自身（直接解析到具体配置类时兜底） | `shortVideoAdEnable` / `landscapeInsertAdEnable` / `enableMultiSeriesFlowAd` |

关键实现细节：
```java
232:    private Object getOrCreate(Object parent, String name) {
241:            Object value = f.get(parent);
242:            if (value == null) {                                  // Gson 用 Unsafe 分配，嵌套可能为 null
243:                value = f.getType().getDeclaredConstructor().newInstance();
244:                f.set(parent, value); }
252:    private int setFalse(Object obj, String name) {
257:        if (f == null || f.getType() != boolean.class) return 0;   // 类型不对直接放弃
261:        if (f.getBoolean(obj)) { f.setBoolean(obj, false); ... }
```
`field()` 用 `c.getField(name)`（public 字段）+ `fieldCache`（`ConcurrentHashMap<String, Field>`，key = `类名#字段名`），`reportedFields` 保证每个字段名只打一次日志。

对应服务端广告位语义（README `:13-26`）：拦截 `short_series_ad`（竖屏中插）、`landscape_short_series_ad`（横屏中插）；**不处理** `recommend_video`、`creator_ad`、`series_pause_ad`、`short_series_banner`、`series_comment_ad`。

### 2.4 `com.phoenix.read` 与 `com.kylin.read` 的差异处理

**代码里没有任何按包名的分支**——两者走完全相同的路径：
- 两个包名都写在 `scope.list`（静态作用域），由框架负责把模块注入两个宿主；
- `onPackageReady` 只用 `pkg` 做日志与“仅主进程”判断（`:66`），`:69` 拿到宿主 ClassLoader 后反射 `com.google.gson.Gson`；
- 差异只体现在 README 的版本矩阵（`README.md:34-35`：红果短剧 `com.phoenix.read` 7.3.9.32、红果漫剧 `com.kylin.read` 7.4.0.32），以及启动日志 `pkg=com.kylin.read`（`README.md:69`）。
- 注意 `README.md:89`：LSPatch 会改签名触发红果 Metasec 反篡改 → 必须 root + LSPosed/Vector。

### 2.5 如何绕过混淆类名

- **完全不引用宿主任何类名**：唯一 `Class.forName` 是 `com.google.gson.Gson`（第三方库，不参与宿主混淆）。
- 识别锚点是 **JSON 字段名**（即服务端下发 JSON 的 key），混淆不会改字段名；且 `hasField` 用 `getField` 探测“存在性”，不关心类名/类结构。
- 值改写通过反射写字段，配合 `getOrCreate` 兼容“嵌套对象为 null”的服务端精简 JSON。
- 代码注释明确写了设计取舍（`HookModule.java:28-30`）：“不依赖 DexKit、不需要混淆类名、不 hook `checkAdAvailable`”。

---

## 3. hongguo：DexKit 查询、界面精简、播放改造、面板通信

### 3.1 DexKit 用法（query 条件）

依赖：`app/build.gradle:84` → `implementation 'org.luckypray:dexkit:2.2.0'`（**implementation 而非 compileOnly**，`libdexkit.so` 随模块 APK 一起分发）。

**(a) native 加载**（`DexNative.kt:16-64`）：先试 `System.loadLibrary("dexkit")` → 再试模块自身 `nativeLibraryDir/libdexkit.so` → 最后从**模块 APK** 里按 ABI 抽取 `lib/<abi>/libdexkit.so` 到 `context.codeCacheDir/kejiyu-dexkit/`，校验长度/CRC 后 `System.load`。

**(b) 查询缓存桥**（`DexCacheStore.kt:15-33,41-71`）：
```kotlin
20:  DexKitCacheBridge.idleTimeoutMillis = 5_000L
21:  DexKitCacheBridge.cachePolicy = DexKitCacheBridge.CachePolicy(true, CacheBridge.CacheFailurePolicy.QUERY_ONLY)
25:  DexKitCacheBridge.init(Impl(context.applicationContext ?: context))
// Impl 用两个 SharedPreferences 存缓存："kejiyu_dexkit_cache_text_v1" / "kejiyu_dexkit_cache_list_v1"
38:  fun tag(pkg, versionCode) = "hongguo:$pkg:$versionCode:${s11|s12}"   // schema 版本化，失效即弃用
```

**(c) 查询入口统一封装**（`DexTargets.kt:388-435`）：先用 `searchPackages("com.dragon.read")`（红果的混淆类都在 dragon.read 包）做**作用域查询**，再做**全局查询**兜底；缓存异常时退化为直接查询：
```kotlin
388: private fun classes(key, build: FindClass.() -> Unit): List<String> {
391:     bridge.getClassesOrEmpty(keyOf("$key:scoped")) { q -> q.searchPackages("com.dragon.read"); build(q) }
397:     bridge.getClassesOrEmpty(keyOf("$key:global")) { q -> build(q) }
402:     dex.findClass(org.luckypray.dexkit.query.FindClass().apply { build(this) })
410: private fun methods(key, build: FindMethod.() -> Unit): List<DexMethod>   // scoped + global 双跑，按 类名->方法名+签名 去重
```

**(d) 使用的 matcher 条件种类**（真实样例）：

| 意图 | DexKit 条件（文件:行） |
|---|---|
| 倍速控制器类 | `searchPackages("com.dragon.read")` + `matcher { className("v2.view.adapter.a", Contains) }`，再用反射校验字段类型 `PlaybackSpeedChangeSource`（`DexTargets.kt:842-851`） |
| 播放器（含 setPlaySpeed） | `matcher { methods { add(MethodMatcher().apply { name("setPlaySpeed") }) } }`（`:961-967`） |
| 画质控制器 | 上一步候选再校验：字段类型 `com.ss.ttvideoengine.TTVideoEngine`、方法参数 `VideoModel`、且调用 `configResolution`/`getSupportResolutions`（`:972-997`） |
| 自动全屏入口 | `FindMethod.matcher { usingStrings(listOf("transformToLand scrollState:"), Equals) }`（`:1630-1639`） |
| 联播倍速方法 | `returnType("void")` + `paramTypes()` + `usingStrings(listOf("enterMultipleSpeed"), Contains)`（`:617-621`） |
| 评论活动栏状态类 | `usingStrings(listOf("SeriesCommentListState(pageLoadStatus="), Contains)`（`:1291-1293`） |
| 弹幕入口 | `usingStrings(listOf("updateDanmakuEntranceState, off state", "click_danmu_button"), Equals)`（`:1674-1678`） |
| 画质提示类 | `returnType("void")`+`paramTypes(String,String,int,int)`+`usingStrings(listOf("showDefinitionFinishToast"), Equals)`（`:1350-1357`） |
| OLED 亮度方法 | `paramTypes(List)`+`returnType("void")`+`usingStrings(listOf("screen_brightness"), Equals)`（`:1332-1335`） |
| 全屏观看按钮（海外版） | `name("<init>")`+`paramTypes(Context)`+`usingNumbers(layoutId)`，layout id 来自 `full_screen_action_button(_v2/_v3)`（`:1700-1720`） |
| 调用关系反查 | `addUsingField(FieldMatcher...type contains X)`（`:790-793`）、`addInvoke(MethodMatcher...)`（`:912-916`） |

**(e) 26 个 probe 与结果落库**（`DexTargets.kt`）：`probeHolder(504)`、`probeHolderBaseMethods(531)`、`probePlayer(815)`、`probeSpeedController(840)`、`probeResolution(959)`、`probeHomeFragment(1012)`、`probeFeedTab(1067)`、`probeToolbar(1120)`、`probeDoubleTap(1200)`、`probeKmpVip(1256)`、`probeCommentPromotion(1290)`、`probePauseAd(1307)`、`probeOled(1329)`、`probeQuality(1350)`、`probeRemainingControls(1552)`、`probeCleanManager(1604)`、`probeFullscreen(1629)`、`probeInfoControls(1658)`、`probeFullscreenWatch(1695)`、`probeProgressBar(1728)`、`probeSpeedLayout(1749)`、`probeDownload(1770)`、`probeSeriesFragment(1845)`、`probeTopZoneTouch(1907)`、`probePlaybackState(1940)`、`probeRightAgency(1970)`；`DexAutoProbe.PROBE_SLOTS = 26`（`DexTargets.kt:2016`）。

流程编排：`DexAutoResolver.kt:23-43` 先读 `DexTargetStore` 缓存并用 `ProfileInspector.criticalProblems + DexTargetValidation.problems` 校验，失效则清缓存重查；`DexBootstrap.kt:128-146` 在独立后台线程 `KEJIYU-DexResolver` 跑查询，UI 有等待弹窗（`DexScanDialog`），6 s 无 Context 回落固定表（`:41`），20 s 关弹窗但保留后台查询（`:121-127`）；`DexAutoProbe.run` 内 `initFullCache()` 后逐 probe 记录 `ProbeState.{HIT,MISS,AMBIGUOUS,NATIVE}`，命中 0 不保存（`DexTargets.kt:2030-2057`）。

**(f) 固定适配表**（`Hooks.kt:10573-10987`）：`TargetNames.CN`（`profileId = "CN-7.4.7.67"`）、`OVERSEA`（`"OVERSEA-7.4.3.32"`），自动查询通过 `applyOverride` 覆盖为 `AUTO-CN-<ver>`。

### 3.2 界面精简 hook 点（主要类）

| 目标 | 类 / 方法 | 位置 |
|---|---|---|
| 首页主 Activity（底部 Tab 容器） | `com.dragon.read.pages.main.MainFragmentActivity#onCreate/onResume/onWindowFocusChanged`；海外版 `B2/N1/f1/j2` | `Hooks.kt:690-706` |
| 底部 Tab 背景 | `com.dragon.read.widget.BottomTabFrameLayout#setBottomTabBackground` | `:712-723` |
| 视频流 Tab 遮罩 | `gNames.feedTabMaskClass#<feedTabMaskMethod>(View)`（id `arv`/`bottom_tab_mask`） | `:728-754` |
| 视频流视口 | `...feedtab.VideoFeedTabFragmentImpl#<feedTabLayoutMethod>(View)` + `onConfigurationChanged` | `:759-798` |
| 短剧页 Activity | `ShortSeriesActivity`、`seriesdetail.ShortSeriesDetailActivity`、`albumdetail.VideoAlbumDetailActivity`（6 个生命周期方法） | `:11052-11086` |
| 单视频 Fragment | `...impl.v2.ShortSeriesSingleFragment`（ctor/onCreateContent/onResume/onConfigurationChanged/`seriesFragmentRefreshMethod`） | `:11088-11100` |
| 右侧互动栏 | `SHORT_SERIES_RIGHT_VIEW` 构造 + `onAttachedToWindow`；`gNames.rightViewAgency` | `:8507-8524` |
| 评论弹层 | `CommentDialogHelper#onShowCommentDialog/onDialogShow/doShowCommentDialog/hideCommentDialog/releaseCurDialog` + `android.app.Dialog#dismiss` | `:8415-8469` |
| 全局 View 拦截 | `android.view.View#setVisibility(int)`（改参数/记状态/透明度） | `:376-430+` |
| 全局 inflate 追踪 | `android.view.LayoutInflater#inflate` | `:366-374` |
| 状态栏高度 | `com.bytedance.ies.uikit.statusbar.StatusBarUtils#getStatusBarHeight(Context)` → 隐藏返回 0 | `:10356-10365` |
| 进度条 | `gNames.progressBarAlt` 构造 / `gNames.progressBar`=`...progressbarlayer.SSSeekBarFixed` | `:279-295`、`TargetNames.CN:10738` |
| 作品信息头 / 弹幕入口 | `...infoheader.ShortSeriesInfoHeaderView` / `...danmaku.PublishDanmakuEntranceView` | `Hooks.kt:10736-10737` |
| 横屏控件 | `gNames.holderBaseS1#shortLandscapeMethod(Boolean)` → 参数改 false | `:364` |
| 资源 id 兜底 | `gNames.staticHideIds/staticRightContainerIds/staticProgressIds/staticPauseRestoreIds/staticPlayerToolbarIds`（由 `hideIdNames` 等解析） | `:253-259` |
| 首页频道/底部 Tab 逐项屏蔽 | `HomeChannelControls.install` / `BottomTabControls.install`，在 `setVisibility` 里先拦截 | `:149-150, 388-397` |

### 3.3 播放器 / 倍速 / 画质

**倍速**（`Hooks.kt:10340-10500`）：
- `gNames.speedController`（默认 `com.dragon.read.component.shortvideo.impl.v2.view.adapter.a`）构造、`(Boolean,Float,Boolean)` setter、`(String)->float` 缓存 getter、`getCurrentPlaySpeed`：
```kotlin
10462: module.hook(controllerSetter).setId("defaultSpeedControllerSet") ... args[1] = gDefaultSpeed   // 强推默认倍速
10473: val cacheGetter = controllerClass.getDeclaredMethod(controllerCacheMethod, String::class.java)  // 返回值直接给 gDefaultSpeed
10480: module.hook(currentGetter).setId("defaultSpeedCurrentGetter") { if (defaultSpeedEnabledNow()) defaultSpeedPercent() }
```
- `gNames.speedPlayer#setPlaySpeed(int)` + 生命周期 `onPrepared/onRenderStart/resume` 重新贴速（`:10413-10439`）；`gNames.autoplayPlayer` 构造后延迟 120 ms 贴速（`:10488-10498`）。
- 手动倍速优先：监听 `PlaybackSpeedChangeSource` 枚举（`LONG_PRESS / LONG_PRESS_RELEASE / HORIZONTAL_DRAG / SPEED_LOCK / PLAYER_RESTORE`），命中原生操作则让位（`:10372-10388`、`:10465-10467`）。
- 双击改评论区时拦截联播倍速：`holderBaseS1#shortMultiSpeedMethod` 直接返回 null（`:8471-8487`）。

**画质**（`Hooks.kt:9949-10131`）：
- 最高画质：`gNames.resolutionController` 的 `resolutionModelMethods`（形参 `VideoModel`）里 `findHighestResolution(model)`，之后走 `resolutionApplyMethod`（原生切画质链）或写 `resolutionEngineField`(TTVideoEngine) 的缓存；无 apply 方法时再 hook `com.ss.ttvideoengine.TTVideoEngine#configResolution`，把请求值改成最高档（`:10000-10056`）。
- 画质提示（胶囊/Toast）源头拦截三处：`qualityHelperClass` 静态单参创建方法、`qualityCapsuleFinishMethod`、`qualityToast#show`，并清理 `qualityToastField/qualitySpinnerField/qualityTextField`（`:10065-10125`）。
- 国版画质面板标题恢复：hook `android.app.Dialog#dismiss` 识别含“清晰度”文本的弹窗 → `restoreCnQualityTitle`（`:9965-9990`）。

**播放/全屏/暂停**：`hookPlaybackState` 挂 `com.ss.android.videoshop.controller.VideoController#onPlaybackStateChanged` 与 `gNames.playbackState`（默认 `com.ss.android.videoshop.mediaview.LayerHostMediaLayout`）；`hookVideoPlayListener` 挂 `VideoPatchLayout`、`VideoContext`、`rightViewAgency`、`FullScreenViewInjectAgency` 的 `onVideoPause/onVideoPlay/onPlaybackStateChanged`（`:9321-9394`）。横屏自动全屏走 `AutoFullscreen`（`OrientationEventListener` + `Settings.System.ACCELEROMETER_ROTATION` 监听 + 仅支持 `74767/74332` 两个 versionCode，`AutoFullscreen.kt:47-95`），调用 `gNames.fullscreenEnterMethod`。

### 3.4 配置面板与宿主进程的通信方式

**结论：没有 ContentProvider、没有跨进程文件读写、没有远程广播；面板本身运行在宿主进程内，读写宿主自己的 `SharedPreferences("kejiyu")`。**

1. **面板注入宿主进程**：`Hooks.showPanel(ctx)`（`Hooks.kt:7574`）在**当前宿主 Activity** 上用 `SmoothDialog` + 代码构建的 `PanelSheet/PanelSection/PanelUi`（`hooks/PanelComponents.kt`）拼 UI；开关变化 → `savePref(key, v)`（`:1396-1402`）→ `applyToCurrent()` 立即生效。
2. **存储位置**：`initPrefs(ctx)` 用**宿主 ApplicationContext** 打开：`gPrefs = ctx.getSharedPreferences("kejiyu", 0)`（`Hooks.kt:1210`），即 `/data/data/<宿主包>/shared_prefs/kejiyu.xml`；所有 hook 直接读同一份内存对象 `gPrefs`，无 IPC。
3. **通知栏快捷控制（进程内广播）**：`createNotification`（`:7029-7047`）发 `PendingIntent.getBroadcast`，动作为 `"$gPkg.LSPilot.TOGGLE|OPEN_PANEL|RESTART"`，由 `ensureReceiver`（`:7048-7061`）动态注册的 `BroadcastReceiver` 接收（Android 13+ 用 `RECEIVER_NOT_EXPORTED`）。
4. **宿主原生设置页入口**：`installRootSettingsEntry`（`:7920`）→ `SettingsRowDiscovery`，并 hook `com.dragon.read.component.biz.impl.mine.settings.SettingsActivity` / `KmpSettingsActivity`（`:9176-9183+`）插入一行；`scheduleSettingsEntryInjection(activity)` 在 `onResume` 触发。
5. **跨进程重启（真正的 IPC）**：`DexRestart.request(...)`（`DexRestart.kt:23-87`）启动模块自身 `:dex_restart` 进程里的 `DexRestartActivity`，通过 `Intent` 传 `PendingIntent` 启动令牌 + `ResultReceiver` + `Bundle.putBinder("life", Binder())` 做双向确认，收到 `resultCode==1` 后才 `Process.killProcess`；4.5 s/5 s 双重超时保护。
6. **模块自身 UI**：`MainActivity`（`MainActivity.kt`）只做版本/适配信息、检查更新、外链、隐藏桌面图标（`activity-alias LauncherAlias` 开关）；配置入口不在这里。
7. **DexKit 缓存**：`DexCacheStore` 用两个 SharedPreferences 存查询结果与 tag（`s11/s12` schema），失效即丢。

---

## 4. 防崩溃、日志、开关机制

| 机制 | Peeler | hongguo |
|---|---|---|
| 异常模式 | 每条 hook `.setExceptionMode(PROTECTIVE)`（`:105`），`module.prop` 未设全局 | 所有 hook 一律 `PROTECTIVE` + `module.prop:4` 全局 `exceptionMode=protective` |
| 失败隔离 | 每步 `try/catch(Throwable)`；失败进 `skipped` 清单，日志 `lost=[...]`（`:72-77`）；`setFalse` 单字段失败不影响其他字段（`:268`） | 每个 installer 每个类单独 `try/catch`，无 `HAM/HAC` 抛错即跳过；`runCatching` 覆盖反射/查询；`DexTargetValidation`+`ProfileInspector.criticalProblems` 拒绝不可信结果 |
| 结构校验 | 只认字段名（天然稳定） | probe 结果 `HIT/MISS/AMBIGUOUS/NATIVE`，`AMBIGUOUS` 不采用；缓存命中也要重新结构校验（`DexAutoResolver.kt:33-42`） |
| 性能 | `fieldCache`/`adConfigCache`/`reportedFields`；`deoptimize` 后再 hook | `DexKitCacheBridge` 5 s idle 回收 + 版本化缓存 + 后台线程 `THREAD_PRIORITY_BACKGROUND`；UI 扫描按帧合并（`scheduleUiFrame`） |
| 恢复/兜底 | 无 UI，无需恢复 | 关总开关时 `restoreMasterDisabledUi` 全量恢复原生界面（`Hooks.kt:7066-7101`）；`RightBindingRecovery`/`SpeedUiRecovery`/`PreplayOverlayRecovery`/`PauseRestorePolicy`/`NativeStatusBarState`/`PlaybackRecoveryState` 等专项恢复；`gRecoverySafetyDialogShowing` 保底提醒 |
| 日志 | `XposedModule.log(level, null, msg)` → 框架日志（README `:75-83` 用 `logcat -s VectorContext`）；命中审计 `AUDIT_MAX_LOGS=3 / AUDIT_EVERY=200`（`:41-42, 286-293`） | `LogUtil`（`LogUtil.kt`）：TAG `ZongHe`，落盘 `/storage/emulated/0/Android/media/<宿主包>/K_红果logs/`（`:22-24`），24 h 保留、1 h 或 8 MiB 轮转、10 min 清理、`ArrayBlockingQueue(2048)` 异步写、`LogUtil.incr()` 计数器 + `diagDump()` |
| 开关 | **无开关、无 UI，装+勾作用域即全量生效** | **总开关 `master_on` + 逐功能开关**，默认全部 false（`initPrefs`，`Hooks.kt:1213-1275`）；`uiFeaturesEnabled()`/`defaultSpeedEnabledNow()`/`qualityNoticeBlockingEnabled()` 等统一判断 `gMasterOn && gXxxOn`；面板即时生效 + 广播 TOGGLE |
| 账号安全 | 不涉及 | `NativeAccountBridgeProtection`（`overridesAllowed` 要求 `master && enabled && installed && nativeDepth==0`）确保 H5/原生用户信息桥接不走伪造数据，避免风控 |

---

## 5. 工程配置与打包

### 5.1 Peeler（`app/build.gradle.kts`）
```kotlin
16:  namespace = "io.ads.peeler"
17:  compileSdk { version = release(37) }        // AGP 新版 DSL
25:  applicationId = "io.github.lnzx.peeler"     // modules.lsposed.org 要求仓库名==applicationId
26:  minSdk = 29; 27: targetSdk = 37; 29-30: versionCode 1 / versionName "1.0"
33-42: signingConfigs.release ← 根目录 keystore.properties（不入库）
44-52: release { proguard; optimization { enable = true; packageScope = setOf("androidx.**","kotlin.**","kotlinx.**") } }
54-57: Java 17
60-62: buildFeatures.buildConfig = true        // MODULE_BUILD 用 BuildConfig.VERSION_NAME
65-69: compileOnly(libs.annotation); compileOnly(libs.api)   // libxposed 必须 compileOnly
```
- 版本目录 `gradle/libs.versions.toml`：`agp = 9.4.1`、`api = 102.0.0`（`io.github.libxposed:api`）、`annotation = 1.11.0`。
- `settings.gradle.kts`：`rootProject.name="Peeler"`，`include(":app")`，仓库定位 google/mavenCentral，Foojay toolchain resolver。
- `app/proguard-rules.pro:4` `-keep class io.ads.peeler.** { *; }`、`:7` `-dontwarn io.github.libxposed.**`、`:10` 保留 SourceFile/LineNumberTable。
- 无 `assets/`；`AndroidManifest.xml` 极简（无 Activity、无 meta-data，只有 `allowBackup=false` + icon/label/description）→ 装完在模块管理器启用即可（README `:40-47`）。
- 打包：`.\gradlew.bat clean assembleRelease` → `app\build\outputs\apk\release\app-release.apk`（README `:97-105`）。

### 5.2 hongguo（`app/build.gradle`）
```groovy
 2-3: plugins android.application + kotlin.android
 7:  namespace 'xyz.kejiyu.hongguo';  8: compileSdk 36
11-15: applicationId 'xyz.kejiyu.hongguo'; minSdk 29; targetSdk 34; versionCode 20261203; versionName "1.0.7"
19:  resConfigs("zh","en")
26-45: keystore.properties 读取 + hasSigning 判断（缺省则跳过签名）
48-55: debug { debuggable false; minifyEnabled true; shrinkResources true }   // debug 也混淆
56-61: release { minifyEnabled true; shrinkResources true }
64-72: Java 17 / Kotlin jvmTarget 17
74-79: packaging { resources { merges += ['META-INF/xposed/*']; excludes += ['**'] } }   // 只保留 xposed 声明文件
83-84: compileOnly libs.libxposed.api ; implementation 'org.luckypray:dexkit:2.2.0'
```
- 版本目录：`agp 8.13.0`、`kotlin 2.1.0`、`libxposed 102.0.0`（api）、androidx core-ktx/appcompat/material/constraintlayout（面板外 UI 用）。
- `app/proguard-rules.pro`：keep `MainHook`、`MainActivity`（`:1-2`）。
- Manifest 要点：`INTERNET` + `FOREGROUND_SERVICE_DATA_SYNC`；`<queries>` 声明三个包；`MainActivity` 带 `de.robv.android.xposed.category.MODULE_SETTINGS`（模块管理器入口）与 DEFAULT；`activity-alias .LauncherAlias` 提供可控桌面图标；`DexRestartActivity` 在 `:dex_restart` 进程且 `exported=true`（重启助手）。
- 打包：`./gradlew assembleRelease`（或 `assembleDebug`，debug 同样混淆签名）→ `app/build/outputs/apk/{release,debug}/`；README `:178-181` 提示未签名 APK 需自行签名。

### 5.3 两者共同的可安装 LSPosed 模块 APK 要件
1. `app/src/main/resources/META-INF/xposed/{java_init.list, module.prop, scope.list}` 必须**完整打进 APK**（hongguo 的 `packaging.resources` 专门 `merges += META-INF/xposed/*`）；
2. 入口类必须在 R8 中 keep（两者 proguard 都做了，Peeler 注释解释了原因）；
3. `io.github.libxposed:api` 必须 `compileOnly`（运行时由框架提供）；
4. 需自备签名配置（两家都从根目录 `keystore.properties` 读取，不入库）。

---

## 6. Hook 点清单（汇总表）

### 6.1 Peeler（全部 2 条）

| # | 目标 | 条件 | 动作 | 位置 |
|---|---|---|---|---|
| 1 | `com.google.gson.Gson#fromJson(String, Type)` | — | proceed 后按字段存在性改 3 个开关 | HookModule.java:90,105-131 |
| 2 | `com.google.gson.Gson#fromJson(String, Class)` | — | 同上（重载兜底） | HookModule.java:92 |

### 6.2 hongguo（按 installer 分组，节选关键项）

| installer | 目标类/方法（真实名） | 作用 | 位置 |
|---|---|---|---|
`installAdVipHooks` | `SeriesPauseAdImpl#canShowPauseAd/enablePauseAd/requestAd/onPauseAdShow/enableCoinBox` | 暂停广告 | Hooks.kt:68-74
| | `...layers.advideoendlayer.AdVideoEndLayer#handleVideoEvent`(type==102)/`adVideoEndShowMethod` | 片尾广告层 | :76-79
| | `...layers.adiconlayer.AdIconLayer#handleVideoEvent` | 广告角标层 | :81-83
| | `BsGoldBoxServiceImpl#tryAttach`、`PlanPendantServiceImpl#triggerEvent`、`VideoRedPacketHolder` ctor | 金宝箱/挂件/红包 | :359-362
| | `PrivilegeManager#isVip/isAnyVip/canReadShortStory/hasVipShortSeriesPrivilege/b/hasNoAdFollAllScene/hasNoAdForShortSeries` + `getVipInfo`/`getAllVipInfo`(伪造 `VipInfoModel`) | VIP | :85-105
| | `NsUserInfoDependImpl#isVip/isVip/getVipInfoModel`、`NsComicAdDependImpl#isVipUser`、`NsVipImpl#isVip/isSpecificVipOrHigher/canShowVipCenter`、KMP `getVipInfo` | VIP | :106-141
| | `UserInfoResult` 静态构造入口 | 原生桥接隔离 | NativeAccountBridgeProtection.kt:40-49
`installStartupUiHooks` | `Application#attach(Context)`、`Instrumentation#callActivityOnCreate/OnResume` | 早期取 Context、首屏策略 | :171-218
`installContentHooks` | `progressBarAlt` ctor、`SsConfigMgr#getABValueJson`、下载配置 ctor+`deserialize` | 进度条/下载限制 | :279-357
| | `View#setVisibility(int)`、`LayoutInflater#inflate`、`holderBaseS1#shortLandscapeMethod(boolean)` | 全局界面精简 | :364-430
`installFeedHooks` | `MainFragmentActivity`(国版 3 法/海外 5 法)、`BottomTabFrameLayout#setBottomTabBackground`、`feedTabMaskClass#maskMethod(View)`、`VideoFeedTabFragmentImpl#layoutMethod+onConfigurationChanged` | 底部 Tab/视口 | :688-798
`installInteractionHooks` | `Dialog#dismiss`、`CommentDialogHelper`(5 法)、`holderBaseS1#shortMultiSpeedMethod`、`rightViewAgency`、右侧 View ctor/`onAttachedToWindow`、手势 `onSingleTapConfirmed/onDoubleTap/onLongPress` | 评论/手势/互动栏 | :8415-8561
`HomeChannelControls` / `BottomTabControls` | `setVisibility` 前置拦截 + 动态发现条目 | 首页频道 / 底部 Tab 逐项屏蔽 | :149-150, 388-397
`CommentPromotionHooks` | `commentPromotionStateClass` + 3 个文本字段 | 评论活动/奖励栏 | :153
`installQualityBusinessHooks` | `resolutionController#<modelMethods>`、`TTVideoEngine#configResolution`、`qualityHelperClass` 静态创建法 + `qualityCapsuleFinishMethod`、`qualityToast#show`、`Dialog#dismiss` | 最高画质 / 画质提示 | :9949-10131
`installSpeedHooks` | `StatusBarUtils#getStatusBarHeight`、`speedController` ctor/setter/cacheGetter/`getCurrentPlaySpeed`、`speedPlayer#setPlaySpeed`+`onPrepared/onRenderStart/resume`、`autoplayPlayer` ctor、`PlaybackSpeedChangeSource` 相关 `scope/commit` 方法 | 倍速 | :10340-10500
`installWindowBusinessHooks` | `Activity#onWindowFocusChanged/onMultiWindowModeChanged/onPictureInPictureModeChanged/onConfigurationChanged`、`ShortSeriesActivity`/`ShortSeriesDetailActivity`/`VideoAlbumDetailActivity`、`ShortSeriesSingleFragment` | 窗口/横竖屏重排 | :10989-11110
`installLifecycleSettingsHooks` | `Activity#onCreate/onStart/onResume/onPause/onStop`、`SettingsActivity`/`KmpSettingsActivity`、`SettingsRowDiscovery` | 状态栏/导航栏、设置入口 | :9054-9183
`installPlaybackHooks` | `VideoController#onPlaybackStateChanged`、`LayerHostMediaLayout`、`VideoPatchLayout`、`VideoContext`、`rightViewAgency`、`FullScreenViewInjectAgency`、`holderBaseS1#shortStateMethod` | 播放状态/暂停恢复 | :9321-9401
`AutoFullscreen` | `gNames.fullscreenEnterMethod` + 方向传感器 | 横屏自动全屏 | AutoFullscreen.kt:47-95
`DexBootstrap` | `Application#attach`、`Instrumentation#callApplicationOnCreate/callActivityOnCreate/onResume/onPause/onDestroy` | 查询时机与生命周期 | DexBootstrap.kt:76-115

---

## 7. 对 Gclean 的复用建议（要点）

1. **分层取证**：Peeler 证明“只改配置字段”即可解决中插，无需 DexKit；hongguo 证明混淆目标必须靠「字符串/结构查询 + 结构校验 + 版本化缓存」三件套。
2. **Gson 路径优先**：优先 hook 配置反序列化点（`Gson#fromJson` 双重重载），比 hook 决策方法更稳、更少踩点。
3. **开关语义**：本项目建议学 hongguo 的 `master_on` + 逐功能开关 + 关总开关时全量恢复原生 UI，避免“关不掉”。
4. **面板通信**：若不希望把 UI 注入宿主进程，则需自建 ContentProvider/Binder 通道；hongguo 的“同进程 SharedPreferences + PendingIntent 广播 + `:dex_restart` Activity 做重启确认”是零 Provider 方案，但要求面板本身运行在宿主进程内。

---

## 摘要（≤15 行）

1. 两仓库都**没有 `assets/xposed_init`**，都用 `resources/META-INF/xposed/{java_init.list,module.prop,scope.list}` 声明（API 101/102 新方式）。
2. Peeler：单文件 Java `io.ads.peeler.HookModule extends XposedModule`，只实现 `onModuleLoaded`/`onPackageReady`，仅两条 hook。
3. Peeler 核心：hook `Gson#fromJson(String,Type)` 与 `(String,Class)` 两个重载，先 `deoptimize`，全部 `ExceptionMode.PROTECTIVE`。
4. Peeler 识别：**不认类名**，靠 `shortVideoAdEnable / shortSeriesAdConfig / adSdkConfig / enableMultiSeriesFlowAd / landscapeInsertAdEnable / shortSeriesLandscapeInsertAdConfig` 字段存在性（Class 级缓存）。
5. Peeler 改写：`adSdkConfig.commonAdConfig.shortSeriesAdConfig.shortVideoAdEnable`、`.shortSeriesLandscapeInsertAdConfig.landscapeInsertAdEnable`、`adSdkConfig.seriesAdConfig.enableMultiSeriesFlowAd`，+ App 侧/兜底路径，逐级 `getOrCreate`（Gson Unsafe 导致 null）。
6. Peeler 对 `com.phoenix.read`/`com.kylin.read` **无代码分支**，只体现在 scope.list 与 README 版本矩阵；只挂主进程、`isFirstPackage`。
7. Peeler 无 UI/无开关，命中审计 `3 次全记 + 每 200 次一行`，靠 `logcat -s VectorContext` 看日志。
8. hongguo：Kotlin，`MainHook` 实现 6 个回调（含 `onHotReloading` 返回 true，module.prop 开 `autoHotReload`），跳过 WebView 沙箱进程。
9. hongguo DexKit：`DexKitCacheBridge`（SharedPrefs 缓存、5 s idle、schema `s11/s12`）+ 自抽 `libdexkit.so`；查询先 `searchPackages("com.dragon.read")` 再全局，26 个 probe。
10. DexKit 条件实例：`className contains "v2.view.adapter.a"`、`usingStrings("enterMultipleSpeed" / "transformToLandScrollState:" / "SeriesCommentListState(pageLoadStatus=" / "screen_brightness" / "showDefinitionFinishToast")`、`usingNumbers(layoutId)`，再用反射做结构校验。
11. 界面精简：`View#setVisibility`、`LayoutInflater#inflate`、`MainFragmentActivity`、`BottomTabFrameLayout`、`VideoFeedTabFragmentImpl`、`ShortSeriesActivity` 三兄弟、`CommentDialogHelper`、`StatusBarUtils` + 资源 id 集合。
12. 播放：最高画质走 `resolutionController`(TTVideoEngine 字段 + `configResolution`)；倍速改 `speedController` setter/cache getter + `speedPlayer#setPlaySpeed` + 生命周期重贴；画质提示在 `qualityToast#show` 前拦。
13. 通信：**无 ContentProvider**；面板是注入宿主进程的 Dialog，读写宿主 `SharedPreferences("kejiyu")`；通知用 `$pkg.LSPilot.*` 进程内广播；重启用 `:dex_restart` 的 `DexRestartActivity` + ResultReceiver/Binder 确认。
14. 防崩溃：两仓库全部 `PROTECTIVE` + 逐点 try/catch；hongguo 另有结构校验、缓存校验、关总开关全量恢复、`K_红果logs` 落盘（24 h、1 h/8 MiB 轮转）。
15. 工程：Peeler AGP 9.4.1/compileSdk 37/Java 17/仅 `compileOnly libxposed api 102`，`assembleRelease` 出 APK；hongguo AGP 8.13/Kotlin 2.1/compileSdk 36/`implementation dexkit 2.2.0`，`packaging` 只保留 `META-INF/xposed/*`，debug 也混淆签名。

（如需落盘，请用写权限工具把第 1–7 节内容保存为 `d:\Ai\Gclean\docs\ref-Peeler-hongguo.md`。）