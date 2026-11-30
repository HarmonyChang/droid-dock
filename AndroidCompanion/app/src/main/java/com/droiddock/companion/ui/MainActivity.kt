package com.droiddock.companion.ui

import android.Manifest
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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.droiddock.companion.BuildConfig
import com.droiddock.companion.data.TrustStore
import com.droiddock.companion.data.TrustedMac
import com.droiddock.companion.pairing.PairingClient
import com.droiddock.companion.server.AndroidStorageProvider
import com.droiddock.companion.service.CompanionForegroundService
import com.droiddock.companion.service.CompanionServiceState
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SongIndigoAccent = Color(0xFF2C5E8A)
private val SongIndigoSoft = Color(0xFFE7EFF7)
private val PageBackground = Color(0xFFF4F6F9)
private val CardBackground = Color(0xFFFFFFFF)
private val PrimaryInk = Color(0xFF1A222C)
private val SecondaryInk = Color(0xFF647282)
private val SuccessGreen = Color(0xFF2B7A58)
private val WarningAmber = Color(0xFFC27D1A)
private val DangerRed = Color(0xFFB53E3E)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val trustStore = TrustStore.create(this)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = SongIndigoAccent,
                    background = PageBackground,
                    surface = CardBackground,
                ),
            ) {
                CompanionHomeScreen(trustStore = trustStore)
            }
        }
    }
}

