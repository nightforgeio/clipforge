package com.clipforge.feature.creator

import com.clipforge.feature.editor.newId
import kotlinx.serialization.Serializable
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/* ===================== Designs (thumbnail / banner / logo) ===================== */

@Serializable enum class LayerType { TEXT, RECT, OVAL, EMOJI, IMAGE }
@Serializable enum class DesignKind(val width: Int, val height: Int) {
    THUMBNAIL(1280, 720), BANNER(2560, 1440), LOGO(800, 800), SHORTS_COVER(1080, 1920)
}

@Serializable
data class Layer(
    val id: String = newId(),
    val type: LayerType,
    val text: String = "",
    val uri: String = "",
    /** Centre as a fraction of the canvas. */
    val cx: Float = 0.5f,
    val cy: Float = 0.5f,
    /** Shape / image size as fractions of the canvas. */
    val w: Float = 0.3f,
    val h: Float = 0.3f,
    /** Text / emoji height as a fraction of canvas height. */
    val size: Float = 0.12f,
    val rotation: Float = 0f,
    val color: Int = 0xFFFFFFFF.toInt(),
    val strokeColor: Int = 0xFF000000.toInt(),
    /** Outline width as a fraction of [size]. */
    val strokeWidth: Float = 0f,
    val alpha: Float = 1f,
    val corner: Float = 0f,
)

@Serializable
data class Design(
    val id: String = newId(),
    val name: String,
    val kind: DesignKind,
    val bgTop: Int = 0xFF1B1B21.toInt(),
    val bgBottom: Int = 0xFF1B1B21.toInt(),
    val layers: List<Layer> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val width get() = kind.width
    val height get() = kind.height
}

object DesignOps {
    fun add(d: Design, l: Layer) = d.copy(layers = d.layers + l)
    fun remove(d: Design, id: String) = d.copy(layers = d.layers.filterNot { it.id == id })
    fun update(d: Design, id: String, f: (Layer) -> Layer) = d.copy(layers = d.layers.map { if (it.id == id) f(it) else it })
    fun toFront(d: Design, id: String): Design { val l = d.layers.firstOrNull { it.id == id } ?: return d; return d.copy(layers = d.layers.filterNot { it.id == id } + l) }
    fun toBack(d: Design, id: String): Design { val l = d.layers.firstOrNull { it.id == id } ?: return d; return d.copy(layers = listOf(l) + d.layers.filterNot { it.id == id }) }
    fun duplicate(d: Design, id: String): Design { val l = d.layers.firstOrNull { it.id == id } ?: return d; return add(d, l.copy(id = newId(), cx = (l.cx + 0.03f).coerceAtMost(1f), cy = (l.cy + 0.03f).coerceAtMost(1f))) }

    /** Approximate bounding-box hit test in canvas space (rotation respected). */
    fun hit(l: Layer, d: Design, fx: Float, fy: Float): Boolean {
        val cw = d.width.toFloat(); val ch = d.height.toFloat()
        val (bw, bh) = when (l.type) {
            LayerType.TEXT -> (l.text.lines().maxOfOrNull { it.length } ?: 1) * l.size * ch * 0.6f to l.size * ch * l.text.lines().size
            LayerType.EMOJI -> l.size * ch to l.size * ch
            else -> l.w * cw to l.h * ch
        }
        val dx = (fx - l.cx) * cw; val dy = (fy - l.cy) * ch
        val rad = Math.toRadians(-l.rotation.toDouble())
        val rx = dx * cos(rad) - dy * sin(rad); val ry = dx * sin(rad) + dy * cos(rad)
        return abs(rx) <= bw / 2 + 12 && abs(ry) <= bh / 2 + 12
    }

    fun topmostAt(d: Design, fx: Float, fy: Float): Layer? = d.layers.lastOrNull { hit(it, d, fx, fy) }
}

object DesignTemplates {
    private fun t(text: String, cy: Float, size: Float, color: Int, stroke: Float = 0.12f, cx: Float = 0.5f) =
        Layer(type = LayerType.TEXT, text = text, cx = cx, cy = cy, size = size, color = color, strokeWidth = stroke)

