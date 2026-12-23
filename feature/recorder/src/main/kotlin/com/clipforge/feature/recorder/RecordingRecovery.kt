package com.clipforge.feature.recorder

import android.media.MediaMetadataRetriever
import java.io.File

data class RecoveryReport(val kept: Int, val removedDamaged: Int)

/**
 * Finds recordings that were still open when the app/phone died (a `.recording` journal exists).
 * Playable files are kept; unplayable ones are removed because an MP4 without its index cannot be repaired here.
 */
object RecordingRecovery {
    fun scan(dir: File): RecoveryReport {
        if (RecorderBus.isBusy) return RecoveryReport(0, 0)
        var kept = 0
        var removed = 0
        dir.listFiles { f -> f.name.endsWith(".mp4.recording") }?.forEach { journal ->
            val mp4 = File(dir, journal.name.removeSuffix(".recording"))
            if (isPlayable(mp4)) kept++ else {
                mp4.delete(); File(mp4.path + ".markers.json").delete(); removed++
            }
            journal.delete()
        }
        return RecoveryReport(kept, removed)
    }

    private fun isPlayable(f: File): Boolean {
        if (!f.isFile || f.length() == 0L) return false
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(f.absolutePath)
            (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) > 0
        } catch (e: Exception) { false } finally { runCatching { r.release() } }
    }
}
