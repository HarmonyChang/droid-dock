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

/// 伴生 App 设备后端：通过 Bonjour 监听 `_droiddock._tcp.`，对已信任设备自动鉴权上线并维护断线重连探测。
final class CompanionDeviceBackend: DeviceBackend, @unchecked Sendable {
    static let deviceIDPrefix = "companion:"

    private struct ActiveEndpoint: Sendable {
        let deviceID: String
        let host: String
        let port: Int
        let authToken: String
        let info: DeviceInfo
    }

    private let trustStore: CompanionTrustStore
    private let browser = CompanionBonjourBrowser()
    private let lock = NSLock()
    private var continuations: [UUID: AsyncStream<DeviceEvent>.Continuation] = [:]
    private var activeDevices: [String: ActiveEndpoint] = [:]
    private var consecutiveProbeFailures: [String: Int] = [:]
    private var discoveredEndpoints: [DiscoveredCompanionEndpoint] = []
    private var isStarted = false
    private var monitorTask: Task<Void, Never>?
    private var onDiscoveredUpdate: (@MainActor ([DiscoveredCompanionEndpoint]) -> Void)?

    init(trustStore: CompanionTrustStore = CompanionTrustStore()) {
        self.trustStore = trustStore
        browser.onUpdate = { [weak self] list in
            Task { [weak self] in
                await self?.handleBonjourUpdate(list)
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
        detachDevice(rawDeviceID: rawID)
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
        detachDevice(rawDeviceID: rawID)
        updateDiscoveredTrustFlags()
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
        browser.start()
        monitorTask = Task.detached(priority: .utility) { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 10_000_000_000)
                guard !Task.isCancelled, let self else { break }
                let endpoints = self.lock.withLock { self.discoveredEndpoints }
                await self.probeTrustedAndActive(endpoints: endpoints)
            }
        }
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
        // 1. 对通过 Bonjour 发现的已信任手机自动尝试鉴权连接
        for ep in endpoints {
            guard let trusted = trustStore.device(forDeviceID: ep.deviceID) else { continue }
            let existing = lock.withLock { activeDevices[ep.deviceID] }
            if existing == nil || existing?.host != ep.host || existing?.port != ep.port {
                try? await probeAndAttach(
                    deviceID: trusted.deviceID,
                    host: ep.host,
                    port: ep.port,
                    token: trusted.authToken
                )
            }
        }

        // 2. 巡检当前挂载中的设备，一旦手机关闭服务或取消授权立即下线
        let mounted = lock.withLock { Array(activeDevices.values) }
        for item in mounted {
            let client = CompanionClient(
                deviceID: item.deviceID,
                host: item.host,
                port: item.port,
                authToken: item.authToken
            )
            do {
                _ = try await client.fetchInfo()
                lock.withLock { consecutiveProbeFailures[item.deviceID] = 0 }
            } catch {
                if let match = endpoints.first(where: { $0.deviceID == item.deviceID }),
                   let trusted = trustStore.device(forDeviceID: item.deviceID) {
                    if (try? await probeAndAttach(
                        deviceID: trusted.deviceID,
                        host: match.host,
                        port: match.port,
                        token: trusted.authToken
                    )) != nil {
                        continue
                    }
                }
                let isAuthRevoked = (error as? DeviceError)?.localizedDescription.contains("撤销") == true
                let failCount = lock.withLock { () -> Int in
                    let next = (consecutiveProbeFailures[item.deviceID] ?? 0) + 1
                    consecutiveProbeFailures[item.deviceID] = next
                    return next
                }
                if isAuthRevoked || failCount >= 2 {
                    detachDevice(rawDeviceID: item.deviceID)
                }
            }
        }
    }

    private func probeAndAttach(deviceID: String, host: String, port: Int, token: String) async throws {
        let client = CompanionClient(deviceID: deviceID, host: host, port: port, authToken: token)
        let info = try await client.fetchInfo()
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
        let active = ActiveEndpoint(
            deviceID: info.deviceId,
            host: host,
            port: port,
            authToken: token,
            info: deviceInfo
        )
        let prev = lock.withLock { () -> ActiveEndpoint? in
            let old = activeDevices[info.deviceId]
            activeDevices[info.deviceId] = active
            consecutiveProbeFailures[info.deviceId] = 0
            return old
        }
        if prev?.info != deviceInfo || prev?.authToken != active.authToken {
            emit(.attached(deviceInfo))
            emit(.stateChanged(devID, .ready))
        }
    }

    private func detachDevice(rawDeviceID: String) {
        let removed = lock.withLock { () -> ActiveEndpoint? in
            consecutiveProbeFailures.removeValue(forKey: rawDeviceID)
            return activeDevices.removeValue(forKey: rawDeviceID)
        }
        if removed != nil {
            emit(.detached(Self.wrappedDeviceID(from: rawDeviceID)))
        }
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
        b.searchForServices(ofType: "_droiddock._tcp.", inDomain: "local.")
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
        service.delegate = self
        if !services.contains(where: { $0.name == service.name && $0.type == service.type }) {
            services.append(service)
        }
        service.startMonitoring()
        service.resolve(withTimeout: 5.0)
    }

    func netServiceBrowser(_ browser: NetServiceBrowser, didRemove service: NetService, moreComing: Bool) {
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
        endpointsByServiceName[service.name] = endpoint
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
