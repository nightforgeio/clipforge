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

    /**
     * Incremented whenever a scheduled debounce becomes stale (a newer update, a restore, or a reload).
     * A persist that already started cannot be interrupted while doing blocking file IO, so it checks
     * this generation after acquiring [mutex] and skips writing outdated state.
     */
    @Volatile private var writeGeneration = 0L

    val current: AppSettings get() = _settings.value

    fun update(transform: (AppSettings) -> AppSettings) {
        _settings.update(transform)
        pendingWrite?.cancel()
        val generation = ++writeGeneration
        pendingWrite = scope.launch(io) {
            delay(150)
            persistGeneration(generation)
        }
    }

    fun updateRecorder(transform: (RecorderSettings) -> RecorderSettings) =
        update { it.copy(recorder = transform(it.recorder)) }

    /** Re-reads the file (used after restoring a backup). Cancels stale pending writes first. */
    suspend fun reload() = mutex.withLock {
        pendingWrite?.cancel()
        pendingWrite = null
        writeGeneration++
        _settings.value = store.read(KEY) ?: AppSettings()
    }

    /**
     * Runs [block] (for example a backup restore) while no settings write can overlap it, then reloads
     * settings from disk. In-flight blocking writes finish before [block] starts, so they can never
     * overwrite freshly restored data.
     */
    suspend fun <T> withPersistencePaused(block: suspend () -> T): T = mutex.withLock {
        pendingWrite?.cancel()
        pendingWrite = null
        writeGeneration++
        val result = block()
        _settings.value = store.read(KEY) ?: AppSettings()
        result
    }

    suspend fun persist() = mutex.withLock {
        try {
            store.write(KEY, _settings.value)
        } catch (e: Exception) {
            Log.e("SettingsRepository", "Could not save settings", e)
        }
    }

    private suspend fun persistGeneration(generation: Long) = mutex.withLock {
        if (generation != writeGeneration) return@withLock
        try {
            store.write(KEY, _settings.value)
        } catch (e: Exception) {
            Log.e("SettingsRepository", "Could not save settings", e)
        }
    }

    private companion object { const val KEY = "settings" }
}
