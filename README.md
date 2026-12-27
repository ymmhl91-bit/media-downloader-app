# Media Downloader App（fork 二开版）

本仓库是 **[Zaienscookie/media-downloader-app](https://github.com/Zaienscookie/media-downloader-app)** 的 fork 二次开发维护版本，由 `ymmhl91-bit` 维护。

- 本项目地址：<https://github.com/ymmhl91-bit/media-downloader-app>
- 默认开发/构建分支：`fork-dev`（GitHub Actions 自动打包 debug APK）

## 上游署名与来源说明

- **原作者**：Zaienscookie
- **上游原仓库**：<https://github.com/Zaienscookie/media-downloader-app>
- **开源许可证**：MIT License（沿用原项目许可证，详见仓库根目录 `LICENSE` 文件，原始许可证文本保留未改）
- 原项目的核心解析、HLS 下载与原生 UI 基础代码均来自上游；本 fork 在其基础上做增量改进。

## 本 fork 相对上游的改动

- **底部导航栏三页**：「下载」（链接输入、解析/下载按钮与进度卡片）、「已下载」（列出当前下载目录中的图片、GIF、视频等媒体文件，支持查看文件名/大小/时间并点击打开）、「设置」（剪切板、下载目录、网络代理、关于），底部导航在三个页面均常驻。
- **解析与下载分离**：主界面拆分为「解析链接」和「下载」两个按钮，先解析预览再决定下载；去掉启动时自动弹出的「关于」对话框。
- **自动检测剪切板**：设置中可开启「自动检测剪切板并解析」，开启后打开或切回应用时自动解析剪切板链接（只解析，不自动下载；同一内容不重复自动解析）。
- **自定义下载目录**：支持通过系统目录选择器（SAF）选择保存目录并持久化授权，默认保存到系统「下载」(Download) 目录，写入失败自动回退默认目录。
- **Twitter/X 解析与预览优化**：识别 GIF 动图（`type: "gif"`）并展示对应角标与缩略图；解析接口多源回退（`api.fxtwitter.com` / `api.vxtwitter.com`）并增加网络重试；统一请求头避免连接复用引发的 `connection closed`。
- **固定签名**：`app/keystore.jks` 统一用于 debug/release 构建，后续版本可直接覆盖安装升级，不再出现签名冲突。

## 上游原项目简介

原生 Android 媒体批量下载器 —— 在手机上直接解析并下载 Twitter/X、Bluesky、图片/GIF 等平台的媒体，不经过任何服务器中转。

- 支持批量粘贴（换行 / 空格 / 逗号分隔，自动拆分连写链接并去重）
- Twitter / X：支持引用转推、多图、多视频，图片自动取高清（`name=large`）
- Bluesky：图片 / 视频全解析
- 图片 / GIF 直链下载；本地直连 + 自动读取手机系统代理（HTTP/SOCKS）

## 安装与构建

1. 在 [Actions](https://github.com/ymmhl91-bit/media-downloader-app/actions) 中下载最新一次成功构建的产物 `media-downloader-app-debug`，解压得到 APK。
2. 首次安装需允许「安装未知来源应用」；由于使用本仓库固定签名，后续更新可直接覆盖安装。
3. 要求 Android 5.0+（minSdk 21），Android 10+ 无需存储权限。

本地构建：

```bash
gradle assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

## 📁 项目结构

```
app/src/main/java/com/zaiens/mediadl/
├── MainActivity.java      # 主入口、底部导航、下载页（解析 + 下载）
├── DownloadedPage.java    # 已下载文件列表页
└── SettingsPage.java      # 设置页（剪切板、目录、代理、关于）
```

## 📄 License

MIT（沿用上游许可证）
