已完成对 `d:\Ai\Gclean\refs\src\FanqieHook` 的彻底阅读（15 个 Kotlin 文件 + Manifest + 3 个 xposed 元数据 + 2 个 gradle + proguard + CI workflow + CHANGELOG）。

**说明**：我这个搜索 agent 只具备只读工具（search/read/lsp），没有写文件能力，无法直接落盘 `docs\ref-FanqieHook.md`。下面按“可直接保存”的 Markdown 全文给出，请把代码块内容原样写入该路径。

---

## 15 行以内要点摘要

1. 框架 = **libxposed API 102**（`io.github.libxposed:api:102.0.0`，compileOnly），入口 `FanqieModule : XposedModule()`（FanqieModule.kt:46）。
2. AndroidManifest **完全没有** `xposedmodule/xposeddescription/xposedminversion`；新版 API 用 `META-INF/xposed/module.prop`（`minApiVersion=102`、`targetApiVersion=102`、`staticScope=true`）+ `java_init.list` + `scope.list`。
3. 作用域 `com.dragon.read` / `com.phoenix.read`；三重门控：包名 ∈ TARGET_PACKAGES、`isFirstPackage`、`processName == packageName`（排除 `:push` 等子进程）。
4. 类解析 = 类名硬编码（稳定类）+ **DexKit 2.0.4 按接口反查实现类** + **按“读取的配置字段名”反查无参 boolean getter** + 按名+返回类型忽略参数；多命中一律不猜、返回 null 并 WARN。
5. 中插广告没有单独的“插入”API：靠 `checkAdAvailable(position, source)` 位置过滤（`short_series_ad`、`landscape_short_series_ad` 在黑名单，只有 `PRESERVED_POSITIONS` 白名单放行）+ `ExperimentUtil#p/q0/s0/u0()`（字段 `enableMultiSeriesFlowAd` / `landscapeInsertAdEnable`）强制 false。
6. 拦截返回值：闸门类 `replaceBooleanFalse`（→false）、`needInterceptFetchAd`/`disableAdGift` `replaceBooleanTrue`（→true）、开屏与阅读器短剧 banner 用 `requireVoid` 的 no-op。
7. `AdNetworkAudit` = 只读网络审计：`m44.a#intercept` + TTNet/KMP `INetworkApi`，按 host/path/query 白名单过滤后写 `cache/fanqiehook.net.jsonl`。
8. `AntiDetectHooks` = Java 层包枚举过滤（摘 lsposed/magisk/frida…）+ `Runtime.exec` 取证（默认只记，`n9.blockExec=1` 才换成 `echo ok`），明确声明不做 native 对抗。
9. 版本适配核心：`SUPPORTED_VERSION_CODES` 只是**审计记录不是门控**，未登记版本照样 best-effort 安装，逐条 try/catch 自跳过。
10. `install summary: hooks installed=N skipped=M lost=[...] known-missing=[...]` 是唯一“升级是否破功”的判据；静默降级统一走 `reportLoss()`。
11. 版本号读取走自解析 AXML（`ApkVersion`），因为 Android 14 上 `getPackageArchiveInfo`/`currentApplication` 都失败。
12. 混淆漂移历史：`q0→s0→u0→q()/y0()`、`lf3.a→eg3.a→ii3.a`、`mb3.f→pb3.f→nd3.f`、`ym4.q0→bo4.q0`，全部靠字段/接口反查自动跟上。
13. 关键前提：`deoptimize = true` 几乎全量使用——ART 内联会绕过 hook，这是“偶发漏一条广告”的根因（CHANGELOG 0.8.8）。
14. 工程：compileSdk 35 / minSdk 26 / targetSdk 35 / JVM 17 / Kotlin 2.0.21 / AGP 8.7.3，abiFilters 仅 arm64-v8a，release 开 R8 + proguard 保留入口与 DexKit/Gson。
15. **重要澄清**：本仓库中**不存在** `SettingsModel`、`shortVideoAdEnable` 这类字段；实际使用的配置字段仅 5 个（见文档表格），广告位名单是字符串常量表。

---

以下为文档正文（建议保存为 `d:\Ai\Gclean\docs\ref-FanqieHook.md`）：

```markdown
# ref-FanqieHook — 开源 LSPosed 去广告模块逆向笔记

> 参考仓库：`d:\Ai\Gclean\refs\src\FanqieHook`（开源项目 FanqieHook，作者 afwfv，v0.9.3 / versionCode 36）
> 目标宿主：番茄小说 `com.dragon.read`、红果免费短剧 `com.phoenix.read`（同 ByteDance "dragon" 基线）
> 本文只读分析，未修改参考仓库任何源码。

## 0. 仓库结构与规模

| 文件 | 大小 | 职责 |
|---|---|---|
| `app/src/main/java/dev/operit/fanqiehook/FanqieModule.kt` | 24.1 KB | libxposed 入口、生命周期、门控、审计集 |
| `.../HookManager.kt` | 12.4 KB | 统一 hook 安装/摘要/热重载清理 |
| `.../ClassResolver.kt` | 24.7 KB | 反射 + DexKit 类/方法定位 |
| `.../ApkVersion.kt` | 7.1 KB | 手写 AXML 解析读 versionCode |
| `.../Flags.kt` | 2.2 KB | 运行期开关文件 |
| `.../ModuleLog.kt` | 4.9 KB | 三通道日志 |
| `.../ModuleMeta.kt` | 2.0 KB | 读自身 module.prop 自报版本 |
| `.../hooks/AdHooks.kt` | 48.2 KB | 广告拦截主体（最大） |
| `.../hooks/HongguoViewHooks.kt` | 16.7 KB | 红果 View 级净化 |
| `.../hooks/RewardHooks.kt` | 9.9 KB | 激励链只读观测 |
| `.../hooks/AntiDetectHooks.kt` | 7.9 KB | Java 层反检测 |
| `.../hooks/VipHooks.kt` | 7.2 KB | 会员判定放行 |
| `.../hooks/AdNetworkAudit.kt` | 6.3 KB | 网络层审计 |

非源码但重要：`app/src/main/resources/META-INF/xposed/{module.prop, java_init.list, scope.list}`、`app/proguard-rules.pro`、`.github/workflows/sync-xposed-modules-repo.yml`、`CHANGELOG.md`（含完整版本适配史）、`artifacts/verified-74132/`（一次真机验证的补丁留档，不在编译路径内）。

---

## 1. 模块入口与框架

### 1.1 用的是 libxposed API 102（Modern API），不是 XposedBridge 82

`app/build.gradle.kts:76-85`
```kotlin
dependencies {
    compileOnly("io.github.libxposed:api:102.0.0")
    implementation("org.luckypray:dexkit:2.0.4")
}
```

入口类（`FanqieModule.kt:46`）：
```kotlin
class FanqieModule : XposedModule()
```
`io.github.libxposed.api.XposedModule` —— 全部 hook 走 `module.hook(method)` 的 **HookHandle/Chain/Hooker** 新接口，代码里没有任何 `XC_MethodHook` / `XposedHelpers` / `XposedBridge` 引用。

### 1.2 AndroidManifest 里**没有** `xposedmodule/xposeddescription/xposedminversion`

`app/src/main/AndroidManifest.xml`（全文 9 行）：
```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application
        android:allowBackup="false"
        android:description="@string/module_description"
        android:label="@string/app_name"
        android:supportsRtl="true"
        android:theme="@android:style/Theme.DeviceDefault.Settings" />
