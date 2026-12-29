# Flutter + Kotlin 重写说明

当前目录已切换到 Flutter 主工程结构，原 Java Android 工程已备份到 `rewrite_backup/app-java`，不会在迁移过程中丢失。

## 技术分工

- Flutter/Dart：下载页、已下载页、设置页、状态管理和统一 UI。
- Kotlin：Android Host 和系统能力桥接，后续承载 MediaStore/SAF、系统分享、媒体播放及本地转码。
- 应用包名：`com.zaiens.mediadl`。

## 当前迁移阶段

已完成工程骨架、三页导航、链接解析列表、基础 HTTP 下载、设置持久化和 Kotlin MethodChannel。原 Java 版中的 Twitter/X、Bluesky 专用解析、HLS 下载、MediaStore 文件管理、媒体查看器和 MP4 转 GIF 需要继续逐项迁移，不能把当前骨架当作功能等价的最终版本。

本机没有 Flutter SDK，因此验证和 APK 构建由 GitHub Actions 执行。构建工作流会安装 Flutter stable，生成 Android Host，注入 Kotlin Activity，然后输出 `media-downloader-app-debug.apk`。
