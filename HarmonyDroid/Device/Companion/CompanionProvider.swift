import Darwin
import Foundation

/// 基于 Android Companion 伴生服务（局域网 HTTP + 硬件缩略图）实现的 `FileProvider`，支持多路并发拉取缩略图。
final class CompanionFileProvider: FileProvider, @unchecked Sendable {
    let supportsConcurrentThumbnails = true
    private let client: CompanionClient

    init(client: CompanionClient) {
        self.client = client
    }

    func storages() async throws -> [StorageInfo] {
        let info = try await client.fetchInfo()
        return info.storages.map {
            StorageInfo(id: $0.id, name: $0.name, totalBytes: $0.totalBytes, freeBytes: $0.freeBytes)
        }
    }

    func list(dir: String, storage: UInt32) async throws -> [RemoteNode] {
        try await client.list(dir: dir, storage: storage)
    }

    func listMedia(storage: UInt32, limit: Int) async throws -> [RemoteNode] {
        try await client.listMedia(storage: storage, limit: limit)
    }

    func thumbnail(for node: RemoteNode) async throws -> Data? {
        try await client.thumbnail(for: node, size: ThumbnailPipeline.maxThumbnailDimension)
    }

    func previewImage(for node: RemoteNode, maxPixelSize: Int) async throws -> Data? {
        try await client.previewImage(for: node, maxPixelSize: maxPixelSize)
    }

    func readPartial(_ node: RemoteNode, offset: UInt64, length: Int) async throws -> Data? {
        try await client.readPartial(node, offset: offset, length: length)
    }

    func download(_ node: RemoteNode, to url: URL, progress: @Sendable (UInt64) -> Void) async throws {
        try await client.download(node, to: url, progress: progress)
    }

    func upload(
        from url: URL,
        toDir: String,
        remoteName: String?,
        storage: UInt32,
        progress: @Sendable (UInt64) -> Void
    ) async throws -> RemoteNode {
        try await client.upload(from: url, toDir: toDir, remoteName: remoteName, storage: storage, progress: progress)
    }

    func delete(_ node: RemoteNode) async throws {
        try await client.delete(node)
    }

    func makeDirectory(_ name: String, in dir: String, storage: UInt32) async throws {
        try await client.makeDirectory(name, in: dir, storage: storage)
    }

    func deviceStatus() async throws -> DeviceStatusInfo? {
        let info = try await client.fetchInfo()
        return info.status?.toDeviceStatusInfo()
    }
}

/// 伴生 App 设备后端：通过 Bonjour 监听 `_harmonydroid._tcp.`，对已信任设备自动鉴权上线并维护断线重连探测。
final class CompanionDeviceBackend: DeviceBackend, @unchecked Sendable {
    static let deviceIDPrefix = "companion:"

    private struct ActiveEndpoint: Sendable {
        let deviceID: String
        let host: String
        let port: Int
        let authToken: String
        let info: DeviceInfo
        let appVersionName: String?
        let appVersionCode: Int?
        let supportsCompanionUpdate: Bool
    }

    private let trustStore: CompanionTrustStore
    private let browser = CompanionBonjourBrowser()
    private let lock = NSLock()
    private var continuations: [UUID: AsyncStream<DeviceEvent>.Continuation] = [:]
    private var activeDevices: [String: ActiveEndpoint] = [:]
    private var consecutiveProbeFailures: [String: Int] = [:]
    private var bonjourTimeoutCounts: [String: Int] = [:]
    private var discoveredEndpoints: [DiscoveredCompanionEndpoint] = []
    private var isStarted = false
    private var isProbing = false
    private var needsReprobe = false
    private var monitorTask: Task<Void, Never>?
    private var lastBackgroundHint: String?
    private var lastLocalNetworkBlocked = false
    private var browserDeniedLocalNetwork = false
    private var onDiscoveredUpdate: (@MainActor ([DiscoveredCompanionEndpoint]) -> Void)?
    private var onBackgroundRestrictionHint: (@MainActor (String?) -> Void)?
    private var onLocalNetworkBlocked: (@MainActor (Bool) -> Void)?
    private var onCompanionInfoUpdated: (@MainActor () -> Void)?

    init(trustStore: CompanionTrustStore = CompanionTrustStore()) {
        self.trustStore = trustStore
        browser.onUpdate = { [weak self] list in
            Task { [weak self] in
                await self?.handleBonjourUpdate(list)
            }
        }
        browser.onSearchDenied = { [weak self] denied in
            Task { [weak self] in
                await self?.handleBonjourSearchDenied(denied)
            }
        }
    }

    deinit {
        monitorTask?.cancel()
        browser.stop()
    }

