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
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.media.projection.MediaProjection
import android.os.Build
import android.util.Log
import java.nio.ByteOrder

data class AudioPlan(val mic: Boolean, val internal: Boolean, val micGain: Float, val internalGain: Float, val noiseSuppression: Boolean = true)
data class AudioPrep(val mic: Boolean, val internal: Boolean) { val any get() = mic || internal }

/**
 * Captures microphone and/or internal playback audio as mono 16-bit PCM, mixes on a fixed 20 ms clock
 * and encodes AAC. Both AudioRecords use READ_NON_BLOCKING so a stalled mic cannot starve game audio.
 * Android audio effects (NoiseSuppressor / AcousticEchoCanceler) are applied only when supported.
 */
class AudioCapture(private val projection: MediaProjection, private val plan: AudioPlan, private val sinks: () -> List<SampleSink>) {
    private var micRec: AudioRecord? = null
    private var sysRec: AudioRecord? = null
    private var encoder: MediaCodec? = null
    private var thread: Thread? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    @Volatile private var running = false
    @Volatile var micGain = plan.micGain
    @Volatile var internalGain = plan.internalGain
    var onFailure: ((String) -> Unit)? = null

    @SuppressLint("MissingPermission")
    fun prepare(): AudioPrep {
        try {
            val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(CHUNK * 8)
            val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
            if (plan.mic) {
                micRec = try {
                    AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC).setAudioFormat(fmt).setBufferSizeInBytes(minBuf * 2).build()
                        .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
                } catch (e: Exception) { Log.w(TAG, "mic init failed", e); null }
                micRec?.let { r -> attachEffects(r.audioSessionId) }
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
        } catch (e: Exception) {
            stop()
            throw e
        }
    }

    private fun attachEffects(sessionId: Int) {
        if (sessionId <= 0 || !plan.noiseSuppression) return
        if (NoiseSuppressor.isAvailable()) {
            noiseSuppressor = try { NoiseSuppressor.create(sessionId)?.also { it.enabled = true } } catch (_: Exception) { null }
        }
        if (AcousticEchoCanceler.isAvailable()) {
            echoCanceler = try { AcousticEchoCanceler.create(sessionId)?.also { it.enabled = true } } catch (_: Exception) { null }
        }
    }

    fun start() {
        val enc = encoder ?: return
        enc.start()
        running = true
        thread = Thread({ loop(enc) }, "cf-audio").also { it.isDaemon = true; it.start() }
    }

    fun stop() {
        running = false
        thread?.join(4_000)
        thread = null
        runCatching { noiseSuppressor?.release() }
        runCatching { echoCanceler?.release() }
        noiseSuppressor = null; echoCanceler = null
        runCatching { micRec?.stop() }
        runCatching { sysRec?.stop() }
        runCatching { micRec?.release() }
        runCatching { sysRec?.release() }
        runCatching { encoder?.stop() }
        runCatching { encoder?.release() }
        micRec = null; sysRec = null; encoder = null
    }

    private fun loop(enc: MediaCodec) {
        val raw = ShortArray(4096)
        val micChunk = ShortArray(CHUNK)
        val sysChunk = ShortArray(CHUNK)
        val mixed = ShortArray(CHUNK)
        val micRing = PcmSourceBuffer()
        val sysRing = PcmSourceBuffer()
        val info = MediaCodec.BufferInfo()
        var totalSamples = 0L
        var failed = false
        try {
            micRec?.let { r ->
                r.startRecording()
                if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException("Microphone did not start recording")
            }
            sysRec?.let { r ->
                r.startRecording()
                if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException("Internal audio did not start recording")
            }
            var startUs = System.nanoTime() / 1000
            var nextTickNs = System.nanoTime()
            while (running) {
                micRec?.let { r -> readAvailable(r, raw, micRing) }
                sysRec?.let { r -> readAvailable(r, raw, sysRing) }
                val nowNs = System.nanoTime()
                if (nowNs < nextTickNs) {
                    val sleepMs = ((nextTickNs - nowNs) / 1_000_000L).coerceIn(1, 15)
                    Thread.sleep(sleepMs)
                    continue
                }
                micRing.drain(micChunk)
                sysRing.drain(sysChunk)
                val n = PcmMixer.mix(
                    if (micRec != null) micChunk else null, if (micRec != null) CHUNK else 0,
                    if (sysRec != null) sysChunk else null, if (sysRec != null) CHUNK else 0,
                    micGain, internalGain, mixed,
                )
                val ptsUs = startUs + totalSamples * 1_000_000L / RATE
                feed(enc, mixed, n, ptsUs)
                drain(enc, info, stopOnEos = false)
                totalSamples += CHUNK
                nextTickNs += CHUNK * 1_000_000L / RATE
                if (nextTickNs < nowNs - 500_000_000L) { nextTickNs = nowNs; startUs = nowNs / 1_000_000L - totalSamples * 1_000_000L / RATE }
            }
            // Clean end-of-stream and bounded drain.
            val endPts = startUs + totalSamples * 1_000_000L / RATE
            val deadline = System.nanoTime() + 3_000_000_000L
            var queuedEos = false
            while (!queuedEos && System.nanoTime() < deadline) {
                val idx = enc.dequeueInputBuffer(20_000)
                if (idx >= 0) { enc.queueInputBuffer(idx, 0, 0, endPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM); queuedEos = true }
            }
            while (System.nanoTime() < deadline) { if (drain(enc, info, stopOnEos = true)) break }
        } catch (e: Exception) {
            if (running) {
                failed = true
                Log.e(TAG, "audio loop failed", e)
            }
        } finally {
            runCatching { micRec?.stop() }
            runCatching { sysRec?.stop() }
            if (failed && running) onFailure?.invoke("audio pipeline stopped")
        }
    }

    private fun readAvailable(r: AudioRecord, raw: ShortArray, ring: PcmSourceBuffer) {
        while (true) {
            val n = r.read(raw, 0, raw.size, AudioRecord.READ_NON_BLOCKING)
            if (n > 0) { ring.append(raw, n); continue }
            if (n == 0) return
            throw java.io.IOException("AudioRecord.read failed with error $n")
        }
    }

    private fun feed(enc: MediaCodec, pcm: ShortArray, n: Int, ptsUs: Long) {
        val idx = enc.dequeueInputBuffer(20_000)
        if (idx < 0) return
        val buf = enc.getInputBuffer(idx) ?: return
        buf.clear()
        val accepted = minOf(n.coerceAtLeast(0), buf.remaining() / 2)
        buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, 0, accepted)
        enc.queueInputBuffer(idx, 0, accepted * 2, ptsUs, 0)
    }

    private fun drain(enc: MediaCodec, info: MediaCodec.BufferInfo, stopOnEos: Boolean): Boolean {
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
                            sinks().forEach { it.onSample(EncodedSample(EncodedSample.AUDIO, bytes, info.presentationTimeUs, true)) }
                        }
                    }
                    enc.releaseOutputBuffer(idx, false)
                    if (eos && stopOnEos) return true
                }
            }
        }
    }

    private companion object {
        const val TAG = "AudioCapture"
        const val RATE = 44_100
        const val CHUNK = 882 // exactly 20 ms at 44.1 kHz
    }
}
