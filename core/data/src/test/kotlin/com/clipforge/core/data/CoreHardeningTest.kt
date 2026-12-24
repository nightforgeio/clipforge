package com.clipforge.core.data

import android.media.AudioFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CoreHardeningTest {
    private fun shorts(bytes: ByteArray): ShortArray {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(bb.remaining()).also { bb.get(it) }
    }

    @Test fun pcm8BitIsExpandedAroundSilence() {
        val out = AudioExtractor.toPcm16(byteArrayOf(0, (-128).toByte(), (-1).toByte()), AudioFormat.ENCODING_PCM_8BIT)
        assertArrayEquals(shortArrayOf(-32768, 0, 32512), shorts(out))
    }

    @Test fun pcm16BitDropsOddTrailingByte() {
        val even = byteArrayOf(0x34, 0x12)
        assertArrayEquals(even, AudioExtractor.toPcm16(even, AudioFormat.ENCODING_PCM_16BIT))
        assertArrayEquals(byteArrayOf(1, 2), AudioExtractor.toPcm16(byteArrayOf(1, 2, 3), AudioFormat.ENCODING_PCM_16BIT))
    }

    @Test fun pcmFloatIsClampedTo16BitRange() {
        val pcm = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(-1f).putFloat(0f).putFloat(1f).putFloat(2f).array()
        assertArrayEquals(shortArrayOf(-32767, 0, 32767, 32767), shorts(AudioExtractor.toPcm16(pcm, AudioFormat.ENCODING_PCM_FLOAT)))
    }

    @Test fun packed24BitAnd32BitAreDownsampledLittleEndian() {
        val p24 = byteArrayOf(0, 0, 0, 0x00, 0x00, (-128).toByte(), (-1).toByte(), (-1).toByte(), 0x7F)
        assertArrayEquals(shortArrayOf(0, -32768, 32767), shorts(AudioExtractor.toPcm16(p24, AudioFormat.ENCODING_PCM_24BIT_PACKED)))
        val p32 = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(0x12348000).putInt(Int.MIN_VALUE).array()
        assertArrayEquals(shortArrayOf(0x1234, -32768), shorts(AudioExtractor.toPcm16(p32, AudioFormat.ENCODING_PCM_32BIT)))
    }

    @Test fun unsupportedPcmEncodingThrows() {
        try {
            AudioExtractor.toPcm16(byteArrayOf(1), 999)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("Unsupported")) }
    }

    @Test fun resamplerFlushEmitsTailAndResetsForReuse() {
        val r = LinearResampler(44_100, 16_000)
        val main = r.feed(ShortArray(100) { 1000 })
        val tail = r.flush()
        assertEquals(36, main.size)
        assertEquals(1, tail.size)
        assertTrue(main.all { it.toInt() == 1000 })
        assertTrue(tail.all { it.toInt() == 1000 })
        assertEquals(0, r.flush().size)
        assertEquals(1000, r.feed(ShortArray(10) { 1000 }).first().toInt())
    }

    @Test fun galleryMimeMappingsCoverExportFormats() {
        assertEquals("video/mp4", GalleryExporter.mimeFor(File("a.MP4")))
        assertEquals("video/x-matroska", GalleryExporter.mimeFor(File("a.mkv")))
        assertEquals("video/webm", GalleryExporter.mimeFor(File("a.webm")))
        assertEquals("video/3gpp", GalleryExporter.mimeFor(File("a.3gp")))
        assertEquals("image/gif", GalleryExporter.mimeFor(File("a.gif")))
        assertEquals("image/png", GalleryExporter.mimeFor(File("a.png")))
        assertEquals("image/jpeg", GalleryExporter.mimeFor(File("a.jpeg")))
        assertEquals("image/webp", GalleryExporter.mimeFor(File("a.webp")))
        assertEquals("audio/mp4", GalleryExporter.mimeFor(File("a.m4a")))
        assertEquals("audio/mpeg", GalleryExporter.mimeFor(File("a.mp3")))
        assertEquals("audio/wav", GalleryExporter.mimeFor(File("a.wav")))
        assertEquals("audio/aac", GalleryExporter.mimeFor(File("a.aac")))
        assertEquals("audio/ogg", GalleryExporter.mimeFor(File("a.ogg")))
        assertEquals("application/x-subrip", GalleryExporter.mimeFor(File("a.srt")))
        assertEquals("application/octet-stream", GalleryExporter.mimeFor(File("a.bin")))
    }

    @Test fun restoreBumpsRevisionAndRejectsStaleWrites() {
        val before = AppGraph.dataRevision.value
        var seenInside = -1L
        val result = AppGraph.withDataRestore {
            seenInside = AppGraph.dataRevision.value
            "ok"
        }
        assertEquals("ok", result)
        assertEquals(before, seenInside)
        assertEquals(before + 1, AppGraph.dataRevision.value)
        assertNull(AppGraph.withDataWrite(before) { "stale" })
        assertEquals("fresh", AppGraph.withDataWrite(before + 1) { "fresh" })
        assertNull(AppGraph.withDataWrite(before) { "stale-again" })
        val insideRead = AppGraph.withDataReadLock { AppGraph.dataRevision.value to "read" }
        assertEquals(before + 1, insideRead.first)
        assertEquals("read", insideRead.second)
    }
}
