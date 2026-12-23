package com.clipforge.core.data

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

sealed interface GalleryResult {
    data class Success(val location: String) : GalleryResult
    /** Android 9 and older need the legacy storage permission to write to public folders. */
    data object NeedsLegacyPermission : GalleryResult
    data class Failure(val message: String) : GalleryResult
}

/** Copies a private file into the public gallery (Movies/ClipForge or Pictures/ClipForge). */
object GalleryExporter {
    /** True on API 26–28 when the legacy write permission still has to be requested for public folders. */
    fun needsLegacyPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED

    fun mimeFor(file: File): String = when (file.extension.lowercase()) {
        "mp4" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "3gp" -> "video/3gpp"
        "gif" -> "image/gif"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "aac" -> "audio/aac"
        "ogg" -> "audio/ogg"
        "srt" -> "application/x-subrip"
        else -> "application/octet-stream"
    }

    suspend fun copy(context: Context, source: File, displayName: String = source.name): GalleryResult = withContext(Dispatchers.IO) {
        if (!source.isFile) return@withContext GalleryResult.Failure("File no longer exists")
        val mime = mimeFor(source)
        val isVideo = mime.startsWith("video/")
        val isImage = mime.startsWith("image/")
        val isAudio = mime.startsWith("audio/")
        val folder = if (isVideo) Environment.DIRECTORY_MOVIES else if (isImage) Environment.DIRECTORY_PICTURES else if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_DOWNLOADS
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val collection = when {
                    isVideo -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    isImage -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    isAudio -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/ClipForge")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri: Uri = resolver.insert(collection, values) ?: return@withContext GalleryResult.Failure("Gallery refused the file")
                try {
                    resolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } }
                        ?: throw java.io.IOException("Cannot open gallery output")
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }
                GalleryResult.Success("$folder/ClipForge/$displayName")
            } else {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                    return@withContext GalleryResult.NeedsLegacyPermission
                }
                val dir = File(Environment.getExternalStoragePublicDirectory(folder), "ClipForge").apply { mkdirs() }
                val dest = File(dir, displayName)
                source.copyTo(dest, overwrite = true)
                MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mime), null)
                GalleryResult.Success(dest.absolutePath)
            }
        } catch (e: Exception) {
            GalleryResult.Failure(e.message ?: "Could not save to gallery")
        }
    }
}
