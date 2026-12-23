package com.clipforge.feature.recorder

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.util.Log
import java.nio.ByteOrder

data class AudioPlan(val mic: Boolean, val internal: Boolean, val micGain: Float, val internalGain: Float)
data class AudioPrep(val mic: Boolean, val internal: Boolean) { val any get() = mic || internal }

/**
 * Captures microphone and/or internal (playback) audio as mono 16-bit PCM, mixes them with separate gains
 * and encodes to AAC. Internal audio needs Android 10+ and an active MediaProjection.
 */
class AudioCapture(private val projection: MediaProjection, private val plan: AudioPlan, private val sinks: () -> List<SampleSink>) {
    private var micRec: AudioRecord? = null
    private var sysRec: AudioRecord? = null
    private var encoder: MediaCodec? = null
    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile var micGain = plan.micGain
    @Volatile var internalGain = plan.internalGain
    var onFailure: ((String) -> Unit)? = null

    @SuppressLint("MissingPermission")
    fun prepare(): AudioPrep {
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(CHUNK * 8)
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
        if (plan.mic) {
            micRec = try {
                AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC).setAudioFormat(fmt).setBufferSizeInBytes(minBuf * 2).build()
                    .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            } catch (e: Exception) { Log.w(TAG, "mic init failed", e); null }
        }
        if (plan.internal && Build.VERSION.SDK_INT >= 29) {
            sysRec = try {
                val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(minBuf * 2).setAudioPlaybackCaptureConfig(cfg).build()
                    .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            } catch (e: Exception) { Log.w(TAG, "internal audio init failed", e); null }
        }
        val prep = AudioPrep(micRec != null, sysRec != null)
        if (prep.any) {
            val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK * 4)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also {
                it.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        }
        return prep
    }

    fun start() {
        val enc = encoder ?: return
        enc.start()
        running = true
        thread = Thread({ loop(enc) }, "cf-audio").also { it.start() }
    }

    fun stop() {
        running = false
        thread?.join(5_000)
        runCatching { micRec?.release() }
        runCatching { sysRec?.release() }
        runCatching { encoder?.stop() }
        runCatching { encoder?.release() }
        micRec = null; sysRec = null; encoder = null
    }

    private fun loop(enc: MediaCodec) {
        val micBuf = ShortArray(CHUNK)
        val sysBuf = ShortArray(CHUNK)
        val mixed = ShortArray(CHUNK)
        val info = MediaCodec.BufferInfo()
        var totalSamples = 0L
        var startUs = -1L
        try {
            micRec?.startRecording()
            sysRec?.startRecording()
            while (running) {
                val nm = micRec?.read(micBuf, 0, CHUNK, AudioRecord.READ_BLOCKING) ?: 0
                val ns = sysRec?.read(sysBuf, 0, CHUNK, AudioRecord.READ_BLOCKING) ?: 0
                if (nm < 0 || ns < 0) { onFailure?.invoke("audio read error ${minOf(nm, ns)}"); break }
                val n = PcmMixer.mix(
                    if (micRec != null) micBuf else null, nm, if (sysRec != null) sysBuf else null, ns,
                    micGain, internalGain, mixed,
                )
                if (n <= 0) continue
                val chunkUs = n * 1_000_000L / RATE
                val nowUs = System.nanoTime() / 1000 - chunkUs
                if (startUs < 0) startUs = nowUs
                val expected = startUs + totalSamples * 1_000_000L / RATE
                if (nowUs - expected > 200_000) startUs += nowUs - expected // re-anchor after an underrun
                val pts = startUs + totalSamples * 1_000_000L / RATE
                totalSamples += n
                feed(enc, mixed, n, pts, 0)
                drain(enc, info)
            }
            // end of stream
            val idx = enc.dequeueInputBuffer(20_000)
            if (idx >= 0) enc.queueInputBuffer(idx, 0, 0, (System.nanoTime() / 1000), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            var guard = 0
            while (guard++ < 50 && !drain(enc, info)) { /* wait for EOS */ }
        } catch (e: Exception) {
            Log.e(TAG, "audio loop failed", e)
            onFailure?.invoke(e.message ?: "audio failure")
        }
    }

    private fun feed(enc: MediaCodec, pcm: ShortArray, n: Int, ptsUs: Long, flags: Int) {
        val idx = enc.dequeueInputBuffer(20_000)
        if (idx < 0) return
        val buf = enc.getInputBuffer(idx) ?: return
        buf.clear()
        buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, 0, n)
        enc.queueInputBuffer(idx, 0, n * 2, ptsUs, flags)
    }

    /** Returns true when end of stream was reached. */
    private fun drain(enc: MediaCodec, info: MediaCodec.BufferInfo): Boolean {
        while (true) {
            val idx = enc.dequeueOutputBuffer(info, 5_000)
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> sinks().forEach { it.onFormat(EncodedSample.AUDIO, enc.outputFormat) }
                idx >= 0 -> {
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val out = enc.getOutputBuffer(idx)
                        if (out != null) {
                            out.position(info.offset); out.limit(info.offset + info.size)
                            val bytes = ByteArray(info.size).also { out.get(it) }
                            val s = EncodedSample(EncodedSample.AUDIO, bytes, info.presentationTimeUs, true)
                            sinks().forEach { it.onSample(s) }
                        }
                    }
                    enc.releaseOutputBuffer(idx, false)
                    if (eos) return true
                }
            }
        }
    }

    private companion object {
        const val TAG = "AudioCapture"
        const val RATE = 44_100
        const val CHUNK = 2048
    }
}
