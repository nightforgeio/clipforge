package com.clipforge.core.data

import kotlinx.serialization.Serializable
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

@Serializable
data class Sample(val name: String, val n: Int = 3)

class JsonFileStoreTest {
    private lateinit var dir: File
    private lateinit var store: JsonFileStore<Sample>

    @Before fun setUp() {
        dir = Files.createTempDirectory("store").toFile()
        store = JsonFileStore(dir, Sample.serializer())
    }
    @After fun tearDown() { dir.deleteRecursively() }

    @Test fun roundTrip() {
        store.write("a", Sample("hello", 7))
        assertEquals(Sample("hello", 7), store.read("a"))
        assertEquals(listOf("a"), store.ids())
    }

    @Test fun overwriteLeavesNoTempFile() {
        store.write("a", Sample("one"))
        store.write("a", Sample("two"))
        assertEquals("two", store.read("a")?.name)
        assertTrue(dir.list()!!.none { it.endsWith(".tmp") })
    }

    @Test fun corruptFileIsQuarantinedNotCrashing() {
        File(dir, "bad.json").writeText("{ not json")
        assertNull(store.read("bad"))
        assertFalse(File(dir, "bad.json").exists())
        assertTrue(File(dir, "bad.json.corrupt").exists())
    }

    @Test fun unknownKeysAreIgnoredForForwardCompat() {
        File(dir, "x.json").writeText("""{"name":"n","future":1}""")
        assertEquals("n", store.read("x")?.name)
    }

    @Test fun idsAreSanitised() {
        store.write("../evil", Sample("x"))
        assertTrue(dir.listFiles()!!.all { it.parentFile == dir })
    }

    @Test fun deleteRemoves() {
        store.write("a", Sample("x"))
        assertTrue(store.delete("a"))
        assertNull(store.read("a"))
    }
}
