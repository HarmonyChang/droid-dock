package com.harmonydroid.companion.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.harmonydroid.companion.BuildConfig
import com.harmonydroid.companion.R
import com.harmonydroid.companion.server.CompanionApiException
import com.harmonydroid.companion.server.CompanionUpdateStageResult
import com.harmonydroid.companion.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 语义化版本号解析与比较（与 Mac 端 `SemanticVersion` 保持一致）。
 */
data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String? = null,
) : Comparable<SemVer> {

    fun normalizedString(): String {
        val base = "$major.$minor.$patch"
        return preRelease?.let { "$base-$it" } ?: base
    }

    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        return when {
            preRelease == null && other.preRelease == null -> 0
            preRelease != null && other.preRelease == null -> -1
            preRelease == null && other.preRelease != null -> 1
            else -> comparePreRelease(preRelease.orEmpty(), other.preRelease.orEmpty())
        }
    }

    companion object {
        fun parse(raw: String?): SemVer? {
            var cleaned = raw?.trim().orEmpty()
            if (cleaned.startsWith("v") || cleaned.startsWith("V")) {
                cleaned = cleaned.substring(1)
            }
            val plusIdx = cleaned.indexOf('+')
            if (plusIdx >= 0) {
                cleaned = cleaned.substring(0, plusIdx)
            }
            if (cleaned.isEmpty()) return null

            val dashIdx = cleaned.indexOf('-')
            val corePart = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
            val prePart = if (dashIdx >= 0) cleaned.substring(dashIdx + 1).ifEmpty { null } else null

            val parts = corePart.split('.')
            if (parts.size !in 1..3) return null
            val nums = ArrayList<Int>(parts.size)
            for (token in parts) {
                val parsed = token.toIntOrNull() ?: return null
                if (parsed < 0) return null
                nums.add(parsed)
            }
            return SemVer(
                major = nums[0],
                minor = nums.getOrElse(1) { 0 },
                patch = nums.getOrElse(2) { 0 },
                preRelease = prePart,
            )
        }

        private fun comparePreRelease(lhs: String, rhs: String): Int {
            val lParts = lhs.split('.').filter { it.isNotEmpty() }
            val rParts = rhs.split('.').filter { it.isNotEmpty() }
            val count = maxOf(lParts.size, rParts.size)
            for (i in 0 until count) {
                if (i >= lParts.size) return -1
                if (i >= rParts.size) return 1
                val lt = lParts[i]
                val rt = rParts[i]
                val ln = lt.toIntOrNull()
                val rn = rt.toIntOrNull()
                val cmp = if (ln != null && rn != null) {
                    ln.compareTo(rn)
                } else {
                    lt.compareTo(rt)
                }
                if (cmp != 0) return cmp
            }
            return 0
        }
    }
}

data class CompanionRemoteRelease(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseDate: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val sha256AssetUrl: String?,
    val sha256Inline: String?,
)

enum class UpdateSource {
    GITHUB,
    LAN_MAC,
}

sealed interface CompanionUpdateState {
    data object Idle : CompanionUpdateState
    data object Checking : CompanionUpdateState
    data class UpToDate(val latestVersion: String, val note: String? = null) : CompanionUpdateState
    data class Available(val release: CompanionRemoteRelease) : CompanionUpdateState
    data class Downloading(
        val versionName: String,
        val progress: Float,
        val receivedBytes: Long,
        val totalBytes: Long,
    ) : CompanionUpdateState

    data class ReadyToInstall(
        val apkPath: String,
        val versionName: String,
        val versionCode: Int,
        val source: UpdateSource,
        val releaseNotes: String? = null,
    ) : CompanionUpdateState

    data class Error(val message: String) : CompanionUpdateState
}

enum class InstallLaunchResult {
    LAUNCHED,
    NEED_UNKNOWN_SOURCES_PERMISSION,
    FAILED,
}

