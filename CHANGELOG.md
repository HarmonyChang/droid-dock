# 版本记录（Changelog）

本文件记录 HarmonyDroid（原 DroidDock）的正式发布版本与主要功能变更，与应用内「版本记录与自动升级」页面保持同步。

## [0.5.1] - 2026-12-03

### 修复与体验优化
- **缩短 Android 手机端应用名称为 `HarmonyDroid`**：更新 [strings.xml](AndroidCompanion/app/src/main/res/values/strings.xml)、[MainActivity](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/ui/MainActivity.kt)、[CompanionUpdateManager](AndroidCompanion/app/src/main/java/com/harmonydroid/companion/update/CompanionUpdateManager.kt) 与 Mac 引导文案，解决桌面图标名过长截断问题（Android 构建号同步升至 `versionCode 14`）。
- **完善 macOS 本地网络权限声明与拦截提示**：新增 [Info.plist](HarmonyDroid/Resources/Info.plist) 官方 `NSLocalNetworkUsageDescription` 与 `NSBonjourServices` 声明；在 [CompanionClient](HarmonyDroid/Device/Companion/CompanionClient.swift) 中显式绕过系统代理并精准识别 `Local network prohibited`（`-1009 [1:50]`）；在主界面与无线配对弹窗提供「打开本地网络设置」与「已开启，重试」快捷恢复入口。

## [0.5.0] - 2026-12-03

### 品牌与架构重构
- **产品与仓库全面更名为 HarmonyDroid（`harmony-droid`）**：统一 macOS 主工程（`HarmonyDroid.xcodeproj`、`HarmonyDroid.app`、`com.harmonydroid.app`、`HarmonyDroidTests`）、Android 伴生端（`com.harmonydroid.companion`、`HarmonyDroid 无线伴侣`、`HarmonyDroid-Companion.apk`）与项目文档命名。
- **局域网发现、配对协议与数据目录切换**：Bonjour 服务类型更新为 `_harmonydroid._tcp.`，扫码协议切换为 `harmonydroid://pair`，断点后缀切换为 `.harmonydroid-part`，更新通道对接 `HarmonyChang/harmony-droid` GitHub Releases。

### 视觉与界面升级
- **统一 Harmony* 产品矩阵品牌 Logo（方案 A · 极光安弧）**：以深海墨蓝底板搭配极光翠青蓝 Droid 弧顶、双天线与悬浮底座，同步落地至 macOS [BrandLogoView](HarmonyDroid/UI/BrandLogoView.swift) / [AppIcon.appiconset](HarmonyDroid/Resources/Assets.xcassets/AppIcon.appiconset) 与 Android [ic_launcher_background](AndroidCompanion/app/src/main/res/drawable/ic_launcher_background.xml)、[ic_launcher_foreground](AndroidCompanion/app/src/main/res/drawable/ic_launcher_foreground.xml)、[ic_brand_logo](AndroidCompanion/app/src/main/res/drawable/ic_brand_logo.xml) 及 [ic_qs_tile](AndroidCompanion/app/src/main/res/drawable/ic_qs_tile.xml)。
- **重构 macOS 侧边栏品牌页眉**：侧栏宽度调整至 `248 pt`，重构 [SidebarView](HarmonyDroid/UI/SidebarView.swift) 顶部为两行主次清晰布局（首行独占 `HarmonyDroid`，次行展示版本胶囊与「有线 · 无线快传」副标题），消除名称折行。

## [0.4.1] - 2026-12-01

### 问题修复与优化
- **修复 ColorOS / OnePlus 应用内更新旧包缓存循环**：将 [CompanionUpdateManager](AndroidCompanion/app/src/main/java/com/droiddock/companion/update/CompanionUpdateManager.kt) 的固定暂存文件名替换为包含更新来源、版本号、构建号、SHA-256 与时间戳的唯一文件名，并在安装就绪前自动清理遗留旧暂存包；同步增加防同版本/降级检查与 `ClipData` URI 权限传递。
- **Mac 扫码下载版本化防缓存文件名**：[CompanionPairingService](DroidDock/Device/Companion/CompanionPairingService.swift) 为 `/download/DroidDock-Companion.apk` 返回带版本号与构建号的 `Content-Disposition` 文件名（`DroidDock-Companion-v<ver>-b<code>.apk`）及 `Cache-Control: no-store`。
- **统一 Android 伴生端与 macOS 同款 Logo**：参照 [BrandLogoView](DroidDock/UI/BrandLogoView.swift) 比例与配色绘制自适应图标 [ic_launcher_background](AndroidCompanion/app/src/main/res/drawable/ic_launcher_background.xml) / [ic_launcher_foreground](AndroidCompanion/app/src/main/res/drawable/ic_launcher_foreground.xml) 与首页品牌标 [ic_brand_logo](AndroidCompanion/app/src/main/res/drawable/ic_brand_logo.xml) ，双端视觉完全统一。