</manifest>
```
经典的 `xposedmodule / xposeddescription / xposedminversion` 三元组是 **API 82（旧 XposedBridge）** 的声明方式；本项目用 API 102，元数据放到 `META-INF/xposed/`：

`app/src/main/resources/META-INF/xposed/module.prop`
```
id=FanqieHook
name=番茄 红果 去广告
version=v0.9.3
versionCode=36
author=afwfv
description=番茄小说 (com.dragon.read) 与红果免费短剧 (com.phoenix.read) 去广告模块。…（支持 LSPosed 热重载）
updateJson=https://raw.githubusercontent.com/afwfv/FanqieHook/main/update.json
actionIcon=launcher.png
minApiVersion=102
targetApiVersion=102
staticScope=true
autoHotReload=false
```
- `minApiVersion=102` / `targetApiVersion=102` 等价于旧版的 `xposedminversion`
- `staticScope=true` = 作用域静态声明（读 `scope.list`，不支持运行时动态申请）
- `autoHotReload=false` = 不自动热重载（但代码实现了热重载回调，可被框架/管理器触发）

`app/src/main/resources/META-INF/xposed/java_init.list`
```
dev.operit.fanqiehook.FanqieModule
```

`app/src/main/resources/META-INF/xposed/scope.list`
```
com.dragon.read
com.phoenix.read
```

打包时必须合并这些资源（`app/build.gradle.kts:64-73`）：
```kotlin
packaging { resources { merges += "META-INF/xposed/*" ; excludes += setOf("META-INF/*.kotlin_module", ...) } }
```

### 1.3 入口如何注册 hook

生命周期（`FanqieModule.kt:60-218`）：

| 回调 | 行为 |
|---|---|
| `onModuleLoaded` | 记 `processName`、`apiVersion`、`frameworkName/Version`，并自报模块构建（`FanqieModule.kt:60-72`） |
| `onPackageLoaded` | 只打 debug 日志，**不装 hook**（等 classloader 就绪）`FanqieModule.kt:74-80` |
| `onPackageReady` | **真正装 hook 的地方** `FanqieModule.kt:82-197` |
| `onHotReloading` | `hookManager.unhookAll()` + `classResolver.closeBridge()` 返回 true（释放 DexKit native 句柄，`FanqieModule.kt:206-213`） |
| `onHotReloaded` | 只记日志，新一代由自己的 `onPackageReady` 重装（218 附近） |

安装顺序（`FanqieModule.kt:166-186`）：
```kotlin
classResolver = resolver
val manager = HookManager(this, log, auditHits = auditHits).also { hookManager = it }
AdHooks(manager, resolver, log, hostPackage = packageName).installAll()
VipHooks(manager, resolver).installAll()
val flags = Flags(param.applicationInfo.dataDir)
RewardHooks(manager, resolver, log, flags, param.applicationInfo.dataDir).installAll()
AdNetworkAudit(manager, resolver, log, flags, param.applicationInfo.dataDir).installAll()
AntiDetectHooks(manager, resolver, log, flags, param.applicationInfo.dataDir).installAll()
```

底层注册（`HookManager.kt:239-269`）：
```kotlin
if (deoptimize) runCatching { module.deoptimize(method) }   // 防 ART 内联
val handle = module.hook(method)
    .setId(id)
    .setExceptionMode(io.github.libxposed.api.XposedInterface.ExceptionMode.PROTECTIVE)
    .intercept(Hooker { chain -> auditHit(id); body(chain) })
installed += handle; installedIds += id
log.info("hook installed: $id -> ${method.declaringClass.name}#${method.name}")
```
要点：
- 每条 hook 有可读 `id`，与日志/摘要一一对应
- 一律 `ExceptionMode.PROTECTIVE`：hook 抛异常不会崩宿主
- `deoptimize = true` 是本项目的核心经验（见 §7.4）
- 安装失败也计入 `skipped`（不再谎报 `skipped=0`，`HookManager.kt:262-268`）

四种封装：
| 方法 | 语义 | 返回 |
|---|---|---|
| `replaceBooleanFalse(id, method, deoptimize)` | 无条件返回 false | `false` |
| `replaceBooleanTrue(...)` | 无条件返回 true | `true` |
| `installBooleanFilter(id, method, shouldBlock)` | 过滤式：命中返回 false，否则 `chain.proceed()` | `false`/原值 |
| `install(id, method, requireVoid, body)` | 任意 hook；`requireVoid` 保证 no-op 型 hook 只挂在 void 方法上（`HookManager.kt:184-194`） |

---

## 2. 作用域与包名/进程判断

三处独立门控，全在 `FanqieModule.onPackageReady`（`FanqieModule.kt:82-97`）：

```kotlin
val packageName = param.packageName
if (packageName !in TARGET_PACKAGES) return                 // ① 作用域双保险
if (!param.isFirstPackage) { log.debug("not first package: $packageName, skip"); return }   // ② 只服务首个包
if (processName != packageName) { log.info("skip non-main process: $processName (package=$packageName)"); return }  // ③ 只主进程
```
③ 的意义：番茄/红果的主进程名 == 包名；`:push`、`:widgetProvider`、`:miniappX` 等子进程一律不注入，避免污染。

目标包与审计版本（`FanqieModule.kt:396-403`）：
```kotlin
val SUPPORTED_VERSION_CODES = mapOf(
    "com.dragon.read"  to setOf(73532L, 73718L, 73732L, 73917L, 73967L, 73932L, 74132L, 74332L, 74532L),
    "com.phoenix.read" to setOf(73532L, 73732L, 73932L)
)
val TARGET_PACKAGES = SUPPORTED_VERSION_CODES.keys
```
宿主门控的第四处特例：`HongguoViewHooks` 只在 `hostPackage == "com.phoenix.read"` 时安装（`HongguoViewHooks.kt:63-73`），因为 view id 证据只来自红果资源表。

---

## 3. 类解析策略（ClassResolver）

`ClassResolver` 共四条互补路径，**没有注解扫描**，DexKit 只做“接口反查”和“字段反查”两类查询。

### 3.1 路径一：类名硬编码（占比最大）

`ClassResolver.kt:60-103`
```kotlin
fun findClass(name: String): Class<?>? =
    try { Class.forName(name, false, classLoader) } catch (cnfe: ClassNotFoundException) { log.warn("class not found: $name"); null }