    static func wrappedDeviceID(from rawDeviceID: String) -> DeviceID {
        DeviceID(rawValue: deviceIDPrefix + rawDeviceID)
    }

    func configureOnDiscoveredUpdate(_ handler: @escaping @MainActor ([DiscoveredCompanionEndpoint]) -> Void) {
        lock.withLock {
            onDiscoveredUpdate = handler
        }
        let current = lock.withLock { discoveredEndpoints }
        Task { @MainActor in
            handler(current)
        }
    }

    func configureOnBackgroundRestrictionHint(_ handler: @escaping @MainActor (String?) -> Void) {
        let currentHint = lock.withLock { () -> String? in
            onBackgroundRestrictionHint = handler
            return lastBackgroundHint
        }
        Task { @MainActor in
            handler(currentHint)
        }
    }

    func configureOnLocalNetworkBlocked(_ handler: @escaping @MainActor (Bool) -> Void) {
        let current = lock.withLock { () -> Bool in
            onLocalNetworkBlocked = handler
            return lastLocalNetworkBlocked
        }
        Task { @MainActor in
            handler(current)
        }
    }

    func configureOnCompanionInfoUpdated(_ handler: @escaping @MainActor () -> Void) {
        lock.withLock {
            onCompanionInfoUpdated = handler
        }
    }

    func currentDiscoveredEndpoints() -> [DiscoveredCompanionEndpoint] {
        lock.withLock { discoveredEndpoints }
    }

    func events() -> AsyncStream<DeviceEvent> {
        let key = UUID()
        return AsyncStream { continuation in
            let initialActive = lock.withLock { () -> [ActiveEndpoint] in
                continuations[key] = continuation
                return Array(activeDevices.values)
            }
            for item in initialActive {
                continuation.yield(.attached(item.info))
                continuation.yield(.stateChanged(item.info.id, .ready))
            }
            continuation.onTermination = { [weak self] _ in
                self?.lock.withLock {
                    _ = self?.continuations.removeValue(forKey: key)
                }
            }
            startDiscoveryIfAllowed()
        }
    }

    func open(_ id: DeviceID) async throws -> any FileProvider {
        guard id.rawValue.hasPrefix(Self.deviceIDPrefix) else {
            throw DeviceError.disconnected
        }
        let rawID = String(id.rawValue.dropFirst(Self.deviceIDPrefix.count))
        if let active = lock.withLock({ activeDevices[rawID] }) {
            let client = CompanionClient(
                deviceID: rawID,
                host: active.host,
                port: active.port,
                authToken: active.authToken
            )
            return CompanionFileProvider(client: client)
        }
        guard let trusted = trustStore.device(forDeviceID: rawID) else {
            throw DeviceError.disconnected
        }
        let client = CompanionClient(
            deviceID: rawID,
            host: trusted.lastHost,
            port: trusted.lastPort,
            authToken: trusted.authToken
        )
        _ = try await client.fetchInfo()
        return CompanionFileProvider(client: client)
    }

    func refresh() async {
        startDiscoveryIfAllowed()
        let endpoints = lock.withLock { discoveredEndpoints }
        await probeTrustedAndActive(endpoints: endpoints)
    }

    func invalidateAndReconnect(_ id: DeviceID) async {
        guard id.rawValue.hasPrefix(Self.deviceIDPrefix) else { return }
        let rawID = String(id.rawValue.dropFirst(Self.deviceIDPrefix.count))
        detachDevice(rawDeviceID: rawID, reason: "session_invalidated")
        await refresh()
    }

    /// 配对成功后立刻根据回传的 IP:Port 鉴权并挂载设备。
    func connectTrustedDevice(_ trusted: TrustedCompanionDevice) async throws {
        try await probeAndAttach(
            deviceID: trusted.deviceID,
            host: trusted.lastHost,
            port: trusted.lastPort,
            token: trusted.authToken
        )
    }

    /// 手动输入 IP:Port 兜底连接已信任手机（当公司 Wi-Fi 禁用 mDNS 组播时使用）。
    func connectManualEndpoint(host: String, port: Int) async throws -> String {
        let cleanHost = host.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanHost.isEmpty, (1...65535).contains(port) else {
            throw DeviceError.underlying("请输入有效的手机局域网 IP 和端口")
        }
        let trustedList = trustStore.trustedDevices()
        guard !trustedList.isEmpty else {
            throw DeviceError.underlying("暂无已配对手机，请先点击「扫码连接 Mac」完成首次配对。")
        }
        for trusted in trustedList {
            let client = CompanionClient(deviceID: trusted.deviceID, host: cleanHost, port: port, authToken: trusted.authToken)
            if let info = try? await client.fetchInfo(), info.deviceId == trusted.deviceID {
                trustStore.updateEndpoint(deviceID: info.deviceId, host: cleanHost, port: port)
                try await attachFromInfo(info, host: cleanHost, port: port, token: trusted.authToken)
                return info.name
            }
        }
        throw DeviceError.underlying("未能连接到 \(cleanHost):\(port)，请确认手机「无线服务」已开启且与此 Mac 在同一 Wi-Fi 下。")
    }

