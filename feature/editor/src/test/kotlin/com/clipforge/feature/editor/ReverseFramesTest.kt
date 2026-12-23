package com.clipforge.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReverseFramesTest {
    @Test fun timestampsDescendInSourceOrder() {
        val t = ReverseFrames.timestampsMs(10_000, 10)
        assertEquals(100, t.size)
        assertEquals(9_999L, t.first())
        assertTrue((0 until t.size - 1).all { t[it] > t[it + 1] })
    }

    @Test fun yuv601LimitedRangeValuesAreStandard() {
        assertEquals(235, ReverseFrames.rgbToY(255, 255, 255))
        assertEquals(16, ReverseFrames.rgbToY(0, 0, 0))
        assertEquals(128, ReverseFrames.rgbToU(255, 255, 255))
        assertEquals(128, ReverseFrames.rgbToV(0, 0, 0))
        assertTrue(ReverseFrames.rgbToU(0, 0, 255) > 200)
    }
}
