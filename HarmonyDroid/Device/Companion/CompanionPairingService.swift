import AppKit
import CryptoKit
import Darwin
import Foundation
import Network
import Observation

/// 负责手机端 Android 伴生 App 的扫码配对 HTTP 回调监听与局域网 APK 分发。
@MainActor
@Observable
final class CompanionPairingService {
    private(set) var isListening = false
    private(set) var port: UInt16 = 0
    private(set) var lanIPAddress: String?
    private(set) var pairingQRImage: NSImage?
    private(set) var apkDownloadURLString: String?
    private(set) var apkDownloadQRImage: NSImage?
    private(set) var pairingStatus: CompanionPairingStatus = .idle
    private(set) var currentSession: CompanionPairingQRSession
    private(set) var hasBundledAPK: Bool = false
    private(set) var bundledAPKSizeBytes: UInt64?

    let trustStore: CompanionTrustStore
    private var listener: NWListener?
    private let queue = DispatchQueue(label: "harmonydroid.companion.pairing")
    private let stateBox: PairingServerBox
    private var onDevicePaired: (@MainActor (TrustedCompanionDevice) -> Void)?

    init(trustStore: CompanionTrustStore = CompanionTrustStore()) {
        self.trustStore = trustStore
        let initialSession = CompanionPairingQRSession.generate(
            macID: trustStore.macID,
            macName: trustStore.macName
        )
        self.currentSession = initialSession
        let apkURL = Self.resolveCompanionAPKURL()
        self.stateBox = PairingServerBox(
            session: initialSession,
            apkURL: apkURL,
            trustStore: trustStore
        )
        self.hasBundledAPK = apkURL != nil
        self.bundledAPKSizeBytes = Self.fileSize(of: apkURL)
    }

    func configureOnDevicePaired(_ handler: @escaping @MainActor (TrustedCompanionDevice) -> Void) {
        onDevicePaired = handler
    }

    func startListening() {
        refreshAPKAvailability()
        if listener != nil, isListening {
            rebuildQRCodes()
            return
        }
        stopListening()

        do {
            let newListener = try NWListener(using: .tcp)
            let box = self.stateBox
            newListener.stateUpdateHandler = { [weak self] newState in
                Task { @MainActor [weak self] in
                    self?.handleListenerState(newState)
                }
            }
            newListener.newConnectionHandler = { [weak self] connection in
                let connQueue = DispatchQueue(
                    label: "harmonydroid.companion.pairconn.\(UUID().uuidString.prefix(8))",
                    qos: .userInitiated
                )
                let handler = PairingConnectionHandler(
                    connection: connection,
                    queue: connQueue,
                    box: box
                ) { [weak self] pairedDevice, nextSession in
                    Task { @MainActor [weak self] in
                        self?.handlePairedDevice(pairedDevice, nextSession: nextSession)
                    }
                } onPairingRejected: { [weak self] reason in
                    Task { @MainActor [weak self] in
                        self?.pairingStatus = .failed(reason)
                    }
                }
                handler.start()
            }
            listener = newListener
            newListener.start(queue: queue)
            pairingStatus = .waitingScan
        } catch {
            isListening = false
            pairingStatus = .failed("启动本地配对服务失败：\(error.localizedDescription)")
        }
    }

    func stopListening() {
        listener?.cancel()
        listener = nil
        stateBox.cancelAllHandlers()
        isListening = false
        port = 0
        if case .waitingScan = pairingStatus {
            pairingStatus = .idle
        }
    }

    func refreshPairingQR() {
        let next = CompanionPairingQRSession.generate(
            macID: trustStore.macID,
            macName: trustStore.macName
        )
        currentSession = next
        stateBox.update(session: next, apkURL: Self.resolveCompanionAPKURL())
        if isListening {
            pairingStatus = .waitingScan
        }
        rebuildQRCodes()
    }