    /// 用户在 Mac 侧取消信任某台手机后立即下线对应设备会话。
    func disconnectAndForget(deviceID rawID: String) {
        trustStore.remove(deviceID: rawID)
        detachDevice(rawDeviceID: rawID, reason: "user_untrusted")
        updateDiscoveredTrustFlags()
    }

    /// 检查已挂载手机伴生端是否低于 Mac 内置新版 APK。
    func checkAvailableCompanionUpdate(
        for deviceID: DeviceID,
        bundledAPK: BundledCompanionAPKInfo?
    ) -> CompanionAppUpdateNotice? {
        guard let bundledAPK,
              deviceID.rawValue.hasPrefix(Self.deviceIDPrefix) else {
            return nil
        }
        let rawID = String(deviceID.rawValue.dropFirst(Self.deviceIDPrefix.count))
        guard let active = lock.withLock({ activeDevices[rawID] }) else {
            return nil
        }
        let meta = bundledAPK.meta
        if let phoneCode = active.appVersionCode, phoneCode > 0 {
            let codeNewer = meta.versionCode > phoneCode
            let semverNewer: Bool
            if let bundledVer = SemanticVersion(meta.versionName),
               let phoneVer = active.appVersionName.flatMap(SemanticVersion.init) {
                semverNewer = bundledVer > phoneVer
            } else {
                semverNewer = false
            }
            guard codeNewer || semverNewer else {
                return nil
            }
            return CompanionAppUpdateNotice(
                deviceID: deviceID,
                deviceName: active.info.name,
                currentVersionName: active.appVersionName,
                currentVersionCode: phoneCode,
                targetVersionName: meta.versionName,
                targetVersionCode: meta.versionCode,
                apkSizeBytes: meta.sizeBytes,
                supportsDirectPush: active.supportsCompanionUpdate
            )
        }
        // 旧版伴生端未上报 appVersionCode：仅支持提示扫码覆盖安装升级
        return CompanionAppUpdateNotice(
            deviceID: deviceID,
            deviceName: active.info.name,
            currentVersionName: active.appVersionName,
            currentVersionCode: nil,
            targetVersionName: meta.versionName,
            targetVersionCode: meta.versionCode,
            apkSizeBytes: meta.sizeBytes,
            supportsDirectPush: false
        )
    }

    /// 通过局域网将 Mac 内嵌新版伴生 APK 推送至手机私有缓存并校验。
    func pushBundledCompanionUpdate(
        to deviceID: DeviceID,
        bundledAPK: BundledCompanionAPKInfo,
        progress: @Sendable (UInt64) -> Void
    ) async throws -> CompanionUpdateStageResponse {
        guard deviceID.rawValue.hasPrefix(Self.deviceIDPrefix) else {
            throw DeviceError.disconnected
        }
        let rawID = String(deviceID.rawValue.dropFirst(Self.deviceIDPrefix.count))
        let client: CompanionClient
        if let active = lock.withLock({ activeDevices[rawID] }) {
            client = CompanionClient(
                deviceID: rawID,
                host: active.host,
                port: active.port,
                authToken: active.authToken
            )
        } else if let trusted = trustStore.device(forDeviceID: rawID) {
            client = CompanionClient(
                deviceID: rawID,
                host: trusted.lastHost,
                port: trusted.lastPort,
                authToken: trusted.authToken
            )
        } else {
            throw DeviceError.disconnected
        }
        return try await client.pushCompanionUpdate(apkURL: bundledAPK.apkURL, meta: bundledAPK.meta, progress: progress)
    }

    // MARK: - 私有发现与状态维护

    private func startDiscoveryIfAllowed() {
        let isRunningTests = ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
        guard !isRunningTests else { return }

        let shouldStart = lock.withLock { () -> Bool in
            if isStarted { return false }
            isStarted = true
            return true
        }
        guard shouldStart else { return }
        Log.device.info("Companion discovery started (_harmonydroid._tcp.)")
        browser.start()
        Task.detached(priority: .utility) { [weak self] in
            await self?.probeTrustedAndActive(endpoints: [])
        }
        monitorTask = Task.detached(priority: .utility) { [weak self] in
            while !Task.isCancelled {
                guard let self else { break }
                let hasUnmountedTrusted = self.lock.withLock {
                    self.activeDevices.isEmpty
                } && !self.trustStore.trustedDevices().isEmpty
                let sleepNs: UInt64 = hasUnmountedTrusted ? 4_000_000_000 : 10_000_000_000
                try? await Task.sleep(nanoseconds: sleepNs)
                guard !Task.isCancelled else { break }
                let endpoints = self.lock.withLock { self.discoveredEndpoints }
                await self.probeTrustedAndActive(endpoints: endpoints)
            }
        }
    }

