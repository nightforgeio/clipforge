package com.clipforge.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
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
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        outDir.mkdirs()
        var finalFile = File(outDir, "ClipForge_${stamp}.gif")
        var suffix = 2
        while (finalFile.exists()) {
            finalFile = File(outDir, "ClipForge_${stamp}_${suffix++}.gif")
        }
        val tmpFile0 = File(outDir, finalFile.name + ".tmp")
        var tmpFile = tmpFile0
        while (tmpFile.exists()) tmpFile = File(outDir, tmpFile0.name + suffix++)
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
            val effectiveFps = fps.coerceIn(5, 20)
            val frameCount = (dur * effectiveFps / 1000).toInt().coerceIn(1, 1800)
            val delayMs = 1000 / effectiveFps
            tmpFile.delete()
            tmpFile.outputStream().buffered().use { stream ->
                val writer = GifWriter(targetW, targetH, stream)
                writer.setDelayMs(delayMs)
                for (i in 0 until frameCount) {
                    coroutineContext.ensureActive()
                    val tMs = (i.toLong() * 1000L / effectiveFps).coerceAtMost(dur - 1)
                    val raw = r.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                    val frame = when {
                        raw != null -> fitBitmap(orientBitmap(raw, rot), targetW, targetH)
                        else -> Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                    }
                    try {
                        val pixels = IntArray(targetW * targetH)
                        frame.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
                        writer.addFrame(pixels)
                    } finally {
                        frame.recycle()
                    }
                    onProgress((i + 1).toFloat() / frameCount)
                }
                writer.finish()
            }
            if (tmpFile.renameTo(finalFile)) finalFile
            else throw java.io.IOException("Could not finalize GIF file")
        } catch (e: Exception) {
            tmpFile.delete()
            throw e
        } finally {
            runCatching { r.release() }
        }
    }

    /** Applies the container rotation metadata so portrait clips are not written sideways. */
    private fun orientBitmap(src: Bitmap, rotationDegrees: Int): Bitmap {
        val deg = ((rotationDegrees % 360) + 360) % 360
        if (deg != 90 && deg != 180 && deg != 270) return src
        val matrix = Matrix().apply { postRotate(deg.toFloat()) }
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (rotated !== src) src.recycle()
        return rotated
    }

    private fun fitBitmap(src: Bitmap, w: Int, h: Int): Bitmap {
        if (src.width == w && src.height == h) return src
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(android.graphics.Color.BLACK)
        val scale = minOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val dw = src.width * scale; val dh = src.height * scale
        canvas.drawBitmap(src, null, android.graphics.RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        src.recycle()
        return out
    }
}
