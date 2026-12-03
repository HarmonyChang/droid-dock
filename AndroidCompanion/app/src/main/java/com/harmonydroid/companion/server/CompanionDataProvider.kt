package com.harmonydroid.companion.server

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream

data class CompanionStorageDto(
    val id: Long,
    val name: String,
    val totalBytes: Long,
    val freeBytes: Long,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("totalBytes", totalBytes)
        put("freeBytes", freeBytes)
    }
}

data class CompanionStatusDto(
    val batteryLevel: Int?,
    val chargingState: String,
    val batteryTempCelsius: Double?,
    val networkType: String,
    val wifiSSID: String?,
    val ipAddress: String?,
    val androidVersion: String?,
    val connectionDetail: String?,
    val updatedAtMs: Long,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        if (batteryLevel != null) put("batteryLevel", batteryLevel) else put("batteryLevel", JSONObject.NULL)
        put("chargingState", chargingState)
        if (batteryTempCelsius != null) put("batteryTempCelsius", batteryTempCelsius) else put("batteryTempCelsius", JSONObject.NULL)
        put("networkType", networkType)
        if (!wifiSSID.isNullOrEmpty()) put("wifiSSID", wifiSSID) else put("wifiSSID", JSONObject.NULL)
        if (!ipAddress.isNullOrEmpty()) put("ipAddress", ipAddress) else put("ipAddress", JSONObject.NULL)
        if (!androidVersion.isNullOrEmpty()) put("androidVersion", androidVersion) else put("androidVersion", JSONObject.NULL)
        if (!connectionDetail.isNullOrEmpty()) put("connectionDetail", connectionDetail) else put("connectionDetail", JSONObject.NULL)
        put("updatedAtMs", updatedAtMs)
    }
}

data class CompanionDeviceInfoDto(
    val protocolVersion: Int = 1,
    val deviceId: String,
    val name: String,
    val manufacturer: String,
    val model: String,
    val androidVersion: String,
    val hasAllFilesAccess: Boolean,
    val storages: List<CompanionStorageDto>,
    val status: CompanionStatusDto,
    val appVersionName: String = "",
    val appVersionCode: Int = 0,
    val supportsCompanionUpdate: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("protocolVersion", protocolVersion)
        put("deviceId", deviceId)
        put("name", name)
        put("manufacturer", manufacturer)
        put("model", model)
        put("androidVersion", androidVersion)
        put("hasAllFilesAccess", hasAllFilesAccess)
        put("storages", JSONArray().apply { storages.forEach { put(it.toJson()) } })
        put("status", status.toJson())
        if (appVersionName.isNotEmpty()) put("appVersionName", appVersionName)
        if (appVersionCode > 0) put("appVersionCode", appVersionCode)
        put("supportsCompanionUpdate", supportsCompanionUpdate)
    }
}

data class CompanionUpdateStageResult(
    val versionName: String,
    val versionCode: Int,
    val sha256: String,
    val sizeBytes: Long,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("ok", true)
        put("versionName", versionName)
        put("versionCode", versionCode)
        put("sha256", sha256)
        put("sizeBytes", sizeBytes)
    }
}

data class CompanionNodeDto(
    val id: String,
    val mediaId: String? = null,
    val storageId: Long,
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modifiedMs: Long?,
    val kind: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        if (!mediaId.isNullOrEmpty()) put("mediaId", mediaId)
        put("storageId", storageId)
        put("path", path)
        put("name", name)
        put("isDirectory", isDirectory)
        put("size", size)
        if (modifiedMs != null) put("modifiedMs", modifiedMs) else put("modifiedMs", JSONObject.NULL)
        put("kind", kind)
    }
}

class CompanionApiException(
    val statusCode: Int,
    override val message: String,
) : RuntimeException(message)

/**
 * 抽象本地存储与媒体访问提供方，方便 HTTP 服务在真机与 JVM 单测间无痛切换。
 */
interface CompanionDataProvider {
    fun info(): CompanionDeviceInfoDto
    fun list(storageId: Long, dir: String): List<CompanionNodeDto>
    fun listMedia(storageId: Long, limit: Int): List<CompanionNodeDto>
    fun thumbnail(mediaId: String?, path: String?, sizePx: Int): ByteArray?
    fun openFile(path: String): File
    fun saveUpload(storageId: Long, dir: String, name: String, contentLength: Long, input: InputStream): CompanionNodeDto
    fun makeDirectory(storageId: Long, dir: String, name: String): String
    fun delete(path: String)
    fun receiveCompanionUpdate(
        versionName: String,
        versionCode: Int,
        expectedSha256: String?,
        contentLength: Long,
        input: InputStream,
    ): CompanionUpdateStageResult = throw CompanionApiException(404, "endpoint_not_found")
}
