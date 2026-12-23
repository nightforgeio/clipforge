package com.clipforge.core.data

import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * In-memory source of truth for settings. Writes are debounced and serialized off the main thread so
 * slider drags trigger one fsync instead of dozens of queued writes.
 */
class SettingsRepository(
    private val store: JsonFileStore<AppSettings>,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val _settings = MutableStateFlow(store.read(KEY) ?: AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()
    private var pendingWrite: Job? = null

    val current: AppSettings get() = _settings.value

    fun update(transform: (AppSettings) -> AppSettings) {
        _settings.update(transform)
        pendingWrite?.cancel()
        pendingWrite = scope.launch(io) {
            delay(150)
            persist()
        }
    }

    fun updateRecorder(transform: (RecorderSettings) -> RecorderSettings) =
        update { it.copy(recorder = transform(it.recorder)) }

    /** Re-reads the file (used after restoring a backup). Cancels stale pending writes first. */
    fun reload() {
        pendingWrite?.cancel()
        _settings.value = store.read(KEY) ?: AppSettings()
    }

    suspend fun persist() = mutex.withLock {
        try {
            store.write(KEY, _settings.value)
        } catch (e: Exception) {
            Log.e("SettingsRepository", "Could not save settings", e)
        }
    }

    private companion object { const val KEY = "settings" }
}
