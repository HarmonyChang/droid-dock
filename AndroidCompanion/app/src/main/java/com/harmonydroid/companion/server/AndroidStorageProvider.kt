package com.harmonydroid.companion.server

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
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
import com.harmonydroid.companion.BuildConfig
import com.harmonydroid.companion.data.TrustStore
import com.harmonydroid.companion.update.CompanionUpdateManager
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
        val storagesList = if (hasAnyMediaPermission(context)) {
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
            listOf(storageDto)
        } else {
            emptyList()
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
            storages = storagesList,
            status = collectDeviceStatus(),
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            supportsCompanionUpdate = true,
        )
    }

    override fun receiveCompanionUpdate(
        versionName: String,
        versionCode: Int,
        expectedSha256: String?,
        contentLength: Long,
        input: InputStream,
    ): CompanionUpdateStageResult {
        return CompanionUpdateManager.stageLanUpdateFromStream(
            context = context,
            versionName = versionName,
            versionCode = versionCode,
            expectedSha256 = expectedSha256,
            contentLength = contentLength,
            input = input,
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
        val hasAllFiles = hasAllFilesPermission(context)
        val hasImg = hasImageMediaPermission(context)
        val hasVid = hasVideoMediaPermission(context)
        if (!hasAllFiles && !hasImg && !hasVid) {
            return emptyList()
        }

        // Android 13+ 仅授予「所有文件访问权限」而未授予 READ_MEDIA_* 时，MediaStore 查询可能为空；
        // 此时直接遍历共享存储文件系统聚合媒体，避免再多一步冗余权限弹窗。
        if (hasAllFiles && (!hasImg || !hasVid)) {
            return scanMediaFromFilesystem(storageRoot, storageId, limit)
        }

        val rootCanonical = runCatching { storageRoot.canonicalPath }.getOrDefault(storageRoot.path)
        val combined = ArrayList<CompanionNodeDto>(minOf(limit, 1024))
        if (hasImg) {
            queryMediaTable(
                isVideo = false,
                storageId = storageId,
                rootCanonical = rootCanonical,
                limit = limit,
                out = combined,
            )
        }
        if (hasVid) {
            queryMediaTable(
                isVideo = true,
                storageId = storageId,
                rootCanonical = rootCanonical,
                limit = limit,
                out = combined,
            )
        }

        if (combined.isEmpty() && hasAllFiles) {
            return scanMediaFromFilesystem(storageRoot, storageId, limit)
        }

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

        // 请求高分辨率快速预览图（> 512 px）时绕开 MediaStore 小图缓存上限，直接高速采样解码并矫正 EXIF 方向
        if (sizePx > 512 && !path.isNullOrBlank()) {
            val (_, file) = PathSandbox.resolveInsideRoot(storageRoot, path) ?: ("" to null)
            if (file != null && file.exists() && file.isFile && PathSandbox.inferMediaKind(file.name) == "photo") {
                val previewBitmap = runCatching { decodeBitmapThumbnailFallback(file, sizePx) }.getOrNull()
                if (previewBitmap != null) {
                    return compressBitmapAndRecycle(previewBitmap, quality = 86)
                }
            }
        }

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
                        ?: decodeBitmapThumbnailFallback(file, sizePx)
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

        val tempFile = File(targetDir, ".$name.harmonydroid-part.${UUID.randomUUID().toString().take(8)}")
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

        if (!path.isNullOrBlank() && hasExplicitMediaReadPermission(context)) {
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

    private fun decodeBitmapThumbnailFallback(file: File, sizePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sample = 1
        while ((rawW / sample) > sizePx * 2 || (rawH / sample) > sizePx * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val maxSide = maxOf(decoded.width, decoded.height)
        val sizedBitmap = if (maxSide > sizePx && maxSide > 0) {
            val ratio = sizePx.toFloat() / maxSide.toFloat()
            val dstW = (decoded.width * ratio).toInt().coerceAtLeast(1)
            val dstH = (decoded.height * ratio).toInt().coerceAtLeast(1)
            var scaled: Bitmap? = null
            try {
                scaled = Bitmap.createScaledBitmap(decoded, dstW, dstH, true)
                scaled
            } finally {
                if (scaled == null || scaled !== decoded) {
                    decoded.recycle()
                }
            }
        } else {
            decoded
        }
        return applyExifOrientationIfNeeded(file, sizedBitmap)
    }

    private fun applyExifOrientationIfNeeded(file: File, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }

        var transformed: Bitmap? = null
        return try {
            transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            transformed
        } catch (_: Throwable) {
            bitmap
        } finally {
            if (transformed != null && transformed !== bitmap) {
                bitmap.recycle()
            }
        }
    }

    private fun compressBitmapAndRecycle(bitmap: Bitmap, quality: Int = 82): ByteArray? {
        return try {
            val out = ByteArrayOutputStream(if (quality >= 85) 128 * 1024 else 32 * 1024)
            val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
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
        private val PRIORITY_MEDIA_SCAN_ROOTS = listOf(
            "DCIM", "Pictures", "Movies", "Screenshots", "Camera", "Download",
        )
        private val EXCLUDED_TOP_LEVEL_MEDIA_DIRS = setOf(
            "android", "alarms", "notifications", "ringtones", "podcasts", "audiobooks", "lost.dir",
        )
        private const val MAX_SCAN_DEPTH = 6
        private const val MAX_SCAN_ENTRIES = 60_000
        private const val MAX_COLLECTED_MEDIA = 30_000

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

        fun hasImageMediaPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_IMAGES,
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                ) == PackageManager.PERMISSION_GRANTED
            }
        }

        fun hasVideoMediaPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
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

        fun hasExplicitMediaReadPermission(context: Context): Boolean {
            return hasImageMediaPermission(context) || hasVideoMediaPermission(context)
        }

        fun hasAnyMediaPermission(context: Context): Boolean {
            return hasAllFilesPermission(context) || hasExplicitMediaReadPermission(context)
        }

        internal fun scanMediaFromFilesystem(
            rootDir: File,
            storageId: Long,
            limit: Int,
        ): List<CompanionNodeDto> {
            val rootCanonical = runCatching { rootDir.canonicalFile }.getOrNull() ?: return emptyList()
            val rootPath = rootCanonical.path
            if (!rootCanonical.exists() || !rootCanonical.isDirectory) return emptyList()

            val collected = ArrayList<CompanionNodeDto>(minOf(limit.coerceAtLeast(16), 1024))
            val visitedDirs = HashSet<String>()
            var visitedEntries = 0

            fun scanDir(dir: File, depth: Int) {
                if (depth > MAX_SCAN_DEPTH || visitedEntries >= MAX_SCAN_ENTRIES || collected.size >= MAX_COLLECTED_MEDIA) {
                    return
                }
                val canonicalDir = runCatching { dir.canonicalFile }.getOrNull() ?: return
                val canonicalPath = canonicalDir.path
                val inside = canonicalPath == rootPath || canonicalPath.startsWith(rootPath + File.separator)
                if (!inside || !visitedDirs.add(canonicalPath)) return

                val rawChildren = canonicalDir.listFiles() ?: return
                if (depth > 0 && rawChildren.any { it.isFile && it.name.equals(".nomedia", ignoreCase = true) }) {
                    return
                }

                val childFiles = ArrayList<File>()
                val childDirs = ArrayList<File>()
                for (child in rawChildren) {
                    visitedEntries += 1
                    val name = child.name
                    if (name.isEmpty() || name.startsWith(".") || name.contains(".harmonydroid-part")) {
                        continue
                    }
                    if (child.isDirectory) {
                        if (depth == 0 && EXCLUDED_TOP_LEVEL_MEDIA_DIRS.contains(name.lowercase())) {
                            continue
                        }
                        childDirs.add(child)
                    } else if (child.isFile) {
                        childFiles.add(child)
                    }
                }

                for (file in childFiles) {
                    if (collected.size >= MAX_COLLECTED_MEDIA) break
                    val kind = PathSandbox.inferMediaKind(file.name)
                    if (kind != "photo" && kind != "video") continue
                    val size = file.length()
                    if (size <= 0L) continue
                    val fileCanonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                    if (!fileCanonical.startsWith(rootPath + File.separator)) continue
                    val posixPath = PathSandbox.normalizePosixPath(fileCanonical.substring(rootPath.length))
                        ?: continue
                    collected.add(
                        CompanionNodeDto(
                            id = "$storageId:$posixPath",
                            mediaId = null,
                            storageId = storageId,
                            path = posixPath,
                            name = file.name,
                            isDirectory = false,
                            size = size,
                            modifiedMs = file.lastModified().takeIf { it > 0L },
                            kind = kind,
                        ),
                    )
                }

                val orderedDirs = if (depth == 0) {
                    childDirs.sortedWith { a, b ->
                        val pa = PRIORITY_MEDIA_SCAN_ROOTS.indexOfFirst { it.equals(a.name, ignoreCase = true) }
                            .let { if (it >= 0) it else Int.MAX_VALUE }
                        val pb = PRIORITY_MEDIA_SCAN_ROOTS.indexOfFirst { it.equals(b.name, ignoreCase = true) }
                            .let { if (it >= 0) it else Int.MAX_VALUE }
                        if (pa != pb) pa.compareTo(pb) else a.name.compareTo(b.name, ignoreCase = true)
                    }
                } else {
                    childDirs.sortedBy { it.name.lowercase() }
                }

                for (sub in orderedDirs) {
                    if (visitedEntries >= MAX_SCAN_ENTRIES || collected.size >= MAX_COLLECTED_MEDIA) break
                    scanDir(sub, depth + 1)
                }
            }

            scanDir(rootCanonical, 0)

            collected.sortWith { lhs, rhs ->
                val lMod = lhs.modifiedMs ?: 0L
                val rMod = rhs.modifiedMs ?: 0L
                if (lMod != rMod) {
                    rMod.compareTo(lMod)
                } else {
                    rhs.name.compareTo(lhs.name, ignoreCase = true)
                }
            }
            return if (collected.size > limit) collected.subList(0, limit) else collected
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
