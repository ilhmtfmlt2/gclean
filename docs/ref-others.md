已完成四个仓库的通读。**说明：我的工具集是只读的（search/read/lsp），无法写入 `d:\Ai\Gclean\docs\ref-others.md`**（该目录当前也不存在）。下面给出可直接落盘的完整文档内容 + 15 行摘要。

---

## 要点摘要（15 行内）

1. 四仓库全部走 **libxposed Modern API**（不是经典 Xposed）：`dropbox` 式声明靠 `META-INF/xposed/{java_init.list,module.prop,scope.list}`，**没有一个在 AndroidManifest 里写 meta-data**。
2. API 版本：clear-tomato 102（min 101）、mytomato 102、squemaFQH 102（+classic api 82 给 system_server）、readguo 101（min 100，另留经典 `MODULE_SETTINGS` category 做入口）。
3. 三仓库共认「宿主方法层返回空值」的黄金靶点：`com.dragon.read.pages.main.m#c(ViewGroup, BottomTabBarItemType)` → **返回 null**（宿主本来就允许 null）。
4. 子 tab 是 **List**：`com.dragon.read.model.BookMallDefaultTabData#a(int, List)` → 过滤列表 **并同步修正选中下标**（返回 Pair，不改下标会停错 tab）。
5. 「我的」页是 **boolean/模型对象**：`IBsMineTabCellService#isCellTypeShowable(int)` → false；`IEggplantMyTabGame$$Impl#getConfig()` → `new EggplantMyTabGame(false)`。
6. 书架 tab 走**静态字段里的 MutableList**（混淆名 `af6.i/hb6.i/t76.i` 的 `d` 字段），在重建前 iterator.remove。
7. 悬浮/金币挂件靶点高度一致：`...kmp.novel.pendant.manager.PendantController`（按形参 `ViewGroup,int,Context` 唯一命中）、`pages.main.z#h(Activity)`、`polaris.cold.start.l#m/tryShowLowTakeCashFloatingView`。
8. 定位手法分五级：可读长类名 → 形参表唯一命中 → 参数个数 → 候选名数组 → 静态字段 `IMPL`/DexKit 结构。
9. readguo 明确否掉 `createPackageContext`/公共目录配置通道（Android 11+ 不可行），改用**面板直接跑在宿主进程 + 宿主自己的 SharedPreferences**；mytomato/squemaFQH 用 **ContentProvider.call()** 做跨进程开关。
10. mytomato 自建 `com.tomatocleaner.api` 兼容层，把经典 `XposedBridge/XC_MethodHook` 语义桥到 libxposed，历史代码零改动。
11. 反检测整体很弱：只有 squemaFQH 的 `RuntimeDetector`（探 liblspd/libzygisk/su）+ readguo 的「激活靠宿主日志时间戳，不猜」；无主动隐藏模块行为。
12. 异常保护统一 `setExceptionMode(PROTECTIVE)` + 每条 hook 独立 try/catch（readguo 的 `safeHook`、clear-tomato 的「找不到就 warn 跳过」）。
13. 日志统一**双写**（框架 log + logcat），并带 ok/miss 汇总行，避免「日志假装成功」。
14. 打包差异大：clear-tomato AGP 8.9.1/Kotlin 2.1.20/compileSdk 35；mytomato AGP 8.2.2/compileSdk 34；squemaFQH AGP 9.2.0/compileSdk 37；**readguo 无 Gradle**，用 Python `build.py` 调 aapt2+d8+javac。
15. 一个共性坑（mytomato 记录）：`hookAllMethods` 对同一方法重复挂钩是**覆盖**不是叠加，多规则必须走同一个分发点。

---

## 待落盘文件内容：`d:\Ai\Gclean\docs\ref-others.md`

