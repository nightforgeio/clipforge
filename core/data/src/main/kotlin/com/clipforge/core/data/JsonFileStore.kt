package com.clipforge.core.data

import android.util.Log
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object Jsons {
    val default: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }
}

/**
 * One JSON file per id inside [dir]. Writes are crash-safe: data goes to a temp file, is fsync'd,
 * then atomically renamed over the target, so a crash/power loss never leaves a half-written file.
 * Unreadable (corrupt) files are quarantined as `.corrupt` instead of crashing the app.
 *
 * Instances are cheap and may be created per call, so all instances targeting the same file share a
 * per-path lock to serialize writes and prevent temp-file races.
 */
class JsonFileStore<T>(private val dir: File, private val serializer: KSerializer<T>, private val json: Json = Jsons.default) {

    init { dir.mkdirs() }

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9._-]"), "_")
    fun fileFor(id: String) = File(dir, safe(id) + ".json")

    fun read(id: String): T? = withPathLock(fileFor(id)) {
        val f = fileFor(id)
        if (!f.isFile) return@withPathLock null
        try {
            json.decodeFromString(serializer, f.readText())
        } catch (e: Exception) {
            if (!f.exists()) return@withPathLock null
            Log.w(TAG, "Corrupt file ${f.name}: ${e.message}")
            runCatching { f.renameTo(File(dir, f.name + ".corrupt")) }
            null
        }
    }

    @Throws(IOException::class)
    fun write(id: String, value: T) = withPathLock(fileFor(id)) {
        val target = fileFor(id)
        val bytes = json.encodeToString(serializer, value).toByteArray(Charsets.UTF_8)
        var tmp: File? = null
        try {
            tmp = File.createTempFile(target.name + ".", ".tmp", dir)
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            tmp = null
        } finally {
            tmp?.delete()
        }
    }

    fun ids(): List<String> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.map { it.name.removeSuffix(".json") }?.sorted().orEmpty()

    fun readAll(): List<T> = ids().mapNotNull { read(it) }

    fun delete(id: String): Boolean = withPathLock(fileFor(id)) { fileFor(id).delete() }

    private inline fun <R> withPathLock(target: File, block: () -> R): R {
        val key = target.absoluteFile.normalize().path
        val lock = pathLocks.getOrPut(key) { ReentrantLock() }
        return lock.withLock(block)
    }

    private companion object {
        const val TAG = "JsonFileStore"
        val pathLocks = ConcurrentHashMap<String, ReentrantLock>()
    }
}
