package com.harmonydroid.companion.ui

import android.Manifest
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.harmonydroid.companion.BuildConfig
import com.harmonydroid.companion.R
import com.harmonydroid.companion.data.TrustStore
import com.harmonydroid.companion.data.TrustedMac
import com.harmonydroid.companion.pairing.PairingClient
import com.harmonydroid.companion.server.AndroidStorageProvider
import com.harmonydroid.companion.service.CompanionForegroundService
import com.harmonydroid.companion.service.CompanionRuntimeState
import com.harmonydroid.companion.service.CompanionServiceState
import com.harmonydroid.companion.update.CompanionRemoteRelease
import com.harmonydroid.companion.update.CompanionUpdateManager
import com.harmonydroid.companion.update.CompanionUpdateState
import com.harmonydroid.companion.update.InstallLaunchResult
import com.harmonydroid.companion.update.UpdateSource
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SongIndigoAccent = Color(0xFF2C5E8A)
private val SongIndigoSoft = Color(0xFFEAF1F8)
private val PageBackground = Color(0xFFF3F5F8)
private val CardBackground = Color(0xFFFFFFFF)
private val SurfaceSubtle = Color(0xFFF6F8FB)
private val BorderSubtle = Color(0xFFE4E9F0)
private val PrimaryInk = Color(0xFF17202A)
private val SecondaryInk = Color(0xFF5F6E7E)
private val MutedInk = Color(0xFF8A97A6)
private val SuccessGreen = Color(0xFF237A57)
private val SuccessSoft = Color(0xFFE9F5EF)
private val WarningAmber = Color(0xFFB87414)
private val WarningSoft = Color(0xFFFFF5E6)
private val DangerRed = Color(0xFFC03939)
private val DangerSoft = Color(0xFFFDECEC)

class MainActivity : ComponentActivity() {
    private var triggerInstallFromIntent by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        triggerInstallFromIntent =
            intent?.getBooleanExtra(CompanionUpdateManager.EXTRA_TRIGGER_INSTALL_UPDATE, false) == true
        val trustStore = TrustStore.create(this)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = SongIndigoAccent,
                    background = PageBackground,
                    surface = CardBackground,
                ),
            ) {
                CompanionHomeScreen(
                    trustStore = trustStore,
                    triggerInstallFromIntent = triggerInstallFromIntent,
                    onConsumeInstallIntent = { triggerInstallFromIntent = false },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(CompanionUpdateManager.EXTRA_TRIGGER_INSTALL_UPDATE, false)) {
            triggerInstallFromIntent = true
        }
    }
}

