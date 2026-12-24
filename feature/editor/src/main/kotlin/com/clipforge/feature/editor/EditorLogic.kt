package com.clipforge.feature.editor

import kotlinx.serialization.Serializable
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/* ===================== Model (persisted as JSON drafts) ===================== */

@Serializable enum class AspectMode(val ratio: Float?) { ORIGINAL(null), WIDE_16_9(16f / 9f), TALL_9_16(9f / 16f), SQUARE_1_1(1f) }
@Serializable enum class FilterPreset { NONE, BW, SEPIA, WARM, COOL, VIVID, FADED }
@Serializable enum class VoiceEffect(val pitch: Float) { NONE(1f), DEEP(0.8f), HIGH(1.25f), CHIPMUNK(1.6f) }
@Serializable enum class TransitionStyle { NONE, DIP_BLACK, DIP_WHITE }
@Serializable enum class OverlayKind { TEXT, STICKER, CAPTION }
@Serializable enum class AudioKind { MUSIC, VOICEOVER }

@Serializable
data class Clip(
    val id: String = newId(),
    val uri: String,
    val isImage: Boolean = false,
    val sourceDurationMs: Long,
    val width: Int = 0,
    val height: Int = 0,
    val inMs: Long = 0,
    val outMs: Long = sourceDurationMs,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val zoom: Float = 1f,
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
) {
    /** Length on the timeline (after speed change). */
    val durationMs: Long get() = if (isImage) outMs - inMs else ((outMs - inMs) / speed).toLong()
}

@Serializable
data class OverlayItem(
    val id: String = newId(),
    val kind: OverlayKind,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    /** Centre position as a fraction of the frame (0..1). */
    val x: Float = 0.5f,
    val y: Float = if (kind == OverlayKind.CAPTION) 0.86f else 0.5f,
    /** Text height as a fraction of frame height. */
    val size: Float = if (kind == OverlayKind.STICKER) 0.16f else 0.06f,
    val colorArgb: Int = 0xFFFFFFFF.toInt(),
)

@Serializable
data class AudioItem(
    val id: String = newId(),
    val kind: AudioKind,
    val uri: String,
    val label: String,
    val durationMs: Long,
    val startMs: Long = 0,
    val volume: Float = 1f,
)

@Serializable
data class ColorAdjust(val brightness: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f, val warmth: Float = 0f) {
    val isNeutral get() = brightness == 0f && contrast == 0f && saturation == 0f && warmth == 0f
}

@Serializable
data class Project(
    val id: String = newId(),
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val clips: List<Clip> = emptyList(),
    val overlays: List<OverlayItem> = emptyList(),
    val audio: List<AudioItem> = emptyList(),
    val aspect: AspectMode = AspectMode.ORIGINAL,
    val filter: FilterPreset = FilterPreset.NONE,
    val adjust: ColorAdjust = ColorAdjust(),
    val voiceEffect: VoiceEffect = VoiceEffect.NONE,
    val transition: TransitionStyle = TransitionStyle.NONE,
    val transitionMs: Long = 600,
    /** Highlight markers imported from the recorder, in timeline milliseconds. */
    val markersMs: List<Long> = emptyList(),
    val censor: CensorSpec = CensorSpec(),
    val greenScreen: GreenScreenSpec = GreenScreenSpec(),
    val denoiseAudio: Boolean = false,
) {
    val totalDurationMs: Long get() = clips.sumOf { it.durationMs }
}

fun newId(): String = UUID.randomUUID().toString().take(12)

/* ===================== Timeline operations (pure) ===================== */

object TimelineOps {
    const val MIN_CLIP_MS = 200L
    const val MIN_SPEED = 0.1f
    const val MAX_SPEED = 8f

    /** Start of each clip on the timeline. */
    fun starts(p: Project): List<Long> {
        var t = 0L
        return p.clips.map { c -> t.also { t += c.durationMs } }
    }

    /** (clip index, offset inside that clip in timeline ms) for a timeline position, or null if empty. */
    fun locate(p: Project, timelineMs: Long): Pair<Int, Long>? {
        if (p.clips.isEmpty()) return null
        val s = starts(p)
        val t = timelineMs.coerceIn(0, max(0, p.totalDurationMs - 1))
        val i = s.indexOfLast { it <= t }.coerceAtLeast(0)
        return i to (t - s[i])
    }

    /** Source time (ms) inside the clip that corresponds to an offset in timeline ms. */
    fun sourceMs(c: Clip, offsetTimelineMs: Long): Long =
        if (c.isImage) c.inMs + offsetTimelineMs else c.inMs + (offsetTimelineMs * c.speed).toLong()