fun findMethod(className: String, methodName: String, vararg parameterTypeNames: String): Method? {
    val owner = findClass(className) ?: return null
    val params = parameterTypeNames.map { resolveType(it) ?: run { log.warn("…"); return null } }.toTypedArray()
    return findMethodOn(owner, methodName, params, className)
}
```
参数类型用字符串描述符（`"boolean" / "void" / "String" / "android.view.View" / "com.dragon.reader.lib.ReaderClient" / "Foo[]"`），`resolveType` 处理基本类型/wrapper/数组/loader（`ClassResolver.kt:496-532`）。

**能用硬编码的前提**：这些是宿主**未混淆或稳定**的类（业务类、接口实现类、Android 框架类）。真实清单见 §4.6。

误命中诊断（`ClassResolver.kt:117-143`）：方法找不到时，把同类上**同参数个数**的候选方法名按“与目标名的公共前缀长度”降序打印（最多 12 条），让改名能在日志里直接读出来：
```kotlin
"method not found: $className#$methodName(...)" + describeCandidates(owner, methodName, params)
```

### 3.2 路径二：按名 + 返回类型，忽略参数（混淆类型参数）

`ClassResolver.kt:176-225` `findMethodIgnoringParams(className, methodName, returnTypeName="boolean")`：
```kotlin
val cands = owner.declaredMethods.filter { m ->
    m.name == methodName && matchesReturnType(m.returnType, returnTypeName) && !m.isSynthetic
}
if (cands.size > 1) { log.warn("… ${cands.size} candidates, refusing to guess: …"); return null }
```
用途：`SeriesPauseAdImpl.canShowPauseAd(so4.h / vq4.i / ti4.h)`、`PrivilegeManager#b(VipCommonSubType)`、`NsVipImpl.isVip(int)`、`canReadPaidBook(dw3.f, boolean)` —— 参数类型是混淆类，名字/返回类型稳定。
**纪律**：多候选宁可跳过也不猜（v0.9.3 才从 `firstOrNull` 改过来，CHANGELOG:35-36）。

### 3.3 路径三：DexKit 按“接口”反查实现类

`ClassResolver.kt:461-486`
```kotlin
fun findClassImplementingInterface(interfaceName: String, methodName: String? = null): List<Class<*>> {
    val b = bridge() ?: return emptyList()
    val hits = b.findClass { matcher {
        interfaces { add(interfaceName) }
        if (methodName != null) methods { add { name = methodName } }
    } }
    return hits.mapNotNull { runCatching { it.getInstance(classLoader) }.getOrNull() }
}
```
用于实现类名每次发版都变的场景：

| 接口（硬编码、稳定） | 实现类漂移史（DexKit 自动跟上） |
|---|---|
| `com.dragon.read.ad.manager.NsAdConfigManagerApi` | `h83.a`(73532) → `fe3.a` → `lf3.a`(73732) → `eg3.a`(73917/73967/73932) → `ii3.a`(74532)；红果 `yb3.a` → `tc3.a` |
| `com.dragon.read.ad.screen.IActivityScreenAdManager` | `mb3.f` → `pb3.f`(74132) → `nd3.f`(74532)；红果 `g73.f` → `a83.f` |
| `com.bytedance.ug.sdk.luckyhost.api.api.ILuckyCatService` | `s72.b`(74532) |
| `com.ss.android.excitingvideo.IRewardCompleteListener` | 回调实现（多个） |

DexKit native 加载是个坑，`ClassResolver.kt:386-449`：
```kotlin
try { System.loadLibrary("dexkit"); nativeLibLoaded = true }
catch (first: Throwable) {
    // 从**模块自己的 APK** 抽出 lib/<abi>/libdexkit.so 到宿主 cache/fanqiehook/ 再 System.load()
    ZipFile(moduleApk).use { zf ->
        val abi = Build.SUPPORTED_ABIS.firstOrNull { zf.getEntry("lib/$it/libdexkit.so") != null }
        … System.load(outFile.absolutePath)
    }
}
```
原因写得很清楚：DexKit 2.0.4 的 Java 侧从不调用 `System.loadLibrary`，在注入进程里没人替它加载，否则 `UnsatisfiedLinkError: nativeInitDexKit`。

### 3.4 路径四：按“读取的配置字段名”反查无参 boolean getter（本项目最核心的版本韧性设计）

`ClassResolver.kt:249-325`
```kotlin
fun findNoArgBooleanGetterReadingField(className: String, fieldName: String): Method? {
    …
    val hits = b.findMethod { matcher {
        declaredClass(className)
        paramCount(0)
        returnType("boolean")
        addUsingField(FieldMatcher().apply { name(fieldName) }, UsingType.Read)
    } }
    val resolved = hits.mapNotNull { it.getMethodInstance(classLoader) }.filter { it.returnType == java.lang.Boolean.TYPE }
    when {
        resolved.size == 1 -> resolved.first()                       // 唯一命中 → 用
        resolved.isEmpty() -> null                                   // 没有 → null + WARN
        else -> statics.singleOrNull() ?: null                       // 多命中：只接受唯一 static，否则拒绝
    }
}
```
注释还记录了一个 API 陷阱（`ClassResolver.kt:269-275`）：`addUsingField(String)` 会把字符串当**完整字段描述符**解析（`Lcom/foo/Bar;->name:Z`），必须用只按名字匹配的 `FieldMatcher().name(...)`。

**为什么这是关键**：宿主把开关 getter 名混淆了，但它读取的**字段名是业务名、跨版本不变**。
实证漂移链（`ClassResolver.kt:240-244`、CHANGELOG:178-182）：
- 字段 `landscapeInsertAdEnable` → 73732 `q0()Z` → 73917 `s0()Z` → 74132 `u0()` → 74532 `y0()`
- 字段 `enableMultiSeriesFlowAd` → 73732/73917 `p()Z` → 74532 `q()`
一次真实“原地升级 73732 → 73967”观测到它**自己**从 `q0` 跟到 `s0`，无需改代码（`FanqieModule.kt:342-344`）。

### 3.5 兜底：候选接口表 + 按稳定类型签名定位（SeriesGuide）

`AdHooks.kt:624-667`
```kotlin
val manager = listOf("ym4.q0", "bo4.q0").flatMap { iface ->
    runCatching { resolver.findClassImplementingInterface(iface, methodName = "onLoginFailed") }.getOrDefault(emptyList())
}.firstOrNull { cls -> cls.declaredMethods.any { it.name == "h" && it.parameterCount == 1 && it.parameterTypes[0] == guideView } }
val enableGate = statics.firstOrNull { it.name == "f" } ?: statics.singleOrNull()   // f 找不到 → 唯一静态无参 boolean
```
真正稳定的定位条件是 `h(com.dragon.read.component.biz.impl.bookmall.videotab.guide.SeriesGuideFloatingView)` —— 由**未混淆的 View 类型**决定，接口名（`ym4.q0` → `bo4.q0`）只作候选。

### 3.6 真实类名清单（代码中硬编码出现的宿主类）

