import AppKit
import AVFoundation
import CryptoKit
import Foundation
import ImageIO
import XCTest
@testable import HarmonyDroid

@MainActor
final class MediaAndThumbnailTests: XCTestCase {
    private var tempRoot: URL!

    override func setUp() async throws {
        tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("HarmonyDroidM3Tests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempRoot, withIntermediateDirectories: true)
    }

    override func tearDown() async throws {
        if let tempRoot {
            try? FileManager.default.removeItem(at: tempRoot)
        }
    }

    func testCacheKeySHA1FormatAndSensitivity() {
        let baseDate = Date(timeIntervalSince1970: 1_760_000_000)
        let node = RemoteNode(
            id: "65537:10",
            storageID: 65537,
            path: "/DCIM/Camera/IMG_001.jpg",
            name: "IMG_001.jpg",
            isDirectory: false,
            size: 123_456,
            modified: baseDate,
            kind: .photo
        )

        let key1 = ThumbnailPipeline.cacheKey(deviceID: "dev-A", node: node)
        XCTAssertEqual(key1.count, 40)
        XCTAssertTrue(key1.allSatisfy { $0.isHexDigit })

        let expectedInput = "dev-A|65537|/DCIM/Camera/IMG_001.jpg|123456|1760000000"
        let expectedHex = Insecure.SHA1.hash(data: Data(expectedInput.utf8))
            .map { String(format: "%02x", $0) }
            .joined()
        XCTAssertEqual(key1, expectedHex)

        // 修改任意字段（设备 / 路径 / 大小 / 时间戳）都必须生成不同的缓存键
        let diffDevice = ThumbnailPipeline.cacheKey(deviceID: "dev-B", node: node)
        let diffSize = ThumbnailPipeline.cacheKey(
            deviceID: "dev-A",
            node: RemoteNode(id: node.id, storageID: node.storageID, path: node.path, name: node.name, isDirectory: false, size: 123_457, modified: baseDate, kind: .photo)
        )
        let diffTime = ThumbnailPipeline.cacheKey(
            deviceID: "dev-A",
            node: RemoteNode(id: node.id, storageID: node.storageID, path: node.path, name: node.name, isDirectory: false, size: 123_456, modified: baseDate.addingTimeInterval(2), kind: .photo)
        )
        XCTAssertNotEqual(key1, diffDevice)
        XCTAssertNotEqual(key1, diffSize)
        XCTAssertNotEqual(key1, diffTime)
    }

    func testThumbnailPipelineFallbackImageGenerationAndDiskCache() async throws {
        let storageID: UInt32 = 65537
        let largePNG = try XCTUnwrap(makeTestPNGData(width: 800, height: 600, color: .systemTeal))
        let node = RemoteNode(
            id: "\(storageID):50",
            storageID: storageID,
            path: "/DCIM/Camera/LARGE_TEST.png",
            name: "LARGE_TEST.png",
            isDirectory: false,
            size: UInt64(largePNG.count),
            modified: Date(timeIntervalSince1970: 1_760_000_100),
            kind: .photo
        )

        // thumbnails 为空：强制触发临时下载 + ImageIO 生成 ≤ 320 px 缩略图兜底路径
        let provider = FakeFileProvider(
            directories: [storageID: ["/DCIM/Camera": [node]]],
            thumbnails: [:],
            filePayloads: [node.id: largePNG]
        )
        let session = DeviceSession(provider: provider)
        let cacheDir = tempRoot.appendingPathComponent("ThumbCache", isDirectory: true)
        let pipeline = ThumbnailPipeline(cacheDirectory: cacheDir, maxDiskBytes: 8 * 1024 * 1024)

        let fetched = try await pipeline.thumbnail(for: node, deviceID: "dev-1", session: session)
        let thumbData = try XCTUnwrap(fetched)
        let thumbImage = try XCTUnwrap(NSImage(data: thumbData))
        XCTAssertLessThanOrEqual(max(thumbImage.size.width, thumbImage.size.height), 320)

        let key = ThumbnailPipeline.cacheKey(deviceID: "dev-1", node: node)
        let diskFile = cacheDir.appendingPathComponent("\(key).jpg")
        XCTAssertTrue(FileManager.default.fileExists(atPath: diskFile.path))

        // 验证重新创建 pipeline（模拟重连清内存后）可直接命中磁盘缓存而不访问断线设备
        await provider.setNextError(DeviceError.disconnected)
        let freshPipeline = ThumbnailPipeline(cacheDirectory: cacheDir, maxDiskBytes: 8 * 1024 * 1024)
        let cachedFromDisk = try await freshPipeline.thumbnail(for: node, deviceID: "dev-1", session: session)
        XCTAssertEqual(cachedFromDisk, thumbData)
    }

    func testThumbnailPipelineLRUEviction() async throws {
        let cacheDir = tempRoot.appendingPathComponent("LRUCache", isDirectory: true)
        try FileManager.default.createDirectory(at: cacheDir, withIntermediateDirectories: true)

        let payload = Data(repeating: 0xAA, count: 600)
        let oldURL = cacheDir.appendingPathComponent("old.jpg")
        let midURL = cacheDir.appendingPathComponent("mid.jpg")
        let newURL = cacheDir.appendingPathComponent("new.jpg")

        try payload.write(to: oldURL)
        try payload.write(to: midURL)
        try payload.write(to: newURL)

        let now = Date()
        try FileManager.default.setAttributes([.modificationDate: now.addingTimeInterval(-300)], ofItemAtPath: oldURL.path)
        try FileManager.default.setAttributes([.modificationDate: now.addingTimeInterval(-100)], ofItemAtPath: midURL.path)
        try FileManager.default.setAttributes([.modificationDate: now], ofItemAtPath: newURL.path)

        // 上限 1250 字节（仅容得下 2 个 600B 文件），最旧的 old.jpg 应被淘汰
        let pipeline = ThumbnailPipeline(cacheDirectory: cacheDir, maxDiskBytes: 1250)
        await pipeline.enforceDiskLimit()

        XCTAssertFalse(FileManager.default.fileExists(atPath: oldURL.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: midURL.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: newURL.path))
    }

    func testThumbnailPipelineSkipsFallbackDownloadForOversizedVideo() async throws {
        let storageID: UInt32 = 65537
        let hugeVideo = RemoteNode(
            id: "\(storageID):999",
            storageID: storageID,
            path: "/DCIM/Camera/4K_MOVIE.mp4",
            name: "4K_MOVIE.mp4",
            isDirectory: false,
            size: ThumbnailPipeline.maxFallbackVideoBytes + 1_048_576,
            modified: Date(),
            kind: .video
        )
        let provider = FakeFileProvider(directories: [storageID: ["/DCIM/Camera": [hugeVideo]]])
        let session = DeviceSession(provider: provider)
        let cacheDir = tempRoot.appendingPathComponent("HugeSkipCache", isDirectory: true)
        let pipeline = ThumbnailPipeline(cacheDirectory: cacheDir, maxDiskBytes: 4 * 1024 * 1024)

        let thumb = try await pipeline.thumbnail(for: hugeVideo, deviceID: "dev-wifi", session: session)
        XCTAssertNil(thumb)
        let ops = await provider.recordedOperations
        XCTAssertFalse(ops.contains(where: { $0.hasPrefix("download:") }))
    }

    func testMediaIndexStoreSQLitePersistenceAndPhotoPreview() async throws {
        let dbURL = tempRoot.appendingPathComponent("media_index.sqlite3")
        let cacheDir = tempRoot.appendingPathComponent("BrowserThumbs", isDirectory: true)
        let store = MediaIndexStore(databaseURL: dbURL)
        let pipeline = ThumbnailPipeline(cacheDirectory: cacheDir, maxDiskBytes: 4 * 1024 * 1024)

        let storageID: UInt32 = 65537
        let deviceKey = "m3-test-device"
        let pngData = try XCTUnwrap(makeTestPNGData(width: 400, height: 300, color: .systemIndigo))

        let olderPhoto = RemoteNode(
            id: "\(storageID):101",
            storageID: storageID,
            path: "/DCIM/Camera/IMG_OLD.png",
            name: "IMG_OLD.png",
            isDirectory: false,
            size: UInt64(pngData.count),
            modified: Date(timeIntervalSince1970: 1_760_000_000),
            kind: .photo
        )
        let newerPhoto = RemoteNode(
            id: "\(storageID):102",
            storageID: storageID,
            path: "/DCIM/Camera/IMG_NEW.png",
            name: "IMG_NEW.png",
            isDirectory: false,
            size: UInt64(pngData.count),
            modified: Date(timeIntervalSince1970: 1_760_100_000),
            kind: .photo
        )

        await store.syncMedia(deviceID: deviceKey, storage: storageID, nodes: [olderPhoto, newerPhoto])
        let loaded = await store.loadMedia(deviceID: deviceKey, storage: storageID)
        XCTAssertEqual(loaded.map(\.name), ["IMG_NEW.png", "IMG_OLD.png"])

        // 增量同步移除旧项
        await store.syncMedia(deviceID: deviceKey, storage: storageID, nodes: [newerPhoto])
        let loadedAfterSync = await store.loadMedia(deviceID: deviceKey, storage: storageID)
        XCTAssertEqual(loadedAfterSync.map(\.name), ["IMG_NEW.png"])

        // 验证 BrowserModel 优先读取缓存并在双击照片时打开放大查看器
        let provider = FakeFileProvider(
            directories: [storageID: ["/DCIM/Camera": [olderPhoto, newerPhoto]]],
            filePayloads: [olderPhoto.id: pngData, newerPhoto.id: pngData]
        )
        let session = DeviceSession(provider: provider)
        let browser = BrowserModel(mediaIndexStore: store, thumbnailPipeline: pipeline)
        await browser.attachSession(session, deviceID: DeviceID(rawValue: deviceKey))
        XCTAssertEqual(browser.mediaNodes.count, 2)

        await browser.openNode(newerPhoto)
        XCTAssertEqual(browser.previewingNode?.id, newerPhoto.id)
        let previewURL = try XCTUnwrap(browser.previewLocalURL)
        XCTAssertTrue(FileManager.default.fileExists(atPath: previewURL.path))
        XCTAssertEqual(try Data(contentsOf: previewURL), pngData)
        if let cacheURL = browser.previewLocalURL {
            try? FileManager.default.removeItem(at: cacheURL)
        }

        // 切下一张、切回上一张，边界不再越界，以及关闭预览
        await browser.previewAdjacentPhoto(step: 1)
        XCTAssertEqual(browser.previewingNode?.id, olderPhoto.id)
        await browser.previewAdjacentPhoto(step: 1)
        XCTAssertEqual(browser.previewingNode?.id, olderPhoto.id)
        await browser.previewAdjacentPhoto(step: -1)
        XCTAssertEqual(browser.previewingNode?.id, newerPhoto.id)
        await browser.previewAdjacentPhoto(step: -1)
        XCTAssertEqual(browser.previewingNode?.id, newerPhoto.id)
        if let firstCache = previewURL as URL? {
            try? FileManager.default.removeItem(at: firstCache)
        }
        if let secondCacheURL = browser.previewLocalURL {
            try? FileManager.default.removeItem(at: secondCacheURL)
        }
        browser.closePreview()
        XCTAssertNil(browser.previewingNode)
        XCTAssertNil(browser.previewLocalURL)
        XCTAssertNil(browser.previewFullImage)
        XCTAssertNil(browser.previewMetadata)
    }

    func testPhotoPreviewDecodesHighResOriginalAndExtractsEXIFMetadata() async throws {
        let dbURL = tempRoot.appendingPathComponent("exif_index.sqlite3")
        let cacheDir = tempRoot.appendingPathComponent("ExifThumbs", isDirectory: true)
        let store = MediaIndexStore(databaseURL: dbURL)
        let pipeline = ThumbnailPipeline(cacheDirectory: cacheDir, maxDiskBytes: 8 * 1024 * 1024)

        let fullJPEG = try XCTUnwrap(makeTestEXIFJPEGData(width: 1600, height: 1200))
        let tinyThumbJPEG = try XCTUnwrap(makeTestPNGData(width: 160, height: 120, color: .systemGray))
        let storageID: UInt32 = 65537
        let photoNode = RemoteNode(
            id: "\(storageID):777",
            storageID: storageID,
            path: "/DCIM/Camera/IMG_EXIF_FULL.jpg",
            name: "IMG_EXIF_FULL.jpg",
            isDirectory: false,
            size: UInt64(fullJPEG.count),
            modified: Date(timeIntervalSince1970: 1_760_200_000),
            kind: .photo
        )

        let provider = FakeFileProvider(
            directories: [storageID: ["/DCIM/Camera": [photoNode]]],
            thumbnails: [photoNode.id: tinyThumbJPEG],
            filePayloads: [photoNode.id: fullJPEG]
        )
        let session = DeviceSession(provider: provider)
        let browser = BrowserModel(mediaIndexStore: store, thumbnailPipeline: pipeline)
        await browser.attachSession(session, deviceID: DeviceID(rawValue: "exif-device"))

        // 先加载缩略图（160×120），再双击打开查看器，验证最终加载的是 1600×1200 高清原图及 EXIF
        let gridThumb = await browser.loadThumbnailImage(for: photoNode)
        XCTAssertNotNil(gridThumb)

        await browser.openPreview(for: photoNode)
        defer {
            if let localURL = browser.previewLocalURL {
                try? FileManager.default.removeItem(at: localURL)
            }
            browser.closePreview()
        }

        let fullImage = try XCTUnwrap(browser.previewFullImage)
        XCTAssertEqual(Int(fullImage.size.width), 1600)
        XCTAssertEqual(Int(fullImage.size.height), 1200)

        let meta = try XCTUnwrap(browser.previewMetadata)
        XCTAssertTrue(meta.isOriginalLoaded)
        XCTAssertEqual(meta.pixelWidth, 1600)
        XCTAssertEqual(meta.pixelHeight, 1200)
        XCTAssertEqual(meta.dimensionsText, "1600 × 1200")
        XCTAssertEqual(meta.megapixelsText, "1.9 MP")
        XCTAssertEqual(meta.formatName, "JPEG")
        XCTAssertEqual(meta.cameraModel, "OnePlus PKX110")
        XCTAssertEqual(meta.lensModel, "24 mm f/1.8")
        XCTAssertEqual(meta.focalLengthText, "24 mm")
        XCTAssertEqual(meta.apertureText, "f/1.8")
        XCTAssertEqual(meta.shutterSpeedText, "1/250 s")
        XCTAssertEqual(meta.isoText, "ISO 100")
        XCTAssertEqual(meta.exposureBiasText, "+0.3 EV")
        XCTAssertNotNil(meta.capturedAt)
    }

    private func makeTestEXIFJPEGData(width: Int, height: Int) -> Data? {
        let rep = NSBitmapImageRep(
            bitmapDataPlanes: nil,
            pixelsWide: width,
            pixelsHigh: height,
            bitsPerSample: 8,
            samplesPerPixel: 4,
            hasAlpha: true,
            isPlanar: false,
            colorSpaceName: .deviceRGB,
            bytesPerRow: 0,
            bitsPerPixel: 0
        )
        guard let rep, let ctx = NSGraphicsContext(bitmapImageRep: rep) else {
            return nil
        }
        NSGraphicsContext.saveGraphicsState()
        NSGraphicsContext.current = ctx
        NSColor.systemBlue.setFill()
        NSRect(x: 0, y: 0, width: width, height: height).fill()
        NSGraphicsContext.restoreGraphicsState()
        guard let cgImage = rep.cgImage else {
            return nil
        }

        let out = NSMutableData()
        guard let dest = CGImageDestinationCreateWithData(out as CFMutableData, "public.jpeg" as CFString, 1, nil) else {
            return nil
        }
        let props: [CFString: Any] = [
            kCGImageDestinationLossyCompressionQuality: 0.9,
            kCGImagePropertyTIFFDictionary: [
                kCGImagePropertyTIFFMake: "OnePlus",
                kCGImagePropertyTIFFModel: "PKX110",
            ],
            kCGImagePropertyExifDictionary: [
                kCGImagePropertyExifLensModel: "24 mm f/1.8",
                kCGImagePropertyExifFocalLenIn35mmFilm: 24,
                kCGImagePropertyExifFNumber: 1.8,
                kCGImagePropertyExifExposureTime: 0.004,
                kCGImagePropertyExifISOSpeedRatings: [100],
                kCGImagePropertyExifExposureBiasValue: 0.3,
                kCGImagePropertyExifDateTimeOriginal: "2026:11:16 14:30:22",
            ],
        ]
        CGImageDestinationAddImage(dest, cgImage, props as CFDictionary)
        guard CGImageDestinationFinalize(dest) else {
            return nil
        }
        return out as Data
    }

    private func makeTestPNGData(width: Int, height: Int, color: NSColor) -> Data? {
        let rep = NSBitmapImageRep(
            bitmapDataPlanes: nil,
            pixelsWide: width,
            pixelsHigh: height,
            bitsPerSample: 8,
            samplesPerPixel: 4,
            hasAlpha: true,
            isPlanar: false,
            colorSpaceName: .deviceRGB,
            bytesPerRow: 0,
            bitsPerPixel: 0
        )
        guard let rep, let ctx = NSGraphicsContext(bitmapImageRep: rep) else {
            return nil
        }
        NSGraphicsContext.saveGraphicsState()
        NSGraphicsContext.current = ctx
        color.setFill()
        NSRect(x: 0, y: 0, width: width, height: height).fill()
        NSGraphicsContext.restoreGraphicsState()
        return rep.representation(using: .png, properties: [:])
    }

    func testThumbnailPipelineExtractsVideoCoverViaPartialReadsWithoutFullDownload() async throws {
        var videoData = try await makeTestMP4Data(width: 160, height: 120)
        // 追加合法的 3 MB ISO BMFF `free` box，确保文件体积大于 maxFallbackVideoBytes（2 MB）
        let paddingBoxSize = UInt32(3 * 1024 * 1024)
        var freeHeader = paddingBoxSize.bigEndian
        videoData.append(Data(bytes: &freeHeader, count: 4))
        videoData.append(Data("free".utf8))
        videoData.append(Data(count: Int(paddingBoxSize) - 8))

        XCTAssertGreaterThan(UInt64(videoData.count), ThumbnailPipeline.maxFallbackVideoBytes)

        let storageID: UInt32 = 65537
        let bigVideo = RemoteNode(
            id: "\(storageID):777",
            storageID: storageID,
            path: "/DCIM/Camera/VID_2026_4K.mp4",
            name: "VID_2026_4K.mp4",
            isDirectory: false,
            size: UInt64(videoData.count),
            modified: Date(),
            kind: .video
        )
        let provider = FakeFileProvider(
            directories: [storageID: ["/DCIM/Camera": [bigVideo]]],
            filePayloads: [bigVideo.id: videoData]
        )
        let session = DeviceSession(provider: provider)
        let cacheDir = tempRoot.appendingPathComponent("VideoCoverCache", isDirectory: true)
        let pipeline = ThumbnailPipeline(cacheDirectory: cacheDir, maxDiskBytes: 8 * 1024 * 1024)

        let thumb = try await pipeline.thumbnail(for: bigVideo, deviceID: "usb-oneplus", session: session)
        let thumbData = try XCTUnwrap(thumb)
        XCTAssertGreaterThan(thumbData.count, 100)
        XCTAssertNotNil(NSImage(data: thumbData))

        let ops = await provider.recordedOperations
        XCTAssertTrue(ops.contains { $0.hasPrefix("partial:\(bigVideo.id):") })
        XCTAssertFalse(ops.contains { $0.hasPrefix("download:") })
    }

    func testThumbnailPipelineHighConcurrencyQueueingAndCancellation() async throws {
        let storageID: UInt32 = 65537
        let pngData = try XCTUnwrap(makeTestPNGData(width: 64, height: 64, color: .systemBlue))
        let baseDate = Date(timeIntervalSince1970: 1_760_300_000)

        var nodes: [RemoteNode] = []
        var thumbMap: [String: Data] = [:]
        for idx in 0..<31 {
            let node = RemoteNode(
                id: "\(storageID):\(1000 + idx)",
                storageID: storageID,
                path: "/DCIM/Camera/IMG_BURST_\(idx).png",
                name: "IMG_BURST_\(idx).png",
                isDirectory: false,
                size: UInt64(pngData.count),
                modified: baseDate.addingTimeInterval(TimeInterval(idx)),
                kind: .photo
            )
            nodes.append(node)
            thumbMap[node.id] = pngData
        }

        let provider = FakeFileProvider(
            supportsConcurrentThumbnails: true,
            directories: [storageID: ["/DCIM/Camera": nodes]],
            thumbnails: thumbMap
        )
        await provider.setThumbnailDelay(nanoseconds: 15_000_000)
        let session = DeviceSession(provider: provider)
        let cacheDir = tempRoot.appendingPathComponent("HighConcurrencyCache", isDirectory: true)
        let pipeline = ThumbnailPipeline(cacheDirectory: cacheDir, maxDiskBytes: 8 * 1024 * 1024)

        let burstNodes = Array(nodes.prefix(30))
        let tasks = burstNodes.map { node in
            Task {
                try await pipeline.thumbnail(for: node, deviceID: "wifi-concurrent", session: session)
            }
        }

        try await Task.sleep(nanoseconds: 20_000_000)
        for idx in 20..<30 {
            tasks[idx].cancel()
        }

        for idx in 0..<20 {
            let data = try await tasks[idx].value
            XCTAssertNotNil(data, "uncancelled thumbnail task \(idx) should succeed")
        }
        for idx in 20..<30 {
            _ = try? await tasks[idx].value
        }

        let maxObserved = await provider.maxObservedConcurrentThumbnails
        XCTAssertGreaterThanOrEqual(maxObserved, 2)
        XCTAssertLessThanOrEqual(maxObserved, 6)

        // 验证并发爆发和部分取消后无槽位泄漏或死锁
        let sanityImage = try await pipeline.thumbnailImage(for: nodes[30], deviceID: "wifi-concurrent", session: session)
        XCTAssertNotNil(sanityImage)
    }

    func testThumbnailPipelinePreviewPriorityPauseAndResumeWakesWaiters() async throws {
        let storageID: UInt32 = 65537
        let pngData = try XCTUnwrap(makeTestPNGData(width: 64, height: 64, color: .systemGreen))
        let baseDate = Date(timeIntervalSince1970: 1_760_400_000)

        var nodes: [RemoteNode] = []
        var thumbMap: [String: Data] = [:]
        for idx in 0..<12 {
            let node = RemoteNode(
                id: "\(storageID):\(2000 + idx)",
                storageID: storageID,
                path: "/DCIM/Camera/IMG_PRIO_\(idx).png",
                name: "IMG_PRIO_\(idx).png",
                isDirectory: false,
                size: UInt64(pngData.count),
                modified: baseDate.addingTimeInterval(TimeInterval(idx)),
                kind: .photo
            )
            nodes.append(node)
            thumbMap[node.id] = pngData
        }

        let provider = FakeFileProvider(
            supportsConcurrentThumbnails: true,
            directories: [storageID: ["/DCIM/Camera": nodes]],
            thumbnails: thumbMap
        )
        await provider.setThumbnailDelay(nanoseconds: 10_000_000)
        let session = DeviceSession(provider: provider)
        let cacheDir = tempRoot.appendingPathComponent("PriorityResumeCache", isDirectory: true)
        let pipeline = ThumbnailPipeline(cacheDirectory: cacheDir, maxDiskBytes: 8 * 1024 * 1024)

        await pipeline.setPreviewPrioritized(true)
        let tasks = nodes.map { node in
            Task {
                try await pipeline.thumbnail(for: node, deviceID: "wifi-priority", session: session)
            }
        }

        try await Task.sleep(nanoseconds: 25_000_000)
        let opsWhilePaused = await provider.recordedOperations
        XCTAssertTrue(opsWhilePaused.isEmpty, "all device thumbnail requests should pause during preview priority")

        await pipeline.setPreviewPrioritized(false)
        for (idx, task) in tasks.enumerated() {
            let data = try await task.value
            XCTAssertNotNil(data, "resumed thumbnail task \(idx) should succeed")
        }

        let maxObserved = await provider.maxObservedConcurrentThumbnails
        XCTAssertLessThanOrEqual(maxObserved, 6)
    }

    func testProgressivePhotoPreviewUsesQuickPreviewAndPrefetchesBothNeighbors() async throws {
        let storageID: UInt32 = 65537
        let devKey = "progressive-\(UUID().uuidString)"
        let dbURL = tempRoot.appendingPathComponent("progressive_index.sqlite3")
        let cacheDir = tempRoot.appendingPathComponent("ProgressiveThumbs", isDirectory: true)
        let store = MediaIndexStore(databaseURL: dbURL)
        let pipeline = ThumbnailPipeline(cacheDirectory: cacheDir, maxDiskBytes: 8 * 1024 * 1024)

        let baseJPEG = try XCTUnwrap(makeTestEXIFJPEGData(width: 1600, height: 1200))
        // 填充至 > 512 KB 以触发 Wi-Fi 两段渐进预览（快速 1920 px + 原图）
        var largeJPEG = baseJPEG
        if largeJPEG.count < 560_000 {
            largeJPEG.append(Data(repeating: 0x00, count: 560_000 - largeJPEG.count))
        }
        let quickPreviewJPEG = try XCTUnwrap(makeTestPNGData(width: 640, height: 480, color: .systemOrange))

        let baseDate = Date(timeIntervalSince1970: 1_760_500_000)
        let nodes: [RemoteNode] = (0..<3).map { idx in
            RemoteNode(
                id: "\(storageID):\(3000 + idx)",
                storageID: storageID,
                path: "/DCIM/Camera/IMG_PROG_\(idx).jpg",
                name: "IMG_PROG_\(idx).jpg",
                isDirectory: false,
                size: UInt64(largeJPEG.count),
                modified: baseDate.addingTimeInterval(TimeInterval(10 - idx)),
                kind: .photo
            )
        }

        let previewMap = Dictionary(uniqueKeysWithValues: nodes.map { ($0.id, quickPreviewJPEG) })
        let payloadMap = Dictionary(uniqueKeysWithValues: nodes.map { ($0.id, largeJPEG) })
        let provider = FakeFileProvider(
            supportsConcurrentThumbnails: true,
            directories: [storageID: ["/DCIM/Camera": nodes]],
            previewImages: previewMap,
            filePayloads: payloadMap
        )
        await provider.setDownloadDelay(nanoseconds: 15_000_000)

        let session = DeviceSession(provider: provider)
        let browser = BrowserModel(mediaIndexStore: store, thumbnailPipeline: pipeline)
        await browser.attachSession(session, deviceID: DeviceID(rawValue: devKey))

        defer {
            browser.closePreview()
            if let cachesRoot = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first {
                let previewDir = cachesRoot
                    .appendingPathComponent("com.harmonydroid.app", isDirectory: true)
                    .appendingPathComponent("PreviewCache", isDirectory: true)
                let entries = (try? FileManager.default.contentsOfDirectory(at: previewDir, includingPropertiesForKeys: nil)) ?? []
                for entry in entries where entry.lastPathComponent.hasPrefix(devKey) {
                    try? FileManager.default.removeItem(at: entry)
                }
            }
        }

        await browser.openPreview(for: nodes[1])
        XCTAssertNotNil(browser.previewFullImage)
        XCTAssertEqual(browser.previewMetadata?.isOriginalLoaded, true)

        let opsAfterOpen = await provider.recordedOperations
        XCTAssertTrue(opsAfterOpen.contains("preview:\(nodes[1].id):1920"))

        // 验证打开中间照片后双向预取后一张（nodes[2]）与前一张（nodes[0]）
        let deadline = Date().addingTimeInterval(2.5)
        while Date() < deadline {
            let ops = await provider.recordedOperations
            if ops.contains("download:\(nodes[2].id)") && ops.contains("download:\(nodes[0].id)") {
                break
            }
            try await Task.sleep(nanoseconds: 25_000_000)
        }
        let finalOps = await provider.recordedOperations
        XCTAssertTrue(finalOps.contains("download:\(nodes[2].id)"))
        XCTAssertTrue(finalOps.contains("download:\(nodes[0].id)"))
    }

    private func makeTestMP4Data(width: Int, height: Int) async throws -> Data {
        let outURL = tempRoot.appendingPathComponent("sample-\(UUID().uuidString).mp4")
        defer { try? FileManager.default.removeItem(at: outURL) }

        let writer = try AVAssetWriter(outputURL: outURL, fileType: .mp4)
        let settings: [String: Any] = [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: width,
            AVVideoHeightKey: height,
        ]
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: settings)
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(
            assetWriterInput: input,
            sourcePixelBufferAttributes: [
                kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32ARGB,
                kCVPixelBufferWidthKey as String: width,
                kCVPixelBufferHeightKey as String: height,
            ]
        )
        writer.add(input)
        XCTAssertTrue(writer.startWriting())
        writer.startSession(atSourceTime: .zero)

        for frameIdx in 0..<4 {
            while !input.isReadyForMoreMediaData {
                try await Task.sleep(nanoseconds: 5_000_000)
            }
            var pixelBufferOut: CVPixelBuffer?
            let status = CVPixelBufferCreate(
                kCFAllocatorDefault,
                width,
                height,
                kCVPixelFormatType_32ARGB,
                nil,
                &pixelBufferOut
            )
            XCTAssertEqual(status, kCVReturnSuccess)
            let pb = try XCTUnwrap(pixelBufferOut)
            CVPixelBufferLockBaseAddress(pb, [])
            if let base = CVPixelBufferGetBaseAddress(pb) {
                memset(base, 0x80, CVPixelBufferGetDataSize(pb))
            }
            CVPixelBufferUnlockBaseAddress(pb, [])
            let pts = CMTime(value: Int64(frameIdx) * 300, timescale: 600)
            XCTAssertTrue(adaptor.append(pb, withPresentationTime: pts))
        }
        input.markAsFinished()
        await writer.finishWriting()
        XCTAssertEqual(writer.status, .completed)
        return try Data(contentsOf: outURL)
    }
}
