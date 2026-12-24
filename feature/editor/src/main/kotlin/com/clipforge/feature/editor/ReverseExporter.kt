package com.clipforge.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Pure frame planning and BT.601 limited-range YUV helpers (unit-tested). */
object ReverseFrames {
    fun timestampsMs(durationMs: Long, fps: Int): LongArray {
        val f = fps.coerceIn(5, 30)
        val count = (durationMs.coerceAtLeast(1L) * f / 1000.0).roundToInt().coerceAtLeast(1)
        return LongArray(count) { i -> (durationMs - 1 - (i * 1000.0 / f)).toLong().coerceAtLeast(0L) }
    }

    fun rgbToY(r: Int, g: Int, b: Int) = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(0, 255)
    fun rgbToU(r: Int, g: Int, b: Int) = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(0, 255)
    fun rgbToV(r: Int, g: Int, b: Int) = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(0, 255)

    fun fillYuv420Image(image: Image, argb: IntArray, w: Int, h: Int) {
        require(image.format == android.graphics.ImageFormat.YUV_420_888) { "Expected YUV_420_888" }
        val yPlane = image.planes[0]; val uPlane = image.planes[1]; val vPlane = image.planes[2]
        val yBuf = yPlane.buffer.duplicate().apply { clear() }
        val uBuf = uPlane.buffer.duplicate().apply { clear() }
        val vBuf = vPlane.buffer.duplicate().apply { clear() }
        val yRow = yPlane.rowStride; val yPix = yPlane.pixelStride
        val uRow = uPlane.rowStride; val uPix = uPlane.pixelStride
        val vRow = vPlane.rowStride; val vPix = vPlane.pixelStride
        for (y in 0 until h) {
            val rowOff = y * yRow
            for (x in 0 until w) {
                val c = argb[y * w + x]
                val r = (c ushr 16) and 255; val g = (c ushr 8) and 255; val b = c and 255
                val yi = rowOff + x * yPix
                if (yi < yBuf.capacity()) yBuf.put(yi, rgbToY(r, g, b).toByte())
            }
        }
        for (cy in 0 until h / 2) {
            val sy = cy * 2
            for (cx in 0 until w / 2) {
                val sx = cx * 2
                val c1 = argb[sy * w + sx]; val c2 = argb[sy * w + minOf(sx + 1, w - 1)]
                val c3 = argb[minOf(sy + 1, h - 1) * w + sx]; val c4 = argb[minOf(sy + 1, h - 1) * w + minOf(sx + 1, w - 1)]
                val r = (((c1 ushr 16) and 255) + ((c2 ushr 16) and 255) + ((c3 ushr 16) and 255) + ((c4 ushr 16) and 255)) / 4
                val g = (((c1 ushr 8) and 255) + ((c2 ushr 8) and 255) + ((c3 ushr 8) and 255) + ((c4 ushr 8) and 255)) / 4
                val b = ((c1 and 255) + (c2 and 255) + (c3 and 255) + (c4 and 255)) / 4
                val uIdx = cy * uRow + cx * uPix
                val vIdx = cy * vRow + cx * vPix
                if (uIdx < uBuf.capacity()) uBuf.put(uIdx, rgbToU(r, g, b).toByte())
                if (vIdx < vBuf.capacity()) vBuf.put(vIdx, rgbToV(r, g, b).toByte())
            }
        }
    }
}

/**
 * True reverse-motion video exporter. Decodes frames in reverse timestamp order and re-encodes H.264.
 * Audio is intentionally omitted (labelled silent in UI); memory is bounded to one or two scaled frames.
 */
