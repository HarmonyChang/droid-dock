package com.droiddock.companion.server

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.media.ThumbnailUtils
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.TelephonyManager
import android.util.Size
import androidx.core.content.ContextCompat
import com.droiddock.companion.data.TrustStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Android 真机存储与媒体提供方：对接内部共享存储、MediaStore 硬件缩略图与电量/网络状态采集。
 */
class AndroidStorageProvider(
    private val context: Context,
    private val trustStore: TrustStore,
) : CompanionDataProvider {

    private val storageRoot: File
        get() = Environment.getExternalStorageDirectory()

    override fun info(): CompanionDeviceInfoDto {
        val root = storageRoot
        val storageDto = runCatching {
            val stat = StatFs(root.path)
            CompanionStorageDto(
                id = 1L,
                name = "内部共享存储空间",
                totalBytes = stat.totalBytes,
                freeBytes = stat.availableBytes,
            )
        }.getOrElse {
            CompanionStorageDto(id = 1L, name = "内部共享存储空间", totalBytes = 0L, freeBytes = 0L)
        }

        val friendly = friendlyDeviceName()
        return CompanionDeviceInfoDto(
            protocolVersion = 1,
            deviceId = trustStore.deviceId,
            name = friendly,
            manufacturer = Build.MANUFACTURER.orEmpty().ifEmpty { "Android" },
            model = Build.MODEL.orEmpty().ifEmpty { "Android" },
            androidVersion = Build.VERSION.RELEASE.orEmpty().ifEmpty { "Android" },
            hasAllFilesAccess = hasAllFilesPermission(context),
            storages = listOf(storageDto),
            status = collectDeviceStatus(),
        )
    }

    override fun list(storageId: Long, dir: String): List<CompanionNodeDto> {
        if (storageId != 1L) throw CompanionApiException(404, "storage_not_found")
        val normalizedDir = PathSandbox.normalizePosixPath(dir)
            ?: throw CompanionApiException(400, "invalid_path")

        if (!hasAllFilesPermission(context)) {
            return listVirtualMediaFolders(storageId, normalizedDir)
        }

        val (_, targetDir) = PathSandbox.resolveInsideRoot(storageRoot, normalizedDir)
            ?: throw CompanionApiException(403, "path_outside_root")
        if (!targetDir.exists() || !targetDir.isDirectory) {
            throw CompanionApiException(404, "directory_not_found")
        }

        val children = targetDir.listFiles()?.filter { !it.name.startsWith(".") }.orEmpty()
        val nodes = children.map { child ->
            val childPosix = PathSandbox.joinPosix(normalizedDir, child.name)
            val isDir = child.isDirectory
            CompanionNodeDto(
                id = "$storageId:$childPosix",
                mediaId = null,
                storageId = storageId,
                path = childPosix,
                name = child.name,
                isDirectory = isDir,
                size = if (isDir) 0L else child.length(),
                modifiedMs = child.lastModified().takeIf { it > 0L },
                kind = if (isDir) "other" else PathSandbox.inferMediaKind(child.name),
            )
        }

        return nodes.sortedWith { lhs, rhs ->
            if (lhs.isDirectory != rhs.isDirectory) {
                return@sortedWith if (lhs.isDirectory) -1 else 1
            }
            if (normalizedDir == "/" && lhs.isDirectory && rhs.isDirectory) {
                val lRank = PRIORITY_ROOT_FOLDERS.indexOf(lhs.name).let { if (it >= 0) it else Int.MAX_VALUE }
                val rRank = PRIORITY_ROOT_FOLDERS.indexOf(rhs.name).let { if (it >= 0) it else Int.MAX_VALUE }
                if (lRank != rRank) {
                    return@sortedWith lRank.compareTo(rRank)
                }
            }
            lhs.name.compareTo(rhs.name, ignoreCase = true)
        }
    }

    override fun listMedia(storageId: Long, limit: Int): List<CompanionNodeDto> {
        if (storageId != 1L) throw CompanionApiException(404, "storage_not_found")
        if (!hasAnyMediaPermission(context)) {
            return emptyList()
        }

        val rootCanonical = runCatching { storageRoot.canonicalPath }.getOrDefault(storageRoot.path)
        val combined = ArrayList<CompanionNodeDto>(minOf(limit, 1024))
        queryMediaTable(
            isVideo = false,
            storageId = storageId,
            rootCanonical = rootCanonical,
            limit = limit,
            out = combined,
        )
        queryMediaTable(
            isVideo = true,
            storageId = storageId,
            rootCanonical = rootCanonical,
            limit = limit,
            out = combined,
        )

        combined.sortWith { lhs, rhs ->
            val lMod = lhs.modifiedMs ?: 0L
            val rMod = rhs.modifiedMs ?: 0L
            if (lMod != rMod) {
                rMod.compareTo(lMod)
            } else {
                rhs.name.compareTo(lhs.name, ignoreCase = true)
            }
        }
        return if (combined.size > limit) combined.subList(0, limit) else combined
    }

    override fun thumbnail(mediaId: String?, path: String?, sizePx: Int): ByteArray? {
        if (!hasAnyMediaPermission(context)) return null
        val targetSize = Size(sizePx, sizePx)

        val resolvedMediaUri = resolveMediaUri(mediaId, path)
        if (resolvedMediaUri != null) {
            val bitmap = runCatching {
                context.contentResolver.loadThumbnail(resolvedMediaUri, targetSize, null)
            }.getOrNull()
            if (bitmap != null) {
                return compressBitmapAndRecycle(bitmap)
            }
        }

        if (!path.isNullOrBlank()) {
            val (_, file) = PathSandbox.resolveInsideRoot(storageRoot, path) ?: return null
            if (!file.exists() || !file.isFile) return null
            val kind = PathSandbox.inferMediaKind(file.name)
            val bitmap = runCatching {
                when (kind) {
                    "photo" -> ThumbnailUtils.createImageThumbnail(file, targetSize, null)
                    "video" -> ThumbnailUtils.createVideoThumbnail(file, targetSize, null)
                    else -> null
                }
            }.getOrNull()
            if (bitmap != null) {
                return compressBitmapAndRecycle(bitmap)
            }
        }
        return null
    }

    override fun openFile(path: String): File {
        if (!hasAllFilesPermission(context) && !hasAnyMediaPermission(context)) {
            throw CompanionApiException(403, "storage_permission_required")
        }
        val (_, file) = PathSandbox.resolveInsideRoot(storageRoot, path)
            ?: throw CompanionApiException(403, "path_outside_root")
        if (!file.exists() || !file.isFile) {
            throw CompanionApiException(404, "file_not_found")
        }
        return file
    }

    override fun saveUpload(
        storageId: Long,
        dir: String,
        name: String,
        contentLength: Long,
        input: InputStream,
    ): CompanionNodeDto {
        if (storageId != 1L) throw CompanionApiException(404, "storage_not_found")
        if (!hasAllFilesPermission(context)) {
            throw CompanionApiException(403, "all_files_permission_required")
        }
        if (!PathSandbox.isValidFilename(name)) {
            throw CompanionApiException(400, "invalid_filename")
        }
        val (normalizedDir, targetDir) = PathSandbox.resolveInsideRoot(storageRoot, dir)
            ?: throw CompanionApiException(403, "path_outside_root")
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw CompanionApiException(500, "failed_to_create_directory")
        }
        if (!targetDir.isDirectory) {
            throw CompanionApiException(400, "target_is_not_directory")
        }

        val destPosix = PathSandbox.joinPosix(normalizedDir, name)
        val (_, destFile) = PathSandbox.resolveInsideRoot(storageRoot, destPosix)
            ?: throw CompanionApiException(403, "path_outside_root")

        val tempFile = File(targetDir, ".$name.droiddock-part.${UUID.randomUUID().toString().take(8)}")
        var completed = false
        try {
            FileOutputStream(tempFile).use { fos ->
                val buffer = ByteArray(64 * 1024)
                var remaining = contentLength
                while (remaining > 0L) {
                    val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                    val n = input.read(buffer, 0, toRead)
                    if (n < 0) {
                        throw CompanionApiException(400, "unexpected_eof")
                    }
                    fos.write(buffer, 0, n)
                    remaining -= n.toLong()
                }
                fos.fd.sync()
            }

            runCatching {
                Files.move(tempFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }.getOrElse {
                if (destFile.exists()) {
                    destFile.delete()
                }
                if (!tempFile.renameTo(destFile)) {
                    throw CompanionApiException(500, "failed_to_finalize_upload")
                }
            }
            completed = true
        } finally {
            if (!completed) {
                runCatching { tempFile.delete() }
            }
        }

        MediaScannerConnection.scanFile(context, arrayOf(destFile.absolutePath), null, null)

        return CompanionNodeDto(
            id = "$storageId:$destPosix",
            mediaId = null,
            storageId = storageId,
            path = destPosix,
            name = name,
            isDirectory = false,
            size = destFile.length(),
            modifiedMs = destFile.lastModified().takeIf { it > 0L },
            kind = PathSandbox.inferMediaKind(name),
        )
    }

    override fun makeDirectory(storageId: Long, dir: String, name: String): String {
        if (storageId != 1L) throw CompanionApiException(404, "storage_not_found")
        if (!hasAllFilesPermission(context)) {
            throw CompanionApiException(403, "all_files_permission_required")
        }
        if (!PathSandbox.isValidFilename(name)) {
            throw CompanionApiException(400, "invalid_dirname")
        }
        val (normalizedDir, parentDir) = PathSandbox.resolveInsideRoot(storageRoot, dir)
            ?: throw CompanionApiException(403, "path_outside_root")
        if (!parentDir.exists() || !parentDir.isDirectory) {
            throw CompanionApiException(404, "parent_not_found")
        }
        val targetPosix = PathSandbox.joinPosix(normalizedDir, name)
        val (_, targetDir) = PathSandbox.resolveInsideRoot(storageRoot, targetPosix)
            ?: throw CompanionApiException(403, "path_outside_root")
        if (targetDir.exists()) {
            if (targetDir.isDirectory) return targetPosix
            throw CompanionApiException(409, "file_exists_with_same_name")
        }
        if (!targetDir.mkdirs()) {
            throw CompanionApiException(500, "mkdir_failed")
        }
        return targetPosix
    }

    override fun delete(path: String) {
        if (!hasAllFilesPermission(context)) {
            throw CompanionApiException(403, "all_files_permission_required")
        }
        val (normalized, target) = PathSandbox.resolveInsideRoot(storageRoot, path)
            ?: throw CompanionApiException(403, "path_outside_root")
        if (normalized == "/") {
            throw CompanionApiException(400, "cannot_delete_storage_root")
        }
        if (!target.exists()) {
            throw CompanionApiException(404, "not_found")
        }
        val deletedPaths = ArrayList<String>()
        if (target.isDirectory) {
            target.walkBottomUp().forEach { entry ->
                if (entry.isFile && deletedPaths.size < 200) {
                    deletedPaths.add(entry.absolutePath)
                }
                if (!entry.delete()) {
                    throw CompanionApiException(500, "delete_failed")
                }
            }
        } else {
            deletedPaths.add(target.absolutePath)
            if (!target.delete()) {
                throw CompanionApiException(500, "delete_failed")
            }
        }
        if (deletedPaths.isNotEmpty()) {
            MediaScannerConnection.scanFile(context, deletedPaths.toTypedArray(), null, null)
        }
    }

    // MARK: - 私有辅助

    private fun listVirtualMediaFolders(storageId: Long, normalizedDir: String): List<CompanionNodeDto> {
        val allMedia = listMedia(storageId, 5000)
        return buildVirtualMediaNodes(storageId, normalizedDir, allMedia)
    }

    @Suppress("DEPRECATION")
    private fun queryMediaTable(
        isVideo: Boolean,
        storageId: Long,
        rootCanonical: String,
        limit: Int,
        out: MutableList<CompanionNodeDto>,
    ) {
        val contentUri = if (isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATE_TAKEN,
        )
        val selection = "${MediaStore.MediaColumns.IS_PENDING} = 0"
        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"

        runCatching {
            context.contentResolver.query(contentUri, projection, selection, null, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
                val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val modCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                val takenCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)

                var count = 0
                while (cursor.moveToNext() && count < limit) {
                    val rowId = cursor.getLong(idCol)
                    val rawPath = cursor.getString(dataCol) ?: continue
                    val file = File(rawPath)
                    if (!file.exists() || !file.isFile) continue
                    val canonical = runCatching { file.canonicalPath }.getOrDefault(rawPath)
                    if (!canonical.startsWith(rootCanonical + File.separator)) continue
                    val posixPath = PathSandbox.normalizePosixPath(canonical.substring(rootCanonical.length))
                        ?: continue
                    if (posixPath.contains("/.")) continue

                    val name = (if (nameCol >= 0) cursor.getString(nameCol) else null)
                        ?.takeIf { it.isNotEmpty() }
                        ?: file.name
                    val size = (if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L).coerceAtLeast(file.length())
                    val takenMs = if (takenCol >= 0) cursor.getLong(takenCol) else 0L
                    val modSec = if (modCol >= 0) cursor.getLong(modCol) else 0L
                    val modifiedMs = when {
                        takenMs > 0L -> takenMs
                        modSec > 0L -> modSec * 1000L
                        else -> file.lastModified().takeIf { it > 0L }
                    }
                    val prefix = if (isVideo) "video" else "image"
                    val mediaId = "$prefix:$rowId"
                    out.add(
                        CompanionNodeDto(
                            id = "media:$mediaId",
                            mediaId = mediaId,
                            storageId = storageId,
                            path = posixPath,
                            name = name,
                            isDirectory = false,
                            size = size,
                            modifiedMs = modifiedMs,
                            kind = if (isVideo) "video" else "photo",
                        ),
                    )
                    count += 1
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveMediaUri(mediaId: String?, path: String?): android.net.Uri? {
        if (!mediaId.isNullOrBlank()) {
            val parts = mediaId.split(':')
            if (parts.size == 2) {
                val idNum = parts[1].toLongOrNull()
                if (idNum != null) {
                    return when (parts[0]) {
                        "image" -> ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, idNum)
                        "video" -> ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, idNum)
                        else -> null
                    }
                }
            }
        }

        if (!path.isNullOrBlank()) {
            val (_, file) = PathSandbox.resolveInsideRoot(storageRoot, path) ?: return null
            val kind = PathSandbox.inferMediaKind(file.name)
            val baseUri = when (kind) {
                "photo" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                else -> return null
            }
            val rowId = runCatching {
                context.contentResolver.query(
                    baseUri,
                    arrayOf(MediaStore.MediaColumns._ID),
                    "${MediaStore.MediaColumns.DATA} = ?",
                    arrayOf(file.absolutePath),
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getLong(0) else null
                }
            }.getOrNull()
            if (rowId != null) {
                return ContentUris.withAppendedId(baseUri, rowId)
            }
        }
        return null
    }

    private fun compressBitmapAndRecycle(bitmap: Bitmap): ByteArray? {
        return try {
            val out = ByteArrayOutputStream(32 * 1024)
            val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            if (ok) out.toByteArray() else null
        } finally {
            bitmap.recycle()
        }
    }

    private fun collectDeviceStatus(): CompanionStatusDto {
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val level = batteryIntent?.let { intent ->
            val rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (rawLevel >= 0 && scale > 0) ((rawLevel * 100f) / scale).toInt().coerceIn(0, 100) else null
        }

        val chargingState = when (batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
            BatteryManager.BATTERY_STATUS_FULL -> "full"
            BatteryManager.BATTERY_STATUS_DISCHARGING,
            BatteryManager.BATTERY_STATUS_NOT_CHARGING,
            -> "discharging"
            else -> "unknown"
        }

        val tempCelsius = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.let { raw ->
            if (raw != Int.MIN_VALUE && raw > -200 && raw < 1500) raw / 10.0 else null
        }

        val (networkType, wifiSSID) = detectNetworkInfo()
        val lanIp = findLanIPv4Address()

        return CompanionStatusDto(
            batteryLevel = level,
            chargingState = chargingState,
            batteryTempCelsius = tempCelsius,
            networkType = networkType,
            wifiSSID = wifiSSID,
            ipAddress = lanIp,
            androidVersion = Build.VERSION.RELEASE,
            connectionDetail = "伴生 App · Wi-Fi",
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    @Suppress("DEPRECATION")
    private fun detectNetworkInfo(): Pair<String, String?> {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return "unavailable" to null
        val active = cm.activeNetwork ?: return "offline" to null
        val caps = cm.getNetworkCapabilities(active) ?: return "unavailable" to null

        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            val wm = context.applicationContext.getSystemService(WifiManager::class.java)
            val rawSsid = runCatching { wm?.connectionInfo?.ssid }.getOrNull()
                ?.removePrefix("\"")
                ?.removeSuffix("\"")
                ?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
            return "wifi" to rawSsid
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            return "ethernet" to null
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            val tm = context.getSystemService(TelephonyManager::class.java)
            val dataType = runCatching { tm?.dataNetworkType ?: TelephonyManager.NETWORK_TYPE_UNKNOWN }
                .getOrDefault(TelephonyManager.NETWORK_TYPE_UNKNOWN)
            val cellLabel = when (dataType) {
                TelephonyManager.NETWORK_TYPE_NR -> "5g"
                TelephonyManager.NETWORK_TYPE_LTE -> "4g"
                TelephonyManager.NETWORK_TYPE_UMTS,
                TelephonyManager.NETWORK_TYPE_HSPA,
                TelephonyManager.NETWORK_TYPE_HSPAP,
                TelephonyManager.NETWORK_TYPE_HSDPA,
                TelephonyManager.NETWORK_TYPE_HSUPA,
                -> "3g"
                else -> "cellular"
            }
            return cellLabel to null
        }
        return "unavailable" to null
    }

    private fun friendlyDeviceName(): String {
        val globalName = runCatching {
            Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        }.getOrNull()?.trim().orEmpty()
        if (globalName.isNotEmpty()) return globalName
        val mfg = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        return when {
            model.isNotEmpty() && mfg.isNotEmpty() && !model.contains(mfg, ignoreCase = true) -> "$mfg $model"
            model.isNotEmpty() -> model
            else -> "Android Device"
        }
    }

    companion object {
        private val PRIORITY_ROOT_FOLDERS = listOf(
            "DCIM", "Pictures", "Movies", "Download", "Documents", "Music", "Recordings",
        )

        fun hasAllFilesPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                ) == PackageManager.PERMISSION_GRANTED &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ) == PackageManager.PERMISSION_GRANTED
            }
        }

        internal fun buildVirtualMediaNodes(
            storageId: Long,
            normalizedDir: String,
            allMedia: List<CompanionNodeDto>,
        ): List<CompanionNodeDto> {
            val prefix = if (normalizedDir == "/") "/" else "$normalizedDir/"
            val subDirs = LinkedHashMap<String, CompanionNodeDto>()
            val directFiles = ArrayList<CompanionNodeDto>()
            for (item in allMedia) {
                if (!item.path.startsWith(prefix)) continue
                val rest = item.path.substring(prefix.length)
                val slash = rest.indexOf('/')
                if (slash < 0) {
                    directFiles.add(item)
                } else {
                    val childName = rest.substring(0, slash)
                    if (childName.isEmpty()) continue
                    val childPath = PathSandbox.joinPosix(normalizedDir, childName)
                    subDirs.putIfAbsent(
                        childPath,
                        CompanionNodeDto(
                            id = "$storageId:$childPath",
                            storageId = storageId,
                            path = childPath,
                            name = childName,
                            isDirectory = true,
                            size = 0L,
                            modifiedMs = null,
                            kind = "other",
                        ),
                    )
                }
            }
            return (subDirs.values + directFiles).sortedWith { a, b ->
                if (a.isDirectory != b.isDirectory) {
                    if (a.isDirectory) -1 else 1
                } else if (a.isDirectory && normalizedDir == "/") {
                    val pa = PRIORITY_ROOT_FOLDERS.indexOfFirst { it.equals(a.name, ignoreCase = true) }
                        .let { if (it >= 0) it else Int.MAX_VALUE }
                    val pb = PRIORITY_ROOT_FOLDERS.indexOfFirst { it.equals(b.name, ignoreCase = true) }
                        .let { if (it >= 0) it else Int.MAX_VALUE }
                    if (pa != pb) pa.compareTo(pb) else a.name.compareTo(b.name, ignoreCase = true)
                } else {
                    a.name.compareTo(b.name, ignoreCase = true)
                }
            }
        }

        fun hasAnyMediaPermission(context: Context): Boolean {
            if (hasAllFilesPermission(context)) return true
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_IMAGES,
                ) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.READ_MEDIA_VIDEO,
                    ) == PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                ) == PackageManager.PERMISSION_GRANTED
            }
        }

        fun findLanIPv4Address(): String? {
            return runCatching {
                var fallback: String? = null
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
                for (nif in interfaces) {
                    if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
                    val addresses = nif.inetAddresses
                    while (addresses.hasMoreElements()) {
                        val addr = addresses.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val host = addr.hostAddress ?: continue
                            if (nif.name.startsWith("wlan") || nif.name.startsWith("ap") || nif.name.startsWith("en")) {
                                return host
                            }
                            if (fallback == null) fallback = host
                        }
                    }
                }
                fallback
            }.getOrNull()
        }
    }
}
