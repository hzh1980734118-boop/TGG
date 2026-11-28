package com.tgg.adskip.vision

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.tgg.adskip.MainActivity
import com.tgg.adskip.R
import com.tgg.adskip.data.LogStore

/**
 * 视觉兜底的屏幕采集服务。
 *
 * 只做两件事：
 * 1. 持有 MediaProjection 会话（用户授权一次，进程存活期间复用）
 * 2. 被 VisionCoordinator 调用时，抓一帧 Bitmap 返回
 *
 * 不做识别、不做点击、不写文件、不联网。
 */
class ScreenCaptureService : Service() {

    private var projection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var captureW = 0
    private var captureH = 0

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            LogStore.warn("system", "视觉兜底", "录屏会话被系统结束，需要重新授权")
            releaseAll(stopProjection = false)
            stopSelf()
        }
    }

    val isReady: Boolean
        get() = projection != null && imageReader != null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()
        if (projection == null) initProjection(intent)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseAll()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------------- 投影与虚拟屏 ----------------

    private fun initProjection(intent: Intent?) {
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val resultData = intent?.getParcelableExtra<Intent>(EXTRA_DATA) ?: return
        if (resultCode == 0) return

        val mgr: MediaProjectionManager? =
            getSystemService(MediaProjectionManager::class.java)
        val p = try {
            mgr?.getMediaProjection(resultCode, resultData)
        } catch (t: Throwable) {
            LogStore.warn("system", "视觉兜底", "获取录屏权限失败：${t.message}")
            null
        } ?: return

        p.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))
        projection = p
        startDisplay(p)
    }

    private fun startDisplay(p: MediaProjection) {
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels
        val scale = if (screenW > MAX_CAPTURE_WIDTH) MAX_CAPTURE_WIDTH.toFloat() / screenW else 1f
        captureW = (screenW * scale).toInt().coerceAtLeast(2)
        captureH = (screenH * scale).toInt().coerceAtLeast(2)

        val reader = ImageReader.newInstance(captureW, captureH, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        virtualDisplay = try {
            p.createVirtualDisplay(
                "tgg-capture",
                captureW,
                captureH,
                dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                null
            )
        } catch (t: Throwable) {
            null
        }

        if (virtualDisplay == null) {
            LogStore.warn("system", "视觉兜底", "虚拟屏幕创建失败")
            releaseAll()
        } else {
            LogStore.info("system", "视觉兜底", "录屏会话已建立 ${captureW}x$captureH")
        }
    }

    /** 抓当前最新一帧。调用线程是后台线程，内部会短睡眠等待首帧。 */
    fun captureFrame(timeoutMs: Long = 1200): Bitmap? {
        val reader = imageReader ?: return null
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val image = try {
                reader.acquireLatestImage()
            } catch (t: Throwable) {
                null
            }
            if (image == null) {
                SystemClock.sleep(20)
                continue
            }
            var bmp: Bitmap? = null
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val padding = (rowStride - pixelStride * captureW) / pixelStride
                val paddedWidth = captureW + padding.coerceAtLeast(0)
                val raw = Bitmap.createBitmap(paddedWidth, captureH, Bitmap.Config.ARGB_8888)
                raw.copyPixelsFromBuffer(buffer)
                bmp = if (paddedWidth == captureW) raw
                else Bitmap.createBitmap(raw, 0, 0, captureW, captureH)
            } catch (t: Throwable) {
                bmp = null
            } finally {
                image.close()
            }
            if (bmp != null) return bmp
        }
        return null
    }

    private fun releaseAll(stopProjection: Boolean = true) {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        val p = projection
        projection = null
        if (p != null) {
            runCatching { p.unregisterCallback(projectionCallback) }
            if (stopProjection) runCatching { p.stop() }
        }
    }

    // ---------------- 前台通知 ----------------

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTI_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTI_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        ensureChannel()
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("TGG 视觉兜底运行中")
            .setContentText("屏幕画面只在本机识别，不会上传")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pi)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "视觉兜底", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "屏幕画面仅本地识别"
                        setShowBadge(false)
                    }
                )
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "tgg_vision"
        private const val NOTI_ID = 2001
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_DATA = "result_data"

        /** 抓帧宽度上限：720 足够识别广告按钮文字，OCR 更快 */
        private const val MAX_CAPTURE_WIDTH = 720

        @Volatile
        var instance: ScreenCaptureService? = null
            private set

        fun isReady(): Boolean = instance?.isReady == true

        fun start(context: Context, resultCode: Int, data: Intent) {
            val i = Intent(context, ScreenCaptureService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, ScreenCaptureService::class.java)) }
        }
    }
}
