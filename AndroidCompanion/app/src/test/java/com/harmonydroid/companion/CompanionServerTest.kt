package com.harmonydroid.companion

import com.harmonydroid.companion.data.TrustStore
import com.harmonydroid.companion.server.AndroidStorageProvider
import com.harmonydroid.companion.server.CompanionApiException
import com.harmonydroid.companion.server.CompanionDataProvider
import com.harmonydroid.companion.server.CompanionDeviceInfoDto
import com.harmonydroid.companion.server.CompanionHttpServer
import com.harmonydroid.companion.server.CompanionNodeDto
import com.harmonydroid.companion.server.CompanionStatusDto
import com.harmonydroid.companion.server.CompanionStorageDto
import com.harmonydroid.companion.server.CompanionUpdateStageResult
import com.harmonydroid.companion.server.PathSandbox
import com.harmonydroid.companion.server.RangeParseResult
import com.harmonydroid.companion.ui.BackgroundKeepalivePolicy
import com.harmonydroid.companion.ui.KeepaliveState
import com.harmonydroid.companion.update.CompanionUpdateManager
import com.harmonydroid.companion.update.SemVer
import com.harmonydroid.companion.update.UpdateSource
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class CompanionServerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun pathSandboxBlocksTraversalAndPreservesPlusSigns() {
        val root = tempFolder.newFolder("storageRoot")
        assertNull(PathSandbox.normalizePosixPath("/DCIM/../../etc/passwd"))
        assertNull(PathSandbox.resolveInsideRoot(root, "/../../secret"))
        assertEquals("/DCIM/Camera", PathSandbox.normalizePosixPath("DCIM//Camera/"))
        assertFalse(PathSandbox.isValidFilename("a:b.jpg"))
        assertFalse(PathSandbox.isValidFilename(".."))
        assertTrue(PathSandbox.isValidFilename("假期+照片 2026.jpg"))

        val decoded = PathSandbox.percentDecode("%2FDCIM%2F1%2B2%20test.jpg")
        assertEquals("/DCIM/1+2 test.jpg", decoded)
    }

    @Test
    fun rangeHeaderParsesSlicesAndRejectsInvalid() {
        assertEquals(RangeParseResult.Absent, PathSandbox.parseRangeHeader(null, 100))
        val valid = PathSandbox.parseRangeHeader("bytes=10-29", 100) as RangeParseResult.Valid
        assertEquals(10L, valid.range.start)
        assertEquals(29L, valid.range.endInclusive)
        assertEquals(20L, valid.range.length)

        val openEnd = PathSandbox.parseRangeHeader("bytes=90-", 100) as RangeParseResult.Valid
        assertEquals(90L, openEnd.range.start)
        assertEquals(99L, openEnd.range.endInclusive)

        assertEquals(
            RangeParseResult.InvalidOrUnsatisfiable,
            PathSandbox.parseRangeHeader("bytes=100-120", 100),
        )
    }

    @Test
    fun httpServerHandlesAuthListMediaThumbRangeUploadMkdirDelete() {
        val root = tempFolder.newFolder("phoneStorage")
        val dcim = File(root, "DCIM").apply { mkdirs() }
        val videoData = ByteArray(1024) { idx -> (idx % 251).toByte() }
        File(dcim, "clip+1.mp4").writeBytes(videoData)

        val memStore = InMemoryKeyValueStore()
        val trustStore = TrustStore(memStore)
        val token = trustStore.generateAuthToken()
        trustStore.addOrUpdate("mac-1", "Harmony-Mac", token)

        val provider = FakeStorageProvider(root, trustStore.deviceId)
        val server = CompanionHttpServer(trustStore = trustStore, provider = provider, preferredPort = 0)
        val port = server.start()

        try {
            val base = "http://127.0.0.1:$port"

            // 未授权拒绝
            val unauth = request(base, "/v1/info", method = "GET", token = null)
            assertEquals(401, unauth.first)

            // 设备信息与状态
            val infoResp = request(base, "/v1/info", method = "GET", token = token)
            assertEquals(200, infoResp.first)
            val infoJson = JSONObject(String(infoResp.second, StandardCharsets.UTF_8))
            assertEquals(1, infoJson.getInt("protocolVersion"))
            assertEquals("TestPhone", infoJson.getString("name"))
            assertEquals(88, infoJson.getJSONObject("status").getInt("batteryLevel"))

            // 目录列表
            val listResp = request(base, "/v1/list?storage=1&dir=%2FDCIM", method = "GET", token = token)
            assertEquals(200, listResp.first)
            val listJson = JSONObject(String(listResp.second, StandardCharsets.UTF_8))
            assertEquals("clip+1.mp4", listJson.getJSONArray("items").getJSONObject(0).getString("name"))

            // 媒体相册
            val mediaResp = request(base, "/v1/media?storage=1&limit=100", method = "GET", token = token)
            assertEquals(200, mediaResp.first)
            assertEquals(1, JSONObject(String(mediaResp.second, StandardCharsets.UTF_8)).getJSONArray("items").length())

            // 缩略图
            val thumbResp = request(base, "/v1/thumb?mediaId=video:1&size=320", method = "GET", token = token)
            assertEquals(200, thumbResp.first)
            assertTrue(thumbResp.second.isNotEmpty())

            // HTTP Range 分片读取
            val rangeResp = request(
                base,
                "/v1/file?path=" + URLEncoder.encode("/DCIM/clip+1.mp4", "UTF-8").replace("+", "%20"),
                method = "GET",
                token = token,
                extraHeaders = mapOf("Range" to "bytes=100-199"),
            )
            assertEquals(206, rangeResp.first)
            assertArrayEquals(videoData.copyOfRange(100, 200), rangeResp.second)

            // 创建文件夹 + 上传文件 + 删除
            val mkdirBody = """{"storageId":1,"dir":"/","name":"UploadBox"}""".toByteArray(StandardCharsets.UTF_8)
            val mkdirResp = request(base, "/v1/mkdir", method = "POST", token = token, body = mkdirBody)
            assertEquals(201, mkdirResp.first)
            assertTrue(File(root, "UploadBox").isDirectory)

            val uploadPayload = "Hello HarmonyDroid+".toByteArray(StandardCharsets.UTF_8)
            val putResp = request(
                base,
                "/v1/file?storage=1&dir=%2FUploadBox&name=note%2B1.txt",
                method = "PUT",
                token = token,
                body = uploadPayload,
            )
            assertEquals(201, putResp.first)
            val uploaded = File(root, "UploadBox/note+1.txt")
            assertTrue(uploaded.exists())
            assertArrayEquals(uploadPayload, uploaded.readBytes())

            val delResp = request(base, "/v1/file?path=%2FUploadBox%2Fnote%2B1.txt", method = "DELETE", token = token)
            assertEquals(200, delResp.first)
            assertFalse(uploaded.exists())
            assertNotNull(trustStore.verifyToken(token))
        } finally {
            server.stop()
        }
    }

    @Test
    fun httpServerRespondsWith100ContinueBeforeUploadBody() {
        val root = tempFolder.newFolder("expectRoot")
        val memStore = InMemoryKeyValueStore()
        val trustStore = TrustStore(memStore)
        val token = trustStore.generateAuthToken()
        trustStore.addOrUpdate("mac-1", "Harmony-Mac", token)

        val provider = FakeStorageProvider(root, trustStore.deviceId)
        val server = CompanionHttpServer(trustStore = trustStore, provider = provider, preferredPort = 0)
        val port = server.start()

        try {
            val payload = "Expect100+".toByteArray(StandardCharsets.UTF_8)
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5000
                val output = socket.getOutputStream()
                val input = socket.getInputStream()

                val headerBlock = buildString {
                    append("PUT /v1/file?storage=1&dir=%2FUploadBox&name=expect%2B1.txt HTTP/1.1\r\n")
                    append("Host: 127.0.0.1:").append(port).append("\r\n")
                    append("Authorization: Bearer ").append(token).append("\r\n")
                    append("Content-Length: ").append(payload.size).append("\r\n")
                    append("Expect: 100-continue\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(headerBlock.toByteArray(StandardCharsets.US_ASCII))
                output.flush()

                val firstResponse = readUntilHeaderEnd(input)
                assertTrue("Expected 100 Continue but got: $firstResponse", firstResponse.startsWith("HTTP/1.1 100 Continue"))

                output.write(payload)
                output.flush()

                val finalResponse = readUntilHeaderEnd(input)
                assertTrue("Expected 201 Created but got: $finalResponse", finalResponse.startsWith("HTTP/1.1 201 Created"))
            }

            val uploaded = File(root, "UploadBox/expect+1.txt")
            assertTrue(uploaded.exists())
            assertArrayEquals(payload, uploaded.readBytes())
        } finally {
            server.stop()
        }
    }

    @Test
    fun virtualMediaFoldersExposeAllTopLevelMediaDirectoriesSorted() {
        val media = listOf(
            CompanionNodeDto("m1", null, 1L, "/CustomAlbum/p1.jpg", "p1.jpg", false, 100L, null, "photo"),
            CompanionNodeDto("m2", null, 1L, "/Movies/v1.mp4", "v1.mp4", false, 200L, null, "video"),
            CompanionNodeDto("m3", null, 1L, "/Pictures/Screenshots/s1.png", "s1.png", false, 150L, null, "photo"),
            CompanionNodeDto("m4", null, 1L, "/DCIM/Camera/c1.jpg", "c1.jpg", false, 300L, null, "photo"),
        )

        val rootDirs = AndroidStorageProvider.buildVirtualMediaNodes(1L, "/", media)
        assertEquals(listOf("DCIM", "Pictures", "Movies", "CustomAlbum"), rootDirs.map { it.name })
        assertTrue(rootDirs.all { it.isDirectory })

        val picturesChildren = AndroidStorageProvider.buildVirtualMediaNodes(1L, "/Pictures", media)
        assertEquals(listOf("Screenshots"), picturesChildren.map { it.name })
        assertTrue(picturesChildren.single().isDirectory)

        val screenshotsFiles = AndroidStorageProvider.buildVirtualMediaNodes(1L, "/Pictures/Screenshots", media)
        assertEquals(listOf("s1.png"), screenshotsFiles.map { it.name })
        assertFalse(screenshotsFiles.single().isDirectory)
    }

    @Test
    fun filesystemMediaScanFindsNewestPhotosAndVideosWhileSkippingHiddenAndNomedia() {
        val root = tempFolder.newFolder("scanStorage")

        fun writeMedia(relPath: String, content: ByteArray, lastModifiedMs: Long): File {
            val target = File(root, relPath)
            target.parentFile?.mkdirs()
            target.writeBytes(content)
            target.setLastModified(lastModifiedMs)
            return target
        }

        // 合法媒体（按时间从旧到新排列）
        writeMedia("DCIM/Camera/old.jpg", byteArrayOf(1, 2, 3), 1_700_000_010_000L)
        writeMedia("CustomFolder/travel.heic", byteArrayOf(1, 2, 3), 1_700_000_020_000L)
        writeMedia("Movies/clip.mov", byteArrayOf(1, 2, 3), 1_700_000_030_000L)
        writeMedia("Pictures/Screenshots/shot.png", byteArrayOf(1, 2, 3), 1_700_000_040_000L)
        writeMedia("DCIM/Camera/new.mp4", byteArrayOf(1, 2, 3), 1_700_000_050_000L)

        // 应被忽略的目录与文件
        writeMedia("DCIM/.thumbnails/cache.jpg", byteArrayOf(9, 9), 1_700_000_090_000L)
        writeMedia("Pictures/CacheDir/.nomedia", ByteArray(0), 1_700_000_090_000L)
        writeMedia("Pictures/CacheDir/sticker.png", byteArrayOf(9, 9), 1_700_000_090_000L)
        writeMedia("Android/data/pkg/icon.jpg", byteArrayOf(9, 9), 1_700_000_090_000L)
        writeMedia("DCIM/Camera/empty.jpg", ByteArray(0), 1_700_000_090_000L)
        writeMedia("Download/.a.jpg.harmonydroid-part.1234", byteArrayOf(9, 9), 1_700_000_090_000L)

        // 按 limit = 3 应精确返回最新的 3 项并倒序排列
        val top3 = AndroidStorageProvider.scanMediaFromFilesystem(root, 1L, 3)
        assertEquals(listOf("new.mp4", "shot.png", "clip.mov"), top3.map { it.name })
        assertEquals(listOf("video", "photo", "video"), top3.map { it.kind })

        // 全量返回全部 5 项且排除隐藏 / .nomedia / Android / 0 字节 / part 文件
        val allValid = AndroidStorageProvider.scanMediaFromFilesystem(root, 1L, 100)
        assertEquals(
            listOf("new.mp4", "shot.png", "clip.mov", "travel.heic", "old.jpg"),
            allValid.map { it.name },
        )
        assertEquals(
            listOf(
                "/DCIM/Camera/new.mp4",
                "/Pictures/Screenshots/shot.png",
                "/Movies/clip.mov",
                "/CustomFolder/travel.heic",
                "/DCIM/Camera/old.jpg",
            ),
            allValid.map { it.path },
        )
        assertTrue(allValid.all { it.mediaId == null && it.id == "1:${it.path}" })
    }

    @Test
    fun httpServerAcceptsHighResPreviewThumbSizeUpTo2048() {
        val root = tempFolder.newFolder("previewSizeStorage")
        File(root, "DCIM").mkdirs()

        val memStore = InMemoryKeyValueStore()
        val trustStore = TrustStore(memStore)
        val token = trustStore.generateAuthToken()
        trustStore.addOrUpdate("mac-1", "Harmony-Mac", token)

        val provider = FakeStorageProvider(root, trustStore.deviceId)
        val server = CompanionHttpServer(trustStore = trustStore, provider = provider, preferredPort = 0)
        val port = server.start()

        try {
            val base = "http://127.0.0.1:$port"
            val r1920 = request(base, "/v1/thumb?path=%2FDCIM%2Fclip.jpg&size=1920", method = "GET", token = token)
            assertEquals(200, r1920.first)
            assertEquals(1920, provider.lastRequestedThumbSize)

            val rOversize = request(base, "/v1/thumb?path=%2FDCIM%2Fclip.jpg&size=9999", method = "GET", token = token)
            assertEquals(200, rOversize.first)
            assertEquals(2048, provider.lastRequestedThumbSize)
        } finally {
            server.stop()
        }
    }

    @Test
    fun httpServerNotifiesCallbackWhenAcceptSocketClosesUnexpectedly() {
        val root = tempFolder.newFolder("acceptStopRoot")
        val memStore = InMemoryKeyValueStore()
        val trustStore = TrustStore(memStore)
        val provider = FakeStorageProvider(root, trustStore.deviceId)

        val stoppedLatch = CountDownLatch(1)
        val callbackCalled = AtomicBoolean(false)
        val injectedSocket = AtomicReference<ServerSocket?>(null)

        val server = CompanionHttpServer(
            trustStore = trustStore,
            provider = provider,
            preferredPort = 0,
            onAcceptLoopStopped = {
                callbackCalled.set(true)
                stoppedLatch.countDown()
            },
            serverSocketFactory = {
                ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).apply {
                    reuseAddress = true
                }.also { injectedSocket.set(it) }
            },
        )
        val port = server.start()
        assertTrue(server.isAccepting)

        val healthResp = request("http://127.0.0.1:$port", "/health", method = "GET", token = null)
        assertEquals(200, healthResp.first)

        // 模拟系统意外关闭监听 Socket（而非正常调用 server.stop()）
        injectedSocket.get()?.close()
        assertTrue(
            "Expected onAcceptLoopStopped callback after unexpected socket close",
            stoppedLatch.await(2, TimeUnit.SECONDS),
        )
        assertTrue(callbackCalled.get())
        assertFalse(server.isAccepting)
        server.stop()

        // 验证正常调用 stop() 不会误触发 onAcceptLoopStopped
        val cleanLatch = CountDownLatch(1)
        val cleanCallbackCalled = AtomicBoolean(false)
        val cleanServer = CompanionHttpServer(
            trustStore = trustStore,
            provider = provider,
            preferredPort = 0,
            onAcceptLoopStopped = {
                cleanCallbackCalled.set(true)
                cleanLatch.countDown()
            },
        )
        cleanServer.start()
        assertTrue(cleanServer.isAccepting)
        cleanServer.stop()
        assertFalse(cleanServer.isAccepting)
        assertFalse(
            "Expected stop() NOT to invoke onAcceptLoopStopped",
            cleanLatch.await(300, TimeUnit.MILLISECONDS),
        )
        assertFalse(cleanCallbackCalled.get())
    }

    @Test
    fun semVerAndGitHubReleaseParserExtractsCompanionApkAndApkOnlySha256() {
        val v031 = SemVer.parse("v0.3.1")!!
        val v032 = SemVer.parse("0.3.2")!!
        val v032Beta = SemVer.parse("v0.3.2-beta.1")!!
        assertTrue(v032 > v031)
        assertTrue(v032 > v032Beta)
        assertTrue(v032Beta > v031)

        val dmgHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val apkHash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        val releaseJson = """
        [
          {
            "tag_name": "v0.9.9-draft",
            "name": "Draft",
            "draft": true,
            "prerelease": false,
            "published_at": "2026-12-02T01:00:00Z",
            "html_url": "https://github.com/HarmonyChang/harmony-droid/releases/tag/v0.9.9",
            "body": "",
            "assets": [
              {"name": "HarmonyDroid-Companion.apk", "size": 123, "browser_download_url": "https://example.com/draft.apk"}
            ]
          },
          {
            "tag_name": "v0.3.3-rc.1",
            "name": "Prerelease",
            "draft": false,
            "prerelease": true,
            "published_at": "2026-12-02T01:00:00Z",
            "html_url": "https://github.com/HarmonyChang/harmony-droid/releases/tag/v0.3.3-rc.1",
            "body": "",
            "assets": [
              {"name": "HarmonyDroid-Companion.apk", "size": 123, "browser_download_url": "https://example.com/pre.apk"}
            ]
          },
          {
            "tag_name": "v0.3.2",
            "name": "v0.3.2",
            "draft": false,
            "prerelease": false,
            "published_at": "2026-12-02T08:00:00Z",
            "html_url": "https://github.com/HarmonyChang/harmony-droid/releases/tag/v0.3.2",
            "body": "HarmonyDroid-0.3.2-arm64.dmg: $dmgHash\nHarmonyDroid-Companion.apk: $apkHash",
            "assets": [
              {"name": "HarmonyDroid-0.3.2-arm64.dmg", "size": 5200000, "browser_download_url": "https://example.com/app.dmg"},
              {"name": "HarmonyDroid-Companion.apk", "size": 3180000, "browser_download_url": "https://example.com/app.apk"},
              {"name": "HarmonyDroid-Companion.apk.sha256", "size": 90, "browser_download_url": "https://example.com/app.apk.sha256"}
            ]
          },
          {
            "tag_name": "v0.3.0",
            "name": "v0.3.0",
            "draft": false,
            "prerelease": false,
            "published_at": "2026-11-30T10:00:00Z",
            "html_url": "https://github.com/HarmonyChang/harmony-droid/releases/tag/v0.3.0",
            "body": "HarmonyDroid-0.3.0-arm64.dmg: $dmgHash",
            "assets": [
              {"name": "HarmonyDroid-Companion.apk", "size": 3156206, "browser_download_url": "https://example.com/old.apk"}
            ]
          }
        ]
        """.trimIndent()

        val parsed = CompanionUpdateManager.parseGitHubReleasesJson(releaseJson)
        assertEquals(listOf("0.3.2", "0.3.0"), parsed.map { it.versionName })
        assertEquals("https://example.com/app.apk", parsed[0].apkDownloadUrl)
        assertEquals("https://example.com/app.apk.sha256", parsed[0].sha256AssetUrl)
        assertEquals(apkHash, parsed[0].sha256Inline)
        // v0.3.0 body 只有 dmg hash 没有 apk hash，绝对不能误用 dmg hash
        assertNull(parsed[1].sha256Inline)

        assertEquals("0.3.2", CompanionUpdateManager.findNewerRelease(parsed, "0.3.1")?.versionName)
        assertNull(CompanionUpdateManager.findNewerRelease(parsed, "0.3.2"))
        assertEquals(apkHash, CompanionUpdateManager.parseSha256Text("$dmgHash  HarmonyDroid.dmg\n$apkHash  HarmonyDroid-Companion.apk"))
    }

    @Test
    fun httpServerHandlesCompanionUpdateEndpointWithAuthAndHeaders() {
        val root = tempFolder.newFolder("companionUpdateRoot")
        val memStore = InMemoryKeyValueStore()
        val trustStore = TrustStore(memStore)
        val token = trustStore.generateAuthToken()
        trustStore.addOrUpdate("mac-1", "Harmony-Mac", token)

        val provider = FakeStorageProvider(root, trustStore.deviceId)
        val server = CompanionHttpServer(trustStore = trustStore, provider = provider, preferredPort = 0)
        val port = server.start()

        try {
            val base = "http://127.0.0.1:$port"

            // 1. /v1/info 返回伴生端版本号与更新能力标识
            val infoResp = request(base, "/v1/info", method = "GET", token = token)
            assertEquals(200, infoResp.first)
            val infoJson = JSONObject(String(infoResp.second, StandardCharsets.UTF_8))
            assertEquals("0.3.1", infoJson.getString("appVersionName"))
            assertEquals(7, infoJson.getInt("appVersionCode"))
            assertTrue(infoJson.getBoolean("supportsCompanionUpdate"))

            // 2. 未授权被拒绝
            val apkBytes = "PK_FAKE_APK_PAYLOAD_123456".toByteArray(StandardCharsets.UTF_8)
            val unauth = request(base, "/v1/companion-update", method = "PUT", token = null, body = apkBytes)
            assertEquals(401, unauth.first)

            // 3. 授权后带 Expect: 100-continue 与元数据头接收并回传校验 JSON
            val expectedHash = "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5000
                val output = socket.getOutputStream()
                val input = socket.getInputStream()
                val headerBlock = buildString {
                    append("PUT /v1/companion-update HTTP/1.1\r\n")
                    append("Host: 127.0.0.1:").append(port).append("\r\n")
                    append("Authorization: Bearer ").append(token).append("\r\n")
                    append("Content-Length: ").append(apkBytes.size).append("\r\n")
                    append("X-APK-Version-Name: 0.3.2\r\n")
                    append("X-APK-Version-Code: 8\r\n")
                    append("X-APK-SHA256: ").append(expectedHash).append("\r\n")
                    append("Expect: 100-continue\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(headerBlock.toByteArray(StandardCharsets.US_ASCII))
                output.flush()

                val contResp = readUntilHeaderEnd(input)
                assertTrue("Expected 100 Continue, got: $contResp", contResp.startsWith("HTTP/1.1 100 Continue"))

                output.write(apkBytes)
                output.flush()

                val finalResp = input.readBytes().toString(StandardCharsets.UTF_8)
                assertTrue("Expected 200 OK, got: $finalResp", finalResp.startsWith("HTTP/1.1 200 OK"))
                val bodyPart = finalResp.substringAfter("\r\n\r\n")
                val stageJson = JSONObject(bodyPart)
                assertTrue(stageJson.getBoolean("ok"))
                assertEquals("0.3.2", stageJson.getString("versionName"))
                assertEquals(8, stageJson.getInt("versionCode"))
                assertEquals(expectedHash, stageJson.getString("sha256"))
                assertEquals(apkBytes.size.toLong(), stageJson.getLong("sizeBytes"))
            }
            assertArrayEquals(apkBytes, provider.lastReceivedCompanionUpdateBytes)
            assertEquals("0.3.2", provider.lastReceivedUpdateMeta?.first)
            assertEquals(8, provider.lastReceivedUpdateMeta?.second)
        } finally {
            server.stop()
        }
    }

    @Test
    fun backgroundKeepalivePolicyEvaluatesSystemAndUserConfirmationStates() {
        val restrictedDespiteConfirm = BackgroundKeepalivePolicy.evaluate(
            isIgnoringBatteryOptimizations = false,
            isBackgroundRestricted = true,
            userConfirmed = true,
        )
        assertEquals(KeepaliveState.RESTRICTED, restrictedDespiteConfirm)
        assertTrue(BackgroundKeepalivePolicy.shouldPromptUser(restrictedDespiteConfirm))
        assertFalse(BackgroundKeepalivePolicy.isSatisfied(restrictedDespiteConfirm))

        val restrictedDespiteIgnore = BackgroundKeepalivePolicy.evaluate(
            isIgnoringBatteryOptimizations = true,
            isBackgroundRestricted = true,
            userConfirmed = false,
        )
        assertEquals(KeepaliveState.RESTRICTED, restrictedDespiteIgnore)

        val systemAllowed = BackgroundKeepalivePolicy.evaluate(
            isIgnoringBatteryOptimizations = true,
            isBackgroundRestricted = false,
            userConfirmed = false,
        )
        assertEquals(KeepaliveState.SYSTEM_ALLOWED, systemAllowed)
        assertFalse(BackgroundKeepalivePolicy.shouldPromptUser(systemAllowed))
        assertTrue(BackgroundKeepalivePolicy.isSatisfied(systemAllowed))

        val userConfirmed = BackgroundKeepalivePolicy.evaluate(
            isIgnoringBatteryOptimizations = false,
            isBackgroundRestricted = false,
            userConfirmed = true,
        )
        assertEquals(KeepaliveState.USER_CONFIRMED, userConfirmed)
        assertFalse(BackgroundKeepalivePolicy.shouldPromptUser(userConfirmed))
        assertTrue(BackgroundKeepalivePolicy.isSatisfied(userConfirmed))

        val needsSetup = BackgroundKeepalivePolicy.evaluate(
            isIgnoringBatteryOptimizations = false,
            isBackgroundRestricted = false,
            userConfirmed = false,
        )
        assertEquals(KeepaliveState.NEEDS_SETUP, needsSetup)
        assertTrue(BackgroundKeepalivePolicy.shouldPromptUser(needsSetup))
        assertFalse(BackgroundKeepalivePolicy.isSatisfied(needsSetup))
    }

    @Test
    fun stagedUpdateFilenameIsUniquePerBuildAndCleanupRemovesLegacyPendingApk() {
        val f1 = CompanionUpdateManager.buildStagedApkFilename(
            source = UpdateSource.GITHUB,
            versionName = "0.4.0",
            versionCode = 9,
            sha256Hex = "f9f042e0d734124eaa4445681106afd81bd63569678e2ccbec92373bdd5ebca0",
            timestampMs = 1000L,
        )
        val f2 = CompanionUpdateManager.buildStagedApkFilename(
            source = UpdateSource.LAN_MAC,
            versionName = "0.4.0",
            versionCode = 10,
            sha256Hex = "abcdef1234567890abcdef1234567890abcdef1234567890abcdef1234567890",
            timestampMs = 2000L,
        )
        assertTrue(f1.startsWith("HarmonyDroid-Companion-") && f1.endsWith(".apk"))
        assertTrue(f2.startsWith("HarmonyDroid-Companion-") && f2.endsWith(".apk"))
        assertFalse(f1 == f2)
        assertEquals(UpdateSource.GITHUB, CompanionUpdateManager.inferSourceFromFilename(f1))
        assertEquals(UpdateSource.LAN_MAC, CompanionUpdateManager.inferSourceFromFilename(f2))
        assertEquals(
            UpdateSource.LAN_MAC,
            CompanionUpdateManager.inferSourceFromFilename("HarmonyDroid-Companion-pending.apk"),
        )

        val updatesDir = tempFolder.newFolder("updatesCleanup")
        val legacyFile = File(updatesDir, "HarmonyDroid-Companion-pending.apk").apply { writeBytes(byteArrayOf(1, 2)) }
        val oldStaged = File(updatesDir, f1).apply { writeBytes(byteArrayOf(3, 4)) }
        val newStaged = File(updatesDir, f2).apply { writeBytes(byteArrayOf(5, 6)) }

        CompanionUpdateManager.cleanupOtherStagedApks(updatesDir, keepFile = newStaged)
        assertFalse(legacyFile.exists())
        assertFalse(oldStaged.exists())
        assertTrue(newStaged.exists())
    }

    private fun readUntilHeaderEnd(input: InputStream): String {
        val buf = ByteArrayOutputStream()
        var state = 0
        while (true) {
            val b = input.read()
            if (b < 0) break
            buf.write(b)
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) {
                    return String(buf.toByteArray(), StandardCharsets.US_ASCII)
                } else if (b == '\r'.code) {
                    1
                } else {
                    0
                }
                else -> 0
            }
        }
        return String(buf.toByteArray(), StandardCharsets.US_ASCII)
    }

    private fun request(
        baseUrl: String,
        pathAndQuery: String,
        method: String,
        token: String?,
        extraHeaders: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
    ): Pair<Int, ByteArray> {
        val conn = (URL(baseUrl + pathAndQuery).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5000
            readTimeout = 5000
            if (token != null) {
                setRequestProperty("Authorization", "Bearer $token")
            }
            for ((k, v) in extraHeaders) {
                setRequestProperty(k, v)
            }
            if (body != null) {
                doOutput = true
                setFixedLengthStreamingMode(body.size)
            }
        }
        return try {
            if (body != null) {
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val data = stream?.readBytes() ?: ByteArray(0)
            code to data
        } finally {
            conn.disconnect()
        }
    }
}

