package com.clipforge.core.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsRepositoryTest {
    @Test fun rapidUpdatesCoalesceAndPersistLatestValue() = runTest {
        val dir = Files.createTempDirectory("settings-repo").toFile()
        val store = JsonFileStore(dir, AppSettings.serializer())
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + StandardTestDispatcher(testScheduler))
        val repo = SettingsRepository(store, scope, StandardTestDispatcher(testScheduler))
        repeat(20) { i -> repo.updateRecorder { it.copy(bitrateKbps = 5000 + i) } }
        assertEquals(5019, repo.current.recorder.bitrateKbps)
        advanceUntilIdle()
        assertEquals(5019, store.read("settings")!!.recorder.bitrateKbps)
        scope.cancel()
        dir.deleteRecursively()
    }

    @Test fun reloadCancelsPendingDebouncedWriteAndReadsDisk() = runTest {
        val dir = Files.createTempDirectory("settings-reload").toFile()
        val store = JsonFileStore(dir, AppSettings.serializer())
        store.write("settings", AppSettings(recorder = RecorderSettings(bitrateKbps = 1111)))
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + StandardTestDispatcher(testScheduler))
        val repo = SettingsRepository(store, scope, StandardTestDispatcher(testScheduler))
        repo.updateRecorder { it.copy(bitrateKbps = 2222) }
        advanceTimeBy(100)
        assertEquals(2222, repo.current.recorder.bitrateKbps)
        repo.reload()
        advanceUntilIdle()
        assertEquals(1111, repo.current.recorder.bitrateKbps)
        assertEquals(1111, store.read("settings")!!.recorder.bitrateKbps)
        scope.cancel()
        dir.deleteRecursively()
    }

    @Test fun persistencePauseDropsPendingWriteAndReloadsRestoredSettings() = runTest {
        val dir = Files.createTempDirectory("settings-pause").toFile()
        val store = JsonFileStore(dir, AppSettings.serializer())
        store.write("settings", AppSettings(recorder = RecorderSettings(bitrateKbps = 1000)))
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + StandardTestDispatcher(testScheduler))
        val repo = SettingsRepository(store, scope, StandardTestDispatcher(testScheduler))
        repo.updateRecorder { it.copy(bitrateKbps = 9000) }
        val result = repo.withPersistencePaused {
            store.write("settings", AppSettings(recorder = RecorderSettings(bitrateKbps = 4444)))
            "restored"
        }
        advanceUntilIdle()
        assertEquals("restored", result)
        assertEquals(4444, repo.current.recorder.bitrateKbps)
        assertEquals(4444, store.read("settings")!!.recorder.bitrateKbps)
        scope.cancel()
        dir.deleteRecursively()
    }
}
