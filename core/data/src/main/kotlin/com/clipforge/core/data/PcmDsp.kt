package com.clipforge.core.data

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/** Streaming linear resampler that keeps fractional phase across decoder buffer boundaries. */
class LinearResampler(private val inRate: Int, private val outRate: Int = 16_000) {
    private val ratio = inRate.toDouble() / outRate.toDouble()
    private var carry = ShortArray(0)
    private var pos = 0.0

    fun feed(input: ShortArray, length: Int = input.size): ShortArray {
        if (inRate == outRate) return input.copyOf(length)
        val n = length.coerceIn(0, input.size)
        val combined = ShortArray(carry.size + n)
        System.arraycopy(carry, 0, combined, 0, carry.size)
        System.arraycopy(input, 0, combined, carry.size, n)
        val cap = ((n + carry.size + 2) * outRate.toDouble() / inRate).toInt() + 4
        val out = ShortArray(cap)
        var count = 0
        var p = pos
        while (p + 1.0 < combined.size && count < cap) {
            val i = p.toInt()
            val f = (p - i).toFloat()
            val value = combined[i] * (1f - f) + combined[i + 1] * f
            out[count++] = value.roundToInt().coerceIn(-32768, 32767).toShort()
            p += ratio
        }
        val keepFrom = floor(p).toInt().coerceIn(0, combined.size)
        carry = combined.copyOfRange(keepFrom, combined.size)
        pos = p - keepFrom
        return out.copyOf(count)
    }

    /**
     * Emits the remaining interpolation tail at end of stream (holding the final sample at the
     * boundary) and resets internal state so the resampler can be reused.
     */
    fun flush(): ShortArray {
        if (inRate == outRate) {
            carry = ShortArray(0); pos = 0.0
            return ShortArray(0)
        }
        if (carry.isEmpty()) { pos = 0.0; return ShortArray(0) }
        val cap = (carry.size * outRate.toDouble() / inRate).toInt() + 4
        val out = ShortArray(cap)
        var count = 0
        var p = pos
        while (p < carry.size && count < cap) {
            val i = p.toInt().coerceAtMost(carry.size - 1)
            val j = (i + 1).coerceAtMost(carry.size - 1)
            val f = if (i == j) 0f else (p - i).toFloat()
            out[count++] = (carry[i] * (1f - f) + carry[j] * f).roundToInt().coerceIn(-32768, 32767).toShort()
            p += ratio
        }
        carry = ShortArray(0); pos = 0.0
        return out.copyOf(count)
    }
}

fun mixInterleavedToMono(input: ShortArray, count: Int, channels: Int): ShortArray {
    val ch = channels.coerceAtLeast(1)
    val frames = (count / ch).coerceAtLeast(0)
    val out = ShortArray(frames)
    for (f in 0 until frames) {
        var sum = 0L
        for (c in 0 until ch) sum += input[f * ch + c]
        out[f] = (sum / ch).toInt().coerceIn(-32768, 32767).toShort()
    }
    return out
}

/** Voice-friendly denoiser: 90 Hz DC/hum high-pass + smooth downward expander (not a hard mute gate). */
class VoiceNoiseDsp(sampleRate: Int, private val channels: Int) {
    private val ch = channels.coerceAtLeast(1)
    private val rc = 1.0 / (2.0 * Math.PI * 90.0)
    private val dt = 1.0 / sampleRate.coerceAtLeast(8000)
    private val hpAlpha = (rc / (rc + dt)).toFloat()
    private val prevX = FloatArray(ch)
    private val prevY = FloatArray(ch)
    private var env = 0f
    private var gain = 1f
    private val envRelease = exp(-dt / 0.06).toFloat()
    private val gainUp = (1f - exp(-dt / 0.012)).toFloat()
    private val gainDown = (1f - exp(-dt / 0.15)).toFloat()

    fun reset() {
        prevX.fill(0f); prevY.fill(0f); env = 0f; gain = 1f
    }

    fun processInPlace(samples: ShortArray) {
        var i = 0
        while (i + ch - 1 < samples.size) {
            var peak = 0f
            for (c in 0 until ch) {
                val x = samples[i + c].toFloat()
                val y = hpAlpha * (prevY[c] + x - prevX[c])
                prevX[c] = x; prevY[c] = y
                samples[i + c] = y.roundToInt().coerceIn(-32768, 32767).toShort()
                peak = maxOf(peak, kotlin.math.abs(y))
            }
            val ec = if (peak > env) 0.2f else envRelease
            env = peak + (env - peak) * ec
            val targetGain = if (env < 110f) 0.18f else 1f
            val gc = if (targetGain > gain) gainUp else gainDown
            gain += (targetGain - gain) * gc
            for (c in 0 until ch) {
                samples[i + c] = (samples[i + c] * gain).roundToInt().coerceIn(-32768, 32767).toShort()
            }
            i += ch
        }
    }
}
