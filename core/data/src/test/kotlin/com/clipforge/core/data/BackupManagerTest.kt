package com.clipforge.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupManagerTest {
    private fun tmp() = Files.createTempDirectory("bk").toFile()

    @Test fun exportThenRestoreRoundTrip() {
        val root = tmp()
        val src = File(root, "data").apply { mkdirs() }
        File(src, "projects").mkdirs()
        File(src, "projects/p1.json").writeText("""{"id":"p1"}""")
        File(src, "notes.json").writeText("[]")
        File(src, "skip.json.tmp").writeText("partial")
        val bos = ByteArrayOutputStream()
        assertEquals(2, BackupManager.export(src, bos))

        val dst = File(root, "restored").apply { mkdirs(); File(this, "old.json").writeText("old") }
        assertEquals(2, BackupManager.restore(ByteArrayInputStream(bos.toByteArray()), dst))
        assertEquals("""{"id":"p1"}""", File(dst, "projects/p1.json").readText())
        assertFalse(File(dst, "old.json").exists())
        root.deleteRecursively()
    }

    @Test fun zipSlipIsRejectedAndExistingDataKept() {
        val root = tmp()
        val dst = File(root, "data").apply { mkdirs(); File(this, "keep.json").writeText("keep") }
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("clipforge-backup.marker")); z.write(1); z.closeEntry()
            z.putNextEntry(ZipEntry("../evil.txt")); z.write(1); z.closeEntry()
        }
        try {
            BackupManager.restore(ByteArrayInputStream(bos.toByteArray()), dst)
            fail("expected BackupException")
        } catch (e: BackupException) {
            assertTrue(e.message!!.contains("Unsafe"))
        }
        assertEquals("keep", File(dst, "keep.json").readText())
        assertFalse(File(root, "evil.txt").exists())
        root.deleteRecursively()
    }

    @Test fun nonBackupZipIsRejected() {
        val root = tmp()
        val dst = File(root, "data").apply { mkdirs() }
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> z.putNextEntry(ZipEntry("a.txt")); z.write(1); z.closeEntry() }
        try {
            BackupManager.restore(ByteArrayInputStream(bos.toByteArray()), dst)
            fail()
        } catch (e: BackupException) { /* expected */ }
        try {
            BackupManager.restore(ByteArrayInputStream(byteArrayOf(1, 2, 3)), dst)
            fail()
        } catch (e: BackupException) { /* expected */ }
        root.deleteRecursively()
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("clipforge-backup.marker")); z.write("ok".toByteArray()); z.closeEntry()
            entries.forEach { (name, bytes) -> z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
        }
        return bos.toByteArray()
    }

    @Test fun oversizedEntryIsRejectedAndExistingDataKept() {
        val root = tmp()
        val parent = File(root, "work").apply { mkdirs() }
        val dst = File(parent, "data").apply { mkdirs(); File(this, "keep.json").writeText("keep") }
        try {
            BackupManager.restore(ByteArrayInputStream(zipOf("big.json" to ByteArray(64))), dst, BackupManager.Limits(maxEntryBytes = 32))
            fail("expected BackupException")
        } catch (e: BackupException) {
            // ZipInputStream does not always expose entry sizes up front, so the streamed size guard may fire instead.
            assertTrue(e.message!!.let { it.contains("large") || it.contains("size limit") })
        }
        assertEquals("keep", File(dst, "keep.json").readText())
        assertFalse(File(parent, "data.restore_tmp").exists())
        assertFalse(File(parent, "data.old").exists())
        root.deleteRecursively()
    }

    @Test fun maxEntriesLimitRejectsArchiveWithoutTouchingData() {
        val root = tmp()
        val dst = File(root, "data").apply { mkdirs(); File(this, "keep.json").writeText("keep") }
        try {
            BackupManager.restore(ByteArrayInputStream(zipOf("a.json" to "a".toByteArray(), "b.json" to "b".toByteArray())), dst, BackupManager.Limits(maxEntries = 2))
            fail("expected BackupException")
        } catch (e: BackupException) { assertTrue(e.message!!.contains("many")) }
        assertEquals("keep", File(dst, "keep.json").readText())
        assertFalse(File(root, "data.restore_tmp").exists())
        root.deleteRecursively()
    }
}
