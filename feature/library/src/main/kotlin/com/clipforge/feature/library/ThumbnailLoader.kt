package com.clipforge.feature.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class ThumbInfo(val bitmap: Bitmap?, val durationMs: Long)

/** Decodes small previews off the main thread and caches by byte size (bounded to 6 MiB). */
object ThumbnailLoader {
    private const val MAX_CACHE_BYTES = 6 * 1024 * 1024
    private val cache = object : LruCache<String, ThumbInfo>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ThumbInfo): Int = value.bitmap?.byteCount ?: 0
    }

    fun trimMemory() { cache.evictAll() }

    suspend fun load(file: File, targetPx: Int = 240): ThumbInfo = withContext(Dispatchers.IO) {
        val key = "${file.absolutePath}:${file.lastModified()}:$targetPx"
        cache.get(key)?.let { return@withContext it }
        val info = try {
            if (file.extension.lowercase() in LibraryItem.VIDEO_EXT) loadVideo(file, targetPx)
            else if (file.extension.lowercase() in LibraryItem.IMAGE_EXT) loadImage(file, targetPx)
            else ThumbInfo(null, 0L)
        } catch (e: Exception) {
            ThumbInfo(null, 0)
        }
        if (info.bitmap != null) cache.put(key, info)
        info
    }

    private fun loadVideo(file: File, targetPx: Int): ThumbInfo {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.absolutePath)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val frame = r.getFrameAtTime(minOf(500_000L, dur * 1000 / 2), MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            var scaled: Bitmap? = null
            frame?.let {
                val s = targetPx.toFloat() / maxOf(it.width, it.height)
                scaled = if (s < 1f) Bitmap.createScaledBitmap(it, (it.width * s).toInt().coerceAtLeast(1), (it.height * s).toInt().coerceAtLeast(1), true) else it
                if (scaled !== it) it.recycle()
            }
            return ThumbInfo(scaled, dur)
        } finally {
            runCatching { r.release() }
        }
    }

    private fun loadImage(file: File, targetPx: Int): ThumbInfo {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetPx && bounds.outHeight / (sample * 2) >= targetPx) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        return ThumbInfo(bmp, 0)
    }
}
