package com.droidremote.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.droidremote.app.network.ControllerClient
import com.droidremote.app.network.HostSessionConfig
import com.droidremote.app.service.HostForegroundService
import com.droidremote.app.ui.HomeDashboardScreen
import com.droidremote.app.ui.RemoteSessionScreen

class MainActivity : ComponentActivity() {

    private val controllerClient = ControllerClient()
    private var pendingHostConfig: HostSessionConfig? = null

    // 请求 Android 13+ 前台常驻通知权限
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            launchMediaProjectionPrompt()
        }

    // 请求系统屏幕录制（MediaProjection）授权弹窗
    private val mediaProjectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val config = pendingHostConfig ?: return@registerForActivityResult
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                HostForegroundService.startHost(
                    context = this,
                    resultCode = result.resultCode,
                    resultData = result.data!!,
                    config = config
                )
            } else {
                Toast.makeText(this, "已取消屏幕共享授权", Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colorScheme) {
                val ctrlState by controllerClient.state.collectAsState()

                LaunchedEffect(Unit) {
                    controllerClient.toastEvent.collect { msg ->
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                    }
                }

                if (ctrlState.isConnected) {
                    // 控制会话期间拦截系统返回键，避免误退控制界面
                    BackHandler {
                        controllerClient.sendGlobalAction("BACK")
                    }
                    RemoteSessionScreen(
                        state = ctrlState,
                        client = controllerClient
                    )
                } else {
                    HomeDashboardScreen(
                        isConnectingController = ctrlState.isConnecting,
                        onConnectRemote = { wsUrl, deviceId, pin ->
                            controllerClient.connect(wsUrl, deviceId, pin)
                        },
                        onRequestStartHost = { config ->
                            requestStartHostWithPermissions(config)
                        },
                        onStopHost = {
                            HostForegroundService.stopHost(this@MainActivity)
                        }
                    )
                }
            }
        }
    }

    private fun requestStartHostWithPermissions(config: HostSessionConfig) {
        pendingHostConfig = config
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchMediaProjectionPrompt()
        }
    }

    private fun launchMediaProjectionPrompt() {
        val mpManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mpManager.createScreenCaptureIntent())
    }

    override fun onDestroy() {
        if (isFinishing) {
            controllerClient.release()
        }
        super.onDestroy()
    }
}
