package com.clipforge.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.nio.file.Files

class StorageCleanerTest {
    @Test fun cleanableFilesNeverTouchReferencedOrRecentFiles() {
        val root = Files.createTempDirectory("cleaner").toFile()
        val drafts = java.io.File(root, "drafts").apply { mkdirs() }
        val exports = java.io.File(root, "exports").apply { mkdirs() }
        val now = 10_000_000_000L
        val old = now - 7 * 3_600_000L
        val referenced = java.io.File(drafts, "voice_keep.m4a").apply { writeText("keep"); setLastModified(old) }
        val oldUnref = java.io.File(drafts, "freeze_old.png").apply { writeText("x".repeat(100)); setLastModified(old) }
        java.io.File(drafts, "titlecard_new.png").apply { writeText("new"); setLastModified(now - 1000) }
        val oldTmp = java.io.File(exports, "broken.mp4.tmp").apply { writeText("tmp"); setLastModified(old) }

        val list = StorageCleaner.cleanableFiles(drafts, exports, listOf("file://" + referenced.absolutePath), nowMs = now)
        assertEquals(setOf(oldUnref.name, oldTmp.name), list.map { it.name }.toSet())
        val (count, bytes) = StorageCleaner.clean(list)
        assertEquals(2, count); assertEquals(100 + 3L, bytes)
        assertTrue(referenced.exists() && referenced.length() == 4L)
        root.deleteRecursively()
    }

    private fun assertTrue(cond: Boolean) = org.junit.Assert.assertTrue(cond)
}
