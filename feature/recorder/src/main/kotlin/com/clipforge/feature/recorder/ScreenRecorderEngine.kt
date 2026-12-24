package com.clipforge.feature.recorder

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * MediaProjection -> VirtualDisplay -> hardware H.264 encoder (surface input) + AAC audio.
 * Encoded samples are fanned out to [SampleSink]s (file writer and/or instant-replay buffer).
 */
class ScreenRecorderEngine(
    private val projection: MediaProjection,
    val plan: RecordingPlan,
    private val audioPlan: AudioPlan,
    private val clock: PauseClock,
    private val listener: Listener,
) {
    interface Listener {
        fun onFatalError(failure: Failure, detail: String?)
        fun onProjectionStopped()
        fun onAudioFailure() {}
    }

    private val sinks = CopyOnWriteArrayList<SampleSink>()
    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var display: VirtualDisplay? = null
    private var thread: HandlerThread? = null
    private var drainThread: Thread? = null
    private var audio: AudioCapture? = null
    private var callbackThread: HandlerThread? = null
    private var projectionCallback: MediaProjection.Callback? = null
    @Volatile private var running = false
    @Volatile private var stopped = false
    private var skewUs = 0L
    private var skewChecked = false
    private var lastSkewAdjustUs = 0L
    var currentBitrateKbps = plan.videoBitrateKbps; private set
    var actualPlan: RecordingPlan = plan; private set

    fun addSink(s: SampleSink) { sinks.add(s) }

    /** Creates the encoder (with fallbacks) and audio pipeline. Must run before [addSink]/[start]. */
    fun prepare(): AudioPrep {
        try {
            val cbThread = HandlerThread("cf-proj-cb").also { it.start() }
            callbackThread = cbThread
            val callback = object : MediaProjection.Callback() {
                override fun onStop() { if (!stopped) listener.onProjectionStopped() }
            }
            projectionCallback = callback
            projection.registerCallback(callback, Handler(cbThread.looper))
            configureVideo()
            var prep = AudioPrep(false, false)
            if (audioPlan.mic || audioPlan.internal) {
                val a = AudioCapture(projection, audioPlan) { sinks }
                a.onFailure = { Log.w(TAG, "audio stopped: $it"); listener.onAudioFailure() }
                prep = a.prepare()
                if (prep.any) audio = a else a.stop()
            }
            return prep
        } catch (e: Exception) {
            stop()
            throw e
        }
    }

    private fun configureVideo() {
        // Try the requested plan, then progressively safer ones.
        val candidates = listOf(plan) + listOf(
            plan.copy(fps = 30),
            plan.copy(width = (plan.width / 2) / 16 * 16, height = (plan.height / 2) / 16 * 16, fps = 30, videoBitrateKbps = (plan.videoBitrateKbps / 2).coerceAtLeast(1500)),
        ).distinct()
        var last: Exception? = null
        for (p in candidates) {
            try {
                val format = MediaFormat.createVideoFormat(DeviceProbe.VIDEO_MIME, p.width, p.height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, p.videoBitrateKbps * 1000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, p.fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                    // Repeat the previous frame every 100 ms so static scenes keep a steady frame cadence
                    // (no long frozen/black spans) and the video track duration stays aligned with audio.
                    setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
                    if (Build.VERSION.SDK_INT >= 23) setInteger(MediaFormat.KEY_PRIORITY, 0)
                }
                val info = DeviceProbe.selectEncoder()
                val c = if (info != null) MediaCodec.createByCodecName(info.name) else MediaCodec.createEncoderByType(DeviceProbe.VIDEO_MIME)
                try {
                    c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    inputSurface = c.createInputSurface()
                } catch (e: Exception) { c.release(); throw e }
                codec = c; actualPlan = p; currentBitrateKbps = p.videoBitrateKbps
                return
            } catch (e: Exception) {
                Log.w(TAG, "Encoder config failed for ${p.width}x${p.height}@${p.fps}: ${e.message}")
                last = e
            }
        }
        throw IllegalStateException("No working video encoder configuration: ${last?.message}", last)
    }

    fun start() {
        try {
            val c = checkNotNull(codec)
            val surface = checkNotNull(inputSurface)
            clock.start()
            c.start()
            running = true
            val ht = HandlerThread("cf-display").also { it.start() }
            thread = ht
            val vd = projection.createVirtualDisplay(
                "ClipForge", actualPlan.width, actualPlan.height, actualPlan.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, Handler(ht.looper),
            )
            if (vd == null) throw IllegalStateException("Could not create virtual display")
            display = vd
            drainThread = Thread({ drainVideo(c) }, "cf-video").also { it.start() }
            audio?.start()
        } catch (e: Exception) {
            stop()
            throw e
        }
    }

    fun pause() = clock.pause()

    fun resume() {
        clock.resume()
        requestKeyFrame()
    }

    fun requestKeyFrame() {
        try { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } catch (_: Exception) {}
    }

    fun setBitrateKbps(kbps: Int) {
        try {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, kbps * 1000) })
            currentBitrateKbps = kbps
        } catch (e: Exception) { Log.w(TAG, "bitrate change rejected", e) }
    }

    fun setAudioGains(mic: Float, internal: Float) { audio?.micGain = mic; audio?.internalGain = internal }

    fun stop() {
        if (stopped) return
        stopped = true
        runCatching { display?.release() }
        display = null
        projectionCallback?.let { cb -> runCatching { projection.unregisterCallback(cb) } }
        projectionCallback = null
        callbackThread?.quitSafely(); callbackThread = null
        runCatching { codec?.signalEndOfInputStream() }
        // Give the drain thread a chance to flush the EOS; if it does not, stop it before releasing codec.
        val drain = drainThread
        if (drain != null && drain !== Thread.currentThread()) {
            runCatching { drain.join(3_000) }
            if (drain.isAlive) {
                running = false
                drain.interrupt()
                runCatching { drain.join(2_000) }
            }
        }
        running = false
        drainThread = null
        audio?.stop()
        if (drain?.isAlive != true) {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { inputSurface?.release() }
        } else {
            // Releasing a codec while its drain thread is blocked in dequeue can crash the process.
            Log.w(TAG, "Video drain thread did not stop in time; skipping unsafe codec release")
        }
        runCatching { projection.stop() }
        thread?.quitSafely(); thread = null
        codec = null; inputSurface = null
    }

    private fun drainVideo(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        try {
            while (true) {
                val idx = c.dequeueOutputBuffer(info, 10_000)
                when {
                    idx == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> sinks.forEach { it.onFormat(EncodedSample.VIDEO, c.outputFormat) }
                    idx >= 0 -> {
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            val buf = c.getOutputBuffer(idx)
                            if (buf != null) {
                                buf.position(info.offset); buf.limit(info.offset + info.size)
                                val bytes = ByteArray(info.size).also { buf.get(it) }
                                val pts = info.presentationTimeUs + skew(info.presentationTimeUs)
                                val s = EncodedSample(EncodedSample.VIDEO, bytes, pts, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                                sinks.forEach { it.onSample(s) }
                            }
                        }
                        c.releaseOutputBuffer(idx, false)
                        if (eos) break
                    }
                }
                if (stopped && !running) break
            }
        } catch (e: Exception) {
            if (!stopped) {
                Log.e(TAG, "video encoder failed", e)
                listener.onFatalError(Failure.ENCODER_FAILED, e.message)
            }
        }
    }

    /**
     * Frame timestamps should share the monotonic clock with audio; if not, shift them. The offset is
     * re-checked periodically and smoothed so encoders whose clock drifts over long recordings (or
     * across pauses) stay aligned with the audio track instead of slowly falling out of sync.
     */
    private fun skew(ptsUs: Long): Long {
        val now = System.nanoTime() / 1000
        val diff = now - ptsUs
        if (!skewChecked) {
            skewChecked = true
            skewUs = if (abs(diff) > 2_000_000L) diff else 0L
            lastSkewAdjustUs = now
        } else if (now - lastSkewAdjustUs >= 5_000_000L) {
            val target = if (abs(diff) > 2_000_000L) diff else skewUs
            skewUs += (target - skewUs) / 8
            lastSkewAdjustUs = now
        }
        return skewUs
    }

    private companion object { const val TAG = "ScreenRecorderEngine" }
}
