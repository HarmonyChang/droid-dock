# READMAP — HarmonyDroid 开发记录与进度

本文件记录各阶段完成内容，供不同 Agent 了解进度。每个阶段或子任务完成后必须更新（规则见 `AGENTS.md` 第 8 节）。倒序追加到「开发日志」。

## 当前状态

- 当前阶段：**已发布 `v0.5.1`（Mac `0.5.1` Build `15` / Android `versionCode 14`，远端仓库已切换至 `HarmonyChang/harmony-droid`）：将 Android 伴生端桌面与应用内名称缩短为 `HarmonyDroid`，补充 macOS `Info.plist` 官方 `NSLocalNetworkUsageDescription` / `NSBonjourServices` 声明、显式绕过系统代理并新增「本地网络权限被拦截」提示与一键跳转系统设置入口；已安装运行 [HarmonyDroid.app](file:///Applications/HarmonyDroid.app)（PID `26458`，内嵌 APK SHA-256 `ecd173a36add39cbeae05d7c896f62dde6d55dd6191f0588431b538d7c6f6767` 与 `companion-apk-meta.json` 一致，临时构建 `.app` 已清理）；Android `./gradlew testDebugUnitTest assembleRelease` 与 macOS Debug `HarmonyDroidTests`（52/52）全部通过**
- 代码与产物：
  - `AndroidCompanion/`（[settings.gradle.kts](AndroidCompanion/settings.gradle.kts)、[app/build.gradle.kts](AndroidCompanion/app/build.gradle.kts)、[strings.xml](AndroidCompanion/app/src/main/res/values/strings.xml)、[file_paths.xml](AndroidCompanion/app/src/main/res/xml/file_paths.xml)、[ic_launcher.xml](AndroidCompanion/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml)、[ic_launcher_background.xml](AndroidCompanion/app/src/main/res/drawable/ic_launcher_background.xml)、[ic_launcher_foreground.xml](AndroidCompanion/app/src/main/res/drawable/ic_launcher_foreground.xml)、[ic_brand_logo.xml](AndroidCompanion/app/src/main/res/drawable/ic_brand_logo.xml)、[ic_qs_tile.xml](AndroidCompanion/app/src/main/res/drawable/ic_qs_tile.xml)、[CompanionUpdateManager.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/update/CompanionUpdateManager.kt)、[TrustStore.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/data/TrustStore.kt)、[PathSandbox.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/server/PathSandbox.kt)、[CompanionHttpServer.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/server/CompanionHttpServer.kt)、[AndroidStorageProvider.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/server/AndroidStorageProvider.kt)、[CompanionForegroundService.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/service/CompanionForegroundService.kt)、[CompanionTileService.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/service/CompanionTileService.kt)、[PairingClient.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/pairing/PairingClient.kt)、[QrScannerDialog.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/ui/QrScannerDialog.kt)、[BackgroundKeepalivePolicy.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/ui/BackgroundKeepalivePolicy.kt)、[MainActivity.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/ui/MainActivity.kt)、[CompanionServerTest.kt](AndroidCompanion/app/src/test/java/com/harmonydroid/companion/CompanionServerTest.kt)）：纯原生 Kotlin + Jetpack Compose 极简伴生端（`com.harmonydroid.companion`，应用名 `HarmonyDroid`，JDK `ServerSocket` 轻量 HTTP/1.1 + `NsdManager` `_harmonydroid._tcp.` + CameraX/ZXing 零 GMS 扫码 + 控制中心快捷磁贴 + `MediaStore`/`ContentResolver.loadThumbnail` 硬件出图 + 双通道唯一文件名防缓存自更新 + 极光安弧双端统一图标）。
  - [HarmonyDroid/Device/Companion/](HarmonyDroid/Device/Companion/CompanionProvider.swift) + [Info.plist](HarmonyDroid/Resources/Info.plist) + [FileProvider.swift](HarmonyDroid/Device/FileProvider.swift) + [DeviceSession.swift](HarmonyDroid/Device/DeviceSession.swift) + [ThumbnailPipeline.swift](HarmonyDroid/Services/ThumbnailPipeline.swift) + [AppState.swift](HarmonyDroid/App/AppState.swift) + [SidebarView.swift](HarmonyDroid/UI/SidebarView.swift) + [BrandLogoView.swift](HarmonyDroid/UI/BrandLogoView.swift) + [BrowserContentView.swift](HarmonyDroid/UI/BrowserContentView.swift) + [WirelessPairingSheetView.swift](HarmonyDroid/UI/WirelessPairingSheetView.swift) + [CompanionTests.swift](HarmonyDroid/Tests/CompanionTests.swift)：Mac 端接入 `CompanionFileProvider` / `CompanionDeviceBackend` / `CompanionPairingService`（支持局域网扫码带版本防缓存下发 APK 与绑定、内嵌新版 `PUT /v1/companion-update` 一键直推升级、绕过系统代理与本地网络权限受限引导），将并发无线缩略图槽位扩展至 `6` 路，并升级 `248 pt` 侧栏双行页眉与极光安弧应用图标。
  - [package-app.sh](scripts/package-app.sh)：自动嵌入 `HarmonyDroid-Companion.apk` 与 `companion-apk-meta.json` 到 `HarmonyDroid.app/Contents/Resources/` 并生成 [HarmonyDroid-0.5.1-arm64.dmg](dist/HarmonyDroid-0.5.1-arm64.dmg)（`5796751` 字节，SHA-256 `6278e0bafc79ebf3d3d928a65912ffdc180d8a9a3e429c1a1b929fb880a067c5`）、[HarmonyDroid-0.5.1-arm64.dmg.sha256](dist/HarmonyDroid-0.5.1-arm64.dmg.sha256)、[HarmonyDroid-Companion.apk](dist/HarmonyDroid-Companion.apk)（`3334618` 字节，SHA-256 `ecd173a36add39cbeae05d7c896f62dde6d55dd6191f0588431b538d7c6f6767`）及 [HarmonyDroid-Companion.apk.sha256](dist/HarmonyDroid-Companion.apk.sha256)。
- 下一步：手机端可直接在 Mac 伴生更新横幅或手机设置内升至 `v0.5.1`（`Build 14`），日常可通过应用内 GitHub Releases 更新通道直接升级。

## 里程碑进度

| 阶段 | 内容 | 状态 | 验收标准（摘要） |
|---|---|---|---|
| 文档 | 规格与原型设计 | ✅ 已完成（规格 v0.2） | — |
| M0 | IOUSBHost 打开 MTP 接口、OpenSession、列出存储与 `DCIM`，完成全部【待验证】项实测 | ✅ 核心跑通（待补图片 `GetThumb` 与 >4GB/非法字符验证） | 实机列出存储与 DCIM；实测记录回写规格 |
| M1 | 设备层与文件视图：热插拔、存储、导航、锁定态 | ✅ 代码与单测完成（4 套儒雅配色默认方案 B · 黛蓝宋锦，已修复误报权限提示） | 拔插 UI 正确更新；锁屏后可自动解锁恢复 |
| M2 | 传输：下载、上传、队列、托盘、拖拽、冲突策略 | 🔄 代码与单测完成（待实机 1 GB 双向传输验收） | 1 GB 级混合批量双向成功；取消与断线无残留 `.part` |
| M3 | 相册与缩略图：索引、网格、缓存、预览（含双击放大与 `←`/`→` 切换） | 🔄 代码与单测完成（待实机多张大图与 Quick Look 验收） | 5000 张首屏可交互、滚动流畅、重连增量刷新、图片双击放大/方向键切换 |
| M4 | 打磨与分发：品牌 Logo、诊断导出、签名与 DMG 打包 | ✅ 代码、Release 构建与签名打包完成 | Release `DroidDock.app` 与 `.dmg` 校验通过并运行 |
| M5 | 二期 · 三模式同网无线连接：伴生 App（全盘并发）+ 扫码快传 + 无线调试 | 🔄 代码、APK/macOS 双端打包与单元/回环测试完成（待真机验收） | 手机扫码装 APK/配对、控制中心磁贴秒连、并发缩略图与双向互传 |

## 已确定的技术决策（2026-11-16）

- 放弃 Kalam，改为 Swift + Apple IOUSBHost 自研纯 Swift MTP 客户端（`USBMTP` Package）；不使用 libusb/libmtp，规避 LGPL。
- SQLite 用系统 SQLite3 自行封装，不引入 GRDB。
- 支持 macOS 27，最低 macOS 14；仅 USB，Wi-Fi 与无线配对界面后续阶段再做。
- 仍待实测：沙盒可行性、`DCIM/Camera` 图片 `GetThumb` 与 64 KB `GetPartialObject` 返回数据、其余厂商 MTP 日期字段时区、大于 4 GB 传输、非法文件名集合（`ptpcamerad` 独占、`O+Connect Service` AOA 劫持防护、存储/`DCIM` 枚举与 `.nomedia` `GetPartialObject` 已在 OnePlus 13T 完成实机验证）。

## 评审核实记录（2026-11-16，针对已放弃的 Kalam 路线）


方式：读取 OpenMTP 仓库源码（`ffi/kalam/native` 的 `kalam.go`、`helpers.go`、`structs.go`、`go.mod`、`README.md`）、`go-mtpx` 与 `go-mtpfs` 仓库、GitHub release 页面。详细结论见 `AGENTS.md` 第 4 节。

- 与规格一致：Kalam 可编为动态库；OpenMTP 3.3.0 修复 macOS 27 arm64 崩溃（发布于 2026-08-22）；OpenMTP、go-mtpx 为 MIT。
- 与规格不一致或需补充：见 `AGENTS.md` 第 4 节。
- 未核实：`ptpcamerad` 现象仅有二手描述，未实机验证；4 GB 传输仅为官方宣称。
- 设计稿 HTML 为打包页面，未做视觉评审。

## 开发日志

### 2026-12-03 20:42 -- 缩短 Android 应用名为 `HarmonyDroid`、修复 macOS 本地网络权限提示并发布 `v0.5.1`
- 修改内容：
  1. **Android 应用名统一缩短**：将 [strings.xml](AndroidCompanion/app/src/main/res/values/strings.xml) 的 `app_name`、[MainActivity.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/ui/MainActivity.kt) 标题与更新弹框、[CompanionUpdateManager.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/update/CompanionUpdateManager.kt) 通知标题及 Mac 端引导/扫码页文案由「`HarmonyDroid 无线伴侣`」缩短为「`HarmonyDroid`」，消除手机桌面长名称截断；Android `versionCode` 升至 `14`（`versionName = "0.5.1"`）。
  2. **macOS 本地网络权限与代理绕过修复**：实机日志定位 Ad-hoc 签名改名重装后被系统 `Local network prohibited`（`-1009 [1:50]`）拦截且无提醒。新增 [Info.plist](HarmonyDroid/Resources/Info.plist) 官方 `NSLocalNetworkUsageDescription` 与 `NSBonjourServices` 声明并接入 [project.pbxproj](HarmonyDroid.xcodeproj/project.pbxproj)；在 [CompanionClient.swift](HarmonyDroid/Device/Companion/CompanionClient.swift) 中设置 `connectionProxyDictionary = [:]` 并递归识别 POSIX `ENETDOWN(50)`；在 [CompanionProvider.swift](HarmonyDroid/Device/Companion/CompanionProvider.swift)、[AppState.swift](HarmonyDroid/App/AppState.swift)、[BrowserContentView.swift](HarmonyDroid/UI/BrowserContentView.swift) 与 [WirelessPairingSheetView.swift](HarmonyDroid/UI/WirelessPairingSheetView.swift) 透出「本地网络被拦截」警示并提供「打开本地网络设置」与「已开启，重试」快捷按钮；[AppUpdateService.swift](HarmonyDroid/Services/AppUpdateService.swift)、[CHANGELOG.md](CHANGELOG.md)、[README.md](README.md)、[README_EN.md](README_EN.md) 与 [AppUpdateTests.swift](HarmonyDroid/Tests/AppUpdateTests.swift) 同步定版至 `v0.5.1`。
- 验证与发布（2026-12-03 20:42）：
  - **测试与验签**：Android `./gradlew testDebugUnitTest assembleRelease` 通过，[HarmonyDroid-Companion.apk](dist/HarmonyDroid-Companion.apk)（`3334618` 字节，`versionCode='14'`、`versionName='0.5.1'`、`application-label:'HarmonyDroid'`，SHA-256 `ecd173a36add39cbeae05d7c896f62dde6d55dd6191f0588431b538d7c6f6767`）通过 `apksigner` v2 与 `aapt2` 校验；macOS Debug `HarmonyDroidTests`（新增 `testLocalNetworkProhibitedErrorDetectionAndMapping`）**52/52** 通过；用户实机重新开关本地网络权限后确认无线连接与显示恢复正常。
  - **发布安装**：[HarmonyDroid-0.5.1-arm64.dmg](dist/HarmonyDroid-0.5.1-arm64.dmg)（`5796751` 字节，SHA-256 `6278e0bafc79ebf3d3d928a65912ffdc180d8a9a3e429c1a1b929fb880a067c5`）打包完成；[HarmonyDroid.app](file:///Applications/HarmonyDroid.app)（`0.5.1` Build `15`）已通过 `codesign --verify --deep --strict` 并运行于 PID `26458`，同步推送 `master` 与标签 `v0.5.1` 到 `HarmonyChang/harmony-droid` 并发布 GitHub Release。

### 2026-12-03 15:57 -- 升级「方案 A · 极光安弧」双端品牌 Logo、重构 macOS 侧栏页眉并发布 `v0.5.0`
- 设计与代码变更：
  1. **品牌矩阵 Logo 统一（[docs/design/logos/](docs/design/logos/logo-a-aurora-droid-dome.svg)）**：参照 `harmony-term` / `harmony-merge` / `harmony-parity` 规范设计 4 套候选矢量方案并交付预览页；按用户选定将**方案 A · 极光安弧**同步落地至 macOS [BrandLogoView.swift](HarmonyDroid/UI/BrandLogoView.swift) 与 [AppIcon.appiconset](HarmonyDroid/Resources/Assets.xcassets/AppIcon.appiconset/Contents.json) 全部 10 档 PNG，以及 Android [colors.xml](AndroidCompanion/app/src/main/res/values/colors.xml)、[ic_launcher_background.xml](AndroidCompanion/app/src/main/res/drawable/ic_launcher_background.xml)、[ic_launcher_foreground.xml](AndroidCompanion/app/src/main/res/drawable/ic_launcher_foreground.xml)、[ic_brand_logo.xml](AndroidCompanion/app/src/main/res/drawable/ic_brand_logo.xml)、[ic_qs_tile.xml](AndroidCompanion/app/src/main/res/drawable/ic_qs_tile.xml) 与 [MainActivity.kt](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/ui/MainActivity.kt)。
  2. **macOS 侧栏页眉重构**：将 [SidebarView.swift](HarmonyDroid/UI/SidebarView.swift) 与 [MainWindowView.swift](HarmonyDroid/UI/MainWindowView.swift) 侧边栏放宽至 `248 pt`，重构 `brandHeader` 为第一行单行独占 `HarmonyDroid`（配 `34 pt` 品牌图标）、第二行「版本胶囊 + 有线 · 无线快传」与右侧居中 `28 pt` 无线连接按钮，彻底消除名称换行。
  3. **文档同步与旧版清理**：删除本地旧版 `/Applications/DroidDock.app`；同步更新 [AppUpdateService.swift](HarmonyDroid/Services/AppUpdateService.swift)、[CHANGELOG.md](CHANGELOG.md)、[README.md](README.md) 与 [README_EN.md](README_EN.md)，提交推送 `master` 并发布 `v0.5.0`（当前 CLI 账号 `zhanghexiangcn` 对 `HarmonyChang/droid-dock` 无 `admin` 权限，远端仓库名需由 `HarmonyChang` 账号在 GitHub 网页设置改为 `harmony-droid`）。
- 验证与发布产物（2026-12-03 15:57）：
  - **视觉与单测**：SwiftUI `ImageRenderer`（`2x`）实渲染确认 `248 pt` 常态与更新态无换行截断；Android `./gradlew testDebugUnitTest assembleRelease` 与 macOS `HarmonyDroidTests` **51/51** 通过。
  - **发布包与验签**：[HarmonyDroid-Companion.apk](dist/HarmonyDroid-Companion.apk)（`3334650` 字节，SHA-256 `dfe4132a545df96d06acd06f63b3b82737187c825692ce40f725696c2fd2d3b3`）通过 `apksigner` v2 与 `aapt2` 校验；[HarmonyDroid-0.5.0-arm64.dmg](dist/HarmonyDroid-0.5.0-arm64.dmg)（`5752609` 字节，SHA-256 `fe28dc4260f03f1a33e9cf1170cd2c779577ca50e8cf05aaba9a64c89eef5e5b`）打包完成；[HarmonyDroid.app](file:///Applications/HarmonyDroid.app) 通过 `codesign --verify --deep --strict` 并运行于 PID `14549`。

### 2026-12-03 14:46 -- 按方案 A 全量更名为 `HarmonyDroid` / `harmony-droid`（`0.5.0` · Build `14` / `versionCode 13`）
- 改造范围：
  1. **仓库目录、工程与标识全量切换**：本地仓库移至 `harmony-droid`，重命名 [HarmonyDroid.xcodeproj](HarmonyDroid.xcodeproj/project.pbxproj)、[HarmonyDroid.xcscheme](HarmonyDroid.xcodeproj/xcshareddata/xcschemes/HarmonyDroid.xcscheme)、[HarmonyDroid/](HarmonyDroid/App/HarmonyDroidApp.swift) 与 [docs/HarmonyDroid-Dev-Spec.md](docs/HarmonyDroid-Dev-Spec.md)；macOS Bundle ID 切换为 `com.harmonydroid.app`，Android `applicationId` 与 Kotlin 包名全面迁至 `com.harmonydroid.companion`（保留既有 `.android/droiddock-companion-release.jks` 签名回退兼容）；版本本地升至 `0.5.0`（Build `14` / `versionCode 13`）。
  2. **协议、服务、缓存目录与文档同步**：Bonjour 服务切换为 `_harmonydroid._tcp.`，扫码协议切换为 `harmonydroid://pair`，断点后缀切换为 `.harmonydroid-part`，缓存/索引目录切换为 `com.harmonydroid.app`，更新源指向 `HarmonyChang/harmony-droid`；同步更新 [IOUSBHostTransport.swift](Packages/USBMTP/Sources/USBMTP/IOUSBHostTransport.swift)、[package-app.sh](scripts/package-app.sh)、[AGENTS.md](AGENTS.md)、[CHANGELOG.md](CHANGELOG.md)、[README.md](README.md) 与 [README_EN.md](README_EN.md)。全仓代码检索确认除 `build.gradle.kts` 兼容签名兜底行外无历史 `droiddock` 命名残留。
- 验证与安装（2026-12-03 14:46）：
  - **Android 伴生端**：`./gradlew clean testDebugUnitTest assembleRelease` 通过，[CompanionServerTest.kt](AndroidCompanion/app/src/test/java/com/harmonydroid/companion/CompanionServerTest.kt) **12/12** 通过；[HarmonyDroid-Companion.apk](dist/HarmonyDroid-Companion.apk)（`3327758` 字节，`com.harmonydroid.companion`、`versionCode='13'` / `versionName='0.5.0'`、标签 `HarmonyDroid 无线伴侣`，SHA-256 `fa6747d03542873c288bdc7d130417831f2cc2751b49f86894abc6ab26c124c4`）通过 `apksigner` v2 与 `aapt2` 校验。
  - **Mac 端测试与打包**：`USBMTPTests` **15/15** 通过；`import USBMTP` 仅限 [MTPProvider.swift](HarmonyDroid/Device/MTP/MTPProvider.swift)；Debug `HarmonyDroidTests` **51/51** 通过（`0` Swift 警告）；Release (`-O`, `ENABLE_TESTABILITY=YES`) `MediaAndThumbnailTests + CompanionTests` **25/25** 通过（`0` Swift 警告）；[package-app.sh](scripts/package-app.sh) 生成 [HarmonyDroid-0.5.0-arm64.dmg](dist/HarmonyDroid-0.5.0-arm64.dmg)（`5337873` 字节，SHA-256 `ea5565f91e7a356f661a3ad4353bdd40bf5ca25c988f3e912a86ce1678817526`）与 `.sha256` 文件；已安装并通过严格 `codesign` 校验启动 [HarmonyDroid.app](file:///Applications/HarmonyDroid.app)（PID `8457`，日志 `subsystem == "com.harmonydroid.app"` 已启动 `_harmonydroid._tcp.` 广播探测，`0` 崩溃），并清理了 `dist/HarmonyDroid.app`、`/tmp/harmonydroid-release-build` 与 `DerivedData` 临时 `.app` 副本（暂未改名 GitHub 远端或删除旧 `/Applications/DroidDock.app`）。

### 2026-12-01 22:57 -- 定版验证、提交并发布 `v0.4.1`（Build `13` / `versionCode 12`），清理本地临时构建 `.app` 副本
- 发版整理：
  - 将 Android 伴生端（[build.gradle.kts](AndroidCompanion/app/build.gradle.kts) `versionName = "0.4.1"` / `versionCode = 12`）与 Mac 客户端（[project.pbxproj](DroidDock.xcodeproj/project.pbxproj) `MARKETING_VERSION = 0.4.1` / `CURRENT_PROJECT_VERSION = 13`）正式定版升级至 `v0.4.1`；同步更新 [AppUpdateService.swift](DroidDock/Services/AppUpdateService.swift)、[AppUpdateTests.swift](DroidDock/Tests/AppUpdateTests.swift)、[CHANGELOG.md](CHANGELOG.md)、[README.md](README.md) 与 [README_EN.md](README_EN.md)。
- 全量验证与部署（2026-12-01 22:57）：
  - **Android 伴生端**：`./gradlew testDebugUnitTest assembleRelease` 通过，[CompanionServerTest.kt](AndroidCompanion/app/src/test/java/com/droiddock/companion/CompanionServerTest.kt) **12/12** 通过；[DroidDock-Companion.apk](dist/DroidDock-Companion.apk)（`3327750` 字节，`versionCode='12'` / `versionName='0.4.1'`，SHA-256 `9880392dbc6fba2e7742319cfbeb55c906071d517b2e3d900fea85ac79865fde`）通过 `apksigner` v2 与 `aapt2` 校验。
  - **Mac 端测试与打包**：`USBMTPTests` **15/15** 通过；`import USBMTP` 仅限 [MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)；Debug `DroidDockTests` **51/51** 通过（`0` Swift 警告）；Release (`-O`, `ENABLE_TESTABILITY=YES`) `MediaAndThumbnailTests + CompanionTests` **25/25** 通过（`0` Swift 警告）；[package-app.sh](scripts/package-app.sh) 生成一致内嵌 APK、`companion-apk-meta.json`、[DroidDock-0.4.1-arm64.dmg](dist/DroidDock-0.4.1-arm64.dmg)（`5335300` 字节，SHA-256 `09a0129ddc9fc71a1fb65598d0038f11d264fbb9d9361fa34f8f777dbcb800f3`）与双端 `.sha256` 文件；已替换并通过严格验签启动 [DroidDock.app](file:///Applications/DroidDock.app)（`0.4.1` Build `13`，PID `39537`），`/usr/bin/log` 实测约 `202 ms` 自动连上 `一加 13T`（`192.168.31.153:18492`，手机已运行 `0.4.0(11)`，无新增崩溃）。

### 2026-12-01 22:21 -- 统一 Android 伴生端桌面图标与首页品牌 Logo 为 macOS 同款设计（Build `12` / `versionCode 11`）
- 修改内容：
  - **1:1 复刻 macOS 端品牌视觉**：参照 [BrandLogoView.swift](DroidDock/UI/BrandLogoView.swift) 比例与配色绘制自适应图标背景渐变 [ic_launcher_background.xml](AndroidCompanion/app/src/main/res/drawable/ic_launcher_background.xml)（`#427096` -> `#213D59`）、安全区前景矢量 [ic_launcher_foreground.xml](AndroidCompanion/app/src/main/res/drawable/ic_launcher_foreground.xml)（米白 Dock 底座 + 带底影象牙白机身 + 翡翠屏 + 琥珀双向传输圆徽标）与全幅应用内标识 [ic_brand_logo.xml](AndroidCompanion/app/src/main/res/drawable/ic_brand_logo.xml)，并更新 [ic_launcher.xml](AndroidCompanion/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml)、[colors.xml](AndroidCompanion/app/src/main/res/values/colors.xml) 与 [MainActivity.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/ui/MainActivity.kt) 顶部 `42 dp` 圆角品牌标识（状态栏与通知小图标 `ic_qs_tile.xml` 保持纯白单色规范）；本地构建号升至 Android `versionCode = 11`、Mac `CURRENT_PROJECT_VERSION = 12`。
- 验证与部署（2026-12-01 22:21）：
  - **视觉对齐预览**：将矢量 XML 转换渲染成圆形自适应蒙版与圆角方框预览图并与 macOS `icon_512x512.png` 逐像素比对，颜色、比例与 `66 dp` 自适应安全区居中关系一致。
  - **Android 伴生端**：`./gradlew testDebugUnitTest assembleRelease` 通过，[CompanionServerTest.kt](AndroidCompanion/app/src/test/java/com/droiddock/companion/CompanionServerTest.kt) **12/12** 通过；[DroidDock-Companion.apk](dist/DroidDock-Companion.apk)（`3327750` 字节，`versionCode='11'` / `versionName='0.4.0'`，SHA-256 `48fa9ea49fdd47b76be21a7467cfa2ddeb16ccfa5eced173737d6ffd22218d92`）通过 `apksigner` v2 与 `aapt2` 校验。
  - **Mac 端测试与打包**：`USBMTPTests` **15/15** 通过；Debug `DroidDockTests` **51/51** 通过（`0` Swift 警告）；Release (`-O`, `ENABLE_TESTABILITY=YES`) `MediaAndThumbnailTests + CompanionTests` **25/25** 通过（`0` Swift 警告）；`import USBMTP` 仅限 [MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)；[package-app.sh](scripts/package-app.sh) 生成一致内嵌 APK、`companion-apk-meta.json`、[DroidDock-0.4.0-arm64.dmg](dist/DroidDock-0.4.0-arm64.dmg)（`5334611` 字节，SHA-256 `f9ce1a25e0d2c745755602557ced3d87253bbef92f55db9d8f67f64fc1854ad5`）与 `.sha256` 文件；已替换并通过严格签名校验启动 [DroidDock.app](file:///Applications/DroidDock.app)（`0.4.0` Build `12`，PID `38209`，`0` 新增崩溃，暂未提交/发版）。

### 2026-12-01 22:03 -- 修复 ColorOS 应用内更新安装旧包循环（唯一暂存文件名 + Mac 扫码防缓存，Build `11` / `versionCode 10`）
- 排查结论与根因证据（2026-12-01 21:50--21:56）：
  - 直接通过 `curl` 拉取线上 `v0.4.0` Release 资产并通过 `aapt2`、`apksigner` 与 `dexdump` 核验：`DroidDock-Companion.apk` 本身确为 `versionName='0.4.0'` / `versionCode='9'`（`classes.dex` 仅含 `0.4.0` / `Build 9`），但巧合的是其体积（`3324798` 字节）与手机已安装的 `0.3.1 (Build 8)` 完全一致；由于旧版 [CompanionUpdateManager.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/update/CompanionUpdateManager.kt) 复用固定暂存文件名 `DroidDock-Companion-pending.apk`（`FileProvider` `content://` URI 与字节大小均不变），ColorOS 安装器直接命中上次 `Build 8` 缓存并重新安装了旧包，导致循环提示更新（Mac 日志 `21:48:47` 记录了卸载重装断连后仍无新连接上线）。
- 修复内容：
  1. **Android 端唯一暂存文件名与旧包清理**：在 [CompanionUpdateManager.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/update/CompanionUpdateManager.kt) 以 `DroidDock-Companion-<gh|lan>-v<ver>-b<code >-<sha8>-<ts>.apk` 替换静态 `DroidDock-Companion-pending.apk`，保证每次下载/接收推送均拥有全新文件路径与 `FileProvider` URI，并在扫描、下载、直推就绪时自动清理遗留旧暂存包与 `.pending` 文件；补充 `parsed.second <= BuildConfig.VERSION_CODE` 防降级保护及 `Intent.clipData = ClipData.newRawUri(...)` 授权；Android 本地构建号升至 `versionCode = 10`（保持 `versionName = "0.4.0"` 待实机验收）。
  2. **Mac 端扫码下载防缓存文件名**：在 [CompanionPairingService.swift](DroidDock/Device/Companion/CompanionPairingService.swift) 新增 `downloadAPKFilename(for:)`，使 `/download/DroidDock-Companion.apk` 按内嵌元数据返回 `Content-Disposition: attachment; filename="DroidDock-Companion-v0.4.0-b10.apk"` 与 `Cache-Control: no-store`，防止扫码下载首跳或手动迁移时命中手机浏览器/安装器同名缓存；Mac 本地 `CURRENT_PROJECT_VERSION` 升至 `11`。
- 本地验证与部署（2026-12-01 22:03）：
  - **Android 伴生端**：`./gradlew testDebugUnitTest assembleRelease` 通过，[CompanionServerTest.kt](AndroidCompanion/app/src/test/java/com/droiddock/companion/CompanionServerTest.kt) **12/12** 通过（新增 `stagedUpdateFilenameIsUniquePerBuildAndCleanupRemovesLegacyPendingApk`）；[DroidDock-Companion.apk](dist/DroidDock-Companion.apk)（`3324798` 字节，`versionCode='10'` / `versionName='0.4.0'`，SHA-256 `6e31ce435f47456cb69f56ab8989c4b072cbf2bfdc96310c0d5694ec4d094f3e`）通过 `apksigner` v2 与 `aapt2` 校验。
  - **Mac 端测试与打包**：`USBMTPTests` **15/15** 通过；Debug `DroidDockTests` **51/51** 通过（新增 `testCompanionPairingDownloadFilenameIncludesVersionAndBuild`，`0` Swift 警告）；Release (`-O`, `ENABLE_TESTABILITY=YES`) `MediaAndThumbnailTests + CompanionTests` **25/25** 通过（`0` Swift 警告）；`import USBMTP` 边界仅限 [MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)；[package-app.sh](scripts/package-app.sh) 生成一致内嵌 APK、`companion-apk-meta.json`、[DroidDock-0.4.0-arm64.dmg](dist/DroidDock-0.4.0-arm64.dmg)（`5331168` 字节，SHA-256 `854956e60e11c82cc59c9e1f1760983e0978a58d8083856c31efa08f32559230`）与 `.sha256` 文件；已替换并通过严格签名校验启动 [DroidDock.app](file:///Applications/DroidDock.app)（`0.4.0` Build `11`，PID `37334`，`0` 新增崩溃，未提交/未发布等实机验收）。

### 2026-12-01 21:42 -- 升级版本号、同步双端发布文档与全量回归测试，发布 `v0.4.0`（Build `10` / `versionCode 9`）
- 发布收尾内容：
  1. **版本定版与内置变更日志同步**：将 Android 伴生端（[build.gradle.kts](AndroidCompanion/app/build.gradle.kts) `versionName = "0.4.0"` / `versionCode = 9`）与 Mac 客户端（[project.pbxproj](DroidDock.xcodeproj/project.pbxproj) `MARKETING_VERSION = 0.4.0` / `CURRENT_PROJECT_VERSION = 10`）统一升级至 `v0.4.0`；更新 [AppUpdateService.swift](DroidDock/Services/AppUpdateService.swift) 内置变更日志与 [AppUpdateTests.swift](DroidDock/Tests/AppUpdateTests.swift) 断言；打包脚本 [package-app.sh](scripts/package-app.sh) 新增自动产出 `DroidDock-Companion.apk.sha256` 供手机端自动校验。
  2. **同步开源发行文档**：更新 [CHANGELOG.md](CHANGELOG.md)、[README.md](README.md) 与 [README_EN.md](README_EN.md)（徽章、渐进大图预取、双通道伴生端更新与新 UI 能力说明）。
- 全量验证与部署（2026-12-01 21:42）：
  - **Android 伴生端**：`./gradlew testDebugUnitTest assembleRelease` 通过，[CompanionServerTest.kt](AndroidCompanion/app/src/test/java/com/droiddock/companion/CompanionServerTest.kt) **11/11** 通过；[DroidDock-Companion.apk](dist/DroidDock-Companion.apk)（`3324798` 字节，`versionCode='9'` / `versionName='0.4.0'`，SHA-256 `f9f042e0d734124eaa4445681106afd81bd63569678e2ccbec92373bdd5ebca0`）通过 `apksigner` v2 与 `aapt2` 校验。
  - **Mac 端测试与打包**：`USBMTPTests` **15/15** 通过；Debug `DroidDockTests` **50/50** 通过（0 Swift 编译警告）；Release (`-O`, `ENABLE_TESTABILITY=YES`) `MediaAndThumbnailTests + CompanionTests` **24/24** 通过（0 Swift 编译警告）；`import USBMTP` 仅限 [MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)；[package-app.sh](scripts/package-app.sh) 生成一致内嵌 APK、`companion-apk-meta.json`、[DroidDock-0.4.0-arm64.dmg](dist/DroidDock-0.4.0-arm64.dmg)（`5327848` 字节，SHA-256 `f371b1325e653debf87caa2c59870fa084ab2fe1250cdb5fb51eaff9ce3eae38`）及双端 `.sha256` 文件。
  - **本机部署与实测日志**：已替换并通过 `codesign --verify --deep --strict` 校验后启动 [DroidDock.app](file:///Applications/DroidDock.app)（`0.4.0` / Build `10`，PID `35866`），`/usr/bin/log` 实测启动约 `138 ms` 自动连接真机 `一加 13T`（`192.168.31.153:18492`，手机已运行 `0.3.1(8)`，准备直接体验 `v0.4.0` 升级，0 新增 `.ips` 崩溃）。

### 2026-12-01 21:31 -- 重设计 Android 伴生端 UI 排版并修复后台保活持续误报（Build `9` / `versionCode 8`）
- 排查与修复内容：
  1. **消除顶部更新徽章折行并重设计整体视觉层级**：在 [MainActivity.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/ui/MainActivity.kt) 重构首页布局，左侧品牌文字区补充 `Modifier.weight(1f)` 与单行省略，右上角压缩为不折行胶囊徽章（`v0.3.1` / `有新版`，强制 `maxLines = 1, softWrap = false`）；将无线服务开关、状态胶囊、局域网地址栏与「扫码连接 Mac」主按钮收拢进首屏主服务卡，移除重复告警，并在底部新增「应用与设置」卡片承载独立宽敞的「检查更新」与「系统后台与耗电设置」快捷入口。
  2. **修复 ColorOS 开启「允许完全后台行为」后仍持续提示的问题**：原版本在权限卡中将「系统耗电管理 / 允许完全后台行为」硬编码为 `granted = false`，且 ColorOS 开启「允许完全后台行为」未必同步翻转 AOSP `PowerManager.isIgnoringBatteryOptimizations` 标志。新增纯逻辑策略模块 [BackgroundKeepalivePolicy.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/ui/BackgroundKeepalivePolicy.kt)，结合 `ActivityManager.isBackgroundRestricted`、电池优化白名单与持久化的用户「我已开启」确认状态统一判定：仅在未配置或系统明确受限时提示并引导设置，点选「我已开启」后立即收起告警并保留底部常规入口；`versionCode` 升至 `8`，Mac `CURRENT_PROJECT_VERSION` 升至 `9`。
- 验证与部署（2026-12-01 21:31）：
  - **Android 伴生端**：`./gradlew testDebugUnitTest assembleRelease` 通过，[CompanionServerTest.kt](AndroidCompanion/app/src/test/java/com/droiddock/companion/CompanionServerTest.kt) **11/11** 通过（新增 `backgroundKeepalivePolicyEvaluatesSystemAndUserConfirmationStates` 覆盖受限优先级与确认态）；[DroidDock-Companion.apk](dist/DroidDock-Companion.apk)（`3324798` 字节，`versionCode='8'` / `versionName='0.3.1'`，SHA-256 `8118712e9178183a344e306bb9af465352027cc3a7bac06c0d41d30de97cc7e3`）通过 `apksigner` 验签与 `aapt2` 校验。
  - **Mac 端测试与打包**：`USBMTPTests` **15/15** 通过；Debug `DroidDockTests` **50/50** 通过（0 Swift 编译警告）；Release (`-O`, `ENABLE_TESTABILITY=YES`) `MediaAndThumbnailTests + CompanionTests` **24/24** 通过（0 Swift 编译警告）；`import USBMTP` 边界仅限 [MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)；[package-app.sh](scripts/package-app.sh) 生成一致内嵌 APK、`companion-apk-meta.json` 与 [DroidDock-0.3.1-arm64.dmg](dist/DroidDock-0.3.1-arm64.dmg)（`5327345` 字节，SHA-256 `b9c936273aac1a506fd9968120658fb19f9e5e64454191a0b56b142a9e9a7e52`）。
  - **本机部署与实测日志**：已替换并通过 `codesign --verify --deep --strict` 校验后启动 [DroidDock.app](file:///Applications/DroidDock.app)（`0.3.1` / Build `9`，PID `35107`）；`/usr/bin/log` 实测启动约 `148 ms` 自动挂载手机（`一加 13T` `192.168.31.153:18492`，`appVersion=0.3.1(7)`），触发 Mac 端局域网直推升级横幅（0 新增 `.ips` 崩溃）。

### 2026-12-01 21:09 -- 实现 Android 伴生端双通道自动更新（GitHub 自检 + 局域网 Mac 一键直推，Build `8` / `versionCode 7`）
- 新增与改造内容：
  1. **Android 端 GitHub Releases 自检下载与系统安装器拉起**：在 [AndroidManifest.xml](AndroidCompanion/app/src/main/AndroidManifest.xml) 增加 `REQUEST_INSTALL_PACKAGES` 权限与 `androidx.core.content.FileProvider`（配置 [file_paths.xml](AndroidCompanion/app/src/main/res/xml/file_paths.xml)）；新增零第三方依赖的 [CompanionUpdateManager.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/update/CompanionUpdateManager.kt)，支持语义化版本解析（仅采集含 `.apk` 资产的正式 Release 且精准隔离 `.apk` / `.dmg` SHA-256）、6 小时自动检查冷却、流式下载进度与包名/SHA-256 校验，并在首次未授予「允许安装未知应用」时引导跳转授权、返回 `ON_RESUME` 自动续装；在 [MainActivity.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/ui/MainActivity.kt) 将右上角版本徽章升级为更新入口、增加可用更新提示条与进度弹窗，支持点击通知 `onNewIntent` 直达安装；`versionCode` 升至 `7`。
  2. **局域网 Mac 内嵌新版一键直推升级通道**：[CompanionDataProvider.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/server/CompanionDataProvider.kt)、[AndroidStorageProvider.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/server/AndroidStorageProvider.kt) 与 [CompanionHttpServer.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/server/CompanionHttpServer.kt) 在 `/v1/info` 上报 `appVersionName` / `appVersionCode` / `supportsCompanionUpdate`，并开放受 Bearer Token 保护且支持 `Expect: 100-continue` 的 `PUT /v1/companion-update` 接收流式 APK 至私有缓存目录并触发高优先级安装提醒；Mac 端 [package-app.sh](scripts/package-app.sh) 在嵌入 APK 时自动由 `aapt2` 生成 `companion-apk-meta.json`，[CompanionModels.swift](DroidDock/Device/Companion/CompanionModels.swift)、[CompanionPairingService.swift](DroidDock/Device/Companion/CompanionPairingService.swift)、[CompanionClient.swift](DroidDock/Device/Companion/CompanionClient.swift)、[CompanionProvider.swift](DroidDock/Device/Companion/CompanionProvider.swift)、[AppState.swift](DroidDock/App/AppState.swift) 与 [BrowserContentView.swift](DroidDock/UI/BrowserContentView.swift) 自动对比手机版本号并在顶部展示「推送到手机升级」进度条或旧版「扫码升级」按钮；Mac `CURRENT_PROJECT_VERSION` 升至 `8`。
- 验证与部署（2026-12-01 21:09）：
  - **Android 伴生端**：`./gradlew testDebugUnitTest assembleRelease` 通过，[CompanionServerTest.kt](AndroidCompanion/app/src/test/java/com/droiddock/companion/CompanionServerTest.kt) **10/10** 通过（新增 `SemVer` / GitHub Releases 解析及 `.apk` 专属 SHA-256 防混淆测试、`PUT /v1/companion-update` 鉴权与 `Expect: 100-continue` 流式接收测试）；[DroidDock-Companion.apk](dist/DroidDock-Companion.apk)（`3258430` 字节，`versionCode='7'` / `versionName='0.3.1'`，SHA-256 `263d6f1dae31697fbd4f20190f3fcdb8365a44df90023c5efa04d7a310903686`）通过 `apksigner` v2 与 `aapt2`（含 `REQUEST_INSTALL_PACKAGES`）校验。
  - **Mac 端测试与打包**：`USBMTPTests` **15/15** 通过；Debug `DroidDockTests` **50/50** 通过（0 Swift 编译警告，新增 `pushCompanionUpdate` 流式头部校验与直推/旧版降级版本对比测试）；Release (`-O`, `ENABLE_TESTABILITY=YES`) `MediaAndThumbnailTests + CompanionTests` **24/24** 通过（0 Swift 编译警告）；`import USBMTP` 边界仅限 [MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)；[package-app.sh](scripts/package-app.sh) 产出一致内嵌 APK、`companion-apk-meta.json` 与 [DroidDock-0.3.1-arm64.dmg](dist/DroidDock-0.3.1-arm64.dmg)（`5288060` 字节，SHA-256 `5243f88da86463028d44fb7f65597fbf0adae27cf43b32751ad8fc9c5fb959a5`）。
  - **本机部署与实测日志**：已替换并严格验签启动 [DroidDock.app](file:///Applications/DroidDock.app)（`0.3.1` / Build `8`，PID `33705`），`/usr/bin/log` 实测启动 `99 ms` 内自动直连手机并正确识别旧版未上报 `appVersion=-(0)`（0 新增 `.ips` 崩溃）。

### 2026-12-01 20:52 -- 修复无线后台断连可观测性与自愈重连、适配 ColorOS 后台省电引导（Build `7` / `versionCode 6`）
- 排查结论与实测证据（2026-12-01 20:32--20:43）：
  - 通过 macOS 系统日志（`DroidDock[18905]` `com.apple.CFNetwork`）及对 `192.168.31.153` 实时探测确认：手机未监听端口（`80`/`18499`）在 `9.5--168 ms` 内返回 `RST`（`ECONNREFUSED`），`ping` 与 `dns-sd`（`_droiddock._tcp.`）均持续在线，唯独伴生 App 监听的 `18492` 端口在手机息屏/退后台约 50 秒后被 ColorOS / Android 按应用 UID 静默丢弃入站 TCP `SYN`（`1:60 ETIMEDOUT`），且点亮手机或开启「允许完全后台行为」+ 多任务锁定后立即恢复稳定 `200 OK`（`/health` `80.3 ms`，连续心跳无中断）。
- 加固与优化内容：
  1. **Android 端监听自愈、`onTimeout` 防护与系统耗电引导**：[CompanionHttpServer.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/server/CompanionHttpServer.kt) 新增 `isAccepting` 状态、`serverSocketFactory` 注入点与意外中断回调 `onAcceptLoopStopped`（正常 `stop()` 不误触发）；[CompanionForegroundService.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/service/CompanionForegroundService.kt) 实现 API 35 `onTimeout` 生命周期清理、加固 `NsdManager` `nsdListener` 身份比对防旧注销回调覆盖，并在 `accept()` 意外退出或 Wi-Fi 切换后监听失效时自动重建 HTTP 服务与重注册 mDNS；[MainActivity.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/ui/MainActivity.kt) 在服务运行卡突出展示防息屏断连提示与 `lastError`，在权限卡新增「系统耗电管理 / 允许完全后台行为」应用详情直达入口；`versionCode` 升至 `6`。
  2. **Mac 端结构化 `Log.device` 埋点、短连接对齐与快速无漏重连**：[CompanionClient.swift](DroidDock/Device/Companion/CompanionClient.swift) 所有请求补全 `Connection: close` 与服务端对齐，为 GET 请求增加 `.networkConnectionLost` 单次 `150 ms` 重试，并全程接入 `Log.device` 脱敏耗时与错误日志（严禁记录 `authToken`）；[CompanionProvider.swift](DroidDock/Device/Companion/CompanionProvider.swift) 以 `needsReprobe` 队列替代原 `guard !isProbing` 丢刷新问题，将未挂载直连/Bonjour 探活缩至 `2.5--3.0 s` 超时与 `4 s` 轮询间隔，并在检测到 Bonjour 在线但连续 TCP 超时时向 [AppState.swift](DroidDock/App/AppState.swift) 与 [BrowserContentView.swift](DroidDock/UI/BrowserContentView.swift) 推送手机后台省电排查提示；Mac `CURRENT_PROJECT_VERSION` 升至 `7`。
- 验证与部署（2026-12-01 20:52）：
  - **Android 伴生端**：`./gradlew testDebugUnitTest assembleRelease` 通过，[CompanionServerTest.kt](AndroidCompanion/app/src/test/java/com/droiddock/companion/CompanionServerTest.kt) **8/8** 通过（新增 `httpServerNotifiesCallbackWhenAcceptSocketClosesUnexpectedly` 验证）；[DroidDock-Companion.apk](dist/DroidDock-Companion.apk) 与仓库根目录拷贝体（`3172590` 字节，`versionCode='6'` / `versionName='0.3.1'`，SHA-256 `70fe41a7072b2add8a7e1fe1da6abf05f7fe311566c8e173158f70bf66079782`）通过 `apksigner` v2 与 `aapt2` 验证。
  - **Mac 端测试与打包**：`USBMTPTests` **15/15** 通过；Debug `DroidDockTests` **48/48** 通过（新增 `Connection: close` / `.networkConnectionLost` 单次重试及并发 `needsReprobe` 排队测试，0 Swift 编译警告）；Release (`-O`, `ENABLE_TESTABILITY=YES`) `MediaAndThumbnailTests + CompanionTests` **22/22** 通过（0 Swift 编译警告）；[package-app.sh](scripts/package-app.sh) 生成 [DroidDock-0.3.1-arm64.dmg](dist/DroidDock-0.3.1-arm64.dmg)（`5190480` 字节，SHA-256 `72af3c8fe5516eae225c0e4fdbdbd0d65ab24dada11c50f3c9f9427d17fe4336`），内嵌 APK 校验一致。
  - **本机部署与实测日志**：已替换并严格验签启动 [DroidDock.app](file:///Applications/DroidDock.app)（`0.3.1` / Build `7`，PID `29821`），`/usr/bin/log` 验证 `com.droiddock.app:device` 启动后 `173 ms` 内完成直连挂载并输出 Bonjour 解析与前台激活日志（无 Token 泄露，0 新增 `.ips` 崩溃）。

### 2026-12-01 20:18 -- 优化无线高清图两段秒开、切回前台会话恢复与长连接保活自愈（Build `6` / `versionCode 5`）
- 优化与修复内容：
  1. **高清大图两段渐进预览与传输加速**：Android 端 [CompanionHttpServer.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/server/CompanionHttpServer.kt) 与 [AndroidStorageProvider.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/server/AndroidStorageProvider.kt) 将 `/v1/thumb` 上限放宽至 `2048 px`（带 EXIF 旋转校正，`quality = 86`），输出管道升级为 `256 KB` `BufferedOutputStream` 并统一包裹 socket 异常处理；Mac 端 [FileProvider.swift](DroidDock/Device/FileProvider.swift)、[DeviceSession.swift](DroidDock/Device/DeviceSession.swift)、[CompanionClient.swift](DroidDock/Device/Companion/CompanionClient.swift)、[CompanionProvider.swift](DroidDock/Device/Companion/CompanionProvider.swift) 与 [BrowserModel.swift](DroidDock/App/BrowserModel.swift) 在保持 USB MTP 兼容的同时为 `> 512 KB` 无线照片开启 `1920 px` 快速预览 + 原图并行拉取（去除了 `handle.synchronize()` `fsync` 阻塞，首帧按 `3840 px` 解码并支持前后双向预取）。
  2. **切回前台恢复自愈与长连接保活**：[AppState.swift](DroidDock/App/AppState.swift) 将会话同步去重从 `(deviceID, state)` 修正为同时跟踪 `ObjectIdentifier(DeviceSession)` 与 `browser.hasActiveSession`，修复偶发断连重连后内容区空白卡死 Bug；监听 `NSApplication.didBecomeActiveNotification` 切回前台自动唤醒并补充 `beginActivity` 防 App Nap；[CompanionClient.swift](DroidDock/Device/Companion/CompanionClient.swift) 将单次 `.timedOut` 降级为可重试错误，[CompanionProvider.swift](DroidDock/Device/Companion/CompanionProvider.swift) 增加启动/切前台对已信任 `lastHost:lastPort` 的直连探活兜底、巡检失败 `600 ms` 快速复检及连续 `3` 次失败阈值；Android 端 [CompanionForegroundService.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/service/CompanionForegroundService.kt) 补充 `PowerManager.PARTIAL_WAKE_LOCK` 与 `ConnectivityManager.NetworkCallback` Wi-Fi 变化重广播 mDNS；双端分别升至 `CURRENT_PROJECT_VERSION = 6` 与 `versionCode = 5`。
- 验证与部署（2026-12-01 20:18）：
  - **Android 伴生端**：`./gradlew testDebugUnitTest assembleRelease --rerun-tasks` 通过，[CompanionServerTest.kt](AndroidCompanion/app/src/test/java/com/droiddock/companion/CompanionServerTest.kt) **7/7** 通过（含 `2048 px` 上限钳制测试）；[DroidDock-Companion.apk](dist/DroidDock-Companion.apk)（`3172590` 字节，`versionCode='5'` / `versionName='0.3.1'`，SHA-256 `613d548965ce8159004c58129a079523c04770dbcfce3331a50c14859560d2e3`）通过 `apksigner` v2 与 `aapt2` 验证。
  - **Mac 端测试与打包**：`USBMTPTests` **15/15** 通过；Debug `DroidDockTests` **46/46** 通过（含直连探活兜底、`.timedOut` 错误映射、同态替换 `DeviceSession` 挂载恢复及两段渐进预览与双向预取测试）；Release (`-O`, `ENABLE_TESTABILITY=YES`) `MediaAndThumbnailTests + CompanionTests` **20/20** 通过（0 Swift 编译警告）；[package-app.sh](scripts/package-app.sh) 生成 [DroidDock-0.3.1-arm64.dmg](dist/DroidDock-0.3.1-arm64.dmg)（`5140101` 字节 / `4.9M`，SHA-256 `fa83562dcbc308ca301c1b86404be77f073664ee8637b778464458ba33945f86`），内嵌 APK 校验值一致；已覆装 [DroidDock.app](file:///Applications/DroidDock.app)（`0.3.1` / Build `6`，严格 `codesign` 通过）并运行中（PID `18905`，0 新增 `.ips` 崩溃日志）。

### 2026-12-01 07:00 -- 升级小版本至 0.3.1（Mac Build `5` / Android `versionCode 4`）并替换部署本机应用
- 变更内容：
  1. **双端版本号与元信息升级**：将 [project.pbxproj](DroidDock.xcodeproj/project.pbxproj) Debug/Release 配置升级为 `MARKETING_VERSION = 0.3.1`、`CURRENT_PROJECT_VERSION = 5`；将 [app/build.gradle.kts](AndroidCompanion/app/build.gradle.kts) 升级为 `versionCode = 4`、`versionName = "0.3.1"`，确保手机可顺畅覆盖安装。
  2. **更新日志、单测与徽章同步**：在 [AppUpdateService.swift](DroidDock/Services/AppUpdateService.swift) 新增 `0.3.1` 内置更新记录并更新回退版本默认值（`0.3.1` / Build `5`）；在 [AppUpdateTests.swift](DroidDock/Tests/AppUpdateTests.swift) 同步更新 `0.3.1` 状态机与 404 回退用例；更新 [CHANGELOG.md](CHANGELOG.md) 以及 [README.md](README.md) / [README_EN.md](README_EN.md) 版本徽章。
- 验证与部署（2026-12-01 07:00）：
  - **Android 伴生端**：`./gradlew testDebugUnitTest assembleRelease --rerun-tasks` 通过，[CompanionServerTest.kt](AndroidCompanion/app/src/test/java/com/droiddock/companion/CompanionServerTest.kt) **6/6** 通过；拷贝至 [DroidDock-Companion.apk](dist/DroidDock-Companion.apk)（`3172590` 字节，SHA-256 `a1adabaf81bba13b069f699e93432553e65be5276490ef5e8d786d1d11084d08`），`apksigner verify` v2 验签通过，`aapt2` 确认 `versionCode='4'` / `versionName='0.3.1'`。
  - **Mac 端测试与打包**：`USBMTPTests` **15/15** 通过；Debug `DroidDockTests` **42/42** 通过（0 Swift 编译警告）；执行 [package-app.sh](scripts/package-app.sh) 生成 [DroidDock-0.3.1-arm64.dmg](dist/DroidDock-0.3.1-arm64.dmg)（`5105175` 字节 / `4.9M`，SHA-256 `d6e8f5e71896f4d2671dfcefb2df818e3c14870c3ba63c5aafcb90fc219af340`），内嵌 `DroidDock-Companion.apk` SHA-256 一致，`CFBundleShortVersionString = 0.3.1`、`CFBundleVersion = 5`。
  - **本机应用替换**：停止旧进程、替换 `/Applications/DroidDock.app` 并执行 `codesign --verify --deep --strict` 校验通过，核对已安装版本 `0.3.1`（Build `5`）并重新启动运行（PID `53563`）。

### 2026-11-30 23:52 -- 修复 Mac 端 Release 高并发缩略图触发 Swift 并发隔离崩溃（`SIGABRT`）
- 根因与修复：
  1. **Swift 6.4.2 Release (`-O`) 编译器执行器切换缺失**：崩溃报告（4 份 `.ips` 均指向 `ThumbnailPipeline.withDeviceThumbnailSlot` -> `wakeNextDeviceWaiterIfPossible` -> `swift_task_checkIsolatedImpl` `Abort trap: 6`）及 `otool -tvV` 反汇编证实，在 `actor ThumbnailPipeline` 内将 `withCheckedContinuation` 嵌套在 `withTaskCancellationHandler` 中时，Swift 6.4.2 在 Release 优化构建下会在恢复分支遗漏 `_swift_task_switch`；当图库并发拉取超过 `6` 张缩略图进入等待队列并被唤醒时，任务停留在全局合作线程池直接访问 actor 属性，触发运行时隔离断言强杀进程。
  2. **独立 `DeviceSlotGate` 门控与回归压测**：在 [ThumbnailPipeline.swift](DroidDock/Services/ThumbnailPipeline.swift) 将设备缩略图槽位调度（LIFO 队列、预览/传输优先让路与同步取消状态机 `WaiterEntry`）抽离为受 `NSLock` 保护的 `nonisolated` 类 `DeviceSlotGate`，保持 `setPreviewPrioritized(_:)` 与 `setTransferPrioritized(_:)` 对外接口不变；在 [MediaAndThumbnailTests.swift](DroidDock/Tests/MediaAndThumbnailTests.swift) 新增 30 路高并发排队 + 部分取消防槽位泄漏测试，以及预览优先暂停/恢复唤醒测试。
- 验证与部署（2026-11-30 23:52）：
  - `USBMTPTests`（`swift test`）**15/15** 通过；`DroidDockTests` Debug **42/42** 通过（0 Swift 编译警告）；`DroidDockTests/MediaAndThumbnailTests` Release（`-O`、`ENABLE_TESTABILITY=YES`）**9/9** 通过（0 Swift 编译警告）。
  - 执行 [package-app.sh](scripts/package-app.sh) 生成 Release 包与 [DroidDock-0.3.0-arm64.dmg](dist/DroidDock-0.3.0-arm64.dmg)（`5105735` 字节 / `4.9M`，SHA-256 `5d675e7eb2059981f026004933ee71a9ab2eadf936949d808b7abbfcdb120268`），内嵌 [DroidDock-Companion.apk](dist/DroidDock-Companion.apk)（`versionCode 3`，SHA-256 `726b71002c29801ca9c24dabfa05548b6147721650138fc4aaf2a974474105b` 校验一致）。
  - `otool -tvV` 反汇编核对 [DroidDock](dist/DroidDock.app/Contents/MacOS/DroidDock)：原 `wakeNextDeviceWaiterIfPossible` 已移除，`DeviceSlotGate.acquire` 与 `ThumbnailPipeline.thumbnail` 恢复路径均具备完整 `_swift_task_switch`。已覆装并严格验签启动 `/Applications/DroidDock.app`（PID `42094` 运行中）。

### 2026-11-30 22:55 -- 修复 Android 13--15 伴生 App 授权「所有文件访问」后相册为空及先连后授自动刷新
- 根因与修复：
  1. **Android 端全盘媒体直扫与权限判别**：Android 13+（`targetSdk 35`）授予 `MANAGE_EXTERNAL_STORAGE` 并不自动授予 `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO`，导致仅查询 `MediaStore` 返回 0 条。在 [AndroidStorageProvider.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/server/AndroidStorageProvider.kt) 拆分子粒度媒体权限检查 `hasImageMediaPermission` / `hasVideoMediaPermission` / `hasExplicitMediaReadPermission`；当已授全盘权限而缺少细分媒体权限（或 `MediaStore` 结果为空）时，新增 `scanMediaFromFilesystem` 按 `DCIM` / `Pictures` / `Movies` / `Screenshots` / `Camera` / `Download` 优先序直扫媒体（深度 ≤ `6`，跳过隐藏目录、`.nomedia`、`Android/` 与 `.droiddock-part`）并按修改时间倒序返回，同时为 `thumbnail()` 补充 `BitmapFactory` `inSampleSize` 安全回收兜底。
  2. **未授权时通知等待状态与 Mac 端自动轮询解锁**：`info()` 在无任何存储/媒体权限时返回空 `storages` 触发 Mac `isDeviceLocked` 引导与 `700 ms` 轮询；[BrowserContentView.swift](DroidDock/UI/BrowserContentView.swift) 与 [SidebarView.swift](DroidDock/UI/SidebarView.swift) 按 Wi-Fi 传输类型展示「待授权」专属提示；[BrowserModel.swift](DroidDock/App/BrowserModel.swift) 在媒体列表为空时切回媒体标签自动重查，并将 [app/build.gradle.kts](AndroidCompanion/app/build.gradle.kts) `versionCode` 升至 `3` 方便覆盖安装。
- 验证与部署（2026-11-30 22:55）：
  - Android `./gradlew testDebugUnitTest assembleRelease`：[CompanionServerTest.kt](AndroidCompanion/app/src/test/java/com/droiddock/companion/CompanionServerTest.kt) **6/6** 通过（含新增文件系统直扫与过滤测试）；[DroidDock-Companion.apk](dist/DroidDock-Companion.apk)（`3172590` 字节 / `versionCode 3`，SHA-256 `726b71002c29801ca9c24dabfa05548b6147721650138fc4aaf2a974474105b`）通过 `apksigner` v2 与 `aapt2` 验证。
  - Mac 端：`USBMTPTests` **15/15** 通过，`xcodebuild test` **40/40** 通过（含 [CompanionTests.swift](DroidDock/Tests/CompanionTests.swift) 新增先连后授 700 ms 自动解锁拉回相册测试），0 Swift 编译警告；`import USBMTP` 仅限 [MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)，伴生 Swift 代码 0 `!` 强解包。
  - 执行 [package-app.sh](scripts/package-app.sh) 生成嵌有一致 APK 的 Release 包与 [DroidDock-0.3.0-arm64.dmg](dist/DroidDock-0.3.0-arm64.dmg)（`5104211` 字节，SHA-256 `cb8bede2de0140e43bb419f2b9ab67b4d2d5d76eece11f22827b806c5c17c426`），覆盖更新并严格验签且重启运行 `/Applications/DroidDock.app`（PID `40434`），未提交 Git，待真机实测验收。

### 2026-11-30 10:55 -- 升级发布 `v0.3.0`（Mac Build `4` / Android `versionCode 2`）
- 发版内容：
  1. **双端版本元信息与内置更新记录同步**：将 [project.pbxproj](DroidDock.xcodeproj/project.pbxproj) 升至 `0.3.0`（`CURRENT_PROJECT_VERSION = 4`）、[app/build.gradle.kts](AndroidCompanion/app/build.gradle.kts) 升至 `versionCode = 2` / `versionName = "0.3.0"`；更新 [CHANGELOG.md](CHANGELOG.md)、[AppUpdateService.swift](DroidDock/Services/AppUpdateService.swift)（新增 `0.3.0` 内置版本记录与回退版本）、[AppUpdateTests.swift](DroidDock/Tests/AppUpdateTests.swift) 与中英文 README 版本徽章。
  2. **双端验证与签名打包**：Android `./gradlew testDebugUnitTest assembleRelease` **5/5** 通过，产出的 [DroidDock-Companion.apk](dist/DroidDock-Companion.apk)（`3156206` 字节 / `3.0 MB`，SHA-256 `f48dabc67e09bfe73e72174764da14d98af5d8e9c9cf86ccdc6ca164072eacf8`）通过 `apksigner` v2 与 `aapt2` 验证；`USBMTPTests` **15/15**、`xcodebuild test` **39/39** 通过（0 编译器警告）；[package-app.sh](scripts/package-app.sh) 打包产出内嵌同校验值 APK 的 [DroidDock-0.3.0-arm64.dmg](dist/DroidDock-0.3.0-arm64.dmg)（`5101129` 字节 / `4.9 MB`，SHA-256 `3a046eefaa5159693aeab71509ee3ed1fa3ddbe674800cdbcb810747e0c31146`），已签名校验并覆盖运行 `/Applications/DroidDock.app`（PID `31132`），同步提交并发布 GitHub Release `v0.3.0`。

### 2026-11-30 10:39 -- 二轮代码复核确认及全套项目文档同步更新
- 复核结论：
  - 对上一轮 8 项修复（`PairingClient.kt`、`QrScannerDialog.kt`、`CompanionHttpServer.kt`、`AndroidManifest.xml`、`AndroidStorageProvider.kt`、`MainActivity.kt`、`CompanionForegroundService.kt`、`CompanionClient.swift`、`CompanionPairingService.swift`、`CompanionProvider.swift`、`WirelessPairingSheetView.swift`、`AppState.swift`）执行逐文件 diff 与源码二轮审查，确认并发隔离、锁保护、生命周期解绑、路径沙箱与边界校验均无新增缺陷。
- 文档同步：
  - [AGENTS.md](AGENTS.md)：补充 M5 三模式无线范围、`MTPProvider`/`CompanionProvider`/`ADBProvider` 分层命名、`DeviceSession` 与 `ThumbnailPipeline` 6 路并发规则及完整双端构建/验证命令。
  - [README.md](README.md) 与 [README_EN.md](README_EN.md)：同步视频局部首帧封面预览、6 路并发缩略图、三模式无线连接（极简伴生 App + 扫码网页快传 + 无线调试）、Android 10--15 兼容、APK 构建及打包自动嵌入流程。
  - [DroidDock-Dev-Spec.md](docs/DroidDock-Dev-Spec.md) 与 [架构演进与关键排障笔记.md](docs/架构演进与关键排障笔记.md)：更新 `FileProvider` 并发通道与扩展接口说明、修正 CameraX 描述、沉淀伴生端排障加固细节及远程视频首帧按需提取流程。
- 验证（2026-11-30 10:39）：
  - 脚本校验通过：全部更新文档的本地链接解析正确且无违规全角破折号；本机已部署运行的 [DroidDock.app](file:///Applications/DroidDock.app) 与 `dist/` 产物同最近一次全量构建一致，未发生源码改动。

### 2026-11-30 07:07 -- 全局代码审查 8 项修复（4 P0 + 4 P1）并重打包部署
- 修复内容（P0 高优先级 4 项）：
  1. **消除首次扫码配对鉴权竞态**：[PairingClient.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/pairing/PairingClient.kt) 改为在发起 `POST /pair/complete` 前预先持久化 `authToken`（失败或拒绝时回滚恢复），避免 Mac 收到 `200 OK` 后立即探活 `GET /v1/info` 遭遇 `401` 竞态。
  2. **修复扫码黑框与相机生命周期泄漏**：[QrScannerDialog.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/ui/QrScannerDialog.kt) 为遮罩 `Canvas` 增加 `CompositingStrategy.Offscreen` 避免 `BlendMode.Clear` 变纯黑；在 `DisposableEffect.onDispose` 中解绑 `ProcessCameraProvider.unbindAll()` 并防止关闭后延迟绑定；`decodeQrFromImageProxy` 读取前先执行 `buffer.rewind()`。
  3. **支持 HTTP `Expect: 100-continue` 握手**：[CompanionHttpServer.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/server/CompanionHttpServer.kt) 在 `PUT /v1/file` 与 `POST /v1/mkdir` 读取请求体前检测 `Expect: 100-continue` 并立即回发 `HTTP/1.1 100 Continue`，避免 Mac 端 `URLSession.upload` 等待超时卡顿。
  4. **精确映射下载取消并消除启动竞态**：[CompanionClient.swift](DroidDock/Device/Companion/CompanionClient.swift) 在 `StreamingDownloadCoordinator` 新增受锁保护的 `cancelledByCaller` 状态与启动前取消检查，确保用户取消下载精确抛出 `CancellationError()` 而非被误记为传输失败。
- 修复内容（P1 中优先级 4 项）：
  5. **APK 下载 `HEAD` 支持、`Content-Length` 边界防护与无 Wi-Fi 提示**：[CompanionPairingService.swift](DroidDock/Device/Companion/CompanionPairingService.swift) 新增 `HEAD /apk`、`HEAD /download/DroidDock-Companion.apk` 响应、严格校验 `0...65536` 范围的 `Content-Length` 并在配对成功后立即轮换一次性口令；[WirelessPairingSheetView.swift](DroidDock/UI/WirelessPairingSheetView.swift) 在未连 Wi-Fi 时展示明确状态提示而非无限转圈。
  6. **重配对换 Token 重挂载、`.failed` 错误展示、后端 `deinit` 与自动选中**：[CompanionProvider.swift](DroidDock/Device/Companion/CompanionProvider.swift) 在 `authToken` 变更时重新发射 `.attached`/`.ready` 刷新 `DeviceSession`，并在 `deinit` 中取消探活任务及停止 Bonjour 浏览；[WirelessPairingSheetView.swift](DroidDock/UI/WirelessPairingSheetView.swift) 同步展示 `.failed` 配对失败原因；[AppState.swift](DroidDock/App/AppState.swift) 配对成功后自动选中新接入的无线伴侣设备。
  7. **Android 10 写存储权限与动态只读虚拟根目录**：[AndroidManifest.xml](AndroidCompanion/app/src/main/AndroidManifest.xml)、[MainActivity.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/ui/MainActivity.kt) 与 [AndroidStorageProvider.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/server/AndroidStorageProvider.kt) 补全 API 29 `WRITE_EXTERNAL_STORAGE` 与 `requestLegacyExternalStorage="true"` 声明及读写双授；相册只读模式改为 `buildVirtualMediaNodes` 动态聚合 `DCIM`、`Pictures`、`Movies` 等实际顶层媒体目录并按优先序排列。
  8. **前台服务安全停止与强杀磁贴同步**：[CompanionForegroundService.kt](AndroidCompanion/app/src/main/java/com/droiddock/companion/service/CompanionForegroundService.kt) 将 `stop(context)` 改为 `stopService` 避免后台启动限制异常，并在 `onDestroy()` 中触发快捷磁贴刷新。
- 验证与部署（2026-11-30 07:07）：
  - Android `./gradlew testDebugUnitTest assembleRelease`：[CompanionServerTest.kt](AndroidCompanion/app/src/test/java/com/droiddock/companion/CompanionServerTest.kt) **5/5** 通过（含新增 `Expect: 100-continue` 与动态虚拟根目录测试）；`dist/DroidDock-Companion.apk`（`3156202` 字节）`apksigner verify`（v2 scheme）通过，`aapt2` 验证合并清单包含 `WRITE_EXTERNAL_STORAGE (maxSdkVersion='29')` 与 `requestLegacyExternalStorage=true`。
  - Mac 端：`USBMTPTests` **15/15** 通过；`xcodebuild test` **39/39** 通过（含 [CompanionTests.swift](DroidDock/Tests/CompanionTests.swift) 新增 `HEAD` 探测、负值/超大 `Content-Length` 拦截、一次性口令轮换、下载取消 `CancellationError` 与 Token 轮换重挂载验证），0 Swift 编译警告；`import USBMTP` 仅限 `MTPProvider.swift`，`DroidDock/Device/Companion/*.swift` 0 强制解包。
  - 执行 [package-app.sh](scripts/package-app.sh) 生成带最新内嵌 APK 的 Release 包并校验 `dist/DroidDock-Companion.apk` 与内嵌 APK SHA-256 完全一致（`12dcd638ff8bb425a54bb0f4b287fa6557a1e7127b81a1d20e41dcdd5294cc76`），产出 `dist/DroidDock-0.2.1-arm64.dmg`（`4.9 MB` / `5100689` 字节，SHA-256 `09a6ab97093020051b36d7c9a8bb6b6e4a85a56a68b1bdc5eb111d6ec19647ae`）；覆盖更新并严格签名校验 `/Applications/DroidDock.app` 后已重启运行（PID `25030`），开发期临时缓存已清理。

### 2026-11-29 22:06 -- 新增 Android 伴生 App（`AndroidCompanion`）与 Mac 端三模式无线接入及并发缩略图改造
- 改动与新增：
  1. **Android 端伴生子工程（`AndroidCompanion/`，API 29--35）**：安装命令行 Android SDK（`platform-tools 37.0.3`、`platforms;android-35`、`build-tools;35.0.0`）与 `Gradle 8.13`，搭建零 GMS 依赖 Kotlin + Jetpack Compose 工程；实现基于 JDK `ServerSocket` + 协程的 8 接口并发 HTTP/1.1 引擎（`Bearer Token` 鉴权、`PathSandbox` 路径防穿越及 `+` 号兼容 RFC 3986 URL 解码、`Range` 分片读取、`.droiddock-part` 原子写入与媒体库扫描刷新）、`NsdManager`（`_droiddock._tcp.`）广播、带通知停止按钮的前台服务与控制中心 `TileService` 快捷磁贴、CameraX + `zxing-core` 二维码扫描配对及系统权限/电池优化引导单页 UI。
  2. **Mac 端 `Companion` 设备层与并发加速**：在 `FileProvider` / `DeviceSession` 新增 `supportsConcurrentThumbnails`，在 [ThumbnailPipeline.swift](DroidDock/Services/ThumbnailPipeline.swift) 为支持并发的伴生设备开放 `6` 路 LIFO 并发缩略图槽位（USB MTP 与 ADB 保持 `1` 路串行）；新增 `DroidDock/Device/Companion/`（[CompanionModels.swift](DroidDock/Device/Companion/CompanionModels.swift)、[CompanionClient.swift](DroidDock/Device/Companion/CompanionClient.swift)、[CompanionPairingService.swift](DroidDock/Device/Companion/CompanionPairingService.swift)、[CompanionProvider.swift](DroidDock/Device/Companion/CompanionProvider.swift)）接入 [AppState.swift](DroidDock/App/AppState.swift) 的 `CompositeDeviceBackend`，实现 Bonjour 自动发现、局域网 APK 分发页、扫码绑定、手动 IP 兜底与断线防抖。
  3. **三模式无线弹窗与打包嵌入**：更新 [WirelessPairingSheetView.swift](DroidDock/UI/WirelessPairingSheetView.swift) 将「伴生 App（推荐 · 全盘与相册）」作为默认无线模式并保留「浏览器快传」与「无线调试」；更新 [package-app.sh](scripts/package-app.sh) 自动将 `DroidDock-Companion.apk` 嵌入 `DroidDock.app/Contents/Resources/`；同步更新 [DroidDock-Dev-Spec.md](docs/DroidDock-Dev-Spec.md)、[AGENTS.md](AGENTS.md) 与 [.gitignore](.gitignore)。
- 验证与部署（2026-11-29 22:06）：
  - `USBMTP` 引入边界保持仅限 [MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)，非测试 `Companion` Swift 代码 0 `!` 强制解包。
  - Android 端 `./gradlew testDebugUnitTest assembleRelease`：**3/3** 通过（`CompanionServerTest`），R8 精简签名产出 `dist/DroidDock-Companion.apk`（`3.0 MB` / `3156146` 字节），`apksigner verify`（v2 scheme）通过。
  - Mac 端 `Packages/USBMTP` `swift test`：**15/15** 通过；`xcodebuild ... build test`：**37/37** 通过（含 [CompanionTests.swift](DroidDock/Tests/CompanionTests.swift) 4 项新增用例），0 Swift 编译器警告。
  - 执行 [package-app.sh](scripts/package-app.sh) 产出嵌入 APK 的 Release 安装包与 [DroidDock-0.2.1-arm64.dmg](dist/DroidDock-0.2.1-arm64.dmg)（`4.8 MB` / `5084314` 字节，SHA-256 `430d57ec45d419ca3e48cfb3d2af765d9aa06d3e4c41888376afaa210b2d0d8c`），`codesign --verify --deep --strict` 校验通过，已覆盖安装并启动 `/Applications/DroidDock.app`（PID `10153` 运行中），开发期构建缓存已清理。

### 2026-11-27 22:15 -- 升级至 `v0.2.1`（Build `3`）并发布 GitHub Release
- 变更与发版内容：
  1. **版本号与变更日志同步**：将 [project.pbxproj](DroidDock.xcodeproj/project.pbxproj) Debug/Release 的 `MARKETING_VERSION` 升至 `0.2.1`、`CURRENT_PROJECT_VERSION` 升至 `3`；更新 [CHANGELOG.md](CHANGELOG.md)、[AppUpdateService.swift](DroidDock/Services/AppUpdateService.swift) 的 `bundledHistory` 与默认回退版本号、更新 [README.md](README.md) 与 [README_EN.md](README_EN.md) 顶部版本徽章，并在 [AppUpdateTests.swift](DroidDock/Tests/AppUpdateTests.swift) 补充 `0.2.1` 内置历史断言。
  2. **Release 打包与校验**：执行 [scripts/package-app.sh](scripts/package-app.sh) 编译 Release `arm64` 应用、ad-hoc 签名与 `codesign --verify --deep --strict` 校验通过，`Info.plist` 实测为 `0.2.1`（`3`）；生成 `dist/DroidDock-0.2.1-arm64.dmg`（`3.0 MB` / `3129379` 字节）与 `.sha256`（`8d3ccd96fc8aa33e28302418032121f8cfafeb38a7bf046d8cd34a224e933d91`）。
  3. **GitHub Release 发布**：提交版本升级变更、推送 `v0.2.1` 附注标签并上传 `DroidDock-0.2.1-arm64.dmg` 与 `.dmg.sha256` 至 `https://github.com/HarmonyChang/droid-dock/releases/tag/v0.2.1`。
- 验证（2026-11-27 22:15）：
  - `USBMTP` 引入边界保持仅限 [MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)。
  - `Packages/USBMTP` `swift test`：**15/15** 通过；`xcodebuild ... build test`：**33/33** 通过（0 Swift 编译器警告）。

### 2026-11-27 21:54 -- 优化左下角存储展示与实时刷新、工具栏/传输队列布局并新增视频封面局部提取
- 改动与修复：
  1. **存储空间紧凑不换行与实时刷新**：[PathUtils.swift](DroidDock/Support/PathUtils.swift) 新增 `formatCompactStorage`（1 位小数并去 `.0`）；[SidebarView.swift](DroidDock/UI/SidebarView.swift) 将 `storageFooter` 调整为单行顶部（卷名 + 可用）+ 进度条 + 单行底部（已用/总计 + 百分比）防止 232 pt 边栏折行；[BrowserModel.swift](DroidDock/App/BrowserModel.swift) 与 [AppState.swift](DroidDock/App/AppState.swift) 新增 `refreshStorages()`，在目录增删、传输完成（即使停留在传输队列页）及传输进行中每 5 秒同步更新空间统计。
  2. **顶部工具栏与传输队列布局修复**：[BrowserToolbarView.swift](DroidDock/UI/BrowserToolbarView.swift) 为视图分段器添加 `.labelsHidden()` 与 `.fixedSize()` 消除“网格/列表”前多余截断文字；[TransferTrayView.swift](DroidDock/UI/TransferTrayView.swift) 将 `headerBar` 重构为两行清晰布局彻底解决“同名冲突”竖向折行。
  3. **远程视频首帧封面生成**：[FileProvider.swift](DroidDock/Device/FileProvider.swift)、[DeviceSession.swift](DroidDock/Device/DeviceSession.swift)、[MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)、[ADBProvider.swift](DroidDock/Device/ADB/ADBProvider.swift) 实现按偏移局部字节读取 `readPartial`；[ThumbnailPipeline.swift](DroidDock/Services/ThumbnailPipeline.swift) 新增 `RemoteVideoResourceLoader`（128 KB 块缓存、4 MB 预算上限、8 秒超时与取消清理）按需拉取 MP4/MOV/M4V/3GP 索引及首帧；[BrowserContentView.swift](DroidDock/UI/BrowserContentView.swift) 为列表行照片/视频同步显示缩略封面。
- 验证与部署（2026-11-27 21:54）：
  - 非测试代码 0 `!` 强制解包，`USBMTP` 引入边界保持干净。
  - `Packages/USBMTP` `swift test`：**15/15** 通过；`xcodebuild ... build test`：**33/33** 通过（0 Swift 编译警告，含新增 [MediaAndThumbnailTests.swift](DroidDock/Tests/MediaAndThumbnailTests.swift) 大视频局部拉取封面回归测试与 [BrowserAndDeviceTests.swift](DroidDock/Tests/BrowserAndDeviceTests.swift) 紧凑格式化及实时容量刷新测试）。
  - 执行 [scripts/package-app.sh](scripts/package-app.sh) 生成 Release 包体并替换 `/Applications/DroidDock.app`，清理开发缓存后 `codesign --verify --deep --strict` 校验通过，已启动运行（PID `90942`）。

### 2026-11-25 10:26 -- 新增中英文专业 README 文档（`README.md` / `README_EN.md`）
- 文档变更：
  - 新增 [README.md](README.md)（简体中文）与 [README_EN.md](README_EN.md)（English），均支持顶部中英文互跳开关，全面介绍纯 Swift `USBMTP`、十万级传输优化、相册与 EXIF 查看器、扫码快传与无线 ADB 双模连接、手机状态浮窗、GitHub Releases 自动升级、Ad-hoc 首次启动说明、构建测试命令、快捷键与项目分层结构。
  - 遵循仓库文档规范，仅描述 `v0.2.0` 已实现并验证的真实状态，未将未实现规划或待办写入 `README`。
- 验证（2026-11-25 10:26）：
  - 脚本校验通过：`README.md` 与 `README_EN.md` 各包含 `8` 处本地路径/截图链接，全部存在且可解析，且均无违规全角破折号。

### 2026-11-24 21:02 -- 升级至 `v0.2.0`：新增版本记录（CHANGELOG）与应用内 GitHub Releases 自动升级能力
- 新增能力：
  1. **版本记录体系**：新增 [CHANGELOG.md](CHANGELOG.md) 与内置历史 `ChangelogEntry.bundledHistory`（覆盖 `0.2.0`、`0.1.1`、`0.1.0`），并将 Xcode `MARKETING_VERSION` 升至 `0.2.0`（Build `2`）；[scripts/package-app.sh](scripts/package-app.sh) 自动读取版本号并同步生成 `.dmg.sha256` 校验文件。
  2. **零依赖自动升级服务**（[AppUpdateService.swift](DroidDock/Services/AppUpdateService.swift) ）：实现 `SemanticVersion` 解析、GitHub Releases 查询（`HarmonyChang/droid-dock`，404 尚未发版时优雅提示）、`URLSession` 后台流式下载并计算 `CryptoKit.SHA256`、`hdiutil attach` 自动挂载 `.dmg` 与 `codesign --verify --deep --strict` 验签、`Bundle.bundleIdentifier` 校验，以及带老版本备份与失败回滚机制的自替换重启脚本（明确拦截活跃传输期升级）。
  3. **版本与升级 UI 集成**（[AppUpdateSheetView.swift](DroidDock/UI/AppUpdateSheetView.swift)、[SidebarView.swift](DroidDock/UI/SidebarView.swift)、[DroidDockApp.swift](DroidDock/App/DroidDockApp.swift)、[MainWindowView.swift](DroidDock/UI/MainWindowView.swift)、[AppState.swift](DroidDock/App/AppState.swift) ）：菜单栏支持「检查更新… / 版本记录…」，边栏品牌区新增版本徽标与新版本高亮，应用启动后 3 秒（6 小时频控）按开关静默检查更新。
- 验证与部署（2026-11-24 21:02）：
  - 非测试代码 0 `!` 强制解包，`USBMTP` 引入边界保持干净。
  - `Packages/USBMTP` `swift test`：**15/15** 通过（0 警告）；`xcodebuild ... build test`：**31/31** 通过（0 Swift 编译器警告，含 [AppUpdateTests.swift](DroidDock/Tests/AppUpdateTests.swift) 4 项新增用例）。
  - 执行 [scripts/package-app.sh](scripts/package-app.sh) 生成 [dist/DroidDock-0.2.0-arm64.dmg](dist/DroidDock-0.2.0-arm64.dmg)（2.9 MB）与 `.sha256`，替换 `/Applications/DroidDock.app` 并清理 `dist/DroidDock.app` 与临时目录，签名校验与版本号（`0.2.0` Build `2`）验证通过，已启动 `/Applications/DroidDock.app`（PID `5270` 运行中）。

### 2026-11-24 20:25 -- 新增手机状态与详情展示（电量、网络方式、系统与链路信息）并安全隔离测试宿主
- 改动与功能：
  1. **测试宿主 USB 隔离**：[DroidDockApp.swift](DroidDock/App/DroidDockApp.swift) 在 `.task` 入口校验 `XCTestConfigurationFilePath == nil`，运行单元测试期间不启动 `AppState` / `MTPDeviceBackend`，彻底避免抢占运行中应用的 USB 连接。
  2. **USB MTP 状态与速率扩展**：[MTPCodec.swift](Packages/USBMTP/Sources/USBMTP/MTPCodec.swift)、[MTPSession.swift](Packages/USBMTP/Sources/USBMTP/MTPSession.swift)、[IOUSBHostTransport.swift](Packages/USBMTP/Sources/USBMTP/IOUSBHostTransport.swift) 新增标准 `GetDevicePropValue`（`0x1015`）与 `BatteryLevel`（`0x5001`）查询能力，解析 `devicePropertiesSupported`，并从 IORegistry 读取 `USBSpeed` 生成 USB 链路速率描述。
  3. **跨协议状态模型与采集**：[FileProvider.swift](DroidDock/Device/FileProvider.swift)、[DeviceSession.swift](DroidDock/Device/DeviceSession.swift)、[MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)、[ADBProvider.swift](DroidDock/Device/ADB/ADBProvider.swift) 新增 `DeviceStatusInfo`；USB MTP 模式按能力安全探测电池电量与 USB 速率；无线 ADB 模式单次轻量级 `shell` 命令综合读取电量/充放电状态/电池温度、`Android` 版本、Wi-Fi 与 SSID / 5G / 4G / 3G / 无网络状态及局域网 IPv4。
  4. **边栏状态胶囊、详情浮窗与传输保护**：[AppState.swift](DroidDock/App/AppState.swift) 增加设备就绪时拉取、60s 定时刷新（传输活跃时自动跳过）及断线/锁屏自动清理；[SidebarView.swift](DroidDock/UI/SidebarView.swift) 新增紧凑电量/网络/USB 链路胶囊与 `DeviceDetailsPopoverView` 详情浮窗（含点击复制 IP 与序列号、存储概览、手动刷新按钮）；[DiagnosticsService.swift](DroidDock/Support/DiagnosticsService.swift) 同步写入设备状态摘要。
- 验证（2026-11-24 20:25）：
  - 非测试代码 0 `!` 强制解包，`USBMTP` 边界未越界。
  - `Packages/USBMTP` `swift test`：**15/15** 全部通过（0 警告，新增 `testDeviceInfoParsesDevicePropertiesSupported` 与 `testBatteryLevelReadsValidAndHandlesUnsupported`）。
  - `xcodebuild -project DroidDock.xcodeproj -scheme DroidDock -destination 'platform=macOS,arch=arm64' build test`：**27/27** 全部通过（0 Swift 编译器警告，在 [FakeFileProvider.swift](DroidDock/Tests/FakeFileProvider.swift) 与 [BrowserAndDeviceTests.swift](DroidDock/Tests/BrowserAndDeviceTests.swift) 新增 `testADBParseDeviceStatusWiFiAndCharging`、`testADBParseDeviceStatusCellular5GAndDischarging`、`testAppStateRefreshesAndClearsDeviceStatus`）。
- 部署（2026-11-24 20:52）：
  - 确认用户 40 GB 传输完成后，执行 `scripts/package-app.sh` 生成 Release 构建与 2.7 MB [dist/DroidDock-0.1.0-arm64.dmg](dist/DroidDock-0.1.0-arm64.dmg)，更新 `/Applications/DroidDock.app` 并清理 `dist/DroidDock.app` 与 `/tmp/droiddock-release-build`，`codesign --verify --deep --strict /Applications/DroidDock.app` 通过；已重启 `/Applications/DroidDock.app`（PID `99869` 运行中）。

### 2026-11-24 19:33 -- 修复 40 GB / 15 万文件目录上传首屏假死、中途 USB ZLP 卡死与误报断开问题
- 根因定位：
  1. **USB High-Speed 512 字节对齐缺少 ZLP + 超时误判为永久断线**：OnePlus 真机 USB 2.0 Bulk-OUT 端点 `wMaxPacketSize = 512`。当 MTP 发送容器总长度（12 字节头 + Payload）恰好是 512 的整数倍时（例如上传 500 B 或 65,524 B 文件，平均每约 512 个文件必中一次，实测第 40 个文件命中），Android `MtpFfsHandle::receiveFile` 会一直阻塞等待 Zero-Length Packet（ZLP），触发原先 10s I/O 超时后，[MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift) 将超时错误映射为 `.disconnected`，引发 [DeviceManager.swift](DroidDock/Device/DeviceManager.swift) `markDisconnected` 直接清空连接，`TransferQueue` 将剩余 155,336 项一次性全部标为失败；同时 `MTPDeviceBackend.refresh()` 未淘汰已失效的 `.ready` 句柄，导致无法自动恢复。
  2. **入队与 UI 更新 $O(N^2)$ 假死**：原先 `TransferQueue.enqueueUploads` 在启动传输前同步递归遍历 155,375 个文件，未给出任何“扫描中”状态；`scheduleNextIfNeeded`、进度更新与 `buildSnapshot` 每 80 ms 复制/扫描全部 15 万条 `TransferTask`，`TransferModel.overallProgress` 与 `TransferTrayView` 每帧全量扫描并过滤数组。
  3. **目录轮询与后台抢占风暴**：每个文件上传前均重复逐级 `ensureRemoteDirectory` + `session.list`（15 万文件产生 60 万+ 次 MTP 往返），且每传完 1 个文件就触发一次 `browser.reload()`。
- 核心修复：
  1. **USB ZLP 与错误恢复**：[IOUSBHostTransport.swift](Packages/USBMTP/Sources/USBMTP/IOUSBHostTransport.swift)、[MTPSession.swift](Packages/USBMTP/Sources/USBMTP/MTPSession.swift)、[MTPCodec.swift](Packages/USBMTP/Sources/USBMTP/MTPCodec.swift) 补发 512 B/MPS 边界 ZLP、超时放宽至 30s/60s 并细分 `.timeout` / `.busy`；[FileProvider.swift](DroidDock/Device/FileProvider.swift)、[DeviceManager.swift](DroidDock/Device/DeviceManager.swift)、[MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift) 保留瞬时超时重试机会并实现 `invalidateAndReconnect` 强制重建失效连接。
  2. **10 万级队列流畅架构**：[TransferQueue.swift](DroidDock/Services/TransferQueue.swift) 改为后台 `AsyncStream` 每批 500 项流式扫盘 + 即时启动传输；全路径替换为 `taskIndexByID` 字典、`queueSearchCursor` 游标、增量 `settledBytes`/`totalPlannedBytes`、`ensuredDirectories` 与 `cachedRemoteDirectories` 目录缓存；快照 10 Hz 节流且超 400 条自动窗口化为 300 条重点条目；整批上传完毕后再触发 1 次 `browser.reload()`。
  3. **UI 状态反馈与防休眠**：[TransferModel.swift](DroidDock/App/TransferModel.swift) 与 [TransferTrayView.swift](DroidDock/UI/TransferTrayView.swift) 增加 `isPreparing` / 扫描实时计数展示，通过 `ProcessInfo.processInfo.beginActivity` 在传输期间防止 App Nap 与系统空闲休眠；[AppState.swift](DroidDock/App/AppState.swift)、[BrowserModel.swift](DroidDock/App/BrowserModel.swift)、[ThumbnailPipeline.swift](DroidDock/Services/ThumbnailPipeline.swift) 在传输期间暂停后台缩略图 USB 拉取。
- 验证（2026-11-24 19:33）：
  - 非测试代码（除 Apple `QLPreviewPanelDataSource` 协议签名外）零 `!` 强制解包，`USBMTP` 仅在 `DroidDock/Device/MTP/` 引入。
  - `Packages/USBMTP` `swift test`：**13/13** 全部通过（0 警告，含新增 `testUploadObjectSendsZLPOnMaxPacketSizeBoundary` 覆盖 500 B / 65,524 B ZLP 发送）。
  - `xcodebuild -project DroidDock.xcodeproj -scheme DroidDock -destination 'platform=macOS,arch=arm64' build test`：**24/24** 全部通过（0 Swift 编译器警告，含新增 `testUploadDirectoryCachesRemoteListingsAndCompletesBatch` 与 `testLargeBatchUploadWindowingAndCompletion` 500 文件窗口化测试）。
  - 执行 `scripts/package-app.sh` 生成 Release 构建与 [dist/DroidDock-0.1.0-arm64.dmg](dist/DroidDock-0.1.0-arm64.dmg)，部署更新 `/Applications/DroidDock.app` 并清理多余 `.app` 构建副本，`codesign --verify --deep --strict /Applications/DroidDock.app` 通过；已启动 `/Applications/DroidDock.app`（PID `58945` 运行中）。

### 2026-11-17 21:31 -- 修复真机双击看图模糊、新增右上角照片信息卡片，并优化相册滑动缩略图加载速度
- 根因与修复（根据真机实测反馈）：
  1. **双击看图高清化与防管道失步**：
     - [Packages/USBMTP/Sources/USBMTP/MTPSession.swift](Packages/USBMTP/Sources/USBMTP/MTPSession.swift)：修复 `withTransactionLock` 取消唤醒后未接力下一等待者的隐患；在 `downloadObject` 对 ≤ 8 MB 事务取消时先静默排空当前数据与末尾 12 字节 Response 容器再抛出 `CancellationError`，防止半截响应污染后续原图与缩略图指令。
     - [DroidDock/Services/ThumbnailPipeline.swift](DroidDock/Services/ThumbnailPipeline.swift) + [DroidDock/App/BrowserModel.swift](DroidDock/App/BrowserModel.swift)：打开预览时通过 `setPreviewPrioritized(true)` 优先抢占设备带宽（自动暂停后台缩略图设备 I/O），提供 `previewProgress` 实时进度、瞬时错误自动重试 1 次、后台 6144 px（含 EXIF 方向矫正）高清预解码，以及相邻照片 250 ms 静默预取；[DroidDock/UI/PhotoPreviewView.swift](DroidDock/UI/PhotoPreviewView.swift) 开启 `.interpolation(.high)` 与 `.antialiased(true)`，并在原图失败时给出明确提示与「重新加载」按钮（不静默停留在模糊缩略图）。
  2. **右上角照片信息卡片（`PhotoMetadataOverlayCard`）**：
     - 在 [DroidDock/App/BrowserModel.swift](DroidDock/App/BrowserModel.swift) 新增 `PhotoMetadata` 与 `ImageIO` EXIF 解析，提取真实宽高（已按 EXIF 方向 5–8 校正横竖屏）、百万像素、文件大小与格式、相机与镜头型号、等效焦距 / 光圈 / 快门 / ISO / 曝光补偿、拍摄时间、色彩配置、GPS 坐标与设备内路径。
     - 在 [DroidDock/UI/PhotoPreviewView.swift](DroidDock/UI/PhotoPreviewView.swift) 查看器右上角展示半透明磨砂信息浮窗，顶部工具栏同步提供「信息」显示开关。
  3. **相册网格滑动缩略图提速**：
     - [DroidDock/Device/DeviceSession.swift](DroidDock/Device/DeviceSession.swift) 与 [DroidDock/Device/MTP/MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)：在 `DeviceSession.run` 入口校验任务取消避免已滑出单元格占用 USB 通道；为 `MTPFileProvider` 增加 `objectInfoCache`；对无原生 `GetThumb` 的照片通过 `GetPartialObject` 读取前 128 KB 仅提取内嵌 EXIF 缩略图。
     - [DroidDock/Services/ThumbnailPipeline.swift](DroidDock/Services/ThumbnailPipeline.swift) 与 [DroidDock/UI/BrowserContentView.swift](DroidDock/UI/BrowserContentView.swift)：设备缩略图排队改为 LIFO 栈（滑停后当前视口最新图片优先加载）；增加后台已解码 `SendableImageCache` 并在网格使用独立 `NodeThumbnailView` 组件，消除单张缩略图回写触发全表重绘与主线程 JPEG 解码；同步将 [docs/DroidDock-Dev-Spec.md](docs/DroidDock-Dev-Spec.md) 更新。
- 验证（2026-11-17 21:31）：
  - 非测试代码（除 Apple `QLPreviewPanelDataSource` 协议签名外）零 `!` 强制解包，`USBMTP` 仅在 `DroidDock/Device/MTP/` 引入。
  - `Packages/USBMTP` `swift test`：0 警告，**12/12** 通过。
  - `xcodebuild -project DroidDock.xcodeproj -scheme DroidDock -destination 'platform=macOS,arch=arm64' build test`：0 Swift 编译器/链接器警告，**22/22** 用例全部通过（含新增 `testPhotoPreviewDecodesHighResOriginalAndExtractsEXIFMetadata`）。
  - 执行 `scripts/package-app.sh`：Release 构建、`codesign --verify --deep --strict` 校验与 DMG 打包通过，更新 [dist/DroidDock.app](dist/DroidDock.app) 与 2.6 MB [dist/DroidDock-0.1.0-arm64.dmg](dist/DroidDock-0.1.0-arm64.dmg)；已重启 [dist/DroidDock.app](dist/DroidDock.app)（PID `53776` 运行中）。

### 2026-11-17 10:20 -- 扫码快传支持文件夹与相册预览、清空编译警告并完成代码提交
- 扫码快传体验增强（[DroidDock/Services/QuickDropWebServer.swift](DroidDock/Services/QuickDropWebServer.swift)、[DroidDock/UI/WirelessPairingSheetView.swift](DroidDock/UI/WirelessPairingSheetView.swift)）：
  1. **文件夹双向收发**：Mac 侧支持选择或拖入整个文件夹，递归统计文件数与总容量并提取最多 120 个媒体条目；手机网页点击文件夹可经 `/usr/bin/ditto` 后台生成并缓存 ZIP 流式下载；手机侧新增「选文件夹」（`webkitdirectory`），上传自动携带合法化校验后的 `subpath` 在 Mac `下载 / DroidDock-快传` 下还原目录层级。
  2. **相册预览与大图/视频灯箱**：新增 `/api/thumb/<mediaID>`（ImageIO / `AVAssetImageGenerator` 生成 320 px JPEG 并内存缓存）与支持 HTTP `Range` 分片的 `/api/media/<mediaID>` 接口；手机端支持选图即时缩略图预览、Mac 投送内容 3 列相册网格及全屏滑屏/切换灯箱预览；Mac 端接收列表为图片显示 64 px 异步微缩图并提供 Quick Look「预览」与「访达」按钮。
  3. **并发隔离优化**：为每个接入的 `QuickDropConnectionHandler` 分配独立串行队列，避免多缩略图并发加载与大文件传输互相阻塞，并清理未使用的 `stateQueue` 变量消除编译警告。
- 仓库配置与规格同步：更新 [.gitignore](.gitignore) 排除 `dist/` 与 `.tmp/`；同步更新 [docs/DroidDock-Dev-Spec.md](docs/DroidDock-Dev-Spec.md)。
- 验证（2026-11-17 10:20）：
  - 非测试代码（除 Apple `QLPreviewPanelDataSource` 协议方法签名外）零 `!` 强制解包；`USBMTP` 仅在 `DroidDock/Device/MTP/` 引入。
  - `Packages/USBMTP` `swift test`：0 警告，**12/12** 通过。
  - `xcodebuild -project DroidDock.xcodeproj -scheme DroidDock -destination 'platform=macOS,arch=arm64' build test`：0 Swift 编译器/链接器警告，**21/21** 用例全部通过（含新增文件夹 ZIP、JPEG 缩略图、原图读取及 `subpath` 嵌套上传端到端回路验证）。
  - 执行 `scripts/package-app.sh`：Release 构建、`codesign --verify --deep --strict` 校验与 DMG 打包通过，更新 [dist/DroidDock.app](dist/DroidDock.app) 与 2.5 MB [dist/DroidDock-0.1.0-arm64.dmg](dist/DroidDock-0.1.0-arm64.dmg)；已重启 [dist/DroidDock.app](dist/DroidDock.app)（PID `15286` 运行中）。

### 2026-11-17 09:57 -- 二次代码 Review 修复 `QuickDropWebServer` 连接生命周期并补齐真实 TCP 端到端单测
- 问题定位与修复（[DroidDock/Services/QuickDropWebServer.swift](DroidDock/Services/QuickDropWebServer.swift)）：
  1. **修复连接处理器被提前释放的关键 Bug**：原 `NWListener.newConnectionHandler` 创建 `QuickDropConnectionHandler` 后未保留强引用，而 `connection.stateUpdateHandler` / `connection.receive` 均使用 `[weak self]`，导致闭包返回后处理器立刻被释放、手机扫码请求无响应。现于 `QuickDropServerSnapshotBox` 新增线程安全 `activeHandlers` 注册表持有每个连接直至 `closeConnection()` 或 `stop()` 调用 `cancelAllHandlers()` 统一释放，并确保队列隔离与幂等关闭。
  2. **补充 HTTP 边界处理**：`GET /favicon.ico` 放行返回 `204 No Content`，避免手机浏览器拉取图标产生 403；`POST /api/upload` 强制校验 `Content-Length` 请求头缺失则返回 `411 Length Required`；同步将 `token` 公开为 `private(set) var` 便于端到端单测校验。
- 新增真实回路单测（[DroidDock/Tests/BrowserAndDeviceTests.swift](DroidDock/Tests/BrowserAndDeviceTests.swift)）：
  - 新增 `testQuickDropWebServerEndToEndUploadAndDownload`，通过真实 `URLSession` 访问 `http://127.0.0.1:<port>` 验证：未鉴权 `403`、`/favicon.ico` `204`、`GET /?t=<token>`、`/api/shared`、96 KB 分块流式下载 `/api/download/<id>` 与 98 KB 分块上传 `POST /api/upload` 原子落盘（无 `.droiddock-part` 残留）。
- 验证（2026-11-17 09:57）：
  - 非测试代码（除 Apple `QLPreviewPanelDataSource` 协议方法签名外）零 `!` 强制解包；`USBMTP` 仅在 `DroidDock/Device/MTP/` 引入。
  - `Packages/USBMTP` `swift test`：0 警告，**12/12** 通过。
  - `xcodebuild -project DroidDock.xcodeproj -scheme DroidDock -destination 'platform=macOS,arch=arm64' build test`：0 编译器/链接器警告，**21/21** 用例全部通过。
  - 执行 `scripts/package-app.sh`：Release 构建、`codesign --verify --deep --strict` 校验与 DMG 打包通过，更新 [dist/DroidDock.app](dist/DroidDock.app) 与 2.4 MB [dist/DroidDock-0.1.0-arm64.dmg](dist/DroidDock-0.1.0-arm64.dmg)；已重启 [dist/DroidDock.app](dist/DroidDock.app)（PID `13620` 运行中）。

### 2026-11-17 09:49 -- Review 问题全量修复 + 新手默认「扫码快传模式」与无线调试开启教程
- 修复 Review 发现的 4 处边界问题：
  1. **防大目录参数长度溢出**：修改 [DroidDock/Device/ADB/ADBProvider.swift](DroidDock/Device/ADB/ADBProvider.swift) 的 `list(dir:storage:)`，将 `stat ... <dir>/*` 改为 `find <dir> -mindepth 1 -maxdepth 1 ! -name '.*' -exec stat ... {} +`。
  2. **防无线/有线大图视频缩略图兜底拉取超大原片**：修改 [DroidDock/Services/ThumbnailPipeline.swift](DroidDock/Services/ThumbnailPipeline.swift)，新增 `maxFallbackPhotoBytes`（50 MB）与 `maxFallbackVideoBytes`（30 MB）限制，超出上限的文件不再为生成缩略图拉取完整文件。
  3. **无线设备重名去重**：更新 [DroidDock/Device/ADB/ADBClient.swift](DroidDock/Device/ADB/ADBClient.swift) 的 `parseDevicesList`，对同时出现 `IP:Port` 与 `mDNS _adb-tls-connect._tcp` 的同一设备按 `(model, device)` 去重，优先保留在线与 mDNS 会话。
  4. **高清大图与 Quick Look 缓存自动清理**：更新 [DroidDock/App/BrowserModel.swift](DroidDock/App/BrowserModel.swift)，为 `~/Library/Caches/com.droiddock.app/PreviewCache` 增加 512 MB 自动淘汰。
- 新增新手默认「扫码快传模式」与多品牌无线调试开启教程：
  - 新增 [DroidDock/Services/QuickDropWebServer.swift](DroidDock/Services/QuickDropWebServer.swift) 并注入 [DroidDock/App/AppState.swift](DroidDock/App/AppState.swift)：Mac 端启动纯 Swift 局域网 HTTP 传图/文件服务，带一次性口令与防覆盖原子落盘，手机系统相机/微信/浏览器扫码即传且不断网。
  - 更新 [DroidDock/UI/WirelessPairingSheetView.swift](DroidDock/UI/WirelessPairingSheetView.swift)：默认首屏展示「扫码快传（推荐新手 · 免设置）」（含手机传 Mac、拖放文件投送到手机与快速在访达查看）；顶部可切换至「无线调试（全盘管理）」，并附一加/OPPO、小米、vivo/三星分步开启「开发者选项 → 无线调试」指引。
  - 更新 [DroidDock.xcodeproj/project.pbxproj](DroidDock.xcodeproj/project.pbxproj)、[DroidDock/Tests/BrowserAndDeviceTests.swift](DroidDock/Tests/BrowserAndDeviceTests.swift)、[DroidDock/Tests/MediaAndThumbnailTests.swift](DroidDock/Tests/MediaAndThumbnailTests.swift) 与 [docs/DroidDock-Dev-Spec.md](docs/DroidDock-Dev-Spec.md)。
- 验证（2026-11-17 09:49）：
  - 非测试代码零 `!` 强制解包，`USBMTP` 仅在 `DroidDock/Device/MTP/` 引入。
  - `Packages/USBMTP` `swift build && swift test`：0 警告，**12/12** 通过。
  - `xcodebuild -project DroidDock.xcodeproj -scheme DroidDock -destination 'platform=macOS,arch=arm64' build test`：0 编译器/链接器警告，**20/20** 用例全部通过。
  - 执行 `scripts/package-app.sh`：Release 构建与 `codesign --verify --deep --strict` 校验通过，更新 [dist/DroidDock.app](dist/DroidDock.app) 与 2.4 MB [dist/DroidDock-0.1.0-arm64.dmg](dist/DroidDock-0.1.0-arm64.dmg)；已启动 Release 版 `DroidDock.app`（PID `12838` 运行中）。

### 2026-11-17 08:42 -- M5（第二阶段）同网无线 ADB 自动发现、扫码/配对码连接与双模后端融合
- 方案选型结论与用户关切验证：
  - 采用「同网 mDNS 自动发现 + 扫码/配对码首次绑定（Android 系统无线调试）」路线：手机无需安装任何 App，首次在同局域网扫码后完成 TLS 密钥信任；后续在同一 Wi-Fi 开启无线调试即可自动发现并重连。二维码（`WIFI:T:ADB;S:...;P:...;;`）仅携带局域网配对服务标识与一次性口令，不切换 Wi-Fi 热点，手机可继续正常上网。
- 实现详情：
  - 安装官方 Android `platform-tools`（`adb` 37.0.1-15733141）至 `~/Library/Application Support/com.droiddock.app/platform-tools/adb`，并新增 [DroidDock/Device/ADB/ADBClient.swift](DroidDock/Device/ADB/ADBClient.swift)（内置洁净 Mac 一键在线下载安装 `platform-tools`、超时与任务取消控制）。
  - 新增 [DroidDock/Device/ADB/ADBDiscoveryService.swift](DroidDock/Device/ADB/ADBDiscoveryService.swift)：通过 `NetServiceBrowser` 监听 `_adb-tls-connect._tcp.` 与 `_adb-tls-pairing._tcp.`，用 CoreImage 生成官方扫码配对二维码并在同网检测到手机扫码请求时自动执行 `adb pair` + `adb connect`。
  - 新增 [DroidDock/Device/ADB/ADBProvider.swift](DroidDock/Device/ADB/ADBProvider.swift) 并扩展 [DroidDock/Device/FileProvider.swift](DroidDock/Device/FileProvider.swift)、[DroidDock/Device/DeviceManager.swift](DroidDock/Device/DeviceManager.swift)：实现 `ADBFileProvider`（完整支持存储探测、`list`、`listMedia`、流式 `pull`/`push` 传输、删除、建目录、Android 媒体库广播刷新）与 `ADBDeviceBackend`（同网已配对设备自动发现重连），通过 `CompositeDeviceBackend` 与 USB MTP 无缝共存切换。
  - 新增 [DroidDock/UI/WirelessPairingSheetView.swift](DroidDock/UI/WirelessPairingSheetView.swift) 并更新 [DroidDock/App/AppState.swift](DroidDock/App/AppState.swift)、[DroidDock/UI/SidebarView.swift](DroidDock/UI/SidebarView.swift)、[DroidDock/UI/BrowserContentView.swift](DroidDock/UI/BrowserContentView.swift)、[DroidDock/UI/MainWindowView.swift](DroidDock/UI/MainWindowView.swift)、[DroidDock/App/DroidDockApp.swift](DroidDock/App/DroidDockApp.swift)、[DroidDock.xcodeproj/project.pbxproj](DroidDock.xcodeproj/project.pbxproj) 与 [DroidDock/Tests/BrowserAndDeviceTests.swift](DroidDock/Tests/BrowserAndDeviceTests.swift)。
  - 同步更新 [docs/DroidDock-Dev-Spec.md](docs/DroidDock-Dev-Spec.md)。
- 验证（2026-11-17 08:42）：
  - 非测试代码零 `!` 强制解包，`USBMTP` 仅在 `DroidDock/Device/MTP/` 引入。
  - `cd Packages/USBMTP && swift build && swift test`：0 警告通过，**12/12** 用例全部通过。
  - `xcodebuild -project DroidDock.xcodeproj -scheme DroidDock -destination 'platform=macOS,arch=arm64' build test`：0 编译器/链接器警告，**19/19** 用例全部通过（含新增 `testCompositeBackendMergesUSBAndWiFiDevices` 与 `testWirelessADBParsingAndQRPayload`）。
  - 执行 `scripts/package-app.sh`：Release 构建通过，`codesign --verify --deep --strict` 通过，产出 [dist/DroidDock.app](dist/DroidDock.app) 与 2.4 MB [dist/DroidDock-0.1.0-arm64.dmg](dist/DroidDock-0.1.0-arm64.dmg)；已启动 Release 版 `DroidDock.app`（PID `8929` 运行中）。

### 2026-11-17 06:59 -- M4 品牌 Logo/图标、连接防误报、查看器左右方向键切图、诊断日志导出与 DMG 分发打包
- 修复使用中发现的 3 个关键体验问题：
  1. **补全应用 Logo 与 macOS 图标集**：新增 [DroidDock/Resources/Assets.xcassets/AppIcon.appiconset](DroidDock/Resources/Assets.xcassets/AppIcon.appiconset/Contents.json)（16x16 至 512x512@2x 全尺寸 PNG）与 [DroidDock/UI/BrandLogoView.swift](DroidDock/UI/BrandLogoView.swift)，在 [DroidDock/App/DroidDockApp.swift](DroidDock/App/DroidDockApp.swift) 启动时设置 `applicationIconImage`，并在 [DroidDock/UI/SidebarView.swift](DroidDock/UI/SidebarView.swift) 顶部与未连接引导卡片呈现品牌标志。
  2. **解决刚插线误报「尚未开放文件权限」提示**：更新 [DroidDock/Device/MTP/MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)（新增 `pendingRescan` 避免热插拔并发丢失、`fetchStoragesWithWarmup` 在会话初建 ~1.2 秒窗口内重试与会话重开、`watchLockedDevice` 自动恢复）与 [DroidDock/App/BrowserModel.swift](DroidDock/App/BrowserModel.swift)（启动 `lockedRetryTask` 持续轮询并自动恢复就绪），并在 [DroidDock/UI/BrowserContentView.swift](DroidDock/UI/BrowserContentView.swift) 给出自动轮询提示与「立即重试」按钮。
  3. **修复查看图片时左右方向键切图**：在 [DroidDock/UI/MainWindowView.swift](DroidDock/UI/MainWindowView.swift) 中当 `previewingNode != nil` 时优先捕获 `←` / `→` / `Esc` / `Space` 事件而不受背后搜索框历史焦点阻塞；在 [DroidDock/UI/PhotoPreviewView.swift](DroidDock/UI/PhotoPreviewView.swift) 打开查看器时释放搜索框焦点，补充常驻左右翻页箭头与底部页码切图栏；同步优化 `InteractionNSView.mouseDown` 点击网格时释放输入框焦点。
- 完成 M4 收尾、诊断与分发：
  - 新增 [DroidDock/Support/DiagnosticsService.swift](DroidDock/Support/DiagnosticsService.swift)（导出设备状态、传输队列摘要与进程内 `OSLogStore` 日志）并在菜单栏增加「设备与诊断」入口。
  - 新增 [scripts/package-app.sh](scripts/package-app.sh) 与 [DroidDock.xcodeproj/project.pbxproj](DroidDock.xcodeproj/project.pbxproj) 资源编译配置：自动构建 Release `DroidDock.app`、`codesign` 深度签名校验、打包 `dist/DroidDock-0.1.0-arm64.dmg`（2.1 MB）并预留公证参数。
  - 扩展 [DroidDock/Tests/BrowserAndDeviceTests.swift](DroidDock/Tests/BrowserAndDeviceTests.swift) 与 [DroidDock/Tests/MediaAndThumbnailTests.swift](DroidDock/Tests/MediaAndThumbnailTests.swift)，新增空存储自动恢复及左右切图边界验证。
- 验证（2026-11-17 06:59）：
  - 非测试代码零 `!` 强制解包，`USBMTP` 仅在 `DroidDock/Device/` 引入；`Packages/USBMTP` `swift build && swift test` **12/12** 通过。
  - `xcodebuild -project DroidDock.xcodeproj -scheme DroidDock -destination 'platform=macOS,arch=arm64' build test`：0 编译器/链接器警告，**17/17** 用例全部通过。
  - 执行 `scripts/package-app.sh`：Release 构建通过，`codesign --verify --deep --strict` 通过，生成 [dist/DroidDock.app](dist/DroidDock.app)（含 `AppIcon.icns` 与 `Assets.car`）及 [dist/DroidDock-0.1.0-arm64.dmg](dist/DroidDock-0.1.0-arm64.dmg)（2.1 MB）；已启动 Release 版 `DroidDock.app`（PID `5077` 运行中）。

### 2026-11-16 23:41 -- M3 SQLite 媒体索引、320 px 缩略图流水线与双击放大图片查看器
- 新增系统 `SQLite3` 持久化媒体索引：
  - 新增 [DroidDock/Services/MediaIndexStore.swift](DroidDock/Services/MediaIndexStore.swift)：在 `~/Library/Caches/com.droiddock.app/media_index.sqlite3` 维护 `media_index(device, storage, node_id, path, name, size, mtime, kind)`，支持设备重连先读本地缓存秒开列表、真机扫描后事务增量同步，以及删除条目同步清理。
- 新增四级 320 px 缩略图流水线：
  - 新增 [DroidDock/Services/ThumbnailPipeline.swift](DroidDock/Services/ThumbnailPipeline.swift)：按 `NSCache` 内存 → `~/Library/Caches/com.droiddock.app/Thumbnails` 磁盘（SHA-1 键值 `sha1(deviceID|storage|path|size|mtime)`，默认 2 GB 上限按修改时间 LRU 淘汰）→ 设备原生 `GetThumb` → 流式下载临时文件后使用 ImageIO / `AVAssetImageGenerator`（按 `min(4, 核心数)` 并发限制）生成最长边 `320 px` JPEG 缩略图。
  - 在 [DroidDock/App/BrowserModel.swift](DroidDock/App/BrowserModel.swift) 接入索引缓存与缩略图流水线，并在单元格滚出视口取消时不误标失败。
- 新增双击放大图片查看器与系统 Quick Look 预览：
  - 新增 [DroidDock/UI/PhotoPreviewView.swift](DroidDock/UI/PhotoPreviewView.swift)：包含 `PhotoLightboxView`（支持双击图片在 `1.0x ↔ 2.5x` 间平滑放大/还原、工具栏按钮与百分比徽标缩放、双指捏合 `1.0x–4.0x`、放大后拖拽平移与边界约束、左右按钮/方向键翻页、`Esc` 关闭，以及无感知原图后台下载）与基于 `QLPreviewPanel` 的 `QuickLookController`。
  - 更新 [DroidDock/UI/BrowserContentView.swift](DroidDock/UI/BrowserContentView.swift) 与 [DroidDock/UI/MainWindowView.swift](DroidDock/UI/MainWindowView.swift)：双击或右键「查看图片 / 快速预览」或按空格键即可预览，且输入框聚焦时不误截空格键。
  - 更新 [DroidDock/Support/Logger.swift](DroidDock/Support/Logger.swift)、[DroidDock/Tests/FakeFileProvider.swift](DroidDock/Tests/FakeFileProvider.swift)、[DroidDock.xcodeproj/project.pbxproj](DroidDock.xcodeproj/project.pbxproj)，新增 [DroidDock/Tests/MediaAndThumbnailTests.swift](DroidDock/Tests/MediaAndThumbnailTests.swift)，并同步更新 [docs/DroidDock-Dev-Spec.md](docs/DroidDock-Dev-Spec.md)。
- 验证（2026-11-16 23:41）：
  - 全非测试代码零 `!` 强制解包，`USBMTP` 仅在 `DroidDock/Device/` 引入；`Packages/USBMTP` `swift build && swift test` 12/12 通过，0 警告。
  - `xcodebuild -project DroidDock.xcodeproj -scheme DroidDock -destination 'platform=macOS,arch=arm64' build test`：0 编译器/链接器警告，**17/17** 用例全部通过（`BrowserAndDeviceTests` 7 项、`MediaAndThumbnailTests` 4 项、`TransferTests` 6 项）。
  - 已重启构建产物 `DroidDock.app`（PID `89789` 运行中）。

### 2026-11-16 23:16 -- M2 Mac ↔ Android 双向传输、队列状态机、悬浮托盘与拖拽全量落地
- 扩展 `Packages/USBMTP` 写与流式传输能力：
  - 修改 [Packages/USBMTP/Sources/USBMTP/MTPCodec.swift](Packages/USBMTP/Sources/USBMTP/MTPCodec.swift)：新增常用错误响应码常量、`ByteWriter.string(_:)`、`MTPObjectInfo.inferFormat` 与 `encodeForSend`。
  - 修改 [Packages/USBMTP/Sources/USBMTP/MTPSession.swift](Packages/USBMTP/Sources/USBMTP/MTPSession.swift)：增加 FIFO `withTransactionLock` 防止浏览/缩略图与传输并发交错损坏 USB 管道；实现 `executeWithData`、分块流式 `downloadObject`、`SendObjectInfo` + `SendObject`（12 字节数据头与首包合并按 64 KB 对齐写出）流式 `uploadObject`、`makeDirectory`（Association `0x3001`）与 `deleteObject`。
  - 扩充 [Packages/USBMTP/Tests/USBMTPTests/MTPCodecTests.swift](Packages/USBMTP/Tests/USBMTPTests/MTPCodecTests.swift)：新增编码往返、分块流式下载、64 KB 首包合并上传及新建目录/删除测试。
- 完成 `MTPFileProvider`、`TransferQueue` 与双向传输交互：
  - 修改 [DroidDock/Support/PathUtils.swift](DroidDock/Support/PathUtils.swift)：新增 `ConflictStrategy`（自动重命名/覆盖/跳过）、Android 文件名/目录名合法性前置校验 `validateAndroidFilename`、`resolveConflictDestination`（大小写不敏感匹配）与 `formatMTPDate`。
  - 修改 [DroidDock/Device/FileProvider.swift](DroidDock/Device/FileProvider.swift)、[DroidDock/Device/DeviceSession.swift](DroidDock/Device/DeviceSession.swift)、[DroidDock/Device/MTP/MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)：打通真实 `FileHandle` 流式 `download` / `upload` / `delete` / `makeDirectory`，并透传 `CancellationError` 与精细化 MTP 响应错误映射。
  - 新增 [DroidDock/Services/TransferQueue.swift](DroidDock/Services/TransferQueue.swift) 与 [DroidDock/App/TransferModel.swift](DroidDock/App/TransferModel.swift)，并接入 [DroidDock/App/AppState.swift](DroidDock/App/AppState.swift)、[DroidDock/App/BrowserModel.swift](DroidDock/App/BrowserModel.swift)：支持单设备串行队列、`.droiddock-part` 原子写入与失败/取消清理、非断线错误至多 1 次自动重试、3 秒窗口 EMA 速率平滑、目录递归导入/上传、以及新建文件夹与批量删除。
  - 新增 [DroidDock/UI/TransferTrayView.swift](DroidDock/UI/TransferTrayView.swift) 并更新 [DroidDock/UI/SidebarView.swift](DroidDock/UI/SidebarView.swift)、[DroidDock/UI/BrowserToolbarView.swift](DroidDock/UI/BrowserToolbarView.swift)、[DroidDock/UI/BrowserContentView.swift](DroidDock/UI/BrowserContentView.swift)、[DroidDock/UI/MainWindowView.swift](DroidDock/UI/MainWindowView.swift)：上线 56 pt 高 / 12 pt 圆角底部悬浮托盘、传输队列全屏页（含同名冲突策略切换与失败详情重试）、`NSOpenPanel` 导入/上传、`NSFilePromiseProvider` 拖出到 Finder、窗口与文件夹拖入上传、右键菜单、新建文件夹弹窗（`⌘⇧N`）以及 `Delete` / `⌘⌫` 删除确认。
  - 更新 [DroidDock/Tests/FakeFileProvider.swift](DroidDock/Tests/FakeFileProvider.swift)、[DroidDock.xcodeproj/project.pbxproj](DroidDock.xcodeproj/project.pbxproj)，新增 [DroidDock/Tests/TransferTests.swift](DroidDock/Tests/TransferTests.swift)。
  - 同步更新 [docs/DroidDock-Dev-Spec.md](docs/DroidDock-Dev-Spec.md)（写明 4 套「儒雅彩色」主题与默认「黛蓝宋锦 `songIndigo`」）。
- 验证（2026-11-16 23:16）：
  - `cd Packages/USBMTP && swift build && swift test`：0 警告通过，12/12 用例全部通过。
  - `xcodebuild -project DroidDock.xcodeproj -scheme DroidDock -destination 'platform=macOS,arch=arm64' build test`：0 编译器/链接器警告（无非测试代码强制解包），13/13 用例全部通过（含 `BrowserAndDeviceTests` 7 项与 `TransferTests` 6 项）。
  - 已重启构建产物 `DroidDock.app`。

### 2026-11-16 22:57 -- M1 相册纯媒体视图、隐藏项过滤与 4 套「儒雅彩色」配色方案
- 针对用户实机反馈优化设备数据与界面表现：
  - 修改 [DroidDock/Device/FileProvider.swift](DroidDock/Device/FileProvider.swift)、[DroidDock/Device/DeviceSession.swift](DroidDock/Device/DeviceSession.swift)、[DroidDock/Device/MTP/MTPProvider.swift](DroidDock/Device/MTP/MTPProvider.swift)：
    - 在 `list(dir:storage:)` 中过滤 `.` 开头的隐藏系统目录与隐藏文件（如 `.DocRecycleBin`、`.convert_security_files`、`.nomedia`），并在根目录将 `DCIM`、`Pictures`、`Movies`、`Download`、`Documents`、`Music`、`Recordings` 置顶排序。
    - 新增 `listMedia(storage:limit:)`，聚合并倒序扫描 `/DCIM/Camera`、`/DCIM/Screenshots`、`/Pictures/Screenshots`、`/Pictures`、`/Movies` 及 `/DCIM` 下非隐藏子目录，仅返回纯照片与视频文件（绝不包含文件夹）。
  - 修改 [DroidDock/App/BrowserModel.swift](DroidDock/App/BrowserModel.swift)：默认进入「相册」纯媒体视图，支持 `全部 / 照片 / 视频 / 截图` 过滤胶囊、自然日降序分组（`今天` / `昨天` / `M 月 D 日`）以及异步 `GetThumb` 原生缩略图加载与内存缓存。
  - 修改 [DroidDock/UI/Theme.swift](DroidDock/UI/Theme.swift)、[DroidDock/App/AppState.swift](DroidDock/App/AppState.swift)、[DroidDock/UI/{SidebarView,BrowserToolbarView,BrowserContentView,MainWindowView}.swift](DroidDock/UI/MainWindowView.swift)：固定温润浅色外观，新增多色圆角图标徽标、常用文件夹中文副标题，并内置「竹青宣纸」「黛蓝宋锦（默认）」「松烟茶白」「晨雾晴岚」4 套儒雅配色方案（支持侧栏实时切换与 `UserDefaults` 持久化）。
  - 更新 [DroidDock/Tests/FakeFileProvider.swift](DroidDock/Tests/FakeFileProvider.swift) 与 [DroidDock/Tests/BrowserAndDeviceTests.swift](DroidDock/Tests/BrowserAndDeviceTests.swift)，覆盖隐藏文件过滤、纯媒体聚合过滤与缩略图缓存测试。
- 验证（2026-11-16 22:57）：
  - `xcodebuild -project DroidDock.xcodeproj -scheme DroidDock -destination 'platform=macOS,arch=arm64' build test`：构建 0 编译器/链接器警告（无强制解包），`DroidDockTests` 7/7 通过（0.043 秒）。
  - 已重启启动新版 `DroidDock.app`。

### 2026-11-16 22:39 -- M1 设备层与文件视图主工程搭建及单元测试通过
- 扩展 `Packages/USBMTP`：
  - 修改 [Packages/USBMTP/Sources/USBMTP/IOUSBHostTransport.swift](Packages/USBMTP/Sources/USBMTP/IOUSBHostTransport.swift)：为 `USBInterfaceCandidate` 增加 `locationID` 与 IORegistry 条目名回退解析；新增 `USBHotplugMonitor`（基于 `IOServiceAddMatchingNotification` 监听 `IOUSBHostInterface` 匹配与移除，输出 `AsyncStream<Void>`）。
  - 修改 [Packages/USBMTP/Sources/USBMTP/MTPSession.swift](Packages/USBMTP/Sources/USBMTP/MTPSession.swift)：新增 `objectHandles(storage:parent:)`、`objectInfo(handle:)`、`thumbnail(handle:)`、`partialObject(handle:offset:maxBytes:)`。
- 新增 `DroidDock` 主工程与单元测试（macOS 14+ / arm64 / Swift 6 严格并发 / 非沙盒）：
  - 支撑层：`DroidDock/Support/Logger.swift`、`Errors.swift`、`PathUtils.swift`。
  - 设备层（唯一导入 `USBMTP` 层）：`DroidDock/Device/FileProvider.swift`、`DeviceSession.swift`、`DeviceManager.swift`、`MTP/MTPProvider.swift`（实现路径到 MTP 句柄缓存、空存储 `.locked` 映射与锁屏轮询、断线 10ms 级重连抢占）。
  - 状态与 UI 层（无 `USBMTP` / `IOKit` 依赖）：`DroidDock/App/{DroidDockApp,AppState,BrowserModel}.swift` 与 `DroidDock/UI/{Theme,SidebarView,BrowserToolbarView,BrowserContentView,MainWindowView}.swift`（实现 232 pt 侧栏、52 pt 工具栏、网格/列表切换、面包屑导航、搜索过滤，以及无设备、`.locked`、错误、加载中、空目录 5 种核心状态）。
  - 工程与测试：`DroidDock.xcodeproj`（含 shared scheme `DroidDock`）及 `DroidDock/Tests/{FakeFileProvider,BrowserAndDeviceTests}.swift`。
- 验证（2026-11-16 22:39，Xcode 27.2 / Swift 6.4.2）：
  - `cd Packages/USBMTP && swift build && swift test`：编译 0 错误 0 警告，`USBMTPTests` 8/8 通过（0.003 秒）。
  - `xcodebuild -project DroidDock.xcodeproj -scheme DroidDock -destination 'platform=macOS,arch=arm64' build test`：构建 0 编译器/链接器警告（无强制解包、符合分层导入边界），`DroidDockTests` 7/7 通过（0.043 秒）。

### 2026-11-16 22:22 -- M0 Xcode 27.2 全量编译与 `swift test` 验证通过
- 环境：使用新安装的 `/Applications/Xcode.app`（Xcode 27.2，Build 27B52，`DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer`）。注：系统全局 `xcode-select -p` 当前仍指向 `/Library/Developer/CommandLineTools`，建议后续由用户手动执行 `sudo xcode-select -s /Applications/Xcode.app/Contents/Developer`。
- 验证（`cd Packages/USBMTP && DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer swift package clean && swift build && swift test`）：
  - `swift build`：构建成功（5.90 秒），**0 错误、0 编译器警告、0 链接器警告**（此前 CommandLineTools 下的 3 条 `ld: warning` 已完全消除）。
  - `swift test`：`USBMTPTests.xctest` 全部 8 项测试通过（`MTPCodecTests` 6 项 + `MTPSessionTests` 2 项，0 failures，耗时 0.005 秒）。

### 2026-11-16 22:18 -- M0 实机跑通存储、`DCIM` 与 `GetPartialObject` 探测（一加 13T）
- 实机验证结果（macOS 27.2.1 + OnePlus PKX110 / 一加 13T，`.build/debug/mtp-spike probe`）：
  - 手机在后台监听状态下重选「传输文件」触发 USB 重枚举后，`mtp-spike` 在 10ms 级重连循环中抢在 `O+Connect Service`（1.9s）和 `ptpcamerad` 之前锁住 `IOUSBHostDevice` 与 `IOUSBHostInterface`，成功阻止 AOA 劫持并完成全链路读取：
    - 存储：`65537`（`内部共享存储空间`），已用 `151802671104 / 492196392960` 字节（约 151.8 GB / 492.2 GB）。
    - 根目录 32 项（含 `Pictures`、`Movies`、`Download`、`Documents`、`DCIM` 等）；`DCIM` 下 8 项（含 `.convert_security_files`、`Google Photos`、`bili`、`Camera` 等）。
    - 对象元数据与读取：因旧版 `Spike.swift` 未跳过隐藏目录且在首个非空子目录退出，本轮对 `DCIM/.convert_security_files/.nomedia`（`size=48`，`thumbFmt=0x0000`）测得 `created='20260115T201015'` / `modified='20260115T201015'`（无时区后缀 `YYYYMMDDThhmmss`）、`GetPartialObject` 返回 `0x2001`（48 字节），`GetThumb` 对非图片返回 `0x2002`。
  - 释放时机验证：`mtp-spike` 于 `22:15:44` 退出并释放 `IOUSBHostDevice` 约 1.8 秒后（`22:15:45.869`），内核日志记录到 `O+Connect Service` 再次介入向 endpoint 0 发送控制请求并切换至 `0x18d1/2d00` 再回落 `0x22d9/2764` 仅充电。因此正式版 `DroidDock` 的 `DeviceManager` / `DeviceSession` 在设备连接期间必须持续持有 `IOUSBHostDevice` 与 `IOUSBHostInterface` 直至设备断开或应用退出。
- 代码与文档更新：
  - 优化 [Packages/USBMTP/Sources/MTPSpike/Spike.swift](Packages/USBMTP/Sources/MTPSpike/Spike.swift)：跳过 `.` 开头隐藏目录、优先进入 `DCIM/Camera` 等相册目录，并仅对前 10 个对象句柄查询 `GetObjectInfo`（避免数千张图片目录阻塞），定位首张图片执行 `GetThumb` 与 64 KB `GetPartialObject`。
  - 更新 [docs/DroidDock-Dev-Spec.md](docs/DroidDock-Dev-Spec.md)、[AGENTS.md](AGENTS.md) 与本文件，回写实测数据与持续锁护架构要求。
- 验证：
  - `cd Packages/USBMTP && swift build`（2026-11-16 22:18）：编译通过，Swift 编译器 0 错误 0 警告（CommandLineTools 下仍有 3 条 `ld: warning` 工具链路径警告）。

### 2026-11-16 22:13 -- M0 定位 `O+Connect Service` AOA 抢占根因并实现 `IOUSBHostDevice` 锁护
- 根因定位（`/usr/bin/log show` 内核 `IOUSBHostFamily` 日志）：
  - 本机后台运行 `/Applications/O+Connect.app/Contents/Resources/daemon/O+Connect Service`（PID 839，root 权限）。手机重枚举为 MTP（`0x22d9/2764`）约 1.9 秒后，该守护进程打开父级 `IOUSBHostDevice` 并向 `endpoint 0x00` 发送 AOA 切换指令（`[usb_host]Sending usb enable msg`），强制将手机切换至 `0x18d1/2d00`（Android Open Accessory）并在 0.6 秒后释放，导致手机重枚举回 `0x22d9/2764` 并退回「仅充电」（`storages=0`）。
  - 实测验证：以 `IOUSBHostDevice(__ioService: parent, options: [.deviceSeize], ...)` 锁定父级 `IOUSBHostDevice` 后，其他进程尝试打开设备会触发 `Code=-536870203`（`kIOReturnExclusiveAccess`），可阻止 `O+Connect Service` 下发 AOA 指令。
- 修改文档与代码：
  - 更新 [docs/DroidDock-Dev-Spec.md](docs/DroidDock-Dev-Spec.md) 与 [AGENTS.md](AGENTS.md)，记录 `O+Connect Service` AOA 抢占实测结论与父级 `IOUSBHostDevice` 锁护决策。
  - 修改 [Packages/USBMTP/Sources/USBMTP/IOUSBHostTransport.swift](Packages/USBMTP/Sources/USBMTP/IOUSBHostTransport.swift)：在 `init(candidate:)` 中增加锁定父级 `IOUSBHostDevice`（`options: [.deviceSeize]`），并在 `deinit` 中释放 `device?.destroy()`。
  - 修改 [Packages/USBMTP/Sources/MTPSpike/Spike.swift](Packages/USBMTP/Sources/MTPSpike/Spike.swift)：`probe()` 支持最长 120 秒持续监听、500ms 存储轮询与断线 10ms 级重连抢占。

### 2026-11-16 21:55 -- M0 实机联调（一加 13T）：`ptpcamerad` 独占排查与自动抢占落地
- 实机联调（macOS 27.2.1 + OnePlus PKX110 / 一加 13T `vid=22d9 pid=2764`）：
  - 确认 MTP 握手（`GetDeviceInfo`、`OpenSession`、`CloseSession`）正常，`OnePlus PKX110` 声明支持 `GetThumb (0x100A)` 与 `GetPartialObject (0x101B)` / `GetPartialObject64 (0x95C1)`。
  - 复现 `ptpcamerad` 独占：`icdd` 拉起当前用户态 `/usr/libexec/ptpcamerad` 持有 `UsbExclusiveOwner`，导致 `IOUSBHostInterface` 报错 `-536870199`（`kIOReturnInternalError` / `Failed [super init]`）。对比测试确认 `.deviceSeize` 被拒、`.deviceCapture` 需受限权限（`-536870207` / `kIOReturnNotPrivileged`）、`configure(0)` 中断 Android `f_mtp`、`IOUSBHostDevice.reset()` 虽可 8ms 抢先打开接口但会触发 ColorOS 退回「仅充电」。
  - 经用户授权执行 `killall -9 ptpcamerad` 后立即重连，接口无感接管且未重置手机端 USB 状态（因此前 `dev.reset()` 实验已将手机置回「仅充电」，当前 `GetStorageIDs` 返回 0 个存储）。
- 修改文档与代码：
  - 更新 [docs/DroidDock-Dev-Spec.md](docs/DroidDock-Dev-Spec.md) 与 [AGENTS.md](AGENTS.md)，回写 `ptpcamerad` 与空存储 `.locked` 实测结论，明确桌面非沙盒端「热插拔抢先打开 + 遇独占错误自动结束当前用户 `ptpcamerad` 并 5ms 轮询重试接管」决策。
  - 修改 [Packages/USBMTP/Sources/USBMTP/IOUSBHostTransport.swift](Packages/USBMTP/Sources/USBMTP/IOUSBHostTransport.swift)：新增 `openInterface(candidate:)` 自动退避抢占逻辑与 `deinit { interface.destroy() }`。
  - 修改 [Packages/USBMTP/Sources/MTPSpike/Spike.swift](Packages/USBMTP/Sources/MTPSpike/Spike.swift)：无存储提前返回时补全 `closeSession()`，并在 `DCIM` 子目录探测中增加对象元数据、`GetThumb` 与 `GetPartialObject`（64 KB）实测输出。
- 验证：
  - `cd Packages/USBMTP && swift build`：编译成功（Swift 编译器 0 错误 0 警告；CommandLineTools 下仍有 3 条 `ld: warning` 工具链路径警告）。
  - `.build/debug/mtp-spike probe`：接口正常打开、`GetDeviceInfo` 与 `OpenSession` 成功；因手机处于上轮 `reset()` 后的仅充电状态，输出 `无存储（手机可能未解锁或处于仅充电模式）` 并正常关闭会话。

### 2026-11-16 18:44 -- M0 本地编译修复与工具链验证
- 修改 `Packages/USBMTP/Sources/USBMTP/IOUSBHostTransport.swift`：
  - 修正 `IOUSBGetNextEndpointDescriptor` 返回值处理，直接通过 `next.pointee` 读取 `IOUSBEndpointDescriptor`，并将指针转为 `UnsafePointer<IOUSBDescriptorHeader>` 赋给 `current`。
  - 在 `send(_:)` 与 `receive(maxLength:)` 的 `onQueue` 闭包中移除 `[bulkOut, timeout]` / `[bulkIn, timeout]` 捕获列表，改为通过已标记 `@unchecked Sendable` 的 `self` 访问，消除 Swift 6 严格并发 `Sendable` 错误与 `@preconcurrency` 警告，并清理文件顶部的过时待编译注释。
- 验证：
  - `cd Packages/USBMTP && swift package clean && swift build`（MacOSX27.2.sdk / Apple Swift 6.4.2，2026-11-16 18:44）：构建成功，Swift 编译器 0 错误 0 警告。因当前环境仅安装 `/Library/Developer/CommandLineTools`（未安装完整 Xcode），默认 SwiftBuild 链接阶段输出 3 条系统工具链路径警告（`ld: warning: search path '/Library/Developer/CommandLineTools/Developer/...' not found`）；使用 `--build-system native` 时无该 `ld` 警告（仅提示参数已弃用）。
  - `swift run mtp-spike list`：运行成功，退出码 0（未接实机，输出 `共 0 个 USB 接口，其中疑似 MTP 0 个`）。
  - `swift test`：阻塞。本机仅装有 CommandLineTools，缺少 `XCTest.framework`（`unable to resolve module dependency: 'XCTest'`）；临时测试迁移至 Swift 6 `Testing.framework` 执行 `swift test --disable-xctest` 亦因找不到 `TestingMacros` 插件而未通过，已还原 `Tests/USBMTPTests/MTPCodecTests.swift` 为原 `XCTest` 版本。

### 2026-11-16 — M0 骨架搭建（未编译）
- 新增 `Packages/USBMTP`：`MTPCodec.swift`（容器/字符串/DeviceInfo/StorageInfo/ObjectInfo 编解码）、`MTPSession.swift`（actor 串行会话，GetDeviceInfo/OpenSession/GetStorageIDs/GetStorageInfo/GetObjectHandles/GetObjectInfo）、`IOUSBHostTransport.swift`（IORegistry 枚举 + IOUSBHostInterface Bulk 传输）、`Sources/MTPSpike/Spike.swift`（`list`/`probe`）、`Tests/USBMTPTests`（编解码与会话分块拼装）。`.gitignore` 已新增。
- 验证：无。开发机为 Windows 且无 Swift 工具链，代码未编译。`IOUSBHostTransport.swift` 中 `IOUSBGetNextEndpointDescriptor`、`__sendIORequest` 等调用的精确签名依据记忆编写，极可能需要在 Xcode 中修正。
- 遗留：未实现数据阶段发送（上传）、大于 4 GB 数据容器、事件端点、热插拔。
### 2026-11-16 — 补充约束与设计稿
- 用户补充两张 PNG 设计稿，并新增约束：支持 macOS 27、仅 USB、优先官方技术方案、可能开源须规避版权风险（详见 `AGENTS.md` 1.1）。
- 技术路线确认：放弃 Kalam，改为 Swift + IOUSBHost 自研 MTP。规格更新为 v0.2（范围、选型原则、架构、M0、风险、参考）；`AGENTS.md` 同步。

### 2026-11-16 — 规划与评审
- 阅读 `docs/DroidDock-Dev-Spec.md` 并完成可行性评审，结论：方向可行，Kalam 嵌入方式与能力边界需调整（见上）。
- 对照 OpenMTP 源码核实技术假设，结论写入 `AGENTS.md`。
- 新增 `AGENTS.md`、`READMAP.md`。未改动规格文档、未提交 git。
