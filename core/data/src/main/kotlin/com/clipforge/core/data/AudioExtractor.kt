package com.clipforge.core.data

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

object WavHeader {
    fun build(dataBytes: Int, sampleRate: Int, channels: Int, bitsPerSample: Int = 16): ByteArray {
        val blockAlign = channels * bitsPerSample / 8
        val byteRate = sampleRate * blockAlign
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put('R'.code.toByte()); put('I'.code.toByte()); put('F'.code.toByte()); put('F'.code.toByte())
            putInt(36 + dataBytes)
            put('W'.code.toByte()); put('A'.code.toByte()); put('V'.code.toByte()); put('E'.code.toByte())
            put('f'.code.toByte()); put('m'.code.toByte()); put('t'.code.toByte()); put(' '.code.toByte())
            putInt(16); putShort(1); putShort(channels.toShort()); putInt(sampleRate)
            putInt(byteRate); putShort(blockAlign.toShort()); putShort(bitsPerSample.toShort())
            put('d'.code.toByte()); put('a'.code.toByte()); put('t'.code.toByte()); put('a'.code.toByte())
            putInt(dataBytes)
        }.array()
    }
}

/** Extracts the audio track losslessly to .m4a for AAC, or decodes PCM into .wav otherwise. */
object AudioExtractor {
    fun extract(context: Context, uri: Uri, outputDir: File = AppGraph.exportsDir): File {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            var audioIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) { audioIndex = i; format = f; break }
            }
            if (audioIndex < 0 || format == null) throw IllegalArgumentException("This file has no audio track")
            ex.selectTrack(audioIndex)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            outputDir.mkdirs()
            val base = displayName(context, uri).substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]+"), "_").ifBlank { "audio" }
            if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                val out = uniqueFile(outputDir, base, ".m4a")
                val copied = try {
                    copyAac(ex, format, out)
                    if (out.length() <= 1000) throw java.io.IOException("Extracted audio was empty")
                    true
                } catch (e: Exception) {
                    out.delete()
                    false
                }
                if (copied) return out
            }
            val wav = uniqueFile(outputDir, base, ".wav")
            try {
                decodeToWav(context, uri, wav)
                return wav
            } catch (e: Exception) {
                wav.delete()
                throw e
            }
        } finally {
            ex.release()
        }
    }

    private fun copyAac(ex: MediaExtractor, format: MediaFormat, out: File) {
        val maxInput = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 262_144).coerceIn(65_536, 4 * 1024 * 1024)
        val buffer = ByteBuffer.allocate(maxInput)
        val mux = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val track = mux.addTrack(format)
            mux.start()
            try {
                val info = android.media.MediaCodec.BufferInfo()
                var lastPts = -1L
                while (true) {
                    buffer.clear()
                    val size = ex.readSampleData(buffer, 0)
                    if (size < 0) break
                    val pts = ex.sampleTime
                    if (pts < 0) break
                    val safePts = if (pts <= lastPts) lastPts + 1 else pts
                    lastPts = safePts
                    info.set(0, size, safePts, ex.sampleFlags and android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    mux.writeSampleData(track, buffer, info)
                    ex.advance()
                }
            } finally {
                runCatching { mux.stop() }
            }
        } finally {
            mux.release()
        }
    }

    private fun decodeToWav(context: Context, uri: Uri, out: File) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, uri, null)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) { track = i; format = f; break }
            }
            if (track < 0 || format == null) throw IllegalArgumentException("No audio track")
            ex.selectTrack(track)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val dec = MediaCodec.createDecoderByType(mime)
            codec = dec
            dec.configure(format, null, null, 0)
            dec.start()
            val info = android.media.MediaCodec.BufferInfo()
            var outRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var outChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            var dataBytes = 0L
            var inputDone = false
            var outputDone = false
            RandomAccessFile(out, "rw").use { raf ->
                raf.setLength(0); raf.write(ByteArray(44))
                while (!outputDone) {
                    if (!inputDone) {
                        val idx = dec.dequeueInputBuffer(10_000)
                        if (idx >= 0) {
                            val buf = dec.getInputBuffer(idx) ?: ByteBuffer.allocate(0)
                            buf.clear()
                            val size = ex.readSampleData(buf, 0)
                            if (size < 0) {
                                dec.queueInputBuffer(idx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                dec.queueInputBuffer(idx, 0, size, ex.sampleTime.coerceAtLeast(0), ex.sampleFlags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
                                ex.advance()
                            }
                        }
                    }
                    val idx = dec.dequeueOutputBuffer(info, 10_000)
                    when {
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = dec.outputFormat
                            outRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            outChannels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            encoding = of.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        }
                        idx >= 0 -> {
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                val buf = dec.getOutputBuffer(idx)
                                if (buf != null) {
                                    buf.position(info.offset); buf.limit(info.offset + info.size)
                                    val pcm = ByteArray(info.size)
                                    buf.get(pcm)
                                    val pcm16 = toPcm16(pcm, encoding)
                                    if (pcm16.isNotEmpty()) {
                                        raf.write(pcm16); dataBytes += pcm16.size
                                    }
                                }
                            }
                            dec.releaseOutputBuffer(idx, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
                raf.seek(0)
                raf.write(WavHeader.build(dataBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), outRate, outChannels))
            }
        } finally {
            codec?.let { dec ->
                runCatching { dec.stop() }
                runCatching { dec.release() }
            }
            ex.release()
        }
    }

    /** Converts decoded PCM of the encoder's native encoding to little-endian 16-bit samples. */
    fun toPcm16(pcm: ByteArray, encoding: Int): ByteArray = when (encoding) {
        AudioFormat.ENCODING_PCM_8BIT -> {
            val out = ByteArray(pcm.size * 2)
            var j = 0
            for (b in pcm) {
                val v = ((b.toInt() and 0xFF) - 128) shl 8
                out[j++] = (v and 0xFF).toByte()
                out[j++] = ((v shr 8) and 0xFF).toByte()
            }
            out
        }
        AudioFormat.ENCODING_PCM_16BIT -> if (pcm.size and 1 == 0) pcm else pcm.copyOf(pcm.size and 1.inv())
        AudioFormat.ENCODING_PCM_FLOAT -> {
            val fb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
            val sb = ByteBuffer.allocate((pcm.size / 4) * 2).order(ByteOrder.LITTLE_ENDIAN)
            while (fb.remaining() >= 4) sb.putShort((fb.float.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
            sb.array()
        }
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
            val frames = pcm.size / 3
            val sb = ByteBuffer.allocate(frames * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until frames) {
                val o = i * 3
                val v = (pcm[o].toInt() and 0xFF) or ((pcm[o + 1].toInt() and 0xFF) shl 8) or (pcm[o + 2].toInt() shl 16)
                sb.putShort((v shr 8).toShort())
            }
            sb.array()
        }
        AudioFormat.ENCODING_PCM_32BIT -> {
            val ib = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
            val sb = ByteBuffer.allocate((pcm.size / 4) * 2).order(ByteOrder.LITTLE_ENDIAN)
            while (ib.remaining() >= 4) sb.putShort((ib.int shr 16).toShort())
            sb.array()
        }
        else -> throw IllegalArgumentException("Unsupported PCM encoding $encoding")
    }

    private fun uniqueFile(dir: File, base: String, ext: String): File {
        var f = File(dir, base + ext)
        var n = 2
        while (f.exists()) { f = File(dir, "${base}_$n$ext"); n++ }
        return f
    }

    private fun displayName(context: Context, uri: Uri): String {
        if (uri.scheme == "content") {
            val c: Cursor? = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            c?.use { if (it.moveToFirst()) return it.getString(0) ?: uri.lastPathSegment.orEmpty() }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "audio"
    }
}
