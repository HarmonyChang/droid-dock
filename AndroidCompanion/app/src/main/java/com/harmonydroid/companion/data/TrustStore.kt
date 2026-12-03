package com.harmonydroid.companion.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.UUID

data class TrustedMac(
    val macId: String,
    val macName: String,
    val authToken: String,
    val pairedAtMs: Long,
)

/**
 * 持久化管理本机设备 ID 与已信任的 Mac 列表（Token 鉴权存储）。
 */
class TrustStore(
    private val backing: KeyValueStore,
) {
    interface KeyValueStore {
        fun getString(key: String): String?
        fun putString(key: String, value: String)
    }

    private val lock = Any()
    private val random = SecureRandom()

    val deviceId: String
        get() = synchronized(lock) {
            val existing = backing.getString(KEY_DEVICE_ID)?.trim().orEmpty()
            if (existing.isNotEmpty()) {
                return existing
            }
            val created = UUID.randomUUID().toString().lowercase()
            backing.putString(KEY_DEVICE_ID, created)
            created
        }

    fun listTrustedMacs(): List<TrustedMac> = synchronized(lock) {
        readListLocked().sortedByDescending { it.pairedAtMs }
    }

    fun verifyToken(token: String?): TrustedMac? {
        val candidate = token?.trim().orEmpty()
        if (candidate.isEmpty()) return null
        return synchronized(lock) {
            readListLocked().firstOrNull { constantTimeEquals(it.authToken, candidate) }
        }
    }

    fun addOrUpdate(macId: String, macName: String, authToken: String): TrustedMac = synchronized(lock) {
        val cleanedId = macId.trim().ifEmpty { UUID.randomUUID().toString().lowercase() }
        val cleanedName = macName.trim().ifEmpty { "Mac" }
        val entry = TrustedMac(
            macId = cleanedId,
            macName = cleanedName,
            authToken = authToken,
            pairedAtMs = System.currentTimeMillis(),
        )
        val updated = readListLocked().filterNot { it.macId == cleanedId } + entry
        writeListLocked(updated)
        entry
    }

    fun remove(macId: String): Boolean = synchronized(lock) {
        val current = readListLocked()
        val next = current.filterNot { it.macId == macId }
        if (next.size == current.size) {
            false
        } else {
            writeListLocked(next)
            true
        }
    }

    fun generateAuthToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun readListLocked(): List<TrustedMac> {
        val raw = backing.getString(KEY_TRUSTED_MACS) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val macId = obj.optString("macId")
                    val macName = obj.optString("macName")
                    val token = obj.optString("authToken")
                    val pairedAtMs = obj.optLong("pairedAtMs", 0L)
                    if (macId.isNotEmpty() && token.isNotEmpty()) {
                        add(TrustedMac(macId, macName.ifEmpty { "Mac" }, token, pairedAtMs))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeListLocked(list: List<TrustedMac>) {
        val array = JSONArray()
        for (item in list) {
            array.put(
                JSONObject().apply {
                    put("macId", item.macId)
                    put("macName", item.macName)
                    put("authToken", item.authToken)
                    put("pairedAtMs", item.pairedAtMs)
                },
            )
        }
        backing.putString(KEY_TRUSTED_MACS, array.toString())
    }

    companion object {
        private const val PREFS_NAME = "harmonydroid_companion_trust"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_TRUSTED_MACS = "trusted_macs"

        fun create(context: Context): TrustStore {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return TrustStore(
                object : KeyValueStore {
                    override fun getString(key: String): String? = prefs.getString(key, null)
                    override fun putString(key: String, value: String) {
                        prefs.edit().putString(key, value).apply()
                    }
                },
            )
        }

        private fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.length != b.length) return false
            var diff = 0
            for (i in a.indices) {
                diff = diff or (a[i].code xor b[i].code)
            }
            return diff == 0
        }
    }
}