/**
 * Android 伴生端双通道更新管理器：
 * 1) 独立从 GitHub Releases 检查、下载与校验 `HarmonyDroid-Companion.apk`；
 * 2) 接收同局域网 Mac 通过 `PUT /v1/companion-update` 推送的内置新版 APK 并校验；
 * 3) 通过 `FileProvider` 安全调起系统应用安装器完成一键覆盖升级。
 */
object CompanionUpdateManager {
    const val GITHUB_RELEASES_API = "https://api.github.com/repos/HarmonyChang/harmony-droid/releases?per_page=10"
    const val GITHUB_RELEASES_PAGE = "https://github.com/HarmonyChang/harmony-droid/releases"
    const val EXTRA_TRIGGER_INSTALL_UPDATE = "com.harmonydroid.companion.extra.TRIGGER_INSTALL_UPDATE"
    const val UPDATE_CHANNEL_ID = "harmonydroid_companion_updates"
    const val UPDATE_NOTIFICATION_ID = 4202
    private const val AUTO_CHECK_COOLDOWN_MS = 6L * 3600L * 1000L
    private const val PREFS_NAME = "harmonydroid_companion_update"
    private const val KEY_LAST_CHECKED_MS = "last_checked_ms"
    private const val UPDATES_SUBDIR = "updates"
    private const val STAGED_APK_PREFIX = "HarmonyDroid-Companion-"
    private const val MAX_APK_SIZE_BYTES = 134_217_728L

    private val hexDigestRegex = Regex("\\b([0-9a-fA-F]{64})\\b")

    private val _state = MutableStateFlow<CompanionUpdateState>(CompanionUpdateState.Idle)
    val state: StateFlow<CompanionUpdateState> = _state.asStateFlow()

    fun parseGitHubReleasesJson(rawJson: String): List<CompanionRemoteRelease> {
        val array = runCatching { JSONArray(rawJson) }.getOrNull() ?: return emptyList()
        val results = ArrayList<CompanionRemoteRelease>(array.length())

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) {
                continue
            }
            val tagName = obj.optString("tag_name").trim()
            val semVer = SemVer.parse(tagName) ?: continue
            val versionName = semVer.normalizedString()

            val assets = obj.optJSONArray("assets") ?: continue
            var preferredApk: Triple<String, String, Long>? = null
            var fallbackApk: Triple<String, String, Long>? = null
            val shaAssets = HashMap<String, String>()

            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                val assetName = asset.optString("name").trim()
                val downloadUrl = asset.optString("browser_download_url").trim()
                if (assetName.isEmpty() || downloadUrl.isEmpty()) continue

