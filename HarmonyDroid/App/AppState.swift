import AppKit
import Foundation
import Observation

/// 应用级状态装配：协调 USB MTP、无线伴生 App 与无线 ADB 三模 `DeviceManager`、`BrowserModel`、`TransferModel` 与界面主题配色。
@MainActor
@Observable
final class AppState {
    private static let paletteDefaultsKey = "harmonydroid.selectedPalette"

    let adbClient: ADBClient
    let adbDiscovery: ADBDiscoveryService
    let companionTrustStore: CompanionTrustStore
    let companionPairingService: CompanionPairingService
    let companionBackend: CompanionDeviceBackend
    let quickDropServer: QuickDropWebServer
    let deviceManager: DeviceManager
    let browser: BrowserModel
    let transferModel: TransferModel
    let updateService: AppUpdateService
    var showWirelessPairingSheet = false
    var showUpdateSheet = false
    private(set) var discoveredCompanionEndpoints: [DiscoveredCompanionEndpoint] = []
    private(set) var trustedCompanionDevices: [TrustedCompanionDevice] = []
    private(set) var companionBackgroundHint: String?
    private(set) var isLocalNetworkBlocked = false
    private(set) var companionUpdateNotice: CompanionAppUpdateNotice?
    private(set) var companionPushState: CompanionPushUpdateState = .idle
    private(set) var currentDeviceStatus: DeviceStatusInfo?
    private(set) var isRefreshingDeviceStatus = false
    var palette: ElegantPalette {
        didSet {
            UserDefaults.standard.set(palette.rawValue, forKey: Self.paletteDefaultsKey)
        }
    }

    private var lastLoadedDeviceID: DeviceID?
    private var lastLoadedState: DeviceState?
    private var lastLoadedSessionID: ObjectIdentifier?
    private var dismissedCompanionUpdateKey: String?
    private var statusPollingTask: Task<Void, Never>?
    private var launchUpdateTask: Task<Void, Never>?
    private var activeConnectionActivity: NSObjectProtocol?
    private var appActiveObserver: NSObjectProtocol?

    convenience init() {
        let client = ADBClient()
        let discovery = ADBDiscoveryService(adbClient: client)
        let trustStore = CompanionTrustStore()
        let companionPairing = CompanionPairingService(trustStore: trustStore)
        let companionBackend = CompanionDeviceBackend(trustStore: trustStore)
        let backend = CompositeDeviceBackend(backends: [
            MTPDeviceBackend(),
            companionBackend,
            ADBDeviceBackend(client: client, discovery: discovery),
        ])
        self.init(
            deviceManager: DeviceManager(backend: backend),
            browser: BrowserModel(),
            transferModel: TransferModel(),
            adbClient: client,
            adbDiscovery: discovery,
            companionTrustStore: trustStore,
            companionPairingService: companionPairing,
            companionBackend: companionBackend,
            quickDropServer: QuickDropWebServer(),
            updateService: AppUpdateService()
        )
    }

