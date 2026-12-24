package com.clipforge.feature.recorder

import android.media.MediaMetadataRetriever
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class RecoveryReport(val kept: Int, val removedDamaged: Int)

/**
 * Finds recordings that were still open when the app/phone died (a `.recording` journal exists).
 * Playable files are kept; unplayable ones are removed because an MP4 without its index cannot be repaired here.
 */
object RecordingRecovery {
    private val lock = ReentrantLock()
    private val _report = MutableStateFlow<RecoveryReport?>(null)
    val report: StateFlow<RecoveryReport?> = _report.asStateFlow()

    /** Serializes scanning against engine startup so a live recording's journal is never treated as stale. */
    fun <T> duringSession(block: () -> T): T = lock.withLock(block)

    fun dismiss() { _report.value = null }

    fun scan(dir: File): RecoveryReport = lock.withLock {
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
        val result = RecoveryReport(kept, removed)
        if (result.kept + result.removedDamaged > 0) _report.value = result
        result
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