| 类全名 | 是否混淆 | 用途 |
|---|---|---|
| `com.dragon.read.component.biz.impl.NsAdImpl` | 否 | 广告总闸（阅读器/TopView/听书/开屏/设置开关，约 12 个方法） |
| `com.dragon.read.reader.ad.ReaderAdManager` | 否 | `canLoadAd(String)`、`needInterceptFetchAd(String)` |
| `com.dragon.read.ad.onestop.seriespause.impl.SeriesPauseAdImpl` | 否 | 短剧暂停/切集广告 |
| `com.dragon.read.ad.onestop.seriesbanner.config.SeriesBannerAdConfig` | 否 | 短剧 banner 总开关 + SDK 配置开关 |
| `com.dragon.read.ad.banner.impl.HongguoBannerServiceImpl` | 否 | 红果专属 banner 服务（番茄侧不存在） |
| `com.dragon.read.reader.ad.experiment.ExperimentUtil` | **是**（方法名混淆） | AB 开关容器，字段反查目标类 |
| `com.dragon.read.ad.manager.NsAdConfigManagerApi` | 接口稳定，实现混淆 | 广告位 AB 表 + `checkAdAvailable` |
| `com.dragon.read.ad.screen.IActivityScreenAdManager` | 接口稳定，实现混淆 | 全屏/开屏福利广告管理器 |
| `com.dragon.read.component.NsUtilsDependImpl` | 否 | `canShowScreenAd(Object)` 依赖层闸门 |
| `com.dragon.read.ad.openingscreenad.OpeningScreenADActivity` | 否 | 红果热启动开屏 Activity（3 个 `show*View`） |
| `com.dragon.read.ad.splash.BrandTopViewDisplayStrategy` | 否（方法 `c` 混淆） | 品牌 TopView 展示策略 |
| `com.dragon.read.component.biz.impl.FanqieSearchActivity` | 否 | 搜索页（3 个 AI 入口 getter 混淆） |
| `com.dragon.read.component.biz.impl.privilege.PrivilegeManager` | 否 | 会员唯一收敛点（`isVip` 是 native 方法） |
| `com.dragon.read.component.biz.impl.NsVipImpl` | 否 | 会员包装层 |
| `com.dragon.read.component.biz.impl.service.TaskServiceImpl` | 否 | 任务/发奖（注释记录，不 hook） |
| `com.dragon.read.ad.exciting.video.inspire.impl.NovelRewardAdDependImpl` + `$b` | 否 | 激励发奖第 2 跳与回调 |
| `com.dragon.read.widget.BottomTabBarLayout`（方法 `b2`） | 否 | 红果底部 tab 插入点 |
| `com.dragon.read.component.biz.impl.bookmall.videotab.guide.SeriesGuideFloatingView` | 否 | 短剧导流固定类型（用作签名锚点） |
| `v93.d` | **是** | 阅读器短剧 banner 显示动画（74332 退化为 `invoke`） |
| `m44.a` | **是** | 请求签名头拦截器（6 个 X-* 头） |
| `com.bytedance.ttnet.INetworkApi` / `com.dragon.read.kmp.network.INetworkApi` | 接口 | 网络出口（审计用） |
| `androidx.recyclerview.widget.RecyclerView` / `bt5.h` | 框架/混淆接口 | 红果列表广告 item、tab 按钮接口 |

---

## 4. 广告拦截的具体 hook 点

### 4.1 总览：`AdHooks.installAll()` 的 16 个分组

`AdHooks.kt:50-67`
```kotlin
installReaderHooks(); installTopViewHooks(); installSeriesPauseHooks(); installPositionFilter()
installVipEntranceHooks(); installReaderAdManagerHooks(); installInspireAdHooks(); installAudioAdHooks()
installExperimentalSplashHook(); installShortSeriesAdHooks(); installReaderShortSeriesBannerHook()
installSeriesGuideHook(); installSplashAdHooks(); installFullScreenAdHooks(); installUiPurifyHooks()
HongguoViewHooks(hooks, resolver, log, hostPackage).installAll()
```

### 4.2 hook id ↔ 类#方法 ↔ 强制返回值（完整表）

| hook id | 类 | 方法（参数） | 强制返回 |
|---|---|---|---|
| `fullscreen-ad-depend-gate` | `component.NsUtilsDependImpl` | `canShowScreenAd(Object)` | false |
| `fullscreen-ad:<cls>#<m>` | DexKit: `IActivityScreenAdManager` 实现类上**所有非 static 零参 boolean** | 如 `a()Z`、`onScreenAdDialogShow()Z` | false |
| `read-flow-ad-line` | `NsAdImpl` | `needReadFlowAdLine(ReaderClient)` | false |
| `reader-video-ad` | `NsAdImpl` | `canReaderVideoAdShow()` | false |
| `reader-ad-for-sati` | `read.reader.ad.ReaderAdManager` | `canLoadAd(String)` | false |
| `topview-main` | `NsAdImpl` | `checkCanShowTopViewInMainPage(AbsActivity)` | false |
| `topview-reader` | `NsAdImpl` | `checkCanShowTopViewInReader(AbsActivity, ReaderClient, String)` | false |
| `series-pause-enable` | `SeriesPauseAdImpl` | `enablePauseAd()` | false |
| `series-pause-show` | `SeriesPauseAdImpl` | `canShowPauseAd(<混淆接口>)`（忽略参数） | false |
| `position-filter:NsAdImpl` | `NsAdImpl` | `checkAdAvailable(String position, String source)` | **filter**：白名单放行，其余 false |
| `position-filter:<cfgImpl>` | DexKit: `NsAdConfigManagerApi` 实现类 | 同上 | 同上 |
| `purify-search-ai-float-button` | `FanqieSearchActivity` | 字段反查 `showFloatButton` 的 getter（73967 `q1()`） | false |
| `purify-search-ai-banner-entry` | `FanqieSearchActivity` | 字段反查 `entryInBanner`（`Y1()`） | false |
| `purify-search-ai-box-entry` | `FanqieSearchActivity` | 字段反查 `entryInSearchBox`（`Z1()`） | false |
| `hide-vip-entrance` | `NsVipImpl` | `canShowVipEntranceHere(VipEntrance)` | false |
| `hide-vip-entrance-in-ad` | `NsVipImpl` | `canShowVipEntranceInAd()` | false |
| `reader-fetch-intercept` | `ReaderAdManager` | `needInterceptFetchAd(String)` | **true** |
| `inspire-disable-ad-gift` | `NsAdImpl` | `disableAdGift()` | **true** |
| `inspire-disable-banner-dismiss-anim` | `NsAdImpl` | `disableBannerDismissAnimation()` | **true** |
| `experimental-splash-attribution`（默认关） | `pages.splash.AttributionManager` | `hasHitAttribution()` | false |
| `audio-info-flow-ad` | `NsAdImpl` | `enableRequestAudioInfoFlowAd()` | false |
| `audio-patch-ad` | `NsAdImpl` | `enableRequestAudioPatchAd()` | false |
| `series-banner-enable` | `SeriesBannerAdConfig` | `enableBanner()` | false |
| `series-banner-sdk-settings` | `SeriesBannerAdConfig` | `enableSdkSettings()` | false |
| `hongguo-banner-join-revert` | `HongguoBannerServiceImpl` | `enableShortSeriesAdJoinRevert()` | false（番茄侧 known-missing） |
| `short-series-ad-enable` | `ExperimentUtil` | 字段反查 `enableMultiSeriesFlowAd`；回退按名 `p` | false |
| `short-series-landscape-insert-ad` | `ExperimentUtil` | 字段反查 `landscapeInsertAdEnable`；回退按名 `q0` | false |
| `reader-short-series-banner-show` | `v93.d` | `r()`；74332 回退 `invoke(Object)` | void no-op |
| `series-guide-promotion-enable` | SeriesGuide 管理器（候选接口 `ym4.q0`/`bo4.q0`） | `f()Z`（回退唯一静态无参 boolean） | false |
| `splash-ad-activity-open` | `NsAdImpl` | `openOpeningScreenAdActivity(Context, PageRecorder)` | void no-op |
| `splash-ad-brand-view` | `OpeningScreenADActivity` | `showBrandAdView(View)` | void no-op |
| `splash-ad-imc-view` | `OpeningScreenADActivity` | `showImcSplashView(View)` | void no-op |
| `splash-ad-natural-view` | `OpeningScreenADActivity` | `showNaturalAdView(View)` | void no-op |
| `splash-brand-topview-strategy` | `ad.splash.BrandTopViewDisplayStrategy` | `c(AbsActivity)` | false |
| `splash-enable-series-feed-topview` | `NsAdImpl` | `enableSeriesFeedTopViewAd()` | false |
| `hongguo-main-feed-ad-hide` | `androidx.recyclerview.widget.RecyclerView` | `dispatchChildAttached(View)` | 原样 proceed + 副作用（GONE/height=0） |
| `hongguo-main-feed-ad-measure-zero:<cls>` | 运行时解析的广告 item 类 | `onMeasure(int,int)` | proceed 后反射 `setMeasuredDimension(w,0)` |
| `hongguo-bottom-tab-hide` | `widget.BottomTabBarLayout` | `b2(bt5.h)` | void no-op（id 命中 aqp/aqr 时才拦） |
| `vip:*`（21 条） | `PrivilegeManager` / `NsVipImpl` | 见 §4.5 | true / false |
| `reward:*`（约 8 条） | 见 §4.5 | 只读观测，不改返回值 | 原值 |
| `net:*`（6 条） | 见 §5 | 只读 | 原值 |
| `detect:*`（约 6 条） | 见 §6 | 包列表过滤 / exec 观测 | 过滤后的 List / 原值 |

