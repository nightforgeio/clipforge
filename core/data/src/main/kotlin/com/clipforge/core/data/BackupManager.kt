package com.clipforge.core.data

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Backs up the app's data directory (projects, notes, designs, calendar, settings) to a single zip.
 * Video/audio media files are NOT included - only the project definitions that reference them.
 */
object BackupManager {
    private const val MARKER = "clipforge-backup.marker"

    fun export(dataDir: File, out: OutputStream): Int {
        var count = 0
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(MARKER))
            zip.write("ClipForge backup v1".toByteArray())
            zip.closeEntry()
            dataDir.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") && !it.name.endsWith(".corrupt") }.forEach { f ->
                val rel = f.relativeTo(dataDir).invariantSeparatorsPath
                zip.putNextEntry(ZipEntry(rel))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
                count++
            }
        }
        return count
    }

    /** Extracts into a temp directory first, then swaps it in, so a bad archive never destroys existing data. */
    fun restore(input: InputStream, dataDir: File): Int {
        val parent = dataDir.absoluteFile.parentFile ?: throw BackupException("Invalid data directory")
        val tmp = File(parent, dataDir.name + ".restore_tmp").apply { deleteRecursively(); mkdirs() }
        val tmpRoot = tmp.canonicalFile
        var count = 0
        var sawMarker = false
        try {
            ZipInputStream(input.buffered()).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    if (e.name == MARKER) {
                        sawMarker = true
                    } else if (!e.isDirectory) {
                        val target = File(tmp, e.name).canonicalFile
                        if (!target.path.startsWith(tmpRoot.path + File.separator)) throw BackupException("Unsafe path in backup: ${e.name}")
                        target.parentFile?.mkdirs()
                        target.outputStream().use { zip.copyTo(it) }
                        count++
                    }
                    e = zip.nextEntry
                }
            }
            if (!sawMarker) throw BackupException("This file is not a ClipForge backup")
            val old = File(parent, dataDir.name + ".old").apply { deleteRecursively() }
            if (dataDir.exists() && !dataDir.renameTo(old)) throw BackupException("Could not replace existing data")
            if (!tmp.renameTo(dataDir)) {
                old.renameTo(dataDir)
                throw BackupException("Could not apply backup")
            }
            old.deleteRecursively()
            return count
        } catch (e: BackupException) {
            tmp.deleteRecursively(); throw e
        } catch (e: Exception) {
            tmp.deleteRecursively(); throw BackupException("Backup file is damaged or unreadable", e)
        }
    }
}