@Composable
private fun CompanionHomeScreen(
    trustStore: TrustStore,
    triggerInstallFromIntent: Boolean,
    onConsumeInstallIntent: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val runtimeState by CompanionServiceState.state.collectAsState()
    val updateState by CompanionUpdateManager.state.collectAsState()
    var trustedMacs by remember { mutableStateOf(trustStore.listTrustedMacs()) }
    var hasAllFiles by remember { mutableStateOf(AndroidStorageProvider.hasAllFilesPermission(context)) }
    var hasMediaAccess by remember { mutableStateOf(AndroidStorageProvider.hasAnyMediaPermission(context)) }
    var hasNotifications by remember { mutableStateOf(hasNotificationPermission(context)) }
    var isIgnoringBattery by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }
    var isBackgroundRestricted by remember { mutableStateOf(isAppBackgroundRestricted(context)) }
    var userConfirmedKeepalive by remember { mutableStateOf(loadKeepaliveConfirmed(context)) }
    var lanIpFallback by remember { mutableStateOf(AndroidStorageProvider.findLanIPv4Address()) }

    var showScanner by remember { mutableStateOf(false) }
    var isPairing by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var pendingInstallAfterPermission by remember { mutableStateOf(false) }

    val keepaliveState = BackgroundKeepalivePolicy.evaluate(
        isIgnoringBatteryOptimizations = isIgnoringBattery,
        isBackgroundRestricted = isBackgroundRestricted,
        userConfirmed = userConfirmedKeepalive,
    )

    fun openUpdateCenter() {
        showUpdateDialog = true
        if (updateState is CompanionUpdateState.Idle ||
            updateState is CompanionUpdateState.UpToDate ||
            updateState is CompanionUpdateState.Error
        ) {
            scope.launch {
                CompanionUpdateManager.checkGitHubUpdates(context, userInitiated = true)
            }
        }
    }

    fun triggerApkInstall(apkPath: String) {
        when (CompanionUpdateManager.launchSystemInstaller(context, File(apkPath))) {
            InstallLaunchResult.LAUNCHED -> {
                pendingInstallAfterPermission = false
            }
            InstallLaunchResult.NEED_UNKNOWN_SOURCES_PERMISSION -> {
                pendingInstallAfterPermission = true
                statusBanner = false to "请授予 HarmonyDroid「允许安装来自此来源的应用」权限，返回后将自动继续安装"
            }
            InstallLaunchResult.FAILED -> {
                pendingInstallAfterPermission = false
            }
        }
    }

    fun refreshPermissionsAndMacs() {
        hasAllFiles = AndroidStorageProvider.hasAllFilesPermission(context)
        hasMediaAccess = AndroidStorageProvider.hasAnyMediaPermission(context)
        hasNotifications = hasNotificationPermission(context)
        isIgnoringBattery = isIgnoringBatteryOptimizations(context)
        isBackgroundRestricted = isAppBackgroundRestricted(context)
        userConfirmedKeepalive = loadKeepaliveConfirmed(context)
        lanIpFallback = AndroidStorageProvider.findLanIPv4Address()
        trustedMacs = trustStore.listTrustedMacs()
        CompanionUpdateManager.clearStagedUpdateIfObsolete(context)
    }

    LaunchedEffect(Unit) {
        CompanionUpdateManager.clearStagedUpdateIfObsolete(context)
        CompanionUpdateManager.checkGitHubUpdates(context, userInitiated = false)
    }

    LaunchedEffect(triggerInstallFromIntent, updateState) {
        if (triggerInstallFromIntent) {
            onConsumeInstallIntent()
            val ready = updateState as? CompanionUpdateState.ReadyToInstall
            if (ready != null) {
                showUpdateDialog = true
                triggerApkInstall(ready.apkPath)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPermissionsAndMacs()
                if (pendingInstallAfterPermission &&
                    (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls())
                ) {
                    val ready = CompanionUpdateManager.state.value as? CompanionUpdateState.ReadyToInstall
                    pendingInstallAfterPermission = false
                    if (ready != null) {
                        triggerApkInstall(ready.apkPath)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        refreshPermissionsAndMacs()
    }

    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        refreshPermissionsAndMacs()
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            showScanner = true
        } else {
            statusBanner = false to "需要相机权限才能扫描 Mac 屏幕上的配对二维码"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PageBackground)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TopBrandHeader(
            updateState = updateState,
            onBadgeClick = { openUpdateCenter() },
        )

        ContextualUpdateCard(
            updateState = updateState,
            onViewUpdate = { openUpdateCenter() },
            onInstallApk = { triggerApkInstall(it) },
        )

        HeroServiceCard(
            runtimeState = runtimeState,
            lanIpFallback = lanIpFallback,
            isPairing = isPairing,
            onToggleService = { enabled ->
                if (enabled) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifications) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    CompanionForegroundService.start(context)
                } else {
                    CompanionForegroundService.stop(context)
                }
            },
            onCopyAddress = { copyToClipboard(context, it) },
            onStartPairing = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    showScanner = true
                } else {
                    cameraLauncher.launch(Manifest.permission.CAMERA)
                }
            },
        )

        statusBanner?.let { (isOk, msg) ->
            DismissibleStatusBanner(
                isOk = isOk,
                message = msg,
                onDismiss = { statusBanner = null },
            )
        }

        PermissionsAndKeepaliveCard(
            hasAllFiles = hasAllFiles,
            hasMediaAccess = hasMediaAccess,
            hasNotifications = hasNotifications,
            keepaliveState = keepaliveState,
            onAuthorizeStorage = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    openAllFilesSettings(context)
                } else {
                    mediaPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.READ_EXTERNAL_STORAGE,
                            Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        ),
                    )
                }
            },
            onAuthorizeMediaOnly = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    mediaPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.READ_MEDIA_IMAGES,
                            Manifest.permission.READ_MEDIA_VIDEO,
                        ),
                    )
                }
            },
            onAuthorizeNotifications = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onOpenBatteryOptimization = { openBatteryOptimizationSettings(context) },
            onOpenAppDetails = { openAppDetailsSettings(context) },
            onConfirmKeepalive = {
                saveKeepaliveConfirmed(context, true)
                userConfirmedKeepalive = true
            },
        )

        TrustedMacsCard(
            trustedMacs = trustedMacs,
            onRemoveMac = { mac ->
                trustStore.remove(mac.macId)
                trustedMacs = trustStore.listTrustedMacs()
                statusBanner = true to "已撤销「${mac.macName}」的免密连接信任"
            },
        )

        SettingsAndAboutCard(
            updateState = updateState,
            onOpenUpdates = { openUpdateCenter() },
            onOpenAppDetails = { openAppDetailsSettings(context) },
        )

        QuickSettingsTipBanner()
    }

    if (showScanner) {
        QrScannerDialog(
            onDismiss = { showScanner = false },
            onResult = { rawQr ->
                showScanner = false
                val payload = PairingClient.parseQrPayload(rawQr)
                if (payload == null) {
                    statusBanner = false to "未识别到 HarmonyDroid 配对二维码，请扫描无线弹窗左侧伴生配对码"
                    return@QrScannerDialog
                }
                isPairing = true
                statusBanner = null
                scope.launch {
                    val res = PairingClient.completePairing(context, trustStore, payload)
                    isPairing = false
                    refreshPermissionsAndMacs()
                    res.onSuccess { trusted ->
                        statusBanner = true to "配对成功！已信任「${trusted.macName}」，Mac 端即将上线"
                    }.onFailure { err ->
                        statusBanner = false to (err.message ?: "配对失败，请确认手机与 Mac 在同一 Wi-Fi 下")
                    }
                }
            },
        )
    }

    if (showUpdateDialog) {
        CompanionUpdateDialog(
            state = updateState,
            onDismiss = { showUpdateDialog = false },
            onCheckNow = {
                scope.launch {
                    CompanionUpdateManager.checkGitHubUpdates(context, userInitiated = true)
                }
            },
            onDownloadRelease = { release ->
                scope.launch {
                    CompanionUpdateManager.downloadGitHubRelease(context, release)
                }
            },
            onInstallApk = { apkPath ->
                triggerApkInstall(apkPath)
            },
            onOpenReleasesPage = { url ->
                CompanionUpdateManager.openGitHubReleasesInBrowser(context, url)
            },
        )
    }
}