```markdown
# 参考仓库手法提取（ClearApp / ReadGuo / MyTomato / Squema Hook）

> 分析对象：`refs/src/clear-tomato`、`refs/src/readguo`、`refs/src/mytomato`、`refs/src/squemaFQH`
> 目标：提取可复用的工程结构与 hook 手法，不逐文件流水账。

## 0. 速查总表

| 维度 | clear-tomato (ClearApp) | readguo (RGTools) | mytomato (MyTomato) | squemaFQH (Squema Hook) |
|---|---|---|---|---|
| 语言 | Kotlin | Java | Java | Java |
| Xposed API | libxposed 102（min 101） | libxposed 101（min 100） | libxposed 102 | libxposed 102 + classic api 82 + libxposed service 101 |
| 入口声明 | `META-INF/xposed/*` | `assets/xposed_init` + `META-INF/xposed/*` | `META-INF/xposed/*` | `META-INF/xposed/*` |
| AndroidManifest meta-data | 无 | 无（只有 MODULE_SETTINGS category） | 无 | 无 |
| 入口类 | `io.github.wuqiao309.clearapp.ClearAppModule` | `com.wodi.redguotools.RGModule` | `com.tomatocleaner.hook.XposedEntry` | `com.byterax.phoenix.read.HookInit` |
| scope 包 | dragon.read / phoenix.read / com.yipiao | phoenix.read / phoenix.read.oversea.gp / dragon.read / xs.fm | xs.fm / dragon.read / phoenix.read | android / dragon.read / phoenix.read / quark.browser / bly.dkplat / cherrygram |
| 有无 UI | 无（纯 hook，零开关） | 有，且**注入宿主进程内** | 有（模块 App + ContentProvider） | 有（模块 App + Provider + Binder） |
| 构建 | Gradle(AGP 8.9.1)+Kotlin | **Python build.py + aapt2/d8/javac** | Gradle(AGP 8.2.2) | Gradle(AGP 9.2.0) |

---

## 1. clear-tomato（ClearApp，`io.github.wuqiao309.clearapp`）

### 1.1 模块声明方式（libxposed Modern API，零 Manifest 元数据）

`app/src/main/AndroidManifest.xml`（全文 10 行）只有一个空 `<application>`：没有 Activity、没有 meta-data、没有 Provider —— 模块**没有界面也没有开关**，装上即生效。

声明全部在 `app/src/main/resources/META-INF/xposed/`：

- `java_init.list`：`io.github.wuqiao309.clearapp.ClearAppModule`
- `scope.list`：`com.dragon.read` / `com.phoenix.read` / `com.yipiao`
- `module.prop`：
  ```
  minApiVersion=101
  targetApiVersion=102
  staticScope=true
  autoHotReload=false     # 注释记录了在 Vector 2.2 上实测无效，故关闭
  ```
  (`clear-tomato/app/src/main/resources/META-INF/xposed/module.prop:1-13`)

入口实现 `ClearAppModule : XposedModule()`，三个回调分工明确
（`clear-tomato/app/src/main/kotlin/io/github/wuqiao309/clearapp/ClearAppModule.kt`）：

| 回调 | 用途 | 行号 |
|---|---|---|
| `onModuleLoaded` | 记进程名 + `apiVersion/frameworkName` 环境快照 | 27-33 |
| `onPackageReady` | 装 hook（classloader 就绪，比 Application.onCreate 早） | 35-59 |
| `onHotReloading` | 统一卸载 + 返回 true | 61-67 |

### 1.2 作用域与包名判断

```kotlin
// ClearAppModule.kt:36-45
if (packageName !in TARGET_PACKAGES) return
if (!param.isFirstPackage) { log.debug("忽略非首个 classloader: $packageName"); return }
if (processName != packageName) { log.info("跳过非主进程 $processName"); return }
```
三重过滤（白名单 / `isFirstPackage` / 主进程名），避免在 `:push`、`:sandbox` 等辅助进程重复挂 UI hook。宿主 versionCode 走两条兜底路径读（`getPackageArchiveInfo`、`ActivityThread.currentApplication`），只用于日志，读不到返回 null（`:75-92`）。

### 1.3 「宿主方法层直接返回空值」的核心模式

`HookManager.replaceResult()` 是最核心的复用件
（`clear-tomato/.../HookManager.kt:43-47`）：

```kotlin
fun replaceResult(id: String, target: Method?, value: Any?, deoptimize: Boolean = false) =
    intercept(id, target, deoptimize) { chain ->
        log.info("拦截 $id -> $value")   // 命中即打日志：挂上 ≠ 被调用
        value                            // 不 proceed 就等于吞掉原方法
    }
```
安装时统一 `.setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)`（`:98-101`）。

**Tab 类 hook 点表（真实类名/方法名，含混淆名）**

| 目标 | 真实类#方法签名 | 返回值 | 依据 / 契约 | 位置 |
|---|---|---|---|---|
| 底部主 tab 工厂 | `com.dragon.read.pages.main.m#c(android.view.ViewGroup, com.dragon.read.rpc.model.BottomTabBarItemType)` | **null**（View） | 方法本身允许 null（商城未装插件时就这么返回），调用方能接住 | `hooks/BottomTabs.kt:31-49` |
| 底栏 tab 文案探针 | `ig7.j#setText(String)`、`ve7.j#setText(String)` | 透传 | 枚举值→界面 tab 的映射靠日志确认 | `BottomTabs.kt:57-69` |
| 书城子 tab | `com.dragon.read.model.BookMallDefaultTabData#a(int, java.util.List)` | **改写参数**：`(修正后的下标, 过滤后的 List)` | 必须同步修正选中下标，否则停错页 | `hooks/BookstoreTabs.kt:20-51` |
| 书架子 tab | 重建入口 `MultiTabShelfFragment#<dh/ch/Ih>(boolean)` + 注册表静态字段 `af6.i|hb6.i|t76.i` 的 `d` 字段 | **原地 remove 元素**（MutableList） | 每次刷新幂等删除 | `hooks/BookshelfTabs.kt:15-53` |
| 「我的」卡片分发 | `ye4.c#g(yx3.d)`（混淆名逐版变：`lc4.c`→`sd4.c`→`ye4.c`） | **null**（卡片） | 分发器对工厂返回 null 已判过 | `hooks/ProfilePage.kt:27-38` |
| 「我的」功能格 | 接口 `IBsMineTabCellService` 的 `IMPL` 静态字段 → 运行时实现类 `isCellTypeShowable(int)` | **false** | cell 编号 2/119/124/134 为金币/提现 | `ProfilePage.kt:45-57` |
| 「我的」推荐流总闸 | `com.dragon.read.base.ssconfig.template.e#d()` | **false** | 关总闸=连容器都不建、请求也不发 | `ProfilePage.kt:65-70` |

枚举白名单策略单独抽到 `hooks/Rules.kt:20-54`，并在注释里写明**同一枚举在两个 App 含义不同**（`BookStore` 番茄=书城/红果=剧场）。

### 1.4 悬浮球 / 金币挂件 / 冷启增长条

`hooks/FloatingBall.kt` 六个独立入口（不打 View 创建，避免误伤）：

| 功能 | 类#方法 | 手段 | 行号 |
|---|---|---|---|
| 继续看悬浮球（KMP） | `com.dragon.read.kmp.bookmall.floatview.FloatViewShowManager#<eat Context 的唯一方法>` | 返回 null | 104-112 |
| 同上「是否显示」 | 该类 `o`/`n` 无参 boolean | `replaceBoolean(false)` | 115-119 |
| 主页面悬浮窗 | `com.dragon.read.pages.main.z#h(Activity)` | 返回 null | 123-128 |
| 金币/福利挂件（UG SDK KMP） | `com.bytedance.ug.sdk.kmp.novel.pendant.manager.PendantController#<ViewGroup,int,Context>` | 按**形参表**定位后返回 null | 86-101 |
| 老式一键领挂件 | 控制器候选 `m82.o/w42.o/y32.o/r32.o` 的 `(ViewGroup,int,Context)`；入口 `PendantFloatTipsServiceImpl#tryShowFloatTips`（按**参数个数 15**） | 返回 null | 40-54 |
| 冷启增长条 | `com.dragon.read.polaris.cold.start.l#m`、`#tryShowLowTakeCashFloatingView` | 返回 null | 131-138 |
| 发帖悬浮球 | `CommunityInfiniteEditorHelper#b()` 的**返回类型**反推球类 → 挂其 `g`/`i`(boolean) 开关 | `proceed(false)` | 65-78 |

### 1.5 设置面板 / 持久化
无。零配置模块，规则硬编码在 `Rules.kt`，不写任何 SharedPreferences（也因此没有跨进程问题）。

### 1.6 异常保护与日志
- 每条规则各自 `try/catch`，目标找不到 → `warn("跳过 $id：目标方法不存在")` 并继续（`HookManager.kt:31-34`）。
- `replaceBoolean` 在**安装期**校验返回类型不是 boolean 就拒装（`:50-56`）。
- `ModuleLog` 同时写框架 log 与 logcat，tag 带进程名 `ClearApp/<process>`（`ModuleLog.kt:12-32`）。
- 无任何反检测逻辑。

### 1.7 打包
`AGP 8.9.1` / `Kotlin 2.1.20` / `compileSdk 35` / `minSdk 24` / `targetSdk 35` / Java 17；
**唯一依赖 `compileOnly(libs.libxposed.api)`**，注释明确记录「曾用 DexKit，因 4 ABI 1.44MB 占整包六成且规则从未触发而移除」；`packaging.resources.excludes += "META-INF/*.version"`。

---

## 2. readguo（ReadGuo / RGTools，`com.wodi.redguotools`）

### 2.1 模块声明（新旧双通道）

- 经典通道：`module/assets/xposed_init` → `com.wodi.redguotools.RGModule`
- Modern 通道：`module/meta/META-INF/xposed/{java_init.list,module.prop,scope.list}`
  ```
  minApiVersion=100
  targetApiVersion=101
  staticScope=true
  exceptionMode=PROTECTIVE
  autoHotReload=false
  ```
- 设置入口用 **Xposed 官方 category**：`<category android:name="de.robv.android.xposed.category.MODULE_SETTINGS"/>` 挂在 MainActivity 上，桌面图标挂 `activity-alias`（`module/AndroidManifest.xml:30-57`）——「隐藏桌面图标」= 禁 alias，LSPosed 的「打开」不受影响。这是一条很实用的工程手法。
- 用 `<queries>` 声明 4 个宿主，否则 Android 11+ `getPackageInfo` 抛 NameNotFound（`AndroidManifest.xml:11-16`）。

### 2.2 包名判断（单一数据源，供两进程共用）

`Hosts.java:31-84`：`PKGS = {com.phoenix.read, com.phoenix.read.oversea.gp, com.dragon.read, com.xs.fm}`，
配 `isFanqie()/isCt()/isHongguo()/isHost()`。
**关键工程点**：`Hosts` 故意不继承/不引用 `RGModule`，因为模块 App 进程没有 libxposed，引用会 `NoClassDefFoundError: Lio/github/libxposed/api/XposedModule;`（见 `Hosts.java:6-12` 注释）。框架信息也放在这个纯数据类里给崩溃日志用。

### 2.3 「返回空值让宿主不创建」三类返回值

**a) View → null（底部 tab）** `Fanqie.java:151-182`

```java
Method c = main.getDeclaredMethod("c", ViewGroup.class, type);   // com.dragon.read.pages.main.m
mod.hook(c).setExceptionMode(PROTECTIVE).intercept(chain -> {
    if (!Config.hideFanqieEarnTab(UiController.appCtx())) return chain.proceed();
    String name = ((Enum<?>) chain.getArg(1)).name();
    if ("LuckyBenefit".equals(name)) return null;   // ← 整个 tab 不创建
    return chain.proceed();
});
```
类注释（`Fanqie.java:36-42`）把契约写死：「这个方法本来就允许返回 null（商城在插件没装、福利在活动关掉时就是这么返回的），调用方已经能接住。返回 null 等于『这个 tab 不存在』，底栏不会留空位。」

**b) boolean → false / true（「我的」页功能格与推荐流）** `Fanqie.java:192-259`

| 目标 | 手段 | 说明 |
|---|---|---|
| 接口 `IBsMineTabCellService` → 运行时实现（`IMPL` 静态字段）`isCellTypeShowable(int)` | 返回 `false` | 宿主对每个 cell 调一次，false 时视图都不建，不留空行 |
| 同实现 `hideMiniGame()` | 返回 `true` | 「常玩游戏」卡总开关 |
| 侧边栏文案 | 拦 `TextView#setText(CharSequence)`，命中关键词后 `post` 把**整行** GONE（`Fanqie.java:285-342`） | 抽屉没有独立 Window，扫树深度不够，故走文案 |

**c) 模型对象 → new X(false)（AB 配置总闸）** `MineTab.java:68-98`

```java
// settings key: eggplant_my_tab_game_center
// 模型: EggplantMyTabGame { @SerializedName("enable") boolean enable }
// 入口: IEggplantMyTabGame$$Impl.getConfig()
mod.hook(getConfig).intercept(chain -> ctor.newInstance(false) /* 每次新建，模型是不可变对象 */);
```
`MineTab.java:14-40` 记录了**为什么不做 View 隐藏**：红果 7.3.9.32 的「我的」页整块 Compose，视图树里只有一个 `ComposeView(id=ck0)`，「按文案找节点 → GONE」完全不适用，唯一干净入口是宿主自己的 AB 配置。

**d) 老架构（番茄畅听 com.xs.fm）没有 tab 工厂**：走 `AbsBottomTab#initTabAndAction()` + `onTabCheckedChanged(int)`，按**文案 GONE**，并明确写了不删 `getBottomTabList()` 数据的原因（全局 lazy 缓存、会影响「上次停留 tab」、且 `isDefaultTabList()==true` 时根本没 map 可删）——`Ct.java:19-42, 169-239, 517-549`。

