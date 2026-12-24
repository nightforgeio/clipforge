package com.clipforge.core.data

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.math.min

/**
 * Dependency-free animated GIF89a encoder using a 256-colour RGB332 global palette and LZW compression.
 * Pure JVM class so compression can be verified with unit tests and external GIF decoders.
 */
class GifWriter(
    private val width: Int,
    private val height: Int,
    private val out: OutputStream,
    private val loopForever: Boolean = true,
) {
    private var frameCount = 0
    private var delayCs = 10

    init {
        require(width in 1..4096 && height in 1..4096) { "Unsupported GIF size ${width}x$height" }
        writeAscii("GIF89a")
        writeShortLe(width); writeShortLe(height)
        out.write(0xF7) // global colour table, 8 bits/channel, 256 entries
        out.write(0); out.write(0)
        writePalette()
        if (loopForever) {
            out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B))
            writeAscii("NETSCAPE2.0")
            out.write(byteArrayOf(0x03, 0x01, 0x00, 0x00, 0x00))
        }
    }

    fun setDelayMs(ms: Int) { delayCs = (ms / 10).coerceIn(2, 65535) }

    fun addFrame(argb: IntArray) {
        require(argb.size >= width * height) { "Pixel buffer too small" }
        frameCount++
        // Graphic Control Extension: disposal = 1 (restore to background)
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 0x04, 0x04))
        writeShortLe(delayCs); out.write(0); out.write(0)
        // Image Descriptor, full frame, no local palette
        out.write(0x2C); writeShortLe(0); writeShortLe(0); writeShortLe(width); writeShortLe(height); out.write(0)
        val indices = ByteArray(width * height)
        for (i in indices.indices) {
            val c = argb[i]
            val r = (c ushr 16) and 0xFF; val g = (c ushr 8) and 0xFF; val b = c and 0xFF
            indices[i] = (((r shr 5) shl 5) or ((g shr 5) shl 2) or (b shr 6)).toByte()
        }
        out.write(8) // LZW minimum code size (256 colours)
        out.write(LzwEncoder.compress(indices))
    }

    fun finish() {
        out.write(0x3B)
        out.flush()
    }

    private fun writePalette() {
        for (i in 0 until 256) {
            val r = ((i shr 5) and 7) * 255 / 7
            val g = ((i shr 2) and 7) * 255 / 7
            val b = (i and 3) * 255 / 3
            out.write(r); out.write(g); out.write(b)
        }
    }

    private fun writeAscii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
    private fun writeShortLe(v: Int) { out.write(v and 0xFF); out.write((v ushr 8) and 0xFF) }

    /** LZW encoder matching the GIF variable-width LSB-first dictionary rule. */
    object LzwEncoder {
        fun compress(src: ByteArray): ByteArray {
            val encoded = ByteArrayOutputStream()
            val subBlock = ByteArray(255)
            var subUsed = 0
            var bitBuffer = 0L
            var bitCount = 0

            fun flushBlock() {
                if (subUsed > 0) {
                    encoded.write(subUsed)
                    encoded.write(subBlock, 0, subUsed)
                    subUsed = 0
                }
            }
            fun writeByte(b: Int) {
                subBlock[subUsed++] = b.toByte()
                if (subUsed == 255) flushBlock()
            }
            fun emit(code: Int, size: Int) {
                bitBuffer = bitBuffer or ((code.toLong() and 0xFFFFL) shl bitCount)
                bitCount += size
                while (bitCount >= 8) {
                    writeByte((bitBuffer and 0xFFL).toInt())
                    bitBuffer = bitBuffer ushr 8
                    bitCount -= 8
                }
            }

            val clear = 256
            val eoi = 257
            var nextCode = 258
            var codeSize = 9
            var dict = HashMap<Int, Int>(4096)

            if (src.isEmpty()) {
                emit(clear, codeSize); emit(eoi, codeSize)
            } else {
                emit(clear, codeSize)
                var prefix = src[0].toInt() and 0xFF
                for (idx in 1 until src.size) {
                    val k = src[idx].toInt() and 0xFF
                    val key = (prefix shl 8) or k
                    val found = dict[key]
                    if (found != null) {
                        prefix = found
                    } else {
                        emit(prefix, codeSize)
                        if (nextCode < 4096) {
                            dict[key] = nextCode
                            nextCode++
                            if (nextCode > (1 shl codeSize) && codeSize < 12) codeSize++
                        } else {
                            // Dictionary full: emit a clear code at the current 12-bit width, then reset.
                            emit(clear, codeSize)
                            dict = HashMap(4096)
                            nextCode = 258
                            codeSize = 9
                        }
                        prefix = k
                    }
                }
                emit(prefix, codeSize)
                emit(eoi, codeSize)
            }
            if (bitCount > 0) writeByte((bitBuffer and 0xFFL).toInt())
            flushBlock()
            encoded.write(0)
            return encoded.toByteArray()
        }
    }
}