                val lower = assetName.lowercase()
                val size = asset.optLong("size", 0L).coerceAtLeast(0L)
                if (lower == "harmonydroid-companion.apk") {
                    preferredApk = Triple(assetName, downloadUrl, size)
                } else if (lower.endsWith(".apk") && fallbackApk == null) {
                    fallbackApk = Triple(assetName, downloadUrl, size)
                } else if (lower.endsWith(".sha256")) {
                    shaAssets[lower] = downloadUrl
                }
            }

            val apkAsset = preferredApk ?: fallbackApk ?: continue
            val expectedShaName = "${apkAsset.first.lowercase()}.sha256"
            val shaAssetUrl = shaAssets[expectedShaName]

            val title = obj.optString("name").trim().ifEmpty { "v$versionName" }
            val publishedAt = obj.optString("published_at").trim().let {
                if (it.length >= 10) it.substring(0, 10) else ""
            }
            val body = obj.optString("body").trim()
            val htmlUrl = obj.optString("html_url").trim().ifEmpty { GITHUB_RELEASES_PAGE }
            val inlineSha = extractApkInlineSha256(body, apkAsset.first)

            results.add(
                CompanionRemoteRelease(
                    tagName = tagName,
                    versionName = versionName,
                    title = title,
                    releaseDate = publishedAt,
                    releaseNotes = body,
                    htmlUrl = htmlUrl,
                    apkDownloadUrl = apkAsset.second,
                    apkSizeBytes = apkAsset.third,
                    sha256AssetUrl = shaAssetUrl,
                    sha256Inline = inlineSha,
                ),
            )
        }

        return results.sortedWith { lhs, rhs ->
            val lv = SemVer.parse(lhs.versionName)
            val rv = SemVer.parse(rhs.versionName)
            when {
                lv != null && rv != null -> rv.compareTo(lv)
                lv != null -> -1
                rv != null -> 1
                else -> rhs.versionName.compareTo(lhs.versionName)
            }
        }
    }

    fun findNewerRelease(
        releases: List<CompanionRemoteRelease>,
        currentVersionName: String,
    ): CompanionRemoteRelease? {
        val current = SemVer.parse(currentVersionName) ?: return null
        return releases.firstOrNull { candidate ->
            val candidateVer = SemVer.parse(candidate.versionName) ?: return@firstOrNull false
            candidateVer > current
        }
    }

    fun parseSha256Text(text: String): String? {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty()) return null
        val apkLine = lines.firstOrNull { line ->
            line.contains(".apk", ignoreCase = true) && !line.contains(".dmg", ignoreCase = true)
        }
        val targetLine = apkLine ?: lines.firstOrNull { !it.contains(".dmg", ignoreCase = true) } ?: lines.first()
        return hexDigestRegex.find(targetLine)?.groupValues?.getOrNull(1)?.lowercase()
    }

    private fun extractApkInlineSha256(body: String, apkFilename: String): String? {
        if (body.isEmpty()) return null
        val specificName = apkFilename.lowercase()
        val lines = body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val specificLine = lines.firstOrNull { line ->
            val lower = line.lowercase()
            lower.contains(specificName) && !lower.contains(".dmg") && hexDigestRegex.containsMatchIn(line)
        }
        if (specificLine != null) {
            return hexDigestRegex.find(specificLine)?.groupValues?.getOrNull(1)?.lowercase()
        }
        val genericApkLine = lines.firstOrNull { line ->
            val lower = line.lowercase()
            lower.contains(".apk") && !lower.contains(".dmg") && hexDigestRegex.containsMatchIn(line)
        } ?: return null
        return hexDigestRegex.find(genericApkLine)?.groupValues?.getOrNull(1)?.lowercase()
    }

    internal fun buildStagedApkFilename(
        source: UpdateSource,
        versionName: String,
        versionCode: Int,
        sha256Hex: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): String {
        val sourceTag = if (source == UpdateSource.GITHUB) "gh" else "lan"
        val safeVer = versionName.trim().replace(Regex("[^0-9A-Za-z._-]"), "_").ifEmpty { "unknown" }
        val shortSha = sha256Hex.trim().lowercase().take(8).ifEmpty { "nohash" }
        return "${STAGED_APK_PREFIX}${sourceTag}-v${safeVer}-b${versionCode}-${shortSha}-${timestampMs}.apk"
    }

    internal fun inferSourceFromFilename(filename: String): UpdateSource {
        return if (filename.contains("-gh-")) UpdateSource.GITHUB else UpdateSource.LAN_MAC
    }

    internal fun cleanupOtherStagedApks(updatesDir: File, keepFile: File?) {
        val keepPath = keepFile?.absolutePath
        updatesDir.listFiles()?.forEach { child ->
            if (child.isFile &&
                child.name.startsWith(STAGED_APK_PREFIX) &&
                child.name.endsWith(".apk") &&
                child.absolutePath != keepPath
            ) {
                runCatching { child.delete() }
            }
        }
    }

    fun clearStagedUpdateIfObsolete(context: Context) {
        val appContext = context.applicationContext
        val updatesDir = File(appContext.cacheDir, UPDATES_SUBDIR)
        if (!updatesDir.exists()) {
            if (_state.value is CompanionUpdateState.ReadyToInstall) {
                _state.value = CompanionUpdateState.Idle
            }
            return
        }

        val candidates = updatesDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith(STAGED_APK_PREFIX) && it.name.endsWith(".apk") }
            .orEmpty()
        if (candidates.isEmpty()) {
            if (_state.value is CompanionUpdateState.ReadyToInstall) {
                _state.value = CompanionUpdateState.Idle
            }
            return
        }

        val validCandidates = ArrayList<Pair<File, Triple<String, Int, String>>>()
        for (file in candidates) {
            val parsed = parsePackageArchiveInfo(appContext, file.absolutePath)
            if (parsed == null || parsed.first != appContext.packageName || parsed.second <= BuildConfig.VERSION_CODE) {
                runCatching { file.delete() }
            } else {
                validCandidates.add(file to parsed)
            }
        }

        if (validCandidates.isEmpty()) {
            if (_state.value is CompanionUpdateState.ReadyToInstall) {
                _state.value = CompanionUpdateState.Idle
            }
            return
        }

        val best = validCandidates.maxWith(
            compareBy<Pair<File, Triple<String, Int, String>>>({ it.second.second }, { it.first.lastModified() }),
        )
        cleanupOtherStagedApks(updatesDir, keepFile = best.first)

        if (_state.value is CompanionUpdateState.Idle) {
            val source = inferSourceFromFilename(best.first.name)
            _state.value = CompanionUpdateState.ReadyToInstall(
                apkPath = best.first.absolutePath,
                versionName = best.second.third.ifEmpty { BuildConfig.VERSION_NAME },
                versionCode = best.second.second,
                source = source,
                releaseNotes = if (source == UpdateSource.GITHUB) {
                    "已下载并校验待安装的新版伴生安装包"
                } else {
                    "已就绪待安装的新版伴生安装包"
                },
            )
        }
    }

    suspend fun checkGitHubUpdates(context: Context, userInitiated: Boolean) {
        val appContext = context.applicationContext
        val currentState = _state.value
        if (currentState is CompanionUpdateState.Checking || currentState is CompanionUpdateState.Downloading) {
            return
        }
        if (!userInitiated && currentState is CompanionUpdateState.ReadyToInstall) {
            return
        }
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!userInitiated) {
            val lastChecked = prefs.getLong(KEY_LAST_CHECKED_MS, 0L)
            if (System.currentTimeMillis() - lastChecked < AUTO_CHECK_COOLDOWN_MS) {
                return
            }
        } else {
            _state.value = CompanionUpdateState.Checking
        }

        withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(GITHUB_RELEASES_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12_000
                    readTimeout = 12_000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                    setRequestProperty("User-Agent", "HarmonyDroid-Companion/${BuildConfig.VERSION_NAME}")
                }
                val code = conn.responseCode
                if (code == 404) {
                    prefs.edit().putLong(KEY_LAST_CHECKED_MS, System.currentTimeMillis()).apply()
                    if (userInitiated) {
                        _state.value = CompanionUpdateState.UpToDate(
                            latestVersion = BuildConfig.VERSION_NAME,
                            note = "GitHub Releases 暂未发布带伴生安装包的线上版本",
                        )
                    }
                    return@withContext
                }
                if (code == 403) {
                    _state.value = if (userInitiated) {
                        CompanionUpdateState.Error("GitHub 接口访问受限（HTTP 403），请稍后再试或访问 Releases 页面。")
                    } else {
                        CompanionUpdateState.Idle
                    }
                    return@withContext
                }
                if (code !in 200..299) {
                    _state.value = if (userInitiated) {
                        CompanionUpdateState.Error("检查更新失败（HTTP $code）")
                    } else {
                        CompanionUpdateState.Idle
                    }
                    return@withContext
                }

                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                prefs.edit().putLong(KEY_LAST_CHECKED_MS, System.currentTimeMillis()).apply()

                val releases = parseGitHubReleasesJson(body)
                val newer = findNewerRelease(releases, BuildConfig.VERSION_NAME)
                if (newer != null) {
                    _state.value = CompanionUpdateState.Available(newer)
                } else {
                    val latest = releases.firstOrNull()?.versionName ?: BuildConfig.VERSION_NAME
                    if (userInitiated) {
                        val note = if (releases.isEmpty()) {
                            "线上暂未发布包含 APK 资产的正式版本，当前 v${BuildConfig.VERSION_NAME} 已为最新。"
                        } else {
                            null
                        }
                        _state.value = CompanionUpdateState.UpToDate(latestVersion = latest, note = note)
                    }
                }
            } catch (ex: Throwable) {
                if (userInitiated) {
                    _state.value = CompanionUpdateState.Error(ex.message ?: "检查更新失败，请检查网络连接")
                }
            } finally {
                conn?.disconnect()
            }
        }
    }

    suspend fun downloadGitHubRelease(context: Context, release: CompanionRemoteRelease) {
        val appContext = context.applicationContext
        if (_state.value is CompanionUpdateState.Downloading) return

        val updatesDir = File(appContext.cacheDir, UPDATES_SUBDIR).apply { mkdirs() }
        val partFile = File(updatesDir, "HarmonyDroid-Companion-github.apk.part")
        _state.value = CompanionUpdateState.Downloading(
            versionName = release.versionName,
            progress = 0f,
            receivedBytes = 0L,
            totalBytes = release.apkSizeBytes.coerceAtLeast(0L),
        )

        withContext(Dispatchers.IO) {
            try {
                runCatching { partFile.delete() }
                val expectedSha = resolveExpectedSha256(release)
                val (computedSha, totalBytes) = downloadFileWithRedirects(
                    initialUrl = release.apkDownloadUrl,
                    destFile = partFile,
                    expectedTotalBytes = release.apkSizeBytes,
                ) { received, total ->
                    val ratio = if (total > 0L) (received.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
                    _state.value = CompanionUpdateState.Downloading(
                        versionName = release.versionName,
                        progress = ratio,
                        receivedBytes = received,
                        totalBytes = total,
                    )
                }

                if (expectedSha != null && !computedSha.equals(expectedSha, ignoreCase = true)) {
                    runCatching { partFile.delete() }
                    _state.value = CompanionUpdateState.Error("安装包 SHA-256 校验失败，请重试")
                    return@withContext
                }

                val parsed = parsePackageArchiveInfo(appContext, partFile.absolutePath)
                if (parsed == null || parsed.first != appContext.packageName || parsed.second <= 0 || totalBytes <= 0L) {
                    runCatching { partFile.delete() }
                    _state.value = CompanionUpdateState.Error("下载的文件不是有效的 HarmonyDroid 伴生安装包")
                    return@withContext
                }
                if (parsed.second <= BuildConfig.VERSION_CODE) {
                    runCatching { partFile.delete() }
                    _state.value = CompanionUpdateState.Error(
                        "下载的安装包构建号（Build ${parsed.second}）不高于当前版本（Build ${BuildConfig.VERSION_CODE}）",
                    )
                    return@withContext
                }

                val resolvedVersionName = parsed.third.ifEmpty { release.versionName }
                val targetFile = File(
                    updatesDir,
                    buildStagedApkFilename(
                        source = UpdateSource.GITHUB,
                        versionName = resolvedVersionName,
                        versionCode = parsed.second,
                        sha256Hex = computedSha,
                    ),
                )
                moveFileAtomically(partFile, targetFile)
                cleanupOtherStagedApks(updatesDir, keepFile = targetFile)
                _state.value = CompanionUpdateState.ReadyToInstall(
                    apkPath = targetFile.absolutePath,
                    versionName = resolvedVersionName,
                    versionCode = parsed.second,
                    source = UpdateSource.GITHUB,
                    releaseNotes = release.releaseNotes.ifEmpty { null },
                )
            } catch (ex: Throwable) {
                runCatching { partFile.delete() }
                _state.value = CompanionUpdateState.Error(ex.message ?: "下载安装包失败")
            }
        }
    }

    fun stageLanUpdateFromStream(
        context: Context,
        versionName: String,
        versionCode: Int,
        expectedSha256: String?,
        contentLength: Long,
        input: InputStream,
    ): CompanionUpdateStageResult {
        if (contentLength <= 0L || contentLength > MAX_APK_SIZE_BYTES) {
            throw CompanionApiException(400, "invalid_content_length")
        }
        val appContext = context.applicationContext
        val updatesDir = File(appContext.cacheDir, UPDATES_SUBDIR).apply { mkdirs() }
        val partFile = File(updatesDir, "HarmonyDroid-Companion-lan.apk.part")
        runCatching { partFile.delete() }

        val computedSha = try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var remaining = contentLength
            FileOutputStream(partFile).use { fos ->
                while (remaining > 0L) {
                    val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                    val n = input.read(buffer, 0, toRead)
                    if (n < 0) throw EOFException("unexpected_eof")
                    fos.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    remaining -= n.toLong()
                }
                fos.flush()
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (ex: CompanionApiException) {
            runCatching { partFile.delete() }
            throw ex
        } catch (_: EOFException) {
            runCatching { partFile.delete() }
            throw CompanionApiException(400, "unexpected_eof")
        } catch (ex: Throwable) {
            runCatching { partFile.delete() }
            throw CompanionApiException(500, ex.message ?: "stage_failed")
        }

        val cleanExpectedSha = expectedSha256?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (cleanExpectedSha != null && !computedSha.equals(cleanExpectedSha, ignoreCase = true)) {
            runCatching { partFile.delete() }
            throw CompanionApiException(400, "sha256_mismatch")
        }

        val parsed = parsePackageArchiveInfo(appContext, partFile.absolutePath)
        if (parsed == null || parsed.first != appContext.packageName) {
            runCatching { partFile.delete() }
            throw CompanionApiException(400, "invalid_apk_package")
        }

        val resolvedVersionCode = if (parsed.second > 0) parsed.second else versionCode
        val resolvedVersionName = parsed.third.ifEmpty { versionName.ifEmpty { BuildConfig.VERSION_NAME } }
        val targetFile = File(
            updatesDir,
            buildStagedApkFilename(
                source = UpdateSource.LAN_MAC,
                versionName = resolvedVersionName,
                versionCode = resolvedVersionCode,
                sha256Hex = computedSha,
            ),
        )
        moveFileAtomically(partFile, targetFile)
        cleanupOtherStagedApks(updatesDir, keepFile = targetFile)

        _state.value = CompanionUpdateState.ReadyToInstall(
            apkPath = targetFile.absolutePath,
            versionName = resolvedVersionName,
            versionCode = resolvedVersionCode,
            source = UpdateSource.LAN_MAC,
            releaseNotes = "来自同局域网 Mac 推送的最新伴生安装包",
        )
        postLanUpdateNotification(appContext, resolvedVersionName, resolvedVersionCode)

        return CompanionUpdateStageResult(
            versionName = resolvedVersionName,
            versionCode = resolvedVersionCode,
            sha256 = computedSha,
            sizeBytes = contentLength,
        )
    }

    fun launchSystemInstaller(context: Context, apkFile: File): InstallLaunchResult {
        if (!apkFile.exists() || !apkFile.isFile) {
            _state.value = CompanionUpdateState.Error("更新包不存在，请重新获取")
            return InstallLaunchResult.FAILED
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching {
                context.startActivity(settingsIntent)
                InstallLaunchResult.NEED_UNKNOWN_SOURCES_PERMISSION
            }.getOrElse { err ->
                _state.value = CompanionUpdateState.Error(err.message ?: "无法打开「允许安装未知应用」设置页")
                InstallLaunchResult.FAILED
            }
        }

        return runCatching {
            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                clipData = ClipData.newRawUri("", apkUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            InstallLaunchResult.LAUNCHED
        }.getOrElse { err ->
            _state.value = CompanionUpdateState.Error(err.message ?: "无法调起系统安装器")
            InstallLaunchResult.FAILED
        }
    }

    fun openGitHubReleasesInBrowser(context: Context, url: String = GITHUB_RELEASES_PAGE) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    private fun resolveExpectedSha256(release: CompanionRemoteRelease): String? {
        release.sha256Inline?.let { return it }
        val shaUrl = release.sha256AssetUrl ?: return null
        return runCatching {
            val conn = openFollowingRedirects(shaUrl, maxRedirects = 5)
            try {
                if (conn.responseCode in 200..299) {
                    val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    parseSha256Text(text)
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun downloadFileWithRedirects(
        initialUrl: String,
        destFile: File,
        expectedTotalBytes: Long,
        onProgress: (receivedBytes: Long, totalBytes: Long) -> Unit,
    ): Pair<String, Long> {
        val conn = openFollowingRedirects(initialUrl, maxRedirects = 5)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("下载失败（HTTP $code）")
            }
            val headerLen = conn.contentLengthLong
            val totalBytes = if (headerLen > 0L) headerLen else expectedTotalBytes.coerceAtLeast(0L)
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var received = 0L
            var lastReportedBytes = 0L
            var lastReportTimeMs = 0L

            conn.inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        received += n.toLong()
                        val now = System.currentTimeMillis()
                        if (received - lastReportedBytes >= 128 * 1024 || now - lastReportTimeMs >= 100L) {
                            lastReportedBytes = received
                            lastReportTimeMs = now
                            onProgress(received, maxOf(totalBytes, received))
                        }
                    }
                    output.flush()
                }
            }
            onProgress(received, maxOf(totalBytes, received))
            val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
            return shaHex to received
        } finally {
            conn.disconnect()
        }
    }

    private fun openFollowingRedirects(initialUrl: String, maxRedirects: Int): HttpURLConnection {
        var currentUrl = initialUrl
        for (hop in 0..maxRedirects) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "HarmonyDroid-Companion/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")?.trim()
                conn.disconnect()
                if (location.isNullOrEmpty()) {
                    throw IllegalStateException("下载重定向地址为空")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
                continue
            }
            return conn
        }
        throw IllegalStateException("下载重定向次数过多")
    }

    private fun parsePackageArchiveInfo(context: Context, apkPath: String): Triple<String, Int, String>? {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkPath, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkPath, 0)
        } ?: return null
        val pkgName = info.packageName?.takeIf { it.isNotEmpty() } ?: return null
        val versionCode = PackageInfoCompat.getLongVersionCode(info).toInt()
        val versionName = info.versionName.orEmpty()
        return Triple(pkgName, versionCode, versionName)
    }

    private fun moveFileAtomically(source: File, target: File) {
        if (target.exists()) {
            target.delete()
        }
        if (!source.renameTo(target)) {
            source.inputStream().use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output)
                    output.flush()
                }
            }
            runCatching { source.delete() }
        }
    }

    private fun postLanUpdateNotification(context: Context, versionName: String, versionCode: Int) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(UPDATE_CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    UPDATE_CHANNEL_ID,
                    "HarmonyDroid 伴生端更新",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "局域网 Mac 推送新版伴生安装包时提醒安装"
                }
                nm.createNotificationChannel(channel)
            }
            val openIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(EXTRA_TRIGGER_INSTALL_UPDATE, true)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                4202,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_qs_tile)
                .setContentTitle("收到新版 HarmonyDroid 无线伴侣")
                .setContentText("v$versionName (Build $versionCode) 已传输并校验完成，点击立即安装")
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pendingIntent)
                .build()
            nm.notify(UPDATE_NOTIFICATION_ID, notification)
        }
    }
}
