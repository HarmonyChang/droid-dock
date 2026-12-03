import Foundation

/// 基于系统 `URLSession` 的并发 HTTP/1.1 伴生客户端，支持多路并发缩略图、Range 局部读取与零内存膨胀流式上传/下载。
final class CompanionClient: Sendable {
    static let localNetworkProhibitedMessage = "macOS 系统拦截了本地网络访问权限，请在「系统设置 → 隐私与安全性 → 本地网络」中开启 HarmonyDroid（若已开启请先关闭再重新开启一次）并重试。"

    private static let sharedSession: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.httpMaximumConnectionsPerHost = 8
        config.timeoutIntervalForRequest = 20
        config.timeoutIntervalForResource = 3600
        config.waitsForConnectivity = false
        config.connectionProxyDictionary = [:]
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        return URLSession(configuration: config)
    }()

    let deviceID: String
    let host: String
    let port: Int
    let authToken: String

    init(deviceID: String, host: String, port: Int, authToken: String) {
        self.deviceID = deviceID
        self.host = host
        self.port = port
        self.authToken = authToken
    }

    func fetchInfo(timeout: TimeInterval = 10) async throws -> CompanionInfoResponse {
        let url = try buildURL(path: "/v1/info")
        let (data, _) = try await performDataRequest(url: url, method: "GET", timeout: timeout)
        return try JSONDecoder().decode(CompanionInfoResponse.self, from: data)
    }

    func list(dir: String, storage: UInt32) async throws -> [RemoteNode] {
        let normalized = PathUtils.normalize(dir)
        let url = try buildURL(path: "/v1/list", queryItems: [
            URLQueryItem(name: "storage", value: "\(storage)"),
            URLQueryItem(name: "dir", value: normalized),
        ])
        let (data, _) = try await performDataRequest(url: url, method: "GET", timeout: 20)
        let response = try JSONDecoder().decode(CompanionListResponse.self, from: data)
        return response.items.map { $0.toRemoteNode() }
    }

    func listMedia(storage: UInt32, limit: Int) async throws -> [RemoteNode] {
        let url = try buildURL(path: "/v1/media", queryItems: [
            URLQueryItem(name: "storage", value: "\(storage)"),
            URLQueryItem(name: "limit", value: "\(limit)"),
        ])
        let (data, _) = try await performDataRequest(url: url, method: "GET", timeout: 25)
        let response = try JSONDecoder().decode(CompanionMediaResponse.self, from: data)
        return response.items.map { $0.toRemoteNode() }
    }

    func thumbnail(for node: RemoteNode, size: Int = 320) async throws -> Data? {
        var items = [
            URLQueryItem(name: "path", value: node.path),
            URLQueryItem(name: "size", value: "\(size)"),
        ]
        if node.id.hasPrefix("media:") {
            let mediaId = String(node.id.dropFirst("media:".count))
            if !mediaId.isEmpty {
                items.insert(URLQueryItem(name: "mediaId", value: mediaId), at: 0)
            }
        }
        let url = try buildURL(path: "/v1/thumb", queryItems: items)
        let timeout: TimeInterval = size > 512 ? 15 : 12
        let request = makeAuthorizedRequest(url: url, method: "GET", timeout: timeout)
        let startTime = Date()
        let (data, http) = try await sendRequestWithLogging(request, startTime: startTime)
        if http.statusCode == 404 {
            return nil
        }
        try validateHTTPStatusWithLogging(http, data: data, request: request, startTime: startTime)
        return data.isEmpty ? nil : data
    }

    func previewImage(for node: RemoteNode, maxPixelSize: Int = 1920) async throws -> Data? {
        try await thumbnail(for: node, size: maxPixelSize)
    }

    func readPartial(_ node: RemoteNode, offset: UInt64, length: Int) async throws -> Data? {
        guard length > 0 else { return Data() }
        if node.size > 0 && offset >= node.size {
            return Data()
        }
        let url = try buildURL(path: "/v1/file", queryItems: [
            URLQueryItem(name: "path", value: node.path),
        ])
        var request = makeAuthorizedRequest(url: url, method: "GET", timeout: 15)
        let requestedEnd = offset + UInt64(length) - 1
        let clampedEnd = node.size > 0 ? min(node.size - 1, requestedEnd) : requestedEnd
        request.setValue("bytes=\(offset)-\(clampedEnd)", forHTTPHeaderField: "Range")

        let startTime = Date()
        let (data, http) = try await sendRequestWithLogging(request, startTime: startTime)
        if http.statusCode == 416 {
            return Data()
        }
        try validateHTTPStatusWithLogging(http, data: data, request: request, startTime: startTime)
        if http.statusCode == 200 {
            let intOffset = Int(min(offset, UInt64(Int.max)))
            guard intOffset < data.count else { return Data() }
            let endIdx = min(data.count, intOffset + length)
            return data.subdata(in: intOffset..<endIdx)
        }
        return data
    }

    func download(_ node: RemoteNode, to destURL: URL, progress: @Sendable (UInt64) -> Void) async throws {
        let url = try buildURL(path: "/v1/file", queryItems: [
            URLQueryItem(name: "path", value: node.path),
        ])
        let request = makeAuthorizedRequest(url: url, method: "GET", timeout: 60)

        try FileManager.default.createDirectory(at: destURL.deletingLastPathComponent(), withIntermediateDirectories: true)
        FileManager.default.createFile(atPath: destURL.path, contents: nil)
        let handle = try FileHandle(forWritingTo: destURL)
        defer { try? handle.close() }

        let (progressStream, progressContinuation) = AsyncStream.makeStream(
            of: UInt64.self,
            bufferingPolicy: .bufferingNewest(1)
        )
        let streamTask = StreamingDownloadCoordinator(handle: handle, progressContinuation: progressContinuation)
        async let transfer: Void = streamTask.run(request: request)
        for await written in progressStream {
            progress(written)
        }
        try await transfer
    }

    func upload(
        from fileURL: URL,
        toDir dir: String,
        remoteName: String?,
        storage: UInt32,
        progress: @Sendable (UInt64) -> Void
    ) async throws -> RemoteNode {
        let finalName = remoteName ?? fileURL.lastPathComponent
        if let badReason = PathUtils.validateAndroidFilename(finalName) {
            throw DeviceError.underlying(badReason)
        }
        let attrs = try FileManager.default.attributesOfItem(atPath: fileURL.path)
        let fileSize = (attrs[.size] as? NSNumber)?.uint64Value ?? 0

        let url = try buildURL(path: "/v1/file", queryItems: [
            URLQueryItem(name: "storage", value: "\(storage)"),
            URLQueryItem(name: "dir", value: PathUtils.normalize(dir)),
            URLQueryItem(name: "name", value: finalName),
        ])
        var request = makeAuthorizedRequest(url: url, method: "PUT", timeout: 60)
        request.setValue("\(fileSize)", forHTTPHeaderField: "Content-Length")
        request.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")

        let data = try await performFileUpload(request, fromFile: fileURL, progress: progress)
        let dto = try JSONDecoder().decode(CompanionNodeDto.self, from: data)
        progress(fileSize)
        return dto.toRemoteNode()
    }

    func pushCompanionUpdate(
        apkURL: URL,
        meta: BundledCompanionAPKMeta,
        progress: @Sendable (UInt64) -> Void
    ) async throws -> CompanionUpdateStageResponse {
        let attrs = try FileManager.default.attributesOfItem(atPath: apkURL.path)
        let fileSize = (attrs[.size] as? NSNumber)?.uint64Value ?? meta.sizeBytes

        let url = try buildURL(path: "/v1/companion-update")
        var request = makeAuthorizedRequest(url: url, method: "PUT", timeout: 60)
        request.setValue("\(fileSize)", forHTTPHeaderField: "Content-Length")
        request.setValue("application/vnd.android.package-archive", forHTTPHeaderField: "Content-Type")
        request.setValue(meta.versionName, forHTTPHeaderField: "X-APK-Version-Name")
        request.setValue("\(meta.versionCode)", forHTTPHeaderField: "X-APK-Version-Code")
        if !meta.sha256.isEmpty {
            request.setValue(meta.sha256, forHTTPHeaderField: "X-APK-SHA256")
        }

        Log.device.info("Companion pushing APK update to \(self.host, privacy: .public):\(self.port) version=\(meta.versionName, privacy: .public) code=\(meta.versionCode) size=\(fileSize)")
        let data = try await performFileUpload(request, fromFile: apkURL, progress: progress)
        let staged = try JSONDecoder().decode(CompanionUpdateStageResponse.self, from: data)
        progress(fileSize)
        Log.device.info("Companion APK push staged on \(self.host, privacy: .public):\(self.port) version=\(staged.versionName, privacy: .public) code=\(staged.versionCode)")
        return staged
    }

    private func performFileUpload(
        _ request: URLRequest,
        fromFile fileURL: URL,
        progress: @Sendable (UInt64) -> Void
    ) async throws -> Data {
        let method = request.httpMethod ?? "PUT"
        let path = request.url?.path ?? "/"
        let startTime = Date()
        let (progressStream, progressContinuation) = AsyncStream.makeStream(
            of: UInt64.self,
            bufferingPolicy: .bufferingNewest(1)
        )
        let delegate = UploadProgressDelegate(progressContinuation: progressContinuation)
        async let uploadResult: (Data, URLResponse) = {
            defer { progressContinuation.finish() }
            return try await Self.sharedSession.upload(for: request, fromFile: fileURL, delegate: delegate)
        }()
        for await sent in progressStream {
            progress(sent)
        }
        let (data, response): (Data, URLResponse)
        do {
            (data, response) = try await uploadResult
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            let elapsedMs = Int(Date().timeIntervalSince(startTime) * 1000)
            Log.device.warning("Companion upload failed on \(self.host, privacy: .public):\(self.port) \(method, privacy: .public) \(path, privacy: .public) elapsed=\(elapsedMs)ms: \(error.localizedDescription, privacy: .public)")
            throw Self.mapNetworkError(error)
        }
        guard let http = response as? HTTPURLResponse else {
            throw DeviceError.disconnected
        }
        try validateHTTPStatusWithLogging(http, data: data, method: method, path: path, startTime: startTime)
        return data
    }

    func makeDirectory(_ name: String, in dir: String, storage: UInt32) async throws {
        if let badReason = PathUtils.validateAndroidFilename(name) {
            throw DeviceError.underlying(badReason)
        }
        let url = try buildURL(path: "/v1/mkdir")
        var request = makeAuthorizedRequest(url: url, method: "POST", timeout: 15)
        request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        let payload: [String: Any] = [
            "storageId": storage,
            "dir": PathUtils.normalize(dir),
            "name": name,
        ]
        request.httpBody = try JSONSerialization.data(withJSONObject: payload)

        let startTime = Date()
        let (data, http) = try await sendRequestWithLogging(request, startTime: startTime)
        try validateHTTPStatusWithLogging(http, data: data, request: request, startTime: startTime)
    }

    func delete(_ node: RemoteNode) async throws {
        let url = try buildURL(path: "/v1/file", queryItems: [
            URLQueryItem(name: "path", value: node.path),
        ])
        let _ = try await performDataRequest(url: url, method: "DELETE", timeout: 25)
    }

    // MARK: - 请求构建与错误映射

    private func buildURL(path: String, queryItems: [URLQueryItem]? = nil) throws -> URL {
        var components = URLComponents()
        components.scheme = "http"
        components.host = host
        components.port = port
        components.path = path
        if let queryItems, !queryItems.isEmpty {
            components.queryItems = queryItems
        }
        guard let url = components.url else {
            throw DeviceError.invalidName
        }
        return url
    }

    private func makeAuthorizedRequest(url: URL, method: String, timeout: TimeInterval) -> URLRequest {
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: timeout)
        request.httpMethod = method
        request.setValue("Bearer \(authToken)", forHTTPHeaderField: "Authorization")
        // 服务端每次响应后主动关闭连接，客户端显式声明 close 以减少陈旧连接复用触发 -1005
        request.setValue("close", forHTTPHeaderField: "Connection")
        return request
    }

    private func performDataRequest(url: URL, method: String, timeout: TimeInterval) async throws -> (Data, HTTPURLResponse) {
        let request = makeAuthorizedRequest(url: url, method: method, timeout: timeout)
        let startTime = Date()
        let (data, http) = try await sendRequestWithLogging(request, startTime: startTime)
        try validateHTTPStatusWithLogging(http, data: data, request: request, startTime: startTime)
        return (data, http)
    }

    private func performDataWithSingleRetry(request: URLRequest, allowRetry: Bool) async throws -> (Data, URLResponse) {
        let path = request.url?.path ?? "/"
        do {
            return try await Self.sharedSession.data(for: request)
        } catch let urlError as URLError where urlError.code == .networkConnectionLost && allowRetry && !Task.isCancelled {
            Log.device.warning("Companion GET connection lost on \(self.host, privacy: .public):\(self.port) \(path, privacy: .public), retrying once")
            try await Task.sleep(nanoseconds: 150_000_000)
            return try await Self.sharedSession.data(for: request)
        }
    }

    private func sendRequestWithLogging(_ request: URLRequest, startTime: Date) async throws -> (Data, HTTPURLResponse) {
        let method = request.httpMethod ?? "GET"
        let path = request.url?.path ?? "/"
        let allowRetry = (method == "GET")
        let (data, response): (Data, URLResponse)
        do {
            (data, response) = try await performDataWithSingleRetry(request: request, allowRetry: allowRetry)
        } catch is CancellationError {
            throw CancellationError()
        } catch let urlError as URLError {
            if urlError.code == .cancelled && Task.isCancelled {
                throw CancellationError()
            }
            let elapsedMs = Int(Date().timeIntervalSince(startTime) * 1000)
            Log.device.warning("Companion HTTP request failed on \(self.host, privacy: .public):\(self.port) \(method, privacy: .public) \(path, privacy: .public) code=\(urlError.code.rawValue) elapsed=\(elapsedMs)ms: \(urlError.localizedDescription, privacy: .public)")
            throw Self.mapNetworkError(urlError)
        } catch {
            let elapsedMs = Int(Date().timeIntervalSince(startTime) * 1000)
            Log.device.warning("Companion HTTP request failed on \(self.host, privacy: .public):\(self.port) \(method, privacy: .public) \(path, privacy: .public) elapsed=\(elapsedMs)ms: \(error.localizedDescription, privacy: .public)")
            throw Self.mapNetworkError(error)
        }
        guard let http = response as? HTTPURLResponse else {
            Log.device.error("Companion non-HTTP response on \(self.host, privacy: .public):\(self.port) \(method, privacy: .public) \(path, privacy: .public)")
            throw DeviceError.disconnected
        }
        return (data, http)
    }

    private func validateHTTPStatusWithLogging(
        _ http: HTTPURLResponse,
        data: Data?,
        request: URLRequest,
        startTime: Date
    ) throws {
        try validateHTTPStatusWithLogging(
            http,
            data: data,
            method: request.httpMethod ?? "GET",
            path: request.url?.path ?? "/",
            startTime: startTime
        )
    }

    private func validateHTTPStatusWithLogging(
        _ http: HTTPURLResponse,
        data: Data?,
        method: String,
        path: String,
        startTime: Date
    ) throws {
        do {
            try Self.validateHTTPStatus(http, data: data)
        } catch {
            let elapsedMs = Int(Date().timeIntervalSince(startTime) * 1000)
            let serverCode = Self.extractServerError(data) ?? "none"
            Log.device.warning("Companion HTTP error on \(self.host, privacy: .public):\(self.port) \(method, privacy: .public) \(path, privacy: .public) status=\(http.statusCode) serverError=\(serverCode, privacy: .public) elapsed=\(elapsedMs)ms")
            throw error
        }
    }

    fileprivate static func validateHTTPStatus(_ http: HTTPURLResponse, data: Data?) throws {
        switch http.statusCode {
        case 200...299:
            return
        case 401:
            throw DeviceError.underlying("手机端已撤销此 Mac 的连接授权，请重新扫码配对。")
        case 403:
            let errCode = extractServerError(data)
            if errCode == "all_files_permission_required" || errCode == "storage_permission_required" {
                throw DeviceError.underlying("请在手机端 HarmonyDroid 伴生 App 中授予「所有文件访问权限」。")
            }
            throw DeviceError.permissionDenied
        case 400:
            let errCode = extractServerError(data)
            if errCode == "invalid_filename" || errCode == "invalid_dirname" || errCode == "invalid_path" {
                throw DeviceError.invalidName
            }
            throw DeviceError.underlying("请求参数无效（\(errCode ?? "HTTP 400")）")
        case 404:
            throw DeviceError.underlying("手机端找不到目标文件或目录（HTTP 404）")
        default:
            let errMsg = extractServerError(data) ?? "HTTP \(http.statusCode)"
            throw DeviceError.underlying("伴生服务返回错误：\(errMsg)")
        }
    }

    private static func extractServerError(_ data: Data?) -> String? {
        guard let data, !data.isEmpty,
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let error = json["error"] as? String else {
            return nil
        }
        return error
    }

    /// 识别 macOS「本地网络访问受限」触发的 CFNetwork 错误（`-1009` + POSIX `ENETDOWN` 50）。
    static func isLocalNetworkProhibitedError(_ error: Error) -> Bool {
        let nsError = error as NSError
        guard nsError.domain == NSURLErrorDomain, nsError.code == URLError.notConnectedToInternet.rawValue else {
            return false
        }
        return containsPOSIXENetDown(in: nsError)
    }

    private static func containsPOSIXENetDown(in error: NSError, depth: Int = 0) -> Bool {
        if depth > 6 { return false }
        let userInfo = error.userInfo
        if let domain = userInfo["_kCFStreamErrorDomainKey"] as? Int,
           let code = userInfo["_kCFStreamErrorCodeKey"] as? Int,
           domain == 1, code == 50 {
            return true
        }
        if error.domain == NSPOSIXErrorDomain && error.code == 50 {
            return true
        }
        if let underlying = userInfo[NSUnderlyingErrorKey] as? NSError {
            return containsPOSIXENetDown(in: underlying, depth: depth + 1)
        }
        return false
    }

    static func mapNetworkError(_ error: Error) -> Error {
        if error is CancellationError {
            return CancellationError()
        }
        if let deviceError = error as? DeviceError {
            return deviceError
        }
        if isLocalNetworkProhibitedError(error) {
            return DeviceError.underlying(localNetworkProhibitedMessage)
        }
        if let urlError = error as? URLError {
            switch urlError.code {
            case .cancelled:
                return Task.isCancelled ? CancellationError() : DeviceError.underlying("请求已取消")
            case .timedOut:
                return DeviceError.underlying("无线连接响应超时，请稍后重试")
            case .cannotConnectToHost, .networkConnectionLost, .notConnectedToInternet, .cannotFindHost:
                return DeviceError.disconnected
            default:
                return DeviceError.underlying(urlError.localizedDescription)
            }
        }
        return DeviceError.underlying(error.localizedDescription)
    }
}

