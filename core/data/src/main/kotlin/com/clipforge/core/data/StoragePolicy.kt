package com.clipforge.core.data

import android.os.StatFs
import java.io.File

enum class StorageLevel { OK, LOW, CRITICAL }

object StoragePolicy {
    const val CRITICAL_BYTES = 100L * 1024 * 1024
    const val MIN_TO_START_BYTES = 200L * 1024 * 1024

    fun level(freeBytes: Long, warnMb: Int): StorageLevel = when {
        freeBytes < CRITICAL_BYTES -> StorageLevel.CRITICAL
        freeBytes < warnMb.toLong() * 1024 * 1024 -> StorageLevel.LOW
        else -> StorageLevel.OK
    }

    fun canStart(freeBytes: Long) = freeBytes >= MIN_TO_START_BYTES

    /** Rough recording time left at the given video+audio bitrate. */
    fun minutesRemaining(freeBytes: Long, bitrateKbps: Int): Long {
        val bytesPerSecond = (bitrateKbps + 128) * 1000L / 8
        return if (bytesPerSecond <= 0) 0 else freeBytes / bytesPerSecond / 60
    }

    fun freeBytes(dir: File): Long = try {
        StatFs(dir.absolutePath).availableBytes
    } catch (e: Exception) {
        Long.MAX_VALUE
    }
}
