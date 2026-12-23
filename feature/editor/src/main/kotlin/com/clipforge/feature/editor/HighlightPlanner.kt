package com.clipforge.feature.editor

import kotlin.math.max
import kotlin.math.min

object HighlightPlanner {
    /** Merges overlapping/adjacent marker windows around markers into sorted timeline ranges. */
    fun mergedRanges(markersMs: List<Long>, totalMs: Long, preMs: Long = 4_000L, postMs: Long = 6_000L): List<Pair<Long, Long>> {
        if (totalMs <= 0L) return emptyList()
        val raw = markersMs.filter { it in 0..totalMs }.sorted().map { max(0L, it - preMs) to min(totalMs, it + postMs) }
        val out = ArrayList<Pair<Long, Long>>()
        for ((a, b) in raw) {
            val last = out.lastOrNull()
            if (last != null && a <= last.second) out[out.lastIndex] = last.first to max(last.second, b)
            else out += a to b
        }
        return out
    }

    /** Builds a new project containing only the highlight ranges, slicing source clips cleanly. */
    fun buildHighlightProject(p: Project, preMs: Long = 4_000L, postMs: Long = 6_000L, nameSuffix: String = "Highlights"): Project? {
        val ranges = mergedRanges(p.markersMs, p.totalDurationMs, preMs, postMs)
        if (ranges.isEmpty() || p.clips.isEmpty()) return null
        val clipStarts = TimelineOps.starts(p)
        val newClips = ArrayList<Clip>()
        val newOverlays = ArrayList<OverlayItem>()
        var outCursor = 0L

        for ((ra, rb) in ranges) {
            val rangeOutStart = outCursor
            val beforeClips = newClips.size
            for (i in p.clips.indices) {
                val c = p.clips[i]
                val cs = clipStarts[i]
                val ce = cs + c.durationMs
                val oa = max(ra, cs)
                val ob = min(rb, ce)
                if (ob <= oa) continue
                val srcIn = TimelineOps.sourceMs(c, oa - cs).coerceIn(c.inMs, c.outMs - 1)
                val srcOut = if (c.isImage) c.inMs + (ob - oa) else TimelineOps.sourceMs(c, ob - cs).coerceIn(srcIn + 1, c.outMs)
                val slice = if (c.isImage) c.copy(id = newId(), inMs = c.inMs + (oa - cs), outMs = c.inMs + (ob - cs))
                    else c.copy(id = newId(), inMs = srcIn, outMs = srcOut)
                newClips.add(slice)
                outCursor += slice.durationMs
            }
            val produced = outCursor - rangeOutStart
            if (produced <= 0L) continue
            for (o in p.overlays) {
                val oa = max(o.startMs, ra)
                val ob = min(o.endMs, rb)
                if (ob - oa < 200L) continue
                val mappedStart = rangeOutStart + (oa - ra).coerceIn(0L, produced - 200L)
                val mappedEnd = (rangeOutStart + (ob - ra).coerceIn(0L, produced)).coerceAtLeast(mappedStart + 200L).coerceAtMost(rangeOutStart + produced)
                if (mappedEnd > mappedStart) newOverlays.add(o.copy(id = newId(), startMs = mappedStart, endMs = mappedEnd))
            }
            if (newClips.size == beforeClips) continue
        }
        if (newClips.isEmpty()) return null
        return p.copy(
            id = newId(),
            name = "${p.name} $nameSuffix",
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            clips = newClips,
            overlays = newOverlays,
            audio = emptyList(),
            markersMs = emptyList(),
        )
    }
}
