package com.clipforge.core.data

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.KSerializer
import java.io.File
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.withLock

/**
 * Minimal service locator (no DI framework, no reflection). Initialised once from Application.onCreate,
 * so it is also valid inside services, tiles and receivers that the system starts in a cold process.
 */
object AppGraph {
    @Volatile private var appContext: Context? = null
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var settings: SettingsRepository
        private set

    private val _dataRevision = MutableStateFlow(0L)
    /** Bumped after a backup restore so in-memory ViewModels can drop stale caches before saving. */
    val dataRevision: StateFlow<Long> = _dataRevision.asStateFlow()
    private val dataLock = ReentrantReadWriteLock()

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        settings = SettingsRepository(JsonFileStore(File(app.filesDir, "data/settings"), AppSettings.serializer()), appScope)
    }

    fun notifyDataRestored() { _dataRevision.update { it + 1 } }

    /** Runs a restore with no repository read/write in flight, then invalidates caches that still hold the old revision. */
    fun <T> withDataRestore(block: () -> T): T = dataLock.writeLock().withLock {
        val result = block()
        _dataRevision.value = _dataRevision.value + 1
        result
    }

    /** Read access that cannot observe a half-applied restore. */
    fun <T> withDataReadLock(block: () -> T): T = dataLock.readLock().withLock { block() }

    /**
     * Runs a repository write only if no restore has happened since [expectedRevision].
     * Returns null without writing when the caller's in-memory copy is stale.
     */
    fun <T> withDataWrite(expectedRevision: Long, block: () -> T): T? = dataLock.readLock().withLock {
        if (_dataRevision.value != expectedRevision) null else block()
    }

    val context: Context get() = checkNotNull(appContext) { "AppGraph.init() was not called" }

    /** Everything under this directory is included in project backups. */
    val dataDir: File get() = File(context.filesDir, "data").apply { mkdirs() }

    val recordingsDir: File get() = mediaDir(Environment.DIRECTORY_MOVIES, "recordings")
    val exportsDir: File get() = mediaDir(Environment.DIRECTORY_MOVIES, "exports")
    val designsDir: File get() = mediaDir(Environment.DIRECTORY_PICTURES, "designs")
    val draftsMediaDir: File get() = mediaDir(Environment.DIRECTORY_DOCUMENTS, "draft-media")

    private fun mediaDir(type: String, name: String): File =
        File(context.getExternalFilesDir(type) ?: context.filesDir, name).apply { mkdirs() }

    fun <T> store(name: String, serializer: KSerializer<T>) = JsonFileStore(File(dataDir, name), serializer)

    val fileProviderAuthority: String get() = context.packageName + ".files"
}
