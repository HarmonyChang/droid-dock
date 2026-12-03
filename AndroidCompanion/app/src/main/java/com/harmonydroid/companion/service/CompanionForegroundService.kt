package com.harmonydroid.companion.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.app.NotificationCompat
import com.harmonydroid.companion.R
import com.harmonydroid.companion.data.TrustStore
import com.harmonydroid.companion.server.AndroidStorageProvider
import com.harmonydroid.companion.server.CompanionHttpServer
import com.harmonydroid.companion.ui.MainActivity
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
 * 前台无线文件服务：维持 `CompanionHttpServer` 与 `_harmonydroid._tcp.` mDNS 广播，
 * 常驻通知防止锁屏或切换应用时被系统回收。
 */
class CompanionForegroundService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serverLock = Any()
    private var httpServer: CompanionHttpServer? = null
    private var tearingDown = false
    private var isRecoveringServer = false
    private var serverRestartCount = 0
    private var nsdManager: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null
    private val nsdLock = Any()
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var connectivityManager: ConnectivityManager? = null
    private var wifiNetworkCallback: ConnectivityManager.NetworkCallback? = null
    private var activeDeviceId: String? = null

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

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timeout reached (startId=$startId, fgsType=$fgsType)")
        CompanionServiceState.update {
            it.copy(
                isRunning = false,
                lastError = "无线服务已达系统单次后台时长上限，请重新开启",
            )
        }
        stopServiceCleanly()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            super.onTimeout(startId, fgsType)
        }
    }

    override fun onDestroy() {
        teardownServerAndDiscovery()
        CompanionServiceState.update { it.copy(isRunning = false, mdnsRegistered = false, connectedMacName = null) }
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

        val existingServer = synchronized(serverLock) {
            tearingDown = false
            httpServer
        }
        if (existingServer != null && existingServer.isAccepting) {
            val existingPort = existingServer.listeningPort
            val lanIp = AndroidStorageProvider.findLanIPv4Address()
            CompanionServiceState.update {
                it.copy(isRunning = true, port = existingPort, lanIp = lanIp, lastError = null)
            }
            return
        }

        runCatching {
            val trustStore = TrustStore.create(applicationContext)
            val server = createAndStartHttpServer(trustStore, isRecovery = false)
            val port = server.listeningPort

            acquireWifiLock()
            acquireWakeLock()
            registerWifiNetworkCallback()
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

    private fun createAndStartHttpServer(trustStore: TrustStore, isRecovery: Boolean): CompanionHttpServer {
        val provider = AndroidStorageProvider(applicationContext, trustStore)
        lateinit var createdServer: CompanionHttpServer
        createdServer = CompanionHttpServer(
            trustStore = trustStore,
            provider = provider,
            onMacAuthenticated = { macName ->
                synchronized(serverLock) {
                    serverRestartCount = 0
                }
                val prev = CompanionServiceState.state.value.connectedMacName
                if (prev != macName) {
                    CompanionServiceState.update { it.copy(connectedMacName = macName) }
                    refreshNotification()
                }
            },
            onAcceptLoopStopped = { cause ->
                handleAcceptLoopStopped(createdServer, cause)
            },
        )
        val port = createdServer.start()
        synchronized(serverLock) {
            httpServer = createdServer
            activeDeviceId = trustStore.deviceId
            if (!isRecovery) {
                serverRestartCount = 0
            }
        }
        Log.i(TAG, "CompanionHttpServer listening on 0.0.0.0:$port (recovery=$isRecovery)")
        return createdServer
    }

    private fun handleAcceptLoopStopped(failedServer: CompanionHttpServer, cause: Throwable?) {
        val shouldRecover = synchronized(serverLock) {
            if (tearingDown || httpServer !== failedServer || isRecoveringServer) {
                false
            } else {
                isRecoveringServer = true
                true
            }
        }
        if (!shouldRecover) return

        val attempt = synchronized(serverLock) {
            serverRestartCount += 1
            serverRestartCount
        }
        Log.w(TAG, "CompanionHttpServer accept loop stopped unexpectedly (attempt=$attempt): ${cause?.message}")

        if (attempt > 1) {
            synchronized(serverLock) {
                isRecoveringServer = false
            }
            CompanionServiceState.update {
                it.copy(
                    isRunning = false,
                    mdnsRegistered = false,
                    lastError = cause?.message?.let { msg -> "无线监听已中断：$msg" } ?: "无线监听已中断，请重新开启服务",
                )
            }
            mainHandler.post { stopServiceCleanly() }
            return
        }

        runCatching {
            runCatching { failedServer.stop() }
            val trustStore = TrustStore.create(applicationContext)
            val restarted = createAndStartHttpServer(trustStore, isRecovery = true)
            val newPort = restarted.listeningPort
            val lanIp = AndroidStorageProvider.findLanIPv4Address()
            CompanionServiceState.update {
                it.copy(
                    isRunning = true,
                    port = newPort,
                    lanIp = lanIp,
                    mdnsRegistered = false,
                    lastError = null,
                )
            }
            registerMdnsService(trustStore.deviceId, newPort)
            refreshNotification()
            requestTileRefresh()
        }.onFailure { err ->
            Log.e(TAG, "Failed to restart CompanionHttpServer after accept loop stop", err)
            CompanionServiceState.update {
                it.copy(
                    isRunning = false,
                    mdnsRegistered = false,
                    lastError = err.message?.let { msg -> "无线服务重启失败：$msg" } ?: "无线服务已中断，请重新开启",
                )
            }
            mainHandler.post { stopServiceCleanly() }
        }
        synchronized(serverLock) {
            isRecoveringServer = false
        }
    }

    private fun stopServiceCleanly() {
        teardownServerAndDiscovery()
        CompanionServiceState.update { it.copy(isRunning = false, mdnsRegistered = false, connectedMacName = null) }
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
        val serverToStop = synchronized(serverLock) {
            tearingDown = true
            isRecoveringServer = false
            val s = httpServer
            httpServer = null
            activeDeviceId = null
            s
        }
        unregisterWifiNetworkCallback()
        unregisterMdnsService()
        runCatching { serverToStop?.stop() }
        releaseWifiLock()
        releaseWakeLock()
    }

    private fun registerMdnsService(deviceId: String, port: Int) {
        synchronized(nsdLock) {
            unregisterMdnsService()
            val manager = getSystemService(NsdManager::class.java) ?: return
            nsdManager = manager

            val friendlyName = runCatching {
                Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)
            }.getOrNull()?.trim().orEmpty().ifEmpty {
                Build.MODEL.orEmpty().ifEmpty { "Android" }
            }

            val serviceInfo = NsdServiceInfo().apply {
                serviceName = "HarmonyDroid-${deviceId.take(8)}"
                serviceType = "_harmonydroid._tcp."
                setPort(port)
                setAttribute("v", "1")
                setAttribute("id", deviceId)
                setAttribute("name", friendlyName.take(40))
                setAttribute("mfg", Build.MANUFACTURER.orEmpty().take(24))
                setAttribute("model", Build.MODEL.orEmpty().take(32))
            }

            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {
                    synchronized(nsdLock) {
                        if (nsdListener !== this) return
                        CompanionServiceState.update { it.copy(mdnsRegistered = true) }
                    }
                }

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    synchronized(nsdLock) {
                        if (nsdListener !== this) return
                        CompanionServiceState.update { it.copy(mdnsRegistered = false) }
                    }
                    Log.w(TAG, "NsdManager registration failed: errorCode=$errorCode")
                }

                override fun onServiceUnregistered(info: NsdServiceInfo) {
                    synchronized(nsdLock) {
                        if (nsdListener !== this) return
                        CompanionServiceState.update { it.copy(mdnsRegistered = false) }
                    }
                }

                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    synchronized(nsdLock) {
                        if (nsdListener !== this) return
                        CompanionServiceState.update { it.copy(mdnsRegistered = false) }
                    }
                }
            }

            nsdListener = listener
            runCatching {
                manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
            }
        }
    }

    private fun unregisterMdnsService() {
        synchronized(nsdLock) {
            val listener = nsdListener
            val manager = nsdManager
            nsdListener = null
            if (listener != null && manager != null) {
                runCatching { manager.unregisterService(listener) }
            }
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
            wifiLock = wm.createWifiLock(mode, "HarmonyDroid:CompanionWifi").apply {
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

    @Suppress("WakelockTimeout")
    private fun acquireWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) return
            val pm = applicationContext.getSystemService(PowerManager::class.java) ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HarmonyDroid:CompanionCpu").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    private fun registerWifiNetworkCallback() {
        unregisterWifiNetworkCallback()
        runCatching {
            val cm = applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    handleWifiNetworkUpdated()
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    handleWifiNetworkUpdated()
                }
            }
            cm.registerNetworkCallback(request, callback)
            connectivityManager = cm
            wifiNetworkCallback = callback
        }
    }

    private fun unregisterWifiNetworkCallback() {
        val cb = wifiNetworkCallback
        val cm = connectivityManager
        wifiNetworkCallback = null
        connectivityManager = null
        if (cb != null && cm != null) {
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
    }

    private fun handleWifiNetworkUpdated() {
        val (server, devId) = synchronized(serverLock) {
            if (tearingDown) return
            httpServer to activeDeviceId
        }
        val activeServer = server ?: return
        if (!activeServer.isAccepting) {
            handleAcceptLoopStopped(activeServer, IllegalStateException("Wi-Fi 网络切换后监听套接字已关闭"))
            return
        }
        val port = activeServer.listeningPort
        val id = devId ?: return
        if (port <= 0) return

        val newIp = AndroidStorageProvider.findLanIPv4Address() ?: return
        val current = CompanionServiceState.state.value
        if (newIp != current.lanIp || !current.mdnsRegistered) {
            CompanionServiceState.update { it.copy(lanIp = newIp) }
            registerMdnsService(id, port)
            refreshNotification()
        }
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "HarmonyDroid 无线文件服务",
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
            "HarmonyDroid 无线服务运行中 · 已连接 $connectedMac"
        } else {
            "HarmonyDroid 无线服务运行中"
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
        private const val TAG = "HarmonyDroidService"
        private const val CHANNEL_ID = "harmonydroid_companion_service"
        private const val NOTIFICATION_ID = 4201
        private const val ACTION_START = "com.harmonydroid.companion.action.START"
        private const val ACTION_STOP = "com.harmonydroid.companion.action.STOP"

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