    func refreshAPKAvailability() {
        let apkURL = Self.resolveCompanionAPKURL()
        hasBundledAPK = apkURL != nil
        bundledAPKSizeBytes = Self.fileSize(of: apkURL)
        stateBox.update(session: currentSession, apkURL: apkURL)
    }

    private func handleListenerState(_ newState: NWListener.State) {
        switch newState {
        case .ready:
            isListening = true
            port = listener?.port?.rawValue ?? 0
            pairingStatus = .waitingScan
            rebuildQRCodes()
        case .failed(let err):
            isListening = false
            pairingStatus = .failed(err.localizedDescription)
        case .cancelled:
            isListening = false
        default:
            break
        }
    }

    private func rebuildQRCodes() {
        let ip = QuickDropWebServer.primaryLANIPv4Address()
        lanIPAddress = ip
        guard isListening, port > 0, let ip else {
            pairingQRImage = nil
            apkDownloadURLString = nil
            apkDownloadQRImage = nil
            return
        }
        let pairPayload = currentSession.qrPayload(host: ip, port: port)
        pairingQRImage = ADBDiscoveryService.renderQRCode(from: pairPayload)

        let apkURLStr = "http://\(ip):\(port)/apk"
        apkDownloadURLString = apkURLStr
        apkDownloadQRImage = ADBDiscoveryService.renderQRCode(from: apkURLStr)
    }

    private func handlePairedDevice(_ device: TrustedCompanionDevice, nextSession: CompanionPairingQRSession) {
        currentSession = nextSession
        rebuildQRCodes()
        pairingStatus = .paired(deviceName: device.name, endpoint: "\(device.lastHost):\(device.lastPort)")
        onDevicePaired?(device)
    }

    nonisolated static func resolveCompanionAPKURL() -> URL? {
        if let bundled = Bundle.main.url(forResource: "HarmonyDroid-Companion", withExtension: "apk"),
           FileManager.default.fileExists(atPath: bundled.path) {
            return bundled
        }

        let candidates = [
            URL(fileURLWithPath: FileManager.default.currentDirectoryPath)
                .appendingPathComponent("dist/HarmonyDroid-Companion.apk"),
            URL(fileURLWithPath: FileManager.default.currentDirectoryPath)
                .appendingPathComponent("AndroidCompanion/app/build/outputs/apk/release/HarmonyDroid-Companion.apk"),
        ]
        for url in candidates where FileManager.default.fileExists(atPath: url.path) {
            return url
        }

        var parent = Bundle.main.bundleURL.deletingLastPathComponent()
        for _ in 0..<4 {
            let distAPK = parent.appendingPathComponent("dist/HarmonyDroid-Companion.apk")
            if FileManager.default.fileExists(atPath: distAPK.path) {
                return distAPK
            }
            let buildAPK = parent.appendingPathComponent("AndroidCompanion/app/build/outputs/apk/release/HarmonyDroid-Companion.apk")
            if FileManager.default.fileExists(atPath: buildAPK.path) {
                return buildAPK
            }
            parent = parent.deletingLastPathComponent()
        }
        return nil
    }

    private nonisolated static func fileSize(of url: URL?) -> UInt64? {
        guard let url,
              let attrs = try? FileManager.default.attributesOfItem(atPath: url.path),
              let num = attrs[.size] as? NSNumber else {
            return nil
        }
        return num.uint64Value
    }

    nonisolated static func resolveBundledCompanionAPKInfo() -> BundledCompanionAPKInfo? {
        guard let apkURL = resolveCompanionAPKURL(),
              FileManager.default.fileExists(atPath: apkURL.path) else {
            return nil
        }
        let metaURL = apkURL.deletingLastPathComponent().appendingPathComponent("companion-apk-meta.json")
        guard FileManager.default.fileExists(atPath: metaURL.path),
              let metaData = try? Data(contentsOf: metaURL),
              let decoded = try? JSONDecoder().decode(BundledCompanionAPKMeta.self, from: metaData),
              decoded.versionCode > 0,
              !decoded.versionName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return nil
        }

