import Foundation

/// 设备的文件操作会话 actor（MTP 串行执行，支持并发缩略图的无线伴生设备可放行多路缩略图请求）。
actor DeviceSession {
    nonisolated let supportsConcurrentThumbnails: Bool
    private let provider: any FileProvider
    private var isDisconnected = false

    init(provider: any FileProvider) {
        self.provider = provider
        self.supportsConcurrentThumbnails = provider.supportsConcurrentThumbnails
    }

    func storages() async throws -> [StorageInfo] {
        try await run { try await provider.storages() }
    }

    func list(dir: String, storage: UInt32) async throws -> [RemoteNode] {
        try await run { try await provider.list(dir: dir, storage: storage) }
    }

    func listMedia(storage: UInt32, limit: Int = 240) async throws -> [RemoteNode] {
        try await run { try await provider.listMedia(storage: storage, limit: limit) }
    }

    func thumbnail(for node: RemoteNode) async throws -> Data? {
        try await run { try await provider.thumbnail(for: node) }
    }

    func previewImage(for node: RemoteNode, maxPixelSize: Int = 1920) async throws -> Data? {
        try await run { try await provider.previewImage(for: node, maxPixelSize: maxPixelSize) }
    }

    func download(_ node: RemoteNode, to url: URL, progress: @Sendable (UInt64) -> Void) async throws {
        try await run { try await provider.download(node, to: url, progress: progress) }
    }

    func upload(
        from url: URL,
        toDir: String,
        remoteName: String? = nil,
        storage: UInt32,
        progress: @Sendable (UInt64) -> Void
    ) async throws -> RemoteNode {
        try await run { try await provider.upload(from: url, toDir: toDir, remoteName: remoteName, storage: storage, progress: progress) }
    }

    func delete(_ node: RemoteNode) async throws {
        try await run { try await provider.delete(node) }
    }

    func makeDirectory(_ name: String, in dir: String, storage: UInt32) async throws {
        try await run { try await provider.makeDirectory(name, in: dir, storage: storage) }
    }

    func readPartial(_ node: RemoteNode, offset: UInt64, length: Int) async throws -> Data? {
        try await run { try await provider.readPartial(node, offset: offset, length: length) }
    }

    func deviceStatus() async throws -> DeviceStatusInfo? {
        try await run { try await provider.deviceStatus() }
    }

    private func run<T: Sendable>(_ operation: () async throws -> T) async throws -> T {
        try Task.checkCancellation()
        if isDisconnected {
            throw DeviceError.disconnected
        }
        do {
            return try await operation()
        } catch let error as CancellationError {
            throw error
        } catch let error as DeviceError {
            if case .disconnected = error {
                isDisconnected = true
            }
            throw error
        } catch {
            throw DeviceError.underlying(error.localizedDescription)
        }
    }
}
