package com.clipforge.feature.creator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreatorLogicTest {
    private val d = Design(name = "t", kind = DesignKind.THUMBNAIL)

    @Test fun layerOrderingOps() {
        val a = Layer(id = "a", type = LayerType.RECT); val b = Layer(id = "b", type = LayerType.RECT); val c = Layer(id = "c", type = LayerType.RECT)
        var x = d.copy(layers = listOf(a, b, c))
        x = DesignOps.toFront(x, "a"); assertEquals(listOf("b", "c", "a"), x.layers.map { it.id })
        x = DesignOps.toBack(x, "a"); assertEquals(listOf("a", "b", "c"), x.layers.map { it.id })
        x = DesignOps.remove(x, "b"); assertEquals(listOf("a", "c"), x.layers.map { it.id })
        x = DesignOps.duplicate(x, "a"); assertEquals(3, x.layers.size)
        assertEquals(0.8f, DesignOps.update(x, "a") { it.copy(alpha = 0.8f) }.layers.first { it.id == "a" }.alpha)
    }

    @Test fun hitTestPicksTopmostAndRespectsBounds() {
        val back = Layer(id = "back", type = LayerType.RECT, w = 1f, h = 1f)
        val front = Layer(id = "front", type = LayerType.RECT, cx = 0.3f, cy = 0.3f, w = 0.2f, h = 0.2f)
        val x = d.copy(layers = listOf(back, front))
        assertEquals("front", DesignOps.topmostAt(x, 0.3f, 0.3f)?.id)
        assertEquals("back", DesignOps.topmostAt(x, 0.9f, 0.9f)?.id)
        assertNull(DesignOps.topmostAt(d, 0.5f, 0.5f))
    }

    @Test fun hitTestRespectsRotation() {
        val bar = Layer(id = "bar", type = LayerType.RECT, w = 0.6f, h = 0.02f, rotation = 90f)
        val x = d.copy(layers = listOf(bar))
        // rotated 90 degrees, the bar is vertical: a point above the centre hits, a point to the side does not
        assertTrue(DesignOps.hit(bar, x, 0.5f, 0.2f))
        assertFalse(DesignOps.hit(bar, x, 0.75f, 0.5f))
    }

    @Test fun everyTemplateBuildsAValidDesign() {
        DesignKind.entries.forEach { kind ->
            val ids = DesignTemplates.forKind(kind)
            assertTrue(ids.isNotEmpty())
            ids.forEach { id ->
                val design = DesignTemplates.build(id, "n", "TITLE", "sub")
                assertEquals(kind, design.kind)
                assertTrue(design.layers.isNotEmpty())
                assertTrue(design.layers.all { it.cx in 0f..1f && it.cy in 0f..1f })
            }
        }
    }

    @Test fun bannerSafeAreaMatchesYouTubeSpec() {
        val z = SafeAreas.bannerAllDevices()
        assertEquals(1546f, (z.right - z.left) * 2560f, 0.5f)
        assertEquals(423f, (z.bottom - z.top) * 1440f, 0.5f)
        assertEquals(0.5f, (z.left + z.right) / 2f, 0.001f)
        assertTrue(SafeAreas.forDesign(DesignKind.SHORTS_COVER).isNotEmpty())
    }

    @Test fun templateFillKeepsUnknownMarkers() {
        assertEquals("How to cook rice in {number} minutes", TemplateEngine.fill("How to {topic} in {number} minutes", mapOf("topic" to "cook rice")))
        assertEquals("5 tips", TemplateEngine.fill("{n} tips", mapOf("n" to "5")))
        assertEquals("{x}", TemplateEngine.fill("{x}", mapOf("x" to " ")))
    }

    @Test fun hashtagsAreCleanDedupedAndLimited() {
        val tags = TemplateEngine.hashtags("Gaming Setup Tour", "setup, Best PC!, gaming", max = 15)
        assertTrue("#gamingsetuptour" in tags); assertTrue("#gaming" in tags); assertTrue("#setup" in tags); assertTrue("#bestpc" in tags)
        assertEquals(tags.size, tags.toSet().size)
        assertTrue(tags.all { it.startsWith("#") && !it.contains(' ') && !it.contains('!') })
        assertEquals(3, TemplateEngine.hashtags("alpha beta gamma delta", "", max = 3).size)
        assertTrue(TemplateEngine.hashtags("", "").isEmpty())
    }

    @Test fun hashtagsSupportHindi() {
        val tags = TemplateEngine.hashtags("क्रिकेट हाइलाइट्स", "")
        assertTrue(tags.any { it.startsWith("#क्रिकेट") })
    }

    @Test fun checklistProgress() {
        var doc = ChecklistDoc(name = "v", custom = listOf("Ask sponsor"))
        assertEquals(0 to Checklists.ALL_IDS.size + 1, Checklists.progress(doc))
        doc = Checklists.toggle(doc, "title"); doc = Checklists.toggle(doc, "custom:Ask sponsor")
        assertEquals(2 to Checklists.ALL_IDS.size + 1, Checklists.progress(doc))
        doc = Checklists.toggle(doc, "title")
        assertEquals(1, Checklists.progress(doc).first)
        assertEquals(Checklists.ALL_IDS.size, Checklists.ALL_IDS.toSet().size)
    }

    @Test fun reminderMath() {
        val item = CalendarItem(title = "Upload", dueAt = 10_000_000, leadMinutes = 60)
        assertEquals(10_000_000 - 3_600_000, ReminderMath.triggerAt(item))
        assertTrue(ReminderMath.shouldSchedule(item, 1_000))
        assertFalse(ReminderMath.shouldSchedule(item, 9_000_000)) // trigger time already passed
        assertFalse(ReminderMath.shouldSchedule(item.copy(done = true), 1_000))
        assertFalse(ReminderMath.shouldSchedule(item.copy(remind = false), 1_000))
        assertNotNull(item.id)
    }

    @Test fun studioSeedParsesKnownToolAndPreservesSource() {
        assertEquals("" to "", parseStudioSeed(null))
        assertEquals("" to "", parseStudioSeed(""))
        assertEquals("" to "", parseStudioSeed("STUDIO"))
        assertEquals("STORAGE" to "", parseStudioSeed("STORAGE"))
        assertEquals("COMPRESS" to "content://media/1", parseStudioSeed("COMPRESS|content://media/1"))
        assertEquals("GIF" to "file:///a|b.mp4", parseStudioSeed("GIF|file:///a|b.mp4"))
        assertEquals("" to "uri", parseStudioSeed("UNKNOWN|uri"))
    }
}