### 4.3 「中插广告」是怎么被拦的（重点）

番茄/红果没有单一的“插入广告”API，中插走的是**三层**：

**第一层：广告位可用性总闸（位置过滤）** —— `AdHooks.kt:249-315`

```kotlin
private fun installPositionFilter() {
    installPositionFilterOn("com.dragon.read.component.biz.impl.NsAdImpl")
    val impls = resolver.findClassImplementingInterface(
        interfaceName = "com.dragon.read.ad.manager.NsAdConfigManagerApi", methodName = "checkAdAvailable")
    for (cls in impls) { if (cls.name != nsAd) installPositionFilterOn(cls.name) }
}

private fun installPositionFilterOn(className: String) {
    hooks.installBooleanFilter(
        id = "position-filter:$className",
        method = resolver.findMethod(className, "checkAdAvailable", "String", "String"),
        deoptimize = true,
        shouldBlock = { args ->
            val position = (args.getOrNull(0) as? String).orEmpty()
            if (position in PRESERVED_POSITIONS) false else true      // 白名单放行，其余（含未知新位）全拦
        })
}
```
中插相关位置常量（`AdHooks.kt:776-818` 的 `BLOCKED_POSITIONS`）：
```kotlin
"short_series_ad",                  // 短剧信息流广告（t83.l / BannerDependImpl.canRequestSeriesBanner）
"landscape_short_series_ad",        // 横屏短剧插入广告（w73.k、h83.a）
"landscape_short_series_pause_ad",  // 横屏短剧暂停广告（= 切集/暂停时的中插）
"series_pause_ad",                  // 竖屏短剧暂停位
"short_series_banner",
"story_ad",                         // 故事/短篇插页（StoryAdController.tryTriggerStoryAdInsert）
"processed_ad",                     // 短视频进度条插入（a93.p，埋点 pos=progress_ad）
…
```
`checkAdAvailable` 被作者考证为**唯一汇聚点**（`AdHooks.kt:273-286`）：AB 表方法 `b(String)` 只被它调；无 source 包装 `c(String)` 只是转调；其余 44 个调用点全部直打在这里。因此**这条 hook 生效 = 任何位置都拿不到广告**，包括宿主将来新增的位置（`recommend_video` 就是这样事后补登记的）。

**第二层：中插开关 getter 强制 false** —— `AdHooks.kt:557-578`
```kotlin
hooks.replaceBooleanFalse(                    // 连续看剧 / 系列连播的信息流插播总开关
    id = "short-series-ad-enable",
    method = resolver.findNoArgBooleanGetterReadingField(
        "com.dragon.read.reader.ad.experiment.ExperimentUtil", "enableMultiSeriesFlowAd")
        ?: resolver.findMethod("com.dragon.read.reader.ad.experiment.ExperimentUtil", "p"),
    deoptimize = true)
hooks.replaceBooleanFalse(                    // 横屏短剧插入广告开关
    id = "short-series-landscape-insert-ad",
    method = resolver.findNoArgBooleanGetterReadingField(
        "com.dragon.read.reader.ad.experiment.ExperimentUtil", "landscapeInsertAdEnable")
        ?: resolver.findMethod("com.dragon.read.reader.ad.experiment.ExperimentUtil", "q0"),
    deoptimize = true)
```
注释明确写出了漂移史（`AdHooks.kt:547-556`）：原硬编码 `p()`/`q0()`，73732 的 `q0()Z` 在 73917 改名 `s0()Z`，原 `q0` 变成返回 `long` 的另一个配置。回退路径是安全的：`replaceBooleanFalse` 会检查 `returnType != boolean` 并跳过（`HookManager.kt:159-164`），所以 `q0` 变成 long 时只会 skip 不会挂错。

**第三层：切集/暂停时的短剧暂停广告** —— `AdHooks.kt:218-232`
```kotlin
hooks.replaceBooleanFalse(id = "series-pause-enable", method = resolver.findMethod(pause, "enablePauseAd"), deoptimize = true)
hooks.replaceBooleanFalse(id = "series-pause-show",
    method = resolver.findMethodIgnoringParams(pause, "canShowPauseAd", returnTypeName = "boolean"), deoptimize = true)
```
`canShowPauseAd` 的参数是混淆接口（`ti4.h` / `so4.h` / `vq4.i` 随版本与宿主不同），所以只按名 + 返回类型定位。

**第四层（红果侧补充）：短剧 banner / 红果 banner 服务**
`AdHooks.kt:521-546` → `SeriesBannerAdConfig.enableBanner()`、`enableSdkSettings()`、`HongguoBannerServiceImpl.enableShortSeriesAdJoinRevert()` 全 false。

### 4.4 关于“配置对象（SettingsModel / SDK 配置）字段”

**必须澄清**：本参考仓库**没有** `SettingsModel` 类，也**没有** `shortVideoAdEnable` 之类字段（全仓库检索无命中）。它不使用“改配置对象字段”的思路，而是**改读取该字段的 getter 返回值**（因为模板字段多为 `public final`，改不了 —— 见 `AdHooks.kt:322-323` 的说明）。

代码中真实出现的“配置字段名”只有 5 个，全部作为 DexKit **反查键**：

| 字段名（业务名，跨版本稳定） | 所属配置（注释记录） | 反查目标类 | 语义 |
|---|---|---|---|
| `enableMultiSeriesFlowAd` | `SeriesAdConfig` | `ExperimentUtil` | 系列连播信息流插播广告总开关（“连续看剧”中插） |
| `landscapeInsertAdEnable` | `ShortSeriesLandscapeInsertAdConfig` | `ExperimentUtil` | 横屏短剧插入广告开关 |
| `showFloatButton` | ssconfig 模板 | `FanqieSearchActivity` | 搜索页 AI 悬浮球 |
| `entryInBanner` | ssconfig 模板 | `FanqieSearchActivity` | banner 内 AI 入口 |
| `entryInSearchBox` | ssconfig 模板 | `FanqieSearchActivity` | 搜索框内 AI 入口 |

