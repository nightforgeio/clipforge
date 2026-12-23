package com.clipforge.feature.recorder

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/** Keeps the last N seconds in memory and can write them to an MP4 on demand. */
class ReplayRecorder(val windowSec: Int) : SampleSink {
    private val buffer = ReplayBuffer(windowSec * 1_000_000L)
    @Volatile private var videoFormat: MediaFormat? = null
    @Volatile private var audioFormat: MediaFormat? = null

    override fun onFormat(track: Int, format: MediaFormat) {
        if (track == EncodedSample.VIDEO) videoFormat = format else audioFormat = format
    }

    override fun onSample(sample: EncodedSample) = buffer.add(sample)

    fun bufferedSeconds() = buffer.bufferedSeconds()

    /** Blocking; call from a background thread. Returns false when there is nothing decodable yet. */
    fun saveTo(file: File): Boolean {
        val samples = buffer.snapshot()
        val vf = videoFormat
        if (samples.isEmpty() || vf == null) return false
        val af = audioFormat
        val base = samples.first().ptsUs
        val mx = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var ok = false
        try {
            val vt = mx.addTrack(vf)
            val at = if (af != null && samples.any { it.track == EncodedSample.AUDIO }) mx.addTrack(af) else -1
            mx.start()
            var lastV = -1L
            var lastA = -1L
            for (s in samples) {
                var rel = s.ptsUs - base
                val info = MediaCodec.BufferInfo()
                if (s.track == EncodedSample.VIDEO) {
                    if (rel <= lastV) rel = lastV + 1; lastV = rel
                    info.set(0, s.data.size, rel, if (s.isKey) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    mx.writeSampleData(vt, ByteBuffer.wrap(s.data), info)
                } else if (at >= 0) {
                    if (rel <= lastA) rel = lastA + 1; lastA = rel
                    info.set(0, s.data.size, rel, 0)
                    mx.writeSampleData(at, ByteBuffer.wrap(s.data), info)
                }
            }
            ok = true
        } finally {
            try { mx.stop() } catch (_: Exception) { ok = false }
            mx.release()
            if (!ok) file.delete()
        }
        return ok
    }
}
