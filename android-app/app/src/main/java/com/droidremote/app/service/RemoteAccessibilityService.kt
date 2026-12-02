package com.droidremote.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 免 Root 无障碍控制服务：
 * 负责在被控手机上执行点击、长按、滑动手势注入及系统全局导航按键。
 */
class RemoteAccessibilityService : AccessibilityService() {

    companion object {
        private val _instance = MutableStateFlow<RemoteAccessibilityService?>(null)
        val instance: StateFlow<RemoteAccessibilityService?> = _instance.asStateFlow()

        fun isEnabled(): Boolean = _instance.value != null

        fun getRealScreenSize(context: Context): Pair<Int, Int> {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.maximumWindowMetrics.bounds
                bounds.width() to bounds.height()
            } else {
                val dm = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(dm)
                dm.widthPixels to dm.heightPixels
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        _instance.value = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 无需读取屏幕隐私内容，仅提供手势注入与全局动作能力
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (_instance.value === this) {
            _instance.value = null
        }
        super.onDestroy()
    }

    /**
     * 归一化坐标轻点 (x, y 取值 0f..1f)
     */
    fun performTap(normX: Float, normY: Float) {
        val (w, h) = getRealScreenSize(this)
        val px = (normX.coerceIn(0.001f, 0.999f) * w)
        val py = (normY.coerceIn(0.001f, 0.999f) * h)

        val path = Path().apply { moveTo(px, py) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 55L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    /**
     * 归一化坐标长按
     */
    fun performLongPress(normX: Float, normY: Float, durationMs: Long = 650L) {
        val (w, h) = getRealScreenSize(this)
        val px = (normX.coerceIn(0.001f, 0.999f) * w)
        val py = (normY.coerceIn(0.001f, 0.999f) * h)

        val safeDuration = durationMs.coerceIn(400L, 2000L)
        val path = Path().apply { moveTo(px, py) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, safeDuration)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    /**
     * 归一化坐标滑动手势（支持上下翻页、左右滑屏、解锁手势）
     */
    fun performSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 260L
    ) {
        val (w, h) = getRealScreenSize(this)
        val sx = (startX.coerceIn(0.002f, 0.998f) * w)
        val sy = (startY.coerceIn(0.002f, 0.998f) * h)
        val ex = (endX.coerceIn(0.002f, 0.998f) * w)
        val ey = (endY.coerceIn(0.002f, 0.998f) * h)

        val safeDuration = durationMs.coerceIn(80L, 1500L)
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, safeDuration)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    /**
     * 系统级导航动作（返回、桌面、多任务、下拉通知栏、锁屏）
     */
    fun triggerGlobalAction(actionName: String): Boolean {
        val code = when (actionName.uppercase()) {
            "BACK" -> GLOBAL_ACTION_BACK
            "HOME" -> GLOBAL_ACTION_HOME
            "RECENTS" -> GLOBAL_ACTION_RECENTS
            "NOTIFICATIONS" -> GLOBAL_ACTION_NOTIFICATIONS
            "LOCK_SCREEN" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    GLOBAL_ACTION_LOCK_SCREEN
                } else {
                    return false
                }
            }
            else -> return false
        }
        return performGlobalAction(code)
    }
}