其它“配置类”只在注释里作为证据链出现：`SeriesBannerAdConfig`（被直接 hook）、`SeriesLaunchGuideConfig.enable`（→ `manager.f()`，`AdHooks.kt:617`）、`ShortSeriesLandscapeInsertAdConfig`。

### 4.5 广告位白/黑名单（字符串常量）

阻塞名单 `BLOCKED_POSITIONS`（22 个，`AdHooks.kt:776-818`）：
```
splash_ad, page_front_ad, page_middle_ad, page_end_ad, reader_banner, reader_text_link_ad,
reader_disconnected_ad, reader_ad_for_sati, video_reader_ad, series_pause_ad,
comment_list_ad, series_comment_ad, story_ad, creator_ad, processed_ad,
landscape_short_series_ad, landscape_short_series_pause_ad,
short_series_ad, short_series_banner, audio_info_flow_ad, audio_patch_ad, recommend_video
```
保留（用户主动激励/金币）名单 `PRESERVED_POSITIONS`（24 个，`AdHooks.kt:835-870`）：
```
reader_gold_coin_popup, video_tts_ad, video_voice_ad, video_reward_gift_ad, video_reader_end_urge_update,
gold_coin_reward_box_other, gold_coin_reward_box_welfare, gold_coin_reward_dialog_ad_audio_page,
gold_coin_reward_dialog_ad_general, gold_coin_reward_dialog_ad_open_treasure,
video_gold_coin_reward_dialog_audio_page, video_gold_coin_reward_dialog_general,
video_gold_coin_reward_dialog_open_treasure, listen_coin, video_coin_ad,
video_chapter_front, video_chapter_middle, video_book_download, video_comic_book_download,
video_reader_ad_free_dialog, video_reader_auto_page_turn, video_reader_offline_reading,
video_reading_latest_chapter, video_short_story
```
注意语义反转：`BLOCKED_POSITIONS` 现在**只用于日志分类**（`kind=passive` vs `kind=unnamed`），真正的判据是 `position in PRESERVED_POSITIONS`（`AdHooks.kt:289-312`）—— 即“默认全拦，白名单放行”，宿主新增位自动被拦。
历史教训也写在注释里（`AdHooks.kt:763-767`）：`topview_main`/`topview_reader` 曾列在黑名单，但**任何版本字符串池里都不存在**，永远匹配不到 → 改用结构化 hook（两个 `checkCanShowTopView*`）后删除。

### 4.6 会员放行（VipHooks）

`VipHooks.kt:48-153`，21 条，全部 `replaceBooleanTrue/False + deoptimize=true`：
- `PrivilegeManager`：`isVip()`（**native 方法**，LSPlant 可直接挂 ArtMethod）、`isAnyVip()`、`b(<VipCommonSubType>)`、`hasReadPaidBookPrivilege / hasTtsPrivilege / hasTtsNaturePrivilege / hasTtsConsumptionPrivilege / hasAutoPagePrivilege / hasOfflineReadingPrivilege / hasVipShortSeriesPrivilege / hasInspireBookPrivilege`、`hasBookDownloadPrivilege(String) / hasLocalOfflineReadPrivilege(String) / gotLocalOfflineReadPrivilege(String)`
- `NsVipImpl`：`isNormalUser()`→false、`isVip(int)`→true、`canReadPaidBook / canReadPaidBookEnhance / canListenPaidBook`→true、`isBuyPaidBook(String)`→true
- 边界声明（`VipHooks.kt:20-27`）：VIP 章节正文仍由服务端下发，客户端只改本地判定。

### 4.7 红果 View 级净化（HongguoViewHooks）

- `RecyclerView#dispatchChildAttached(View)`：红果推荐流广告 item 判定 = `rv.id == id("hap")` 且 child 子树含 `id("fzp")` → `visibility=GONE` + `lp.height=0`（`HongguoViewHooks.kt:79-124`）
- `onMeasure` 兜底：自定义 LayoutManager 会无视 GONE/lp.height → 首次命中广告 item 类时给它的 `onMeasure(int,int)` 挂后置 hook，反射 `setMeasuredDimension(w, 0)`（`HongguoViewHooks.kt:145-213`）
- `BottomTabBarLayout#b2(bt5.h)`：按 tab view id（`aqp` 福利 / `aqr` 商城）拦 addView（不 proceed）（`HongguoViewHooks.kt:221-240`）
- 混淆资源 id 用 `Resources.getIdentifier` 运行时解析 + 进程级缓存 + 一次性失败标记（`HongguoViewHooks.kt:247-284`），解析失败则 hook 保持直通

### 4.8 激励链只读观测（RewardHooks）

`RewardHooks.kt:14-31` 注释给出五跳链，只观测不改值：
```
1 IRewardCompleteListener.onRewardComplete(int, RewardCompleteParams)
2 NovelRewardAdDependImpl#getReward(String, JSONObject, ls1.e)
3 NsCommonDependImpl#getReward → ITaskService#getReward
4 TaskServiceImpl#getReward → com.dragon.read.polaris.audio.p#c
5 ILuckyCatService#getReward(String, JSONObject, n12.h)  (实现 s72.b；回调 n12.h.onSuccess/onFailed)
```
输出 `cache/fanqiehook.reward.jsonl`。设计理由（`RewardHooks.kt:26-28`）：发奖是服务端判断题，客户端提前触发只会拿拒绝码 —— 这就是 v0.7.0「激励秒领」失败的原因（CHANGELOG:218-225）。

---

## 5. AdNetworkAudit —— 网络层审计（只读）

`AdNetworkAudit.kt` 全文要点：
- 开关：`Flags.enabled("n4.netAudit")`，默认 **true**（`Flags.kt:49-50`）
- 三个挂钩点（`AdNetworkAudit.kt:48-81`）：
```kotlin
val m = pick("m44.a", "intercept")                       // 签名头拦截器，每个签名请求都过
for ((id,name) in listOf("net:ttnet-get" to "doGet", "net:ttnet-post" to "doPost", "net:ttnet-postbody" to "postBody"))
    pick("com.bytedance.ttnet.INetworkApi", name)
for ((id,name) in listOf("net:kmp-get" to "get", "net:kmp-post" to "post"))
    pick("com.dragon.read.kmp.network.INetworkApi", name)
```
- 过滤（`AdNetworkAudit.kt:84-100,144-155`）：
  - `HOSTS = ["zijieapi","snssdk","fqnovel","fanqiesdk","ulpay"]`
  - `INTERESTING = ["ad/","incentive","task/done","tasks/","reward","coin","vip/info","privilege","read_card","query_user_right","growth_task"]`
  - `QUERY_KEYS = ["pos","position","ad_pos","task_key","taskKey","act_id","actID","task_module_id","reward_amount","aid","book_id","item_id","device_id"]`
