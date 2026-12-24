package com.clipforge.feature.recorder

import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.clipforge.core.ui.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Separate Quick Settings tile for Pause/Resume; the original tile remains Stop. */
class PauseTileService : TileService() {
    private var scope: CoroutineScope? = null

    override fun onStartListening() {
        super.onStartListening()
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        s.launch { RecorderBus.state.collect { refresh(it) } }
    }

    override fun onStopListening() {
        scope?.cancel(); scope = null
        super.onStopListening()
    }

    private fun refresh(st: RecorderUiState) {
        val tile = qsTile ?: return
        val canPause = !st.replayMode && (st.phase == Phase.RECORDING || st.phase == Phase.PAUSED)
        tile.state = if (canPause) Tile.STATE_ACTIVE else Tile.STATE_UNAVAILABLE
        tile.label = getString(if (st.phase == Phase.PAUSED) R.string.action_resume else R.string.action_pause)
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val st = RecorderBus.state.value
        if (st.replayMode || (st.phase != Phase.RECORDING && st.phase != Phase.PAUSED)) return
        val action = if (st.phase == Phase.PAUSED) RecordingService.ACTION_RESUME else RecordingService.ACTION_PAUSE
        try { startService(Intent(this, RecordingService::class.java).setAction(action)) } catch (_: Exception) {}
    }
}
