package com.clipforge.app

import android.app.Application
import com.clipforge.core.data.AppGraph

class ClipForgeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
        SettingsViewModel.applyLanguage(AppGraph.settings.current.language)
    }
}
