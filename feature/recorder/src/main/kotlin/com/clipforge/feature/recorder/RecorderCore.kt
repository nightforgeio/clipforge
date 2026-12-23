package com.clipforge.feature.recorder

import com.clipforge.core.data.RecorderSettings
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/* ---------- Pure, unit-tested logic used by the recording pipeline ---------- */

/** What the video encoder can do on this device (backed by MediaCodecList on a real phone). */
interface EncoderLimits {
    fun isSizeSupported(width: Int, height: Int): Boolean
    fun maxFps(width: Int, height: Int): Int
}

data class DeviceInfo(val screenWidth: Int, val screenHeight: Int, val densityDpi: Int, val memoryMb: Long)

data class RecordingPlan(val width: Int, val height: Int, val fps: Int, val videoBitrateKbps: Int, val densityDpi: Int) {
    val shortSide: Int get() = min(width, height)
}

object PlanBuilder {
    private val STEPS = listOf(1440, 1080, 720, 480)
    private const val BITS_PER_PIXEL = 0.12

    /** Short-side resolution (p) and fps recommended for this phone. */
    fun recommendPreset(dev: DeviceInfo, limits: EncoderLimits): Pair<Int, Int> {
        val screenShort = min(dev.screenWidth, dev.screenHeight)
        var res = when {
            dev.memoryMb < 3_000 -> 720
            else -> 1080
        }
        res = min(res, STEPS.firstOrNull { it <= screenShort } ?: 480)
        var fps = if (dev.memoryMb >= 6_000) 60 else 30
        // Walk down until the encoder really supports it.
        while (true) {
            val (w, h) = outputSize(dev, res, limits)
            fps = min(fps, max(limits.maxFps(w, h), 24))
            if (limits.isSizeSupported(w, h) || res == 480) break
            res = STEPS.last { it < res }
        }
        return res to (if (fps >= 60) 60 else 30)
    }

    fun outputSize(dev: DeviceInfo, shortSidePx: Int, limits: EncoderLimits): Pair<Int, Int> {
        val screenShort = min(dev.screenWidth, dev.screenHeight)
        var scale = min(1.0, shortSidePx.toDouble() / screenShort)
        repeat(12) {
            val w = align16(dev.screenWidth * scale)
            val h = align16(dev.screenHeight * scale)
            if (limits.isSizeSupported(w, h)) return w to h
            scale *= 0.9
        }
        return align16(dev.screenWidth * 0.5) to align16(dev.screenHeight * 0.5)
    }

    private fun align16(v: Double): Int = max(16, (v / 16.0).roundToInt() * 16)

    fun autoBitrateKbps(width: Int, height: Int, fps: Int): Int =
        ((width.toLong() * height * fps * BITS_PER_PIXEL) / 1000).toInt().coerceIn(2_000, 30_000)

    fun build(s: RecorderSettings, dev: DeviceInfo, limits: EncoderLimits): RecordingPlan {
        val (recRes, recFps) = recommendPreset(dev, limits)
        val res = if (s.resolution == 0) recRes else s.resolution
        val (w, h) = outputSize(dev, res, limits)
        val wantedFps = if (s.fps == 0) recFps else s.fps
        val fps = min(wantedFps, max(limits.maxFps(w, h), 24)).let { if (it >= 60) 60 else if (it >= 30) 30 else it }
        val bitrate = if (s.autoBitrate) autoBitrateKbps(w, h, fps) else s.bitrateKbps.coerceIn(500, 60_000)
        return RecordingPlan(w, h, fps, bitrate, dev.densityDpi)
    }
}

/** Monotonic clock that removes paused time from the recording timeline. Thread-safe. */
class PauseClock(private val nowUs: () -> Long = { System.nanoTime() / 1000 }) {
    private var offsetUs = 0L
    private var pausedAtUs = -1L
    private var resumedFlag = false
    private var startUs = -1L

    @Synchronized fun start() { startUs = nowUs(); offsetUs = 0; pausedAtUs = -1; resumedFlag = false }
    @Synchronized fun pause() { if (pausedAtUs < 0) pausedAtUs = nowUs() }
    @Synchronized fun resume() {
        if (pausedAtUs >= 0) {
            offsetUs += nowUs() - pausedAtUs
            pausedAtUs = -1
            resumedFlag = true
        }
    }
    val isPaused: Boolean @Synchronized get() = pausedAtUs >= 0
    /** True exactly once after a resume, so the writer can wait for the next key frame. */
    @Synchronized fun consumeResumed(): Boolean = resumedFlag.also { resumedFlag = false }
    @Synchronized fun adjust(ptsUs: Long): Long = ptsUs - offsetUs
    /** Recorded (unpaused) time since start() in microseconds. */
    @Synchronized fun recordedElapsedUs(): Long {
        if (startUs < 0) return 0
        val end = if (pausedAtUs >= 0) pausedAtUs else nowUs()
        return max(0, end - startUs - offsetUs)
    }
}

class EncodedSample(val track: Int, val data: ByteArray, val ptsUs: Long, val isKey: Boolean) {
    companion object { const val VIDEO = 0; const val AUDIO = 1 }
}

