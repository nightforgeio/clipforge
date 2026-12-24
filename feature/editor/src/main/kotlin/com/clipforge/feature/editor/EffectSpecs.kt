package com.clipforge.feature.editor

import kotlinx.serialization.Serializable

@Serializable
data class CensorSpec(
    val enabled: Boolean = false,
    val x: Float = 0.1f,
    val y: Float = 0.12f,
    val width: Float = 0.3f,
    val height: Float = 0.22f,
    val strength: Float = 0.55f,
    /** 0 = Gaussian-style blur, 1 = mosaic/pixelate, 2 = solid cover bar. */
    val mode: Int = 1,
    val startMs: Long = 0L,
    val endMs: Long = Long.MAX_VALUE,
)

@Serializable
data class GreenScreenSpec(
    val enabled: Boolean = false,
    val keyColor: Int = 0xFF00FF00.toInt(),
    /** Chroma similarity threshold (0.2..0.9). */
    val similarity: Float = 0.45f,
    val smoothness: Float = 0.1f,
    val backgroundColor: Int = 0xFF1B1B26.toInt(),
    val backgroundImageUri: String? = null,
)
