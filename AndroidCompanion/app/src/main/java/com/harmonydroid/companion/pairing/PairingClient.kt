package com.harmonydroid.companion.pairing

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.harmonydroid.companion.data.TrustStore
import com.harmonydroid.companion.data.TrustedMac
import com.harmonydroid.companion.server.AndroidStorageProvider
import com.harmonydroid.companion.service.CompanionForegroundService
import com.harmonydroid.companion.service.CompanionServiceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

data class PairingQrPayload(
    val host: String,
    val port: Int,
    val code: String,
    val macId: String,
    val macName: String,
)

/**
 * 解析 Mac 配对二维码、启动本地无线服务并向 Mac 回传设备公钥/Token 完成双向绑定。
 */
object PairingClient {

    fun parseQrPayload(raw: String): PairingQrPayload? {
        val uri = runCatching { Uri.parse(raw.trim()) }.getOrNull() ?: return null
        if (uri.scheme != "harmonydroid" || uri.host != "pair") return null
        val host = uri.getQueryParameter("host")?.trim().orEmpty()
        val port = uri.getQueryParameter("port")?.toIntOrNull() ?: 0
        val code = uri.getQueryParameter("code")?.trim().orEmpty()
        val macId = uri.getQueryParameter("macId")?.trim().orEmpty().ifEmpty { "mac-$host" }
        val macName = uri.getQueryParameter("name")?.trim().orEmpty().ifEmpty { "Mac" }
        if (host.isEmpty() || port !in 1..65535 || code.isEmpty()) return null
        return PairingQrPayload(
            host = host,
            port = port,
            code = code,
            macId = macId,
            macName = macName,
        )
    }

    suspend fun completePairing(
        context: Context,
        trustStore: TrustStore,
        payload: PairingQrPayload,
    ): Result<TrustedMac> = withContext(Dispatchers.IO) {
        runCatching {
            CompanionForegroundService.start(context)

            var servicePort = 0
            repeat(30) {
                val cur = CompanionServiceState.state.value
                if (cur.isRunning && cur.port > 0) {
                    servicePort = cur.port
                    return@repeat
                }
                delay(100)
            }
            if (servicePort <= 0) {
                throw IllegalStateException("手机端无线服务启动超时，请稍后重试")
            }

            val authToken = trustStore.generateAuthToken()
            val deviceId = trustStore.deviceId
            val friendlyName = runCatching {
                Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            }.getOrNull()?.trim().orEmpty().ifEmpty {
                Build.MODEL.orEmpty().ifEmpty { "Android" }
            }
            val lanIp = AndroidStorageProvider.findLanIPv4Address().orEmpty()

            val body = JSONObject().apply {
                put("code", payload.code)
                put("deviceId", deviceId)
                put("name", friendlyName)
                put("manufacturer", Build.MANUFACTURER.orEmpty())
                put("model", Build.MODEL.orEmpty())
                put("androidVersion", Build.VERSION.RELEASE.orEmpty())
                put("host", lanIp)
                put("port", servicePort)
                put("authToken", authToken)
            }

            val endpoint = URL("http://${payload.host}:${payload.port}/pair/complete")
            val previousEntry = trustStore.listTrustedMacs().firstOrNull { it.macId == payload.macId }
            val provisional = trustStore.addOrUpdate(payload.macId, payload.macName, authToken)

            val responseText = try {
                val conn = (endpoint.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 8000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }

                try {
                    OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                        writer.write(body.toString())
                        writer.flush()
                    }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val rawResp = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) {
                        val errMsg = runCatching { JSONObject(rawResp).optString("error") }.getOrNull()
                            ?.takeIf { it.isNotEmpty() }
                            ?: "Mac 拒绝了配对请求（HTTP $code），请刷新二维码后重试"
                        throw IllegalStateException(errMsg)
                    }
                    rawResp
                } finally {
                    conn.disconnect()
                }
            } catch (t: Throwable) {
                if (previousEntry != null) {
                    trustStore.addOrUpdate(previousEntry.macId, previousEntry.macName, previousEntry.authToken)
                } else {
                    trustStore.remove(provisional.macId)
                }
                throw t
            }

            val respJson = runCatching { JSONObject(responseText) }.getOrNull()
            val resolvedMacId = respJson?.optString("macId")?.takeIf { it.isNotEmpty() } ?: payload.macId
            val resolvedMacName = respJson?.optString("macName")?.takeIf { it.isNotEmpty() } ?: payload.macName
            val trusted = when {
                resolvedMacId != provisional.macId -> {
                    trustStore.remove(provisional.macId)
                    trustStore.addOrUpdate(resolvedMacId, resolvedMacName, authToken)
                }
                resolvedMacName != provisional.macName -> {
                    trustStore.addOrUpdate(resolvedMacId, resolvedMacName, authToken)
                }
                else -> provisional
            }
            CompanionServiceState.update { it.copy(connectedMacName = resolvedMacName) }
            trusted
        }
    }
}
