import Foundation

/// Mac 端已信任并配对的 Android 伴生设备凭证。
struct TrustedCompanionDevice: Codable, Sendable, Equatable, Identifiable {
    var id: String { deviceID }
    let deviceID: String
    let name: String
    let manufacturer: String
    let model: String
    let androidVersion: String
    let authToken: String
    let lastHost: String
    let lastPort: Int
    let pairedAt: Date
}

/// 局域网内通过 Bonjour/mDNS 发现的 Android 伴生服务端点。
struct DiscoveredCompanionEndpoint: Identifiable, Sendable, Equatable {
    var id: String { deviceID }
    let deviceID: String
    let serviceName: String
    let name: String
    let manufacturer: String
    let model: String
    let host: String
    let port: Int
    let isTrusted: Bool
}

/// 伴生 App 扫码配对一次性会话凭证。
struct CompanionPairingQRSession: Sendable, Equatable {
    let macID: String
    let macName: String
    let code: String

    func qrPayload(host: String, port: UInt16) -> String {
        var components = URLComponents()
        components.scheme = "harmonydroid"
        components.host = "pair"
        components.queryItems = [
            URLQueryItem(name: "v", value: "1"),
            URLQueryItem(name: "host", value: host),
            URLQueryItem(name: "port", value: "\(port)"),
            URLQueryItem(name: "code", value: code),
            URLQueryItem(name: "macId", value: macID),
            URLQueryItem(name: "name", value: macName),
        ]
        return components.string ?? "harmonydroid://pair?v=1&host=\(host)&port=\(port)&code=\(code)"
    }

    static func generate(macID: String, macName: String) -> CompanionPairingQRSession {
        let digits = Array("0123456789")
        let code = String((0..<6).compactMap { _ in digits.randomElement() })
        return CompanionPairingQRSession(macID: macID, macName: macName, code: code)
    }
}

enum CompanionPairingStatus: Equatable, Sendable {
    case idle
    case waitingScan
    case paired(deviceName: String, endpoint: String)
    case failed(String)

    var message: String {
        switch self {
        case .idle:
            return "未启动无线伴侣配对监听"
        case .waitingScan:
            return "正在同一 Wi-Fi 下等待手机端伴生 App 扫码配对…"
        case .paired(let deviceName, let endpoint):
            return "已成功配对「\(deviceName)」（\(endpoint)），正在自动上线…"
        case .failed(let reason):
            return "配对失败：\(reason)"
        }
    }
}

// MARK: - 局域网 REST 协议 DTO

struct CompanionStorageDto: Codable, Sendable {
    let id: UInt32
    let name: String
    let totalBytes: UInt64
    let freeBytes: UInt64
}

struct CompanionStatusDto: Codable, Sendable {
    let batteryLevel: Int?
    let chargingState: String
    let batteryTempCelsius: Double?
    let networkType: String
    let wifiSSID: String?
    let ipAddress: String?
    let androidVersion: String?
    let connectionDetail: String?
    let updatedAtMs: Int64

    func toDeviceStatusInfo() -> DeviceStatusInfo {
        let charging: DeviceStatusInfo.ChargingState
        switch chargingState.lowercased() {
        case "charging": charging = .charging
        case "full": charging = .full
        case "discharging": charging = .discharging
        default: charging = .unknown
        }

        let network: DeviceStatusInfo.NetworkType
        switch networkType.lowercased() {
        case "wifi": network = .wifi
        case "5g": network = .cellular5G
        case "4g": network = .cellular4G
        case "3g": network = .cellular3G
        case "cellular": network = .cellular
        case "ethernet": network = .ethernet
        case "offline": network = .offline
        default: network = .unavailable
        }

        let cleanAndroid = androidVersion?.trimmingCharacters(in: .whitespacesAndNewlines)
        let formattedAndroid = cleanAndroid.flatMap { val -> String? in
            guard !val.isEmpty else { return nil }
            return val.lowercased().hasPrefix("android") ? val : "Android \(val)"
        }

        return DeviceStatusInfo(
            batteryLevel: batteryLevel,
            chargingState: charging,
            batteryTempCelsius: batteryTempCelsius,
            networkType: network,
            wifiSSID: wifiSSID?.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty,
            ipAddress: ipAddress?.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty,
            androidVersion: formattedAndroid,
            connectionDetail: connectionDetail?.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty ?? "伴生 App · Wi-Fi",
            updatedAt: Date(timeIntervalSince1970: TimeInterval(updatedAtMs) / 1000.0)
        )
    }
}

struct CompanionInfoResponse: Codable, Sendable {
    let protocolVersion: Int
    let deviceId: String
    let name: String
    let manufacturer: String
    let model: String
    let androidVersion: String
    let hasAllFilesAccess: Bool
    let storages: [CompanionStorageDto]
    let status: CompanionStatusDto?
    let appVersionName: String?
    let appVersionCode: Int?
    let supportsCompanionUpdate: Bool?
}

struct CompanionUpdateStageResponse: Codable, Sendable, Equatable {
    let ok: Bool
    let versionName: String
    let versionCode: Int
    let sha256: String
    let sizeBytes: UInt64
}

struct BundledCompanionAPKMeta: Codable, Sendable, Equatable {
    let versionName: String
    let versionCode: Int
    let sha256: String
    let sizeBytes: UInt64
}

struct BundledCompanionAPKInfo: Sendable, Equatable {
    let apkURL: URL
    let meta: BundledCompanionAPKMeta
}

