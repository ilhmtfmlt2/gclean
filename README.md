# 净果 Gclean

红果短剧 / 红果漫剧的中插广告拦截模块，基于 LSPosed（libxposed API 102）。

拦截非用户主动触发的广告：切集插播、暂停位广告、悬浮红包、金币挂件。
不处理用户主动点击的激励视频与金币入口。

## 功能

- 中插广告 / 暂停位广告拦截
- 界面净化：红包、金币挂件、悬浮球、增长条
- 底部导航精简、强制高刷
- 红果短剧 / 漫剧分应用配置
- 隐藏桌面图标

## 安全说明

- 不联网，不收集、上传任何数据
- 不修改服务端数据，不破解会员与付费功能
- 仅在本地改写广告配置的判定结果
- 源码完全开源，可自行审计

## 安装

要求：Android 10+、Root、LSPosed 2.x 或 Vector（libxposed API 102）。

1. 从 [Releases](https://github.com/ilhmtfmlt2/gclean/releases) 下载 APK 并安装
2. 在 LSPosed 中启用本模块，作用域勾选红果短剧
3. 强行停止红果后重新打开

设置页在桌面「净果」图标中。修改设置后需强停红果一次。

## 兼容性

| 项目 | 支持 |
|---|---|
| 系统 | Android 10+ |
| 框架 | LSPosed 2.x / Vector（libxposed API 102） |
| 红果短剧 | 7.2.5.32、7.4.7.32 |
| 红果漫剧 | 同基线，未单独验证 |

## 致谢

悬浮件净化与底部导航的实现参考 [clear-tomato](https://github.com/wuqiao309/clear-tomato)（GPL-3.0），
另参考 Peeler、FanqieHook、zen、Rain、MyTomato、ReadGuo 等项目。

## 免责声明

本项目仅供学习研究，使用产生的后果自负。与字节跳动、红果官方无关。

MIT License