/// 利用 `URLSessionDataDelegate` 零拷贝分块直接写入 `FileHandle`，避免大文件字节迭代器开销。
private final class StreamingDownloadCoordinator: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private let handle: FileHandle
    private let progressContinuation: AsyncStream<UInt64>.Continuation
    private let lock = NSLock()
    private var continuation: CheckedContinuation<Void, Error>?
    private var session: URLSession?
    private var dataTask: URLSessionDataTask?
    private var totalWritten: UInt64 = 0
    private var writeFailure: Error?
    private var responseErrorBody = Data()
    private var statusCode = 200
    private var httpResponse: HTTPURLResponse?
    private var cancelledByCaller = false
    private var finished = false

    init(handle: FileHandle, progressContinuation: AsyncStream<UInt64>.Continuation) {
        self.handle = handle
        self.progressContinuation = progressContinuation
    }

    func run(request: URLRequest) async throws {
        defer { progressContinuation.finish() }
        try Task.checkCancellation()
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 30
        config.timeoutIntervalForResource = 3600
        config.waitsForConnectivity = false
        config.connectionProxyDictionary = [:]

        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { cont in
                let cancelledBeforeStart = lock.withLock { () -> Bool in
                    if cancelledByCaller {
                        finished = true
                        return true
                    }
                    self.continuation = cont
                    let createdSession = URLSession(configuration: config, delegate: self, delegateQueue: nil)
                    self.session = createdSession
                    let task = createdSession.dataTask(with: request)
                    self.dataTask = task
                    task.resume()
                    return false
                }
                if cancelledBeforeStart {
                    progressContinuation.finish()
                    cont.resume(throwing: CancellationError())
                }
            }
        } onCancel: {
            cancelTask()
        }
    }

    private func cancelTask() {
        lock.withLock {
            cancelledByCaller = true
            dataTask?.cancel()
        }
    }

    private func complete(with result: Result<Void, Error>) {
        let (cont, sess) = lock.withLock { () -> (CheckedContinuation<Void, Error>?, URLSession?) in
            guard !finished else { return (nil, nil) }
            finished = true
            let c = continuation
            continuation = nil
            let s = session
            session = nil
            dataTask = nil
            return (c, s)
        }
        progressContinuation.finish()
        sess?.finishTasksAndInvalidate()
        switch result {
        case .success:
            cont?.resume(returning: ())
        case .failure(let err):
            cont?.resume(throwing: err)
        }
    }

    func urlSession(
        _ session: URLSession,
        dataTask: URLSessionDataTask,
        didReceive response: URLResponse,
        completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
    ) {
        if let http = response as? HTTPURLResponse {
            lock.withLock {
                self.httpResponse = http
                self.statusCode = http.statusCode
            }
        }
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        let shouldWrite = lock.withLock { (200...299).contains(statusCode) && writeFailure == nil }
        guard shouldWrite else {
            lock.withLock {
                if responseErrorBody.count < 4096 {
                    responseErrorBody.append(data)
                }
            }
            return
        }
        do {
            try handle.write(contentsOf: data)
            let updatedTotal = lock.withLock { () -> UInt64 in
                totalWritten += UInt64(data.count)
                return totalWritten
            }
            progressContinuation.yield(updatedTotal)
        } catch {
            lock.withLock { writeFailure = error }
            dataTask.cancel()
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        let state = lock.withLock {
            (writeFailure, cancelledByCaller, httpResponse, responseErrorBody, statusCode, totalWritten)
        }
        if let writeErr = state.0 {
            complete(with: .failure(writeErr))
            return
        }
        if state.1 {
            complete(with: .failure(CancellationError()))
            return
        }
        if let error {
            complete(with: .failure(CompanionClient.mapNetworkError(error)))
            return
        }
        guard let http = state.2 else {
            complete(with: .failure(DeviceError.disconnected))
            return
        }
        do {
            try CompanionClient.validateHTTPStatus(http, data: state.3)
            if state.5 == 0 {
                progressContinuation.yield(0)
            }
            complete(with: .success(()))
        } catch {
            complete(with: .failure(error))
        }
    }
}

private final class UploadProgressDelegate: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    private let progressContinuation: AsyncStream<UInt64>.Continuation

    init(progressContinuation: AsyncStream<UInt64>.Continuation) {
        self.progressContinuation = progressContinuation
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        didSendBodyData bytesSent: Int64,
        totalBytesSent: Int64,
        totalBytesExpectedToSend: Int64
    ) {
        if totalBytesSent >= 0 {
            progressContinuation.yield(UInt64(totalBytesSent))
        }
    }
}
