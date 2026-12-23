package com.clipforge.feature.editor

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.clipforge.core.data.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object EditorRepository {
    private val store by lazy { AppGraph.store("projects", Project.serializer()) }

    fun list(): List<Project> = AppGraph.withDataReadLock { store.readAll().sortedByDescending { it.updatedAt } }
    fun load(id: String): Project? = AppGraph.withDataReadLock { store.read(id) }

    /**
     * Saves only while the repository is still at [expectedRevision]; returns false if a backup restore
     * happened since the caller loaded its copy, so stale in-memory projects cannot overwrite restored data.
     */
    fun save(p: Project, expectedRevision: Long = AppGraph.dataRevision.value): Boolean =
        AppGraph.withDataWrite(expectedRevision) {
            store.write(p.id, p.copy(updatedAt = System.currentTimeMillis()))
            true
        } ?: false

    fun delete(id: String, expectedRevision: Long = AppGraph.dataRevision.value): Boolean =
        AppGraph.withDataWrite(expectedRevision) { store.delete(id) } ?: false

    /** Reads duration and size of a video; null when the file is not a readable video. */
    fun probeVideo(context: Context, uri: Uri): Clip? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            if (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes" || dur <= 0) return null
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            Clip(uri = uri.toString(), sourceDurationMs = dur, width = w, height = h)
        } catch (e: Exception) { null } finally { runCatching { r.release() } }
    }

    fun probeAudio(context: Context, uri: Uri): Pair<Long, String>? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            val title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Audio"
            dur to title
        } catch (e: Exception) { null } finally { runCatching { r.release() } }
    }

    fun keepAccess(context: Context, uri: Uri) {
        try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
    }

    fun isAvailable(context: Context, uriString: String): Boolean {
        val uri = Uri.parse(uriString)
        return try {
            if (uri.scheme == "file") File(uri.path.orEmpty()).isFile
            else context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (e: Exception) { false }
    }

    /** Highlight markers saved next to a recording (milliseconds from the start of that file). */
    fun markersFor(uriString: String): List<Long> {
        val uri = Uri.parse(uriString)
        if (uri.scheme != "file") return emptyList()
        val f = File(uri.path.orEmpty() + ".markers.json")
        if (!f.isFile) return emptyList()
        return runCatching {
            Regex("""\d+""").findAll(f.readText().substringAfter('[').substringBefore(']')).map { it.value.toLong() }.toList()
        }.getOrDefault(emptyList())
    }

    suspend fun createFromUris(
        context: Context,
        uris: List<Uri>,
        name: String,
        expectedRevision: Long = AppGraph.dataRevision.value,
    ): Project? = withContext(Dispatchers.IO) {
        val clips = uris.mapNotNull { u -> keepAccess(context, u); probeVideo(context, u) }
        if (clips.isEmpty()) return@withContext null
        var offset = 0L
        val markers = clips.flatMap { c ->
            markersFor(c.uri).filter { it < c.sourceDurationMs }.map { it + offset }.also { offset += c.durationMs }
        }
        val project = Project(name = name, clips = clips, markersMs = markers)
        if (save(project, expectedRevision)) project else null
    }
}
