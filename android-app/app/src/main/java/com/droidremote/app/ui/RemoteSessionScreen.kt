package com.droidremote.app.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidremote.app.network.ControllerClient
import com.droidremote.app.network.ControllerSessionState
import com.droidremote.app.protocol.QualityPreset
import com.droidremote.app.protocol.RemoteAppInfo
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteSessionScreen(
    state: ControllerSessionState,
    client: ControllerClient
) {
    var showAppDrawer by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E1117))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 顶部状态与画质控制栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF161B22))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.remoteDeviceName.ifBlank { "远端手机" },
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${state.remoteWidth}×${state.remoteHeight} · ${state.fpsEstimate} FPS",
                    color = Color(0xFF8B949E),
                    fontSize = 11.sp
                )
            }

            AssistChip(
                onClick = {
                    val presets = QualityPreset.entries
                    val next = presets[(presets.indexOf(state.qualityPreset) + 1) % presets.size]
                    client.switchQuality(next)
                },
                label = {
                    Text(
                        text = state.qualityPreset.label,
                        color = Color(0xFF58A6FF),
                        fontSize = 12.sp
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Speed,
                        contentDescription = null,
                        tint = Color(0xFF58A6FF),
                        modifier = Modifier.size(16.dp)
                    )
                },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = Color(0xFF21262D)
                )
            )

            Spacer(modifier = Modifier.width(6.dp))

            IconButton(
                onClick = { client.disconnect() },
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFDA3633))
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "断开连接",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // 中央实时屏幕与手势触控画布
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(4.dp),
            contentAlignment = Alignment.Center
        ) {
            val ratio = if (state.remoteWidth > 0 && state.remoteHeight > 0) {
                state.remoteWidth.toFloat() / state.remoteHeight.toFloat()
            } else {
                9f / 19.5f
            }

            RemoteTouchCanvas(
                frame = state.currentFrame,
                aspectRatio = ratio,
                onTap = { x, y -> client.sendTap(x, y) },
                onLongPress = { x, y -> client.sendLongPress(x, y) },
                onSwipe = { sx, sy, ex, ey, dur -> client.sendSwipe(sx, sy, ex, ey, dur) }
            )
        }

        // 底部远程操作栏（打开软件抽屉 + 全局系统按键）
        Surface(
            color = Color(0xFF161B22),
            tonalElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = {
                            if (state.remoteApps.isEmpty()) {
                                client.requestAppList()
                            }
                            showAppDrawer = true
                        },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Apps,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("打开软件", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }

                    RemoteNavIcon(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        label = "返回",
                        onClick = { client.sendGlobalAction("BACK") }
                    )
                    RemoteNavIcon(
                        icon = Icons.Default.Home,
                        label = "桌面",
                        onClick = { client.sendGlobalAction("HOME") }
                    )
                    RemoteNavIcon(
                        icon = Icons.Default.ViewCarousel,
                        label = "多任务",
                        onClick = { client.sendGlobalAction("RECENTS") }
                    )
                    RemoteNavIcon(
                        icon = Icons.Default.Notifications,
                        label = "通知",
                        onClick = { client.sendGlobalAction("NOTIFICATIONS") }
                    )
                    RemoteNavIcon(
                        icon = Icons.Default.Lock,
                        label = "锁屏",
                        onClick = { client.sendGlobalAction("LOCK_SCREEN") }
                    )
                }
            }
        }
    }

    if (showAppDrawer) {
        RemoteAppDrawerSheet(
            apps = state.remoteApps,
            isLoading = state.isLoadingApps,
            onRefresh = { client.requestAppList() },
            onDismiss = { showAppDrawer = false },
            onSelectApp = { app ->
                client.launchRemoteApp(app.packageName)
                showAppDrawer = false
            }
        )
    }
}

@Composable
private fun RemoteNavIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = Color(0xFFE6EDF3),
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            color = Color(0xFF8B949E),
            fontSize = 10.sp
        )
    }
}

