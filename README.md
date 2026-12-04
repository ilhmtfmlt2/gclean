# 净果 Gclean

红果短剧（`com.phoenix.read`）的 **中插广告拦截** LSPosed 模块，
基于 libxposed **API 102**，Java 实现，无 native 库、无第三方依赖、不联网。

红果漫剧（`com.kylin.read`）已初测：注入、配置改写、DEX 反查都正常（`purify=3`、`hits=12`），
但播放链路里广告是否真被拦没有逐一观察。

- **作者**：HarrySuta
- **GitHub**：<https://github.com/ilhmtfmlt2> · 源码 <https://github.com/ilhmtfmlt2/gclean>
- **版本**：v1.0.0

> 定位：个人学习与技术研究。只改本地广告判定结果，不碰服务端数据，
> 不伪造会员权益，不处理用户主动点击的激励视频 / 金币 / 看广告解锁入口。

## 做了什么

| 广告形态 | 广告位标识 | 处理 |
|---|---|---|
| 竖屏中插（切下一集时插入） | `short_series_ad` | 拦截 |
| 横屏中插 | `landscape_short_series_ad` | 拦截 |
| 横屏插入（暂停/切集形态） | `landscape_short_series_pause_ad` | 拦截 |
| 竖屏暂停位 | `series_pause_ad` | 拦截 |
| 连续看剧插入广告开关 | 字段 `enableMultiSeriesFlowAd` | 置 false |
| 激励视频 / 金币 / 免广告解锁 | `video_reward_gift_ad` 等 | **不动** |

实现分三层，任一层单独生效即可拦住中插：

1. **配置层**：hook `com.google.gson.Gson#fromJson` 系列重载，在宿主把服务端 JSON 反序列化成配置对象后，
   按**字段名**把中插开关改成关闭、把「广告位是否可用」表里对应位置改成 disabled。
2. **位置层**：hook `checkAdAvailable(position, source)`，对上述位置直接返回 `false`。
   目标类是稳定门面 `NsAdImpl` + 通过解析 APK 的 dex 反查出来的混淆实现类（如 7.2.x 的 `ri2.a`、7.4.x 的 `eg3.a`）。
3. **高刷**：hook `Window#setAttributes`，把宿主主动钉死的 `preferredDisplayModeId` 清成“不指定”，
   让系统按屏幕峰值刷新率跑（红果阅读器会按 AB 配置挑最低那一档）。

模块自带设置页（桌面图标「净果」），三个开关即时生效，不用重启红果：

| 开关 | 默认 | 作用 |
|---|---|---|
| 中插广告 | 开 | 竖屏 / 横屏 / 连播插入，以及 3 个配置字段的改写 |
| 暂停位广告 | 开 | 暂停时压在画面上的广告 |
| 强制高刷 | 开 | 是否解除宿主对刷新率的锁定 |
| 界面净化 | 开 | 红包、金币挂件、继续看悬浮球、冷启动增长条 |
| 底部导航 | 全显示 | 首页 / 剧场 / 商城 / 福利 / 我的，逐个控制显隐 |
| 隐藏桌面图标 | 关 | 隐藏后从 LSPosed/Vector 的模块列表仍可打开 |

设置页还会显示红果、漫剧当前安装的版本号，方便判断适配情况。

**红果短剧和红果漫剧是两个 App，配置可以分开。** 设置页顶部「配置范围」里打开「分应用配置」后，
可以在 `共用 / 红果短剧 / 红果漫剧` 之间切换，分别调整；关掉则两个 App 共用同一套。
键名格式 `<scope>.<key>`，注入侧按当前进程包名读对应那组，找不到回落到 `shared` 再回落到旧的无前缀键。

界面净化照抄 clear-tomato 的做法：不拦 View 创建，而是关「要不要显示」的开关，
或让挂载方法返回 null；类名按参数表匹配，宿主升级改名也能兜住。

## 目录

