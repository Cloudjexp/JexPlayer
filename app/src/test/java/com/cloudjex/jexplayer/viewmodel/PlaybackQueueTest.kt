package com.cloudjex.jexplayer.viewmodel

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQueueTest {
    private val library = listOf("a", "b", "c")

    @Test
    fun favoritesQueueContainsOnlyFavorites() {
        val queue = PlaybackQueue.idsFor(
            context = PlaybackContext.Favorites,
            libraryIds = library,
            favoriteIds = setOf("a", "c", "missing"),
            customLibrarySongIds = emptyList()
        )

        assertEquals(listOf("a", "c"), queue)
    }

    @Test
    fun nextAndPreviousStayInsideFavoritesAndWrap() {
        val favorites = PlaybackQueue.idsFor(
            context = PlaybackContext.Favorites,
            libraryIds = library,
            favoriteIds = setOf("a", "c"),
            customLibrarySongIds = emptyList()
        )

        assertEquals("a", PlaybackQueue.navigateIds(favorites, "c", 1, false))
        assertEquals("c", PlaybackQueue.navigateIds(favorites, "a", -1, false))
    }

    @Test
    fun contextualQueuesKeepTheirVisibleOrder() {
        val artistOrder = listOf("laura-1", "laura-2", "other")
        val albumOrder = listOf("album-1", "album-2", "album-3")
        val folderOrder = listOf("folder-a", "folder-b")

        assertEquals("laura-2", PlaybackQueue.navigateIds(artistOrder, "laura-1", 1, false))
        assertEquals("laura-1", PlaybackQueue.navigateIds(artistOrder, "laura-2", -1, false))
        assertEquals("album-3", PlaybackQueue.navigateIds(albumOrder, "album-2", 1, false))
        assertEquals("folder-a", PlaybackQueue.navigateIds(folderOrder, "folder-b", -1, false))
    }

    @Test
    fun shuffleNeverLeavesFavorites() {
        val favorites = listOf("a", "c")
        repeat(20) {
            assertTrue(
                PlaybackQueue.navigateIds(favorites, "a", 1, true, Random(it)) in setOf("a", "c")
            )
        }
    }

    @Test
    fun emptyAndSingleQueuesAreSafe() {
        assertEquals(null, PlaybackQueue.navigateIds(emptyList(), "a", 1, false))
        assertEquals("a", PlaybackQueue.navigateIds(listOf("a"), "a", 1, false))
    }

    @Test
    fun customQueueUsesOnlyItsSongsInPersistedOrder() {
        val queue = PlaybackQueue.idsFor(
            context = PlaybackContext.Custom("library-1"),
            libraryIds = library,
            favoriteIds = setOf("a"),
            customLibrarySongIds = listOf("c", "a", "missing")
        )

        assertEquals(listOf("c", "a"), queue)
    }

    @Test
    fun customQueueCanBeEmpty() {
        val queue = PlaybackQueue.idsFor(
            context = PlaybackContext.Custom("library-1"),
            libraryIds = library,
            favoriteIds = emptySet(),
            customLibrarySongIds = emptyList()
        )

        assertEquals(emptyList<String>(), queue)
    }

    @Test
    fun nextAndPreviousStayInsideCustomQueue() {
        val custom = PlaybackQueue.idsFor(
            context = PlaybackContext.Custom("library-1"),
            libraryIds = library,
            favoriteIds = emptySet(),
            customLibrarySongIds = listOf("c", "a")
        )

        assertEquals("a", PlaybackQueue.navigateIds(custom, "c", 1, false))
        assertEquals("c", PlaybackQueue.navigateIds(custom, "a", -1, false))
    }

    @Test
    fun shuffleNeverLeavesCustomQueue() {
        val custom = listOf("a", "c")
        repeat(20) {
            assertTrue(
                PlaybackQueue.navigateIds(custom, "a", 1, true, Random(it)) in setOf("a", "c")
            )
        }
    }

    @Test
    fun resolveIndexKeepsTheCurrentSongWhenItStillExists() {
        assertEquals(
            1,
            PlaybackQueue.resolveIndexAfterChange(
                ids = listOf("a", "b", "c"),
                currentId = "b",
                previousIndex = 0
            )
        )
    }

    @Test
    fun resolveIndexUsesTheNearestIndexWhenTheCurrentSongDisappears() {
        assertEquals(
            1,
            PlaybackQueue.resolveIndexAfterChange(
                ids = listOf("a", "b", "c"),
                currentId = "missing",
                previousIndex = 1
            )
        )
    }

    @Test
    fun resolveIndexClampsThePreviousIndexToTheNewQueue() {
        assertEquals(
            2,
            PlaybackQueue.resolveIndexAfterChange(
                ids = listOf("a", "b", "c"),
                currentId = "missing",
                previousIndex = 99
            )
        )
    }

    @Test
    fun libraryAndFavoritesIgnoreCustomLibraryIds() {
        assertEquals(
            library,
            PlaybackQueue.idsFor(
                context = PlaybackContext.Library,
                libraryIds = library,
                favoriteIds = setOf("a"),
                customLibrarySongIds = listOf("c")
            )
        )
        assertEquals(
            listOf("a"),
            PlaybackQueue.idsFor(
                context = PlaybackContext.Favorites,
                libraryIds = library,
                favoriteIds = setOf("a"),
                customLibrarySongIds = listOf("c")
            )
        )
    }

    @Test
    fun resolveIndexStartsWithTheFirstSongWhenThereWasNoPreviousIndex() {
        assertEquals(
            0,
            PlaybackQueue.resolveIndexAfterChange(
                ids = listOf("a", "b"),
                currentId = "missing",
                previousIndex = -2
            )
        )
    }

    @Test
    fun resolveIndexReturnsMinusOneForAnEmptyQueue() {
        assertEquals(
            -1,
            PlaybackQueue.resolveIndexAfterChange(
                ids = emptyList(),
                currentId = "a",
                previousIndex = 0
            )
        )
    }

    @Test
    fun adHocQueueUsesSnapshotOrder() {
        val queue = PlaybackQueue.idsFor(
            context = PlaybackContext.AdHoc("queue-1"),
            libraryIds = library,
            favoriteIds = emptySet(),
            customLibrarySongIds = emptyList(),
            adHocSongIds = listOf("c", "a")
        )

        assertEquals(listOf("c", "a"), queue)
    }

    @Test
    fun adHocQueueFiltersMissingIds() {
        val queue = PlaybackQueue.idsFor(
            context = PlaybackContext.AdHoc("queue-1"),
            libraryIds = library,
            favoriteIds = emptySet(),
            customLibrarySongIds = emptyList(),
            adHocSongIds = listOf("c", "missing", "a")
        )

        assertEquals(listOf("c", "a"), queue)
    }

    @Test
    fun adHocQueueRemovesDuplicatesPreservingFirstOccurrence() {
        val queue = PlaybackQueue.idsFor(
            context = PlaybackContext.AdHoc("queue-1"),
            libraryIds = library,
            favoriteIds = emptySet(),
            customLibrarySongIds = emptyList(),
            adHocSongIds = listOf("a", "c", "a", "c")
        )

        assertEquals(listOf("a", "c"), queue)
    }

    @Test
    fun adHocQueueCanBeEmpty() {
        val queue = PlaybackQueue.idsFor(
            context = PlaybackContext.AdHoc("queue-1"),
            libraryIds = library,
            favoriteIds = emptySet(),
            customLibrarySongIds = emptyList(),
            adHocSongIds = emptyList()
        )

        assertEquals(emptyList<String>(), queue)
    }

    @Test
    fun otherContextsIgnoreAdHocSongIds() {
        assertEquals(
            library,
            PlaybackQueue.idsFor(
                context = PlaybackContext.Library,
                libraryIds = library,
                favoriteIds = setOf("a"),
                customLibrarySongIds = listOf("b"),
                adHocSongIds = listOf("c")
            )
        )
        assertEquals(
            listOf("a"),
            PlaybackQueue.idsFor(
                context = PlaybackContext.Favorites,
                libraryIds = library,
                favoriteIds = setOf("a"),
                customLibrarySongIds = listOf("b"),
                adHocSongIds = listOf("c")
            )
        )
        assertEquals(
            listOf("b"),
            PlaybackQueue.idsFor(
                context = PlaybackContext.Custom("library-1"),
                libraryIds = library,
                favoriteIds = setOf("a"),
                customLibrarySongIds = listOf("b"),
                adHocSongIds = listOf("c")
            )
        )
    }

    @Test
    fun sameAdHocSnapshotWithDifferentQueueIdsKeepsDistinctContexts() {
        val first = PlaybackQueue.idsFor(
            context = PlaybackContext.AdHoc("queue-1"),
            libraryIds = library,
            favoriteIds = emptySet(),
            customLibrarySongIds = emptyList(),
            adHocSongIds = listOf("c", "a")
        )
        val second = PlaybackQueue.idsFor(
            context = PlaybackContext.AdHoc("queue-2"),
            libraryIds = library,
            favoriteIds = emptySet(),
            customLibrarySongIds = emptyList(),
            adHocSongIds = listOf("c", "a")
        )

        assertEquals(first, second)
        assertNotEquals(
            PlaybackContext.AdHoc("queue-1"),
            PlaybackContext.AdHoc("queue-2")
        )
    }

    @Test
    fun adHocOrderSurvivesLibraryReorder() {
        val queue = PlaybackQueue.idsFor(
            context = PlaybackContext.AdHoc("queue-1"),
            libraryIds = listOf("c", "b", "a"),
            favoriteIds = emptySet(),
            customLibrarySongIds = emptyList(),
            adHocSongIds = listOf("a", "c")
        )

        assertEquals(listOf("a", "c"), queue)
    }

    @Test
    fun adHocSnapshotRetainsMissingIdsWhileQueueFiltersThem() {
        val snapshotSongIds = listOf("missing", "a")

        val materialized = PlaybackQueue.idsFor(
            context = PlaybackContext.AdHoc("queue-1"),
            libraryIds = listOf("a"),
            favoriteIds = emptySet(),
            customLibrarySongIds = emptyList(),
            adHocSongIds = snapshotSongIds
        )

        assertEquals(listOf("a"), materialized)
        assertEquals(listOf("missing", "a"), snapshotSongIds)
    }
}
