package com.cloudjex.jexplayer.data.local

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ActiveQueueStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun queueFile() = File(temporaryFolder.root, "active_queue.json")

    private fun temporaryFile(file: File = queueFile()) =
        File(file.parentFile, "${file.name}.tmp")

    private fun store(
        file: File = queueFile(),
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined
    ) = ActiveQueueStore(file = file, ioDispatcher = dispatcher)

    private fun snapshot(queueId: String, songIds: List<String>) =
        ActiveQueueSnapshot(queueId = queueId, songIds = songIds)

    @Test
    fun loadReturnsNullWhenFileDoesNotExist() = runBlocking {
        assertNull(store().load())
    }

    @Test
    fun saveThenLoadRoundTrip() = runBlocking {
        val store = store()
        val original = snapshot("queue-1", listOf("c", "a", "b"))

        assertTrue(store.save(original))

        assertEquals(original, store.load())
    }

    @Test
    fun saveCreatesParentDirectories() = runBlocking {
        val file = File(temporaryFolder.root, "nested/dir/active_queue.json")
        val store = store(file)

        assertTrue(store.save(snapshot("queue-1", listOf("a"))))
        assertTrue(file.exists())
        assertEquals(snapshot("queue-1", listOf("a")), store.load())
    }

    @Test
    fun saveLeavesNoTemporaryFile() = runBlocking {
        val file = queueFile()
        val store = store(file)

        assertTrue(store.save(snapshot("queue-1", listOf("a"))))

        assertFalse(temporaryFile(file).exists())
    }

    @Test
    fun saveReturnsFalseWhenParentCannotBeCreated() = runBlocking {
        val parentFile = File(temporaryFolder.root, "not-a-directory").apply {
            writeText("contenido")
        }
        val store = store(File(parentFile, "active_queue.json"))

        assertFalse(store.save(snapshot("queue-1", listOf("a"))))
    }

    @Test
    fun loadReturnsNullForCorruptedFile() = runBlocking {
        val file = queueFile()
        file.writeText("{ esto no es json")

        assertNull(store(file).load())
    }

    @Test
    fun loadReturnsNullForEmptyFile() = runBlocking {
        val file = queueFile()
        file.writeText("")

        assertNull(store(file).load())
    }

    @Test
    fun loadReturnsNullForIncompatibleVersion() = runBlocking {
        val file = queueFile()
        file.writeText("""{"version":999,"queueId":"queue-1","songIds":[]}""")

        assertNull(store(file).load())
    }

    @Test
    fun saveOverwritesPreviousSnapshotAndPreservesOrder() = runBlocking {
        val store = store()

        assertTrue(store.save(snapshot("queue-1", listOf("a", "b"))))
        assertTrue(store.save(snapshot("queue-2", listOf("c", "a"))))

        assertEquals(snapshot("queue-2", listOf("c", "a")), store.load())
    }

    @Test
    fun clearRemovesSnapshot() = runBlocking {
        val store = store()
        assertTrue(store.save(snapshot("queue-1", listOf("a"))))

        assertTrue(store.clear())
        assertNull(store.load())
        assertFalse(queueFile().exists())
    }

    @Test
    fun clearOnMissingFileSucceeds() = runBlocking {
        assertTrue(store().clear())
    }

    @Test
    fun savePreservesIdsMissingFromTheLibrary() = runBlocking {
        val store = store()
        val original = snapshot("queue-1", listOf("missing-1", "missing-2"))

        assertTrue(store.save(original))

        assertEquals(original, store.load())
    }

    @Test
    fun saveFailureKeepsPreviousSnapshot() = runBlocking {
        val file = queueFile()
        val store = store(file)
        val previous = snapshot("queue-1", listOf("a"))
        assertTrue(store.save(previous))

        // Un directorio en la ruta del temporal fuerza el fallo antes del rename.
        assertTrue(temporaryFile(file).mkdirs())

        assertFalse(store.save(snapshot("queue-2", listOf("b"))))
        assertEquals(previous, store.load())
    }

    @Test
    fun concurrentSavesLeaveOneCompleteSnapshotAndNoTemporaryFile() = runBlocking {
        val file = queueFile()
        val store = store(file, Dispatchers.Default)

        coroutineScope {
            (1..20).map { index ->
                launch(Dispatchers.Default) {
                    store.save(snapshot("queue-$index", listOf("song-$index")))
                }
            }.joinAll()
        }

        val loaded = store.load()
        assertTrue(loaded != null && loaded.queueId.startsWith("queue-"))
        assertEquals(listOf("song-${loaded!!.queueId.substringAfter("queue-")}"), loaded.songIds)
        assertFalse(temporaryFile(file).exists())
    }
}