    /// 应用重新回到前台时唤醒发现与直连探测，及时找回因休眠或 mDNS 过期掉线的已信任手机。
    func handleApplicationBecameActive() async {
        let (shouldRestartBrowser, activeCount, discoveredCount) = lock.withLock {
            (activeDevices.isEmpty || discoveredEndpoints.isEmpty, activeDevices.count, discoveredEndpoints.count)
        }
        Log.device.info("Companion handleApplicationBecameActive active=\(activeCount) discovered=\(discoveredCount) restartBrowser=\(shouldRestartBrowser)")
        let isRunningTests = ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
        if shouldRestartBrowser && !isRunningTests {
            browser.start()
        }
        let endpoints = lock.withLock { discoveredEndpoints }
        await probeTrustedAndActive(endpoints: endpoints)
    }

    private func handleBonjourUpdate(_ rawEndpoints: [DiscoveredCompanionEndpoint]) async {
        let annotated = rawEndpoints.map { ep in
            DiscoveredCompanionEndpoint(
                deviceID: ep.deviceID,
                serviceName: ep.serviceName,
                name: ep.name,
                manufacturer: ep.manufacturer,
                model: ep.model,
                host: ep.host,
                port: ep.port,
                isTrusted: trustStore.device(forDeviceID: ep.deviceID) != nil
            )
        }
        let callback = lock.withLock { () -> (@MainActor ([DiscoveredCompanionEndpoint]) -> Void)? in
            discoveredEndpoints = annotated
            return onDiscoveredUpdate
        }
        if let callback {
            await MainActor.run {
                callback(annotated)
            }
        }
        await probeTrustedAndActive(endpoints: annotated)
    }

    private func updateDiscoveredTrustFlags() {
        let updated = lock.withLock { () -> ([DiscoveredCompanionEndpoint], (@MainActor ([DiscoveredCompanionEndpoint]) -> Void)?) in
            discoveredEndpoints = discoveredEndpoints.map { ep in
                DiscoveredCompanionEndpoint(
                    deviceID: ep.deviceID,
                    serviceName: ep.serviceName,
                    name: ep.name,
                    manufacturer: ep.manufacturer,
                    model: ep.model,
                    host: ep.host,
                    port: ep.port,
                    isTrusted: trustStore.device(forDeviceID: ep.deviceID) != nil
                )
            }
            return (discoveredEndpoints, onDiscoveredUpdate)
        }
        if let callback = updated.1 {
            Task { @MainActor in
                callback(updated.0)
            }
        }
    }

    private func probeTrustedAndActive(endpoints: [DiscoveredCompanionEndpoint]) async {
        let canProceed = lock.withLock { () -> Bool in
            if isProbing {
                needsReprobe = true
                return false
            }
            isProbing = true
            needsReprobe = false
            return true
        }
        guard canProceed else { return }

        var finishedCleanly = false
        defer {
            if !finishedCleanly {
                lock.withLock {
                    isProbing = false
                    needsReprobe = false
                }
            }
        }

        var currentEndpoints = endpoints
        while !Task.isCancelled {
            await runProbePass(endpoints: currentEndpoints)
            let nextEndpoints = lock.withLock { () -> [DiscoveredCompanionEndpoint]? in
                if needsReprobe && !Task.isCancelled {
                    needsReprobe = false
                    return discoveredEndpoints
                }
                isProbing = false
                needsReprobe = false
                return nil
            }
            if let nextEndpoints {
                currentEndpoints = nextEndpoints
            } else {
                finishedCleanly = true
                break
            }
        }
    }