### 2.4 悬浮球 / 挂件 / 冷启增长条
本仓库不 hook 宿主的挂件，而是用 **槽位表 + 透明度/可见性** 批量处理（`Config.java:27-118`）：
`SLOT_KEYS` 14 个槽位（`top/right/bottom/plbar/pldanmaku/plheader/plhot/plbottom/plprogress/feedfull/feedrec/feedtag/luckybag/seedentry`），
`SLOT_RULES` 每条给**并集**的匹配规则，前缀语义 `cls:`/`pcls:`/`text:`/`bar:`/`id:`/`pkg:`。
例如金币/红包「领取」挂件：`{"text:领取"}` —— 因为「只有『领取』两个字是文案节点，其余全是图」，交给 `boxOf` 上溯到容器（`Config.java:103-110`）。
另有一套 **PickerOverlay 悬浮球点选**（`PickerOverlay.java:27-43`）：模块在宿主 decorView 上叠一层遮罩 + 圆球菜单，点哪个控件藏哪个，不依赖任何结构命名；`UiController.onTouch` 在 `isCapturing()` 时让出触摸。

### 2.5 设置面板与宿主进程通信
**面板就跑在宿主进程里**（`SettingsPanel.java` 76KB，与 UiController 同进程），因此**不需要 IPC**：

