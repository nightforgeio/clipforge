package com.clipforge.app

import android.app.Application
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.BackupException
import com.clipforge.core.data.BackupManager
import com.clipforge.core.data.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.clipforge.feature.recorder.Phase
import com.clipforge.feature.recorder.RecorderBus
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface SettingsMessage {
    data class BackupDone(val files: Int) : SettingsMessage
    data class RestoreDone(val files: Int) : SettingsMessage
    data class Error(val detail: String) : SettingsMessage
}

class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _message = MutableStateFlow<SettingsMessage?>(null)
    val message: StateFlow<SettingsMessage?> = _message.asStateFlow()

    fun consumeMessage() { _message.value = null }

    fun setTheme(mode: ThemeMode) = AppGraph.settings.update { it.copy(themeMode = mode) }

    fun setLanguage(tag: String) {
        AppGraph.settings.update { it.copy(language = tag) }
        applyLanguage(tag)
    }

    fun suggestedBackupName(): String =
        "clipforge-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".zip"

    fun backupTo(uri: Uri) = runIo {
        val resolver = getApplication<Application>().contentResolver
        val out = resolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("Cannot open destination")
        val n = out.use { BackupManager.export(AppGraph.dataDir, it) }
        SettingsMessage.BackupDone(n)
    }

    fun restoreFrom(uri: Uri) = runIo {
        if (RecorderBus.state.value.phase != Phase.IDLE) throw IOException("Stop the active recording before restoring a backup")
        val resolver = getApplication<Application>().contentResolver
        val input = resolver.openInputStream(uri) ?: throw IOException("Cannot open backup file")
        val n = input.use {
            AppGraph.settings.withPersistencePaused {
                AppGraph.withDataRestore { BackupManager.restore(it, AppGraph.dataDir) }
            }
        }
        withContext(Dispatchers.Main) { applyLanguage(AppGraph.settings.current.language) }
        SettingsMessage.RestoreDone(n)
    }

    private fun runIo(block: suspend () -> SettingsMessage) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            _message.value = try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: BackupException) {
                SettingsMessage.Error(e.message ?: "backup error")
            } catch (e: Exception) {
                SettingsMessage.Error(e.message ?: e.javaClass.simpleName)
            }
            _busy.value = false
        }
    }

    companion object {
        fun applyLanguage(tag: String) {
            val list = if (tag == "system") LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag)
            AppCompatDelegate.setApplicationLocales(list)
        }
    }
}
