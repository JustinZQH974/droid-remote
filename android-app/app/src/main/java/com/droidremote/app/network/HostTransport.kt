package com.droidremote.app.network

import android.os.Build
import com.droidremote.app.protocol.ProtocolJson
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import org.json.JSONObject
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class HostConnectionMode {
    CLOUD_RELAY,
    DIRECT_SERVER
}

data class HostSessionConfig(
    val mode: HostConnectionMode,
    val relayUrl: String,
    val directPort: Int,
    val deviceId: String,
    val pin: String
)

/**
 * 被控端双模通信层：
 * 1. CLOUD_RELAY：连接公网中继服务，支持 4G/5G/不同 Wi-Fi 跨网络穿透及断线自动重连
 * 2. DIRECT_SERVER：在本机直接开启 WebSocket 服务端，支持同局域网或 Tailscale 免服务器直连
 */
class HostTransport(
    private val config: HostSessionConfig,
    private val initialScreenSizeProvider: () -> Pair<Int, Int>,
    private val onStateChanged: (statusText: String, connectedControllers: Int) -> Unit,
    private val onControlMessage: (JSONObject) -> Unit
) {
    private val active = AtomicBoolean(false)
    private val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    // Cloud Relay Client
    private var okHttpClient: OkHttpClient? = null
    private var relayWs: WebSocket? = null

    // Direct Embedded Server
    private var directServer: WebSocketServer? = null
    private val authedDirectClients =
        Collections.synchronizedSet(HashSet<org.java_websocket.WebSocket>())

    fun start() {
        if (!active.compareAndSet(false, true)) return
        when (config.mode) {
            HostConnectionMode.CLOUD_RELAY -> startRelayConnection()
            HostConnectionMode.DIRECT_SERVER -> startDirectServer()
        }
    }

    private fun startRelayConnection() {
        val client = OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        okHttpClient = client
        connectRelayLoop(client)
    }

    private fun connectRelayLoop(client: OkHttpClient) {
        if (!active.get()) return
        onStateChanged("正在连接跨网中继服务器...", 0)

        val request = runCatching {
            Request.Builder().url(config.relayUrl.trim()).build()
        }.getOrElse {
            onStateChanged("中继服务器地址格式错误: ${config.relayUrl}", 0)
            return
        }

        relayWs = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val (w, h) = initialScreenSizeProvider()
                webSocket.send(
                    ProtocolJson.registerHost(
                        deviceId = config.deviceId,
                        pin = config.pin,
                        deviceName = deviceName,
                        screenWidth = w,
                        screenHeight = h
                    )
                )
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val json = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (json.optString("type")) {
                    "registered" -> {
                        onStateChanged("跨网待命（设备码: ${config.deviceId}）", 0)
                    }
                    "controller_connected" -> {
                        val ctrlName = json.optString("controllerName", "远端手机")
                        val count = json.optInt("activeControllers", 1)
                        onStateChanged("已连接控制端：$ctrlName", count)
                    }
                    "controller_disconnected" -> {
                        val count = json.optInt("activeControllers", 0)
                        val msg = if (count > 0) "仍有 $count 台控制端在线" else "跨网待命（设备码: ${config.deviceId}）"
                        onStateChanged(msg, count)
                    }
                    "error" -> {
                        onStateChanged("服务异常: ${json.optString("message")}", 0)
                    }
                    else -> {
                        onControlMessage(json)
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!active.get()) return
                onStateChanged("网络断开，3秒后自动重连 (${t.localizedMessage ?: "连接失败"})", 0)
                scheduleReconnect(client)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!active.get() || code == 4001) return
                onStateChanged("连接已关闭，正在重连...", 0)
                scheduleReconnect(client)
            }
        })
    }

    private fun scheduleReconnect(client: OkHttpClient) {
        Thread {
            try {
                Thread.sleep(3000L)
                if (active.get()) {
                    connectRelayLoop(client)
                }
            } catch (_: InterruptedException) {
            }
        }.start()
    }

    private fun startDirectServer() {
        val server = object : WebSocketServer(InetSocketAddress("0.0.0.0", config.directPort)) {
            override fun onStart() {
                isReuseAddr = true
                connectionLostTimeout = 25
                onStateChanged("直连服务已启动（端口 ${config.directPort}）", 0)
            }

            override fun onOpen(conn: org.java_websocket.WebSocket, handshake: ClientHandshake?) {
                // 等待 join_session 校验密码
            }

            override fun onMessage(conn: org.java_websocket.WebSocket, message: String) {
                val json = runCatching { JSONObject(message) }.getOrNull() ?: return
                val type = json.optString("type")

                if (type == "join_session") {
                    val pin = json.optString("pin").trim()
                    if (pin != config.pin) {
                        conn.send(
                            JSONObject().apply {
                                put("type", "error")
                                put("code", "AUTH_FAILED")
                                put("message", "连接密码错误")
                            }.toString()
                        )
                        conn.close(4003, "Invalid PIN")
                        return
                    }

                    authedDirectClients.add(conn)
                    val (w, h) = initialScreenSizeProvider()
                    conn.send(
                        JSONObject().apply {
                            put("type", "session_joined")
                            put("deviceId", config.deviceId)
                            put("deviceName", deviceName)
                            put("screenWidth", w)
                            put("screenHeight", h)
                        }.toString()
                    )
                    val ctrlName = json.optString("controllerName", "控制端")
                    onStateChanged("直连已建立：$ctrlName", authedDirectClients.size)
                    return
                }

                if (authedDirectClients.contains(conn)) {
                    onControlMessage(json)
                }
            }

            override fun onMessage(conn: org.java_websocket.WebSocket, message: ByteBuffer?) {}

            override fun onClose(
                conn: org.java_websocket.WebSocket,
                code: Int,
                reason: String?,
                remote: Boolean
            ) {
                if (authedDirectClients.remove(conn)) {
                    val count = authedDirectClients.size
                    val msg = if (count > 0) "直连控制中 ($count 台)" else "直连服务待命（端口 ${config.directPort}）"
                    onStateChanged(msg, count)
                }
            }

            override fun onError(conn: org.java_websocket.WebSocket?, ex: Exception?) {
                if (conn == null) {
                    onStateChanged("直连端口启动失败: ${ex?.localizedMessage ?: "端口被占用"}", 0)
                }
            }
        }
        server.isReuseAddr = true
        directServer = server
        server.start()
    }

    fun sendJson(jsonText: String) {
        when (config.mode) {
            HostConnectionMode.CLOUD_RELAY -> {
                relayWs?.send(jsonText)
            }
            HostConnectionMode.DIRECT_SERVER -> {
                synchronized(authedDirectClients) {
                    for (client in authedDirectClients) {
                        if (client.isOpen) client.send(jsonText)
                    }
                }
            }
        }
    }

    fun sendBinaryFrame(packet: ByteArray) {
        when (config.mode) {
            HostConnectionMode.CLOUD_RELAY -> {
                val ws = relayWs ?: return
                // 本地发送缓冲背压保护（防止弱网内存堆积）
                if (ws.queueSize() < 1_500_000L) {
                    ws.send(packet.toByteString(0, packet.size))
                }
            }
            HostConnectionMode.DIRECT_SERVER -> {
                synchronized(authedDirectClients) {
                    for (client in authedDirectClients) {
                        if (client.isOpen && !client.hasBufferedData()) {
                            client.send(packet)
                        }
                    }
                }
            }
        }
    }

    fun stop() {
        if (!active.compareAndSet(true, false)) return
        runCatching { relayWs?.close(1000, "Host stopped") }
        relayWs = null
        runCatching { okHttpClient?.dispatcher?.executorService?.shutdown() }
        okHttpClient = null

        synchronized(authedDirectClients) {
            authedDirectClients.clear()
        }
        runCatching { directServer?.stop(500) }
        directServer = null
    }
}