- 持久化：宿主自己的 `SharedPreferences("rg_tools_cfg", MODE_PRIVATE)`（`Config.java:150`）。
- 明确否掉两条路（`Config.java:130-136`）：
  > 不能用 `createPackageContext` 去拿模块自己的 SharedPreferences —— 宿主进程与模块包不是同一个 UID，读到的是无法写入的目录，`set` 会静默失败；v3.07 起「跨进程导入」整个移除，实测那条通道在 Android 11+ 根本不成立。
- 面板唤出入口：长按底栏「书城/首页」约 600ms（`Fanqie.java:344-458`，`dispatchTouchEvent` + `postDelayed`，触发后吞掉 UP），以及播放设置弹层注入入口行（`RGModule.java:457-502` 挂 `Dialog#show` / `PopupWindow#showAtLocation/showAsDropDown`）。
- 模块 App 侧看不到宿主，于是**用证据说话**：`ModuleState.java:53-91` 通过 `RootShell` 执行 `stat -c %Y` 读宿主日志 `rgtools_log.txt` 的 mtime，30 分钟阈值判 RUNNING/IDLE/NONE/UNKNOWN；没 root 就如实报「无法检测」，不猜「已激活」。

### 2.6 异常保护 / 取证 / 诊断
- 全局 `exceptionMode=PROTECTIVE`（module.prop）+ 每条 `hook(m).setExceptionMode(PROTECTIVE)` + 每条 try/catch 各自独立（`RGModule.java:117-201` 十几个独立 try 块）。
- `CrashGuard.java`：在宿主进程装 `Thread.UncaughtExceptionHandler`，**先写完整堆栈到 `/sdcard/Android/data/<宿主>/files/rgtools_crash.txt`，再原样交给宿主原 handler**（绝不吞异常），并写「会话头」（框架名/版本/API/包名）；`record(where, e)` 记录被护栏接住的非致命异常。
- `EditGuard`：点选编辑未保存就退出时回滚配置。
- 诊断钩子：`hookDoubleTapDiag` 一次性给 22 个混淆类挂「只记日志」的 `onDoubleTap`，真机双击一次即可从 `dt2:` 日志看出真实处理类（`RGModule.java:412-448`）——「探针法定位混淆类」的范式。
- 无主动反检测；`ScanHide` 是「扫描组件并隐藏」，不是隐藏模块自身。

