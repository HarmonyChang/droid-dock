package com.harmonydroid.companion.server

import com.harmonydroid.companion.data.TrustStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.charset.StandardCharsets

/**
 * 轻量并发 HTTP/1.1 服务端：直接基于 JDK `ServerSocket` + 协程流式传输实现，无重型依赖，避免大文件 OOM。
 */
class CompanionHttpServer(
    private val trustStore: TrustStore,
    private val provider: CompanionDataProvider,
    private val preferredPort: Int = DEFAULT_PORT,
    private val onMacAuthenticated: ((macName: String) -> Unit)? = null,
    private val onAcceptLoopStopped: ((Throwable?) -> Unit)? = null,
    private val serverSocketFactory: ((Int) -> ServerSocket)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var stopping = false
    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    var listeningPort: Int = 0
        private set

    val isAccepting: Boolean
        get() = !stopping && serverSocket?.isClosed == false

    fun start(): Int {
        if (serverSocket != null && !stopping && serverSocket?.isClosed == false) {
            return listeningPort
        }
        stopping = false
        val socket = serverSocketFactory?.invoke(preferredPort) ?: runCatching {
            ServerSocket(preferredPort, 64, InetAddress.getByName("0.0.0.0")).apply {
                reuseAddress = true
            }
        }.getOrElse {
            ServerSocket(0, 64, InetAddress.getByName("0.0.0.0")).apply {
                reuseAddress = true
            }
        }
        serverSocket = socket
        listeningPort = socket.localPort

        scope.launch {
            var unexpectedError: Throwable? = null
            try {
                while (!stopping && !socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (ex: SocketException) {
                        if (!stopping && !socket.isClosed) {
                            unexpectedError = ex
                        }
                        break
                    } catch (ex: Throwable) {
                        if (stopping || socket.isClosed) {
                            break
                        }
                        continue
                    }
                    launch {
                        handleConnection(client)
                    }
                }
            } finally {
                if (!stopping) {
                    if (serverSocket === socket) {
                        serverSocket = null
                        listeningPort = 0
                    }
                    runCatching { socket.close() }
                    onAcceptLoopStopped?.invoke(unexpectedError)
                }
            }
        }
        return listeningPort
    }

    fun stop() {
        stopping = true
        runCatching { serverSocket?.close() }
        serverSocket = null
        listeningPort = 0
        scope.cancel()
    }

    private fun handleConnection(socket: Socket) {
        runCatching {
            socket.use { conn ->
                conn.soTimeout = 60_000
                conn.tcpNoDelay = true
                val input = BufferedInputStream(conn.getInputStream(), 64 * 1024)
                val output = BufferedOutputStream(conn.getOutputStream(), 256 * 1024)

                val requestLine = readAsciiLine(input) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) {
                    writeJson(output, 400, JSONObject().put("error", "bad_request"))
                    return
                }
                val method = parts[0].uppercase()
                val rawTarget = parts[1]

                val headers = LinkedHashMap<String, String>()
                while (true) {
                    val line = readAsciiLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).trim().lowercase()
                        val value = line.substring(colon + 1).trim()
                        headers[key] = value
                    }
                }

                if (method == "GET" && rawTarget == "/health") {
                    writeJson(output, 200, JSONObject().put("ok", true))
                    return
                }

                // 所有 `/v1/*` 业务接口强制 Bearer Token 鉴权
                val authHeader = headers["authorization"].orEmpty()
                val bearer = if (authHeader.startsWith("Bearer ", ignoreCase = true)) {
                    authHeader.substring(7).trim()
                } else {
                    ""
                }
                val trustedMac = trustStore.verifyToken(bearer)
                if (trustedMac == null) {
                    writeJson(output, 401, JSONObject().put("error", "unauthorized"))
                    return
                }
                onMacAuthenticated?.invoke(trustedMac.macName)

                val qIdx = rawTarget.indexOf('?')
                val path = PathSandbox.percentDecode(if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget)
                val query = if (qIdx >= 0) PathSandbox.parseQueryParams(rawTarget.substring(qIdx + 1)) else emptyMap()

                try {
                    dispatchAuthorized(method, path, query, headers, input, output)
                } catch (ex: CompanionApiException) {
                    writeJson(output, ex.statusCode, JSONObject().put("error", ex.message))
                } catch (ex: Throwable) {
                    writeJson(output, 500, JSONObject().put("error", ex.message ?: "internal_error"))
                }
            }
        }
    }

    private fun dispatchAuthorized(
        method: String,
        path: String,
        query: Map<String, String>,
        headers: Map<String, String>,
        input: InputStream,
        output: OutputStream,
    ) {
        when {
            method == "GET" && path == "/v1/info" -> {
                writeJson(output, 200, provider.info().toJson())
            }

            method == "GET" && path == "/v1/list" -> {
                val storageId = query["storage"]?.toLongOrNull() ?: 1L
                val dir = query["dir"] ?: "/"
                val normalizedDir = PathSandbox.normalizePosixPath(dir)
                    ?: throw CompanionApiException(400, "invalid_path")
                val items = provider.list(storageId, normalizedDir)
                val body = JSONObject().apply {
                    put("storageId", storageId)
                    put("dir", normalizedDir)
                    put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
                }
                writeJson(output, 200, body)
            }

            method == "GET" && path == "/v1/media" -> {
                val storageId = query["storage"]?.toLongOrNull() ?: 1L
                val limit = (query["limit"]?.toIntOrNull() ?: 5000).coerceIn(1, 20000)
                val items = provider.listMedia(storageId, limit)
                val body = JSONObject().apply {
                    put("storageId", storageId)
                    put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
                }
                writeJson(output, 200, body)
            }

            method == "GET" && path == "/v1/thumb" -> {
                val mediaId = query["mediaId"]
                val nodePath = query["path"]
                val sizePx = (query["size"]?.toIntOrNull() ?: 320).coerceIn(64, 2048)
                val bytes = provider.thumbnail(mediaId, nodePath, sizePx)
                if (bytes == null || bytes.isEmpty()) {
                    writeJson(output, 404, JSONObject().put("error", "thumbnail_unavailable"))
                } else {
                    writeBytes(output, 200, "image/jpeg", bytes)
                }
            }

            method == "GET" && path == "/v1/file" -> {
                val nodePath = query["path"] ?: throw CompanionApiException(400, "missing_path")
                val file = provider.openFile(nodePath)
                if (!file.exists() || !file.isFile) {
                    throw CompanionApiException(404, "not_found")
                }
                streamFileResponse(file, headers["range"], output)
            }

            method == "PUT" && path == "/v1/file" -> {
                val storageId = query["storage"]?.toLongOrNull() ?: 1L
                val dir = query["dir"] ?: "/"
                val name = query["name"] ?: throw CompanionApiException(400, "missing_name")
                val contentLength = headers["content-length"]?.toLongOrNull()
                    ?: throw CompanionApiException(411, "length_required")
                if (contentLength < 0L) {
                    throw CompanionApiException(400, "invalid_content_length")
                }
                sendContinueIfExpected(headers, output)
                val created = provider.saveUpload(storageId, dir, name, contentLength, input)
                writeJson(output, 201, created.toJson())
            }

            method == "POST" && path == "/v1/mkdir" -> {
                val contentLength = headers["content-length"]?.toIntOrNull()
                    ?: throw CompanionApiException(411, "length_required")
                if (contentLength <= 0 || contentLength > 65536) {
                    throw CompanionApiException(400, "invalid_body")
                }
                sendContinueIfExpected(headers, output)
                val rawBody = readFixedBytes(input, contentLength)
                val json = runCatching { JSONObject(String(rawBody, StandardCharsets.UTF_8)) }.getOrNull()
                    ?: throw CompanionApiException(400, "invalid_json")
                val storageId = json.optLong("storageId", 1L)
                val dir = json.optString("dir", "/")
                val name = json.optString("name", "")
                val createdPath = provider.makeDirectory(storageId, dir, name)
                writeJson(output, 201, JSONObject().put("ok", true).put("path", createdPath))
            }

            method == "PUT" && path == "/v1/companion-update" -> {
                val contentLength = headers["content-length"]?.toLongOrNull()
                    ?: throw CompanionApiException(411, "length_required")
                if (contentLength <= 0L || contentLength > MAX_COMPANION_UPDATE_BYTES) {
                    throw CompanionApiException(400, "invalid_content_length")
                }
                sendContinueIfExpected(headers, output)
                val versionName = headers["x-apk-version-name"].orEmpty().trim()
                val versionCode = headers["x-apk-version-code"]?.trim()?.toIntOrNull() ?: 0
                val expectedSha = headers["x-apk-sha256"]?.trim()?.takeIf { it.isNotEmpty() }
                val staged = provider.receiveCompanionUpdate(versionName, versionCode, expectedSha, contentLength, input)
                writeJson(output, 200, staged.toJson())
            }

            method == "DELETE" && path == "/v1/file" -> {
                val nodePath = query["path"] ?: throw CompanionApiException(400, "missing_path")
                provider.delete(nodePath)
                writeJson(output, 200, JSONObject().put("ok", true))
            }

            else -> {
                writeJson(output, 404, JSONObject().put("error", "endpoint_not_found"))
            }
        }
    }

    private fun streamFileResponse(file: File, rangeHeader: String?, output: OutputStream) {
        val total = file.length()
        when (val parsed = PathSandbox.parseRangeHeader(rangeHeader, total)) {
            RangeParseResult.InvalidOrUnsatisfiable -> {
                val headerText = buildString {
                    append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                    append("Content-Range: bytes */").append(total).append("\r\n")
                    append("Content-Length: 0\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(headerText.toByteArray(StandardCharsets.US_ASCII))
                output.flush()
            }

            RangeParseResult.Absent -> {
                val headerText = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: application/octet-stream\r\n")
                    append("Content-Length: ").append(total).append("\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(headerText.toByteArray(StandardCharsets.US_ASCII))
                if (total > 0L) {
                    RandomAccessFile(file, "r").use { raf ->
                        streamRange(raf, 0L, total, output)
                    }
                }
                output.flush()
            }

            is RangeParseResult.Valid -> {
                val range = parsed.range
                val headerText = buildString {
                    append("HTTP/1.1 206 Partial Content\r\n")
                    append("Content-Type: application/octet-stream\r\n")
                    append("Content-Length: ").append(range.length).append("\r\n")
                    append("Content-Range: bytes ").append(range.start).append('-').append(range.endInclusive).append('/').append(total).append("\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(headerText.toByteArray(StandardCharsets.US_ASCII))
                RandomAccessFile(file, "r").use { raf ->
                    streamRange(raf, range.start, range.length, output)
                }
                output.flush()
            }
        }
    }

    private fun streamRange(raf: RandomAccessFile, start: Long, length: Long, output: OutputStream) {
        raf.seek(start)
        val buffer = ByteArray(256 * 1024)
        var remaining = length
        while (remaining > 0L) {
            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
            val n = raf.read(buffer, 0, toRead)
            if (n <= 0) break
            output.write(buffer, 0, n)
            remaining -= n.toLong()
        }
    }

    private fun sendContinueIfExpected(headers: Map<String, String>, output: OutputStream) {
        val expect = headers["expect"] ?: return
        if (expect.contains("100-continue", ignoreCase = true)) {
            output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
            output.flush()
        }
    }

    private fun writeJson(output: OutputStream, statusCode: Int, json: JSONObject) {
        val bytes = json.toString().toByteArray(StandardCharsets.UTF_8)
        writeBytes(output, statusCode, "application/json; charset=utf-8", bytes)
    }

    private fun writeBytes(output: OutputStream, statusCode: Int, contentType: String, payload: ByteArray) {
        val header = buildString {
            append("HTTP/1.1 ").append(statusCode).append(' ').append(reasonPhrase(statusCode)).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(payload.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(StandardCharsets.US_ASCII))
        output.write(payload)
        output.flush()
    }

    private fun reasonPhrase(code: Int): String = when (code) {
        200 -> "OK"
        201 -> "Created"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        409 -> "Conflict"
        411 -> "Length Required"
        416 -> "Range Not Satisfiable"
        else -> "Internal Server Error"
    }

    private fun readAsciiLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream(128)
        var prevWasCr = false
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (buf.size() == 0) null else String(buf.toByteArray(), StandardCharsets.UTF_8)
            }
            if (b == '\n'.code) {
                val bytes = buf.toByteArray()
                val end = if (prevWasCr && bytes.isNotEmpty() && bytes[bytes.size - 1] == '\r'.code.toByte()) {
                    bytes.size - 1
                } else {
                    bytes.size
                }
                return String(bytes, 0, end, StandardCharsets.UTF_8)
            }
            prevWasCr = (b == '\r'.code)
            buf.write(b)
            if (buf.size() > 32 * 1024) {
                throw CompanionApiException(400, "header_too_large")
            }
        }
    }

    private fun readFixedBytes(input: InputStream, count: Int): ByteArray {
        val result = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(result, offset, count - offset)
            if (n < 0) throw EOFException("unexpected_eof")
            offset += n
        }
        return result
    }

    companion object {
        const val DEFAULT_PORT = 18492
        const val MAX_COMPANION_UPDATE_BYTES = 134_217_728L
    }
}