- 只对每个 host+path 记前 3 次、之后每 20 次一条；每条最多落 3 次 jsonl
- 输出 `cache/fanqiehook.net.jsonl`，字段 `{t, host, path, query, src}`
- 同方法多重重载时拒绝猜测，把候选签名打进日志（`AdNetworkAudit.kt:125-138`）
- 定位说明（`AdNetworkAudit.kt:20-24` 记录的是 74532）：`m44.a` 是写 6 个 `X-*` 头的拦截器；74532 上 5 个 `INetworkApi` 入口已改名装不上，摘要里如实计为 lost（CHANGELOG:51-52）
- 存在意义（`AdNetworkAudit.kt:13-18`）：金币宝箱「看视频领 2317」走 H5/Lynx → bridge → 发奖接口，**不经过** `NovelRewardAdDependImpl#getReward`，同一 App 里至少两套激励入口 —— 只能在请求出口看 URL。

---

## 6. AntiDetectHooks —— 反检测

`AntiDetectHooks.kt`：

**能力边界先说清楚**（`AntiDetectHooks.kt:13-18`）：只做 Java 层降低可见性 + 记录，**不做** native 对抗（`/proc/self/maps` 扫描、ptrace 自检、seccomp 探测在 `libmetasec_ml.so` / `libmannorarmor.so` 里，LSPlant 挂 ArtMethod 对它无效）。

**手法 1：包枚举/单查过滤**（`AntiDetectHooks.kt:52-80`）
```kotlin
for (cls in listOf("android.app.ApplicationPackageManager", "android.app.ContextImpl")) {
    hookInstalledList(cls, "getInstalledPackages"); hookInstalledList(cls, "getInstalledApplications")
}
// hook 体：
val raw = chain.proceed(); val list = raw as? List<*> ?: return raw
val kept = list.filterNot { isSensitive(itemName(it)) }
if (kept.size != list.size) log.info("detect: hid ${list.size - kept.size} package(s) …")
kept
```
敏感词（`AntiDetectHooks.kt:33-36`）：
```
lsposed, xposed, edxposed, magisk, kernelsu, kernelsu-next, apatch, frida, riru, zygisk, dev.operit.fanqiehook
```
`itemName` 同时支持 `String` 与 `PackageInfo`（反射 `packageName` 字段）。

**手法 2：检测命令观察/可选拦截**（`AntiDetectHooks.kt:88-128`）
- hook `java.lang.Runtime#exec` 的所有重载
- `looksLikeDetection`：含 `/proc/` 或 `getprop` 直接算；否则需 “命令词（su/ps/magisk/frida/xposed/top/cat /mount/pm list/which）” 且命中 `SENSITIVE_HINTS`（`magisk, frida, xposed, lsposed, riru, zygisk, supersu, busybox, /data/adb, /data/local/tmp, maps, cmdline, tracerpid`）
- 命中时记“命令行 + 调用栈前 6 帧”（`callerFrames()` 会过滤掉自己与 Xposed 帧）
- `n9.blockExec=1` 时把命令替换为 `arrayOf("echo","ok")`，保持 `Process` 契约不破
- 实测抓到宿主启动期 `getprop ro.build.version.emui / magic / ro.soc.model` 探测链（CHANGELOG:45-48）

**不做的事**（`AntiDetectHooks.kt:20-24`）：不改宿主签名（`appSigningMD5` 天然干净）、不动自校验证书常量 `aea615ab910015038f73c47e45d21466`、不干扰 `com.bytedance.bdturing.*` 风控 SDK。

---

## 7. 版本适配机制（“新版本自动兼容”的实现）

### 7.1 版本号只做“审计记录”，不作为门控

`FanqieModule.kt:299-306`
```kotlin
// [SUPPORTED_VERSION_CODES] is an **audit record, not a gate**
// Adding an entry here is a documentation act ("these targets were verified"), never a
// prerequisite for the module to work on a new host release.
```
`onPackageReady` 里只有三档日志（`FanqieModule.kt:109-129`）：在审计集 → INFO；读不到 → WARN 但继续；不在审计集 → `unverified host version` WARN 后**照样 best-effort 安装**。
设计动机（`FanqieModule.kt:40-44`）：旧版 fail-closed（未知版本一条 hook 都不装）会让每次宿主更新都表现为“模块坏了”，代价是全部失效；现在改为逐条退化。

### 7.2 逐条 try/catch + 摘要不撒谎

`HookManager`：
- `skipped` / `knownMissing` / `unexpectedSkips` / `hitCounts` 四本账（`HookManager.kt:46-82`）
- `summary()`（`HookManager.kt:90-99`）：
```
hooks installed=N skipped=M losT=[...] known-missing=[...]
```
- `knownMissingOnMiss` 参数把“番茄上本来就没有的红果类”排除在 lost 之外（`HookManager.kt:48-54,108-117`），避免噪音稀释真实回归
- `reportLoss()` 把 DexKit 找不到实现类、候选接口全落空这类**静默降级**也计入摘要（`HookManager.kt:70-75`，v0.9.3 修的）

### 7.3 版本号读取：自解析 AXML（`ApkVersion`）

三级策略（`FanqieModule.kt:233-287`）：
1. `ApkVersion.readVersionCode(sourceDir)` —— 直接解析 APK 内二进制 `AndroidManifest.xml`（ZIP + AXML chunk，`RES_XML_TYPE/RES_STRING_POOL_TYPE/RES_XML_START_ELEMENT_TYPE`，UTF-8/UTF-16 字符串池）
2. `PackageManager.getPackageArchiveInfo(path, 0)` 反射
3. `ActivityThread.currentApplication().packageManager.getPackageInfo()`
4. 全失败 → 返回 `-1` 继续 best-effort

为什么必须自己解析（`ApkVersion.kt:8-18`，OnePlus 9R / A14 / LSPosed 2.2.0 实测）：
- `getPackageArchiveInfo` → `NullPointerException: null receiver`
- `ActivityThread.currentApplication()` → `IllegalStateException: currentApplication returned null`（`onPackageReady` 阶段 Application 还不存在）
两者都把 versionCode 塌成 `-1`，等于版本门在真机上失效。

### 7.4 `deoptimize = true` —— “偶发漏一条广告”的根因

`AdHooks.kt:273-286` + CHANGELOG 0.8.8 / 0.9.3：
> `checkAdAvailable` 是主进程所有广告位可用性的**唯一汇聚点**…而 ART 会把这种高频小方法内联进调用方，内联出去的副本不经过 hook —— 表现正是“大部分时候拦住了、偶尔漏一条，日志里连一行记录都没有”。

v0.8.8 只修了这一条，v0.9.3 把其余 20 条（TopView、VIP 入口、开屏三个 view、短剧横屏插入、搜索页 AI 三入口等）全部补上 `deoptimize = true`。

### 7.5 抗漂移的 5 种具体手法

| 漂移类型 | 手法 | 代码位置 | 实证 |
|---|---|---|---|
| 混淆 getter 改名 | 按“读取的字段名”反查 | `ClassResolver.kt:249-325` | `q0→s0→u0→q()/y0()` |
| 实现类改名 | DexKit 按接口反查 | `ClassResolver.kt:461-486` | `fe3.a→lf3.a→eg3.a→ii3.a`；`mb3.f→pb3.f→nd3.f` |
| 参数类型混淆 | 名字 + 返回类型，忽略参数 | `ClassResolver.kt:176-225` | `canShowPauseAd(so4.h→vq4.i)` |
| 接口整个换包 | 候选接口表 + 稳定类型签名 | `AdHooks.kt:632-648` | `ym4.q0→bo4.q0`（`h(SeriesGuideFloatingView)`） |
| 方法被 R8 变 lambda | 回退到 `invoke(Object)` 同名语义点 | `AdHooks.kt:592-610` | 74132 `v93.d#r()` → 74332 `invoke` |