    init(
        deviceManager: DeviceManager,
        browser: BrowserModel = BrowserModel(),
        transferModel: TransferModel = TransferModel(),
        adbClient: ADBClient = ADBClient(),
        adbDiscovery: ADBDiscoveryService? = nil,
        companionTrustStore: CompanionTrustStore = CompanionTrustStore(),
        companionPairingService: CompanionPairingService? = nil,
        companionBackend: CompanionDeviceBackend? = nil,
        quickDropServer: QuickDropWebServer? = nil,
        updateService: AppUpdateService? = nil
    ) {
        self.adbClient = adbClient
        let resolvedDiscovery = adbDiscovery ?? ADBDiscoveryService(adbClient: adbClient)
        self.adbDiscovery = resolvedDiscovery
        self.companionTrustStore = companionTrustStore
        let resolvedPairing = companionPairingService ?? CompanionPairingService(trustStore: companionTrustStore)
        self.companionPairingService = resolvedPairing
        let resolvedCompanionBackend = companionBackend ?? CompanionDeviceBackend(trustStore: companionTrustStore)
        self.companionBackend = resolvedCompanionBackend
        self.quickDropServer = quickDropServer ?? QuickDropWebServer()
        self.deviceManager = deviceManager
        self.browser = browser
        self.transferModel = transferModel
        self.updateService = updateService ?? AppUpdateService()
        self.trustedCompanionDevices = companionTrustStore.trustedDevices()
        if let saved = UserDefaults.standard.string(forKey: Self.paletteDefaultsKey),
           let parsed = ElegantPalette(rawValue: saved) {
            self.palette = parsed
        } else {
            self.palette = .songIndigo
        }
        resolvedCompanionBackend.configureOnDiscoveredUpdate { [weak self] list in
            self?.discoveredCompanionEndpoints = list
        }
        resolvedCompanionBackend.configureOnBackgroundRestrictionHint { [weak self] hint in
            self?.companionBackgroundHint = hint
        }
        resolvedCompanionBackend.configureOnLocalNetworkBlocked { [weak self] blocked in
            self?.isLocalNetworkBlocked = blocked
        }
        resolvedCompanionBackend.configureOnCompanionInfoUpdated { [weak self] in
            self?.refreshCompanionUpdateNotice()
        }
        resolvedPairing.configureOnDevicePaired { [weak self] pairedDevice in
            guard let self else { return }
            self.trustedCompanionDevices = self.companionTrustStore.trustedDevices()
            Task { @MainActor [weak self] in
                guard let self else { return }
                try? await self.companionBackend.connectTrustedDevice(pairedDevice)
                await self.refreshDevices()
                self.deviceManager.selectDevice(CompanionDeviceBackend.wrappedDeviceID(from: pairedDevice.deviceID))
            }
        }
        resolvedDiscovery.configureOnConnected { [weak deviceManager] in
            Task { await deviceManager?.refresh() }
        }
        browser.configureDisconnectHandler { [weak deviceManager] id in
            deviceManager?.markDisconnected(id)
        }
        transferModel.configureCallbacks(
            onUploadCompleted: { [weak browser] in
                Task { await browser?.reload() }
            },
            onDisconnectDetected: { [weak deviceManager] id in
                deviceManager?.markDisconnected(id)
            },
            onTransferActivityChanged: { [weak browser] isActive in
                Task { await browser?.setTransferPrioritized(isActive) }
            }
        )
        deviceManager.onUpdate = { [weak self] in
            guard let self else { return }
            Task { await self.syncWithCurrentDeviceIfNeeded() }
        }
    }

    var effectiveDeviceState: DeviceState? {
        if deviceManager.currentDevice != nil && browser.isDeviceLocked {
            return .locked
        }
        return deviceManager.currentState
    }