    private func runProbePass(endpoints: [DiscoveredCompanionEndpoint]) async {
        // 1. 对通过 Bonjour 发现的已信任手机自动尝试鉴权连接
        var probedDeviceIDs: Set<String> = []
        var unmountedTrustedBonjourIDs: Set<String> = []
        var suspectedHintCandidate: String?
        var sawLocalNetworkProhibited = lock.withLock { browserDeniedLocalNetwork }

        for ep in endpoints {
            guard let trusted = trustStore.device(forDeviceID: ep.deviceID) else { continue }
            probedDeviceIDs.insert(ep.deviceID)
            let existing = lock.withLock { activeDevices[ep.deviceID] }
            if existing == nil || existing?.host != ep.host || existing?.port != ep.port {
                do {
                    try await probeAndAttach(
                        deviceID: trusted.deviceID,
                        host: ep.host,
                        port: ep.port,
                        token: trusted.authToken,
                        timeout: 3.0
                    )
                } catch is CancellationError {
                    return
                } catch {
                    if existing == nil {
                        unmountedTrustedBonjourIDs.insert(ep.deviceID)
                        let isLocalDenied = Self.isLocalNetworkProhibited(error)
                        if isLocalDenied {
                            sawLocalNetworkProhibited = true
                        }
                        let isTimeout = !isLocalDenied && error.localizedDescription.contains("超时")
                        let timeoutCount = lock.withLock { () -> Int in
                            if isTimeout {
                                let next = (bonjourTimeoutCounts[ep.deviceID] ?? 0) + 1
                                bonjourTimeoutCounts[ep.deviceID] = next
                                return next
                            } else {
                                bonjourTimeoutCounts[ep.deviceID] = 0
                                return 0
                            }
                        }
                        Log.device.warning("Companion Bonjour probe failed device=\(String(ep.deviceID.prefix(8)), privacy: .public) endpoint=\(ep.host, privacy: .public):\(ep.port) timeoutCount=\(timeoutCount) error=\(error.localizedDescription, privacy: .public)")
                        if !isLocalDenied && timeoutCount >= 2 && suspectedHintCandidate == nil {
                            suspectedHintCandidate = "检测到「\(ep.name)」无线服务仍在广播但连接超时，可能被手机后台省电拦截；请点亮手机并在系统耗电管理中开启「允许完全后台行为」。"
                        }
                    }
                }
            }
        }

        // 2. 直连兜底：对尚未挂载且本轮 mDNS 未覆盖到的已信任手机，直接探测记忆的 lastHost:lastPort
        for trusted in trustStore.trustedDevices() {
            if Task.isCancelled { return }
            let alreadyMounted = lock.withLock { activeDevices[trusted.deviceID] != nil }
            if alreadyMounted || probedDeviceIDs.contains(trusted.deviceID) {
                continue
            }
            let host = trusted.lastHost.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !host.isEmpty, (1...65535).contains(trusted.lastPort) else { continue }
            let client = CompanionClient(
                deviceID: trusted.deviceID,
                host: host,
                port: trusted.lastPort,
                authToken: trusted.authToken
            )
            do {
                let info = try await client.fetchInfo(timeout: 2.5)
                if info.deviceId == trusted.deviceID {
                    try? await attachFromInfo(info, host: host, port: trusted.lastPort, token: trusted.authToken)
                }
            } catch {
                if Self.isLocalNetworkProhibited(error) {
                    sawLocalNetworkProhibited = true
                }
                Log.device.debug("Companion direct lastHost probe failed device=\(String(trusted.deviceID.prefix(8)), privacy: .public) endpoint=\(host, privacy: .public):\(trusted.lastPort) error=\(error.localizedDescription, privacy: .public)")
            }
        }

        // 3. 巡检当前挂载中的设备，单次抖动快速复检，连续 3 次失败或被撤销授权再下线
        let mounted = lock.withLock { Array(activeDevices.values) }
        for item in mounted {
            if Task.isCancelled { return }
            let client = CompanionClient(
                deviceID: item.deviceID,
                host: item.host,
                port: item.port,
                authToken: item.authToken
            )
            do {
                let latestInfo = try await client.fetchInfo(timeout: 10)
                let versionChanged = lock.withLock { () -> Bool in
                    consecutiveProbeFailures[item.deviceID] = 0
                    guard let existing = activeDevices[item.deviceID] else { return false }
                    let nextSupports = latestInfo.supportsCompanionUpdate ?? false
                    let changed = existing.appVersionName != latestInfo.appVersionName
                        || existing.appVersionCode != latestInfo.appVersionCode
                        || existing.supportsCompanionUpdate != nextSupports
                    if changed {
                        activeDevices[item.deviceID] = ActiveEndpoint(
                            deviceID: existing.deviceID,
                            host: existing.host,
                            port: existing.port,
                            authToken: existing.authToken,
                            info: existing.info,
                            appVersionName: latestInfo.appVersionName,
                            appVersionCode: latestInfo.appVersionCode,
                            supportsCompanionUpdate: nextSupports
                        )
                    }
                    return changed
                }
                if versionChanged {
                    notifyCompanionInfoUpdated()
                }
            } catch {
                if let match = endpoints.first(where: { $0.deviceID == item.deviceID }),
                   (match.host != item.host || match.port != item.port),
                   let trusted = trustStore.device(forDeviceID: item.deviceID) {
                    if (try? await probeAndAttach(
                        deviceID: trusted.deviceID,
                        host: match.host,
                        port: match.port,
                        token: trusted.authToken,
                        timeout: 3.0
                    )) != nil {
                        continue
                    }
                }
                let isAuthRevoked = (error as? DeviceError)?.localizedDescription.contains("撤销") == true
                if !isAuthRevoked {
                    try? await Task.sleep(nanoseconds: 600_000_000)
                    if (try? await client.fetchInfo(timeout: 5)) != nil {
                        lock.withLock { consecutiveProbeFailures[item.deviceID] = 0 }
                        continue
                    }
                }
                let failCount = lock.withLock { () -> Int in
                    let next = (consecutiveProbeFailures[item.deviceID] ?? 0) + 1
                    consecutiveProbeFailures[item.deviceID] = next
                    return next
                }
                Log.device.warning("Companion health probe failed device=\(String(item.deviceID.prefix(8)), privacy: .public) endpoint=\(item.host, privacy: .public):\(item.port) failure=\(failCount)/3 error=\(error.localizedDescription, privacy: .public)")
                if isAuthRevoked || failCount >= 3 {
                    let reason = isAuthRevoked ? "auth_revoked" : "probe_failed_\(failCount)_times: \(error.localizedDescription)"
                    detachDevice(rawDeviceID: item.deviceID, reason: reason)
                }
            }
        }

        // 4. 更新无设备页的本地网络权限 / 手机后台限制提示
        let activeIsEmpty = lock.withLock { () -> Bool in
            bonjourTimeoutCounts = bonjourTimeoutCounts.filter { unmountedTrustedBonjourIDs.contains($0.key) }
            return activeDevices.isEmpty
        }
        if activeIsEmpty && sawLocalNetworkProhibited {
            publishLocalNetworkBlocked(true)
            publishBackgroundRestrictionHint(CompanionClient.localNetworkProhibitedMessage)
        } else {
            publishLocalNetworkBlocked(false)
            let nextHint: String? = (activeIsEmpty && !unmountedTrustedBonjourIDs.isEmpty) ? suspectedHintCandidate : nil
            publishBackgroundRestrictionHint(nextHint)
        }
    }