@UnstableApi
class ReverseRunner(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var generation = 0

    fun start(uri: Uri, shortSide: Int = 480, fps: Int = 15, out: File, onState: (ExportState) -> Unit) {
        cancel()
        val gen = generation
        job = scope.launch {
            onState(ExportState.Running(0f))
            try {
                val file = withContext(Dispatchers.IO) {
                    exportBlocking(uri, shortSide, fps, out) { p ->
                        withContext(Dispatchers.Main) { if (gen == generation) onState(ExportState.Running(p)) }
                    }
                }
                if (gen == generation) onState(ExportState.Done(file))
            } catch (ce: CancellationException) {
                if (gen == generation) {
                    out.delete()
                    onState(ExportState.Idle)
                }
                throw ce
            } catch (e: Exception) {
                if (gen == generation) {
                    out.delete()
                    onState(ExportState.Failed(e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    fun cancel() {
        generation++
        job?.cancel()
        job = null
    }

    private suspend fun exportBlocking(
        uri: Uri,
        shortSide: Int,
        fps: Int,
        finalFile: File,
        onProgress: suspend (Float) -> Unit,
    ): File {
        val r = MediaMetadataRetriever()
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        finalFile.parentFile?.mkdirs()
        val tmp = File(finalFile.parentFile, finalFile.name + ".tmp")
        tmp.delete()
        try {
            r.setDataSource(context, uri)
            val durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (durationMs <= 0L) throw IllegalArgumentException("Video has no readable duration")
            var srcW = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 16
            var srcH = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 9
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = srcW; srcW = srcH; srcH = t }
            val targetShort = shortSide.coerceIn(240, 1080)
            val ratio = srcW.toFloat() / srcH
            fun align16(v: Float) = ((v / 16f).roundToInt() * 16).coerceAtLeast(16)
            val w = if (ratio >= 1f) align16(targetShort * ratio) else align16(targetShort.toFloat())
            val h = if (ratio >= 1f) align16(targetShort.toFloat()) else align16(targetShort / ratio)
            val rate = fps.coerceIn(5, 30)

            val format = MediaFormat.createVideoFormat(MimeTypes.VIDEO_H264, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, (w * h * rate * 0.11).toInt().coerceIn(1_000_000, 20_000_000))
                setInteger(MediaFormat.KEY_FRAME_RATE, rate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            }
            val c = MediaCodec.createEncoderByType(MimeTypes.VIDEO_H264)
            codec = c
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            val mx = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mx
            var track = -1
            var muxStarted = false
            val info = MediaCodec.BufferInfo()
            val times = ReverseFrames.timestampsMs(durationMs, rate)
            val pixels = IntArray(w * h)

            suspend fun drain(blocking: Boolean, eosTarget: Boolean = false): Boolean {
                var sawEos = false
                while (true) {
                    val idx = c.dequeueOutputBuffer(info, if (blocking || eosTarget) 20_000 else 0)
                    when {
                        idx == MediaCodec.INFO_TRY_AGAIN_LATER -> return sawEos
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (muxStarted) throw IllegalStateException("Encoder format changed twice")
                            track = mx.addTrack(c.outputFormat)
                            mx.start(); muxStarted = true
                        }
                        idx >= 0 -> {
                            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            if (info.size > 0 && muxStarted && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                val buf = c.getOutputBuffer(idx)
                                if (buf != null) {
                                    buf.position(info.offset); buf.limit(info.offset + info.size)
                                    mx.writeSampleData(track, buf, info)
                                }
                            }
                            c.releaseOutputBuffer(idx, false)
                            if (eos) { sawEos = true; if (eosTarget) return true }
                        }
                    }
                    if (!blocking && !eosTarget) return sawEos
                    if (sawEos) return true
                }
            }

            var outPts = 0L
            val frameUs = 1_000_000L / rate
            for (i in times.indices) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val raw = r.getFrameAtTime(times[i] * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                val scaled = drawInto(raw, w, h, rot)
                scaled.getPixels(pixels, 0, w, 0, 0, w, h)
                if (scaled !== raw) raw?.recycle()
                scaled.recycle()

                var inputIdx = c.dequeueInputBuffer(20_000)
                while (inputIdx < 0) {
                    drain(false)
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    inputIdx = c.dequeueInputBuffer(20_000)
                }
                val image = c.getInputImage(inputIdx) ?: throw IllegalStateException("Device encoder rejected YUV image input")
                ReverseFrames.fillYuv420Image(image, pixels, w, h)
                // Flexible-YUV image planes can be row-stride padded; queue every byte the encoder layout needs.
                var required = w * h * 3 / 2
                image.planes.forEachIndexed { planeIndex, plane ->
                    val pw = if (planeIndex == 0) w else (w + 1) / 2
                    val ph = if (planeIndex == 0) h else (h + 1) / 2
                    val end = (ph - 1).coerceAtLeast(0) * plane.rowStride +
                        (pw - 1).coerceAtLeast(0) * plane.pixelStride + 1
                    if (end > required) required = end
                }
                val capacity = c.getInputBuffer(inputIdx)?.capacity() ?: required
                val size = required.coerceAtMost(capacity)
                c.queueInputBuffer(inputIdx, 0, size, outPts, 0)
                outPts += frameUs
                drain(false)
                onProgress(((i + 1).toFloat() / times.size * 0.97f).coerceIn(0f, 1f))
            }

            // Signal EOS on a free input buffer.
            var eosQueued = false
            val eosDeadline = System.nanoTime() + 10_000_000_000L
            while (!eosQueued && System.nanoTime() < eosDeadline) {
                val idx = c.dequeueInputBuffer(50_000)
                if (idx >= 0) {
                    c.queueInputBuffer(idx, 0, 0, outPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    eosQueued = true
                } else drain(true)
            }
            val drainDeadline = System.nanoTime() + 30_000_000_000L
            while (System.nanoTime() < drainDeadline) {
                if (drain(true, eosTarget = true)) break
            }
            if (muxStarted) { mx.stop(); muxStarted = false }
            c.stop()
            tmp.parentFile?.mkdirs()
            if (finalFile.exists()) finalFile.delete()
            if (!tmp.renameTo(finalFile)) throw java.io.IOException("Could not finalize reversed video")
            return finalFile
        } catch (e: Exception) {
            tmp.delete()
            throw e
        } finally {
            runCatching { r.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { muxer?.release() }
        }
    }

    private fun drawInto(src: Bitmap?, w: Int, h: Int, rotation: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        if (src != null) {
            val quarter = rotation == 90 || rotation == 270
            val rw = if (quarter) src.height else src.width
            val rh = if (quarter) src.width else src.height
            val scale = minOf(w.toFloat() / rw, h.toFloat() / rh)
            val dw = rw * scale; val dh = rh * scale
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            canvas.save()
            when (rotation) {
                90 -> {
                    canvas.translate(w.toFloat(), 0f); canvas.rotate(90f)
                    val left = (h - dw) / 2f; val top = (w - dh) / 2f
                    canvas.drawBitmap(src, null, RectF(left, top, left + dw, top + dh), paint)
                }
                180 -> {
                    canvas.translate(w.toFloat(), h.toFloat()); canvas.rotate(180f)
                    val left = (w - dw) / 2f; val top = (h - dh) / 2f
                    canvas.drawBitmap(src, null, RectF(left, top, left + dw, top + dh), paint)
                }
                270 -> {
                    canvas.translate(0f, h.toFloat()); canvas.rotate(270f)
                    val left = (h - dw) / 2f; val top = (w - dh) / 2f
                    canvas.drawBitmap(src, null, RectF(left, top, left + dw, top + dh), paint)
                }
                else -> {
                    val left = (w - dw) / 2f; val top = (h - dh) / 2f
                    canvas.drawBitmap(src, null, RectF(left, top, left + dw, top + dh), paint)
                }
            }
            canvas.restore()
        }
        return out
    }
}
