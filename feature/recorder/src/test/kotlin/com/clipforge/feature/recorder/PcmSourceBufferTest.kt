package com.clipforge.feature.recorder

import org.junit.Assert.assertEquals
import org.junit.Test

class PcmSourceBufferTest {
    @Test fun wrapAroundKeepsOrder() {
        val r = PcmSourceBuffer(8)
        r.append(shortArrayOf(1, 2, 3, 4, 5), 5)
        val a = ShortArray(3); r.drain(a)
        assertEquals(listOf<Short>(1, 2, 3), a.toList())
        r.append(shortArrayOf(6, 7, 8), 3)
        val b = ShortArray(5); r.drain(b)
        assertEquals(listOf<Short>(4, 5, 6, 7, 8), b.toList())
    }

    @Test fun underrunPadsZerosAndReturnsRealCount() {
        val r = PcmSourceBuffer(16)
        r.append(shortArrayOf(10, 20), 2)
        val out = ShortArray(5) { 99 }
        assertEquals(2, r.drain(out))
        assertEquals(listOf<Short>(10, 20, 0, 0, 0), out.toList())
        assertEquals(0, r.available)
    }

    @Test fun overflowNeverOverwritesUnreadData() {
        val r = PcmSourceBuffer(4)
        assertEquals(4, r.append(shortArrayOf(1, 2, 3, 4, 5), 5))
        val out = ShortArray(4); assertEquals(4, r.drain(out))
        assertEquals(4, out[3].toInt())
    }
}
