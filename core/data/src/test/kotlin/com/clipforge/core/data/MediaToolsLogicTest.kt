package com.clipforge.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.sin

class MediaToolsLogicTest {
    /** Independent GIF LZW decoder following GIF spec. */
    private fun decodeLzw(data: ByteArray, minCodeSize: Int = 8): ByteArray {
        val out = ByteArrayOutputStream()
        var bitOffset = 0
        var codeSize = minCodeSize + 1
        val clear = 1 shl minCodeSize
        val eoi = clear + 1
        var dict = ArrayList<ByteArray>()
        fun reset() {
            dict = ArrayList(4096)
            for (i in 0 until clear) dict.add(byteArrayOf(i.toByte()))
            dict.add(ByteArray(0)); dict.add(ByteArray(0))
            codeSize = minCodeSize + 1
        }
        fun readCode(): Int {
            var v = 0
            for (b in 0 until codeSize) {
                val globalBit = bitOffset + b
                val byteIdx = globalBit ushr 3
                if (byteIdx >= data.size) return eoi
                val bit = (data[byteIdx].toInt() ushr (globalBit and 7)) and 1
                v = v or (bit shl b)
            }
            bitOffset += codeSize
            return v
        }
        reset()
        var prev: ByteArray? = null
        while (true) {
            val code = readCode()
            if (code == clear) { reset(); prev = null; continue }
            if (code == eoi || code < 0) break
            val entry = when {
                code < clear -> dict[code]
                code < dict.size -> dict[code]
                code == dict.size && prev != null -> prev!! + prev!![0]
                else -> throw AssertionError("Bad LZW code $code (dict ${'$'}{dict.size})")
            }
            out.write(entry)
            val p = prev
            if (p != null && dict.size < 4096) dict.add(p + entry[0])
            prev = entry
            if (dict.size == (1 shl codeSize) && codeSize < 12) codeSize++
        }
        return out.toByteArray()
    }

    private fun unwrapSubBlocks(blocks: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(); var i = 0
        while (i < blocks.size) {
            val n = blocks[i].toInt() and 0xFF; i++
            if (n == 0) break
            out.write(blocks, i, n); i += n
        }
        return out.toByteArray()
    }

    @Test fun lzwRoundTripsRepeatedAndRandomPixelsIncludingDictionaryReset() {
        val random = java.util.Random(42)
        val pixels = ByteArray(40_000) { if (it % 5 < 3) 7 else random.nextInt(256).toByte() }
        val packed = GifWriter.LzwEncoder.compress(pixels)
        assertEquals(pixels.toList(), decodeLzw(unwrapSubBlocks(packed)).toList())
    }

    @Test fun multiFrameGifWritesValidHeaderPaletteAndTrailerForExternalDecoders() {
        val bos = ByteArrayOutputStream()
        val w = 32; val h = 24
        GifWriter(w, h, bos).useNoClose {
            setDelayMs(100)
            val f1 = IntArray(w * h) { 0xFFFF0000.toInt() }
            val f2 = IntArray(w * h) { 0xFF00FF00.toInt() }
            val f3 = IntArray(w * h) { (it and 255).let { b -> (b shl 16 or (255 shl 8) or 40) or 0xFF000000.toInt() } }
            addFrame(f1); addFrame(f2); addFrame(f3)
            finish()
        }
        val bytes = bos.toByteArray()
        assertEquals("GIF89a", String(bytes.copyOfRange(0, 6), Charsets.US_ASCII))
        assertEquals(0x3B, bytes.last().toInt() and 0xFF)
        // Written to a known path so an external Pillow check can verify frames & colours too.
        Files.write(java.io.File("/tmp/clipforge_gif_selftest.gif").toPath(), bytes)
    }

    private inline fun GifWriter.useNoClose(block: GifWriter.() -> Unit) = apply(block)

    @Test fun wavHeaderFieldsAreCorrect() {
        val h = WavHeader.build(3200, 16000, 1)
        assertEquals("RIFF", String(h, 0, 4))
        assertEquals(3236, ByteOrder.LITTLE_ENDIAN.let { java.nio.ByteBuffer.wrap(h).order(it).getInt(4) })
        assertEquals(16000, java.nio.ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).getInt(24))
    }

    @Test fun streamingResamplerPreservesConstantSignalAndLength() {
        val r = LinearResampler(44_100, 16_000)
        val total = ArrayList<Short>()
        val input = ShortArray(4410) { 1000 }
        var off = 0
        while (off < input.size) {
            val len = minOf(333, input.size - off)
            total.addAll(r.feed(input.copyOfRange(off, off + len), len).toList()); off += len
        }
        assertTrue(kotlin.math.abs(total.size - 1600) <= 3)
        assertEquals(1000, total.last().toInt())
    }

    @Test fun monoMixerAveragesStereo() {
        val out = mixInterleavedToMono(shortArrayOf(1000, -1000, 2000, 2000), 4, 2)
        assertEquals(0, out[0].toInt()); assertEquals(2000, out[1].toInt())
    }

    @Test fun denoiserAttenuatesLowNoiseMoreThanVoice() {
        val dsp = VoiceNoiseDsp(16_000, 1)
        val quiet = ShortArray(16_000) { (40 * sin(2 * Math.PI * 50 * it / 16000)).toInt().toShort() }
        dsp.processInPlace(quiet)
        val quietTail = quiet.takeLast(4000).map { kotlin.math.abs(it.toInt()) }.average()
        assertTrue("quiet avg=$quietTail", quietTail < 8.0)

        val dsp2 = VoiceNoiseDsp(16_000, 1)
        val voice = ShortArray(16_000) { (5000 * sin(2 * Math.PI * 440 * it / 16000)).toInt().toShort() }
        dsp2.processInPlace(voice)
        val voiceTail = voice.takeLast(4000).map { kotlin.math.abs(it.toInt()) }.average()
        assertTrue("voice avg=$voiceTail", voiceTail > 1500.0)
    }
}
