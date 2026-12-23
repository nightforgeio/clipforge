package com.clipforge.core.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameProfileTest {
    @Test fun applyingProfileUpdatesOnlyRecordingFields() {
        val base = RecorderSettings(autoBitrate = true, watermarkEnabled = true, overlayPrivacy = true)
        val p = GameProfile(id = "x", name = "Test", packageName = "com.example.game", resolution = 1080, fps = 60, bitrateKbps = 9000, micEnabled = false, autoStopMinutes = 45)
        val out = GameProfiles.applyTo(p, base)
        assertEquals(1080, out.resolution)
        assertEquals(60, out.fps)
        assertFalse(out.autoBitrate)
        assertEquals(9000, out.bitrateKbps)
        assertFalse(out.micEnabled)
        assertEquals(45, out.autoStopMinutes)
        assertTrue(out.watermarkEnabled)
        assertTrue(out.overlayPrivacy)
    }

    @Test fun profileRoundTripsThroughJsonAndOldSettingsKeepSafeDefaults() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val s = AppSettings()
        val back = json.decodeFromString(AppSettings.serializer(), json.encodeToString(AppSettings.serializer(), s))
        assertEquals(s, back)
        val oldJson = """{"themeMode":"DARK","recorder":{"resolution":720}}"""
        val restored = json.decodeFromString(AppSettings.serializer(), oldJson)
        assertEquals(CaptureMode.SINGLE_APP, restored.recorder.captureMode)
        assertTrue(restored.recorder.overlayPrivacy)
        assertEquals(0, restored.recorder.autoStopMinutes)
        assertTrue(restored.gameProfiles.isNotEmpty())
    }
}
