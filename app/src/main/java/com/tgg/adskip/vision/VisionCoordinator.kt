package com.tgg.adskip.vision

import android.graphics.Rect
import com.tgg.adskip.data.LogStore
import com.tgg.adskip.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 视觉兜底调度器。
 *
 * 只有在第一层（控件树）扫描失败时才会被调用，负责：
 * 节流判断 → 抓帧 → 本地 OCR → 坐标换算 → 把结果回传给无障碍去执行点击。
 *
 * 视觉这一层自己不做点击，也不持有无障碍权限。
 */
object VisionCoordinator {

    interface TargetHandler {
        fun onTarget(pkg: String, rect: Rect, keyword: String, text: String)
    }

    @Volatile
    var handler: TargetHandler? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val busy = AtomicBoolean(false)
    private val lastAttemptAt = ConcurrentHashMap<String, Long>()

    /** 全局最小间隔：无论多少个 App 交替，视觉链路 1.5s 内最多跑一次 */
    private const val MIN_GLOBAL_INTERVAL_MS = 1500L

    @Volatile
    private var lastGlobalAt = 0L

    fun onMiss(pkg: String, screenW: Int, screenH: Int) {
        if (!Prefs.enabled || !Prefs.visionEnabled) return
        if (!ScreenCaptureService.isReady()) return

        val now = System.currentTimeMillis()
        if (now - lastGlobalAt < MIN_GLOBAL_INTERVAL_MS) return
        if (now - (lastAttemptAt[pkg] ?: 0L) < Prefs.visionCooldownMs) return
        if (!busy.compareAndSet(false, true)) return

        lastGlobalAt = now
        lastAttemptAt[pkg] = now

        scope.launch {
            var frame: android.graphics.Bitmap? = null
            try {
                val svc = ScreenCaptureService.instance ?: return@launch
                frame = withContext(Dispatchers.IO) { svc.captureFrame() } ?: return@launch
                val scaleX = screenW.toFloat() / frame.width
                val scaleY = screenH.toFloat() / frame.height

                val hit = VisionEngine.detect(frame, Prefs.keywords, Prefs.regionFilter)
                if (hit == null) {
                    LogStore.info(pkg, "", "视觉：画面里没找到跳过/关闭")
                    return@launch
                }

                val scaled = Rect(
                    (hit.rect.left * scaleX).toInt(),
                    (hit.rect.top * scaleY).toInt(),
                    (hit.rect.right * scaleX).toInt(),
                    (hit.rect.bottom * scaleY).toInt()
                )
                LogStore.info(pkg, "", "视觉命中「${hit.text}」 换算坐标 ${scaled.toShortString()}")
                handler?.onTarget(pkg, scaled, hit.keyword, hit.text)
            } catch (t: Throwable) {
                LogStore.warn(pkg, "", "视觉识别异常：${t.message}")
            } finally {
                frame?.recycle()
                busy.set(false)
            }
        }
    }
}
