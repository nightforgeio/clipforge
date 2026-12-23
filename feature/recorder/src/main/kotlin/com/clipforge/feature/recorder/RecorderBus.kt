package com.clipforge.feature.recorder

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

enum class Phase { IDLE, COUNTDOWN, RECORDING, PAUSED, STOPPING }

enum class Warning {
    LOW_STORAGE, THERMAL_WARM, BITRATE_REDUCED, MIC_UNAVAILABLE, INTERNAL_AUDIO_UNAVAILABLE,
    NO_AUDIO_PERMISSION, NO_OVERLAY_PERMISSION, INTERNAL_AUDIO_NOT_SUPPORTED, FRAMES_DROPPED,
    FACE_CAM_UNAVAILABLE, AUDIO_CAPTURE_STOPPED,
}

enum class Failure { LOW_STORAGE, PROJECTION_FAILED, ENCODER_FAILED, WRITE_FAILED, THERMAL_STOP, STORAGE_FULL_STOP, UNKNOWN }

data class RecorderUiState(
    val phase: Phase = Phase.IDLE,
    val countdown: Int = 0,
    val elapsedMs: Long = 0,
    val markers: Int = 0,
    val droppedSamples: Int = 0,
    val replayMode: Boolean = false,
    val replayBufferedSec: Int = 0,
    val replayWindowSec: Int = 0,
    val planLabel: String = "",
    val warnings: Set<Warning> = emptySet(),
    val controlsHidden: Boolean = false,
)

sealed interface RecorderEvent {
    data class Saved(val files: List<File>, val markers: Int) : RecorderEvent
    data class ReplaySaved(val file: File) : RecorderEvent
    data object ReplayNotReady : RecorderEvent
    data class Failed(val failure: Failure, val detail: String? = null) : RecorderEvent
}

/** Process-wide state shared between the service (writer) and the UI / quick tile (readers). */
object RecorderBus {
    private val _state = MutableStateFlow(RecorderUiState())
    val state: StateFlow<RecorderUiState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<RecorderEvent>(extraBufferCapacity = 16, replay = 0)
    val events: SharedFlow<RecorderEvent> = _events.asSharedFlow()

    fun update(transform: (RecorderUiState) -> RecorderUiState) = _state.update(transform)
    fun reset() { _state.value = RecorderUiState() }
    fun emit(event: RecorderEvent) { _events.tryEmit(event) }
    val isBusy: Boolean get() = _state.value.phase != Phase.IDLE
}