@Composable
private fun TopBrandHeader(
    updateState: CompanionUpdateState,
    onBadgeClick: () -> Unit,
) {
    val hasUpdateHighlight =
        updateState is CompanionUpdateState.Available || updateState is CompanionUpdateState.ReadyToInstall
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(11.dp),
            color = Color(0xFF0E151C),
            border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.34f)),
            modifier = Modifier.size(42.dp),
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_brand_logo),
                contentDescription = "HarmonyDroid",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = "HarmonyDroid 无线伴侣",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = PrimaryInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "局域网高速相册与全盘互传",
                fontSize = 12.sp,
                color = SecondaryInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Surface(
            shape = RoundedCornerShape(999.dp),
            color = if (hasUpdateHighlight) SongIndigoAccent else SongIndigoSoft,
            border = if (hasUpdateHighlight) null else BorderStroke(1.dp, SongIndigoAccent.copy(alpha = 0.16f)),
            modifier = Modifier.clickable(onClick = onBadgeClick),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (hasUpdateHighlight) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(Color.White),
                    )
                }
                Text(
                    text = if (hasUpdateHighlight) "有新版" else "v${BuildConfig.VERSION_NAME}",
                    color = if (hasUpdateHighlight) Color.White else SongIndigoAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun ContextualUpdateCard(
    updateState: CompanionUpdateState,
    onViewUpdate: () -> Unit,
    onInstallApk: (String) -> Unit,
) {
    when (updateState) {
        is CompanionUpdateState.ReadyToInstall -> {
            val sourceLabel = if (updateState.source == UpdateSource.LAN_MAC) "Mac 推送" else "GitHub 下载"
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SuccessSoft),
                border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.35f)),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = SuccessGreen,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "新版本 v${updateState.versionName} 已就绪",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = PrimaryInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "来源：$sourceLabel (Build ${updateState.versionCode}) · 点击即可覆盖安装",
                            fontSize = 11.5.sp,
                            color = SecondaryInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Button(
                        onClick = { onInstallApk(updateState.apkPath) },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text(
                            text = "立即安装",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
        is CompanionUpdateState.Available -> {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SongIndigoSoft),
                border = BorderStroke(1.dp, SongIndigoAccent.copy(alpha = 0.25f)),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onViewUpdate),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = SongIndigoAccent,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "发现新版本 v${updateState.release.versionName}",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = PrimaryInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "支持应用内直接下载并覆盖安装",
                            fontSize = 11.5.sp,
                            color = SecondaryInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SongIndigoAccent,
                    ) {
                        Text(
                            text = "查看",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
        is CompanionUpdateState.Downloading -> {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SongIndigoSoft),
                border = BorderStroke(1.dp, SongIndigoAccent.copy(alpha = 0.25f)),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "正在下载新版 v${updateState.versionName}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = PrimaryInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${(updateState.progress * 100).toInt()}%",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SongIndigoAccent,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { updateState.progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = SongIndigoAccent,
                        trackColor = Color.White,
                    )
                }
            }
        }
        else -> Unit
    }
}