        let actualSize = fileSize(of: apkURL) ?? 0
        guard actualSize > 0 else { return nil }
        if decoded.sizeBytes > 0 && decoded.sizeBytes != actualSize {
            return nil
        }

        let resolvedSha: String
        let trimmedSha = decoded.sha256.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let computedSha = computeFileSHA256(at: apkURL)
        if trimmedSha.count == 64 {
            if let computedSha, computedSha != trimmedSha {
                return nil
            }
            resolvedSha = trimmedSha
        } else {
            guard let computedSha else { return nil }
            resolvedSha = computedSha
        }

        let resolvedMeta = BundledCompanionAPKMeta(
            versionName: decoded.versionName.trimmingCharacters(in: .whitespacesAndNewlines),
            versionCode: decoded.versionCode,
            sha256: resolvedSha,
            sizeBytes: actualSize
        )
        return BundledCompanionAPKInfo(apkURL: apkURL, meta: resolvedMeta)
    }

    nonisolated static func downloadAPKFilename(for meta: BundledCompanionAPKMeta?) -> String {
        guard let meta else {
            return "HarmonyDroid-Companion.apk"
        }
        let allowed = CharacterSet(charactersIn: "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz._-")
        let cleaned = meta.versionName
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .unicodeScalars
            .map { allowed.contains($0) ? Character($0) : "_" }
        let safeVer = String(cleaned).isEmpty ? "unknown" : String(cleaned)
        return "HarmonyDroid-Companion-v\(safeVer)-b\(meta.versionCode).apk"
    }

    private nonisolated static func computeFileSHA256(at url: URL) -> String? {
        guard let handle = try? FileHandle(forReadingFrom: url) else {
            return nil
        }
        defer { try? handle.close() }
        var hasher = SHA256()
        while true {
            guard let chunk = try? handle.read(upToCount: 256 * 1024), !chunk.isEmpty else {
                break
            }
            hasher.update(data: chunk)
        }
        let digest = hasher.finalize()
        return digest.map { String(format: "%02x", $0) }.joined()
    }
}

private final class PairingServerBox: @unchecked Sendable {
    private let lock = NSLock()
    private var session: CompanionPairingQRSession
    private var apkURL: URL?
    private var handlers: [UUID: PairingConnectionHandler] = [:]
    let trustStore: CompanionTrustStore

    init(session: CompanionPairingQRSession, apkURL: URL?, trustStore: CompanionTrustStore) {
        self.session = session
        self.apkURL = apkURL
        self.trustStore = trustStore
    }

    func update(session: CompanionPairingQRSession, apkURL: URL?) {
        lock.withLock {
            self.session = session
            self.apkURL = apkURL
        }
    }

    func currentSession() -> CompanionPairingQRSession {
        lock.withLock { session }
    }

    func rotateSession(macID: String, macName: String) -> CompanionPairingQRSession {
        let next = CompanionPairingQRSession.generate(macID: macID, macName: macName)
        lock.withLock {
            session = next
        }
        return next
    }

    func currentAPKURL() -> URL? {
        lock.withLock { apkURL }
    }

    func registerHandler(_ handler: PairingConnectionHandler, id: UUID) {
        lock.withLock { handlers[id] = handler }
    }

    func unregisterHandler(id: UUID) {
        lock.withLock { _ = handlers.removeValue(forKey: id) }
    }

    func cancelAllHandlers() {
        let all = lock.withLock { () -> [PairingConnectionHandler] in
            let list = Array(handlers.values)
            handlers.removeAll()
            return list
        }
        for h in all {
            h.closeConnection()
        }
    }
}

private final class PairingConnectionHandler: @unchecked Sendable {
    private static let maxRequestBodyBytes = 64 * 1024
    private let id = UUID()
    private let connection: NWConnection
    private let queue: DispatchQueue
    private let box: PairingServerBox
    private let onPaired: @Sendable (TrustedCompanionDevice, CompanionPairingQRSession) -> Void
    private let onPairingRejected: @Sendable (String) -> Void
    private var buffer = Data()
    private var headerParsed = false
    private var method = ""
    private var path = ""
    private var expectedBodyLength = 0
    private var bodyStartIndex = 0
    private var isClosed = false

