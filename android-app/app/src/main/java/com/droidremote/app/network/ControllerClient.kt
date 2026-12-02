package com.droidremote.app.network

import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.droidremote.app.protocol.FrameCodec
import com.droidremote.app.protocol.ProtocolJson
import com.droidremote.app.protocol.QualityPreset
import com.droidremote.app.protocol.RemoteAppInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class ControllerSessionState(
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val remoteDeviceName: String = "",
    val remoteWidth: Int = 1080,
    val remoteHeight: Int = 2400,
    val currentFrame: ImageBitmap? = null,
    val remoteApps: List<RemoteAppInfo> = emptyList(),
    val isLoadingApps: Boolean = false,
    val qualityPreset: QualityPreset = QualityPreset.BALANCED,
    val fpsEstimate: Int = 0
)

/**
 * 控制端客户端：
 * 连接中继服务器或被控端直连地址，实时解码远端画面并下发触控、全局按键及打开软件指令。
 */
class ControllerClient {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var okHttpClient: OkHttpClient? = null
    private var webSocket: WebSocket? = null
    private val decodingFrame = AtomicBoolean(false)

    private val _state = MutableStateFlow(ControllerSessionState())
    val state: StateFlow<ControllerSessionState> = _state.asStateFlow()

    private val _toastEvent = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvent: SharedFlow<String> = _toastEvent.asSharedFlow()

    private var framesInSecond = 0
    private var fpsWindowStart = System.currentTimeMillis()

    fun connect(wsUrl: String, deviceId: String, pin: String) {
        disconnect()

        val trimmedUrl = wsUrl.trim()
        val request = runCatching {
            Request.Builder().url(trimmedUrl).build()
        }.getOrElse {
            _toastEvent.tryEmit("连接地址格式无效：$trimmedUrl")
            return
        }

        _state.value = ControllerSessionState(isConnecting = true)

        val client = OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        okHttpClient = client

        val myName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(
                    ProtocolJson.joinSession(
                        deviceId = deviceId.trim(),
                        pin = pin.trim(),
                        controllerName = myName
                    )
                )
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val json = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (json.optString("type")) {
                    "session_joined" -> {
                        val remoteName = json.optString("deviceName", "远端 Android")
                        val w = json.optInt("screenWidth", 1080)
                        val h = json.optInt("screenHeight", 2400)
                        _state.value = _state.value.copy(
                            isConnecting = false,
                            isConnected = true,
                            remoteDeviceName = remoteName,
                            remoteWidth = w,
                            remoteHeight = h
                        )
                        // 连接成功后同步当前画质并预拉取已安装软件列表
                        webSocket.send(ProtocolJson.streamConfig(_state.value.qualityPreset.config))
                        requestAppList()
                    }

                    "screen_info" -> {
                        val w = json.optInt("screenWidth", _state.value.remoteWidth)
                        val h = json.optInt("screenHeight", _state.value.remoteHeight)
                        _state.value = _state.value.copy(remoteWidth = w, remoteHeight = h)
                    }

                    "app_list" -> {
                        scope.launch {
                            val apps = ProtocolJson.parseAppList(json)
                            _state.value = _state.value.copy(
                                remoteApps = apps,
                                isLoadingApps = false
                            )
                        }
                    }

                    "action_result" -> {
                        val msg = json.optString("message")
                        if (msg.isNotBlank()) {
                            _toastEvent.tryEmit(msg)
                        }
                    }

                    "host_disconnected" -> {
                        _toastEvent.tryEmit("被控端已断开共享")
                        disconnect()
                    }

                    "error" -> {
                        val msg = json.optString("message", "连接失败")
                        _toastEvent.tryEmit(msg)
                        disconnect()
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val raw = bytes.toByteArray()
                val header = FrameCodec.decodeHeader(raw) ?: return

                // 立即回复 ACK 以维持流水线顺畅
                webSocket.send(ProtocolJson.frameAck(header.seq))

                // 若上一帧仍在解码则丢弃中间帧，保证画面始终最新
                if (!decodingFrame.compareAndSet(false, true)) return

                scope.launch {
                    try {
                        val bitmap = BitmapFactory.decodeByteArray(
                            raw,
                            header.payloadOffset,
                            raw.size - header.payloadOffset
                        )
                        if (bitmap != null) {
                            val now = System.currentTimeMillis()
                            framesInSecond++
                            var fps = _state.value.fpsEstimate
                            if (now - fpsWindowStart >= 1000L) {
                                fps = framesInSecond
                                framesInSecond = 0
                                fpsWindowStart = now
                            }

                            _state.value = _state.value.copy(
                                remoteWidth = if (header.width > 0) header.width else _state.value.remoteWidth,
                                remoteHeight = if (header.height > 0) header.height else _state.value.remoteHeight,
                                currentFrame = bitmap.asImageBitmap(),
                                fpsEstimate = fps
                            )
                        }
                    } finally {
                        decodingFrame.set(false)
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _toastEvent.tryEmit("连接中断：${t.localizedMessage ?: "网络不可达"}")
                disconnect()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (_state.value.isConnected || _state.value.isConnecting) {
                    disconnect()
                }
            }
        })
    }

    fun sendTap(normX: Float, normY: Float) {
        webSocket?.send(ProtocolJson.touchTap(normX, normY))
    }

    fun sendLongPress(normX: Float, normY: Float) {
        webSocket?.send(ProtocolJson.touchLongPress(normX, normY))
    }

    fun sendSwipe(startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long) {
        webSocket?.send(ProtocolJson.touchSwipe(startX, startY, endX, endY, durationMs))
    }

    fun sendGlobalAction(action: String) {
        webSocket?.send(ProtocolJson.globalAction(action))
    }

    fun requestAppList() {
        _state.value = _state.value.copy(isLoadingApps = true)
        webSocket?.send(ProtocolJson.getApps())
    }

    fun launchRemoteApp(packageName: String) {
        webSocket?.send(ProtocolJson.launchApp(packageName))
    }

    fun switchQuality(preset: QualityPreset) {
        _state.value = _state.value.copy(qualityPreset = preset)
        webSocket?.send(ProtocolJson.streamConfig(preset.config))
        _toastEvent.tryEmit("画质已切换为：${preset.label}")
    }

    fun disconnect() {
        runCatching { webSocket?.close(1000, "Controller closed") }
        webSocket = null
        runCatching { okHttpClient?.dispatcher?.executorService?.shutdown() }
        okHttpClient = null
        _state.value = ControllerSessionState()
    }

    fun release() {
        disconnect()
        scope.cancel()
    }
}
