package com.harmonydroid.companion.server

import java.io.ByteArrayOutputStream
import java.io.File

data class HttpByteRange(
    val start: Long,
    val endInclusive: Long,
) {
    val length: Long get() = endInclusive - start + 1L
}

sealed interface RangeParseResult {
    data object Absent : RangeParseResult
    data class Valid(val range: HttpByteRange) : RangeParseResult
    data object InvalidOrUnsatisfiable : RangeParseResult
}

/**
 * 路径沙盒校验、POSIX 路径规范化、RFC 3986 URL 解码及 HTTP Range 解析工具。
 */
object PathSandbox {
    private val illegalFilenameChars = setOf('<', '>', ':', '"', '/', '\\', '|', '?', '*')

    /**
     * 规范化 POSIX 相对路径（如 `DCIM/Camera/` -> `/DCIM/Camera`）。
     * 明确拦截 `..` 与空字节等穿越分段。
     */
    fun normalizePosixPath(raw: String): String? {
        if (raw.contains('\u0000')) return null
        val trimmed = raw.trim().replace('\\', '/')
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        val segments = trimmed.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.any { it == ".." }) {
            return null
        }
        return if (segments.isEmpty()) "/" else "/" + segments.joinToString("/")
    }

    /**
     * 校验目标文件名合法性（与 Mac `PathUtils.validateAndroidFilename` 对齐）。
     */
    fun isValidFilename(name: String): Boolean {
        if (name.isEmpty() || name == "." || name == "..") return false
        return name.none { ch ->
            ch in illegalFilenameChars || ch.code < 0x20
        }
    }

    /**
     * 将 POSIX 相对路径解析到存储根目录内，并通过 canonicalPath 校验防越权。
     */
    fun resolveInsideRoot(rootDir: File, posixPath: String): Pair<String, File>? {
        val normalized = normalizePosixPath(posixPath) ?: return null
        val rootCanonical = runCatching { rootDir.canonicalFile }.getOrNull() ?: return null
        val relative = normalized.removePrefix("/")
        val candidate = if (relative.isEmpty()) rootCanonical else File(rootCanonical, relative)
        val canonicalCandidate = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        val rootPath = rootCanonical.path
        val candPath = canonicalCandidate.path
        val isInside = candPath == rootPath || candPath.startsWith(rootPath + File.separator)
        if (!isInside) return null
        return normalized to canonicalCandidate
    }

    /**
     * RFC 3986 UTF-8 百分号解码，绝不将 `+` 误转为空格。
     */
    fun percentDecode(encoded: String): String {
        if (!encoded.contains('%')) return encoded
        val out = ByteArrayOutputStream(encoded.length)
        var i = 0
        while (i < encoded.length) {
            val ch = encoded[i]
            if (ch == '%' && i + 2 < encoded.length) {
                val hi = Character.digit(encoded[i + 1], 16)
                val lo = Character.digit(encoded[i + 2], 16)
                if (hi >= 0 && lo >= 0) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            val utf8 = encoded.substring(i, i + 1).toByteArray(Charsets.UTF_8)
            out.write(utf8)
            i += 1
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /**
     * 解析 `query` 字符串，兼容多个参数、空值并保护 `+` 号。
     */
    fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eqIdx = pair.indexOf('=')
            val rawKey = if (eqIdx >= 0) pair.substring(0, eqIdx) else pair
            val rawValue = if (eqIdx >= 0) pair.substring(eqIdx + 1) else ""
            val key = percentDecode(rawKey)
            val value = percentDecode(rawValue)
            if (key.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }

    /**
     * 解析 HTTP `Range: bytes=start-end`（或 `bytes=start-`）。
     */
    fun parseRangeHeader(headerValue: String?, totalLength: Long): RangeParseResult {
        if (headerValue.isNullOrBlank()) return RangeParseResult.Absent
        if (totalLength <= 0L) return RangeParseResult.InvalidOrUnsatisfiable
        val trimmed = headerValue.trim()
        if (!trimmed.startsWith("bytes=", ignoreCase = true)) {
            return RangeParseResult.InvalidOrUnsatisfiable
        }
        val spec = trimmed.substring(6).trim()
        if (spec.contains(',')) {
            return RangeParseResult.InvalidOrUnsatisfiable
        }
        val dashIdx = spec.indexOf('-')
        if (dashIdx < 0) return RangeParseResult.InvalidOrUnsatisfiable
        val startStr = spec.substring(0, dashIdx).trim()
        val endStr = spec.substring(dashIdx + 1).trim()
        return if (startStr.isEmpty()) {
            // 后缀区间 `bytes=-N`
            val suffix = endStr.toLongOrNull() ?: return RangeParseResult.InvalidOrUnsatisfiable
            if (suffix <= 0L) return RangeParseResult.InvalidOrUnsatisfiable
            val start = (totalLength - suffix).coerceAtLeast(0L)
            RangeParseResult.Valid(HttpByteRange(start, totalLength - 1L))
        } else {
            val start = startStr.toLongOrNull() ?: return RangeParseResult.InvalidOrUnsatisfiable
            if (start < 0L || start >= totalLength) return RangeParseResult.InvalidOrUnsatisfiable
            val end = if (endStr.isEmpty()) {
                totalLength - 1L
            } else {
                val parsedEnd = endStr.toLongOrNull() ?: return RangeParseResult.InvalidOrUnsatisfiable
                if (parsedEnd < start) return RangeParseResult.InvalidOrUnsatisfiable
                minOf(parsedEnd, totalLength - 1L)
            }
            RangeParseResult.Valid(HttpByteRange(start, end))
        }
    }

    fun inferMediaKind(filename: String): String {
        val ext = filename.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "dng", "raw", "bmp", "tiff", "tif" -> "photo"
            "mp4", "mov", "m4v", "mkv", "avi", "webm", "3gp" -> "video"
            "mp3", "m4a", "flac", "wav", "aac", "ogg", "opus" -> "audio"
            "pdf", "txt", "md", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv", "json", "xml", "zip", "apk" -> "document"
            else -> "other"
        }
    }

    fun joinPosix(dir: String, name: String): String {
        val norm = normalizePosixPath(dir) ?: "/"
        return if (norm == "/") "/$name" else "$norm/$name"
    }
}