private class InMemoryKeyValueStore : TrustStore.KeyValueStore {
    private val map = HashMap<String, String>()
    override fun getString(key: String): String? = map[key]
    override fun putString(key: String, value: String) {
        map[key] = value
    }
}

private class FakeStorageProvider(
    private val root: File,
    private val deviceId: String,
) : CompanionDataProvider {
    @Volatile
    var lastRequestedThumbSize: Int = 0
        private set
    @Volatile
    var lastReceivedCompanionUpdateBytes: ByteArray? = null
        private set
    @Volatile
    var lastReceivedUpdateMeta: Triple<String, Int, String?>? = null
        private set

    override fun info(): CompanionDeviceInfoDto = CompanionDeviceInfoDto(
        protocolVersion = 1,
        deviceId = deviceId,
        name = "TestPhone",
        manufacturer = "TestMfg",
        model = "TP1",
        androidVersion = "15",
        hasAllFilesAccess = true,
        storages = listOf(CompanionStorageDto(1L, "内部共享存储空间", 128_000_000_000L, 64_000_000_000L)),
        status = CompanionStatusDto(
            batteryLevel = 88,
            chargingState = "discharging",
            batteryTempCelsius = 30.2,
            networkType = "wifi",
            wifiSSID = "LabWiFi",
            ipAddress = "192.168.1.99",
            androidVersion = "15",
            connectionDetail = "伴生 App · Wi-Fi",
            updatedAtMs = 1_700_000_000_000L,
        ),
        appVersionName = "0.3.1",
        appVersionCode = 7,
        supportsCompanionUpdate = true,
    )

    override fun list(storageId: Long, dir: String): List<CompanionNodeDto> {
        val (_, targetDir) = PathSandbox.resolveInsideRoot(root, dir)
            ?: throw CompanionApiException(403, "outside")
        return targetDir.listFiles().orEmpty().map { f ->
            val p = PathSandbox.joinPosix(dir, f.name)
            CompanionNodeDto(
                id = "$storageId:$p",
                storageId = storageId,
                path = p,
                name = f.name,
                isDirectory = f.isDirectory,
                size = if (f.isDirectory) 0L else f.length(),
                modifiedMs = f.lastModified(),
                kind = if (f.isDirectory) "other" else PathSandbox.inferMediaKind(f.name),
            )
        }
    }

    override fun listMedia(storageId: Long, limit: Int): List<CompanionNodeDto> {
        val out = ArrayList<CompanionNodeDto>()
        root.walkTopDown().filter { it.isFile }.forEach { f ->
            val rel = "/" + f.relativeTo(root).path.replace(File.separatorChar, '/')
            val kind = PathSandbox.inferMediaKind(f.name)
            if (kind == "photo" || kind == "video") {
                out.add(
                    CompanionNodeDto(
                        id = "media:$kind:1",
                        mediaId = "$kind:1",
                        storageId = storageId,
                        path = rel,
                        name = f.name,
                        isDirectory = false,
                        size = f.length(),
                        modifiedMs = f.lastModified(),
                        kind = kind,
                    ),
                )
            }
        }
        return out.take(limit)
    }

    override fun thumbnail(mediaId: String?, path: String?, sizePx: Int): ByteArray? {
        lastRequestedThumbSize = sizePx
        return byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
    }

    override fun openFile(path: String): File {
        val (_, f) = PathSandbox.resolveInsideRoot(root, path) ?: throw CompanionApiException(403, "outside")
        return f
    }

    override fun saveUpload(
        storageId: Long,
        dir: String,
        name: String,
        contentLength: Long,
        input: InputStream,
    ): CompanionNodeDto {
        val (normDir, parent) = PathSandbox.resolveInsideRoot(root, dir)
            ?: throw CompanionApiException(403, "outside")
        parent.mkdirs()
        val dest = File(parent, name)
        val payload = ByteArray(contentLength.toInt())
        var offset = 0
        while (offset < payload.size) {
            val n = input.read(payload, offset, payload.size - offset)
            if (n < 0) break
            offset += n
        }
        dest.writeBytes(payload)
        val path = PathSandbox.joinPosix(normDir, name)
        return CompanionNodeDto(
            id = "$storageId:$path",
            storageId = storageId,
            path = path,
            name = name,
            isDirectory = false,
            size = dest.length(),
            modifiedMs = dest.lastModified(),
            kind = PathSandbox.inferMediaKind(name),
        )
    }

    override fun makeDirectory(storageId: Long, dir: String, name: String): String {
        val (normDir, parent) = PathSandbox.resolveInsideRoot(root, dir)
            ?: throw CompanionApiException(403, "outside")
        val target = File(parent, name)
        target.mkdirs()
        return PathSandbox.joinPosix(normDir, name)
    }

    override fun delete(path: String) {
        val (_, target) = PathSandbox.resolveInsideRoot(root, path) ?: throw CompanionApiException(403, "outside")
        target.deleteRecursively()
    }

    override fun receiveCompanionUpdate(
        versionName: String,
        versionCode: Int,
        expectedSha256: String?,
        contentLength: Long,
        input: InputStream,
    ): CompanionUpdateStageResult {
        val bytes = ByteArray(contentLength.toInt())
        var offset = 0
        while (offset < bytes.size) {
            val n = input.read(bytes, offset, bytes.size - offset)
            if (n < 0) break
            offset += n
        }
        lastReceivedCompanionUpdateBytes = bytes
        lastReceivedUpdateMeta = Triple(versionName, versionCode, expectedSha256)
        return CompanionUpdateStageResult(
            versionName = versionName.ifEmpty { "0.3.1" },
            versionCode = versionCode,
            sha256 = expectedSha256.orEmpty(),
            sizeBytes = contentLength,
        )
    }
}
