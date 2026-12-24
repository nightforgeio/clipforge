package com.clipforge.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionTimingTest {
    @Test fun cleanCollapsesRepeatedHallucinationsButKeepsShortDoubles() {
        assertEquals("hello hello world", CaptionTiming.clean(" hello   hello hello hello world "))
        assertEquals("very very good", CaptionTiming.clean("very very good"))
    }

    @Test fun timedHindiAndEnglishSegmentsAreMonotonicInsideRange() {
        val text = "नमस्ते दोस्तों आज हम इस गेम को खेलेंगे और खास टिप्स देखेंगे साथ में हिंदी कैप्शन भी जोड़ेंगे"
        val items = CaptionTiming.timed(text, 10_000, 20_000, maxChars = 24)
        assertTrue(items.size >= 2)
        assertTrue(items.first().startMs >= 10_000)
        assertTrue(items.last().endMs <= 20_000)
        assertTrue(items.zipWithNext().all { (a, b) -> a.endMs <= b.startMs && a.text.isNotBlank() })
    }

    @Test fun scriptTimingCreatesNonOverlappingSlots() {
        val items = CaptionTiming.fromScript("पहली लाइन\nSecond line\n\nतीसरी लाइन", 0, 9000)
        assertEquals(3, items.size)
        assertTrue(items[1].startMs >= 3000)
        assertTrue(items[2].startMs >= 6000)
        assertTrue(items.last().endMs <= 9000)
    }
}
