package com.clipforge.feature.library

import java.io.File

enum class LibraryKind { RECORDING, EXPORT, DESIGN }
enum class LibraryFilter { ALL, RECORDINGS, EXPORTS, DESIGNS }

data class LibraryItem(val file: File, val kind: LibraryKind) {
    val name: String get() = file.name
    val sizeBytes: Long get() = file.length()
    val modified: Long get() = file.lastModified()
    val isVideo: Boolean get() = file.extension.lowercase() in VIDEO_EXT
    val isAudio: Boolean get() = file.extension.lowercase() in AUDIO_EXT
    companion object {
        val VIDEO_EXT = setOf("mp4", "mkv", "webm", "3gp")
        val IMAGE_EXT = setOf("png", "jpg", "jpeg", "gif", "webp")
        val AUDIO_EXT = setOf("m4a", "mp3", "wav", "aac", "ogg")
        val ALL_EXT = VIDEO_EXT + IMAGE_EXT + AUDIO_EXT + setOf("srt")
    }
}

/** Case-insensitive name search + kind filter; newest first. Pure function so it is unit-tested. */
fun filterItems(items: List<LibraryItem>, query: String, filter: LibraryFilter): List<LibraryItem> {
    val q = query.trim().lowercase()
    return items
        .filter {
            when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.RECORDINGS -> it.kind == LibraryKind.RECORDING
                LibraryFilter.EXPORTS -> it.kind == LibraryKind.EXPORT
                LibraryFilter.DESIGNS -> it.kind == LibraryKind.DESIGN
            }
        }
        .filter { q.isEmpty() || it.name.lowercase().contains(q) }
        .sortedByDescending { it.modified }
}
