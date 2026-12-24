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

    /** Upper bounds on archive contents so a malicious/corrupt zip cannot exhaust storage. */
    data class Limits(
        val maxEntries: Int = 5_000,
        val maxEntryBytes: Long = 16L * 1024 * 1024,
        val maxTotalBytes: Long = 128L * 1024 * 1024,
    )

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
    fun restore(input: InputStream, dataDir: File, limits: Limits = Limits()): Int {
        val parent = dataDir.absoluteFile.parentFile ?: throw BackupException("Invalid data directory")
        val tmp = File(parent, dataDir.name + ".restore_tmp").apply { deleteRecursively(); mkdirs() }
        val tmpRoot = tmp.canonicalFile
        val rootPrefix = tmpRoot.path + File.separator
        var count = 0
        var entries = 0
        var totalBytes = 0L
        var sawMarker = false
        try {
            ZipInputStream(input.buffered()).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    entries++
                    if (entries > limits.maxEntries) throw BackupException("Backup contains too many files")
                    if (sawMarker && e.name == MARKER) throw BackupException("Duplicate backup marker")
                    if (e.name == MARKER) {
                        if (entries != 1) throw BackupException("Malformed backup: marker must be first")
                        sawMarker = true
                    } else {
                        if (e.name.isBlank() || e.name.startsWith("/") || e.name.contains('\u0000')) {
                            throw BackupException("Unsafe path in backup: ${e.name}")
                        }
                        val target = File(tmp, e.name).canonicalFile
                        if (!target.path.startsWith(rootPrefix)) throw BackupException("Unsafe path in backup: ${e.name}")
                        if (!e.isDirectory) {
                            if (e.size > limits.maxEntryBytes) throw BackupException("Backup entry is too large: ${e.name}")
                            target.parentFile?.mkdirs()
                            var written = 0L
                            target.outputStream().buffered().use { out ->
                                val buffer = ByteArray(16 * 1024)
                                while (true) {
                                    val n = zip.read(buffer)
                                    if (n < 0) break
                                    written += n
                                    totalBytes += n
                                    if (written > limits.maxEntryBytes || totalBytes > limits.maxTotalBytes) {
                                        throw BackupException("Backup contents exceed the size limit")
                                    }
                                    out.write(buffer, 0, n)
                                }
                            }
                            count++
                        }
                    }
                    e = zip.nextEntry
                }
            }
            if (!sawMarker) throw BackupException("This file is not a ClipForge backup")
            val old = File(parent, dataDir.name + ".old").apply { deleteRecursively() }
            val hadExisting = dataDir.exists()
            if (hadExisting && !dataDir.renameTo(old)) throw BackupException("Could not replace existing data")
            if (!tmp.renameTo(dataDir)) {
                if (hadExisting) old.renameTo(dataDir)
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