/** Rolling window of encoded samples for "save the last 30/60 seconds". */
class ReplayBuffer(private val windowUs: Long, private val maxBytes: Long = 48L * 1024 * 1024) {
    private val q = ArrayDeque<EncodedSample>()
    private var bytes = 0L

    @Synchronized fun add(s: EncodedSample) {
        q.addLast(s); bytes += s.data.size
        val newest = s.ptsUs
        while (q.size > 1 && (newest - q.first().ptsUs > windowUs + SLACK_US || bytes > maxBytes)) {
            bytes -= q.removeFirst().data.size
        }
    }

    @Synchronized fun sizeBytes() = bytes

    /** Seconds of video currently held (capped at the window). */
    @Synchronized fun bufferedSeconds(): Int {
        if (q.isEmpty()) return 0
        return min((q.last().ptsUs - q.first().ptsUs) / 1_000_000L, windowUs / 1_000_000L).toInt()
    }

    /** Samples from the first key frame inside the window; always starts decodable. Empty if no key frame yet. */
    @Synchronized fun snapshot(): List<EncodedSample> {
        if (q.isEmpty()) return emptyList()
        val list = q.toList()
        val cutoff = list.last().ptsUs - windowUs
        var idx = list.indexOfFirst { it.track == EncodedSample.VIDEO && it.isKey && it.ptsUs >= cutoff }
        if (idx < 0) idx = list.indexOfFirst { it.track == EncodedSample.VIDEO && it.isKey }
        if (idx < 0) return emptyList()
        val base = list[idx].ptsUs
        return list.subList(idx, list.size).filter { it.track == EncodedSample.VIDEO || it.ptsUs >= base }
    }

    companion object { const val SLACK_US = 2_500_000L }
}

/** Detects a writer that cannot keep up (slow storage) so bitrate can be lowered. */
class DropGuard(private val windowMs: Long = 10_000, private val threshold: Int = 5, private val cooldownMs: Long = 15_000) {
    private val drops = ArrayDeque<Long>()
    private var lastReduce = Long.MIN_VALUE / 2

    /** Returns true when the caller should reduce the bitrate now. */
    @Synchronized fun onDropped(nowMs: Long): Boolean {
        drops.addLast(nowMs)
        while (drops.isNotEmpty() && nowMs - drops.first() > windowMs) drops.removeFirst()
        if (drops.size >= threshold && nowMs - lastReduce >= cooldownMs) {
            lastReduce = nowMs
            drops.clear()
            return true
        }
        return false
    }
}

enum class ThermalAction { NONE, WARN, REDUCE_BITRATE, STOP }

object ThermalPolicy {
    // Values of PowerManager.THERMAL_STATUS_*
    fun decide(status: Int): ThermalAction = when {
        status >= 4 -> ThermalAction.STOP          // CRITICAL, EMERGENCY, SHUTDOWN
        status == 3 -> ThermalAction.REDUCE_BITRATE // SEVERE
        status == 2 -> ThermalAction.WARN           // MODERATE
        else -> ThermalAction.NONE
    }

    fun reducedBitrate(currentKbps: Int) = max(1_500, (currentKbps * 0.6).toInt())
}

object SegmentPlanner {
    const val MAX_SEGMENT_BYTES = 3_500L * 1024 * 1024 // stay clear of 4 GB file limits
    fun shouldSplit(segmentDurationUs: Long, segmentBytes: Long, splitMinutes: Int): Boolean =
        (splitMinutes > 0 && segmentDurationUs >= splitMinutes * 60_000_000L) || segmentBytes >= MAX_SEGMENT_BYTES
}

object PcmMixer {
    /** Mixes two mono 16-bit buffers with separate gains into [out]; the shorter one is zero padded. */
    fun mix(a: ShortArray?, nA: Int, b: ShortArray?, nB: Int, gainA: Float, gainB: Float, out: ShortArray): Int {
        val n = max(if (a != null) nA else 0, if (b != null) nB else 0)
        for (i in 0 until n) {
            val x = if (a != null && i < nA) a[i] * gainA else 0f
            val y = if (b != null && i < nB) b[i] * gainB else 0f
            out[i] = (x + y).coerceIn(Short.MIN_VALUE.toFloat(), Short.MAX_VALUE.toFloat()).toInt().toShort()
        }
        return n
    }
}

/** Single-threaded ring buffer for non-blocking AudioRecord reads; underruns are zero-padded to preserve clock. */
class PcmSourceBuffer(private val capacity: Int = 65_536) {
    private val data = ShortArray(capacity)
    private var head = 0
    private var size = 0
    val available: Int get() = size

    fun append(src: ShortArray, count: Int): Int {
        val n = minOf(count, src.size, capacity - size).coerceAtLeast(0)
        for (i in 0 until n) data[(head + size + i) % capacity] = src[i]
        size += n
        return n
    }

    /** Reads exactly outCount samples (or fills [out] up to its size), zero-filling missing samples. Returns real samples read. */
    fun drain(out: ShortArray, outCount: Int = out.size): Int {
        val target = minOf(outCount, out.size).coerceAtLeast(0)
        val real = minOf(size, target)
        for (i in 0 until real) out[i] = data[(head + i) % capacity]
        for (i in real until target) out[i] = 0
        head = (head + real) % capacity
        size -= real
        return real
    }
}
