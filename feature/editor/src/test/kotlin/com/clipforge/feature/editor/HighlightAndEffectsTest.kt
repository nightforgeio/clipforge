package com.clipforge.feature.editor

import com.clipforge.core.data.Jsons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HighlightAndEffectsTest {
    @Test fun mergedRangesMergeOverlapsAndClampEdges() {
        val ranges = HighlightPlanner.mergedRanges(listOf(2_000, 5_000, 29_000, -10, 50_000), 30_000, 3_000, 4_000)
        assertEquals(2, ranges.size)
        assertEquals(0L to 9_000L, ranges[0])
        assertEquals(30_000L, ranges.last().second.coerceAtMost(30_000L))
        assertTrue(ranges.all { it.second <= 30_000L })
    }

    @Test fun buildHighlightProjectSlicesMultiClipTimeline() {
        val a = Clip(id = "a", uri = "file:///a.mp4", sourceDurationMs = 10_000)
        val b = Clip(id = "b", uri = "file:///b.mp4", sourceDurationMs = 10_000)
        val p = Project(name = "Game", clips = listOf(a, b), markersMs = listOf(11_000))
        val h = HighlightPlanner.buildHighlightProject(p, 2_000, 3_000, "HL")!!
        assertNotNull(h)
        assertEquals(2, h.clips.size)
        // marker at 6000 -> range [4000,9000] -> clip a [4000,10000] (6s? range ends 9000 so a is 4000..9000 = 5s)
        assertEquals(5_000L, h.totalDurationMs)
        assertTrue(h.clips.all { it.outMs > it.inMs })
    }

    @Test fun buildHighlightProjectRejectsNoMarkers() {
        val c = Clip(uri = "u", sourceDurationMs = 10_000)
        assertNull(HighlightPlanner.buildHighlightProject(Project(name = "x", clips = listOf(c))))
    }

    @Test fun effectSpecsSerializeWithProject() {
        val p = Project(name = "FX", clips = listOf(Clip(uri = "u", sourceDurationMs = 1000)), censor = CensorSpec(enabled = true, mode = 2), greenScreen = GreenScreenSpec(enabled = true, similarity = 0.5f), denoiseAudio = true)
        val text = Jsons.default.encodeToString(Project.serializer(), p)
        assertEquals(p, Jsons.default.decodeFromString(Project.serializer(), text))
    }
}