    fun splitAt(p: Project, timelineMs: Long): Project? {
        val (i, off) = locate(p, timelineMs) ?: return null
        val c = p.clips[i]
        if (off < MIN_CLIP_MS || c.durationMs - off < MIN_CLIP_MS) return null
        val cut = sourceMs(c, off)
        val first = withClampedFades(c.copy(outMs = cut, fadeOutMs = 0))
        val second = withClampedFades(c.copy(id = newId(), inMs = cut, fadeInMs = 0))
        return p.copy(clips = p.clips.toMutableList().apply { removeAt(i); add(i, second); add(i, first) })
    }

    fun delete(p: Project, clipId: String): Project {
        val idx = p.clips.indexOfFirst { it.id == clipId }
        if (idx < 0) return p
        val start = starts(p)[idx]
        val len = p.clips[idx].durationMs
        // Overlays, audio, captions and markers after the removed range shift left so they stay with their video.
        return p.copy(
            clips = p.clips.filterNot { it.id == clipId },
            overlays = shiftOverlays(p.overlays, start, start + len),
            audio = cutAudio(p.audio, start, start + len),
            markersMs = p.markersMs.filter { it < start || it >= start + len }.map { if (it >= start + len) it - len else it },
        )
    }

    /** Remaps audio items when [from, to) is cut from the timeline. */
    private fun cutAudio(items: List<AudioItem>, from: Long, to: Long): List<AudioItem> {
        val len = to - from
        return items.mapNotNull { a ->
            val end = a.startMs + a.durationMs
            when {
                end <= from -> a
                a.startMs >= to -> a.copy(startMs = a.startMs - len)
                a.startMs >= from && end <= to -> null
                a.startMs < from && end <= to -> a.copy(durationMs = (from - a.startMs).coerceAtLeast(0)).takeIf { it.durationMs > 0 }
                a.startMs >= from && end > to -> a.copy(startMs = from, durationMs = (end - to).coerceAtLeast(0)).takeIf { it.durationMs > 0 }
                else -> a.copy(durationMs = (a.durationMs - len).coerceAtLeast(0)).takeIf { it.durationMs > 0 }
            }
        }
    }

    /** Shifts endpoints of timed items when the timeline grows/shrinks by [delta] at position [at]. */
    private fun shiftTimelineTail(p: Project, at: Long, delta: Long): Project {
        if (delta == 0L) return p
        return p.copy(
            overlays = p.overlays.map { o ->
                when {
                    o.startMs >= at -> o.copy(startMs = o.startMs + delta, endMs = o.endMs + delta)
                    o.endMs > at -> o.copy(endMs = (o.endMs + delta).coerceAtLeast(o.startMs + 1))
                    else -> o
                }
            },
            audio = p.audio.map { a ->
                when {
                    a.startMs >= at -> a.copy(startMs = (a.startMs + delta).coerceAtLeast(0))
                    a.startMs + a.durationMs > at -> {
                        val end = (a.startMs + a.durationMs + delta).coerceAtLeast(a.startMs + 1)
                        a.copy(durationMs = end - a.startMs)
                    }
                    else -> a
                }
            },
            markersMs = p.markersMs.mapNotNull { m ->
                when {
                    m >= at -> (m + delta).takeIf { it >= 0 }
                    else -> m
                }
            },
        )
    }

    private fun shiftOverlays(items: List<OverlayItem>, from: Long, to: Long): List<OverlayItem> {
        val len = to - from
        return items.mapNotNull { o ->
            when {
                o.endMs <= from -> o
                o.startMs >= to -> o.copy(startMs = o.startMs - len, endMs = o.endMs - len)
                o.startMs >= from && o.endMs <= to -> null
                else -> {
                    val start = min(o.startMs, from)
                    val end = if (o.endMs > to) o.endMs - len else from
                    o.copy(startMs = start, endMs = max(start + 1L, end))
                }
            }
        }
    }

    /** Removes the timeline range [fromMs, toMs): the "cut out the middle" operation. */
    fun cutRange(p: Project, fromMs: Long, toMs: Long): Project? {
        val a = min(fromMs, toMs)
        val b = max(fromMs, toMs)
        if (b - a < MIN_CLIP_MS) return null
        var q = p
        splitAt(q, a)?.let { q = it }
        splitAt(q, b)?.let { q = it }
        val s = starts(q)
        val doomed = q.clips.filterIndexed { i, c -> s[i] >= a && s[i] + c.durationMs <= b }
        if (doomed.isEmpty() || doomed.size == q.clips.size) return null
        doomed.forEach { q = delete(q, it.id) }
        return q
    }