    enum class Id { BOLD_TITLE, SPLIT, REACTION, MINIMAL, GAMING, BANNER_GRADIENT, BANNER_MINIMAL, LOGO_CIRCLE, LOGO_SQUARE, SHORTS_BOLD }

    fun forKind(kind: DesignKind): List<Id> = when (kind) {
        DesignKind.THUMBNAIL -> listOf(Id.BOLD_TITLE, Id.SPLIT, Id.REACTION, Id.MINIMAL, Id.GAMING)
        DesignKind.BANNER -> listOf(Id.BANNER_GRADIENT, Id.BANNER_MINIMAL)
        DesignKind.LOGO -> listOf(Id.LOGO_CIRCLE, Id.LOGO_SQUARE)
        DesignKind.SHORTS_COVER -> listOf(Id.SHORTS_BOLD)
    }

    fun build(id: Id, name: String, title: String, subtitle: String): Design = when (id) {
        Id.BOLD_TITLE -> Design(name = name, kind = DesignKind.THUMBNAIL, bgTop = 0xFF1A237E.toInt(), bgBottom = 0xFF000000.toInt(), layers = listOf(
            Layer(type = LayerType.EMOJI, text = "🔥", cx = 0.84f, cy = 0.25f, size = 0.3f),
            t(title, 0.5f, 0.2f, 0xFFFFEB3B.toInt(), cx = 0.42f),
            t(subtitle, 0.78f, 0.09f, 0xFFFFFFFF.toInt(), 0.1f, cx = 0.42f)))
        Id.SPLIT -> Design(name = name, kind = DesignKind.THUMBNAIL, bgTop = 0xFFFF6F00.toInt(), bgBottom = 0xFFFF6F00.toInt(), layers = listOf(
            Layer(type = LayerType.RECT, cx = 0.75f, cy = 0.5f, w = 0.5f, h = 1f, color = 0xFF000000.toInt()),
            t(title, 0.42f, 0.16f, 0xFFFFFFFF.toInt(), cx = 0.5f), t(subtitle, 0.7f, 0.08f, 0xFFFFEB3B.toInt(), 0.1f)))
        Id.REACTION -> Design(name = name, kind = DesignKind.THUMBNAIL, bgTop = 0xFF6A1B9A.toInt(), bgBottom = 0xFFE91E63.toInt(), layers = listOf(
            Layer(type = LayerType.OVAL, cx = 0.78f, cy = 0.5f, w = 0.36f, h = 0.64f, color = 0x33FFFFFF),
            Layer(type = LayerType.EMOJI, text = "😱", cx = 0.78f, cy = 0.5f, size = 0.5f),
            t(title, 0.4f, 0.2f, 0xFFFFFFFF.toInt(), cx = 0.3f), t(subtitle, 0.7f, 0.09f, 0xFFFFEB3B.toInt(), 0.1f, cx = 0.3f)))
        Id.MINIMAL -> Design(name = name, kind = DesignKind.THUMBNAIL, bgTop = 0xFFF5F5F5.toInt(), bgBottom = 0xFFE0E0E0.toInt(), layers = listOf(
            Layer(type = LayerType.RECT, cx = 0.08f, cy = 0.5f, w = 0.016f, h = 0.6f, color = 0xFF5B3EE6.toInt()),
            t(title, 0.45f, 0.17f, 0xFF212121.toInt(), 0f, cx = 0.5f), t(subtitle, 0.68f, 0.08f, 0xFF5B3EE6.toInt(), 0f, cx = 0.5f)))
        Id.GAMING -> Design(name = name, kind = DesignKind.THUMBNAIL, bgTop = 0xFF12002B.toInt(), bgBottom = 0xFF004D5E.toInt(), layers = listOf(
            Layer(type = LayerType.EMOJI, text = "🎮", cx = 0.8f, cy = 0.5f, size = 0.42f),
            t(title, 0.42f, 0.19f, 0xFF00E5FF.toInt(), cx = 0.38f), t(subtitle, 0.72f, 0.09f, 0xFFFF4081.toInt(), 0.1f, cx = 0.38f)))
        Id.BANNER_GRADIENT -> Design(name = name, kind = DesignKind.BANNER, bgTop = 0xFF5B3EE6.toInt(), bgBottom = 0xFFFF7A2F.toInt(), layers = listOf(
            t(title, 0.47f, 0.12f, 0xFFFFFFFF.toInt(), 0.06f), t(subtitle, 0.6f, 0.05f, 0xFFFFFFFF.toInt(), 0f)))
        Id.BANNER_MINIMAL -> Design(name = name, kind = DesignKind.BANNER, bgTop = 0xFF101018.toInt(), bgBottom = 0xFF101018.toInt(), layers = listOf(
            Layer(type = LayerType.RECT, cx = 0.5f, cy = 0.55f, w = 0.12f, h = 0.006f, color = 0xFFFF7A2F.toInt()),
            t(title, 0.47f, 0.1f, 0xFFFFFFFF.toInt(), 0f), t(subtitle, 0.6f, 0.045f, 0xFFBDBDBD.toInt(), 0f)))
        Id.LOGO_CIRCLE -> Design(name = name, kind = DesignKind.LOGO, bgTop = 0x00000000, bgBottom = 0x00000000, layers = listOf(
            Layer(type = LayerType.OVAL, w = 0.9f, h = 0.9f, color = 0xFF5B3EE6.toInt()),
            t(title.take(2).uppercase(), 0.5f, 0.36f, 0xFFFFFFFF.toInt(), 0f)))
        Id.LOGO_SQUARE -> Design(name = name, kind = DesignKind.LOGO, bgTop = 0xFFFFFFFF.toInt(), bgBottom = 0xFFFFFFFF.toInt(), layers = listOf(
            Layer(type = LayerType.RECT, w = 0.8f, h = 0.8f, color = 0xFFFF7A2F.toInt(), corner = 0.18f),
            t(title.take(1).uppercase(), 0.5f, 0.5f, 0xFFFFFFFF.toInt(), 0f)))
        Id.SHORTS_BOLD -> Design(name = name, kind = DesignKind.SHORTS_COVER, bgTop = 0xFF1A237E.toInt(), bgBottom = 0xFFE91E63.toInt(), layers = listOf(
            t(title, 0.42f, 0.09f, 0xFFFFFFFF.toInt()), t(subtitle, 0.55f, 0.045f, 0xFFFFEB3B.toInt(), 0.1f)))
    }
}

