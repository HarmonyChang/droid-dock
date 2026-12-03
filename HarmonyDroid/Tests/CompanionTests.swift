import CryptoKit
import Foundation
import Network
import XCTest
@testable import HarmonyDroid

final class CompanionTests: XCTestCase {
    private var defaultsSuiteName = ""
    private var testDefaults: UserDefaults?

    override func setUp() async throws {
        defaultsSuiteName = "com.harmonydroid.tests.companion.\(UUID().uuidString)"
        testDefaults = UserDefaults(suiteName: defaultsSuiteName)
    }

    override func tearDown() async throws {
        if !defaultsSuiteName.isEmpty {
            testDefaults?.removePersistentDomain(forName: defaultsSuiteName)
        }
        testDefaults = nil
    }

    func testCompanionTrustStoreAndPairingQRPayload() throws {
        let defaults = try XCTUnwrap(testDefaults)
        let store = CompanionTrustStore(userDefaults: defaults)
        XCTAssertFalse(store.macID.isEmpty)
        XCTAssertTrue(store.trustedDevices().isEmpty)

        let dev = TrustedCompanionDevice(
            deviceID: "phone-uuid-1",
            name: "OnePlus 13T",
            manufacturer: "OnePlus",
            model: "PKX110",
            androidVersion: "15",
            authToken: "secret-token-abc",
            lastHost: "192.168.1.28",
            lastPort: 18492,
            pairedAt: Date()
        )
        store.save(dev)
        XCTAssertEqual(store.trustedDevices().count, 1)
        XCTAssertEqual(store.device(forDeviceID: "phone-uuid-1")?.authToken, "secret-token-abc")

        store.updateEndpoint(deviceID: "phone-uuid-1", host: "192.168.1.99", port: 19000)
        XCTAssertEqual(store.device(forDeviceID: "phone-uuid-1")?.lastHost, "192.168.1.99")
        XCTAssertEqual(store.device(forDeviceID: "phone-uuid-1")?.lastPort, 19000)

        let session = CompanionPairingQRSession(macID: store.macID, macName: "TestMac", code: "654321")
        let payload = session.qrPayload(host: "192.168.1.10", port: 51234)
        XCTAssertTrue(payload.hasPrefix("harmonydroid://pair?"))
        XCTAssertTrue(payload.contains("code=654321"))
        XCTAssertTrue(payload.contains("host=192.168.1.10"))
        XCTAssertTrue(payload.contains("port=51234"))

        store.remove(deviceID: "phone-uuid-1")
        XCTAssertNil(store.device(forDeviceID: "phone-uuid-1"))
    }

    @MainActor
    func testCompanionPairingServiceLoopbackFlow() async throws {
        let defaults = try XCTUnwrap(testDefaults)
        let store = CompanionTrustStore(userDefaults: defaults)
        let pairing = CompanionPairingService(trustStore: store)

        var pairedCallbackDevice: TrustedCompanionDevice?
        pairing.configureOnDevicePaired { dev in
            pairedCallbackDevice = dev
        }
        pairing.startListening()
        defer { pairing.stopListening() }

        try await waitUntil(timeoutSeconds: 3.0) { pairing.isListening && pairing.port > 0 }
        let baseURL = try XCTUnwrap(URL(string: "http://127.0.0.1:\(pairing.port)"))

        let session = URLSession(configuration: .ephemeral)
        defer { session.invalidateAndCancel() }

        // 1. APK 引导页与 HEAD 下载探测正常
        let (apkHtmlData, apkResp) = try await session.data(from: baseURL.appendingPathComponent("apk"))
        XCTAssertEqual((apkResp as? HTTPURLResponse)?.statusCode, 200)
        let apkHtml = String(data: apkHtmlData, encoding: .utf8) ?? ""
        XCTAssertTrue(apkHtml.contains("HarmonyDroid"))

        let rawHead = try await Self.sendRawHTTPRequest(
            port: pairing.port,
            rawHTTP: "HEAD /download/HarmonyDroid-Companion.apk HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n"
        )
        XCTAssertTrue(rawHead.hasPrefix("HTTP/1.1 200 ") || rawHead.hasPrefix("HTTP/1.1 302 "))

        // 1b. 非法或超大 Content-Length 直接拦截
        let rawNegative = try await Self.sendRawHTTPRequest(
            port: pairing.port,
            rawHTTP: "POST /pair/complete HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: -5\r\nConnection: close\r\n\r\n"
        )
        XCTAssertTrue(rawNegative.hasPrefix("HTTP/1.1 400 "))

        let rawOversized = try await Self.sendRawHTTPRequest(
            port: pairing.port,
            rawHTTP: "POST /pair/complete HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: 999999\r\nConnection: close\r\n\r\n"
        )
        XCTAssertTrue(rawOversized.hasPrefix("HTTP/1.1 413 "))

        // 2. 错误口令被拒绝返回 403
        var badReq = URLRequest(url: baseURL.appendingPathComponent("pair/complete"))
        badReq.httpMethod = "POST"
        badReq.setValue("application/json", forHTTPHeaderField: "Content-Type")
        badReq.httpBody = try JSONSerialization.data(withJSONObject: [
            "code": "000000",
            "deviceId": "dev-1",
            "name": "OnePlus 13T",
            "manufacturer": "OnePlus",
            "model": "PKX110",
            "androidVersion": "15",
            "host": "192.168.1.88",
            "port": 18492,
            "authToken": "tok-123",
        ])
        let (_, badResp) = try await session.data(for: badReq)
        XCTAssertEqual((badResp as? HTTPURLResponse)?.statusCode, 403)

        // 3. 正确口令完成配对并保存信任
        let validCode = pairing.currentSession.code
        var goodReq = badReq
        goodReq.httpBody = try JSONSerialization.data(withJSONObject: [
            "code": validCode,
            "deviceId": "dev-1",
            "name": "OnePlus 13T",
            "manufacturer": "OnePlus",
            "model": "PKX110",
            "androidVersion": "15",
            "host": "",
            "port": 18492,
            "authToken": "tok-123",
        ])
        let (goodData, goodResp) = try await session.data(for: goodReq)
        XCTAssertEqual((goodResp as? HTTPURLResponse)?.statusCode, 200)
        let json = try XCTUnwrap(try JSONSerialization.jsonObject(with: goodData) as? [String: Any])
        XCTAssertEqual(json["ok"] as? Bool, true)

        try await waitUntil(timeoutSeconds: 2.0) { pairedCallbackDevice != nil }
        XCTAssertEqual(pairedCallbackDevice?.deviceID, "dev-1")
        XCTAssertEqual(pairedCallbackDevice?.lastHost, "127.0.0.1")
        XCTAssertEqual(store.device(forDeviceID: "dev-1")?.authToken, "tok-123")

        // 4. 配对成功后口令立即轮换，旧口令不可重放
        XCTAssertNotEqual(pairing.currentSession.code, validCode)
        let (_, replayResp) = try await session.data(for: goodReq)
        XCTAssertEqual((replayResp as? HTTPURLResponse)?.statusCode, 403)
    }