### 2.7 打包（**无 Gradle**）
`module/build.py`：`aapt2 compile/link` + `javac -classpath android.jar+libxposed classes.jar` + `d8 --min-api` + `apksigner`；
`ANDROID_JAR = _tools/sdk_tmp_pf/android-35/android.jar`、`MIN_SDK=29`、`TARGET_SDK=35`、`VERSION_CODE=116/3.25`；
所有路径走 ASCII 临时目录以避开 aapt2 对非 ASCII 路径的限制（`build.py:5-6, 27-39, 91-141`）。

---

## 3. mytomato（MyTomato，`com.tomatocleaner`）

### 3.1 声明方式 + 自建经典 API 兼容层

- `META-INF/xposed/module.prop`：`minApiVersion=102 / targetApiVersion=102 / staticScope=true`
- `java_init.list` → `com.tomatocleaner.hook.XposedEntry`；`scope.list` → `com.xs.fm` / `com.dragon.read` / `com.phoenix.read`
- `app/build.gradle:43` `compileOnly 'io.github.libxposed:api:102.0.0'`

**最值得复用的工程件**：`com.tomatocleaner.api` 四个类（`XposedBridge/XposedHelpers/XC_MethodHook/XC_LoadPackage`）把经典语义桥到 libxposed：

```java
// api/XposedBridge.java:99-143
f.hook(method).setPriority(PRIORITY_DEFAULT).intercept(chain -> {
    param.args = chain.getArgs().toArray();
    callback.beforeHookedMethod(param);
    if (param.hasResult) return param.result;                  // setResult 短路
    Object result = (param.args != original) ? chain.proceed(param.args) : chain.proceed();
    param.result = result; callback.afterHookedMethod(param);   // after 也能改结果
    return param.result;
});
```
好处：300+KB 的历史移植代码（ListenPurify 等）不用重写；`XposedBridge.log()` 同时走框架 log 和 `Log.d`（`:39-48`）。

### 3.2 作用域判断
`XposedEntry.java:31-64`：`TARGETS = {com.xs.fm, com.dragon.read, com.phoenix.read}` 直接字符串白名单，`switch` 分派三套 hook 集；`Application#onCreate` 之后再做两件事（回写注入记录、弹一次 Toast 证明真注入），进程名判定用 `Application.getProcessName()` → `ActivityThread.getProcessName()` 兜底（`:129-147`）。

### 3.3 tab 置空（两代实现同时保留）

| 目标 | 签名 | 返回值 | 位置 |
|---|---|---|---|
| 底部 tab 工厂 | `com.dragon.read.pages.main.m#c(ViewGroup, BottomTabBarItemType)` | `param.setResult(null)`（**afterHookedMethod**） | `hook/FanqieNovelHook.java:64-86`、`hook/HongguoHook.java:44-66` |
| 书城子 tab | `com.dragon.read.model.BookMallDefaultTabData#a(int, List)` | 改写 `args[0]` 下标 + `args[1]` 过滤后 List | `FanqieNovelHook.java:91-123` |
| 我的页推荐流 | `com.dragon.read.base.ssconfig.template.d#d` | 返回 null | `:169` |
| 我的页金币 cell | `...mine.card.IBsMineTabCellService$IMPL#isCellTypeShowable(int)` | false（cell 2/119/124/134） | `:173-186` |
| 宿主旧开关（实测失效，保留作兜底） | `UIServiceImpl#hasVideoTab` / `#hasVideoFeedTab` / `#providerPolarisMainTabButton` | false | `novel/BottomBar.java:106-115` |

`novel/BottomBar.java:26-44` 是很有价值的一段复盘：
> 1.2.0 掐了这三个方法，7.4.7.32 上确实返回 false，但底栏照样显示「短剧」「赚钱」——说明这三个开关已不控制可见性。改成**只看视图树**：直接子项 3~9 个且 ≥3 个文案落在 {书城,书架,短剧,赚钱,我的} 里即认定为底栏。
> 另：`TextView#setText` 挂了 6 个方法全注册成功但一次没被调用（宿主重写了 setText，钩 `android.widget.TextView` 抓不到）。

### 3.4 悬浮球 / 金币挂件 / 冷启增长条
`FanqieNovelHook.java:127-163` 的 `tryHook(类, 方法, tag)` 统一 `setResult(null)`：

| 类别 | 类#方法 |
|---|---|
| 金币/福利挂件 | `com.bytedance.ug.sdk.kmp.novel.pendant.manager.PendantController#s` / `#t` |
| 继续看悬浮球 | `com.dragon.read.kmp.bookmall.floatview.FloatViewShowManager#j` |
| 主页面悬浮窗 | `com.dragon.read.pages.main.z#h` |
| 发帖球 | `ma5.o#g` |
| 冷启增长悬浮条 | `com.dragon.read.polaris.cold.start.l#m`、`#tryShowLowTakeCashFloatingView`、`#tryShowComic7DayFloatingView`、`#tryShowFestivalComicGuideFloatingView` |

