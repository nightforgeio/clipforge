package com.clipforge.core.data

import kotlinx.serialization.Serializable

enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
enum class CaptureMode { SINGLE_APP, FULL_SCREEN }

@Serializable
data class RecorderSettings(
    /** 0 = automatic (device preset), otherwise 480/720/1080/1440 (short side in px). */
    val resolution: Int = 0,
    /** 0 = automatic, otherwise 30 or 60. */
    val fps: Int = 0,
    val autoBitrate: Boolean = true,
    val bitrateKbps: Int = 8000,
    val micEnabled: Boolean = true,
    val internalAudioEnabled: Boolean = false,
    val micVolumePct: Int = 100,
    val internalVolumePct: Int = 100,
    val countdownSec: Int = 3,
    /** Instant-replay buffer length in seconds (0 = off, 30 or 60). */
    val replaySec: Int = 0,
    /** Start a new file every N minutes (0 = never). */
    val autoSplitMinutes: Int = 0,
    val floatingButton: Boolean = true,
    val watermarkEnabled: Boolean = false,
    val watermarkText: String = "",
    val thermalProtection: Boolean = true,
    val lowStorageWarnMb: Int = 500,
    /** Android 14+ single-app chooser by default; older devices fall back to full screen. */
    val captureMode: CaptureMode = CaptureMode.SINGLE_APP,
    /** Excludes the floating control bubble from non-secure screen capture displays. */
    val overlayPrivacy: Boolean = true,
    /** Seconds of no interaction before the floating bubble fades to low opacity (0 = never). */
    val autoFadeSec: Int = 5,
    val facecamEnabled: Boolean = false,
    val facecamSize: Int = 1,
    val facecamFront: Boolean = true,
    val noiseReduction: Boolean = true,
    /** Stops automatically after N recorded (non-paused) minutes; 0 = never. */
    val autoStopMinutes: Int = 0,
)

@Serializable
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** "system", "en" or "hi". */
    val language: String = "system",
    val onboardingDone: Boolean = false,
    val recorder: RecorderSettings = RecorderSettings(),
    val gameProfiles: List<GameProfile> = GameProfiles.defaults(),
    val activeGameProfileId: String? = null,
    val lastSeenChangelog: String = "",
)
