package com.clipforge.feature.editor

import java.io.File
import java.net.URLDecoder

data class StorageBreakdown(
    val recordingsBytes: Long = 0L,
    val exportsBytes: Long = 0L,
    val designsBytes: Long = 0L,
    val draftsBytes: Long = 0L,
    val freeBytes: Long = 0L,
    val cleanableFiles: List<File> = emptyList(),
    val cleanableBytes: Long = 0L,
)

object StorageCleaner {
    private val generatedPrefixes = listOf("titlecard_", "freeze_", "voice_", "cap_")

    fun dirBytes(dir: File): Long = runCatching { dir.listFiles()?.sumOf { if (it.isDirectory) dirBytes(it) else it.length() } ?: 0L }.getOrDefault(0L)

    fun cleanableFiles(draftDir: File, exportsDir: File, referencedUris: Collection<String>, nowMs: Long = System.currentTimeMillis(), minAgeMs: Long = 6 * 3_600_000L): List<File> {
        val protectedPaths = referencedUris.mapNotNull { toPath(it) }.map { runCatching { File(it).canonicalPath }.getOrDefault(it) }.toSet()
        val drafts = draftDir.listFiles().orEmpty().filter { f ->
            val canon = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
            f.isFile && canon !in protectedPaths && nowMs - f.lastModified() >= minAgeMs &&
                (generatedPrefixes.any { f.name.startsWith(it) } || f.name.endsWith(".pcm") || f.extension.lowercase() in setOf("png", "jpg", "m4a", "wav"))
        }
        val staleTmp = exportsDir.listFiles().orEmpty().filter {
            it.isFile && (it.name.endsWith(".tmp") || it.name.contains(".tmp.")) && nowMs - it.lastModified() >= minAgeMs
        }
        return (drafts + staleTmp).sortedBy { it.name }
    }

    fun clean(files: List<File>): Pair<Int, Long> {
        var count = 0; var bytes = 0L
        for (f in files) {
            val size = f.length()
            if (f.isFile && f.delete()) { count++; bytes += size }
        }
        return count to bytes
    }

    /** True if [file] is currently referenced by any project (fresh reference set). */
    fun isProtected(file: File, referencedUris: Collection<String>): Boolean {
        val canon = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        return referencedUris.mapNotNull { toPath(it) }.any {
            runCatching { File(it).canonicalPath }.getOrDefault(it) == canon
        }
    }

    private fun toPath(uriOrPath: String): String? {
        if (uriOrPath.isBlank()) return null
        val raw = when {
            uriOrPath.startsWith("file://") -> uriOrPath.removePrefix("file://")
            uriOrPath.startsWith("content://") -> return null
            else -> uriOrPath
        }
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
    }
}
