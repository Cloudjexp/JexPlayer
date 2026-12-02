package com.cloudjex.jexplayer.viewmodel

import com.cloudjex.jexplayer.data.local.ActiveQueueSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackRestorePolicyTest {

    private val library = listOf("a", "b", "c")
    private val durations = mapOf("a" to 100_000L, "b" to 200_000L, "c" to 300_000L)

    private fun persistedSession(
        context: PlaybackContext = PlaybackContext.Library,
        songId: String = "b",
        positionMs: Long = 30_000L
    ) = PersistedPlaybackSession(context = context, songId = songId, positionMs = positionMs)

    private fun snapshot(
        queueId: String = "queue-1",
        songIds: List<String> = listOf("c", "a", "b")
    ) = ActiveQueueSnapshot(queueId = queueId, songIds = songIds)

    private fun resolve(
        session: PersistedPlaybackSession? = persistedSession(),
        snapshot: ActiveQueueSnapshot? = null,
        librarySongIds: List<String> = library,
        libraryDurationsMs: Map<String, Long> = durations,
        favoriteIds: Set<String> = emptySet(),
        customLibrarySongIds: Map<String, List<String>> = emptyMap(),
        libraryReady: Boolean = true,
        favoritesReady: Boolean = true,
        customLibrariesReady: Boolean = true,
        liveSessionActive: Boolean = false
    ): PlaybackRestoreDecision = PlaybackRestorePolicy.resolve(
        session = session,
        snapshot = snapshot,
        librarySongIds = librarySongIds,
        libraryDurationsMs = libraryDurationsMs,
        favoriteIds = favoriteIds,
        customLibrarySongIds = customLibrarySongIds,
        libraryReady = libraryReady,
        favoritesReady = favoritesReady,
        customLibrariesReady = customLibrariesReady,
        liveSessionActive = liveSessionActive
    )

    private fun restored(
        context: PlaybackContext,
        songIds: List<String>,
        songIndex: Int,
        positionMs: Long
    ) = PlaybackRestoreDecision.Restore(
        context = context,
        songIds = songIds,
        songIndex = songIndex,
        positionMs = positionMs
    )

    @Test
    fun findsTheSavedSongByMediaIdInsteadOfUsingAnOldIndex() {
        assertEquals(1, findMediaIdIndex(listOf("first", "saved", "last"), "saved"))
    }

    @Test
    fun returnsInvalidIndexWhenTheQueueDoesNotContainTheSavedSong() {
        assertEquals(-1, findMediaIdIndex(emptyList(), "saved"))
        assertEquals(-1, findMediaIdIndex(listOf("first"), "saved"))
    }

    @Test
    fun librarySessionRestoresTheVisibleLibrary() {
        assertEquals(
            restored(PlaybackContext.Library, library, 1, 30_000L),
            resolve()
        )
    }

    @Test
    fun favoritesSessionRestoresOnlyFavoritesInLibraryOrder() {
        assertEquals(
            restored(PlaybackContext.Favorites, listOf("a", "c"), 1, 30_000L),
            resolve(
                session = persistedSession(PlaybackContext.Favorites, songId = "c"),
                favoriteIds = setOf("c", "a")
            )
        )
    }

    @Test
    fun customSessionRestoresItsPersistedOrder() {
        assertEquals(
            restored(PlaybackContext.Custom("lista-1"), listOf("c", "a"), 1, 30_000L),
            resolve(
                session = persistedSession(PlaybackContext.Custom("lista-1"), songId = "a"),
                customLibrarySongIds = mapOf("lista-1" to listOf("c", "a"))
            )
        )
    }

    @Test
    fun missingCustomLibraryFallsBackToLibrary() {
        assertEquals(
            restored(PlaybackContext.Library, library, 1, 30_000L),
            resolve(session = persistedSession(PlaybackContext.Custom("borrada")))
        )
    }

    @Test
    fun adHocSessionRestoresSnapshotOrder() {
        assertEquals(
            restored(PlaybackContext.AdHoc("queue-1"), listOf("c", "a", "b"), 2, 30_000L),
            resolve(
                session = persistedSession(PlaybackContext.AdHoc("queue-1"), songId = "b"),
                snapshot = snapshot()
            )
        )
    }

    @Test
    fun adHocWithoutSnapshotFallsBackToLibrary() {
        assertEquals(
            restored(PlaybackContext.Library, library, 1, 30_000L),
            resolve(session = persistedSession(PlaybackContext.AdHoc("queue-1")))
        )
    }

    @Test
    fun adHocWithDifferentQueueIdFallsBackToLibrary() {
        val other = snapshot(queueId = "queue-2")

        assertEquals(
            restored(PlaybackContext.Library, library, 1, 30_000L),
            resolve(
                session = persistedSession(PlaybackContext.AdHoc("queue-1")),
                snapshot = other
            )
        )
        assertEquals(listOf("c", "a", "b"), other.songIds)
    }

    @Test
    fun adHocWithEmptySnapshotFallsBackToLibrary() {
        assertEquals(
            restored(PlaybackContext.Library, library, 1, 30_000L),
            resolve(
                session = persistedSession(PlaybackContext.AdHoc("queue-1")),
                snapshot = snapshot(songIds = emptyList())
            )
        )
    }

    @Test
    fun adHocWithNoAvailableSongsClearsTheSession() {
        assertEquals(
            PlaybackRestoreDecision.ClearSession,
            resolve(
                session = persistedSession(PlaybackContext.AdHoc("queue-1")),
                snapshot = snapshot(songIds = listOf("x", "y"))
            )
        )
    }

    @Test
    fun favoritesWaitUntilTheyAreLoaded() {
        assertEquals(
            PlaybackRestoreDecision.Wait,
            resolve(
                session = persistedSession(PlaybackContext.Favorites),
                favoritesReady = false
            )
        )
    }

    @Test
    fun customLibrariesWaitUntilTheyAreLoaded() {
        assertEquals(
            PlaybackRestoreDecision.Wait,
            resolve(
                session = persistedSession(PlaybackContext.Custom("lista-1")),
                customLibrarySongIds = mapOf("lista-1" to listOf("a")),
                customLibrariesReady = false
            )
        )
    }

    @Test
    fun everyContextWaitsForTheLibrary() {
        val contexts = listOf(
            PlaybackContext.Library,
            PlaybackContext.Favorites,
            PlaybackContext.Custom("lista-1"),
            PlaybackContext.AdHoc("queue-1")
        )

        contexts.forEach { context ->
            assertEquals(
                PlaybackRestoreDecision.Wait,
                resolve(
                    session = persistedSession(context),
                    snapshot = snapshot(),
                    customLibrarySongIds = mapOf("lista-1" to listOf("a")),
                    libraryReady = false
                )
            )
        }
    }

    @Test
    fun liveSessionTakesPriorityOverPersistedState() {
        assertEquals(
            PlaybackRestoreDecision.AlreadyRestored,
            resolve(libraryReady = false, liveSessionActive = true)
        )
        assertEquals(
            PlaybackRestoreDecision.AlreadyRestored,
            resolve(session = null, liveSessionActive = true)
        )
    }

    @Test
    fun deletedSongsAreFilteredPreservingOrder() {
        assertEquals(
            restored(PlaybackContext.Library, listOf("a", "c"), 1, 30_000L),
            resolve(
                session = persistedSession(songId = "c"),
                librarySongIds = listOf("a", "c")
            )
        )
    }

    @Test
    fun deletedCurrentSongRestartsAtTheFirstSong() {
        assertEquals(
            restored(PlaybackContext.Library, listOf("a", "c"), 0, 0L),
            resolve(
                session = persistedSession(songId = "b"),
                librarySongIds = listOf("a", "c")
            )
        )
    }

    @Test
    fun emptyMaterializedQueueClearsTheSession() {
        assertEquals(
            PlaybackRestoreDecision.ClearSession,
            resolve(librarySongIds = emptyList())
        )
        assertEquals(
            PlaybackRestoreDecision.ClearSession,
            resolve(
                session = persistedSession(PlaybackContext.Favorites),
                favoriteIds = emptySet()
            )
        )
    }

    @Test
    fun missingPersistedSessionClearsTheSession() {
        assertEquals(PlaybackRestoreDecision.ClearSession, resolve(session = null))
    }

    @Test
    fun negativePositionRestartsAtZero() {
        assertEquals(
            restored(PlaybackContext.Library, library, 1, 0L),
            resolve(session = persistedSession(positionMs = -5_000L))
        )
    }

    @Test
    fun positionAtOrPastTheDurationRestartsAtZero() {
        assertEquals(
            restored(PlaybackContext.Library, library, 1, 0L),
            resolve(session = persistedSession(positionMs = 200_000L))
        )
        assertEquals(
            restored(PlaybackContext.Library, library, 1, 0L),
            resolve(session = persistedSession(positionMs = 250_000L))
        )
    }

    @Test
    fun positionWithinTheDurationIsPreserved() {
        assertEquals(
            restored(PlaybackContext.Library, library, 1, 199_999L),
            resolve(session = persistedSession(positionMs = 199_999L))
        )
    }

    @Test
    fun unknownDurationKeepsThePosition() {
        assertEquals(
            restored(PlaybackContext.Library, library, 1, 30_000L),
            resolve(libraryDurationsMs = emptyMap())
        )
    }

    @Test
    fun restoredQueueHasNoDuplicates() {
        assertEquals(
            restored(PlaybackContext.AdHoc("queue-1"), listOf("a", "c"), 0, 30_000L),
            resolve(
                session = persistedSession(PlaybackContext.AdHoc("queue-1"), songId = "a"),
                snapshot = snapshot(songIds = listOf("a", "a", "x", "c"))
            )
        )
    }

    @Test
    fun snapshotIsNeverModified() {
        val original = snapshot(songIds = listOf("b", "a"))

        val decision = resolve(
            session = persistedSession(PlaybackContext.AdHoc("queue-1"), songId = "a"),
            snapshot = original
        )

        assertEquals(
            restored(PlaybackContext.AdHoc("queue-1"), listOf("b", "a"), 1, 30_000L),
            decision
        )
        assertEquals("queue-1", original.queueId)
        assertEquals(listOf("b", "a"), original.songIds)
    }
}
