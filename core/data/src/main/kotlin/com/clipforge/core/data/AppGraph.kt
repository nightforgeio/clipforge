package com.clipforge.core.data

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.KSerializer
import java.io.File

/**
 * Minimal service locator (no DI framework, no reflection). Initialised once from Application.onCreate,
 * so it is also valid inside services, tiles and receivers that the system starts in a cold process.
 */
object AppGraph {
    @Volatile private var appContext: Context? = null
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var settings: SettingsRepository
        private set

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        settings = SettingsRepository(JsonFileStore(File(app.filesDir, "data/settings"), AppSettings.serializer()), appScope)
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