## [0.4.0] - 2026-12-01

### 新增功能
- **Android 伴生端双通道自动更新**：[CompanionUpdateManager](AndroidCompanion/app/src/main/java/com/droiddock/companion/update/CompanionUpdateManager.kt) 支持手机端直接检查 GitHub Releases 下载与 SHA-256 校验，并通过 `FileProvider` 拉起系统安装器完成应用内覆盖升级；同时支持同局域网 Mac 通过 `PUT /v1/companion-update`（含 `Expect: 100-continue`）一键推送内置新版 APK 到手机触发安装，[package-app.sh](scripts/package-app.sh) 自动生成 `companion-apk-meta.json` 与 `.sha256` 校验文件。
- **无线大图渐进加载与相邻预取**：无线打开高清照片时优先呈现高清晰快览图并在后台无感切换全尺寸原图，同步对前后相邻照片进行静默预取，大幅缩短查看大图等待时间。

### 优化与重设计
- **Android 伴生端首页 UI 重设计**：重构 [MainActivity](AndroidCompanion/app/src/main/java/com/droiddock/companion/ui/MainActivity.kt) 视觉层级，消除顶部更新徽章折行问题，整合主服务状态卡与局域网地址条，并在底部新增独立「应用与设置」卡片承载「检查更新」与「系统后台与耗电设置」快捷入口。
- **ColorOS / 系统后台保活精准检测与无线自愈**：新增 [BackgroundKeepalivePolicy](AndroidCompanion/app/src/main/java/com/droiddock/companion/ui/BackgroundKeepalivePolicy.kt) 联合判断 `isBackgroundRestricted`、电池优化白名单与持久化「我已开启」状态，解决开启「允许完全后台行为」后仍重复提示的问题；[CompanionHttpServer](AndroidCompanion/app/src/main/java/com/droiddock/companion/server/CompanionHttpServer.kt) 与 [CompanionForegroundService](AndroidCompanion/app/src/main/java/com/droiddock/companion/service/CompanionForegroundService.kt) 增加监听中断自恢复与 API 35 `onTimeout` 清理，Mac 侧 [CompanionClient](DroidDock/Device/Companion/CompanionClient.swift) 与 [CompanionProvider](DroidDock/Device/Companion/CompanionProvider.swift) 增加 `Connection: close` 短连接重试、`needsReprobe` 队列与快速自动重连。

### 问题修复
- **修复 Mac Release 版高并发加载缩略图闪退（`SIGABRT`）**：将 [ThumbnailPipeline](DroidDock/Services/ThumbnailPipeline.swift) 中的设备并发槽位调度抽离为受 `NSLock` 保护的独立 `DeviceSlotGate`（精确单次恢复与同步取消），彻底解决 Swift 6.4.2 在 Release（`-O`）构建下遗漏 `_swift_task_switch` 引发的并发隔离崩溃。
- **修复 Android 13--15 伴生端仅授「所有文件访问」后相册为空**：在 [AndroidStorageProvider](AndroidCompanion/app/src/main/java/com/droiddock/companion/server/AndroidStorageProvider.kt) 新增细分媒体权限识别、`DCIM` / `Pictures` / `Movies` 等目录优先序文件系统直扫与 `BitmapFactory` `inSampleSize` 缩略图兜底，确保 `MANAGE_EXTERNAL_STORAGE` 授权即可稳定出图。
- **完善先连后授自动解锁刷新与切后台恢复**：伴生端无权限时通过空 `storages` 上报等待授权态，Mac 侧按 Wi-Fi 传输展示「待授权」专属提示并在 `700 ms` 轮询检测到授权后自动解锁刷新相册；切出其他应用或触发锁屏重连后自动恢复当前浏览器与设备连接。

## [0.3.0] - 2026-11-30

### 新增功能
- **极简 Android 无线伴生 App（`AndroidCompanion`）**：采用纯原生 Kotlin + Jetpack Compose 构建（`~3.0 MB`，零 GMS 依赖，适配 Android `10`--`15` / API `29`--`35`），支持控制中心快捷磁贴一键开关、CameraX 零 GMS 扫码授权、`NsdManager`（`_droiddock._tcp.`）自动发现与全盘并发传输；APK 已随 Mac Release 包内嵌分发。
- **三模式同网无线连接**：将 Mac 无线连接面板升级为「伴生 App（推荐） / 扫码网页快传 / 无线调试」三模式，支持同网二维码直装 APK、一次性配对码绑定、手动 IP:Port 兜底连接及已信任设备授权管理。
- **6 路并发相册缩略图**：在 [ThumbnailPipeline](DroidDock/Services/ThumbnailPipeline.swift) 为支持并发的伴生设备放开 6 路 LIFO 并发出图，大幅提升相册滚动与视频封面加载速度（USB MTP 与 ADB 维持严格单通道串行）。

