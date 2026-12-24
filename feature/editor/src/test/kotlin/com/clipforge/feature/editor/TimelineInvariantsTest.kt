package com.clipforge.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineInvariantsTest {
    private fun clip(dur: Long, id: String) = Clip(id = id, uri = "file:///a.mp4", sourceDurationMs = dur, width = 1920, height = 1080)
    private fun project(vararg clips: Clip) = Project(id = "p", name = "t", clips = clips.toList())

    @Test fun overlaySpanClampsToProjectDuration() {
        assertEquals(0L to 3000L, overlaySpan(5000, 0, 3000))
        assertEquals(800L to 1000L, overlaySpan(1000, 800, 3000))
        assertEquals(999L to 1000L, overlaySpan(1000, 5000, 3000))
        assertEquals(0L to 0L, overlaySpan(0, 100, 3000))
    }

    @Test fun deletingClipClampsCrossingOverlayAndAudioToNewDuration() {
        val p = Project(
            id = "p", name = "t", clips = listOf(clip(3000, "a"), clip(3000, "b")),
            overlays = listOf(
                OverlayItem(id = "edge", kind = OverlayKind.TEXT, text = "edge", startMs = 2000, endMs = 3500),
                OverlayItem(id = "gone", kind = OverlayKind.TEXT, text = "gone", startMs = 500, endMs = 900),
                OverlayItem(id = "tail", kind = OverlayKind.TEXT, text = "tail", startMs = 4000, endMs = 5000),
            ),
            audio = listOf(
                AudioItem(id = "aEdge", kind = AudioKind.MUSIC, uri = "u", label = "m", durationMs = 2000, startMs = 2000),
                AudioItem(id = "aTail", kind = AudioKind.MUSIC, uri = "u", label = "m", durationMs = 1000, startMs = 4000),
            ),
            markersMs = listOf(500, 4500),
        )
        val q = TimelineOps.delete(p, "a")
        assertEquals(3000L, q.totalDurationMs)
        val overlays = q.overlays.associateBy { it.id }
        assertEquals(0L, overlays["edge"]!!.startMs)
        assertEquals(500L, overlays["edge"]!!.endMs)
        assertNull(overlays["gone"])
        assertEquals(1000L, overlays["tail"]!!.startMs)
        assertEquals(2000L, overlays["tail"]!!.endMs)
        val audio = q.audio.associateBy { it.id }
        assertEquals(0L, audio["aEdge"]!!.startMs)
        assertEquals(1000L, audio["aEdge"]!!.durationMs)
        assertEquals(1000L, audio["aTail"]!!.startMs)
        assertEquals(listOf(1500L), q.markersMs)
        assertTrue(q.overlays.all { it.startMs >= 0L && it.endMs <= q.totalDurationMs })
        assertTrue(q.audio.all { it.startMs >= 0L && it.startMs + it.durationMs <= q.totalDurationMs })
    }

    @Test fun shrinkingClipRemovesTailPortionAndKeepsLaterItemsAligned() {
        val p = Project(
            id = "p", name = "t", clips = listOf(clip(10_000, "a"), clip(5_000, "b")),
            overlays = listOf(
                OverlayItem(id = "cross", kind = OverlayKind.TEXT, text = "cross", startMs = 4000, endMs = 6000),
                OverlayItem(id = "later", kind = OverlayKind.TEXT, text = "later", startMs = 11_000, endMs = 12_000),
            ),
            audio = listOf(
                AudioItem(id = "aCross", kind = AudioKind.MUSIC, uri = "u", label = "m", durationMs = 3000, startMs = 4000),
                AudioItem(id = "aLater", kind = AudioKind.MUSIC, uri = "u", label = "m", durationMs = 1000, startMs = 12_000),
            ),
            markersMs = listOf(2500, 12_000),
        )
        val q = TimelineOps.setSpeed(p, "a", 2f)
        assertEquals(10_000L, q.totalDurationMs)
        val overlays = q.overlays.associateBy { it.id }
        assertEquals(4000L, overlays["cross"]!!.startMs)
        assertEquals(5000L, overlays["cross"]!!.endMs)
        assertEquals(6000L, overlays["later"]!!.startMs)
        assertEquals(7000L, overlays["later"]!!.endMs)
        val audio = q.audio.associateBy { it.id }
        assertEquals(4000L, audio["aCross"]!!.startMs)
        assertEquals(1000L, audio["aCross"]!!.durationMs)
        assertEquals(7000L, audio["aLater"]!!.startMs)
        assertEquals(listOf(2500L, 7000L), q.markersMs)
        assertTrue(q.overlays.all { it.startMs >= 0L && it.endMs <= q.totalDurationMs })
        assertTrue(q.audio.all { it.startMs >= 0L && it.startMs + it.durationMs <= q.totalDurationMs })
    }
}
