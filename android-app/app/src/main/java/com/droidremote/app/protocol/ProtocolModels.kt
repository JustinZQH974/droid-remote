package com.droidremote.app.protocol

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class RemoteAppInfo(
    val name: String,
    val packageName: String,
    val iconBase64: String
)

data class StreamConfig(
    val quality: Int = 65,
    val maxFps: Int = 15,
    val scale: Float = 0.5f
)

enum class QualityPreset(val label: String, val config: StreamConfig) {
    SMOOTH("流畅省流", StreamConfig(quality = 52, maxFps = 12, scale = 0.42f)),
    BALANCED("均衡标准", StreamConfig(quality = 65, maxFps = 16, scale = 0.52f)),
    HD("高清高帧", StreamConfig(quality = 80, maxFps = 24, scale = 0.72f))
}

data class DecodedFrameHeader(
    val seq: Long,
    val width: Int,
    val height: Int,
    val payloadOffset: Int = 9
)

object FrameCodec {
    const val MAGIC_VIDEO_FRAME: Byte = 0x01
    private const val HEADER_SIZE = 9

    fun encodeFrame(seq: Long, width: Int, height: Int, imageBytes: ByteArray): ByteArray {
        val out = ByteArray(HEADER_SIZE + imageBytes.size)
        val buffer = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        buffer.put(MAGIC_VIDEO_FRAME)
        buffer.putInt((seq and 0xFFFFFFFFL).toInt())
        buffer.putShort((width and 0xFFFF).toShort())
        buffer.putShort((height and 0xFFFF).toShort())
        System.arraycopy(imageBytes, 0, out, HEADER_SIZE, imageBytes.size)
        return out
    }

    fun decodeHeader(packet: ByteArray): DecodedFrameHeader? {
        if (packet.size <= HEADER_SIZE || packet[0] != MAGIC_VIDEO_FRAME) return null
        val buffer = ByteBuffer.wrap(packet, 0, HEADER_SIZE).order(ByteOrder.BIG_ENDIAN)
        buffer.get() // skip magic
        val seq = buffer.int.toLong() and 0xFFFFFFFFL
        val width = buffer.short.toInt() and 0xFFFF
        val height = buffer.short.toInt() and 0xFFFF
        return DecodedFrameHeader(seq = seq, width = width, height = height, payloadOffset = HEADER_SIZE)
    }
}

object ProtocolJson {
    fun registerHost(
        deviceId: String,
        pin: String,
        deviceName: String,
        screenWidth: Int,
        screenHeight: Int
    ): String = JSONObject().apply {
        put("type", "register_host")
        put("deviceId", deviceId)
        put("pin", pin)
        put("deviceName", deviceName)
        put("screenWidth", screenWidth)
        put("screenHeight", screenHeight)
    }.toString()

    fun joinSession(deviceId: String, pin: String, controllerName: String): String =
        JSONObject().apply {
            put("type", "join_session")
            put("deviceId", deviceId)
            put("pin", pin)
            put("controllerName", controllerName)
        }.toString()

    fun screenInfo(screenWidth: Int, screenHeight: Int): String =
        JSONObject().apply {
            put("type", "screen_info")
            put("screenWidth", screenWidth)
            put("screenHeight", screenHeight)
        }.toString()

    fun touchTap(x: Float, y: Float): String =
        JSONObject().apply {
            put("type", "touch_tap")
            put("x", x.toDouble())
            put("y", y.toDouble())
        }.toString()

    fun touchLongPress(x: Float, y: Float, durationMs: Long = 650L): String =
        JSONObject().apply {
            put("type", "touch_long_press")
            put("x", x.toDouble())
            put("y", y.toDouble())
            put("durationMs", durationMs)
        }.toString()

    fun touchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 260L
    ): String = JSONObject().apply {
        put("type", "touch_swipe")
        put("startX", startX.toDouble())
        put("startY", startY.toDouble())
        put("endX", endX.toDouble())
        put("endY", endY.toDouble())
        put("durationMs", durationMs)
    }.toString()

    fun globalAction(action: String): String =
        JSONObject().apply {
            put("type", "global_action")
            put("action", action)
        }.toString()

    fun getApps(): String =
        JSONObject().apply {
            put("type", "get_apps")
        }.toString()

    fun launchApp(packageName: String): String =
        JSONObject().apply {
            put("type", "launch_app")
            put("packageName", packageName)
        }.toString()

    fun appList(apps: List<RemoteAppInfo>): String {
        val arr = JSONArray()
        for (app in apps) {
            arr.put(
                JSONObject().apply {
                    put("name", app.name)
                    put("packageName", app.packageName)
                    put("iconBase64", app.iconBase64)
                }
            )
        }
        return JSONObject().apply {
            put("type", "app_list")
            put("apps", arr)
        }.toString()
    }

    fun parseAppList(json: JSONObject): List<RemoteAppInfo> {
        val arr = json.optJSONArray("apps") ?: return emptyList()
        val result = ArrayList<RemoteAppInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            result.add(
                RemoteAppInfo(
                    name = item.optString("name"),
                    packageName = item.optString("packageName"),
                    iconBase64 = item.optString("iconBase64")
                )
            )
        }
        return result
    }

    fun actionResult(action: String, success: Boolean, message: String): String =
        JSONObject().apply {
            put("type", "action_result")
            put("action", action)
            put("success", success)
            put("message", message)
        }.toString()

    fun streamConfig(config: StreamConfig): String =
        JSONObject().apply {
            put("type", "stream_config")
            put("quality", config.quality)
            put("maxFps", config.maxFps)
            put("scale", config.scale.toDouble())
        }.toString()

    fun frameAck(seq: Long): String =
        JSONObject().apply {
            put("type", "frame_ack")
            put("seq", seq)
        }.toString()
}
