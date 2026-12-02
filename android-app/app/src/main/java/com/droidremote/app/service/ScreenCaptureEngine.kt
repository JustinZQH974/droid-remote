package com.droidremote.app.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import com.droidremote.app.protocol.FrameCodec
import com.droidremote.app.protocol.StreamConfig
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 实时屏幕捕获引擎（兼容 Android 8.0 ~ Android 15）：
 * - 已遵循 Android 14+ 强制要求：在 createVirtualDisplay 前注册 MediaProjection.Callback
 * - 处理 GPU RowStride 行对齐偏移，杜绝花屏/斜纹
 * - 支持屏幕横竖屏自动重建与网络 ACK 背压控流
 */
class ScreenCaptureEngine(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val onScreenSizeChanged: (Int, Int) -> Unit,
    private val onEncodedFrame: (ByteArray) -> Unit,
    private val onProjectionStopped: () -> Unit
) {
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null

    @Volatile
    private var streamConfig = StreamConfig()

    @Volatile
    private var hasActiveController = false

    private val isRunning = AtomicBoolean(false)
    private val frameSeq = AtomicLong(0L)
    private val lastAckSeq = AtomicLong(0L)
    private var lastFrameTimeMs = 0L

    private var currentRealWidth = 0
    private var currentRealHeight = 0
    private var captureWidth = 0
    private var captureHeight = 0

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stop()
            onProjectionStopped()
        }
    }

    fun start() {
        if (!isRunning.compareAndSet(false, true)) return

        val thread = HandlerThread("DroidRemote-ScreenCapture").apply { start() }
        val handler = Handler(thread.looper)
        captureThread = thread
        captureHandler = handler

        // Android 14 (API 34+) 强制要求先注册 Callback 才能创建 VirtualDisplay
        mediaProjection.registerCallback(projectionCallback, handler)

        handler.post {
            rebuildDisplayLocked()
        }
    }

    fun updateStreamConfig(newConfig: StreamConfig) {
        val scaleChanged = newConfig.scale != streamConfig.scale
        streamConfig = newConfig
        if (scaleChanged && isRunning.get()) {
            captureHandler?.post { rebuildDisplayLocked() }
        }
    }

    fun setControllerActive(active: Boolean) {
        hasActiveController = active
        if (active) {
            lastAckSeq.set(frameSeq.get())
        }
    }

    fun onFrameAck(ackSeq: Long) {
        while (true) {
            val prev = lastAckSeq.get()
            if (ackSeq <= prev || lastAckSeq.compareAndSet(prev, ackSeq)) break
        }
    }

    private fun rebuildDisplayLocked() {
        if (!isRunning.get()) return

        val (realW, realH) = RemoteAccessibilityService.getRealScreenSize(context)
        if (realW <= 0 || realH <= 0) return

        if (realW != currentRealWidth || realH != currentRealHeight) {
            currentRealWidth = realW
            currentRealHeight = realH
            onScreenSizeChanged(realW, realH)
        }

        val scale = streamConfig.scale.coerceIn(0.3f, 1.0f)
        // 保持偶数宽高，兼容性最佳
        val targetW = max(320, ((realW * scale).roundToInt() / 2) * 2)
        val targetH = max(320, ((realH * scale).roundToInt() / 2) * 2)

        if (targetW == captureWidth && targetH == captureHeight && virtualDisplay != null) {
            return
        }

        captureWidth = targetW
        captureHeight = targetH
        val densityDpi = context.resources.displayMetrics.densityDpi

        imageReader?.setOnImageAvailableListener(null, null)
        val newReader = ImageReader.newInstance(
            captureWidth,
            captureHeight,
            PixelFormat.RGBA_8888,
            2
        )
        newReader.setOnImageAvailableListener({ reader ->
            processAvailableImage(reader)
        }, captureHandler)

        val oldReader = imageReader
        imageReader = newReader

        if (virtualDisplay == null) {
            virtualDisplay = mediaProjection.createVirtualDisplay(
                "DroidRemoteVirtualDisplay",
                captureWidth,
                captureHeight,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                newReader.surface,
                null,
                captureHandler
            )
        } else {
            virtualDisplay?.resize(captureWidth, captureHeight, densityDpi)
            virtualDisplay?.surface = newReader.surface
        }

        runCatching { oldReader?.close() }
    }

    private fun processAvailableImage(reader: ImageReader) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            if (!isRunning.get() || !hasActiveController) return

            // 检查屏幕是否发生横竖屏旋转
            val (realW, realH) = RemoteAccessibilityService.getRealScreenSize(context)
            if (realW != currentRealWidth || realH != currentRealHeight) {
                captureHandler?.post { rebuildDisplayLocked() }
                return
            }

            // 帧率节流控制
            val now = System.currentTimeMillis()
            val minIntervalMs = 1000L / streamConfig.maxFps.coerceIn(5, 30)
            if (now - lastFrameTimeMs < minIntervalMs) return

            // 网络背压保护：如果未确认帧超过 4 帧（且未超时 1.2s），跳过当前帧防止延迟累积
            val inFlight = frameSeq.get() - lastAckSeq.get()
            if (inFlight > 4 && (now - lastFrameTimeMs) < 1200L) return

            val plane = image.planes.firstOrNull() ?: return
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width

            val paddedWidth = image.width + rowPadding / pixelStride
            val rawBitmap = Bitmap.createBitmap(
                paddedWidth,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            buffer.rewind()
            rawBitmap.copyPixelsFromBuffer(buffer)

            val finalBitmap = if (rowPadding > 0) {
                Bitmap.createBitmap(rawBitmap, 0, 0, image.width, image.height).also {
                    rawBitmap.recycle()
                }
            } else {
                rawBitmap
            }

            val out = ByteArrayOutputStream(32 * 1024)
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                Bitmap.CompressFormat.JPEG
            }
            finalBitmap.compress(format, streamConfig.quality.coerceIn(30, 92), out)
            finalBitmap.recycle()

            lastFrameTimeMs = now
            val seq = frameSeq.incrementAndGet()
            val packet = FrameCodec.encodeFrame(
                seq = seq,
                width = currentRealWidth,
                height = currentRealHeight,
                imageBytes = out.toByteArray()
            )
            onEncodedFrame(packet)
        } catch (_: Exception) {
            // 忽略单帧转换异常，保证采集循环稳定运行
        } finally {
            runCatching { image.close() }
        }
    }

    fun stop() {
        if (!isRunning.compareAndSet(true, false)) return
        captureHandler?.post {
            runCatching { virtualDisplay?.release() }
            virtualDisplay = null
            runCatching { imageReader?.close() }
            imageReader = null
            runCatching { mediaProjection.unregisterCallback(projectionCallback) }
            runCatching { mediaProjection.stop() }
            captureThread?.quitSafely()
        }
    }
}