```
Gclean/
├─ module/                     模块工程（Gradle + AGP）
│  ├─ app/src/main/java/dev/gclean/module/
│  │  ├─ GcleanModule.java     入口：作用域/进程门控 + 安装编排
│  │  ├─ Const.java            包名、广告位、字段名
│  │  ├─ GLog.java             框架日志 + logcat 双写
│  │  ├─ dex/DexIndex.java     极简 DEX 解析：反查接口实现类
│  │  └─ hooks/
│  │     ├─ AdConfigHook.java      Gson 重载 hook
│  │     ├─ AdConfigRewriter.java  按字段名改写对象图
│  │     └─ AdGateHook.java        checkAdAvailable 拦截
│  └─ app/src/main/resources/META-INF/xposed/   API 102 模块声明
├─ apk/                        目标 APK（7.2.5.32）+ 解包出的 dex
├─ refs/src/                   7 个开源参考项目源码
├─ refs/apk/                   2 个闭源参考模块 APK（zen / Rain）
├─ refs/decoded/               jadx 反编译产物（目标 App + zen + Rain）
├─ docs/                       调研报告、设计文档、工具链说明
└─ tools/                      apktool / jadx / dex 扫描与离线验证脚本
```

## 构建

环境：JDK 17+、Android SDK（platform 36 + build-tools 35）、Gradle 9.7.1（wrapper 已随仓库提供）。

```bat
cd module
gradlew.bat assembleRelease
```

产物：`module/app/build/outputs/apk/release/app-release.apk`（约 17 KB，已签名）。

签名密钥在 `module/keystore/gclean.jks`，口令写在 `module/gradle.properties`（仅本地开发用）。

## 安装（给别人用也是这一套）

前提三条，缺一条装了也没效果：

| 条件 | 说明 |
|---|---|
| Root + LSPosed **2.x** 或 **Vector** | 必须支持 libxposed API 102；LSPosed 1.9.x 不认这套声明，模块列表里可能都不显示 |
| Android **10** 及以上 | 现代 API 的 `onPackageReady` 是 API 29 起才有，所以 `minSdk = 29` |
| 红果 `com.phoenix.read`（可选漫剧 `com.kylin.read`） | 海外版 `com.phoenix.read.oversea.gp` 未适配 |

1. 安装 `app-release.apk`（自签名，若装过别人的改包版需先卸载）。
2. 在 LSPosed/Vector 里启用「净果」，作用域勾选红果。
3. 强行停止红果后重开。
4. 桌面会出现「净果」图标，点进去是这个模块的说明页。

没有管理器 UI（或想脚本化）时可用 Vector CLI：

```bat
adb shell su -c '/data/adb/lspd/cli modules enable dev.gclean.module'
adb shell su -c '/data/adb/lspd/cli scope add dev.gclean.module com.phoenix.read/0'
```

## 验证

```bat
adb logcat -c
adb logcat -s Gclean
```

2026-12-04 真机实测（小米 2206122SC / Android 12 / KernelSU / **Vector 2.2** / 宿主 **7.4.7.32**）：

```
gclean-1.0.0 loaded in com.phoenix.read, framework=Vector 2.2, api=102
install summary: config=3 gate=1 refresh=1
配置改写: ...ShortSeriesAdConfig.shortVideoAdEnable -> false
配置改写: ...ShortSeriesLandscapeInsertAdConfig.landscapeInsertAdEnable -> false
配置改写: ...SeriesAdConfig.enableMultiSeriesFlowAd -> false
配置改写: AdConfigModel.adAvailableConfig 关闭 4 个广告位
位置层: 反查到实现类 [eg3.a]，安装 1 条 hook
拦截广告位: landscape_short_series_ad (via eg3.a)
```

`config=0` 说明宿主换了 JSON 解析方式（不是 Gson）；`gate-discovered=0` 说明 dex 反查没命中
（接口改名或被加固），此时日志会给出具体原因。

## 已知边界

- 只处理「非用户主动触发」的短剧广告位；开屏、推荐流、评论区、创作者广告不在范围内。
- 已核对 **7.2.5.32**（静态取证）与 **7.4.7.32**（真机跑通）两个版本；混淆实现类从 `ri2.a` 漂到 `eg3.a`，
  靠 DEX 反查自动跟上，无需改代码。
- 竖屏中插 `short_series_ad` 与暂停位 `series_pause_ad` 已被同一张配置表关闭，
  但本次真机只观察到横屏播放器那条链路在询问。
- **没有做「红果侧边栏入口」**：7.4.7.x 的抽屉是 Compose 渲染（`ComposeView`），
  没有 adapter 可注入，数据走 KMP 状态流；7.2.x 的注入点在 7.4.7.x 已废弃（探针实测零调用）。
  改为模块自带的独立说明页。
- 宿主若把 Gson 换成别的解析器、或对 `checkAdAvailable` 做内联优化，拦截可能失效；
  代码对两处都做了兜底与降级。
- 不适用于海外版、改包版；不提供免 Root 方案。