@Composable
private fun RemoteTouchCanvas(
    frame: ImageBitmap?,
    aspectRatio: Float,
    onTap: (Float, Float) -> Unit,
    onLongPress: (Float, Float) -> Unit,
    onSwipe: (Float, Float, Float, Float, Long) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragCurrent by remember { mutableStateOf<Offset?>(null) }
    var tapIndicator by remember { mutableStateOf<Offset?>(null) }

    Box(
        modifier = Modifier
            .aspectRatio(aspectRatio)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black)
            .onSizeChanged { canvasSize = it }
            .pointerInput(Unit) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startPos = down.position
                    val startTime = System.currentTimeMillis()
                    var currentPos = startPos
                    var movedBeyondSlop = false
                    var longPressTriggered = false

                    dragStart = startPos
                    dragCurrent = startPos
                    tapIndicator = startPos

                    // 检测 520ms 内是否移动或抬起，若保持静止则触发远端长按
                    val eventWithinLongPress = withTimeoutOrNull(520L) {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                return@withTimeoutOrNull false // 已抬手 -> 轻点
                            }
                            currentPos = change.position
                            dragCurrent = currentPos
                            if ((currentPos - startPos).getDistance() > slop) {
                                movedBeyondSlop = true
                                return@withTimeoutOrNull true // 进入滑动模式
                            }
                        }
                        false
                    }

                    if (eventWithinLongPress == null && !movedBeyondSlop) {
                        // 超时未抬起且未滑动 -> 触发长按
                        longPressTriggered = true
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (canvasSize.width > 0 && canvasSize.height > 0) {
                            onLongPress(
                                (startPos.x / canvasSize.width).coerceIn(0f, 1f),
                                (startPos.y / canvasSize.height).coerceIn(0f, 1f)
                            )
                        }
                        // 等待手指最终抬起
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                        }
                    } else if (eventWithinLongPress == true) {
                        // 持续跟踪滑动轨迹直到抬手
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            currentPos = ch.position
                            dragCurrent = currentPos
                            ch.consume()
                            if (!ch.pressed) break
                        }
                    }

                    val elapsed = (System.currentTimeMillis() - startTime).coerceIn(90L, 1200L)
                    if (canvasSize.width > 0 && canvasSize.height > 0 && !longPressTriggered) {
                        if (movedBeyondSlop) {
                            onSwipe(
                                (startPos.x / canvasSize.width).coerceIn(0f, 1f),
                                (startPos.y / canvasSize.height).coerceIn(0f, 1f),
                                (currentPos.x / canvasSize.width).coerceIn(0f, 1f),
                                (currentPos.y / canvasSize.height).coerceIn(0f, 1f),
                                elapsed
                            )
                        } else {
                            onTap(
                                (startPos.x / canvasSize.width).coerceIn(0f, 1f),
                                (startPos.y / canvasSize.height).coerceIn(0f, 1f)
                            )
                        }
                    }

                    dragStart = null
                    dragCurrent = null
                    tapIndicator = null
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (frame != null) {
            Image(
                bitmap = frame,
                contentDescription = "远端手机实时画面",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color(0xFF58A6FF))
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "正在等待被控端传输首帧画面...",
                    color = Color(0xFF8B949E),
                    fontSize = 13.sp
                )
            }
        }

        // 绘制实时触控点与滑动轨迹反馈
        Canvas(modifier = Modifier.fillMaxSize()) {
            val s = dragStart
            val c = dragCurrent
            if (s != null && c != null && (c - s).getDistance() > 12f) {
                drawLine(
                    color = Color(0xAA58A6FF),
                    start = s,
                    end = c,
                    strokeWidth = 6f,
                    cap = StrokeCap.Round
                )
                drawCircle(color = Color(0xCC58A6FF), radius = 14f, center = c)
            } else {
                tapIndicator?.let { pt ->
                    drawCircle(color = Color(0x8858A6FF), radius = 18f, center = pt)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteAppDrawerSheet(
    apps: List<RemoteAppInfo>,
    isLoading: Boolean,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    onSelectApp: (RemoteAppInfo) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var keyword by remember { mutableStateOf("") }

    val filteredApps = remember(apps, keyword) {
        if (keyword.isBlank()) apps
        else apps.filter {
            it.name.contains(keyword, ignoreCase = true) ||
                it.packageName.contains(keyword, ignoreCase = true)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(520.dp)
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "远端手机已安装软件 (${apps.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRefresh) {
                    Icon(imageVector = Icons.Default.Refresh, contentDescription = "刷新应用列表")
                }
            }

            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                placeholder = { Text("搜索应用名称或包名（如：微信、设置）") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            )

            if (isLoading && apps.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("正在同步被控手机软件列表...", fontSize = 13.sp)
                    }
                }
            } else if (filteredApps.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("没有找到匹配的应用", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(filteredApps, key = { it.packageName }) { app ->
                        RemoteAppGridItem(app = app, onClick = { onSelectApp(app) })
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteAppGridItem(
    app: RemoteAppInfo,
    onClick: () -> Unit
) {
    val iconBitmap = remember(app.iconBase64) {
        if (app.iconBase64.isBlank()) null
        else runCatching {
            val bytes = Base64.decode(app.iconBase64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(6.dp)
    ) {
        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap,
                contentDescription = app.name,
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(10.dp))
            )
        } else {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Apps,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = app.name,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}
