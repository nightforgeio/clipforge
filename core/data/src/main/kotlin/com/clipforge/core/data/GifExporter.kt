package com.clipforge.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

object GifExporter {
    suspend fun export(
        context: Context,
        source: Uri,
        outDir: File = AppGraph.exportsDir,
        widthPx: Int = 360,
        fps: Int = 10,
        onProgress: (Float) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        val r = MediaMetadataRetriever()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val finalFile = File(outDir, "ClipForge_${stamp}.gif")
        val tmpFile = File(outDir, "ClipForge_${stamp}.gif.tmp")
        var lastScaled: Bitmap? = null
        try {
            r.setDataSource(context, source)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (dur <= 0) throw IllegalArgumentException("Video has no readable duration")
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 16
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 9
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            val targetW = (widthPx.coerceIn(120, 720) / 2) * 2
            val targetH = ((targetW.toFloat() * h / w).roundToInt() / 2 * 2).coerceAtLeast(2)
            val frameCount = (dur * fps.coerceIn(5, 20) / 1000).toInt().coerceIn(1, 1800)
            val delayMs = 1000 / fps.coerceIn(5, 20)
            outDir.mkdirs()
            tmpFile.delete()
            tmpFile.outputStream().buffered().use { stream ->
                val writer = GifWriter(targetW, targetH, stream)
                writer.setDelayMs(delayMs)
                for (i in 0 until frameCount) {
                    coroutineContext.ensureActive()
                    val tMs = (i.toLong() * 1000L / fps.coerceIn(5, 20)).coerceAtMost(dur - 1)
                    val raw = r.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                    val scaled = when {
                        raw != null -> fitBitmap(raw, targetW, targetH)
                        lastScaled != null -> lastScaled!!.copy(Bitmap.Config.ARGB_8888, false)
                        else -> Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                    }
                    if (lastScaled != null && lastScaled !== scaled) runCatching { lastScaled!!.recycle() }
                    lastScaled = scaled
                    val pixels = IntArray(targetW * targetH)
                    scaled.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
                    writer.addFrame(pixels)
                    scaled.recycle()
                    lastScaled = null
                    onProgress((i + 1).toFloat() / frameCount)
                }
                writer.finish()
            }
            if (finalFile.exists()) finalFile.delete()
            if (!tmpFile.renameTo(finalFile)) throw java.io.IOException("Could not finalize GIF file")
            finalFile
        } catch (e: Exception) {
            tmpFile.delete(); if (e !is CancellationException) throw e else throw e
        } finally {
            lastScaled?.let { runCatching { it.recycle() } }
            runCatching { r.release() }
        }
    }

    private fun fitBitmap(src: Bitmap, w: Int, h: Int): Bitmap {
        if (src.width == w && src.height == h) return src
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(android.graphics.Color.BLACK)
        val scale = minOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val dw = src.width * scale; val dh = src.height * scale
        canvas.drawBitmap(src, null, android.graphics.RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        if (out !== src) src.recycle()
        return out
    }
}
