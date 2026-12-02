package com.cloudjex.jexplayer.viewmodel

import com.cloudjex.jexplayer.data.local.ActiveQueueSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueStartPolicyTest {

    private val library = listOf("a", "b", "c")

    private fun snapshot(queueId: String, songIds: List<String>) =
        ActiveQueueSnapshot(queueId = queueId, songIds = songIds)

    private fun resolve(
        requestedContext: PlaybackContext = PlaybackContext.Library,
        requestedSongId: String = "a",
        requestedSongIds: List<String>? = null,
        currentContext: PlaybackContext = PlaybackContext.Library,
        currentSnapshot: ActiveQueueSnapshot? = null,
        newQueueId: () -> String = { "new-id" }
    ): QueueStartDecision = QueueStartPolicy.resolve(
        requestedContext = requestedContext,
        requestedSongId = requestedSongId,
        requestedSongIds = requestedSongIds,
        librarySongIds = library,
        currentContext = currentContext,
        currentSnapshot = currentSnapshot,
        newQueueId = newQueueId
    )

    @Test
    fun fullLibraryQueueStaysLibrary() {
        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.Library,
                snapshot = null,
                persistence = QueuePersistenceAction.None
            ),
            resolve(requestedSongIds = library)
        )
    }

    @Test
    fun nullQueueStaysLibrary() {
        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.Library,
                snapshot = null,
                persistence = QueuePersistenceAction.None
            ),
            resolve(requestedSongIds = null)
        )
    }

    @Test
    fun filteredLibraryQueueStartsAdHoc() {
        val expectedSnapshot = snapshot("new-id", listOf("c", "a"))

        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.AdHoc("new-id"),
                snapshot = expectedSnapshot,
                persistence = QueuePersistenceAction.Save(expectedSnapshot)
            ),
            resolve(
                requestedSongId = "c",
                requestedSongIds = listOf("c", "a")
            )
        )
    }

    @Test
    fun snapshotPreservesRequestedOrder() {
        val decision = resolve(
            requestedSongId = "c",
            requestedSongIds = listOf("c", "a", "b")
        ) as QueueStartDecision.Start

        assertEquals(listOf("c", "a", "b"), decision.snapshot?.songIds)
    }

    @Test
    fun sameActiveAdHocReusesQueueIdAndDoesNotPersist() {
        val active = snapshot("queue-1", listOf("c", "a"))

        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.AdHoc("queue-1"),
                snapshot = active,
                persistence = QueuePersistenceAction.None
            ),
            resolve(
                requestedSongId = "c",
                requestedSongIds = listOf("c", "a"),
                currentContext = PlaybackContext.AdHoc("queue-1"),
                currentSnapshot = active
            )
        )
    }

    @Test
    fun sameAdHocContentInDifferentOrderStartsNewQueue() {
        val active = snapshot("queue-1", listOf("c", "a"))
        val expectedSnapshot = snapshot("new-id", listOf("a", "c"))

        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.AdHoc("new-id"),
                snapshot = expectedSnapshot,
                persistence = QueuePersistenceAction.Save(expectedSnapshot)
            ),
            resolve(
                requestedSongId = "a",
                requestedSongIds = listOf("a", "c"),
                currentContext = PlaybackContext.AdHoc("queue-1"),
                currentSnapshot = active
            )
        )
    }

    @Test
    fun differentAdHocContentStartsNewQueue() {
        val active = snapshot("queue-1", listOf("a"))
        val expectedSnapshot = snapshot("new-id", listOf("c"))

        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.AdHoc("new-id"),
                snapshot = expectedSnapshot,
                persistence = QueuePersistenceAction.Save(expectedSnapshot)
            ),
            resolve(
                requestedSongId = "c",
                requestedSongIds = listOf("c"),
                currentContext = PlaybackContext.AdHoc("queue-1"),
                currentSnapshot = active
            )
        )
    }

    @Test
    fun mismatchedCurrentSnapshotIsNotReused() {
        val mismatched = snapshot("queue-2", listOf("c", "a"))
        val expectedSnapshot = snapshot("new-id", listOf("c", "a"))

        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.AdHoc("new-id"),
                snapshot = expectedSnapshot,
                persistence = QueuePersistenceAction.Save(expectedSnapshot)
            ),
            resolve(
                requestedSongId = "c",
                requestedSongIds = listOf("c", "a"),
                currentContext = PlaybackContext.AdHoc("queue-1"),
                currentSnapshot = mismatched
            )
        )
    }

    @Test
    fun switchingToFavoritesClearsAdHoc() {
        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.Favorites,
                snapshot = null,
                persistence = QueuePersistenceAction.Clear
            ),
            resolve(
                requestedContext = PlaybackContext.Favorites,
                requestedSongIds = listOf("a"),
                currentContext = PlaybackContext.AdHoc("queue-1"),
                currentSnapshot = snapshot("queue-1", listOf("a"))
            )
        )
    }

    @Test
    fun switchingToCustomClearsAdHoc() {
        val custom = PlaybackContext.Custom("library-1")

        assertEquals(
            QueueStartDecision.Start(
                context = custom,
                snapshot = null,
                persistence = QueuePersistenceAction.Clear
            ),
            resolve(
                requestedContext = custom,
                requestedSongIds = listOf("a"),
                currentContext = PlaybackContext.AdHoc("queue-1"),
                currentSnapshot = snapshot("queue-1", listOf("a"))
            )
        )
    }

    @Test
    fun switchingToFullLibraryClearsAdHoc() {
        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.Library,
                snapshot = null,
                persistence = QueuePersistenceAction.Clear
            ),
            resolve(
                requestedSongIds = library,
                currentContext = PlaybackContext.AdHoc("queue-1"),
                currentSnapshot = snapshot("queue-1", listOf("a"))
            )
        )
    }

    @Test
    fun derivableContextToDerivableContextDoesNotPersist() {
        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.Favorites,
                snapshot = null,
                persistence = QueuePersistenceAction.None
            ),
            resolve(
                requestedContext = PlaybackContext.Favorites,
                requestedSongIds = listOf("a"),
                currentContext = PlaybackContext.Library
            )
        )
    }

    @Test
    fun favoritesAndCustomNeverBecomeAdHoc() {
        val favorites = resolve(
            requestedContext = PlaybackContext.Favorites,
            requestedSongIds = listOf("a")
        )
        val custom = resolve(
            requestedContext = PlaybackContext.Custom("library-1"),
            requestedSongIds = listOf("a")
        )

        assertEquals(PlaybackContext.Favorites, (favorites as QueueStartDecision.Start).context)
        assertEquals(
            PlaybackContext.Custom("library-1"),
            (custom as QueueStartDecision.Start).context
        )
    }

    @Test
    fun requestedSongOutsideSnapshotIsRejected() {
        var generatedId = 0

        val decision = resolve(
            requestedSongId = "missing",
            requestedSongIds = listOf("a", "b"),
            newQueueId = {
                generatedId++
                "new-id"
            }
        )

        assertEquals(QueueStartDecision.SongNotInQueue, decision)
        assertEquals(0, generatedId)
    }

    @Test
    fun blankRequestedSongIsRejectedForAdHoc() {
        assertEquals(
            QueueStartDecision.SongNotInQueue,
            resolve(
                requestedSongId = "   ",
                requestedSongIds = listOf("a", "b")
            )
        )
    }

    @Test
    fun duplicateAndBlankRequestedIdsAreNormalized() {
        val expectedSnapshot = snapshot("new-id", listOf("a", "b"))

        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.AdHoc("new-id"),
                snapshot = expectedSnapshot,
                persistence = QueuePersistenceAction.Save(expectedSnapshot)
            ),
            resolve(
                requestedSongId = "b",
                requestedSongIds = listOf("a", "b", "a", " ")
            )
        )
    }

    @Test
    fun newQueueIdIsOnlyGeneratedWhenNeeded() {
        var generatedId = 0
        val factory = {
            generatedId++
            "new-$generatedId"
        }

        resolve(requestedSongIds = library, newQueueId = factory)
        resolve(
            requestedContext = PlaybackContext.Favorites,
            requestedSongIds = listOf("a"),
            newQueueId = factory
        )
        assertEquals(0, generatedId)

        resolve(
            requestedSongId = "c",
            requestedSongIds = listOf("c", "a"),
            newQueueId = factory
        )
        assertEquals(1, generatedId)

        resolve(
            requestedSongId = "c",
            requestedSongIds = listOf("c", "a"),
            currentContext = PlaybackContext.AdHoc("new-1"),
            currentSnapshot = snapshot("new-1", listOf("c", "a")),
            newQueueId = factory
        )
        assertEquals(1, generatedId)
    }

    @Test
    fun explicitAdHocKeepsItsQueueId() {
        val active = snapshot("queue-1", listOf("a", "b"))

        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.AdHoc("queue-1"),
                snapshot = active,
                persistence = QueuePersistenceAction.None
            ),
            resolve(
                requestedContext = PlaybackContext.AdHoc("queue-1"),
                requestedSongId = "a",
                requestedSongIds = listOf("a", "b"),
                currentContext = PlaybackContext.AdHoc("queue-1"),
                currentSnapshot = active
            )
        )
    }

    @Test
    fun explicitAdHocWithoutIdsUsesCurrentSnapshot() {
        val active = snapshot("queue-1", listOf("b", "a"))

        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.AdHoc("queue-1"),
                snapshot = active,
                persistence = QueuePersistenceAction.None
            ),
            resolve(
                requestedContext = PlaybackContext.AdHoc("queue-1"),
                requestedSongId = "a",
                requestedSongIds = null,
                currentContext = PlaybackContext.AdHoc("queue-1"),
                currentSnapshot = active
            )
        )
    }

    @Test
    fun explicitAdHocWithoutSnapshotAndIdsIsRejected() {
        assertEquals(
            QueueStartDecision.SongNotInQueue,
            resolve(
                requestedContext = PlaybackContext.AdHoc("queue-1"),
                requestedSongId = "a",
                requestedSongIds = null,
                currentContext = PlaybackContext.Library,
                currentSnapshot = null
            )
        )
    }

    @Test
    fun snapshotWithoutAdHocContextStillTriggersClear() {
        assertEquals(
            QueueStartDecision.Start(
                context = PlaybackContext.Library,
                snapshot = null,
                persistence = QueuePersistenceAction.Clear
            ),
            resolve(
                requestedSongIds = library,
                currentContext = PlaybackContext.Library,
                currentSnapshot = snapshot("queue-1", listOf("a"))
            )
        )
    }

    @Test
    fun restoredSnapshotKeepsOriginalIdsWhenQueueIdMatches() {
        val stored = snapshot("queue-1", listOf("missing", "a"))

        val resolved = resolveRestoredAdHocSnapshot(
            stored = stored,
            queueId = "queue-1",
            controllerMediaIds = listOf("a")
        )

        assertEquals(stored, resolved)
        assertEquals(listOf("missing", "a"), resolved.songIds)
    }

    @Test
    fun restoredSnapshotFallsBackToControllerIdsWhenQueueIdDiffers() {
        val stored = snapshot("queue-2", listOf("missing", "a"))

        val resolved = resolveRestoredAdHocSnapshot(
            stored = stored,
            queueId = "queue-1",
            controllerMediaIds = listOf("a", "b")
        )

        assertEquals(
            snapshot("queue-1", listOf("a", "b")),
            resolved
        )
    }

    @Test
    fun restoredSnapshotFallsBackWhenStoreHasNoSnapshot() {
        assertEquals(
            snapshot("queue-1", listOf("a")),
            resolveRestoredAdHocSnapshot(
                stored = null,
                queueId = "queue-1",
                controllerMediaIds = listOf("a")
            )
        )
    }

    @Test
    fun restoredSnapshotSupportsAnEmptyControllerQueue() {
        assertEquals(
            snapshot("queue-1", emptyList()),
            resolveRestoredAdHocSnapshot(
                stored = null,
                queueId = "queue-1",
                controllerMediaIds = emptyList()
            )
        )
    }

    @Test
    fun newerPersistenceTokenInvalidatesOlderOnes() {
        val gate = QueuePersistenceGate()

        val first = gate.next()
        val second = gate.next()

        assertFalse(gate.isCurrent(first))
        assertTrue(gate.isCurrent(second))
    }

    @Test
    fun onlyTheLatestPersistenceTokenRemainsCurrent() {
        val gate = QueuePersistenceGate()
        val tokens = (1..5).map { gate.next() }

        tokens.dropLast(1).forEach { token ->
            assertFalse(gate.isCurrent(token))
        }
        assertTrue(gate.isCurrent(tokens.last()))
    }
}
