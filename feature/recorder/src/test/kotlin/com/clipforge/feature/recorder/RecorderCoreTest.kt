package com.clipforge.feature.recorder

import com.clipforge.core.data.RecorderSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecorderCoreTest {
    private class Limits(val maxW: Int = 4096, val maxH: Int = 4096, val fps: Int = 60) : EncoderLimits {
        override fun isSizeSupported(width: Int, height: Int) = width <= maxW && height <= maxH && width > 0 && height > 0
        override fun maxFps(width: Int, height: Int) = fps
    }
    private val flagship = DeviceInfo(1440, 3120, 560, 12_000)
    private val budget = DeviceInfo(720, 1600, 320, 2_000)

    @Test fun presetForFlagshipIs1080p60() {
        assertEquals(1080 to 60, PlanBuilder.recommendPreset(flagship, Limits()))
    }

    @Test fun presetForBudgetPhoneIs720p30() {
        assertEquals(720 to 30, PlanBuilder.recommendPreset(budget, Limits()))
    }

    @Test fun presetNeverExceedsScreenOrEncoder() {
        val (res, fps) = PlanBuilder.recommendPreset(DeviceInfo(480, 960, 240, 8_000), Limits(fps = 30))
        assertEquals(480, res); assertEquals(30, fps)
    }

    @Test fun outputSizeKeepsAspectAndAlignsTo16() {
        val (w, h) = PlanBuilder.outputSize(flagship, 1080, Limits())
        assertEquals(0, w % 16); assertEquals(0, h % 16)
        assertEquals(1440.0 / 3120.0, w.toDouble() / h, 0.02)
        assertTrue(minOf(w, h) in 1060..1100)
    }

    @Test fun outputSizeFallsBackWhenEncoderTooSmall() {
        val (w, h) = PlanBuilder.outputSize(flagship, 1440, Limits(maxW = 1280, maxH = 1920))
        assertTrue(w <= 1280 && h <= 1920)
    }

    @Test fun planUsesManualSettingsAndClampsFps() {
        val s = RecorderSettings(resolution = 720, fps = 60, autoBitrate = false, bitrateKbps = 5000)
        val plan = PlanBuilder.build(s, flagship, Limits(fps = 30))
        assertEquals(30, plan.fps)
        assertEquals(5000, plan.videoBitrateKbps)
        assertTrue(plan.shortSide in 700..740)
    }

    @Test fun autoBitrateScalesAndIsBounded() {
        val a = PlanBuilder.autoBitrateKbps(1920, 1080, 30)
        val b = PlanBuilder.autoBitrateKbps(1920, 1080, 60)
        assertTrue(b > a)
        assertEquals(30_000, PlanBuilder.autoBitrateKbps(3840, 2160, 60))
        assertEquals(2_000, PlanBuilder.autoBitrateKbps(320, 240, 24))
    }

    @Test fun pauseClockRemovesPausedTime() {
        var now = 0L
        val c = PauseClock { now }
        c.start()
        now = 1_000_000; assertEquals(1_000_000, c.adjust(now))
        c.pause(); assertTrue(c.isPaused)
        now = 6_000_000
        c.resume(); assertFalse(c.isPaused)
        assertTrue(c.consumeResumed()); assertFalse(c.consumeResumed())
        now = 7_000_000
        assertEquals(2_000_000, c.adjust(now)) // 5s paused removed
        assertEquals(2_000_000, c.recordedElapsedUs())
    }

    @Test fun pauseClockElapsedFreezesWhilePaused() {
        var now = 0L
        val c = PauseClock { now }
        c.start(); now = 3_000_000; c.pause(); now = 10_000_000
        assertEquals(3_000_000, c.recordedElapsedUs())
    }

    private fun feed(buf: ReplayBuffer, seconds: Int, fps: Int = 30, frameBytes: Int = 1000) {
        val total = seconds * fps
        for (i in 0 until total) {
            val pts = i * 1_000_000L / fps
            buf.add(EncodedSample(EncodedSample.VIDEO, ByteArray(frameBytes), pts, i % fps == 0))
            if (i % 3 == 0) buf.add(EncodedSample(EncodedSample.AUDIO, ByteArray(100), pts, true))
        }
    }

    @Test fun replaySnapshotStartsOnKeyFrameAndIsAboutWindowLong() {
        val buf = ReplayBuffer(30_000_000L)
        feed(buf, 100)
        val snap = buf.snapshot()
        val first = snap.first()
        assertEquals(EncodedSample.VIDEO, first.track); assertTrue(first.isKey)
        val dur = (snap.last().ptsUs - first.ptsUs) / 1_000_000.0
        assertTrue("duration $dur", dur in 28.5..30.5)
        assertTrue(snap.filter { it.track == EncodedSample.AUDIO }.all { it.ptsUs >= first.ptsUs })
    }

    @Test fun replayBufferMemoryIsCapped() {
        val buf = ReplayBuffer(60_000_000L, maxBytes = 200_000)
        feed(buf, 60, frameBytes = 5_000)
        assertTrue(buf.sizeBytes() <= 200_000 + 5_000)
        assertTrue(buf.snapshot().isNotEmpty())
    }

    @Test fun replayWithoutKeyFrameIsEmpty() {
        val buf = ReplayBuffer(10_000_000L)
        buf.add(EncodedSample(EncodedSample.VIDEO, ByteArray(10), 0, false))
        assertTrue(buf.snapshot().isEmpty())
        assertEquals(0, ReplayBuffer(1).bufferedSeconds())
    }

    @Test fun dropGuardTriggersOnBurstThenCoolsDown() {
        val g = DropGuard()
        var t = 0L
        repeat(4) { assertFalse(g.onDropped(t)); t += 500 }
        assertTrue(g.onDropped(t))
        repeat(5) { t += 200; assertFalse("cooldown", g.onDropped(t)) }
        t += 16_000
        repeat(4) { assertFalse(g.onDropped(t)); t += 100 }
        assertTrue(g.onDropped(t))
    }

    @Test fun dropGuardIgnoresSlowTrickle() {
        val g = DropGuard()
        var t = 0L
        repeat(20) { assertFalse(g.onDropped(t)); t += 5_000 }
    }

    @Test fun thermalPolicy() {
        assertEquals(ThermalAction.NONE, ThermalPolicy.decide(1))
        assertEquals(ThermalAction.WARN, ThermalPolicy.decide(2))
        assertEquals(ThermalAction.REDUCE_BITRATE, ThermalPolicy.decide(3))
        assertEquals(ThermalAction.STOP, ThermalPolicy.decide(4))
        assertEquals(ThermalAction.STOP, ThermalPolicy.decide(6))
        assertEquals(4800, ThermalPolicy.reducedBitrate(8000))
        assertEquals(1500, ThermalPolicy.reducedBitrate(1000))
    }

    @Test fun segmentPlanner() {
        assertFalse(SegmentPlanner.shouldSplit(10 * 60_000_000L, 1000, 0))
        assertTrue(SegmentPlanner.shouldSplit(5 * 60_000_000L, 1000, 5))
        assertFalse(SegmentPlanner.shouldSplit(4 * 60_000_000L, 1000, 5))
        assertTrue(SegmentPlanner.shouldSplit(1, SegmentPlanner.MAX_SEGMENT_BYTES, 0))
    }

    @Test fun mixerAppliesSeparateGainsAndClips() {
        val mic = shortArrayOf(1000, -1000, 30000)
        val sys = shortArrayOf(2000, 2000, 30000)
        val out = ShortArray(4)
        val n = PcmMixer.mix(mic, 3, sys, 3, 0.5f, 1.0f, out)
        assertEquals(3, n)
        assertEquals(2500, out[0].toInt()); assertEquals(1500, out[1].toInt())
        assertEquals(Short.MAX_VALUE.toInt(), out[2].toInt())
    }

    @Test fun mixerHandlesSingleSourceAndMuting() {
        val out = ShortArray(2)
        assertEquals(2, PcmMixer.mix(shortArrayOf(100, 200), 2, null, 0, 1f, 1f, out))
        assertEquals(200, out[1].toInt())
        PcmMixer.mix(shortArrayOf(100, 200), 2, null, 0, 0f, 1f, out)
        assertEquals(0, out[1].toInt())
    }
}