    fun trim(p: Project, clipId: String, inMs: Long, outMs: Long): Project {
        val idx = p.clips.indexOfFirst { it.id == clipId }
        if (idx < 0) return p
        val c = p.clips[idx]
        val clipStart = starts(p)[idx]
        val oldEnd = clipStart + c.durationMs
        val minSource = min(
            (MIN_CLIP_MS * (if (c.isImage) 1f else c.speed)).toDouble().roundToLong().coerceAtLeast(1L),
            c.sourceDurationMs,
        )
        val o = outMs.coerceIn(minSource, c.sourceDurationMs)
        val i = inMs.coerceIn(0, (o - minSource).coerceAtLeast(0))
        val updated = withClampedFades(c.copy(inMs = i, outMs = o))
        val q = p.copy(clips = p.clips.mapIndexed { index, clip -> if (index == idx) updated else clip })
        return retimeAfterDurationChange(q, oldEnd, clipStart + updated.durationMs)
    }

    fun setSpeed(p: Project, clipId: String, speed: Float): Project {
        val idx = p.clips.indexOfFirst { it.id == clipId }
        if (idx < 0) return p
        val c = p.clips[idx]
        val clipStart = starts(p)[idx]
        val oldEnd = clipStart + c.durationMs
        val updated = withClampedFades(c.copy(speed = if (c.isImage) 1f else speed.coerceIn(MIN_SPEED, MAX_SPEED)))
        val q = p.copy(clips = p.clips.mapIndexed { index, clip -> if (index == idx) updated else clip })
        return retimeAfterDurationChange(q, oldEnd, clipStart + updated.durationMs)
    }

    /** Removes the old tail range [newEnd, oldEnd) when a clip shrinks so later media follows the new end. */
    private fun removeTimelineRange(p: Project, from: Long, to: Long): Project {
        if (to <= from) return p
        val len = to - from
        return p.copy(
            overlays = shiftOverlays(p.overlays, from, to),
            audio = cutAudio(p.audio, from, to),
            markersMs = p.markersMs.filter { it < from || it >= to }.map { if (it >= to) it - len else it },
        )
    }

    private fun retimeAfterDurationChange(p: Project, oldEnd: Long, newEnd: Long): Project = when {
        newEnd > oldEnd -> shiftTimelineTail(p, oldEnd, newEnd - oldEnd)
        newEnd < oldEnd -> removeTimelineRange(p, newEnd, oldEnd)
        else -> p
    }

    private fun withClampedFades(c: Clip): Clip {
        val limit = (c.durationMs / 2).coerceAtLeast(0)
        return c.copy(fadeInMs = c.fadeInMs.coerceIn(0, limit), fadeOutMs = c.fadeOutMs.coerceIn(0, limit))
    }
    fun setVolume(p: Project, clipId: String, v: Float, muted: Boolean) = update(p, clipId) { it.copy(volume = v.coerceIn(0f, 2f), muted = muted) }
    fun setZoom(p: Project, clipId: String, z: Float) = update(p, clipId) { it.copy(zoom = z.coerceIn(1f, 3f)) }
    fun setFades(p: Project, clipId: String, inMs: Long, outMs: Long) = update(p, clipId) {
        val limit = it.durationMs / 2
        it.copy(fadeInMs = inMs.coerceIn(0, limit), fadeOutMs = outMs.coerceIn(0, limit))
    }

    fun move(p: Project, clipId: String, delta: Int): Project {
        val i = p.clips.indexOfFirst { it.id == clipId }
        val j = i + delta
        if (i < 0 || j !in p.clips.indices) return p
        return p.copy(clips = p.clips.toMutableList().apply { add(j, removeAt(i)) })
    }

    fun duplicate(p: Project, clipId: String): Project {
        val i = p.clips.indexOfFirst { it.id == clipId }
        if (i < 0) return p
        val c = p.clips[i]
        val insertion = starts(p)[i] + c.durationMs
        val q = p.copy(clips = p.clips.toMutableList().apply { add(i + 1, c.copy(id = newId())) })
        return shiftTimelineTail(q, insertion, c.durationMs)
    }

    fun append(p: Project, clips: List<Clip>) = p.copy(clips = p.clips + clips)

    /** Puts [clip] first (an intro); overlays, captions and markers move later by its length. */
    fun prepend(p: Project, clip: Clip): Project {
        val d = clip.durationMs
        return p.copy(
            clips = listOf(clip) + p.clips,
            overlays = p.overlays.map { it.copy(startMs = it.startMs + d, endMs = it.endMs + d) },
            audio = p.audio.map { it.copy(startMs = it.startMs + d) },
            markersMs = p.markersMs.map { it + d },
        )
    }