    func start() {
        deviceManager.start()
        guard ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] == nil else {
            return
        }
        if appActiveObserver == nil {
            appActiveObserver = NotificationCenter.default.addObserver(
                forName: NSApplication.didBecomeActiveNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                Task { @MainActor [weak self] in
                    await self?.handleApplicationBecameActive()
                }
            }
        }
        guard launchUpdateTask == nil else { return }
        launchUpdateTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 3_000_000_000)
            guard !Task.isCancelled, let self else { return }
            await self.updateService.checkForUpdatesOnLaunchIfNeeded()
        }
    }

    func stop() {
        launchUpdateTask?.cancel()
        launchUpdateTask = nil
        if let observer = appActiveObserver {
            NotificationCenter.default.removeObserver(observer)
            appActiveObserver = nil
        }
        if let activity = activeConnectionActivity {
            ProcessInfo.processInfo.endActivity(activity)
            activeConnectionActivity = nil
        }
        stopStatusPolling()
        deviceManager.stop()
    }

    func handleApplicationBecameActive() async {
        Log.device.info("App became active; checking companion & device connection state")
        await companionBackend.handleApplicationBecameActive()
        if deviceManager.currentDevice == nil || deviceManager.currentState != .ready {
            await deviceManager.refresh()
        }
        await syncWithCurrentDeviceIfNeeded()
        if deviceManager.currentState == .ready,
           !browser.isDeviceLocked,
           !browser.isLoading,
           browser.hasActiveSession {
            if (browser.isMediaMode && browser.mediaNodes.isEmpty)
                || (!browser.isMediaMode && browser.selectedSidebar != .transfers && browser.nodes.isEmpty) {
                await browser.reload()
            }
        }
    }

    func refreshDeviceStatus(force: Bool = false) async {
        guard force || (transferModel.activeCount == 0 && !transferModel.isPreparing) else {
            return
        }
        guard deviceManager.currentState == .ready,
              let devID = deviceManager.selectedDeviceID,
              let session = deviceManager.currentSession else {
            currentDeviceStatus = nil
            return
        }
        guard !isRefreshingDeviceStatus else { return }
        isRefreshingDeviceStatus = true
        defer { isRefreshingDeviceStatus = false }

        if let status = try? await session.deviceStatus(),
           deviceManager.selectedDeviceID == devID,
           deviceManager.currentState == .ready {
            currentDeviceStatus = status
        }
        if deviceManager.selectedDeviceID == devID,
           deviceManager.currentState == .ready {
            await browser.refreshStorages()
        }
    }

    func refreshDevices() async {
        await companionBackend.handleApplicationBecameActive()
        await deviceManager.refresh()
        await syncWithCurrentDeviceIfNeeded(forceReload: true)
    }

    func openMacOSLocalNetworkSettings() {
        if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_LocalNetwork") {
            NSWorkspace.shared.open(url)
        }
    }

    func refreshTrustedCompanionDevices() {
        trustedCompanionDevices = companionTrustStore.trustedDevices()
    }

    func removeTrustedCompanionDevice(deviceID: String) {
        companionBackend.disconnectAndForget(deviceID: deviceID)
        trustedCompanionDevices = companionTrustStore.trustedDevices()
    }

    func selectDevice(_ id: DeviceID) async {
        deviceManager.selectDevice(id)
        await syncWithCurrentDeviceIfNeeded(forceReload: true)
    }

    func refreshCompanionUpdateNotice() {
        guard deviceManager.currentState == .ready,
              let dev = deviceManager.currentDevice,
              dev.transport == .wifi else {
            companionUpdateNotice = nil
            companionPushState = .idle
            return
        }
        let bundledAPK = CompanionPairingService.resolveBundledCompanionAPKInfo()
        let notice = companionBackend.checkAvailableCompanionUpdate(for: dev.id, bundledAPK: bundledAPK)
        if let notice, notice.dismissalKey == dismissedCompanionUpdateKey {
            companionUpdateNotice = nil
            return
        }
        if companionUpdateNotice?.dismissalKey != notice?.dismissalKey {
            companionPushState = .idle
        }
        companionUpdateNotice = notice
    }

    func dismissCompanionUpdateNotice() {
        if let key = companionUpdateNotice?.dismissalKey {
            dismissedCompanionUpdateKey = key
        }
        companionUpdateNotice = nil
    }

    func pushCompanionUpdateToPhone() {
        if case .pushing = companionPushState { return }
        guard let devID = deviceManager.selectedDeviceID,
              let notice = companionUpdateNotice,
              notice.deviceID == devID,
              notice.supportsDirectPush,
              let bundledAPK = CompanionPairingService.resolveBundledCompanionAPKInfo() else {
            return
        }
        let totalBytes = max(1, bundledAPK.meta.sizeBytes)
        companionPushState = .pushing(progress: 0)
        Task { @MainActor [weak self] in
            guard let self else { return }
            do {
                let staged = try await self.companionBackend.pushBundledCompanionUpdate(
                    to: devID,
                    bundledAPK: bundledAPK
                ) { sentBytes in
                    let ratio = min(1.0, max(0.0, Double(sentBytes) / Double(totalBytes)))
                    Task { @MainActor [weak self] in
                        guard let self else { return }
                        if case .pushing = self.companionPushState {
                            self.companionPushState = .pushing(progress: ratio)
                        }
                    }
                }
                self.companionPushState = .pushed(
                    versionName: staged.versionName,
                    versionCode: staged.versionCode
                )
            } catch {
                self.companionPushState = .failed(error.localizedDescription)
            }
        }
    }

    func syncWithCurrentDeviceIfNeeded(forceReload: Bool = false) async {
        let deviceID = deviceManager.selectedDeviceID
        let state = deviceManager.currentState
        let session = deviceManager.currentSession
        let sessionID = session.map(ObjectIdentifier.init)
        let browserMissingSession = (state == .ready && session != nil && !browser.hasActiveSession)

        updateAppNapAssertion()
        refreshCompanionUpdateNotice()

        if !forceReload
            && !browserMissingSession
            && deviceID == lastLoadedDeviceID
            && state == lastLoadedState
            && sessionID == lastLoadedSessionID {
            return
        }
        lastLoadedDeviceID = deviceID
        lastLoadedState = state
        lastLoadedSessionID = sessionID

        guard let deviceID else {
            stopStatusPolling()
            currentDeviceStatus = nil
            browser.resetForDisconnectedOrLocked(locked: false)
            await transferModel.attachSession(nil, deviceID: nil)
            return
        }

        switch state {
        case .ready:
            if let session {
                await transferModel.attachSession(session, deviceID: deviceID)
                await browser.attachSession(session, deviceID: deviceID)
                startStatusPollingIfNeeded()
                await refreshDeviceStatus(force: true)
            }
        case .locked:
            stopStatusPolling()
            currentDeviceStatus = nil
            await transferModel.attachSession(nil, deviceID: nil)
            browser.resetForDisconnectedOrLocked(locked: true)
        case .error(let err):
            stopStatusPolling()
            currentDeviceStatus = nil
            await transferModel.attachSession(nil, deviceID: nil)
            browser.resetForDisconnectedOrLocked(locked: false)
            browser.errorMessage = err.localizedDescription
        case .detected, .busy, .none:
            stopStatusPolling()
            currentDeviceStatus = nil
            await transferModel.attachSession(nil, deviceID: nil)
            browser.resetForDisconnectedOrLocked(locked: false)
        }
    }

    private func startStatusPollingIfNeeded() {
        guard statusPollingTask == nil else { return }
        statusPollingTask = Task { @MainActor [weak self] in
            var idleTickCount = 0
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 5_000_000_000)
                guard !Task.isCancelled, let self else { return }
                guard self.deviceManager.currentState == .ready else {
                    idleTickCount = 0
                    continue
                }
                if self.transferModel.activeCount > 0 {
                    // 传输进行中每 5 秒仅做轻量 GetStorageInfo / df 刷新左下角剩余空间，不做重型状态轮询
                    idleTickCount = 0
                    await self.browser.refreshStorages()
                } else if !self.transferModel.isPreparing {
                    idleTickCount += 1
                    if idleTickCount >= 12 {
                        idleTickCount = 0
                        await self.refreshDeviceStatus(force: false)
                    }
                }
            }
        }
    }

    private func updateAppNapAssertion() {
        guard ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] == nil else {
            return
        }
        if !deviceManager.devices.isEmpty {
            if activeConnectionActivity == nil {
                activeConnectionActivity = ProcessInfo.processInfo.beginActivity(
                    options: .userInitiatedAllowingIdleSystemSleep,
                    reason: "Keep active Android device connection responsive"
                )
            }
        } else if let activity = activeConnectionActivity {
            ProcessInfo.processInfo.endActivity(activity)
            activeConnectionActivity = nil
        }
    }

    private func stopStatusPolling() {
        statusPollingTask?.cancel()
        statusPollingTask = nil
    }
}
