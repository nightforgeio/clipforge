package com.clipforge.feature.recorder

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.RecorderSettings
import com.clipforge.core.data.StoragePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DeviceSummary(
    val plan: RecordingPlan,
    val recommendedRes: Int,
    val recommendedFps: Int,
    val screenShort: Int,
    val maxFps: Int,
    val freeBytes: Long,
    val minutesLeft: Long,
)

class RecorderViewModel(app: Application) : AndroidViewModel(app) {
    val settings: StateFlow<RecorderSettings> = AppGraph.settings.settings.map { it.recorder }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppGraph.settings.current.recorder)
    val state = RecorderBus.state

    private val _summary = MutableStateFlow<DeviceSummary?>(null)
    val summary: StateFlow<DeviceSummary?> = _summary.asStateFlow()
    private val _recovery = MutableStateFlow<RecoveryReport?>(null)
    val recovery: StateFlow<RecoveryReport?> = _recovery.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.Default) {
            val dev = DeviceProbe.deviceInfo(getApplication())
            val limits = DeviceProbe.encoderLimits()
            val (recRes, recFps) = PlanBuilder.recommendPreset(dev, limits)
            settings.collect { s ->
                val plan = PlanBuilder.build(s, dev, limits)
                val free = StoragePolicy.freeBytes(AppGraph.recordingsDir)
                _summary.value = DeviceSummary(
                    plan, recRes, recFps, minOf(dev.screenWidth, dev.screenHeight), limits.maxFps(plan.width, plan.height),
                    free, StoragePolicy.minutesRemaining(free, plan.videoBitrateKbps),
                )
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val r = RecordingRecovery.scan(AppGraph.recordingsDir)
            if (r.kept + r.removedDamaged > 0) _recovery.value = r
        }
    }

    fun update(transform: (RecorderSettings) -> RecorderSettings) = AppGraph.settings.updateRecorder(transform)
    fun dismissRecovery() { _recovery.value = null }
}
