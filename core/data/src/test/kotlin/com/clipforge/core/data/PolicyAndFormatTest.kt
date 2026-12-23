package com.clipforge.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyAndFormatTest {
    private val mb = 1024L * 1024

    @Test fun storageLevels() {
        assertEquals(StorageLevel.CRITICAL, StoragePolicy.level(50 * mb, 500))
        assertEquals(StorageLevel.LOW, StoragePolicy.level(300 * mb, 500))
        assertEquals(StorageLevel.OK, StoragePolicy.level(900 * mb, 500))
    }

    @Test fun cannotStartWhenAlmostFull() {
        assertFalse(StoragePolicy.canStart(150 * mb))
        assertTrue(StoragePolicy.canStart(250 * mb))
    }

    @Test fun minutesRemainingIsReasonable() {
        // 8 Mbps video + 128 kbps audio ~ 1.02 MB/s ~ 61 MB/min -> 6 GB ~ 100 min
        val m = StoragePolicy.minutesRemaining(6L * 1024 * mb, 8000)
        assertTrue(m in 90..110)
    }

    @Test fun durationFormatting() {
        assertEquals("0:00", formatDuration(-5))
        assertEquals("1:05", formatDuration(65_000))
        assertEquals("1:01:01", formatDuration(3_661_000))
    }

    @Test fun byteFormatting() {
        assertEquals("512 B", formatBytes(512))
        assertEquals("1.5 MB", formatBytes((1.5 * 1024 * 1024).toLong()))
    }
}
