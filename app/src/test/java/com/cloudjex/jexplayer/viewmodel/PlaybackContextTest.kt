package com.cloudjex.jexplayer.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PlaybackContextTest {

    @Test
    fun metadataRoundTripsEveryContext() {
        val contexts = listOf(
            PlaybackContext.Library,
            PlaybackContext.Favorites,
            PlaybackContext.Custom("library-1"),
            PlaybackContext.AdHoc("queue-1")
        )

        contexts.forEach { context ->
            val type = PlaybackContext.metadataType(context)
            val libraryId = PlaybackContext.metadataLibraryId(context)
            val queueId = PlaybackContext.metadataQueueId(context)

            assertEquals(
                context,
                PlaybackContext.fromMetadata(type, libraryId, queueId)
            )
        }
    }

    @Test
    fun onlyCustomContextsCarryALibraryId() {
        assertNull(PlaybackContext.metadataLibraryId(PlaybackContext.Library))
        assertNull(PlaybackContext.metadataLibraryId(PlaybackContext.Favorites))
        assertNull(PlaybackContext.metadataLibraryId(PlaybackContext.AdHoc("queue-1")))
        assertEquals(
            "library-1",
            PlaybackContext.metadataLibraryId(PlaybackContext.Custom("library-1"))
        )
    }

    @Test
    fun onlyAdHocContextsCarryAQueueId() {
        assertNull(PlaybackContext.metadataQueueId(PlaybackContext.Library))
        assertNull(PlaybackContext.metadataQueueId(PlaybackContext.Favorites))
        assertNull(PlaybackContext.metadataQueueId(PlaybackContext.Custom("library-1")))
        assertEquals(
            "queue-1",
            PlaybackContext.metadataQueueId(PlaybackContext.AdHoc("queue-1"))
        )
    }

    @Test
    fun customContextWithoutLibraryIdIsRejected() {
        assertNull(PlaybackContext.fromMetadata("custom", null))
        assertNull(PlaybackContext.fromMetadata("custom", "   "))
    }

    @Test
    fun adHocContextWithoutQueueIdIsRejected() {
        assertNull(PlaybackContext.fromMetadata("adhoc", null))
        assertNull(PlaybackContext.fromMetadata("adhoc", null, "   "))
    }

    @Test
    fun adHocContextsWithDifferentQueueIdsAreDifferent() {
        assertNotEquals(
            PlaybackContext.AdHoc("queue-1"),
            PlaybackContext.AdHoc("queue-2")
        )
    }

    @Test
    fun adHocQueueIdMustNotBeBlank() {
        assertThrows(IllegalArgumentException::class.java) {
            PlaybackContext.AdHoc("")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PlaybackContext.AdHoc("   ")
        }
    }

    @Test
    fun legacyMetadataWithoutQueueIdStillWorks() {
        assertEquals(
            PlaybackContext.Library,
            PlaybackContext.fromMetadata("library", null)
        )
        assertEquals(
            PlaybackContext.Favorites,
            PlaybackContext.fromMetadata("favorites", null)
        )
        assertEquals(
            PlaybackContext.Custom("library-1"),
            PlaybackContext.fromMetadata("custom", "library-1")
        )
    }

    @Test
    fun unknownOrMissingTypeIsRejected() {
        assertNull(PlaybackContext.fromMetadata(null, null))
        assertNull(PlaybackContext.fromMetadata("unknown", "library-1"))
        assertNull(PlaybackContext.fromMetadata("unknown", null, "queue-1"))
    }

    @Test
    fun customContextsWithDifferentLibraryIdsAreDifferent() {
        assertNotEquals(
            PlaybackContext.Custom("library-1"),
            PlaybackContext.Custom("library-2")
        )
    }
}