    /** Splits at [timelineMs] and inserts a still image (a frame grab) for [durationMs]. */
    fun insertFreeze(p: Project, timelineMs: Long, imageUri: String, width: Int, height: Int, durationMs: Long = 2000): Project? {
        val split = splitAt(p, timelineMs) ?: return null
        val (i, _) = locate(split, timelineMs + 1) ?: return null
        val freeze = Clip(uri = imageUri, isImage = true, sourceDurationMs = durationMs, width = width, height = height, outMs = durationMs)
        val idx = if (starts(split)[i] >= timelineMs) i else i + 1
        val q = split.copy(clips = split.clips.toMutableList().apply { add(idx, freeze) })
        return shiftTimelineTail(q, timelineMs, durationMs)
    }

    private fun update(p: Project, clipId: String, f: (Clip) -> Clip) =
        p.copy(clips = p.clips.map { if (it.id == clipId) f(it) else it })

    fun overlaysAt(p: Project, timelineMs: Long) = p.overlays.filter { timelineMs in it.startMs until it.endMs }
}

/* ===================== Undo / redo ===================== */

class History<T>(initial: T, private val limit: Int = 100) {
    private val undo = ArrayDeque<T>()
    private val redo = ArrayDeque<T>()
    var current: T = initial; private set
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun push(next: T) {
        if (next == current) return
        undo.addLast(current); if (undo.size > limit) undo.removeFirst()
        redo.clear()
        current = next
    }
    /** Replaces the current state without adding an undo step (used to merge slider drags into one step). */
    fun replace(next: T) { current = next }
    fun undo(): T { if (undo.isNotEmpty()) { redo.addLast(current); current = undo.removeLast() }; return current }
    fun redo(): T { if (redo.isNotEmpty()) { undo.addLast(current); current = redo.removeLast() }; return current }
}

/* ===================== Fades / transitions ===================== */

object FadeCurve {
    /** 0 = clip fully visible, 1 = fully covered by the dip colour. */
    fun coverAt(p: Project, tMs: Long): Float {
        if (p.clips.isEmpty()) return 0f
        val s = TimelineOps.starts(p)
        val i = s.indexOfLast { it <= tMs }.coerceAtLeast(0)
        val c = p.clips[i]
        val start = s[i]
        val end = start + c.durationMs
        val half = if (p.transition == TransitionStyle.NONE) 0L else min(p.transitionMs / 2, c.durationMs / 2)
        val fin = min(c.durationMs / 2, max(c.fadeInMs, if (i > 0) half else 0L))
        val fout = min(c.durationMs / 2, max(c.fadeOutMs, if (i < p.clips.lastIndex) half else 0L))
        var cover = 0f
        if (fin > 0 && tMs - start < fin) cover = max(cover, 1f - (tMs - start).toFloat() / fin)
        if (fout > 0 && end - tMs < fout) cover = max(cover, 1f - (end - tMs).toFloat() / fout)
        return cover.coerceIn(0f, 1f)
    }

    fun hasAnyFade(p: Project) = p.clips.any { it.fadeInMs > 0 || it.fadeOutMs > 0 } || (p.transition != TransitionStyle.NONE && p.clips.size > 1)
}

/* ===================== Captions as SRT ===================== */

object Srt {
    fun format(items: List<OverlayItem>): String = items.filter { it.kind == OverlayKind.CAPTION }.sortedBy { it.startMs }
        .mapIndexed { i, c -> "${i + 1}\n${time(c.startMs)} --> ${time(c.endMs)}\n${c.text}\n" }.joinToString("\n")

    fun time(ms: Long): String {
        val h = ms / 3_600_000; val m = ms / 60_000 % 60; val s = ms / 1000 % 60; val milli = ms % 1000
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, milli)
    }

    private fun parseTime(t: String): Long? {
        val m = Regex("""^(\d+):(\d{2}):(\d{2})[,.](\d{1,3})""").find(t.trim()) ?: return null
        val (h, mi, s, ms) = m.destructured
        return h.toLong() * 3_600_000 + mi.toLong() * 60_000 + s.toLong() * 1000 + ms.padEnd(3, '0').toLong()
    }

    fun parse(text: String): List<OverlayItem> =
        text.replace("\r\n", "\n").trim().split(Regex("\n\\s*\n")).mapNotNull { block ->
            val lines = block.lines().filter { it.isNotBlank() }
            val idx = lines.indexOfFirst { "-->" in it }
            if (idx < 0) return@mapNotNull null
            val (a, b) = lines[idx].split("-->").map { it.trim() }.let { if (it.size == 2) it[0] to it[1] else return@mapNotNull null }
            val start = parseTime(a) ?: return@mapNotNull null
            val end = parseTime(b) ?: return@mapNotNull null
            val body = lines.drop(idx + 1).joinToString("\n")
            if (body.isBlank() || end <= start) null else OverlayItem(kind = OverlayKind.CAPTION, text = body, startMs = start, endMs = end)
        }
}
