package com.droidremote.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Phonelink
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.droidremote.app.network.HostConnectionMode
import com.droidremote.app.network.HostSessionConfig
import com.droidremote.app.service.HostForegroundService
import com.droidremote.app.service.RemoteAccessibilityService
import com.droidremote.app.util.AppLauncherManager
import kotlin.random.Random

@Composable
fun HomeDashboardScreen(
    isConnectingController: Boolean,
    onConnectRemote: (wsUrl: String, deviceId: String, pin: String) -> Unit,
    onRequestStartHost: (HostSessionConfig) -> Unit,
    onStopHost: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("droid_remote_prefs", Context.MODE_PRIVATE)
    }

    var selectedTab by remember { mutableIntStateOf(0) }

    // 共享的默认服务器地址
    var relayUrl by remember {
        mutableStateOf(
            prefs.getString("relay_url", "ws://relay.example.com:8787") ?: "ws://relay.example.com:8787"
        )
    }

    // 控制端状态
    var ctrlUseDirect by remember {
        mutableStateOf(prefs.getBoolean("ctrl_use_direct", false))
    }
    var ctrlDirectUrl by remember {
        mutableStateOf(
            prefs.getString("ctrl_direct_url", "ws://192.168.1.100:8989") ?: "ws://192.168.1.100:8989"
        )
    }
    var targetDeviceId by remember {
        mutableStateOf(prefs.getString("target_device_id", "") ?: "")
    }
    var targetPin by remember {
        mutableStateOf(prefs.getString("target_pin", "") ?: "")
    }

    // 被控端本机固定设备码与密码
    val myDeviceId = remember {
        prefs.getString("my_device_id", null) ?: run {
            val generated = Random.nextInt(100000, 999999).toString()
            prefs.edit().putString("my_device_id", generated).apply()
            generated
        }
    }
    var myPin by remember {
        mutableStateOf(
            prefs.getString("my_pin", null) ?: run {
                val generated = Random.nextInt(1000, 9999).toString()
                prefs.edit().putString("my_pin", generated).apply()
                generated
            }
        )
    }
    var hostMode by remember {
        mutableStateOf(
            if (prefs.getBoolean("host_direct_mode", false)) {
                HostConnectionMode.DIRECT_SERVER
            } else {
                HostConnectionMode.CLOUD_RELAY
            }
        )
    }
    var directPortText by remember {
        mutableStateOf(prefs.getString("direct_port", "8989") ?: "8989")
    }

    val hostRuntime by HostForegroundService.runtimeState.collectAsState()
    val accessibilityService by RemoteAccessibilityService.instance.collectAsState()
    val isAccessibilityOn = accessibilityService != null

    var hasOverlayPermission by remember {
        mutableStateOf(Settings.canDrawOverlays(context))
    }
    var localIps by remember {
        mutableStateOf(AppLauncherManager.getLocalIpv4Addresses())
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlayPermission = Settings.canDrawOverlays(context)
                localIps = AppLauncherManager.getLocalIpv4Addresses()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Text(
            text = "DroidRemote 安卓远控",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "免 Root 跨网同屏触控 · 快捷启动远端软件",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(16.dp))

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                icon = { Icon(Icons.Default.Phonelink, contentDescription = null) }
            ) {
                Text("远程控制他机")
            }
            SegmentedButton(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                icon = { Icon(Icons.Default.ScreenShare, contentDescription = null) }
            ) {
                Text("作为被控手机")
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        if (selectedTab == 0) {
            ControllerSetupPanel(
                useDirect = ctrlUseDirect,
                onToggleDirect = {
                    ctrlUseDirect = it
                    prefs.edit().putBoolean("ctrl_use_direct", it).apply()
                },
                relayUrl = relayUrl,
                onRelayUrlChange = {
                    relayUrl = it
                    prefs.edit().putString("relay_url", it).apply()
                },
                directUrl = ctrlDirectUrl,
                onDirectUrlChange = {
                    ctrlDirectUrl = it
                    prefs.edit().putString("ctrl_direct_url", it).apply()
                },
                targetDeviceId = targetDeviceId,
                onTargetDeviceIdChange = {
                    targetDeviceId = it
                    prefs.edit().putString("target_device_id", it).apply()
                },
                targetPin = targetPin,
                onTargetPinChange = {
                    targetPin = it
                    prefs.edit().putString("target_pin", it).apply()
                },
                isConnecting = isConnectingController,
                onConnectClick = {
                    val wsUrl = if (ctrlUseDirect) ctrlDirectUrl else relayUrl
                    val devId = if (ctrlUseDirect) "direct" else targetDeviceId
                    onConnectRemote(wsUrl, devId, targetPin)
                }
            )
        } else {
            HostSetupPanel(
                context = context,
                isAccessibilityOn = isAccessibilityOn,
                hasOverlayPermission = hasOverlayPermission,
                myDeviceId = myDeviceId,
                myPin = myPin,
                onPinChange = {
                    myPin = it
                    prefs.edit().putString("my_pin", it).apply()
                },
                hostMode = hostMode,
                onModeChange = {
                    hostMode = it
                    prefs.edit()
                        .putBoolean("host_direct_mode", it == HostConnectionMode.DIRECT_SERVER)
                        .apply()
                },
                relayUrl = relayUrl,
                onRelayUrlChange = {
                    relayUrl = it
                    prefs.edit().putString("relay_url", it).apply()
                },
                directPortText = directPortText,
                onDirectPortChange = {
                    directPortText = it
                    prefs.edit().putString("direct_port", it).apply()
                },
                localIps = localIps,
                isHostRunning = hostRuntime.isRunning,
                hostStatusText = hostRuntime.statusText,
                onStartClick = {
                    val port = directPortText.toIntOrNull()?.coerceIn(1024, 65535) ?: 8989
                    onRequestStartHost(
                        HostSessionConfig(
                            mode = hostMode,
                            relayUrl = relayUrl,
                            directPort = port,
                            deviceId = myDeviceId,
                            pin = myPin
                        )
                    )
                },
                onStopClick = onStopHost
            )
        }
    }
}