/** Platform UI zones as fractions of the canvas (left, top, right, bottom). */
data class Zone(val left: Float, val top: Float, val right: Float, val bottom: Float, val label: String)

object SafeAreas {
    /** Thumbnail: video timestamp badge bottom-right, plus a title-safe margin. */
    fun thumbnail() = listOf(Zone(0.82f, 0.86f, 1f, 1f, "timestamp"))
    fun titleSafe(fraction: Float = 0.9f) = Zone((1 - fraction) / 2, (1 - fraction) / 2, 1 - (1 - fraction) / 2, 1 - (1 - fraction) / 2, "title-safe")

    /** YouTube banner (2560x1440): the area visible on every device is 1546x423 in the centre. */
    fun bannerAllDevices(): Zone { val w = 1546f / 2560f; val h = 423f / 1440f; return Zone((1 - w) / 2, (1 - h) / 2, 1 - (1 - w) / 2, 1 - (1 - h) / 2, "all-devices") }
    fun bannerDesktop(): Zone { val h = 423f / 1440f; return Zone(0f, (1 - h) / 2, 1f, 1 - (1 - h) / 2, "desktop") }

    /** Vertical video: bottom caption / buttons zone and the right-hand action column. */
    fun shorts() = listOf(Zone(0f, 0.78f, 1f, 1f, "caption"), Zone(0.84f, 0.45f, 1f, 0.78f, "buttons"), Zone(0f, 0f, 1f, 0.08f, "top-bar"))
    fun square() = listOf(Zone(0f, 0.88f, 1f, 1f, "controls"))
    fun wide() = listOf(Zone(0f, 0.88f, 1f, 1f, "controls"), Zone(0.82f, 0.86f, 1f, 1f, "timestamp"))