「宿主自己决定要不要创建」的另一组入口在 `novel/Entrances.java`：`rx6.r#z()`（听书悬浮钮）、`BsBookMallEditorFanqieServiceIMPL#disableBookMallEditor()`、`d74.b#a`（6 参、首参 List、返回 List → 直接 `setResult(args[0])` 不追加「导入本地书」，因为「进了列表再删，宿主每次刷新都会重加回来」）。

畅听（`com.xs.fm`，`ListenPurify.java`）走另一套：语音金币播报 `com.bytedance.polaris.impl.voice.w.a|o`、`AudioHelper.s|r|j`；赚金币浮层用 `Dialog#show` + `DialogFragment#onStart` 按类名匹配后 `dismiss()`（`:3697-3727`）。

### 3.5 设置面板与跨进程通信

**ContentProvider 通道**（`ConfigProvider.java`），注释直接点出痛点：

```java
// ConfigProvider.java:21-27
// 为什么不用 XSharedPreferences：Android 11+ 的 SELinux 禁止目标 App 读取本模块私有目录，
// XSharedPreferences 拿到的永远是空值 —— 这正是一堆模块「开关看起来能拨但不起作用」的原因。
```
- 读开关：`content://com.tomatocleaner.config?key=xxx` → `SharedPreferences("tomato_cleaner_prefs", MODE_PRIVATE)` 取 boolean（`:38-50`）
- 状态回写：`call("report", pkg, {ver})` → 写模块私有 `files/active.log`，同包只留最新一条、最多 8 行（`:72-124`）
- Hook 侧调用：`XposedEntry.java:149-159` `ctx.getContentResolver().call(...)`，`MainActivity#checkBridge` 用 query 自检通道是否就绪（`ui/MainActivity.java:187-204`）
- 1.4.0 起开关全常开（`novel/Config.java:1-43`，「留成方法而不是删调用点」）。

### 3.6 异常保护 / 日志 / 反检测
- 全仓 `try/catch(Throwable ignored)` + `Host.hookBool/hookKill` 只在返回类型匹配时才改（`novel/Host.java:95-151`），`defaultOf()` 按返回类型给安全空值（`:154-178`）。
- `Host.ok/miss/summary`：每条 `[OK]/[--]`，最后一行「命中 N 项，缺失 M 项」（`:28-50`）——解决 `hookAllMethods` 对不存在方法不报错、日志假装成功的问题。
- 注入证据：Toast 一次 + `active.log` + `ConfigProvider` 三件套；无主动反检测。
- **重复 hook 覆盖坑**（`BottomBar.java:74-81`）：`hookAllMethods` 对同一方法再次挂钩是**覆盖**，曾把 Sweeper 的 `TextView#setText` 去广告钩子顶掉 → 全模块统一由单一 `setText`/`addView` 钩子分发。

### 3.7 打包
`AGP 8.2.2`、`compileSdk 34`、`minSdk 26`、`targetSdk 34`、Java 17、
`compileOnly 'io.github.libxposed:api:102.0.0'` + `androidx.appcompat/material/constraintlayout`（有 UI 才需要）；
`buildConfigField BUILD_TIME` 打构建时间；`outputFileName = "我的番茄-v${versionName}-universal.apk"`。

---

## 4. squemaFQH（Squema Hook，`com.byterax.phoenix.read`）

### 4.1 模块声明（三种 API 并存）

- `META-INF/xposed/module.prop`：`minApiVersion=102 / targetApiVersion=102 / staticScope=true / exceptionMode=protective`
- `java_init.list` → `com.byterax.phoenix.read.HookInit`；`scope.list` → `android`、`com.dragon.read`、`com.phoenix.read`、`com.quark.browser`、`com.bly.dkplat`、`uz.unnarsx.cherrygram`
- `app/build.gradle:34-46`：
  - `compileOnly "io.github.libxposed:api:102.0.0"`（主流程）
  - `compileOnly "de.robv.android.xposed:api:82"`（仅 system_server 通道 `xposed/SystemUserService.java` 的 `attachApplicationLocked`）
  - `implementation "io.github.libxposed:service:101.0.0"`（模块 App 自检激活，必须 implementation）
  - `implementation "org.luckypray:dexkit:2.2.0"`（运行期按结构定位混淆目标）

**构造器双写兼容 LSPosed 1.9.2**（`HookInit.java:43-60`）：同时提供 `HookInit(XposedInterface, ModuleLoadedParam)` 与无参构造器，注释说明 LSPosed 7024 会反射找 2 参构造器。

### 4.2 包名判断
`Constants.java:5-12` 五个包常量 + `HookInit#onPackageReady`（`:108-142`）的 if/else 链；夸克额外在 `onPackageLoaded`（classloader 就绪、Application.attach 未跑）装一次，防止 ready 时 classloader 为 null。

### 4.3 hook 手法：直接改数据而不是藏视图

