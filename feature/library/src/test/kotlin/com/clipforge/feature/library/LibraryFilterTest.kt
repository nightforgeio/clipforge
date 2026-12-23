package com.clipforge.feature.library

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LibraryFilterTest {
    private val dir = Files.createTempDirectory("lib").toFile()
    private fun item(name: String, kind: LibraryKind, mtime: Long): LibraryItem {
        val f = File(dir, name).apply { writeText("x"); setLastModified(mtime) }
        return LibraryItem(f, kind)
    }

    private val a = item("Gameplay_01.mp4", LibraryKind.RECORDING, 1_000_000)
    private val b = item("Intro final.mp4", LibraryKind.EXPORT, 3_000_000)
    private val c = item("thumb_game.png", LibraryKind.DESIGN, 2_000_000)
    private val all = listOf(a, b, c)

    @Test fun newestFirst() = assertEquals(listOf(b, c, a), filterItems(all, "", LibraryFilter.ALL))
    @Test fun searchIsCaseInsensitive() = assertEquals(listOf(c, a), filterItems(all, "GAME", LibraryFilter.ALL))
    @Test fun kindFilter() = assertEquals(listOf(b), filterItems(all, "", LibraryFilter.EXPORTS))
    @Test fun combined() = assertEquals(emptyList<LibraryItem>(), filterItems(all, "intro", LibraryFilter.RECORDINGS))
    @Test fun videoDetection() { assertEquals(true, a.isVideo); assertEquals(false, c.isVideo) }
}