@Composable
private fun CompanionHomeScreen(trustStore: TrustStore) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val runtimeState by CompanionServiceState.state.collectAsState()
    var trustedMacs by remember { mutableStateOf(trustStore.listTrustedMacs()) }
    var hasAllFiles by remember { mutableStateOf(AndroidStorageProvider.hasAllFilesPermission(context)) }
    var hasMediaAccess by remember { mutableStateOf(AndroidStorageProvider.hasAnyMediaPermission(context)) }
    var hasNotifications by remember { mutableStateOf(hasNotificationPermission(context)) }
    var isIgnoringBattery by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }
    var lanIpFallback by remember { mutableStateOf(AndroidStorageProvider.findLanIPv4Address()) }

    var showScanner by remember { mutableStateOf(false) }
    var isPairing by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    fun refreshPermissionsAndMacs() {
        hasAllFiles = AndroidStorageProvider.hasAllFilesPermission(context)
        hasMediaAccess = AndroidStorageProvider.hasAnyMediaPermission(context)
        hasNotifications = hasNotificationPermission(context)
        isIgnoringBattery = isIgnoringBatteryOptimizations(context)
        lanIpFallback = AndroidStorageProvider.findLanIPv4Address()
        trustedMacs = trustStore.listTrustedMacs()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPermissionsAndMacs()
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
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 顶部品牌标题区
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "DroidDock 无线伴侣",
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryInk,
                )
                Text(
                    text = "同一 Wi-Fi 下极速浏览相册与全盘互传",
                    fontSize = 12.5.sp,
                    color = SecondaryInk,
                )
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = SongIndigoSoft,
            ) {
                Text(
                    text = "v${BuildConfig.VERSION_NAME}",
                    color = SongIndigoAccent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }

        // 服务状态与开关卡片
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = CardBackground),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(if (runtimeState.isRunning) SuccessGreen else SecondaryInk.copy(alpha = 0.4f)),
                        )
                        Column {
                            Text(
                                text = if (runtimeState.isRunning) "无线服务运行中" else "无线服务未开启",
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PrimaryInk,
                            )
                            val sub = when {
                                runtimeState.isRunning && !runtimeState.connectedMacName.isNullOrEmpty() ->
                                    "已连接：${runtimeState.connectedMacName}"
                                runtimeState.isRunning -> "等待同一 Wi-Fi 下的 Mac 自动连入"
                                else -> "开启后 Mac 将通过局域网自动发现本机"
                            }
                            Text(
                                text = sub,
                                fontSize = 12.sp,
                                color = if (!runtimeState.connectedMacName.isNullOrEmpty()) SuccessGreen else SecondaryInk,
                            )
                        }
                    }

                    Switch(
                        checked = runtimeState.isRunning,
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifications) {
                                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                CompanionForegroundService.start(context)
                            } else {
                                CompanionForegroundService.stop(context)
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = SongIndigoAccent,
                        ),
                    )
                }

                val shownAddr = runtimeState.addressLabel
                    ?: lanIpFallback?.let { "$it（服务未开启）" }
                if (!shownAddr.isNullOrEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = PageBackground,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = runtimeState.addressLabel != null) {
                                runtimeState.addressLabel?.let { copyToClipboard(context, it) }
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text("局域网地址", fontSize = 11.sp, color = SecondaryInk)
                                Text(
                                    text = shownAddr,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = PrimaryInk,
                                )
                            }
                            if (runtimeState.isRunning) {
                                Text(
                                    text = if (runtimeState.mdnsRegistered) "Bonjour 已广播 · 点击复制" else "点击复制",
                                    fontSize = 11.sp,
                                    color = SongIndigoAccent,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 扫码连接按钮
        Button(
            onClick = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    showScanner = true
                } else {
                    cameraLauncher.launch(Manifest.permission.CAMERA)
                }
            },
            enabled = !isPairing,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SongIndigoAccent),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
        ) {
            if (isPairing) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("正在与 Mac 配对…", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            } else {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("扫码连接 Mac", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        statusBanner?.let { (isOk, msg) ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isOk) SuccessGreen.copy(alpha = 0.12f) else DangerRed.copy(alpha = 0.12f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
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
                        text = msg,
                        fontSize = 12.5.sp,
                        color = if (isOk) SuccessGreen else DangerRed,
                    )
                }
            }
        }

        // 权限状态与快捷授权引导卡
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = CardBackground),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "系统权限状态",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PrimaryInk,
                )

                PermissionRow(
                    title = if (hasAllFiles) "所有文件访问权限（已完整授权）" else if (hasMediaAccess) "当前仅授权相册（只读模式）" else "需要文件或相册访问权限",
                    subtitle = if (hasAllFiles) {
                        "Mac 可完整浏览全盘目录、相册与双向传输"
                    } else {
                        "授予「所有文件访问」即可支持上传、删改与浏览全盘"
                    },
                    granted = hasAllFiles,
                    partial = !hasAllFiles && hasMediaAccess,
                    actionLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "去授权" else "授权存储",
                    onAction = {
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
                )

                if (!hasAllFiles && !hasMediaAccess && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    OutlinedButton(
                        onClick = {
                            mediaPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.READ_MEDIA_IMAGES,
                                    Manifest.permission.READ_MEDIA_VIDEO,
                                ),
                            )
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("仅授权查看照片与视频（只读相册模式）", fontSize = 12.5.sp)
                    }
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifications) {
                    HorizontalDivider(color = PageBackground)
                    PermissionRow(
                        title = "通知权限（建议允许）",
                        subtitle = "用于在状态栏保留前台连接提示，防止切后台断线",
                        granted = false,
                        partial = false,
                        actionLabel = "允许",
                        onAction = {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                    )
                }

                if (!isIgnoringBattery) {
                    HorizontalDivider(color = PageBackground)
                    PermissionRow(
                        title = "后台电池优化保护",
                        subtitle = "息屏传几十 GB 大目录时，建议允许无限制后台运行",
                        granted = false,
                        partial = true,
                        actionLabel = "设置",
                        onAction = { openBatteryOptimizationSettings(context) },
                    )
                }
            }
        }

        // 已信任的 Mac 列表
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = CardBackground),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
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
                        text = "已信任的 Mac (${trustedMacs.size})",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PrimaryInk,
                    )
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = SecondaryInk,
                        modifier = Modifier.size(16.dp),
                    )
                }

                if (trustedMacs.isEmpty()) {
                    Text(
                        text = "暂未配对任何电脑。点击上方「扫码连接 Mac」，扫描一次后同 Wi-Fi 即可自动连入。",
                        fontSize = 12.5.sp,
                        color = SecondaryInk,
                    )
                } else {
                    trustedMacs.forEachIndexed { idx, mac ->
                        if (idx > 0) HorizontalDivider(color = PageBackground)
                        TrustedMacRow(
                            mac = mac,
                            onRemove = {
                                trustStore.remove(mac.macId)
                                trustedMacs = trustStore.listTrustedMacs()
                                statusBanner = true to "已撤销「${mac.macName}」的免密连接信任"
                            },
                        )
                    }
                }
            }
        }

        // 快捷磁贴小贴士
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                tint = SecondaryInk,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = "小技巧：手机顶部下拉控制中心 → 编辑快捷开关，可把「DroidDock」磁贴放到控制中心，以后不用打开 App 即可一键连 Mac。",
                fontSize = 11.5.sp,
                color = SecondaryInk,
            )
        }
    }

    if (showScanner) {
        QrScannerDialog(
            onDismiss = { showScanner = false },
            onResult = { rawQr ->
                showScanner = false
                val payload = PairingClient.parseQrPayload(rawQr)
                if (payload == null) {
                    statusBanner = false to "未识别到 DroidDock 配对二维码，请扫描无线弹窗左侧伴生配对码"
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
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    partial: Boolean,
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
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PrimaryInk)
            Text(subtitle, fontSize = 11.5.sp, color = SecondaryInk)
        }
        if (!granted) {
            TextButton(onClick = onAction) {
                Text(actionLabel, color = SongIndigoAccent, fontWeight = FontWeight.SemiBold)
            }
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
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(mac.macName, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = PrimaryInk)
            Text(
                text = "配对于 ${formatter.format(Date(mac.pairedAtMs))}",
                fontSize = 11.5.sp,
                color = SecondaryInk,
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

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText("DroidDock Address", text))
    Toast.makeText(context, "已复制 $text", Toast.LENGTH_SHORT).show()
}
