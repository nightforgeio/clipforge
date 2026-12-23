package com.clipforge.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorLogicTest {
    private fun clip(dur: Long = 10_000, id: String = newId()) = Clip(id = id, uri = "file:///a.mp4", sourceDurationMs = dur, width = 1920, height = 1080)
    private fun project(vararg c: Clip) = Project(id = "p", name = "t", clips = c.toList())

    @Test fun splitCreatesTwoClipsCoveringTheSameSource() {
        val p = project(clip())
        val s = TimelineOps.splitAt(p, 4_000)!!
        assertEquals(2, s.clips.size)
        assertEquals(0L, s.clips[0].inMs); assertEquals(4_000L, s.clips[0].outMs)
        assertEquals(4_000L, s.clips[1].inMs); assertEquals(10_000L, s.clips[1].outMs)
        assertEquals(10_000L, s.totalDurationMs)
        assertTrue(s.clips[0].id != s.clips[1].id)
    }

    @Test fun splitTooCloseToEdgeIsRejected() {
        val p = project(clip())
        assertNull(TimelineOps.splitAt(p, 50)); assertNull(TimelineOps.splitAt(p, 9_950))
        assertNull(TimelineOps.splitAt(Project(name = "empty"), 1000))
    }

    @Test fun splitRespectsSpeed() {
        val p = project(clip().copy(speed = 2f)) // 5 s on the timeline
        assertEquals(5_000L, p.totalDurationMs)
        val s = TimelineOps.splitAt(p, 1_000)!!
        assertEquals(2_000L, s.clips[0].outMs) // 1 s timeline = 2 s of source
        assertEquals(5_000L, s.totalDurationMs)
    }

    @Test fun trimClampsAndKeepsMinimumLength() {
        val c = clip(); val p = project(c)
        val t = TimelineOps.trim(p, c.id, 2_000, 6_000)
        assertEquals(4_000L, t.totalDurationMs)
        val bad = TimelineOps.trim(p, c.id, 9_900, 9_950)
        assertTrue(bad.clips[0].durationMs >= TimelineOps.MIN_CLIP_MS)
        val over = TimelineOps.trim(p, c.id, -50, 99_000)
        assertEquals(0L, over.clips[0].inMs); assertEquals(10_000L, over.clips[0].outMs)
    }

    @Test fun cutRangeRemovesMiddleAndShiftsOverlays() {
        val p = project(clip()).copy(overlays = listOf(
            OverlayItem(kind = OverlayKind.TEXT, text = "keep", startMs = 1_000, endMs = 2_000),
            OverlayItem(kind = OverlayKind.TEXT, text = "gone", startMs = 4_000, endMs = 5_000),
            OverlayItem(kind = OverlayKind.TEXT, text = "later", startMs = 8_000, endMs = 9_000),
        ))
        val q = TimelineOps.cutRange(p, 3_000, 6_000)!!
        assertEquals(7_000L, q.totalDurationMs)
        assertEquals(listOf("keep", "later"), q.overlays.map { it.text })
        assertEquals(5_000L, q.overlays.last().startMs)
    }

    @Test fun cutRangeCannotRemoveEverything() {
        assertNull(TimelineOps.cutRange(project(clip()), 0, 10_000))
        assertNull(TimelineOps.cutRange(project(clip()), 1000, 1100))
    }

    @Test fun deleteMoveDuplicate() {
        val a = clip(id = "a"); val b = clip(5_000, "b")
        var p = project(a, b)
        p = TimelineOps.move(p, "b", -1); assertEquals(listOf("b", "a"), p.clips.map { it.id })
        p = TimelineOps.move(p, "b", -1); assertEquals(listOf("b", "a"), p.clips.map { it.id }) // already first
        p = TimelineOps.duplicate(p, "a"); assertEquals(3, p.clips.size)
        p = TimelineOps.delete(p, "b"); assertEquals(2, p.clips.size)
    }

    @Test fun speedIsClamped() {
        val c = clip(); val p = project(c)
        assertEquals(8f, TimelineOps.setSpeed(p, c.id, 50f).clips[0].speed)
        assertEquals(0.1f, TimelineOps.setSpeed(p, c.id, 0f).clips[0].speed)
        assertEquals(20_000L, TimelineOps.setSpeed(p, c.id, 0.5f).totalDurationMs)
    }

    @Test fun freezeFrameInsertsStillAtPlayhead() {
        val p = project(clip())
        val q = TimelineOps.insertFreeze(p, 4_000, "file:///f.png", 1920, 1080, 2_000)!!
        assertEquals(3, q.clips.size)
        assertTrue(q.clips[1].isImage)
        assertEquals(12_000L, q.totalDurationMs)
        assertEquals(4_000L, TimelineOps.starts(q)[1])
    }

    @Test fun locateMapsTimelineToClip() {
        val p = project(clip(3_000, "a"), clip(2_000, "b"))
        assertEquals(0 to 2_999L, TimelineOps.locate(p, 2_999))
        assertEquals(1 to 500L, TimelineOps.locate(p, 3_500))
        assertEquals(1 to 1_999L, TimelineOps.locate(p, 99_000))
    }

    @Test fun historyUndoRedo() {
        val h = History(1)
        h.push(2); h.push(3)
        assertEquals(2, h.undo()); assertEquals(1, h.undo()); assertFalse(h.canUndo)
        assertEquals(2, h.redo()); assertTrue(h.canRedo)
        h.push(9); assertFalse(h.canRedo)
        h.push(9); assertEquals(1, listOf(h.undo()).size) // no-op push does not add history
        assertEquals(2, h.current)
    }

    @Test fun historyIsBounded() {
        val h = History(0, limit = 3)
        for (i in 1..10) h.push(i)
        var n = 0; while (h.canUndo) { h.undo(); n++ }
        assertEquals(3, n)
    }

    @Test fun fadeCurveDipsAtClipBoundaries() {
        val p = project(clip(4_000, "a"), clip(4_000, "b")).copy(transition = TransitionStyle.DIP_BLACK, transitionMs = 1_000)
        assertEquals(0f, FadeCurve.coverAt(p, 1_000), 0.001f)
        assertEquals(1f, FadeCurve.coverAt(p, 4_000), 0.001f)       // exactly at the cut
        assertEquals(0.5f, FadeCurve.coverAt(p, 3_750), 0.01f)      // halfway into the 500 ms fade out
        assertEquals(0f, FadeCurve.coverAt(p, 0), 0.001f)           // no fade at the very start without clip fade
        assertTrue(FadeCurve.hasAnyFade(p))
    }

    @Test fun clipFadesApplyAtProjectEdges() {
        val c = clip(4_000).copy(fadeInMs = 1_000, fadeOutMs = 1_000)
        val p = project(c)
        assertEquals(1f, FadeCurve.coverAt(p, 0), 0.001f)
        assertEquals(0.5f, FadeCurve.coverAt(p, 500), 0.01f)
        assertEquals(0f, FadeCurve.coverAt(p, 2_000), 0.001f)
        assertTrue(FadeCurve.coverAt(p, 3_900) > 0.8f)
    }

    @Test fun srtRoundTrip() {
        val items = listOf(
            OverlayItem(kind = OverlayKind.CAPTION, text = "Hello\nworld", startMs = 1_000, endMs = 3_500),
            OverlayItem(kind = OverlayKind.CAPTION, text = "नमस्ते", startMs = 3_600_000, endMs = 3_601_250),
            OverlayItem(kind = OverlayKind.TEXT, text = "not a caption", startMs = 0, endMs = 1),
        )
        val srt = Srt.format(items)
        assertTrue(srt.contains("00:00:01,000 --> 00:00:03,500"))
        val back = Srt.parse(srt)
        assertEquals(2, back.size)
        assertEquals("Hello\nworld", back[0].text); assertEquals(3_600_000L, back[1].startMs); assertEquals(3_601_250L, back[1].endMs)
        assertNotNull(back[1].text)
    }

    @Test fun srtParserSkipsGarbage() {
        assertEquals(0, Srt.parse("random text\n\nmore").size)
        assertEquals(1, Srt.parse("1\n00:00:01.5 --> 00:00:02.0\nhi\n\nbad\n00:00:05,000 --> 00:00:04,000\nx").size)
    }

    @Test fun projectSerializationRoundTrip() {
        val p = project(clip()).copy(filter = FilterPreset.SEPIA, voiceEffect = VoiceEffect.DEEP)
        val json = com.clipforge.core.data.Jsons.default.encodeToString(Project.serializer(), p)
        assertEquals(p, com.clipforge.core.data.Jsons.default.decodeFromString(Project.serializer(), json))
    }
}

