package com.droiddock.companion

import com.droiddock.companion.data.TrustStore
import com.droiddock.companion.server.AndroidStorageProvider
import com.droiddock.companion.server.CompanionApiException
import com.droiddock.companion.server.CompanionDataProvider
import com.droiddock.companion.server.CompanionDeviceInfoDto
import com.droiddock.companion.server.CompanionHttpServer
import com.droiddock.companion.server.CompanionNodeDto
import com.droiddock.companion.server.CompanionStatusDto
import com.droiddock.companion.server.CompanionStorageDto
import com.droiddock.companion.server.PathSandbox
import com.droiddock.companion.server.RangeParseResult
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
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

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

            val uploadPayload = "Hello DroidDock+".toByteArray(StandardCharsets.UTF_8)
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

    override fun thumbnail(mediaId: String?, path: String?, sizePx: Int): ByteArray? =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())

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
}