### 稳定性与细节加固
- 修复首次扫码配对的预落盘竞态与回滚恢复、扫码取景框 `Offscreen` 透明挖空及相机生命周期解绑、HTTP `Expect: 100-continue` 握手、下载取消精准返回 `CancellationError`、一次性口令轮换、Token 变更重挂载会话，以及 Android 10 写入存储权限与动态只读相册根目录聚合。

## [0.2.1] - 2026-11-27

### 新增与优化
- **远程视频首帧封面预览**：打通 `FileProvider` / `DeviceSession` / `MTPProvider` / `ADBProvider` 的 `readPartial` 按偏移局部读取能力，通过 `AVAssetResourceLoaderDelegate`（`128 KB` 块缓存、`4 MB` 上限、`8` 秒超时）按需拉取 MP4/MOV/M4V/3GP 索引与首帧生成封面，无需下载整段视频；同步在文件列表行展示照片与视频微缩封面。
- **存储空间实时刷新与紧凑排版**：新增 `formatCompactStorage` 紧凑容量格式化（最多保留 1 位小数并去尾随 `.0`），优化左下角存储卡片与设备详情弹窗排版，并在目录增删、传输完成及传输进行中每 `5` 秒自动刷新设备空间统计。
- **文档与协议完善**：新增中英文双语说明文档（[README.md](README.md) / [README_EN.md](README_EN.md)）与仓库开源 `LICENSE`。

### 问题修复
- **工具栏与传输队列布局修复**：隐藏顶部视图切换 `Picker` 的冗余标签避免前置截断文字，并为操作按钮补充单行约束；将传输队列标题栏重构为两行布局，彻底解决「同名冲突」筛选标签在窄窗口下竖向折行问题。

## [0.2.0] - 2026-11-24

### 新增功能
- **版本记录与自动升级**：支持自动检查 GitHub Releases 最新版本、下载 `.dmg` / `.zip` 升级包、可选 SHA-256 校验与 `codesign` 验签，并可在传输空闲时一键自动替换并重启新版应用；应用内提供完整版本更新记录查看面板。
- **手机状态卡片与详情浮窗**：侧边栏设备卡展示电池电量与手机网络（或 USB 链路速率）胶囊，点击可查看充电状态、温度、Wi-Fi 名称（SSID）、`5G` / `4G` 网络、局域网 IPv4、系统/固件版本、内部存储及一键复制序列号；文件传输期间自动暂停后台轮询，保障传输带宽。

### 稳定性与性能优化
- **超大规模目录传输专项重构**：
  - 修复 USB 2.0 `wMaxPacketSize`（`512` 字节）包边界缺少 Zero-Length Packet（ZLP）导致的传输阻塞问题，并将超时时间放宽至 `30` / `60` 秒。
  - 修复瞬时 USB 超时误判为永久断线导致的整批任务失败，新增断线重连自愈能力。
  - 将本地目录扫盘升级为后台流式批量入队，队列调度与快照更新改为 O(1) 索引并限制 UI 刷新窗口，传输期间抑制 macOS App Nap 与系统休眠。
  - 新增远端目录存在性与列表缓存，并将目录刷新合并至整批上传结束时统一触发；同步隔离单元测试宿主防止干扰在线 USB 连接。

## [0.1.1] - 2026-11-17

### 优化与修复
- **高清大图预览与照片信息**：支持原图高分辨率预解码渲染，查看器右上角新增半透明 EXIF 拍摄参数与路径浮窗。
- **相册滑动加载加速**：升级缩略图队列为当前视口优先（LIFO），支持 `128 KB` 局部 `GetPartialObject` 提取内嵌 EXIF 缩略图与后台位图缓存。

## [0.1.0] - 2026-11-16

### 首次发布
- **纯 Swift USB MTP 客户端（`USBMTP`）**：基于 Apple `IOUSBHost` 自研无 GPL 依赖传输层，自动接管并防护第三方进程抢占接口，支持设备浏览、相册视图、双向拖拽与冲突策略管理。
- **同网无线连接双模式**：内置手机相机扫码快传网页端（无需安装额外手机 App）与无线调试全盘管理。
- **儒雅四色主题与 Release 打包**：提供竹青宣纸、黛蓝宋锦、松烟茶白、晨雾晴岚配色，支持签名打包为 `DroidDock.app` 与 `.dmg`。
