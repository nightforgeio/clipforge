package com.clipforge.app

import android.app.Application
import com.clipforge.core.data.AppGraph
import com.clipforge.feature.recorder.RecordingRecovery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ClipForgeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
        SettingsViewModel.applyLanguage(AppGraph.settings.current.language)
        AppGraph.appScope.launch(Dispatchers.IO) {
            runCatching { RecordingRecovery.scan(AppGraph.recordingsDir) }
        }
    }
}