    private func probeAndAttach(
        deviceID: String,
        host: String,
        port: Int,
        token: String,
        timeout: TimeInterval = 10
    ) async throws {
        let client = CompanionClient(deviceID: deviceID, host: host, port: port, authToken: token)
        let info = try await client.fetchInfo(timeout: timeout)
        trustStore.updateEndpoint(deviceID: deviceID, host: host, port: port)
        try await attachFromInfo(info, host: host, port: port, token: token)
    }

    private func attachFromInfo(_ info: CompanionInfoResponse, host: String, port: Int, token: String) async throws {
        let devID = Self.wrappedDeviceID(from: info.deviceId)
        let deviceInfo = DeviceInfo(
            id: devID,
            name: "\(info.name)（无线伴侣）",
            manufacturer: info.manufacturer,
            model: info.model,
            serialNumber: "\(host):\(port)",
            transport: .wifi
        )
        let supportsUpdate = info.supportsCompanionUpdate ?? false
        let active = ActiveEndpoint(
            deviceID: info.deviceId,
            host: host,
            port: port,
            authToken: token,
            info: deviceInfo,
            appVersionName: info.appVersionName,
            appVersionCode: info.appVersionCode,
            supportsCompanionUpdate: supportsUpdate
        )
        let (prev, versionChanged) = lock.withLock { () -> (ActiveEndpoint?, Bool) in
            let old = activeDevices[info.deviceId]
            activeDevices[info.deviceId] = active
            consecutiveProbeFailures[info.deviceId] = 0
            bonjourTimeoutCounts.removeAll()
            let changed = old?.appVersionName != active.appVersionName
                || old?.appVersionCode != active.appVersionCode
                || old?.supportsCompanionUpdate != active.supportsCompanionUpdate
            return (old, changed)
        }
        publishLocalNetworkBlocked(false)
        publishBackgroundRestrictionHint(nil)
        if prev?.info != deviceInfo || prev?.authToken != active.authToken {
            Log.device.info("Companion attached device=\(String(info.deviceId.prefix(8)), privacy: .public) name=\(info.name, privacy: .public) endpoint=\(host, privacy: .public):\(port) appVersion=\(info.appVersionName ?? "-", privacy: .public)(\(info.appVersionCode ?? 0))")
            emit(.attached(deviceInfo))
            emit(.stateChanged(devID, .ready))
        }
        if versionChanged || prev == nil {
            notifyCompanionInfoUpdated()
        }
    }