@Composable
private fun HeroServiceCard(
    runtimeState: CompanionRuntimeState,
    lanIpFallback: String?,
    isPairing: Boolean,
    onToggleService: (Boolean) -> Unit,
    onCopyAddress: (String) -> Unit,
    onStartPairing: () -> Unit,
) {
    val isConnected = runtimeState.isRunning && !runtimeState.connectedMacName.isNullOrEmpty()
    val statusColor = when {
        isConnected -> SuccessGreen
        runtimeState.isRunning -> SongIndigoAccent
        else -> MutedInk
    }
    val statusBg = when {
        isConnected -> SuccessSoft
        runtimeState.isRunning -> SongIndigoSoft
        else -> SurfaceSubtle
    }
    val pillText = when {
        isConnected -> "已连接 · ${runtimeState.connectedMacName}"
        runtimeState.isRunning -> "运行中 · 等待连入"
        else -> "服务未开启"
    }
    val headline = when {
        isConnected -> "正在与 Mac 无线同步"
        runtimeState.isRunning -> "无线服务已就绪"
        else -> "开启无线传输服务"
    }
    val subtitle = when {
        isConnected -> "同 Wi-Fi 下高速访问相册与全盘目录"
        runtimeState.isRunning -> "在 Mac 上打开 HarmonyDroid 即可自动连入"
        else -> "开启后 Mac 将通过局域网自动发现本机"
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        border = BorderStroke(1.dp, BorderSubtle),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = statusBg,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(statusColor),
                            )
                            Text(
                                text = pillText,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = statusColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Text(
                        text = headline,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PrimaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        fontSize = 12.sp,
                        color = SecondaryInk,
                    )
                }

                Switch(
                    checked = runtimeState.isRunning,
                    onCheckedChange = onToggleService,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = SongIndigoAccent,
                    ),
                )
            }

            val shownAddr = runtimeState.addressLabel ?: lanIpFallback?.let { "$it（服务未开启）" }
            if (!shownAddr.isNullOrEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SurfaceSubtle,
                    border = BorderStroke(1.dp, BorderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = runtimeState.addressLabel != null) {
                            runtimeState.addressLabel?.let(onCopyAddress)
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "局域网地址",
                                    fontSize = 11.sp,
                                    color = SecondaryInk,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                if (runtimeState.isRunning && runtimeState.mdnsRegistered) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = SuccessSoft,
                                    ) {
                                        Text(
                                            text = "Bonjour",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = SuccessGreen,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = shownAddr,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                                color = PrimaryInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (runtimeState.addressLabel != null) {
                            Text(
                                text = "复制",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = SongIndigoAccent,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            runtimeState.lastError?.takeIf { it.isNotBlank() }?.let { errMsg ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = DangerSoft,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = DangerRed,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = errMsg,
                            fontSize = 11.5.sp,
                            color = DangerRed,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Button(
                onClick = onStartPairing,
                enabled = !isPairing,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SongIndigoAccent),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
            ) {
                if (isPairing) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "正在与 Mac 配对…",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                } else {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "扫码连接 Mac",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun DismissibleStatusBanner(
    isOk: Boolean,
    message: String,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isOk) SuccessSoft else DangerSoft,
        border = BorderStroke(
            width = 1.dp,
            color = (if (isOk) SuccessGreen else DangerRed).copy(alpha = 0.25f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (isOk) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                tint = if (isOk) SuccessGreen else DangerRed,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                fontSize = 12.sp,
                color = if (isOk) SuccessGreen else DangerRed,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "关闭提示",
                    tint = SecondaryInk,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun PermissionsAndKeepaliveCard(
    hasAllFiles: Boolean,
    hasMediaAccess: Boolean,
    hasNotifications: Boolean,
    keepaliveState: KeepaliveState,
    onAuthorizeStorage: () -> Unit,
    onAuthorizeMediaOnly: () -> Unit,
    onAuthorizeNotifications: () -> Unit,
    onOpenBatteryOptimization: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onConfirmKeepalive: () -> Unit,
) {
    val needsNotifications = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifications
    val needsKeepalive = BackgroundKeepalivePolicy.shouldPromptUser(keepaliveState)
    val pendingCount =
        (if (!hasAllFiles) 1 else 0) +
            (if (needsNotifications) 1 else 0) +
            (if (needsKeepalive) 1 else 0)

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        border = BorderStroke(1.dp, BorderSubtle),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "权限与运行保障",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PrimaryInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (pendingCount == 0) SuccessSoft else WarningSoft,
                ) {
                    Text(
                        text = if (pendingCount == 0) "全部就绪" else "待配置 $pendingCount 项",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (pendingCount == 0) SuccessGreen else WarningAmber,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }

            PermissionRow(
                title = when {
                    hasAllFiles -> "所有文件访问"
                    hasMediaAccess -> "当前仅授权相册（只读模式）"
                    else -> "需要文件或相册访问权限"
                },
                subtitle = if (hasAllFiles) {
                    "Mac 可完整浏览全盘目录、相册与双向传输"
                } else {
                    "授予「所有文件访问」即可支持上传、删改与浏览全盘"
                },
                granted = hasAllFiles,
                partial = !hasAllFiles && hasMediaAccess,
                grantedLabel = "已授权",
                actionLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "去授权" else "授权存储",
                onAction = onAuthorizeStorage,
            )

            if (!hasAllFiles && !hasMediaAccess && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                OutlinedButton(
                    onClick = onAuthorizeMediaOnly,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, BorderSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "仅授权查看照片与视频（只读相册模式）",
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                HorizontalDivider(color = BorderSubtle)
                PermissionRow(
                    title = "前台服务通知",
                    subtitle = if (hasNotifications) {
                        "已在状态栏展示连接状态，切后台更稳定"
                    } else {
                        "建议允许通知，用于在状态栏保留前台保活提示"
                    },
                    granted = hasNotifications,
                    partial = false,
                    grantedLabel = "已开启",
                    actionLabel = "允许",
                    onAction = onAuthorizeNotifications,
                )
            }

            HorizontalDivider(color = BorderSubtle)

            when (keepaliveState) {
                KeepaliveState.SYSTEM_ALLOWED -> {
                    PermissionRow(
                        title = "后台保活运行",
                        subtitle = "系统已允许本应用无限制后台运行",
                        granted = true,
                        partial = false,
                        grantedLabel = "已开启",
                        actionLabel = "",
                        onAction = {},
                    )
                }
                KeepaliveState.USER_CONFIRMED -> {
                    PermissionRow(
                        title = "后台保活运行",
                        subtitle = "已确认在系统耗电管理中开启完全后台行为",
                        granted = true,
                        partial = false,
                        grantedLabel = "已开启",
                        actionLabel = "",
                        onAction = {},
                    )
                }
                KeepaliveState.RESTRICTED -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PermissionRow(
                            title = "后台运行已被系统限制",
                            subtitle = "系统当前禁止后台行为，息屏会断开连接。请前往应用详情 -> 耗电管理开启「允许完全后台行为」",
                            granted = false,
                            partial = false,
                            grantedLabel = "",
                            actionLabel = "去设置",
                            onAction = onOpenAppDetails,
                        )
                    }
                }
                KeepaliveState.NEEDS_SETUP -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = WarningAmber,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = "后台保活运行（建议开启）",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = PrimaryInk,
                                )
                                Text(
                                    text = "请忽略电池优化，或在应用详情 -> 耗电管理中开启「允许完全后台行为」并锁定卡片，防止息屏断连",
                                    fontSize = 11.5.sp,
                                    color = SecondaryInk,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 30.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CompactActionPill(
                                label = "电池优化",
                                containerColor = SongIndigoSoft,
                                contentColor = SongIndigoAccent,
                                onClick = onOpenBatteryOptimization,
                            )
                            CompactActionPill(
                                label = "应用详情",
                                containerColor = SurfaceSubtle,
                                contentColor = PrimaryInk,
                                border = BorderStroke(1.dp, BorderSubtle),
                                onClick = onOpenAppDetails,
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            TextButton(
                                onClick = onConfirmKeepalive,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text(
                                    text = "我已开启",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = SongIndigoAccent,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrustedMacsCard(
    trustedMacs: List<TrustedMac>,
    onRemoveMac: (TrustedMac) -> Unit,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        border = BorderStroke(1.dp, BorderSubtle),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "已信任的 Mac",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PrimaryInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = SurfaceSubtle,
                    border = BorderStroke(1.dp, BorderSubtle),
                ) {
                    Text(
                        text = "${trustedMacs.size} 台",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = SecondaryInk,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }

            if (trustedMacs.isEmpty()) {
                Text(
                    text = "暂未配对任何电脑。点击上方「扫码连接 Mac」，配对一次后同 Wi-Fi 即可自动连入。",
                    fontSize = 12.sp,
                    color = SecondaryInk,
                )
            } else {
                trustedMacs.forEachIndexed { idx, mac ->
                    if (idx > 0) HorizontalDivider(color = BorderSubtle)
                    TrustedMacRow(
                        mac = mac,
                        onRemove = { onRemoveMac(mac) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsAndAboutCard(
    updateState: CompanionUpdateState,
    onOpenUpdates: () -> Unit,
    onOpenAppDetails: () -> Unit,
) {
    val updateSubtitle = when (updateState) {
        CompanionUpdateState.Checking -> "正在检查 GitHub Releases 更新…"
        is CompanionUpdateState.Available -> "发现新版本 v${updateState.release.versionName}，点击查看详情"
        is CompanionUpdateState.Downloading -> "正在下载 v${updateState.versionName} (${(updateState.progress * 100).toInt()}%)"
        is CompanionUpdateState.ReadyToInstall -> "新版 v${updateState.versionName} 已就绪，点击立即安装"
        is CompanionUpdateState.UpToDate -> "当前已是最新版本 v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})"
        is CompanionUpdateState.Error -> "检查更新失败，点击重试 · 当前 v${BuildConfig.VERSION_NAME}"
        CompanionUpdateState.Idle -> "当前版本 v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})"
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        border = BorderStroke(1.dp, BorderSubtle),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenUpdates)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "检查更新",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = PrimaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = updateSubtitle,
                        fontSize = 11.5.sp,
                        color = SecondaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                when (updateState) {
                    CompanionUpdateState.Checking -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = SongIndigoAccent,
                        )
                    }
                    is CompanionUpdateState.ReadyToInstall -> {
                        Surface(shape = RoundedCornerShape(999.dp), color = SuccessSoft) {
                            Text(
                                text = "安装",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = SuccessGreen,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    is CompanionUpdateState.Available -> {
                        Surface(shape = RoundedCornerShape(999.dp), color = SongIndigoAccent) {
                            Text(
                                text = "有新版",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = "检查",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = SongIndigoAccent,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MutedInk,
                    modifier = Modifier.size(18.dp),
                )
            }

            HorizontalDivider(
                color = BorderSubtle,
                modifier = Modifier.padding(vertical = 8.dp),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenAppDetails)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "系统后台与耗电设置",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = PrimaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "前往应用详情调整耗电管理、自启动或系统权限",
                        fontSize = 11.5.sp,
                        color = SecondaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MutedInk,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun QuickSettingsTipBanner() {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SurfaceSubtle,
        border = BorderStroke(1.dp, BorderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                tint = SongIndigoAccent,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(15.dp),
            )
            Text(
                text = "小技巧：下拉手机控制中心并编辑快捷开关，添加「HarmonyDroid」磁贴后，不用打开 App 即可一键启停无线服务。",
                fontSize = 11.5.sp,
                color = SecondaryInk,
            )
        }
    }
}

@Composable
private fun CompactActionPill(
    label: String,
    containerColor: Color,
    contentColor: Color,
    border: BorderStroke? = null,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        border = border,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun CompanionUpdateDialog(
    state: CompanionUpdateState,
    onDismiss: () -> Unit,
    onCheckNow: () -> Unit,
    onDownloadRelease: (CompanionRemoteRelease) -> Unit,
    onInstallApk: (String) -> Unit,
    onOpenReleasesPage: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "HarmonyDroid 无线伴侣 · 软件更新",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = PrimaryInk,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "当前版本：v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                    fontSize = 12.5.sp,
                    color = SecondaryInk,
                )
                when (state) {
                    CompanionUpdateState.Idle, CompanionUpdateState.Checking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = SongIndigoAccent,
                            )
                            Text("正在检查 GitHub Releases 更新…", fontSize = 13.sp, color = PrimaryInk)
                        }
                    }
                    is CompanionUpdateState.UpToDate -> {
                        Text(
                            text = "当前已是最新版本（线上最新：v${state.latestVersion}）",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = SuccessGreen,
                        )
                        state.note?.let {
                            Text(text = it, fontSize = 12.sp, color = SecondaryInk)
                        }
                    }
                    is CompanionUpdateState.Available -> {
                        val rel = state.release
                        Text(
                            text = "发现新版本：v${rel.versionName}${if (rel.releaseDate.isNotEmpty()) " (${rel.releaseDate})" else ""}",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SongIndigoAccent,
                        )
                        if (rel.releaseNotes.isNotBlank()) {
                            Text(
                                text = rel.releaseNotes.take(400),
                                fontSize = 12.sp,
                                color = PrimaryInk,
                            )
                        }
                    }
                    is CompanionUpdateState.Downloading -> {
                        Text(
                            text = "正在下载 v${state.versionName} (${(state.progress * 100).toInt()}%)",
                            fontSize = 13.sp,
                            color = PrimaryInk,
                        )
                        LinearProgressIndicator(
                            progress = { state.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = SongIndigoAccent,
                        )
                    }
                    is CompanionUpdateState.ReadyToInstall -> {
                        val sourceLabel = if (state.source == UpdateSource.LAN_MAC) "同局域网 Mac 推送" else "GitHub Releases"
                        Text(
                            text = "新版 v${state.versionName} (Build ${state.versionCode}) 已下载并校验通过（来源：$sourceLabel）",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SuccessGreen,
                        )
                        state.releaseNotes?.takeIf { it.isNotBlank() }?.let { notes ->
                            Text(text = notes.take(300), fontSize = 12.sp, color = SecondaryInk)
                        }
                    }
                    is CompanionUpdateState.Error -> {
                        Text(
                            text = state.message,
                            fontSize = 12.5.sp,
                            color = DangerRed,
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (state) {
                is CompanionUpdateState.Available -> {
                    Button(
                        onClick = { onDownloadRelease(state.release) },
                        colors = ButtonDefaults.buttonColors(containerColor = SongIndigoAccent),
                    ) {
                        Text("立即下载", maxLines = 1, softWrap = false)
                    }
                }
                is CompanionUpdateState.ReadyToInstall -> {
                    Button(
                        onClick = { onInstallApk(state.apkPath) },
                        colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen),
                    ) {
                        Text("立即安装", maxLines = 1, softWrap = false)
                    }
                }
                is CompanionUpdateState.UpToDate, is CompanionUpdateState.Error -> {
                    Button(
                        onClick = onCheckNow,
                        colors = ButtonDefaults.buttonColors(containerColor = SongIndigoAccent),
                    ) {
                        Text("重新检查", maxLines = 1, softWrap = false)
                    }
                }
                CompanionUpdateState.Idle, CompanionUpdateState.Checking, is CompanionUpdateState.Downloading -> Unit
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val releasePageUrl = (state as? CompanionUpdateState.Available)?.release?.htmlUrl
                    ?: CompanionUpdateManager.GITHUB_RELEASES_PAGE
                TextButton(onClick = { onOpenReleasesPage(releasePageUrl) }) {
                    Text("GitHub", color = SongIndigoAccent, maxLines = 1, softWrap = false)
                }
                TextButton(onClick = onDismiss) {
                    Text("关闭", maxLines = 1, softWrap = false)
                }
            }
        },
    )
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    partial: Boolean,
    grantedLabel: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = when {
                granted -> SuccessGreen
                partial -> WarningAmber
                else -> DangerRed
            },
            modifier = Modifier.size(20.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PrimaryInk)
            Text(subtitle, fontSize = 11.5.sp, color = SecondaryInk)
        }
        if (granted) {
            Text(
                text = grantedLabel,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = SuccessGreen,
                maxLines = 1,
                softWrap = false,
            )
        } else {
            CompactActionPill(
                label = actionLabel,
                containerColor = SongIndigoSoft,
                contentColor = SongIndigoAccent,
                onClick = onAction,
            )
        }
    }
}

@Composable
private fun TrustedMacRow(
    mac: TrustedMac,
    onRemove: () -> Unit,
) {
    val formatter = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = SongIndigoSoft,
            modifier = Modifier.size(32.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = SongIndigoAccent,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = mac.macName,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = PrimaryInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "配对于 ${formatter.format(Date(mac.pairedAtMs))}",
                fontSize = 11.5.sp,
                color = SecondaryInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onRemove) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = "取消信任",
                tint = DangerRed.copy(alpha = 0.85f),
            )
        }
    }
}

private fun hasNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val pm = context.getSystemService(PowerManager::class.java) ?: return true
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

private fun isAppBackgroundRestricted(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
    val am = context.getSystemService(ActivityManager::class.java) ?: return false
    return am.isBackgroundRestricted
}

private fun loadKeepaliveConfirmed(context: Context): Boolean {
    return context
        .getSharedPreferences(BackgroundKeepalivePolicy.PREFS_NAME, Context.MODE_PRIVATE)
        .getBoolean(BackgroundKeepalivePolicy.KEY_KEEPALIVE_CONFIRMED, false)
}

private fun saveKeepaliveConfirmed(context: Context, confirmed: Boolean) {
    context
        .getSharedPreferences(BackgroundKeepalivePolicy.PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(BackgroundKeepalivePolicy.KEY_KEEPALIVE_CONFIRMED, confirmed)
        .apply()
}

private fun openAllFilesSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val packageIntent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        )
        runCatching { context.startActivity(packageIntent) }.onFailure {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
    }
}

private fun openBatteryOptimizationSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${context.packageName}"),
    )
    runCatching { context.startActivity(intent) }.onFailure {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}

private fun openAppDetailsSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}"),
    )
    runCatching { context.startActivity(intent) }.onFailure {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS))
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText("HarmonyDroid Address", text))
    Toast.makeText(context, "已复制 $text", Toast.LENGTH_SHORT).show()
}