| hook 点 | 手段 | 位置 |
|---|---|---|
| `com.dragon.read.user.model.VipInfoModel` 全部构造器 | 改构造参数：expireTime/leftTime→5355 年、int→1000000、boolean→true | `HookInit.java:225-255` |
| `willShowLynxBanner`（DexKit 按方法名找） | `intercept(chain -> Boolean.FALSE)` | `:321-331` |
| `canThisPositionShow`（广告位） | after 阶段按 `args[0]=="PromotionFromUserPage"` 改结果对象字段 | `:335-385` |
| 社交数据（DexKit 按方法体内字符串 `"followUserNum = %d, fansNum = %d..."` 定位） | 改 `args[0]` 的 int 字段 | `:389-411` |
| 推荐用户（按字符串 `获取推荐用户数据成功`） | `args[0] = null` | `:415-431` |
| 用户名（`doSyncInitUserInfo:%s` / 持有 `CommentUserStrInfo` 字段的类） | 反射 setField | `:267-317` |

**DexKit 用法要点**（`:435-476`）：DexKit 2.x 不自动加载 so，必须 `System.loadLibrary("dexkit")`，失败再退到 `getModuleApplicationInfo().nativeLibraryDir + "/libdexkit.so"`；`DexKitBridge.create(classLoader, true)` 直接吃宿主 ClassLoader，不需要 APK 路径。

### 4.4 悬浮球 / 挂件
无（此仓库方向是 VIP/广告/账号数据，不做界面精简）。可作为「DexKit 结构定位 + 改参数」的对照参考。

### 4.5 设置面板与宿主进程通信（四条通道，全部见过实战）

| 通道 | 实现 | 位置 |
|---|---|---|
| system_server → 模块 App 的 Binder | 系统侧 `ServiceManager.addService` 注册；`ContentProvider.call()` 接收 `extras.getBinder("binder")`，靠 `getCallingPackage()=="android"` 校验来源 | `service/ServiceProvider.java:47-66`、`xposed/SystemUserService.java` |
| 模块 App ↔ system_server 版本握手 | `call("pull")` 且 `getCallingPackage()==MODULE_PACKAGE` → 回 `{connected, version}` | 同上 `:50-56` |
| 夸克开关持久化 | `QuarkConfigProvider.call("get"/"get_all"/"set"/"set_string"/"mark")` → `SharedPreferences("pref_quark_config_v1")`；`mark` 写心跳时间戳，`isActive()` 用 90 秒新鲜度判活 | `quark/QuarkConfigProvider.java:64-131` |
| hook 进程 → 模块 App 的「激活标记」 | 写 `/data/local/tmp/squema_fq_hook.<pkg>` 标记文件 + 反射 `android.system.Os.chmod(0666)`；模块 App 读文件长度判活 | `HookStatusFiles.java:23-131` |
| 模块 App 自检激活 | `XposedServiceHelper.registerListener` 拿 `XposedService.getScope()/getFrameworkName()` | `HookApp.java:45-70` |
| 兜底读 scope（无 XposedService 时） | `su -c "cp /data/adb/lspd/config/modules_config.db"` → 查 `scope` / `modules_state` 表 | `LspScopeReader.java:55-155` |

注意 `HookInit.java:203-216` 有一段诚实备注：hook 进程写出的文件属于**目标 App 的 UID**，模块 App 跨 UID 读不到，因此该写文件实际上是「logcat 诊断」，别指望它当状态通道。

### 4.6 异常保护 / 日志 / 反检测
- `safeHook(name, task)` 包住每条 hook，失败只打错误不中断（`HookInit.java:542-548`）；每个 hook 额外 `setExceptionMode(PROTECTIVE)`。
- `RuntimeDetector.java`：探 `/system|/vendor/lib{64}/liblspd.so`、`libzygisk.so`、`su` 二进制、以及 `Class.forName("io.github.libxposed.api.XposedInterface")` 等运行时类，只用于 UI 提示（注释明确「不是权威判定」）。
- 大量 logcat 日志 + `HookStatusReporter/Store`；`MainActivity` 用状态卡而不是 Toast（`HookInit.java:249-250` 记录了「构造器每进程触发 N 次，Toast 刷屏」而移除）。
- 无主动反检测/无明显对抗检测逻辑。

### 4.7 打包
`AGP 9.2.0`（`build.gradle` 里 `ext.build_gradle_version`）、`compileSdkVersion 37` + `buildToolsVersion '37.0.0'`、`minSdk 26`、`targetSdk 37`、`aidl/buildConfig true`、阿里云镜像仓库。
注：`HookInit.java` 顶部注释有乱码（中文被 `????` 替换），说明该仓库部分文件曾经过非 UTF-8 往返，改写时注意统一编码。

---

## 5. 跨仓库可复用清单（按主题归并）

### 5.1 「在宿主方法层返回空值」的四类返回值

| 返回值类型 | 代表靶点 | 要点 |
|---|---|---|
| **引用类型 → null** | `pages.main.m#c(ViewGroup, BottomTabBarItemType)`；`pages.main.z#h(Activity)`；`PendantController#(ViewGroup,int,Context)`；`cold.start.l#m` | 必须确认**宿主自身也会返回 null**（有既存调用路径），否则 NPE |
| **boolean → false/true** | `IBsMineTabCellService#isCellTypeShowable(int)` → false；`hideMiniGame()` → true；`UIServiceImpl#hasVideoTab` → false；`ssconfig.template.e#d()` → false | 只对返回类型真的是 boolean 的装（`HookManager.replaceBoolean`、`Host.hookBool` 都有类型校验） |
| **List/数组 → 过滤后副本** | `BookMallDefaultTabData#a(int, List)`；书架注册表静态字段 `af6.i#d` | 过滤 List 必须**同步修正选中下标**；静态缓存列表要**幂等原地删** |
| **模型/枚举 → 替换实例** | `IEggplantMyTabGame$$Impl#getConfig()` → `new EggplantMyTabGame(false)`；`BottomTabBarItemType` 白名单 | 优先关 AB 配置总闸（连容器/请求都不产生），比事后隐藏更干净；Compose 页面只能走这条 |

