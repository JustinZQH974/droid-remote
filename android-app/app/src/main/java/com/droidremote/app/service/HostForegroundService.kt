package com.droidremote.app.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.droidremote.app.MainActivity
import com.droidremote.app.R
import com.droidremote.app.network.HostConnectionMode
import com.droidremote.app.network.HostSessionConfig
import com.droidremote.app.network.HostTransport
import com.droidremote.app.protocol.ProtocolJson
import com.droidremote.app.protocol.StreamConfig
import com.droidremote.app.util.AppLauncherManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

data class HostRuntimeState(
    val isRunning: Boolean = false,
    val statusText: String = "未启动共享",
    val activeControllers: Int = 0
)

/**
 * 被控端前台保活服务：
 * 统一编排 MediaProjection 屏幕采集、无障碍手势执行、远程应用启动以及跨网通信。
 */
class HostForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "droid_remote_host_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.droidremote.app.action.START_HOST"
        const val ACTION_STOP = "com.droidremote.app.action.STOP_HOST"

        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val EXTRA_MODE = "extra_mode"
        private const val EXTRA_RELAY_URL = "extra_relay_url"
        private const val EXTRA_DIRECT_PORT = "extra_direct_port"
        private const val EXTRA_DEVICE_ID = "extra_device_id"
        private const val EXTRA_PIN = "extra_pin"

        private val _runtimeState = MutableStateFlow(HostRuntimeState())
        val runtimeState: StateFlow<HostRuntimeState> = _runtimeState.asStateFlow()

        fun startHost(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            config: HostSessionConfig
        ) {
            val intent = Intent(context, HostForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
                putExtra(EXTRA_MODE, config.mode.name)
                putExtra(EXTRA_RELAY_URL, config.relayUrl)
                putExtra(EXTRA_DIRECT_PORT, config.directPort)
                putExtra(EXTRA_DEVICE_ID, config.deviceId)
                putExtra(EXTRA_PIN, config.pin)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopHost(context: Context) {
            val intent = Intent(context, HostForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var captureEngine: ScreenCaptureEngine? = null
    private var transport: HostTransport? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdownHost()
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_START) {
            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(EXTRA_RESULT_DATA)
            }

            if (resultData == null) {
                stopSelf()
                return START_NOT_STICKY
            }

            val config = HostSessionConfig(
                mode = runCatching {
                    HostConnectionMode.valueOf(
                        intent.getStringExtra(EXTRA_MODE) ?: HostConnectionMode.CLOUD_RELAY.name
                    )
                }.getOrDefault(HostConnectionMode.CLOUD_RELAY),
                relayUrl = intent.getStringExtra(EXTRA_RELAY_URL) ?: "",
                directPort = intent.getIntExtra(EXTRA_DIRECT_PORT, 8989),
                deviceId = intent.getStringExtra(EXTRA_DEVICE_ID) ?: "",
                pin = intent.getStringExtra(EXTRA_PIN) ?: ""
            )

            // 1. 必须先启动 Foreground Notification (MediaProjection 类型)，再获取 MediaProjection
            createNotificationChannel()
            val initialNotif = buildNotification("正在启动远程共享服务...")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    initialNotif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, initialNotif)
            }

            shutdownHost()
            acquireWakeLock()
            launchHostPipeline(resultCode, resultData, config)
        }

        return START_NOT_STICKY
    }

    private fun launchHostPipeline(
        resultCode: Int,
        resultData: Intent,
        config: HostSessionConfig
    ) {
        val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = runCatching {
            mpManager.getMediaProjection(resultCode, resultData)
        }.getOrNull()

        if (projection == null) {
            _runtimeState.value = HostRuntimeState(false, "录屏授权已失效，请重新开启", 0)
            stopSelf()
            return
        }

        val hostTransport = HostTransport(
            config = config,
            initialScreenSizeProvider = { RemoteAccessibilityService.getRealScreenSize(this) },
            onStateChanged = { statusText, count ->
                _runtimeState.value = HostRuntimeState(
                    isRunning = true,
                    statusText = statusText,
                    activeControllers = count
                )
                captureEngine?.setControllerActive(count > 0)
                updateNotification(statusText)
            },
            onControlMessage = { json -> handleIncomingCommand(json) }
        )
        transport = hostTransport

        val engine = ScreenCaptureEngine(
            context = this,
            mediaProjection = projection,
            onScreenSizeChanged = { w, h ->
                hostTransport.sendJson(ProtocolJson.screenInfo(w, h))
            },
            onEncodedFrame = { packet ->
                hostTransport.sendBinaryFrame(packet)
            },
            onProjectionStopped = {
                shutdownHost()
                stopSelf()
            }
        )
        captureEngine = engine

        _runtimeState.value = HostRuntimeState(true, "正在初始化屏幕共享...", 0)
        engine.start()
        hostTransport.start()
    }

    private fun handleIncomingCommand(json: JSONObject) {
        when (json.optString("type")) {
            "frame_ack" -> {
                captureEngine?.onFrameAck(json.optLong("seq", 0L))
            }

            "stream_config" -> {
                captureEngine?.updateStreamConfig(
                    StreamConfig(
                        quality = json.optInt("quality", 65),
                        maxFps = json.optInt("maxFps", 15),
                        scale = json.optDouble("scale", 0.5).toFloat()
                    )
                )
            }

            "touch_tap" -> {
                val x = json.optDouble("x", 0.5).toFloat()
                val y = json.optDouble("y", 0.5).toFloat()
                RemoteAccessibilityService.instance.value?.performTap(x, y)
            }

            "touch_long_press" -> {
                val x = json.optDouble("x", 0.5).toFloat()
                val y = json.optDouble("y", 0.5).toFloat()
                val dur = json.optLong("durationMs", 650L)
                RemoteAccessibilityService.instance.value?.performLongPress(x, y, dur)
            }

            "touch_swipe" -> {
                val sx = json.optDouble("startX", 0.5).toFloat()
                val sy = json.optDouble("startY", 0.5).toFloat()
                val ex = json.optDouble("endX", 0.5).toFloat()
                val ey = json.optDouble("endY", 0.5).toFloat()
                val dur = json.optLong("durationMs", 260L)
                RemoteAccessibilityService.instance.value?.performSwipe(sx, sy, ex, ey, dur)
            }

            "global_action" -> {
                val action = json.optString("action")
                val ok = RemoteAccessibilityService.instance.value
                    ?.triggerGlobalAction(action) ?: false
                if (!ok) {
                    transport?.sendJson(
                        ProtocolJson.actionResult(
                            action = "global_action",
                            success = false,
                            message = "被控端未开启无障碍服务，无法执行按键操作"
                        )
                    )
                }
            }

            "get_apps" -> {
                serviceScope.launch {
                    val apps = AppLauncherManager.queryLaunchableApps(this@HostForegroundService)
                    transport?.sendJson(ProtocolJson.appList(apps))
                }
            }

            "launch_app" -> {
                val pkg = json.optString("packageName")
                if (pkg.isNotBlank()) {
                    val (ok, msg) = AppLauncherManager.launchApp(this, pkg)
                    transport?.sendJson(ProtocolJson.actionResult("launch_app", ok, msg))
                }
            }
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "DroidRemote::HostSessionWakeLock"
        ).apply {
            acquire(6 * 60 * 60 * 1000L) // 最长保活 6 小时
        }
    }

    private fun shutdownHost() {
        captureEngine?.stop()
        captureEngine = null
        transport?.stop()
        transport = null
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        _runtimeState.value = HostRuntimeState(false, "共享已停止", 0)
    }

    override fun onDestroy() {
        shutdownHost()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "DroidRemote 远程被控服务",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "保持远程屏幕传输与控制在线"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, HostForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("DroidRemote 正在共享此手机")
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "断开停止", stopIntent)
            .build()
    }

    private fun updateNotification(contentText: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(contentText))
    }
}
