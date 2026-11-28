package com.tgg.adskip.vision

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.tgg.adskip.service.NodeScanner
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 视觉识别引擎：只负责"这张图里有没有跳过/关闭按钮、在哪"。
 *
 * 复用第一层的负面词表与打分逻辑，保证两层识别的判定口径一致；
 * OCR 用 ML Kit bundled 中文模型，全程离线，不上传图片。
 */
object VisionEngine {

    data class Candidate(
        val text: String,
        val rect: Rect,
        val keyword: String,
        val score: Int
    )

    private val recognizer: TextRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    suspend fun detect(
        bitmap: Bitmap,
        keywords: List<String>,
        regionFilter: Boolean
    ): Candidate? {
        if (keywords.isEmpty()) return null
        val result = recognize(bitmap) ?: return null
        val w = bitmap.width
        val h = bitmap.height
        val hits = ArrayList<Candidate>(16)

        // 先把整帧文本扫一遍统计"这是不是广告"：OCR 层和控件层用同一套门槛，
        // 否则识别到评论区的"X"就会把评论区关掉
        var adScore = 0
        for (block in result.textBlocks) {
            for (line in block.lines) {
                adScore += NodeScanner.evidenceScoreOfText(line.text)
            }
        }

        for (block in result.textBlocks) {
            for (line in block.lines) {
                val text = NodeScanner.normalize(line.text)
                if (text.isEmpty() || text.length > 14) continue
                if (NodeScanner.NEGATIVE.any { text.contains(it) }) continue

                val box = line.boundingBox ?: continue
                if (box.width() <= 2 || box.height() <= 2) continue
                if (regionFilter && !NodeScanner.inAllowedRegion(box, w, h)) continue

                val kw = keywords.firstOrNull { NodeScanner.matchKeyword(text, it) } ?: continue
                if (NodeScanner.needsAdEvidence(kw) && adScore < 2) continue

                hits.add(Candidate(line.text.trim(), Rect(box), kw, NodeScanner.scoreOf(text)))
            }
        }

        if (hits.isEmpty()) return null
        return hits.sortedWith(
            compareByDescending<Candidate> { it.score }
                .thenBy { it.rect.width().toLong() * it.rect.height() }
        ).first()
    }

    private suspend fun recognize(bitmap: Bitmap): Text? = suspendCancellableCoroutine { cont ->
        try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
                .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                .addOnCanceledListener { cont.cancel() }
        } catch (t: Throwable) {
            if (cont.isActive) cont.resume(null)
        }
    }

    fun close() {
        runCatching { recognizer.close() }
    }
}
