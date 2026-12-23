package com.clipforge.core.data

import java.util.Locale

fun formatDuration(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}

fun formatBytes(bytes: Long): String {
    val kb = 1024.0
    return when {
        bytes < kb -> "$bytes B"
        bytes < kb * kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
        bytes < kb * kb * kb -> String.format(Locale.US, "%.1f MB", bytes / kb / kb)
        else -> String.format(Locale.US, "%.2f GB", bytes / kb / kb / kb)
    }
}