统一纪律：**多命中不猜**（返回 null + WARN 列出全部候选），宁可少拦一条也不挂错开关（`ClassResolver.kt:246-247,299-316`）。

### 7.6 真机自证工具

| 机制 | 开关/路径 | 用途 |
|---|---|---|
| `install summary` 一行 | 自动 | `installed/skipped/lost/known-missing` |
| 命中审计 | 建空文件 `<dataDir>/cache/fanqiehook.audit` | 每条 hook 被真实调用时写 `hook hit[n]: id`（前 3 次 + 之后每 200 次）`HookManager.kt:231-237` |
| 运行期开关 | `<dataDir>/cache/fanqiehook.flags`，`key=0|1` | `n8.rewardTrace/n4.netAudit/n9.hidePackages/n9.logExec` 默认 true；`n9.blockExec` 默认 false（`Flags.kt:45-57`） |
| 三通道日志 | `XposedModule.log` + `Log.println` + `<dataDir>/cache/fanqiehook.log` | 有些 LSPosed 分支不刷模块日志、有些设备关了 logcat（`ModuleLog.kt:20-29`）；文件 256 KB 滚动、保留最近 192 KB（`ModuleLog.kt:105-113`） |
| 模块自报版本 | 读自身 `META-INF/xposed/module.prop` | `module build: version=v0.9.3 (versionCode=36) apk=…`（`ModuleMeta.kt:21-42`） |

---

## 8. 工程配置

### 8.1 Gradle

`build.gradle.kts`（根）
```kotlin
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
}
```
`app/build.gradle.kts` 关键项：

| 项 | 值 | 行 |
|---|---|---|
| namespace / applicationId | `dev.operit.fanqiehook` | 7, 13 |
| compileSdk | **35**（与宿主一致，反射 API 35 成员保持编译干净） | 10 |
| minSdk / targetSdk | **26** / 35 | 14-15 |
| versionCode / versionName | 36 / `0.9.3`（真源是 module.prop） | 16-17 |
| abiFilters | 仅 `arm64-v8a`（宿主 arm64-only；DexKit 需在宿主进程加载 .so） | 23-25 |
| Java/Kotlin target | 17 / `jvmTarget="17"` | 58-62 |
| 依赖 | `compileOnly("io.github.libxposed:api:102.0.0")`、`implementation("org.luckypray:dexkit:2.0.4")` | 77, 84 |
| packaging | `merges += "META-INF/xposed/*"`，排除 `*.kotlin_module`/AL2.0/LGPL2.1 | 64-73 |
| release | `isMinifyEnabled=true`、`isShrinkResources=true`、`proguard-android-optimize.txt + proguard-rules.pro` | 47-52 |
| 签名 | `signingConfigs.ci` 从环境变量 `KEYSTORE_PATH/PASSWORD/ALIAS/KEY_PASSWORD`；缺失时 release 回退 `debug` 签名 | 28-40, 53-54 |

`gradle.properties`：`org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8`、`android.useAndroidX=true`。
`settings.gradle.kts`：`google()` + `mavenCentral()`，`FAIL_ON_PROJECT_REPOS`，`rootProject.name="FanqieHook"`，含 `:app`。

### 8.2 ProGuard 保留规则（`app/proguard-rules.pro`）

- `-keep class dev.operit.fanqiehook.** { *; }`（**入口类按类名字符串被 `java_init.list` 引用，混淆即加载失败**）
- `-keep class io.github.libxposed.** { *; }` + `-keepclassmembers class * extends io.github.libxposed.api.XposedModule { … 五个生命周期方法 … }`
- `-keep class org.luckypray.dexkit.** { *; }` + `-keepclassmembers`（JNI 按类名+签名回调，不走 R8 映射表）
- `-keep class com.google.gson.** { *; }`（DexKit 依赖，按字段名反射）
- `-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable`

### 8.3 Release 打包与发布（CI）

`.github/workflows/sync-xposed-modules-repo.yml`：
- 触发：push 到 `main` 或 `workflow_dispatch(publish_release=true)`；**只由 main 触发**（CHANGELOG:9-17 的发布纪律）
- `sync` job：`rsync -a --delete` 同步源码到 `Xposed-Modules-Repo/dev.operit.fanqiehook` 并 push
- `check` job：对比上次 release notes 里的 commit SHA，只有 `app/ build.gradle.kts settings.gradle.kts gradle.properties gradle gradlew*` 变更才构建
- `release` job：JDK 17 → 用 `KEYSTORE_BASE64` 还原固定签名 keystore（导出 `KEYSTORE_PATH`）→ `./gradlew :app:assembleRelease --no-daemon` → 从 `module.prop` 读 `versionCode`/`version` 生成 tag → 从 `CHANGELOG.md` 按 `## x.x.x` 取更新说明 → 先发自家仓库 `v<version>`，再发模块仓库 `<versionCode>-<version>`（已存在则删了重建，保证模块中心指向最新）
- 模块体积 0.47 MB（README:27），自身代码约 15 KB，其余是 Kotlin stdlib + DexKit

---

## 9. 关键工程经验（可直接复用）

1. **不要用版本号做硬门控**：改成“逐条自解析 + 逐条自跳过 + 一行摘要”，宿主升级只损失个别条目。
2. **混淆名不要硬编码**：优先按“它读取的稳定字段名”或“它实现的稳定接口”反查；多命中一律拒绝。
3. **`deoptimize` 是必需品**：高频小布尔方法会被 ART 内联，内联副本绕过 hook → “偶发漏拦、日志安静”。
4. **no-op 型 hook 必须校验 void**：不 proceed 返回 null 会被框架当返回值塞回宿主 → NPE/CCE（`HookManager.kt:178-195`）。
5. **桥接/摘要必须可证伪**：静默降级（DexKit 找不到实现类）必须计入 lost，否则 `skipped=0` 是假话。
6. **诊断通道要多路冗余**：框架日志、logcat、宿主 cache 文件三写；再加一个“命中审计”标记文件，用来区分“宿主拿到 false 还是播了” vs “这条链路没走这个闸门”。
7. **默认全拦 + 白名单放行**，比维护黑名单更能覆盖宿主新增广告位（红果 73932 新增 23 个激励类，零改动自动拦）。
8. **不改签名、不做 native 对抗**：收益为零，风险全在账号。
```

---

### 补充说明（不在摘要里但值得注意）

- 仓库里 `artifacts/verified-74132/` 是一次真机验证的留档（`ORIGINAL_FanqieModule.kt` / `MODIFIED_FanqieModule.kt` / `DIFF_FanqieModule.patch` / `ROLLBACK.sh` / `VERIFICATION.txt`），**不在 `src` 编译路径内**，内容是把 74132 登记进审计集。
- `docs/2026-11-26-fanqie-protocol-algorithms.md`（3.6 KB）与本模块 hook 无直接关系（协议/算法笔记），未纳入本次结论。
- 与你的提问前提不符的两点已在文档 §4.4 明确标注：**无 `SettingsModel`**、**无 `shortVideoAdEnable`**；本项目策略是“改读取字段的 getter 返回值”，而不是“改配置对象字段”。