# 净果 Gclean

红果短剧 / 红果漫剧的中插广告拦截模块（LSPosed · libxposed API 102）。

拦的是「你没点它、它自己插进来」的广告：切集插播、暂停广告位、悬浮红包、金币挂件。
你主动点的激励视频和金币入口一律不碰。

## 功能

- 中插广告 / 暂停位广告拦截
- 界面净化：红包、金币挂件、悬浮球、增长条
- 底部导航精简、强制高刷
- 红果短剧 / 漫剧分应用配置
- 隐藏桌面图标

## 安装

需要 Android 10+、Root、LSPosed 2.x 或 Vector（libxposed API 102）。

1. 从 [Releases](../../releases) 下载 APK 安装
2. 在 LSPosed 里启用「净果」，作用域勾选红果
3. 强停红果后打开

设置页在桌面「净果」图标里。改完设置强停红果一次才生效。

## 致谢

悬浮件净化与底部导航的处理方式照抄 [clear-tomato](https://github.com/wuqiao309/clear-tomato)（GPL-3.0），
也参考了 Peeler、FanqieHook、zen、Rain、MyTomato、ReadGuo 等项目。

---

个人学习研究用途，使用后果自负。MIT License。