class ExportPlanningTest {
    private fun p(aspect: AspectMode, w: Int, h: Int) = Project(name = "x", aspect = aspect, clips = listOf(Clip(uri = "u", sourceDurationMs = 1000, width = w, height = h)))

    @Test fun landscapeSourceKeepsRatioAtShortSide() = assertEquals(1920 to 1080, ExportPlanning.frameSize(p(AspectMode.ORIGINAL, 1920, 1080), 1080))
    @Test fun portraitSourceKeepsRatio() = assertEquals(1080 to 1920, ExportPlanning.frameSize(p(AspectMode.ORIGINAL, 1080, 1920), 1080))
    @Test fun aspectModesOverrideSource() {
        assertEquals(1080 to 1920, ExportPlanning.frameSize(p(AspectMode.TALL_9_16, 1920, 1080), 1080))
        assertEquals(720 to 720, ExportPlanning.frameSize(p(AspectMode.SQUARE_1_1, 1920, 1080), 720))
        assertEquals(1280 to 720, ExportPlanning.frameSize(p(AspectMode.WIDE_16_9, 1080, 1920), 720))
    }
    @Test fun dimensionsAreEven() {
        val (w, h) = ExportPlanning.frameSize(p(AspectMode.ORIGINAL, 1001, 777), 481)
        assertEquals(0, w % 2); assertEquals(0, h % 2)
    }
    @Test fun bitrateOrderingAndEstimate() {
        val s = ExportPlanning.bitrateKbps(1920, 1080, ExportQuality.SMALL)
        val h = ExportPlanning.bitrateKbps(1920, 1080, ExportQuality.HIGH)
        assertTrue(s < h)
        assertTrue(ExportPlanning.estimatedBytes(60_000, 1920, 1080, ExportQuality.BALANCED) in 30_000_000L..60_000_000L)
    }
}
