package com.clipforge.core.data

import kotlinx.serialization.Serializable

@Serializable
data class GameProfile(
    val id: String,
    val name: String,
    /** Optional Android package name; if set, the profile screen can launch the game. */
    val packageName: String = "",
    val resolution: Int = 720,
    val fps: Int = 60,
    val bitrateKbps: Int = 0,
    val micEnabled: Boolean = true,
    val internalAudioEnabled: Boolean = true,
    val countdownSec: Int = 3,
    val autoSplitMinutes: Int = 0,
    val autoStopMinutes: Int = 0,
)

object GameProfiles {
    fun defaults(): List<GameProfile> = listOf(
        GameProfile(id = "esports", name = "Esports · 720p60", resolution = 720, fps = 60, bitrateKbps = 10_000, autoStopMinutes = 0),
        GameProfile(id = "balanced", name = "Balanced · 1080p30", resolution = 1080, fps = 30, bitrateKbps = 0, autoSplitMinutes = 10),
        GameProfile(id = "marathon", name = "Cool long session", resolution = 720, fps = 30, bitrateKbps = 6_000, autoSplitMinutes = 15, autoStopMinutes = 60),
    )

    fun applyTo(profile: GameProfile, current: RecorderSettings): RecorderSettings = current.copy(
        resolution = profile.resolution.coerceIn(0, 2160),
        fps = profile.fps.takeIf { it in listOf(0, 30, 60) } ?: 30,
        autoBitrate = profile.bitrateKbps <= 0,
        bitrateKbps = if (profile.bitrateKbps > 0) profile.bitrateKbps.coerceIn(500, 60_000) else current.bitrateKbps,
        micEnabled = profile.micEnabled,
        internalAudioEnabled = profile.internalAudioEnabled,
        countdownSec = profile.countdownSec.coerceIn(0, 60),
        autoSplitMinutes = profile.autoSplitMinutes.coerceIn(0, 120),
        autoStopMinutes = profile.autoStopMinutes.coerceIn(0, 600),
    )
}