    private func notifyCompanionInfoUpdated() {
        let handler = lock.withLock { onCompanionInfoUpdated }
        if let handler {
            Task { @MainActor in
                handler()
            }
        }
    }

    private func detachDevice(rawDeviceID: String, reason: String? = nil) {
        let removed = lock.withLock { () -> ActiveEndpoint? in
            consecutiveProbeFailures.removeValue(forKey: rawDeviceID)
            return activeDevices.removeValue(forKey: rawDeviceID)
        }
        if let removed {
            Log.device.warning("Companion detached device=\(String(rawDeviceID.prefix(8)), privacy: .public) endpoint=\(removed.host, privacy: .public):\(removed.port) reason=\(reason ?? "unknown", privacy: .public)")
            emit(.detached(Self.wrappedDeviceID(from: rawDeviceID)))
        }
    }

    private func publishBackgroundRestrictionHint(_ hint: String?) {
        let (changed, handler) = lock.withLock { () -> (Bool, (@MainActor (String?) -> Void)?) in
            guard lastBackgroundHint != hint else { return (false, nil) }
            lastBackgroundHint = hint
            return (true, onBackgroundRestrictionHint)
        }
        if changed, let handler {
            Task { @MainActor in
                handler(hint)
            }
        }
    }

    private func publishLocalNetworkBlocked(_ blocked: Bool) {
        let (changed, handler) = lock.withLock { () -> (Bool, (@MainActor (Bool) -> Void)?) in
            guard lastLocalNetworkBlocked != blocked else { return (false, nil) }
            lastLocalNetworkBlocked = blocked
            return (true, onLocalNetworkBlocked)
        }
        if changed, let handler {
            Task { @MainActor in
                handler(blocked)
            }
        }
    }

    private func handleBonjourSearchDenied(_ denied: Bool) async {
        lock.withLock {
            browserDeniedLocalNetwork = denied
        }
        if denied {
            let empty = lock.withLock { activeDevices.isEmpty }
            if empty {
                publishLocalNetworkBlocked(true)
                publishBackgroundRestrictionHint(CompanionClient.localNetworkProhibitedMessage)
            }
        }
    }

    private static func isLocalNetworkProhibited(_ error: Error) -> Bool {
        if CompanionClient.isLocalNetworkProhibitedError(error) {
            return true
        }
        if let deviceError = error as? DeviceError,
           case .underlying(let msg) = deviceError,
           msg == CompanionClient.localNetworkProhibitedMessage {
            return true
        }
        return false
    }

    private func emit(_ event: DeviceEvent) {
        let targets = lock.withLock { Array(continuations.values) }
        for cont in targets {
            cont.yield(event)
        }
    }
}

private final class CompanionBonjourBrowser: NSObject, NetServiceBrowserDelegate, NetServiceDelegate, @unchecked Sendable {
    var onUpdate: (@Sendable ([DiscoveredCompanionEndpoint]) -> Void)?
    var onSearchDenied: (@Sendable (Bool) -> Void)?

    private var browser: NetServiceBrowser?
    private var services: [NetService] = []
    private var endpointsByServiceName: [String: DiscoveredCompanionEndpoint] = [:]

    func start() {
        if Thread.isMainThread {
            startOnMain()
        } else {
            DispatchQueue.main.async { [weak self] in
                self?.startOnMain()
            }
        }
    }

    func stop() {
        if Thread.isMainThread {
            stopOnMain()
        } else {
            DispatchQueue.main.async {
                self.stopOnMain()
            }
        }
    }

    private func startOnMain() {
        stopOnMain()
        let b = NetServiceBrowser()
        b.delegate = self
        b.searchForServices(ofType: "_harmonydroid._tcp.", inDomain: "local.")
        browser = b
    }

    private func stopOnMain() {
        browser?.stop()
        browser = nil
        for s in services { s.stop() }
        services.removeAll()
        endpointsByServiceName.removeAll()
    }

    func netServiceBrowser(_ browser: NetServiceBrowser, didFind service: NetService, moreComing: Bool) {
        Log.device.debug("Companion Bonjour didFind service=\(service.name, privacy: .public) moreComing=\(moreComing)")
        onSearchDenied?(false)
        service.delegate = self
        if !services.contains(where: { $0.name == service.name && $0.type == service.type }) {
            services.append(service)
        }
        service.startMonitoring()
        service.resolve(withTimeout: 5.0)
    }