    fun forDesign(kind: DesignKind): List<Zone> = when (kind) {
        DesignKind.THUMBNAIL -> thumbnail() + titleSafe()
        DesignKind.BANNER -> listOf(bannerAllDevices(), bannerDesktop())
        DesignKind.LOGO -> listOf(Zone(0.1f, 0.1f, 0.9f, 0.9f, "circle-safe"))
        DesignKind.SHORTS_COVER -> shorts()
    }
}

/* ===================== Text templates ===================== */

object TemplateEngine {
    /** Letters/digits plus combining marks, which Hindi and other Indic scripts need for vowel signs. */
    private fun isTagChar(c: Char): Boolean = c.isLetterOrDigit() ||
        Character.getType(c).let { it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt() }

    /** Replaces {name} markers; unknown markers are left visible so the user notices them. */
    fun fill(template: String, vars: Map<String, String>): String =
        Regex("""\{(\w+)\}""").replace(template) { m -> vars[m.groupValues[1]]?.takeIf { it.isNotBlank() } ?: m.value }

    fun hashtags(topic: String, keywords: String, max: Int = 15): List<String> {
        val words = (keywords.split(Regex("[,\\n]")) + topic.split(Regex("[,\\n]")))
            .map { it.trim() }.filter { it.isNotEmpty() }
        val tags = LinkedHashSet<String>()
        for (w in words) {
            val tag = Normalizer.normalize(w, Normalizer.Form.NFC).filter(::isTagChar).lowercase()
            if (tag.length in 2..30) tags.add("#$tag")
            // also the single words of a phrase, so "gaming setup tour" yields #gaming #setup #tour
            w.split(Regex("\\s+")).map { p -> p.filter(::isTagChar).lowercase() }.filter { it.length in 3..30 }.forEach { tags.add("#$it") }
        }
        return tags.take(max)
    }
}

/* ===================== Idea notes, scripts, checklist, calendar ===================== */

@Serializable data class IdeaNote(val id: String = newId(), val title: String, val body: String = "", val updatedAt: Long = System.currentTimeMillis())
@Serializable data class ScriptDoc(val id: String = newId(), val title: String, val body: String = "", val updatedAt: Long = System.currentTimeMillis())

@Serializable
data class CalendarItem(
    val id: String = newId(),
    val title: String,
    val notes: String = "",
    val dueAt: Long,
    val remind: Boolean = true,
    /** Minutes before [dueAt] to notify. */
    val leadMinutes: Int = 60,
    val done: Boolean = false,
)

@Serializable
data class ChecklistDoc(val id: String = newId(), val name: String, val checked: Set<String> = emptySet(), val custom: List<String> = emptyList(), val updatedAt: Long = System.currentTimeMillis())

object Checklists {
    /** Stable ids; display text comes from string resources so it can be translated. */
    val BUILT_IN: List<Pair<String, List<String>>> = listOf(
        "before" to listOf("hook", "audio", "cuts", "captions"),
        "details" to listOf("title", "description", "tags", "chapters", "language"),
        "visuals" to listOf("thumbnail", "endscreen", "cards", "playlist"),
        "publish" to listOf("visibility", "schedule", "audience", "share"),
    )
    val ALL_IDS: List<String> get() = BUILT_IN.flatMap { it.second }
    fun progress(doc: ChecklistDoc): Pair<Int, Int> {
        val customChecked = doc.custom.count { "custom:$it" in doc.checked }
        val builtChecked = ALL_IDS.count { it in doc.checked }
        return (builtChecked + customChecked) to (ALL_IDS.size + doc.custom.size)
    }
    fun toggle(doc: ChecklistDoc, key: String) = doc.copy(checked = if (key in doc.checked) doc.checked - key else doc.checked + key)
}

object ReminderMath {
    fun triggerAt(item: CalendarItem): Long = item.dueAt - item.leadMinutes * 60_000L
    /** A reminder is armed only for undone future items; past ones are never fired late after a reboot. */
    fun shouldSchedule(item: CalendarItem, nowMs: Long) = item.remind && !item.done && triggerAt(item) > nowMs
}
