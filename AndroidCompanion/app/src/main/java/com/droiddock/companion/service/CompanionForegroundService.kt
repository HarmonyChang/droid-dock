package com.droiddock.companion.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import com.droiddock.companion.R
import com.droiddock.companion.data.TrustStore
import com.droiddock.companion.server.AndroidStorageProvider
import com.droiddock.companion.server.CompanionHttpServer
import com.droiddock.companion.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CompanionRuntimeState(
    val isRunning: Boolean = false,
    val port: Int = 0,
    val lanIp: String? = null,
    val mdnsRegistered: Boolean = false,
    val connectedMacName: String? = null,
    val lastError: String? = null,
) {
    val addressLabel: String?
        get() = if (isRunning && port > 0 && !lanIp.isNullOrEmpty()) "$lanIp:$port" else null
}

object CompanionServiceState {
    private val _state = MutableStateFlow(CompanionRuntimeState())
    val state: StateFlow<CompanionRuntimeState> = _state.asStateFlow()

    internal fun update(transform: (CompanionRuntimeState) -> CompanionRuntimeState) {
        _state.value = transform(_state.value)
    }
}

/**
 * 前台无线文件服务：维持 `CompanionHttpServer` 与 `_droiddock._tcp.` mDNS 广播，
 * 常驻通知防止锁屏或切换应用时被系统回收。
 */
class CompanionForegroundService : Service() {

    private var httpServer: CompanionHttpServer? = null
    private var nsdManager: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServiceCleanly()
                return START_NOT_STICKY
            }
            else -> {
                startServiceIfNeeded()
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        teardownServerAndDiscovery()
        CompanionServiceState.update { CompanionRuntimeState(isRunning = false) }
        requestTileRefresh()
        super.onDestroy()
    }

    private fun startServiceIfNeeded() {
        ensureNotificationChannel()
        val initialNotif = buildNotification(addressLabel = null, connectedMac = null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                initialNotif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotif)
        }

        if (httpServer != null) {
            val existingPort = httpServer?.listeningPort ?: 0
            val lanIp = AndroidStorageProvider.findLanIPv4Address()
            CompanionServiceState.update {
                it.copy(isRunning = true, port = existingPort, lanIp = lanIp, lastError = null)
            }
            return
        }

        runCatching {
            val trustStore = TrustStore.create(applicationContext)
            val provider = AndroidStorageProvider(applicationContext, trustStore)
            val server = CompanionHttpServer(
                trustStore = trustStore,
                provider = provider,
                onMacAuthenticated = { macName ->
                    val prev = CompanionServiceState.state.value.connectedMacName
                    if (prev != macName) {
                        CompanionServiceState.update { it.copy(connectedMacName = macName) }
                        refreshNotification()
                    }
                },
            )
            val port = server.start()
            httpServer = server

            acquireWifiLock()
            val lanIp = AndroidStorageProvider.findLanIPv4Address()
            CompanionServiceState.update {
                CompanionRuntimeState(
                    isRunning = true,
                    port = port,
                    lanIp = lanIp,
                    mdnsRegistered = false,
                    connectedMacName = null,
                    lastError = null,
                )
            }
            registerMdnsService(trustStore.deviceId, port)
            refreshNotification()
            requestTileRefresh()
        }.onFailure { err ->
            CompanionServiceState.update {
                CompanionRuntimeState(isRunning = false, lastError = err.message ?: "启动服务失败")
            }
            stopServiceCleanly()
        }
    }

    private fun stopServiceCleanly() {
        teardownServerAndDiscovery()
        CompanionServiceState.update { CompanionRuntimeState(isRunning = false) }
        requestTileRefresh()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun requestTileRefresh() {
        runCatching {
            TileService.requestListeningState(
                this,
                ComponentName(this, CompanionTileService::class.java),
            )
        }
    }

    private fun teardownServerAndDiscovery() {
        unregisterMdnsService()
        runCatching { httpServer?.stop() }
        httpServer = null
        releaseWifiLock()
    }

    private fun registerMdnsService(deviceId: String, port: Int) {
        unregisterMdnsService()
        val manager = getSystemService(NsdManager::class.java) ?: return
        nsdManager = manager

        val friendlyName = runCatching {
            Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)
        }.getOrNull()?.trim().orEmpty().ifEmpty {
            Build.MODEL.orEmpty().ifEmpty { "Android" }
        }

        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "DroidDock-${deviceId.take(8)}"
            serviceType = "_droiddock._tcp."
            setPort(port)
            setAttribute("v", "1")
            setAttribute("id", deviceId)
            setAttribute("name", friendlyName.take(40))
            setAttribute("mfg", Build.MANUFACTURER.orEmpty().take(24))
            setAttribute("model", Build.MODEL.orEmpty().take(32))
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                CompanionServiceState.update { it.copy(mdnsRegistered = true) }
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                CompanionServiceState.update { it.copy(mdnsRegistered = false) }
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) {
                CompanionServiceState.update { it.copy(mdnsRegistered = false) }
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                CompanionServiceState.update { it.copy(mdnsRegistered = false) }
            }
        }

        nsdListener = listener
        runCatching {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun unregisterMdnsService() {
        val listener = nsdListener
        val manager = nsdManager
        nsdListener = null
        if (listener != null && manager != null) {
            runCatching { manager.unregisterService(listener) }
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireWifiLock() {
        runCatching {
            val wm = applicationContext.getSystemService(WifiManager::class.java) ?: return
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "DroidDock:CompanionWifi").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseWifiLock() {
        runCatching {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        }
        wifiLock = null
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "DroidDock 无线文件服务",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "维持同一 Wi-Fi 下 Mac 与手机的相册及文件传输连接"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun refreshNotification() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val current = CompanionServiceState.state.value
        nm.notify(
            NOTIFICATION_ID,
            buildNotification(addressLabel = current.addressLabel, connectedMac = current.connectedMacName),
        )
    }

    private fun buildNotification(addressLabel: String?, connectedMac: String?): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, CompanionForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = if (!connectedMac.isNullOrEmpty()) {
            "DroidDock 无线服务运行中 · 已连接 $connectedMac"
        } else {
            "DroidDock 无线服务运行中"
        }
        val text = if (!addressLabel.isNullOrEmpty()) {
            "局域网地址 $addressLabel · 同一 Wi-Fi 下 Mac 将自动连入"
        } else {
            "正在广播局域网服务，同一 Wi-Fi 下 Mac 将自动发现"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_tile)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "停止服务", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "droiddock_companion_service"
        private const val NOTIFICATION_ID = 4201
        private const val ACTION_START = "com.droiddock.companion.action.START"
        private const val ACTION_STOP = "com.droiddock.companion.action.STOP"

        fun start(context: Context) {
            val intent = Intent(context, CompanionForegroundService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, CompanionForegroundService::class.java)
            context.stopService(intent)
        }
    }
}