    func testCompanionDownloadCancellationThrowsCancellationError() async throws {
        let server = MockCompanionServer(expectedToken: "cancel-token")
        try await server.start()
        defer { server.stop() }

        let client = CompanionClient(
            deviceID: "phone-cancel",
            host: "127.0.0.1",
            port: Int(server.port),
            authToken: "cancel-token"
        )
        let provider = CompanionFileProvider(client: client)
        let slowNode = RemoteNode(
            id: "1:/DCIM/slow.bin",
            storageID: 1,
            path: "/DCIM/slow.bin",
            name: "slow.bin",
            isDirectory: false,
            size: 1_048_576,
            modified: Date(),
            kind: .other
        )

        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("CompanionCancel-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }
        let destURL = tmpDir.appendingPathComponent("slow.bin")

        let downloadTask = Task {
            try await provider.download(slowNode, to: destURL) { _ in }
        }
        try await Self.waitUntilCondition(timeoutSeconds: 2.0) { server.startedSlowDownload }
        downloadTask.cancel()

        do {
            try await downloadTask.value
            XCTFail("Expected CancellationError when download task is cancelled")
        } catch is CancellationError {
            // 期望精确返回 CancellationError
        } catch {
            XCTFail("Expected CancellationError, got \(error)")
        }
    }

    func testCompanionBackendReattachesWhenAuthTokenRotates() async throws {
        let defaults = try XCTUnwrap(testDefaults)
        let store = CompanionTrustStore(userDefaults: defaults)
        let server = MockCompanionServer(expectedToken: "token-v1")
        try await server.start()
        defer { server.stop() }

        let backend = CompanionDeviceBackend(trustStore: store)
        var iterator = backend.events().makeAsyncIterator()

        let devV1 = TrustedCompanionDevice(
            deviceID: "phone-1",
            name: "OnePlus 13T",
            manufacturer: "OnePlus",
            model: "PKX110",
            androidVersion: "15",
            authToken: "token-v1",
            lastHost: "127.0.0.1",
            lastPort: Int(server.port),
            pairedAt: Date()
        )
        store.save(devV1)
        try await backend.connectTrustedDevice(devV1)

        var attachedCount = 0
        var readyCount = 0
        while readyCount < 1, let event = await iterator.next() {
            switch event {
            case .attached:
                attachedCount += 1
            case .stateChanged(_, .ready):
                readyCount += 1
            default:
                break
            }
        }
        XCTAssertEqual(attachedCount, 1)

        // 更换服务端 Token 后，同 IP:Port 重配对必须重新触发 .attached / .ready 刷新 Session
        server.updateToken("token-v2")
        let devV2 = TrustedCompanionDevice(
            deviceID: "phone-1",
            name: "OnePlus 13T",
            manufacturer: "OnePlus",
            model: "PKX110",
            androidVersion: "15",
            authToken: "token-v2",
            lastHost: "127.0.0.1",
            lastPort: Int(server.port),
            pairedAt: Date()
        )
        store.save(devV2)
        try await backend.connectTrustedDevice(devV2)

        while readyCount < 2, let event = await iterator.next() {
            switch event {
            case .attached:
                attachedCount += 1
            case .stateChanged(_, .ready):
                readyCount += 1
            default:
                break
            }
        }
        XCTAssertEqual(attachedCount, 2)
        XCTAssertEqual(readyCount, 2)

        let rotatedProvider = try await backend.open(CompanionDeviceBackend.wrappedDeviceID(from: "phone-1"))
        let storages = try await rotatedProvider.storages()
        XCTAssertEqual(storages.count, 1)
    }

    func testCompanionFileProviderFullRestCycle() async throws {
        let server = MockCompanionServer(expectedToken: "companion-secret-token")
        try await server.start()
        defer { server.stop() }

        let client = CompanionClient(
            deviceID: "phone-1",
            host: "127.0.0.1",
            port: Int(server.port),
            authToken: "companion-secret-token"
        )
        let provider = CompanionFileProvider(client: client)
        XCTAssertTrue(provider.supportsConcurrentThumbnails)

        let storages = try await provider.storages()
        XCTAssertEqual(storages.count, 1)
        XCTAssertEqual(storages[0].freeBytes, 120_000_000_000)

        let rawStatus = try await provider.deviceStatus()
        let status = try XCTUnwrap(rawStatus)
        XCTAssertEqual(status.batteryLevel, 91)
        XCTAssertEqual(status.chargingState, .charging)
        XCTAssertEqual(status.networkType, .wifi)
        XCTAssertEqual(status.wifiSSID, "Studio-5G")
        XCTAssertEqual(status.androidVersion, "Android 15")

        let dirNodes = try await provider.list(dir: "/DCIM", storage: 1)
        XCTAssertEqual(dirNodes.map(\.name), ["clip+1.mp4"])

        let mediaNodes = try await provider.listMedia(storage: 1, limit: 50)
        XCTAssertEqual(mediaNodes.count, 1)
        let videoNode = try XCTUnwrap(mediaNodes.first)
        XCTAssertEqual(videoNode.kind, .video)
        XCTAssertEqual(videoNode.id, "media:video:42")

        let rawThumb = try await provider.thumbnail(for: videoNode)
        let thumb = try XCTUnwrap(rawThumb)
        XCTAssertEqual([UInt8](thumb.prefix(2)), [0xFF, 0xD8])

        // 局部 Range 读取
        let rawSlice = try await provider.readPartial(videoNode, offset: 512, length: 128)
        let slice = try XCTUnwrap(rawSlice)
        let expectedSlice = server.videoPayload.subdata(in: 512..<640)
        XCTAssertEqual(slice, expectedSlice)

        // 完整流式下载
        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("CompanionTest-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        let downloadedURL = tmpDir.appendingPathComponent("clip+1.mp4")
        nonisolated(unsafe) var maxProgress: UInt64 = 0
        try await provider.download(videoNode, to: downloadedURL) { bytes in
            maxProgress = max(maxProgress, bytes)
        }
        XCTAssertEqual(try Data(contentsOf: downloadedURL), server.videoPayload)
        XCTAssertEqual(maxProgress, UInt64(server.videoPayload.count))

        // 上传 + 新建目录 + 删除
        let localUpload = tmpDir.appendingPathComponent("note+1.txt")
        let uploadBytes = Data((0..<90_000).map { UInt8(($0 * 5) % 251) })
        try uploadBytes.write(to: localUpload)
        let uploadedNode = try await provider.upload(from: localUpload, toDir: "/Download", remoteName: "note+1.txt", storage: 1) { _ in }
        XCTAssertEqual(uploadedNode.name, "note+1.txt")
        XCTAssertEqual(server.uploadedData(for: "/Download/note+1.txt"), uploadBytes)

        try await provider.makeDirectory("Album", in: "/Download", storage: 1)
        XCTAssertTrue(server.hasCreatedDir("/Download/Album"))

        try await provider.delete(uploadedNode)
        XCTAssertNil(server.uploadedData(for: "/Download/note+1.txt"))

        // 撤销 Token 后 返回明确授权错误
        let revokedClient = CompanionClient(deviceID: "phone-1", host: "127.0.0.1", port: Int(server.port), authToken: "wrong")
        let revokedProvider = CompanionFileProvider(client: revokedClient)
        do {
            _ = try await revokedProvider.storages()
            XCTFail("Expected unauthorized error")
        } catch let error as DeviceError {
            XCTAssertTrue(error.localizedDescription.contains("撤销"))
        }
    }

    func testThumbnailPipelineConcurrentCompanionSlotsVsSerialMTP() async throws {
        let tmpRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("ConcurrentThumb-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tmpRoot) }

        let sampleJPEG = Data([0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01, 0xFF, 0xD9])
        let nodes = (1...6).map { i in
            RemoteNode(
                id: "1:/DCIM/IMG_\(i).jpg",
                storageID: 1,
                path: "/DCIM/IMG_\(i).jpg",
                name: "IMG_\(i).jpg",
                isDirectory: false,
                size: 4096,
                modified: Date(),
                kind: .photo
            )
        }
        var thumbs: [String: Data] = [:]
        for n in nodes { thumbs[n.id] = sampleJPEG }

        // 1. 支持并发的伴生设备：验证可同时并发执行多路缩略图拉取
        let concurrentFake = FakeFileProvider(supportsConcurrentThumbnails: true, thumbnails: thumbs)
        await concurrentFake.setThumbnailDelay(nanoseconds: 80_000_000)
        let concurrentSession = DeviceSession(provider: concurrentFake)
        let concurrentPipeline = ThumbnailPipeline(cacheDirectory: tmpRoot.appendingPathComponent("c"))

        try await withThrowingTaskGroup(of: Void.self) { group in
            for n in nodes {
                group.addTask {
                    _ = try await concurrentPipeline.thumbnail(for: n, deviceID: "companion-1", session: concurrentSession)
                }
            }
            try await group.waitForAll()
        }
        let concurrentPeak = await concurrentFake.maxObservedConcurrentThumbnails
        XCTAssertGreaterThanOrEqual(concurrentPeak, 3)

        // 2. 串行 USB MTP 设备：验证仍严格保持单通道并发度 == 1
        let serialFake = FakeFileProvider(supportsConcurrentThumbnails: false, thumbnails: thumbs)
        await serialFake.setThumbnailDelay(nanoseconds: 40_000_000)
        let serialSession = DeviceSession(provider: serialFake)
        let serialPipeline = ThumbnailPipeline(cacheDirectory: tmpRoot.appendingPathComponent("s"))

        try await withThrowingTaskGroup(of: Void.self) { group in
            for n in nodes.prefix(4) {
                group.addTask {
                    _ = try await serialPipeline.thumbnail(for: n, deviceID: "mtp-1", session: serialSession)
                }
            }
            try await group.waitForAll()
        }
        let serialPeak = await serialFake.maxObservedConcurrentThumbnails
        XCTAssertEqual(serialPeak, 1)
    }

    @MainActor
    func testBrowserAutoLoadsMediaAfterCompanionStoragePermissionGranted() async throws {
        let tmpRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("CompanionUnlock-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpRoot, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpRoot) }

        let storageID: UInt32 = 1
        let photo = RemoteNode(
            id: "1:/DCIM/Camera/IMG_001.jpg",
            storageID: storageID,
            path: "/DCIM/Camera/IMG_001.jpg",
            name: "IMG_001.jpg",
            isDirectory: false,
            size: 2048,
            modified: Date(),
            kind: .photo
        )
        let video = RemoteNode(
            id: "1:/Movies/VID_002.mp4",
            storageID: storageID,
            path: "/Movies/VID_002.mp4",
            name: "VID_002.mp4",
            isDirectory: false,
            size: 8192,
            modified: Date().addingTimeInterval(-60),
            kind: .video
        )

        // 模拟手机尚未授权文件访问时返回空 storages
        let fake = FakeFileProvider(
            supportsConcurrentThumbnails: true,
            storages: [],
            directories: [
                storageID: [
                    "/DCIM/Camera": [photo],
                    "/Movies": [video],
                ]
            ]
        )
        let session = DeviceSession(provider: fake)
        let browser = BrowserModel(
            mediaIndexStore: MediaIndexStore(databaseURL: tmpRoot.appendingPathComponent("media.sqlite3")),
            thumbnailPipeline: ThumbnailPipeline(cacheDirectory: tmpRoot.appendingPathComponent("thumbs"))
        )
        defer { browser.resetForDisconnectedOrLocked(locked: false) }

        await browser.attachSession(session, deviceID: DeviceID(rawValue: "companion:phone-unlock"))
        XCTAssertTrue(browser.isDeviceLocked)
        XCTAssertTrue(browser.storages.isEmpty)
        XCTAssertTrue(browser.mediaNodes.isEmpty)

        // 模拟用户在手机端点击授予「所有文件访问权限」，Mac 自动轮询应在 3 秒内自动拉回相册
        await fake.setStorages([
            StorageInfo(id: storageID, name: "内部共享存储空间", totalBytes: 256_000_000_000, freeBytes: 120_000_000_000)
        ])
        try await waitUntil(timeoutSeconds: 3.0) {
            !browser.isDeviceLocked && browser.mediaNodes.count == 2
        }

        XCTAssertFalse(browser.isDeviceLocked)
        XCTAssertEqual(browser.storages.count, 1)
        XCTAssertEqual(browser.mediaNodes.map(\.name), ["IMG_001.jpg", "VID_002.mp4"])
    }

    func testCompanionBackendDirectProbesTrustedLastHostWithoutBonjour() async throws {
        let defaults = try XCTUnwrap(testDefaults)
        let store = CompanionTrustStore(userDefaults: defaults)
        let server = MockCompanionServer(expectedToken: "direct-token")
        try await server.start()
        defer { server.stop() }

        let trusted = TrustedCompanionDevice(
            deviceID: "phone-1",
            name: "OnePlus 13T",
            manufacturer: "OnePlus",
            model: "PKX110",
            androidVersion: "15",
            authToken: "direct-token",
            lastHost: "127.0.0.1",
            lastPort: Int(server.port),
            pairedAt: Date()
        )
        store.save(trusted)

        let backend = CompanionDeviceBackend(trustStore: store)
        var iterator = backend.events().makeAsyncIterator()

        await backend.refresh()

        var sawAttached = false
        var sawReady = false
        while !(sawAttached && sawReady), let event = await iterator.next() {
            switch event {
            case .attached(let info):
                if info.id == CompanionDeviceBackend.wrappedDeviceID(from: "phone-1") {
                    sawAttached = true
                }
            case .stateChanged(let id, .ready):
                if id == CompanionDeviceBackend.wrappedDeviceID(from: "phone-1") {
                    sawReady = true
                }
            default:
                break
            }
        }
        XCTAssertTrue(sawAttached)
        XCTAssertTrue(sawReady)
    }

    func testCompanionClientTimeoutMapsToTransientError() {
        let mappedTimeout = CompanionClient.mapNetworkError(URLError(.timedOut))
        if let deviceError = mappedTimeout as? DeviceError {
            if case .disconnected = deviceError {
                XCTFail("单次超时不应直接映射为 .disconnected")
            }
        } else {
            XCTFail("期望返回 DeviceError，实际为 \(mappedTimeout)")
        }

        let mappedLost = CompanionClient.mapNetworkError(URLError(.cannotConnectToHost))
        if let deviceError = mappedLost as? DeviceError, case .disconnected = deviceError {
            // 期望为 .disconnected
        } else {
            XCTFail("不可达应映射为 .disconnected，实际为 \(mappedLost)")
        }
    }

    func testCompanionClientSendsConnectionCloseAndRetriesTransientConnectionLost() async throws {
        let server = MockCompanionServer(expectedToken: "retry-token")
        server.setDropFirstRequestsCount(1)
        try await server.start()
        defer { server.stop() }

        let client = CompanionClient(
            deviceID: "phone-1",
            host: "127.0.0.1",
            port: Int(server.port),
            authToken: "retry-token"
        )
        let info = try await client.fetchInfo(timeout: 5)
        XCTAssertEqual(info.deviceId, "phone-1")

        let headers = server.recordedConnectionHeadersList()
        XCTAssertGreaterThanOrEqual(headers.count, 2)
        XCTAssertTrue(headers.allSatisfy { $0.caseInsensitiveCompare("close") == .orderedSame })
    }

    func testCompanionBackendCoalescesConcurrentRefreshWithNeedsReprobe() async throws {
        let defaults = try XCTUnwrap(testDefaults)
        let store = CompanionTrustStore(userDefaults: defaults)
        let server = MockCompanionServer(expectedToken: "reprobe-token")
        server.setFailNextInfoRequestsCount(1)
        server.setInfoDelay(nanoseconds: 250_000_000)
        try await server.start()
        defer { server.stop() }

        let trusted = TrustedCompanionDevice(
            deviceID: "phone-1",
            name: "OnePlus 13T",
            manufacturer: "OnePlus",
            model: "PKX110",
            androidVersion: "15",
            authToken: "reprobe-token",
            lastHost: "127.0.0.1",
            lastPort: Int(server.port),
            pairedAt: Date()
        )
        store.save(trusted)

        let backend = CompanionDeviceBackend(trustStore: store)
        var iterator = backend.events().makeAsyncIterator()

        let firstRefresh = Task {
            await backend.refresh()
        }
        try await Self.waitUntilCondition(timeoutSeconds: 2.0) {
            server.recordedConnectionHeadersList().count >= 1
        }
        server.setInfoDelay(nanoseconds: 0)
        let queuedRefresh = Task {
            await backend.refresh()
        }

        await firstRefresh.value
        await queuedRefresh.value

        XCTAssertGreaterThanOrEqual(server.recordedConnectionHeadersList().count, 2)

        var sawAttached = false
        var sawReady = false
        while !(sawAttached && sawReady), let event = await iterator.next() {
            switch event {
            case .attached(let info):
                if info.id == CompanionDeviceBackend.wrappedDeviceID(from: "phone-1") {
                    sawAttached = true
                }
            case .stateChanged(let id, .ready):
                if id == CompanionDeviceBackend.wrappedDeviceID(from: "phone-1") {
                    sawReady = true
                }
            default:
                break
            }
        }
        XCTAssertTrue(sawAttached)
        XCTAssertTrue(sawReady)
    }

    func testCompanionClientPushUpdateStreamsApkWithMetadataHeaders() async throws {
        let server = MockCompanionServer(expectedToken: "push-token")
        try await server.start()
        defer { server.stop() }

        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("CompanionPushTest-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        let apkURL = tmpDir.appendingPathComponent("HarmonyDroid-Companion.apk")
        let apkPayload = Data((0..<80_000).map { UInt8(($0 * 13 + 7) % 251) })
        try apkPayload.write(to: apkURL)
        let shaHex = SHA256.hash(data: apkPayload).map { String(format: "%02x", $0) }.joined()
        let meta = BundledCompanionAPKMeta(
            versionName: "0.3.2",
            versionCode: 8,
            sha256: shaHex,
            sizeBytes: UInt64(apkPayload.count)
        )

        let client = CompanionClient(
            deviceID: "phone-1",
            host: "127.0.0.1",
            port: Int(server.port),
            authToken: "push-token"
        )
        nonisolated(unsafe) var maxProgress: UInt64 = 0
        let staged = try await client.pushCompanionUpdate(apkURL: apkURL, meta: meta) { sent in
            maxProgress = max(maxProgress, sent)
        }
        XCTAssertTrue(staged.ok)
        XCTAssertEqual(staged.versionName, "0.3.2")
        XCTAssertEqual(staged.versionCode, 8)
        XCTAssertEqual(staged.sha256, shaHex)
        XCTAssertEqual(staged.sizeBytes, UInt64(apkPayload.count))
        XCTAssertEqual(maxProgress, UInt64(apkPayload.count))
        XCTAssertEqual(server.uploadedCompanionUpdateData(), apkPayload)

        let headers = server.recordedCompanionUpdateHeadersSnapshot()
        XCTAssertEqual(headers["authorization"], "Bearer push-token")
        XCTAssertEqual(headers["connection"]?.lowercased(), "close")
        XCTAssertEqual(headers["x-apk-version-name"], "0.3.2")
        XCTAssertEqual(headers["x-apk-version-code"], "8")
        XCTAssertEqual(headers["x-apk-sha256"], shaHex)
    }

    func testCompanionBackendDetectsDirectPushAndLegacyCompanionUpdates() async throws {
        let defaults = try XCTUnwrap(testDefaults)
        let store = CompanionTrustStore(userDefaults: defaults)
        let server = MockCompanionServer(expectedToken: "ver-token")
        try await server.start()
        defer { server.stop() }

        let devID = CompanionDeviceBackend.wrappedDeviceID(from: "phone-1")
        let trusted = TrustedCompanionDevice(
            deviceID: "phone-1",
            name: "OnePlus 13T",
            manufacturer: "OnePlus",
            model: "PKX110",
            androidVersion: "15",
            authToken: "ver-token",
            lastHost: "127.0.0.1",
            lastPort: Int(server.port),
            pairedAt: Date()
        )
        store.save(trusted)

        let tmpAPK = FileManager.default.temporaryDirectory.appendingPathComponent("Dummy-\(UUID().uuidString).apk")
        try Data([0x50, 0x4B, 0x03, 0x04]).write(to: tmpAPK)
        defer { try? FileManager.default.removeItem(at: tmpAPK) }
        let bundledNew = BundledCompanionAPKInfo(
            apkURL: tmpAPK,
            meta: BundledCompanionAPKMeta(
                versionName: "0.3.2",
                versionCode: 8,
                sha256: String(repeating: "a", count: 64),
                sizeBytes: 4
            )
        )

        // 1. 新版伴生端上报较低 versionCode 且 supportsCompanionUpdate == true -> 支持直推升级
        server.setMockAppVersion(name: "0.3.1", code: 6, supportsUpdate: true)
        let backend = CompanionDeviceBackend(trustStore: store)
        var iterator = backend.events().makeAsyncIterator()
        try await backend.connectTrustedDevice(trusted)
        while let ev = await iterator.next() {
            if case .stateChanged(_, .ready) = ev { break }
        }
        let directNotice = backend.checkAvailableCompanionUpdate(for: devID, bundledAPK: bundledNew)
        XCTAssertEqual(directNotice?.targetVersionCode, 8)
        XCTAssertEqual(directNotice?.currentVersionCode, 6)
        XCTAssertEqual(directNotice?.supportsDirectPush, true)

        // 2. 手机已升级至同版本后不再提示
        server.setMockAppVersion(name: "0.3.2", code: 8, supportsUpdate: true)
        try await backend.connectTrustedDevice(trusted)
        let upToDateNotice = backend.checkAvailableCompanionUpdate(for: devID, bundledAPK: bundledNew)
        XCTAssertNil(upToDateNotice)

        // 3. 旧版伴生端未上报版本字段 -> 回退扫码升级提示 (supportsDirectPush == false)
        server.setMockAppVersion(name: nil, code: nil, supportsUpdate: nil)
        try await backend.connectTrustedDevice(trusted)
        let legacyNotice = backend.checkAvailableCompanionUpdate(for: devID, bundledAPK: bundledNew)
        XCTAssertNotNil(legacyNotice)
        XCTAssertEqual(legacyNotice?.supportsDirectPush, false)
    }

    @MainActor
    func testAppStateReattachesBrowserWhenSessionReplacesWithSameReadyState() async throws {
        let defaults = try XCTUnwrap(testDefaults)
        let tmpRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("AppStateReattach-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpRoot, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpRoot) }

        let devID = DeviceID(rawValue: "companion:reattach-phone")
        let photo = RemoteNode(
            id: "1:/DCIM/Camera/IMG_REATTACH.jpg",
            storageID: 1,
            path: "/DCIM/Camera/IMG_REATTACH.jpg",
            name: "IMG_REATTACH.jpg",
            isDirectory: false,
            size: 4096,
            modified: Date(),
            kind: .photo
        )
        let fakeProvider = FakeFileProvider(
            supportsConcurrentThumbnails: true,
            storages: [StorageInfo(id: 1, name: "内部共享存储空间", totalBytes: 128_000_000_000, freeBytes: 64_000_000_000)],
            directories: [1: ["/DCIM/Camera": [photo]]]
        )
        let fakeBackend = FakeDeviceBackend()
        fakeBackend.register(provider: fakeProvider, for: devID)

        let browser = BrowserModel(
            mediaIndexStore: MediaIndexStore(databaseURL: tmpRoot.appendingPathComponent("media.sqlite3")),
            thumbnailPipeline: ThumbnailPipeline(cacheDirectory: tmpRoot.appendingPathComponent("thumbs"))
        )
        let trustStore = CompanionTrustStore(userDefaults: defaults)
        let appState = AppState(
            deviceManager: DeviceManager(backend: fakeBackend),
            browser: browser,
            companionTrustStore: trustStore
        )
        appState.start()
        defer { appState.stop() }

        let info = DeviceInfo(
            id: devID,
            name: "OnePlus 13T（无线伴侣）",
            manufacturer: "OnePlus",
            model: "PKX110",
            serialNumber: "127.0.0.1:18492",
            transport: .wifi
        )
        fakeBackend.emit(.attached(info))
        fakeBackend.emit(.stateChanged(devID, .ready))

        try await waitUntil(timeoutSeconds: 2.0) {
            appState.browser.hasActiveSession && appState.browser.mediaNodes.count == 1
        }
        XCTAssertTrue(appState.browser.hasActiveSession)
        XCTAssertEqual(appState.browser.mediaNodes.map(\.name), ["IMG_REATTACH.jpg"])

        // 模拟后台瞬时断连清空了 BrowserModel 会话，而设备随后以同样 (devID, .ready) 生成新 DeviceSession 恢复
        appState.browser.resetForDisconnectedOrLocked(locked: false)
        XCTAssertFalse(appState.browser.hasActiveSession)
        XCTAssertTrue(appState.browser.mediaNodes.isEmpty)

        fakeBackend.emit(.stateChanged(devID, .ready))
        try await waitUntil(timeoutSeconds: 2.0) {
            appState.browser.hasActiveSession && appState.browser.mediaNodes.count == 1
        }
        await appState.syncWithCurrentDeviceIfNeeded()

        XCTAssertTrue(appState.browser.hasActiveSession)
        XCTAssertEqual(appState.browser.mediaNodes.map(\.name), ["IMG_REATTACH.jpg"])
    }

    func testCompanionPairingDownloadFilenameIncludesVersionAndBuild() {
        let meta = BundledCompanionAPKMeta(
            versionName: "0.4.0",
            versionCode: 10,
            sha256: String(repeating: "a", count: 64),
            sizeBytes: 3_324_798
        )
        XCTAssertEqual(
            CompanionPairingService.downloadAPKFilename(for: meta),
            "HarmonyDroid-Companion-v0.4.0-b10.apk"
        )
        XCTAssertEqual(
            CompanionPairingService.downloadAPKFilename(for: nil),
            "HarmonyDroid-Companion.apk"
        )
    }

    func testLocalNetworkProhibitedErrorDetectionAndMapping() {
        let topLevelDenied = NSError(
            domain: NSURLErrorDomain,
            code: URLError.notConnectedToInternet.rawValue,
            userInfo: [
                "_kCFStreamErrorDomainKey": 1,
                "_kCFStreamErrorCodeKey": 50,
            ]
        )
        XCTAssertTrue(CompanionClient.isLocalNetworkProhibitedError(topLevelDenied))
        let mappedTop = CompanionClient.mapNetworkError(topLevelDenied) as? DeviceError
        XCTAssertEqual(mappedTop, .underlying(CompanionClient.localNetworkProhibitedMessage))

        let nestedPosix = NSError(domain: NSPOSIXErrorDomain, code: 50)
        let nestedCF = NSError(
            domain: kCFErrorDomainCFNetwork as String,
            code: URLError.notConnectedToInternet.rawValue,
            userInfo: [NSUnderlyingErrorKey: nestedPosix]
        )
        let nestedURL = NSError(
            domain: NSURLErrorDomain,
            code: URLError.notConnectedToInternet.rawValue,
            userInfo: [NSUnderlyingErrorKey: nestedCF]
        )
        XCTAssertTrue(CompanionClient.isLocalNetworkProhibitedError(nestedURL))
        let mappedNested = CompanionClient.mapNetworkError(nestedURL) as? DeviceError
        XCTAssertEqual(mappedNested, .underlying(CompanionClient.localNetworkProhibitedMessage))

        // 普通无网络（无 POSIX ENETDOWN 50）与超时不应误判为本地网络权限被拒
        let plainOffline = URLError(.notConnectedToInternet)
        XCTAssertFalse(CompanionClient.isLocalNetworkProhibitedError(plainOffline))
        XCTAssertEqual(CompanionClient.mapNetworkError(plainOffline) as? DeviceError, .disconnected)

        let timeout = URLError(.timedOut)
        XCTAssertFalse(CompanionClient.isLocalNetworkProhibitedError(timeout))
        XCTAssertEqual(CompanionClient.mapNetworkError(timeout) as? DeviceError, .underlying("无线连接响应超时，请稍后重试"))
    }

    @MainActor
    private func waitUntil(timeoutSeconds: TimeInterval = 2.0, _ condition: @MainActor () -> Bool) async throws {
        let deadline = Date().addingTimeInterval(timeoutSeconds)
        while !condition() && Date() < deadline {
            try await Task.sleep(nanoseconds: 15_000_000)
        }
    }

    private static func waitUntilCondition(timeoutSeconds: TimeInterval = 2.0, _ condition: @Sendable () -> Bool) async throws {
        let deadline = Date().addingTimeInterval(timeoutSeconds)
        while !condition() && Date() < deadline {
            try await Task.sleep(nanoseconds: 15_000_000)
        }
    }

    private static func sendRawHTTPRequest(port: UInt16, rawHTTP: String) async throws -> String {
        let nwPort = try XCTUnwrap(NWEndpoint.Port(rawValue: port))
        let conn = NWConnection(host: .ipv4(.loopback), port: nwPort, using: .tcp)
        let queue = DispatchQueue(label: "harmonydroid.tests.rawhttp")
        return try await withCheckedThrowingContinuation { cont in
            final class Box: @unchecked Sendable {
                var resumed = false
                var received = Data()
            }
            let box = Box()
            let finish: @Sendable (Result<String, Error>) -> Void = { result in
                guard !box.resumed else { return }
                box.resumed = true
                conn.cancel()
                switch result {
                case .success(let str): cont.resume(returning: str)
                case .failure(let err): cont.resume(throwing: err)
                }
            }
            @Sendable func receiveLoop() {
                conn.receive(minimumIncompleteLength: 1, maximumLength: 16 * 1024) { data, _, isComplete, error in
                    if let data, !data.isEmpty {
                        box.received.append(data)
                        if box.received.range(of: Data("\r\n\r\n".utf8)) != nil {
                            finish(.success(String(data: box.received, encoding: .utf8) ?? ""))
                            return
                        }
                    }
                    if isComplete || error != nil {
                        finish(.success(String(data: box.received, encoding: .utf8) ?? ""))
                        return
                    }
                    receiveLoop()
                }
            }
            conn.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    conn.send(content: Data(rawHTTP.utf8), completion: .contentProcessed { err in
                        if let err {
                            finish(.failure(err))
                        } else {
                            receiveLoop()
                        }
                    })
                case .failed(let err):
                    finish(.failure(err))
                default:
                    break
                }
            }
            conn.start(queue: queue)
        }
    }
}

/// 测试专用轻量 Companion HTTP/1.1 Mock 服务器。
private final class MockCompanionServer: @unchecked Sendable {
    let videoPayload: Data = Data((0..<128_000).map { UInt8(($0 * 11 + 3) % 251) })
    private(set) var port: UInt16 = 0
    private let lock = NSLock()
    private var expectedTokenStorage: String
    private var slowDownloadFlag = false
    private var listener: NWListener?
    private let queue = DispatchQueue(label: "harmonydroid.tests.mockcompanion")
    private var handlers: [UUID: MockCompanionConn] = [:]
    private(set) var uploadedFiles: [String: Data] = [:]
    private(set) var createdDirs: Set<String> = []
    private var dropFirstRequestsCount = 0
    private var failNextInfoRequestsCount = 0
    private var infoDelayNs: UInt64 = 0
    private var recordedConnectionHeaders: [String] = []
    private var mockAppVersionName: String? = "0.3.1"
    private var mockAppVersionCode: Int? = 7
    private var mockSupportsCompanionUpdate: Bool? = true
    private var companionUpdateData: Data?
    private var companionUpdateHeaders: [String: String] = [:]

    var expectedToken: String {
        lock.withLock { expectedTokenStorage }
    }

    var startedSlowDownload: Bool {
        lock.withLock { slowDownloadFlag }
    }

    init(expectedToken: String) {
        self.expectedTokenStorage = expectedToken
    }

    func updateToken(_ newToken: String) {
        lock.withLock { expectedTokenStorage = newToken }
    }

    func markSlowDownloadStarted() {
        lock.withLock { slowDownloadFlag = true }
    }

    func setDropFirstRequestsCount(_ count: Int) {
        lock.withLock { dropFirstRequestsCount = count }
    }

    func setFailNextInfoRequestsCount(_ count: Int) {
        lock.withLock { failNextInfoRequestsCount = count }
    }

    func setInfoDelay(nanoseconds: UInt64) {
        lock.withLock { infoDelayNs = nanoseconds }
    }

    func recordConnectionHeader(_ value: String?) {
        lock.withLock {
            recordedConnectionHeaders.append(value ?? "")
        }
    }

    func recordedConnectionHeadersList() -> [String] {
        lock.withLock { recordedConnectionHeaders }
    }

    func consumeShouldDropRequest() -> Bool {
        lock.withLock {
            guard dropFirstRequestsCount > 0 else { return false }
            dropFirstRequestsCount -= 1
            return true
        }
    }

    func consumeInfoBehavior() -> (shouldFail: Bool, delayNs: UInt64) {
        lock.withLock {
            let fail = failNextInfoRequestsCount > 0
            if fail {
                failNextInfoRequestsCount -= 1
            }
            return (fail, infoDelayNs)
        }
    }

    func setMockAppVersion(name: String?, code: Int?, supportsUpdate: Bool?) {
        lock.withLock {
            mockAppVersionName = name
            mockAppVersionCode = code
            mockSupportsCompanionUpdate = supportsUpdate
        }
    }

    func mockAppVersionFields() -> (name: String?, code: Int?, supportsUpdate: Bool?) {
        lock.withLock { (mockAppVersionName, mockAppVersionCode, mockSupportsCompanionUpdate) }
    }

    func recordCompanionUpdate(data: Data, headers: [String: String]) {
        lock.withLock {
            companionUpdateData = data
            companionUpdateHeaders = headers
        }
    }

    func uploadedCompanionUpdateData() -> Data? {
        lock.withLock { companionUpdateData }
    }

    func recordedCompanionUpdateHeadersSnapshot() -> [String: String] {
        lock.withLock { companionUpdateHeaders }
    }

    func start() async throws {
        let l = try NWListener(using: .tcp)
        listener = l
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            final class Once: @unchecked Sendable {
                var done = false
            }
            let once = Once()
            l.stateUpdateHandler = { [weak self] state in
                guard !once.done else { return }
                switch state {
                case .ready:
                    once.done = true
                    self?.port = l.port?.rawValue ?? 0
                    cont.resume()
                case .failed(let err):
                    once.done = true
                    cont.resume(throwing: err)
                default:
                    break
                }
            }
            l.newConnectionHandler = { [weak self] conn in
                guard let self else { return }
                let handler = MockCompanionConn(conn: conn, queue: self.queue, server: self)
                self.lock.withLock { self.handlers[handler.id] = handler }
                handler.start()
            }
            l.start(queue: queue)
        }
    }

    func stop() {
        listener?.cancel()
        listener = nil
        let all = lock.withLock { () -> [MockCompanionConn] in
            let list = Array(handlers.values)
            handlers.removeAll()
            return list
        }
        for h in all { h.close() }
    }

    func removeHandler(id: UUID) {
        lock.withLock { _ = handlers.removeValue(forKey: id) }
    }

    func recordUpload(path: String, data: Data) {
        lock.withLock { uploadedFiles[path] = data }
    }

    func recordMkdir(path: String) {
        lock.withLock { _ = createdDirs.insert(path) }
    }

    func recordDelete(path: String) {
        lock.withLock { _ = uploadedFiles.removeValue(forKey: path) }
    }

    func uploadedData(for path: String) -> Data? {
        lock.withLock { uploadedFiles[path] }
    }

    func hasCreatedDir(_ path: String) -> Bool {
        lock.withLock { createdDirs.contains(path) }
    }
}

private final class MockCompanionConn: @unchecked Sendable {
    let id = UUID()
    private let conn: NWConnection
    private let queue: DispatchQueue
    private weak var server: MockCompanionServer?
    private var buffer = Data()
    private var headerParsed = false
    private var method = ""
    private var target = ""
    private var headers: [String: String] = [:]
    private var expectedBodyLen = 0
    private var bodyStart = 0
    private var closed = false

    init(conn: NWConnection, queue: DispatchQueue, server: MockCompanionServer) {
        self.conn = conn
        self.queue = queue
        self.server = server
    }

    func start() {
        conn.start(queue: queue)
        readLoop()
    }

    func close() {
        guard !closed else { return }
        closed = true
        conn.cancel()
        server?.removeHandler(id: id)
    }

    private func readLoop() {
        conn.receive(minimumIncompleteLength: 1, maximumLength: 64 * 1024) { [weak self] data, _, isComplete, error in
            guard let self, !self.closed else { return }
            if error != nil { self.close(); return }
            if let data { self.buffer.append(data) }

            if !self.headerParsed, let range = self.buffer.range(of: Data("\r\n\r\n".utf8)) {
                let headerData = self.buffer.subdata(in: 0..<range.lowerBound)
                guard let headerText = String(data: headerData, encoding: .utf8),
                      let parsed = QuickDropWebServer.parseHTTPHeaderBlock(headerText) else {
                    self.send(status: "400 Bad Request", type: "application/json", body: Data())
                    return
                }
                self.headerParsed = true
                self.method = parsed.method
                self.target = parsed.target
                self.headers = parsed.headers
                self.expectedBodyLen = Int(parsed.headers["content-length"] ?? "0") ?? 0
                self.bodyStart = range.upperBound
            }

            if self.headerParsed, self.buffer.count - self.bodyStart >= self.expectedBodyLen {
                let body = self.expectedBodyLen > 0
                    ? self.buffer.subdata(in: self.bodyStart..<(self.bodyStart + self.expectedBodyLen))
                    : Data()
                self.handle(body: body)
                return
            }

            if isComplete { self.close(); return }
            self.readLoop()
        }
    }

    private func handle(body: Data) {
        guard let server else { close(); return }
        server.recordConnectionHeader(headers["connection"])
        if server.consumeShouldDropRequest() {
            close()
            return
        }
        let auth = headers["authorization"] ?? ""
        guard auth == "Bearer \(server.expectedToken)" else {
            sendJSON(status: "401 Unauthorized", obj: ["error": "unauthorized"])
            return
        }
        guard let comps = URLComponents(string: "http://localhost" + target) else {
            sendJSON(status: "400 Bad Request", obj: ["error": "bad_url"])
            return
        }
        let query = Dictionary(uniqueKeysWithValues: (comps.queryItems ?? []).map { ($0.name, $0.value ?? "") })

        switch (method, comps.path) {
        case ("GET", "/v1/info"):
            let behavior = server.consumeInfoBehavior()
            if behavior.delayNs > 0 {
                Thread.sleep(forTimeInterval: Double(behavior.delayNs) / 1_000_000_000.0)
            }
            if behavior.shouldFail {
                sendJSON(status: "503 Service Unavailable", obj: ["error": "temporarily_unavailable"])
                return
            }
            let ver = server.mockAppVersionFields()
            var infoObj: [String: Any] = [
                "protocolVersion": 1,
                "deviceId": "phone-1",
                "name": "OnePlus 13T",
                "manufacturer": "OnePlus",
                "model": "PKX110",
                "androidVersion": "15",
                "hasAllFilesAccess": true,
                "storages": [[
                    "id": 1,
                    "name": "内部共享存储空间",
                    "totalBytes": 256_000_000_000,
                    "freeBytes": 120_000_000_000,
                ]],
                "status": [
                    "batteryLevel": 91,
                    "chargingState": "charging",
                    "batteryTempCelsius": 30.5,
                    "networkType": "wifi",
                    "wifiSSID": "Studio-5G",
                    "ipAddress": "127.0.0.1",
                    "androidVersion": "15",
                    "connectionDetail": "伴生 App · Wi-Fi",
                    "updatedAtMs": 1_760_000_000_000,
                ],
            ]
            if let vName = ver.name { infoObj["appVersionName"] = vName }
            if let vCode = ver.code { infoObj["appVersionCode"] = vCode }
            if let supports = ver.supportsUpdate { infoObj["supportsCompanionUpdate"] = supports }
            sendJSON(status: "200 OK", obj: infoObj)

        case ("GET", "/v1/list"):
            sendJSON(status: "200 OK", obj: [
                "storageId": 1,
                "dir": query["dir"] ?? "/",
                "items": [[
                    "id": "1:/DCIM/clip+1.mp4",
                    "storageId": 1,
                    "path": "/DCIM/clip+1.mp4",
                    "name": "clip+1.mp4",
                    "isDirectory": false,
                    "size": server.videoPayload.count,
                    "modifiedMs": 1_760_000_000_000,
                    "kind": "video",
                ]],
            ])

        case ("GET", "/v1/media"):
            sendJSON(status: "200 OK", obj: [
                "storageId": 1,
                "items": [[
                    "id": "media:video:42",
                    "mediaId": "video:42",
                    "storageId": 1,
                    "path": "/DCIM/clip+1.mp4",
                    "name": "clip+1.mp4",
                    "isDirectory": false,
                    "size": server.videoPayload.count,
                    "modifiedMs": 1_760_000_000_000,
                    "kind": "video",
                ]],
            ])

        case ("GET", "/v1/thumb"):
            send(status: "200 OK", type: "image/jpeg", body: Data([0xFF, 0xD8, 0xFF, 0xD9]))

        case ("GET", "/v1/file"):
            if query["path"] == "/DCIM/slow.bin" {
                let hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: 1048576\r\nConnection: close\r\n\r\n"
                var pkt = Data(hdr.utf8)
                pkt.append(Data(repeating: 0x41, count: 1024))
                server.markSlowDownloadStarted()
                conn.send(content: pkt, completion: .contentProcessed { _ in
                    // 保持连接开启以等待调用方 Task.cancel()
                })
                return
            }
            if let rangeHeader = headers["range"],
               rangeHeader.hasPrefix("bytes=") {
                let parts = rangeHeader.dropFirst("bytes=".count).split(separator: "-")
                if let s = Int(parts[0]), let e = Int(parts[1]), s <= e, e < server.videoPayload.count {
                    let slice = server.videoPayload.subdata(in: s..<(e + 1))
                    send(status: "206 Partial Content", type: "application/octet-stream", body: slice)
                    return
                }
            }
            send(status: "200 OK", type: "application/octet-stream", body: server.videoPayload)

        case ("PUT", "/v1/file"):
            let dir = query["dir"] ?? "/"
            let name = query["name"] ?? "file.bin"
            let path = PathUtils.join(dir, name)
            server.recordUpload(path: path, data: body)
            sendJSON(status: "201 Created", obj: [
                "id": "1:\(path)",
                "storageId": 1,
                "path": path,
                "name": name,
                "isDirectory": false,
                "size": body.count,
                "modifiedMs": 1_760_000_000_000,
                "kind": "document",
            ])

        case ("POST", "/v1/mkdir"):
            if let json = try? JSONSerialization.jsonObject(with: body) as? [String: Any],
               let dir = json["dir"] as? String,
               let name = json["name"] as? String {
                server.recordMkdir(path: PathUtils.join(dir, name))
            }
            sendJSON(status: "201 Created", obj: ["ok": true])

        case ("PUT", "/v1/companion-update"):
            server.recordCompanionUpdate(data: body, headers: headers)
            let vName = headers["x-apk-version-name"] ?? "0.3.1"
            let vCode = Int(headers["x-apk-version-code"] ?? "0") ?? 0
            let sha = headers["x-apk-sha256"] ?? ""
            sendJSON(status: "200 OK", obj: [
                "ok": true,
                "versionName": vName,
                "versionCode": vCode,
                "sha256": sha,
                "sizeBytes": body.count,
            ])

        case ("DELETE", "/v1/file"):
            if let path = query["path"] {
                server.recordDelete(path: path)
            }
            sendJSON(status: "200 OK", obj: ["ok": true])

        default:
            sendJSON(status: "404 Not Found", obj: ["error": "not_found"])
        }
    }

    private func sendJSON(status: String, obj: [String: Any]) {
        let data = (try? JSONSerialization.data(withJSONObject: obj)) ?? Data("{}".utf8)
        send(status: status, type: "application/json; charset=utf-8", body: data)
    }

    private func send(status: String, type: String, body: Data) {
        let hdr = "HTTP/1.1 \(status)\r\nContent-Type: \(type)\r\nContent-Length: \(body.count)\r\nConnection: close\r\n\r\n"
        var pkt = Data(hdr.utf8)
        pkt.append(body)
        conn.send(content: pkt, completion: .contentProcessed { [weak self] _ in
            self?.close()
        })
    }
}