### 5.2 定位混淆目标的五级优先序（四仓库共识）

1. **可读长类名**：`com.dragon.read.pages.main.m`、`IBsMineTabCellService`、`PendantController` —— 跨版本稳定，首选。
2. **按形参表唯一命中**（不看方法名）：`findMethodByParams(类, "android.view.ViewGroup","int","android.content.Context")`；命中多个即放弃（「挂错一个比漏掉更糟」，`ClassResolver.kt:93-107`）。
3. **按参数个数**：`findMethodByArity(..., "tryShowFloatTips", 15)`（参数太多逐个列类型易错）。
4. **候选名数组**：`findMethodAnyName(类, listOf("s","t","v"), ...)`；`LEGACY_PENDANT_CANDIDATES = listOf("m82.o","w42.o","y32.o","r32.o")`。
5. **结构/DexKit**：静态字段 `IMPL` 反查运行时实现类（字节 ServiceManager 风格）；DexKit 按方法名 / 方法体内字符串 / 字段类型搜（squemaFQH）。

### 5.3 跨进程通信选型（踩过坑的结论）

| 方案 | 可行性 | 出处 |
|---|---|---|
| `XSharedPreferences` | ✗ Android 11+ SELinux 读不到 | mytomato `ConfigProvider.java:24-26` |
| `createPackageContext` 读模块 SP | ✗ 跨 UID 只读、`set` 静默失败 | readguo `Config.java:130-136` |
| 公共目录导配置文件 | ✗ Android 11+ 不成立（v3.07 已移除） | readguo `Config.java:134-136` |
| **面板跑在宿主进程内** | ✓ 无需 IPC，直接用宿主 SP | readguo `SettingsPanel.java` |
| **ContentProvider `query/call`** | ✓ 系统允许的稳定通道 | mytomato `ConfigProvider`、squemaFQH `QuarkConfigProvider` |
| **`/data/local/tmp` 标记文件 + chmod 666** | ✓ 但只能做「进程已加载」证据 | squemaFQH `HookStatusFiles` |
| **XposedService（libxposed service）** | ✓ 需要 `implementation` 依赖 | squemaFQH `HookApp` |
| **root 拷 `modules_config.db` 查 scope** | ✓ 有 root 时的兜底 | squemaFQH `LspScopeReader` |

### 5.4 日志 / 诊断范式（可直接照搬）

- **双写**：`module.log(...)` + `Log.println(...)`，tag 带进程名（clear-tomato `ModuleLog`、mytomato `XposedBridge.log`）。
- **ok/miss 汇总**：`[OK]/[--]` 每条 + 结尾「命中 N / 缺失 M」（mytomato `Host`）——解决「hook 注册成功但方法从未被调用/类根本没找到」的自欺。
- **命中即日志**：`replaceResult` 每次真正拦截都打一条，区分「挂上」与「拦到」（clear-tomato `HookManager`）。
- **探针法**：给一批候选混淆类挂「只记日志」的钩子，真机操作一次看日志定真实类（readguo `hookDoubleTapDiag`、clear-tomato `probe()`/`interceptConstructors`）。
- **契约自检**：安装期校验返回类型（`replaceBoolean`）、命中唯一性（`findMethodByParams`）。
- **崩溃取证**：`UncaughtExceptionHandler` 先落盘再交还原 handler，附带框架/API/包名会话头（readguo `CrashGuard`）。
- **诚实状态**：没有可靠证据就显示「无法检测」，绝不默认「已激活」（readguo `ModuleState`）。

### 5.5 其他可复用工程细节

- `staticScope=true` + `java_init.list`/`scope.list`/`module.prop` 三件套是 libxposed 现代模块的标准声明；**不需要** AndroidManifest meta-data。
- 双构造器兼容旧 LSPosed（squemaFQH `HookInit`）。
- 设置入口挂 `de.robv.android.xposed.category.MODULE_SETTINGS` + 桌面图标挂 `activity-alias`，可独立隐藏图标而不丢 LSPosed 入口（readguo）。
- 主进程过滤三连：包名白名单 → `isFirstPackage` → `processName == packageName`（clear-tomato）。
- 「纯数据类」与「XposedModule 子类」必须拆开，否则模块 App 进程 `Class.forName` 会 `NoClassDefFoundError`（readguo `Hosts`）。
- 同一方法重复 hook 是**覆盖**：多个规则必须共用一个分发点（mytomato `BottomBar`）。
```

---

**唯一未能完成的动作**：写文件。如果你的运行环境允许我落盘（或你把写工具挂上），我可以直接把这 500 行内容写入 `d:\Ai\Gclean\docs\ref-others.md`；参考仓库源码未做任何修改。