@Composable
private fun ControllerSetupPanel(
    useDirect: Boolean,
    onToggleDirect: (Boolean) -> Unit,
    relayUrl: String,
    onRelayUrlChange: (String) -> Unit,
    directUrl: String,
    onDirectUrlChange: (String) -> Unit,
    targetDeviceId: String,
    onTargetDeviceIdChange: (String) -> Unit,
    targetPin: String,
    onTargetPinChange: (String) -> Unit,
    isConnecting: Boolean,
    onConnectClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "连接方式",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !useDirect,
                    onClick = { onToggleDirect(false) },
                    label = { Text("跨网中继连接（推荐）") }
                )
                FilterChip(
                    selected = useDirect,
                    onClick = { onToggleDirect(true) },
                    label = { Text("局域网/组网直连") }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (!useDirect) {
                OutlinedTextField(
                    value = relayUrl,
                    onValueChange = onRelayUrlChange,
                    label = { Text("跨网中继服务器地址 (ws:// 或 wss://)") },
                    placeholder = { Text("ws://1.2.3.4:8787") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = targetDeviceId,
                    onValueChange = onTargetDeviceIdChange,
                    label = { Text("对方手机 6 位设备码") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                OutlinedTextField(
                    value = directUrl,
                    onValueChange = onDirectUrlChange,
                    label = { Text("被控手机直连地址 (Wi-Fi 或 Tailscale IP)") },
                    placeholder = { Text("ws://192.168.1.20:8989") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = targetPin,
                onValueChange = onTargetPinChange,
                label = { Text("连接密码 (PIN)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(18.dp))

            Button(
                onClick = onConnectClick,
                enabled = !isConnecting && targetPin.isNotBlank() && (useDirect || targetDeviceId.isNotBlank()),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = if (isConnecting) "正在建立远程连接..." else "立即连接远端手机",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun HostSetupPanel(
    context: Context,
    isAccessibilityOn: Boolean,
    hasOverlayPermission: Boolean,
    myDeviceId: String,
    myPin: String,
    onPinChange: (String) -> Unit,
    hostMode: HostConnectionMode,
    onModeChange: (HostConnectionMode) -> Unit,
    relayUrl: String,
    onRelayUrlChange: (String) -> Unit,
    directPortText: String,
    onDirectPortChange: (String) -> Unit,
    localIps: List<String>,
    isHostRunning: Boolean,
    hostStatusText: String,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit
) {
    // 1. 权限自检引导卡片
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "被控端必备权限自检",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            PermissionItemRow(
                title = "1. 无障碍远程操控服务",
                subtitle = if (isAccessibilityOn) "已开启：支持远端点击、滑动与导航按键" else "未开启：仅能看屏幕，无法远程触控点击",
                granted = isAccessibilityOn,
                actionLabel = "去开启",
                onAction = {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            PermissionItemRow(
                title = "2. 悬浮窗 / 后台拉起应用权限",
                subtitle = if (hasOverlayPermission) "已授权：支持在后台直接远程打开任意软件" else "建议授权：防止系统拦截后台打开软件",
                granted = hasOverlayPermission,
                actionLabel = "去授权",
                onAction = {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                    context.startActivity(intent)
                }
            )
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    // 2. 本机配对信息与网络模式卡片
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "本机 6 位设备码",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                    Text(
                        text = myDeviceId.chunked(3).joinToString(" "),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                IconButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("deviceId", myDeviceId))
                        Toast.makeText(context, "已复制设备码: $myDeviceId", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "复制设备码")
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = myPin,
                onValueChange = onPinChange,
                enabled = !isHostRunning,
                label = { Text("本机连接验证密码 (PIN)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = hostMode == HostConnectionMode.CLOUD_RELAY,
                    enabled = !isHostRunning,
                    onClick = { onModeChange(HostConnectionMode.CLOUD_RELAY) },
                    label = { Text("跨网中继待命") }
                )
                FilterChip(
                    selected = hostMode == HostConnectionMode.DIRECT_SERVER,
                    enabled = !isHostRunning,
                    onClick = { onModeChange(HostConnectionMode.DIRECT_SERVER) },
                    label = { Text("本机免服务器直连") }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (hostMode == HostConnectionMode.CLOUD_RELAY) {
                OutlinedTextField(
                    value = relayUrl,
                    onValueChange = onRelayUrlChange,
                    enabled = !isHostRunning,
                    label = { Text("跨网中继服务器地址") },
                    placeholder = { Text("ws://你的服务器IP:8787") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                OutlinedTextField(
                    value = directPortText,
                    onValueChange = onDirectPortChange,
                    enabled = !isHostRunning,
                    label = { Text("本机监听端口") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                val ipHint = if (localIps.isEmpty()) {
                    "未检测到局域网/组网 IP，请检查 Wi-Fi 或 Tailscale"
                } else {
                    "控制端直连可填：\n" + localIps.joinToString("\n") { "ws://$it:$directPortText" }
                }
                Text(
                    text = ipHint,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "当前状态：$hostStatusText",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = if (isHostRunning) Color(0xFF2EA043) else MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))

            if (!isHostRunning) {
                Button(
                    onClick = onStartClick,
                    enabled = myPin.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.ScreenShare, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("开启此手机远程被控共享", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                Button(
                    onClick = onStopClick,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDA3633)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.StopScreenShare, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("停止远程共享", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun PermissionItemRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = if (granted) Color(0xFF2EA043) else Color(0xFFD29922),
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!granted) {
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(onClick = onAction) {
                Text(actionLabel, fontSize = 12.sp)
            }
        }
    }
}