struct CompanionAppUpdateNotice: Sendable, Equatable {
    let deviceID: DeviceID
    let deviceName: String
    let currentVersionName: String?
    let currentVersionCode: Int?
    let targetVersionName: String
    let targetVersionCode: Int
    let apkSizeBytes: UInt64
    let supportsDirectPush: Bool

    var dismissalKey: String {
        "\(deviceID.rawValue)|\(targetVersionCode)|\(targetVersionName)"
    }
}

enum CompanionPushUpdateState: Equatable, Sendable {
    case idle
    case pushing(progress: Double)
    case pushed(versionName: String, versionCode: Int)
    case failed(String)
}

struct CompanionNodeDto: Codable, Sendable {
    let id: String
    let mediaId: String?
    let storageId: UInt32
    let path: String
    let name: String
    let isDirectory: Bool
    let size: UInt64
    let modifiedMs: Int64?
    let kind: String

    func toRemoteNode() -> RemoteNode {
        let resolvedKind: MediaKind
        if isDirectory {
            resolvedKind = .other
        } else {
            switch kind.lowercased() {
            case "photo": resolvedKind = .photo
            case "video": resolvedKind = .video
            case "audio": resolvedKind = .audio
            case "document": resolvedKind = .document
            default: resolvedKind = PathUtils.inferMediaKind(filename: name)
            }
        }
        let date = modifiedMs.flatMap { $0 > 0 ? Date(timeIntervalSince1970: TimeInterval($0) / 1000.0) : nil }
        return RemoteNode(
            id: id,
            storageID: storageId,
            path: PathUtils.normalize(path),
            name: name,
            isDirectory: isDirectory,
            size: size,
            modified: date,
            kind: resolvedKind
        )
    }
}

struct CompanionListResponse: Codable, Sendable {
    let storageId: UInt32
    let dir: String
    let items: [CompanionNodeDto]
}

struct CompanionMediaResponse: Codable, Sendable {
    let storageId: UInt32
    let items: [CompanionNodeDto]
}

struct CompanionPairCompleteRequest: Codable, Sendable {
    let code: String
    let deviceId: String
    let name: String
    let manufacturer: String
    let model: String
    let androidVersion: String
    let host: String
    let port: Int
    let authToken: String
}

/// 持久化管理本机 Mac 身份与已配对 Android 伴生设备凭证。
final class CompanionTrustStore: @unchecked Sendable {
    private static let macIDKey = "harmonydroid.companion.macID"
    private static let defaultTrustedKey = "harmonydroid.companion.trustedDevices"

    private let defaults: UserDefaults
    private let storageKey: String
    private let lock = NSLock()

    init(
        userDefaults: UserDefaults = .standard,
        storageKey: String = CompanionTrustStore.defaultTrustedKey
    ) {
        self.defaults = userDefaults
        self.storageKey = storageKey
    }

    var macID: String {
        lock.withLock {
            if let existing = defaults.string(forKey: Self.macIDKey)?.trimmingCharacters(in: .whitespacesAndNewlines),
               !existing.isEmpty {
                return existing
            }
            let generated = UUID().uuidString.lowercased()
            defaults.set(generated, forKey: Self.macIDKey)
            return generated
        }
    }

    var macName: String {
        let hostName = Host.current().localizedName?.trimmingCharacters(in: .whitespacesAndNewlines)
        if let hostName, !hostName.isEmpty {
            return hostName
        }
        return ProcessInfo.processInfo.hostName
    }

    func trustedDevices() -> [TrustedCompanionDevice] {
        lock.withLock {
            loadDevicesLocked().sorted { $0.pairedAt > $1.pairedAt }
        }
    }

    func device(forDeviceID deviceID: String) -> TrustedCompanionDevice? {
        lock.withLock {
            loadDevicesLocked().first { $0.deviceID == deviceID }
        }
    }

    func save(_ device: TrustedCompanionDevice) {
        lock.withLock {
            var current = loadDevicesLocked().filter { $0.deviceID != device.deviceID }
            current.append(device)
            persistLocked(current)
        }
    }

    func updateEndpoint(deviceID: String, host: String, port: Int) {
        lock.withLock {
            var list = loadDevicesLocked()
            guard let idx = list.firstIndex(where: { $0.deviceID == deviceID }) else { return }
            let existing = list[idx]
            if existing.lastHost == host && existing.lastPort == port { return }
            list[idx] = TrustedCompanionDevice(
                deviceID: existing.deviceID,
                name: existing.name,
                manufacturer: existing.manufacturer,
                model: existing.model,
                androidVersion: existing.androidVersion,
                authToken: existing.authToken,
                lastHost: host,
                lastPort: port,
                pairedAt: existing.pairedAt
            )
            persistLocked(list)
        }
    }

    func remove(deviceID: String) {
        lock.withLock {
            let filtered = loadDevicesLocked().filter { $0.deviceID != deviceID }
            persistLocked(filtered)
        }
    }

    private func loadDevicesLocked() -> [TrustedCompanionDevice] {
        guard let data = defaults.data(forKey: storageKey),
              let decoded = try? JSONDecoder().decode([TrustedCompanionDevice].self, from: data) else {
            return []
        }
        return decoded
    }

    private func persistLocked(_ devices: [TrustedCompanionDevice]) {
        if let encoded = try? JSONEncoder().encode(devices) {
            defaults.set(encoded, forKey: storageKey)
        }
    }
}

private extension String {
    var nilIfEmpty: String? {
        isEmpty ? nil : self
    }
}