    func netServiceBrowser(_ browser: NetServiceBrowser, didNotSearch errorDict: [String: NSNumber]) {
        Log.device.warning("Companion Bonjour didNotSearch errors=\(String(describing: errorDict), privacy: .public)")
        let errorCode = errorDict[NetService.errorCode]?.intValue ?? 0
        // -65570: kDNSServiceErr_PolicyDenied (Local Network permission denied)
        if errorCode == -65570 || errorCode == -72008 {
            onSearchDenied?(true)
        }
    }

    func netServiceBrowser(_ browser: NetServiceBrowser, didRemove service: NetService, moreComing: Bool) {
        Log.device.info("Companion Bonjour didRemove service=\(service.name, privacy: .public) moreComing=\(moreComing)")
        endpointsByServiceName.removeValue(forKey: service.name)
        service.stopMonitoring()
        services.removeAll { $0.name == service.name && $0.type == service.type }
        if !moreComing {
            notify()
        }
    }

    func netServiceDidResolveAddress(_ sender: NetService) {
        updateEndpoint(from: sender, txtData: sender.txtRecordData())
    }

    func netService(_ sender: NetService, didNotResolve errorDict: [String: NSNumber]) {
        Log.device.warning("Companion Bonjour didNotResolve service=\(sender.name, privacy: .public) errors=\(String(describing: errorDict), privacy: .public)")
    }

    func netService(_ sender: NetService, didUpdateTXTRecord data: Data) {
        updateEndpoint(from: sender, txtData: data)
    }

    private func updateEndpoint(from service: NetService, txtData: Data?) {
        guard service.port > 0,
              let host = Self.extractHostAddress(from: service.addresses) else {
            return
        }
        var txt: [String: String] = [:]
        if let txtData {
            let dict = NetService.dictionary(fromTXTRecord: txtData)
            for (key, valueData) in dict {
                if let str = String(data: valueData, encoding: .utf8) {
                    txt[key] = str
                }
            }
        }
        let devID = txt["id"]?.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let devID, !devID.isEmpty else { return }

        let model = txt["model"] ?? "Android"
        let mfg = txt["mfg"] ?? "Android"
        let name = txt["name"] ?? model

        let endpoint = DiscoveredCompanionEndpoint(
            deviceID: devID,
            serviceName: service.name,
            name: name,
            manufacturer: mfg,
            model: model,
            host: host,
            port: service.port,
            isTrusted: false
        )
        let prev = endpointsByServiceName[service.name]
        endpointsByServiceName[service.name] = endpoint
        if prev != endpoint {
            Log.device.info("Companion Bonjour endpoint resolved service=\(service.name, privacy: .public) device=\(String(devID.prefix(8)), privacy: .public) endpoint=\(host, privacy: .public):\(service.port)")
        }
        notify()
    }

    private func notify() {
        let sorted = endpointsByServiceName.values.sorted {
            $0.name.localizedStandardCompare($1.name) == .orderedAscending
        }
        onUpdate?(sorted)
    }

    private static func extractHostAddress(from addresses: [Data]?) -> String? {
        guard let addresses else { return nil }
        var fallbackIPv6: String?
        for addrData in addresses {
            let resolved: (isIPv4: Bool, host: String)? = addrData.withUnsafeBytes { rawBuffer in
                guard let baseAddr = rawBuffer.baseAddress?.assumingMemoryBound(to: sockaddr.self) else {
                    return nil
                }
                if Int32(baseAddr.pointee.sa_family) == AF_INET {
                    if var addr = rawBuffer.baseAddress?.assumingMemoryBound(to: sockaddr_in.self).pointee {
                        var buf = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
                        if let cStr = withUnsafePointer(to: &addr.sin_addr, { ptr in
                            inet_ntop(AF_INET, ptr, &buf, socklen_t(INET_ADDRSTRLEN))
                        }) {
                            return (true, String(cString: cStr))
                        }
                    }
                } else if Int32(baseAddr.pointee.sa_family) == AF_INET6 {
                    if var addr6 = rawBuffer.baseAddress?.assumingMemoryBound(to: sockaddr_in6.self).pointee {
                        var buf = [CChar](repeating: 0, count: Int(INET6_ADDRSTRLEN))
                        if let cStr = withUnsafePointer(to: &addr6.sin6_addr, { ptr in
                            inet_ntop(AF_INET6, ptr, &buf, socklen_t(INET6_ADDRSTRLEN))
                        }) {
                            let ip6 = String(cString: cStr)
                            if !ip6.hasPrefix("fe80:") {
                                return (false, ip6)
                            }
                        }
                    }
                }
                return nil
            }
            if let resolved {
                if resolved.isIPv4 { return resolved.host }
                fallbackIPv6 = fallbackIPv6 ?? resolved.host
            }
        }
        return fallbackIPv6
    }
}