    init(
        connection: NWConnection,
        queue: DispatchQueue,
        box: PairingServerBox,
        onPaired: @escaping @Sendable (TrustedCompanionDevice, CompanionPairingQRSession) -> Void,
        onPairingRejected: @escaping @Sendable (String) -> Void
    ) {
        self.connection = connection
        self.queue = queue
        self.box = box
        self.onPaired = onPaired
        self.onPairingRejected = onPairingRejected
    }

    func start() {
        box.registerHandler(self, id: id)
        connection.stateUpdateHandler = { [weak self] state in
            if case .failed = state {
                self?.closeConnection()
            } else if case .cancelled = state {
                self?.closeConnection()
            }
        }
        connection.start(queue: queue)
        receiveLoop()
    }

    func closeConnection() {
        guard !isClosed else { return }
        isClosed = true
        connection.cancel()
        box.unregisterHandler(id: id)
    }

    private func receiveLoop() {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 64 * 1024) { [weak self] data, _, isComplete, error in
            guard let self, !self.isClosed else { return }
            if error != nil {
                self.closeConnection()
                return
            }
            if let data, !data.isEmpty {
                self.buffer.append(data)
            }

            if !self.headerParsed {
                let delimiter = Data("\r\n\r\n".utf8)
                if let range = self.buffer.range(of: delimiter) {
                    let headerData = self.buffer.subdata(in: self.buffer.startIndex..<range.lowerBound)
                    guard let headerText = String(data: headerData, encoding: .utf8),
                          let parsed = QuickDropWebServer.parseHTTPHeaderBlock(headerText),
                          let comps = URLComponents(string: "http://localhost" + parsed.target) else {
                        self.sendJSON(status: "400 Bad Request", obj: ["ok": false, "error": "invalid_http_request"])
                        return
                    }
                    self.headerParsed = true
                    self.method = parsed.method
                    self.path = comps.path
                    if let rawLen = parsed.headers["content-length"] {
                        let trimmed = rawLen.trimmingCharacters(in: .whitespaces)
                        guard let parsedLen = Int(trimmed), parsedLen >= 0 else {
                            self.sendJSON(status: "400 Bad Request", obj: ["ok": false, "error": "invalid_content_length"])
                            return
                        }
                        guard parsedLen <= Self.maxRequestBodyBytes else {
                            self.sendJSON(status: "413 Payload Too Large", obj: ["ok": false, "error": "payload_too_large"])
                            return
                        }
                        self.expectedBodyLength = parsedLen
                    } else {
                        self.expectedBodyLength = 0
                    }
                    self.bodyStartIndex = range.upperBound
                } else if self.buffer.count > 64 * 1024 {
                    self.sendJSON(status: "431 Request Header Fields Too Large", obj: ["ok": false, "error": "header_too_large"])
                    return
                }
            }

            if self.headerParsed {
                let availableBody = self.buffer.count - self.bodyStartIndex
                if availableBody >= self.expectedBodyLength {
                    let bodyData = self.expectedBodyLength > 0
                        ? self.buffer.subdata(in: self.bodyStartIndex..<(self.bodyStartIndex + self.expectedBodyLength))
                        : Data()
                    self.dispatch(method: self.method, path: self.path, body: bodyData)
                    return
                }
            }

            if isComplete {
                self.closeConnection()
                return
            }
            self.receiveLoop()
        }
    }

    private func dispatch(method: String, path: String, body: Data) {
        switch (method, path) {
        case ("GET", "/apk"), ("HEAD", "/apk"):
            let apkURL = box.currentAPKURL()
            let sizeText: String
            if let apkURL,
               let attrs = try? FileManager.default.attributesOfItem(atPath: apkURL.path),
               let size = attrs[.size] as? NSNumber {
                sizeText = PathUtils.formatCompactStorage(size.uint64Value)
            } else {
                sizeText = "约 3--5 MB"
            }
            let htmlData = Data(Self.apkLandingHTML(hasLocalAPK: apkURL != nil, sizeLabel: sizeText).utf8)
            sendData(
                status: "200 OK",
                contentType: "text/html; charset=utf-8",
                data: htmlData,
                includeBody: method != "HEAD"
            )

        case ("GET", "/download/HarmonyDroid-Companion.apk"), ("HEAD", "/download/HarmonyDroid-Companion.apk"):
            guard let apkURL = box.currentAPKURL(),
                  let attrs = try? FileManager.default.attributesOfItem(atPath: apkURL.path),
                  let fileSize = (attrs[.size] as? NSNumber)?.uint64Value else {
                let redirect = "HTTP/1.1 302 Found\r\nLocation: https://github.com/HarmonyChang/harmony-droid/releases/latest\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                connection.send(content: Data(redirect.utf8), completion: .contentProcessed { [weak self] _ in
                    self?.closeConnection()
                })
                return
            }
            let downloadName = CompanionPairingService.downloadAPKFilename(
                for: CompanionPairingService.resolveBundledCompanionAPKInfo()?.meta
            )
            let header = "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.android.package-archive\r\nContent-Disposition: attachment; filename=\"\(downloadName)\"\r\nContent-Length: \(fileSize)\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
            if method == "HEAD" {
                connection.send(content: Data(header.utf8), completion: .contentProcessed { [weak self] _ in
                    self?.closeConnection()
                })
                return
            }
            guard let handle = try? FileHandle(forReadingFrom: apkURL) else {
                sendJSON(status: "404 Not Found", obj: ["ok": false, "error": "apk_unreadable"])
                return
            }
            connection.send(content: Data(header.utf8), completion: .contentProcessed { [weak self] err in
                if err != nil {
                    try? handle.close()
                    self?.closeConnection()
                    return
                }
                self?.streamAPKHandle(handle)
            })

        case ("POST", "/pair/complete"):
            handlePairComplete(body: body)

        default:
            sendJSON(status: "404 Not Found", obj: ["ok": false, "error": "not_found"])
        }
    }

    private func streamAPKHandle(_ handle: FileHandle) {
        let chunk = handle.readData(ofLength: 64 * 1024)
        if chunk.isEmpty {
            try? handle.close()
            closeConnection()
            return
        }
        connection.send(content: chunk, completion: .contentProcessed { [weak self] err in
            if err != nil {
                try? handle.close()
                self?.closeConnection()
                return
            }
            self?.streamAPKHandle(handle)
        })
    }

    private func handlePairComplete(body: Data) {
        guard let req = try? JSONDecoder().decode(CompanionPairCompleteRequest.self, from: body) else {
            onPairingRejected("收到的配对请求格式无效")
            sendJSON(status: "400 Bad Request", obj: ["ok": false, "error": "请求格式无效"])
            return
        }

        let current = box.currentSession()
        guard req.code == current.code else {
            onPairingRejected("配对码已过期或失效，请刷新二维码")
            sendJSON(status: "403 Forbidden", obj: ["ok": false, "error": "配对码已过期或无效，请在 Mac 端刷新二维码后重试"])
            return
        }

        guard !req.deviceId.isEmpty, !req.authToken.isEmpty, (1...65535).contains(req.port) else {
            onPairingRejected("手机上报的设备凭证不完整")
            sendJSON(status: "400 Bad Request", obj: ["ok": false, "error": "设备信息不完整"])
            return
        }

        let candidateHost = req.host.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolvedHost: String
        if !candidateHost.isEmpty, candidateHost != "0.0.0.0", candidateHost != "127.0.0.1" {
            resolvedHost = candidateHost
        } else if let peerIP = Self.extractPeerHost(from: connection.endpoint) {
            resolvedHost = peerIP
        } else {
            onPairingRejected("无法识别手机局域网 IP 地址")
            sendJSON(status: "400 Bad Request", obj: ["ok": false, "error": "无法识别手机局域网地址"])
            return
        }

        let device = TrustedCompanionDevice(
            deviceID: req.deviceId,
            name: req.name.isEmpty ? req.model : req.name,
            manufacturer: req.manufacturer.isEmpty ? "Android" : req.manufacturer,
            model: req.model.isEmpty ? "Android" : req.model,
            androidVersion: req.androidVersion,
            authToken: req.authToken,
            lastHost: resolvedHost,
            lastPort: req.port,
            pairedAt: Date()
        )
        box.trustStore.save(device)
        let nextSession = box.rotateSession(macID: current.macID, macName: current.macName)

        sendJSON(status: "200 OK", obj: [
            "ok": true,
            "macId": current.macID,
            "macName": current.macName,
        ])
        onPaired(device, nextSession)
    }

    private func sendJSON(status: String, obj: [String: Any]) {
        let data = (try? JSONSerialization.data(withJSONObject: obj)) ?? Data("{}".utf8)
        sendData(status: status, contentType: "application/json; charset=utf-8", data: data)
    }

    private func sendData(status: String, contentType: String, data: Data, includeBody: Bool = true) {
        let header = "HTTP/1.1 \(status)\r\nContent-Type: \(contentType)\r\nContent-Length: \(data.count)\r\nConnection: close\r\n\r\n"
        var packet = Data(header.utf8)
        if includeBody {
            packet.append(data)
        }
        connection.send(content: packet, completion: .contentProcessed { [weak self] _ in
            self?.closeConnection()
        })
    }

    private static func extractPeerHost(from endpoint: NWEndpoint) -> String? {
        guard case .hostPort(let host, _) = endpoint else { return nil }
        var raw = "\(host)"
        if let pctIdx = raw.firstIndex(of: "%") {
            raw = String(raw[..<pctIdx])
        }
        if raw.hasPrefix("::ffff:") {
            raw = String(raw.dropFirst("::ffff:".count))
        }
        return raw.isEmpty ? nil : raw
    }

    private static func apkLandingHTML(hasLocalAPK: Bool, sizeLabel: String) -> String {
        let actionHref = hasLocalAPK
            ? "/download/HarmonyDroid-Companion.apk"
            : "https://github.com/HarmonyChang/harmony-droid/releases/latest"
        return """
        <!doctype html>
        <html lang="zh-CN">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width,initial-scale=1">
          <title>HarmonyDroid 无线伴侣 · 下载</title>
          <style>
            body{margin:0;padding:24px;font-family:-apple-system,BlinkMacSystemFont,"PingFang SC",sans-serif;background:#f4f6f9;color:#1a222c}
            .card{max-width:440px;margin:20px auto;background:#fff;border-radius:16px;padding:24px;box-shadow:0 6px 24px rgba(26,34,44,.08)}
            h1{margin:0 0 6px;font-size:21px}
            p{margin:0 0 14px;color:#647282;font-size:14px;line-height:1.55}
            .btn{display:block;text-align:center;background:#2c5e8a;color:#fff;text-decoration:none;font-weight:600;font-size:16px;padding:14px 18px;border-radius:12px;margin:18px 0 12px}
            .tip{background:#e7eff7;color:#2c5e8a;border-radius:10px;padding:12px;font-size:13px;line-height:1.5}
          </style>
        </head>
        <body>
          <div class="card">
            <h1>HarmonyDroid 无线伴侣</h1>
            <p>安装包大小 \(sizeLabel) · 安装后无需开发者选项，同一 Wi-Fi 下高速浏览全量相册与双向传文件。</p>
            <a class="btn" href="\(actionHref)">下载 Android 伴侣 APK</a>
            <div class="tip">若在微信内置浏览器中无法直接下载，请点击右上角 <b>···</b> 选择「在浏览器中打开」即可下载安装。</div>
          </div>
        </body>
        </html>
        """
    }
}
