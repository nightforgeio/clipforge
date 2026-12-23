package com.clipforge.core.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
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
}
