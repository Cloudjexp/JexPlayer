package com.cloudjex.jexplayer.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveQueueCodecTest {

    private val codec = ActiveQueueCodec()

    @Test
    fun roundTripPreservesQueueIdAndOrder() {
        val original = ActiveQueueSnapshot(
            queueId = "queue-1",
            songIds = listOf("content://audio/c", "content://audio/a", "content://audio/b")
        )

        assertEquals(original, codec.decode(codec.encode(original)))
    }

    @Test
    fun roundTripSupportsEmptySongList() {
        val original = ActiveQueueSnapshot(queueId = "queue-1", songIds = emptyList())

        assertEquals(original, codec.decode(codec.encode(original)))
    }

    @Test
    fun roundTripPreservesSpecialCharacters() {
        val original = ActiveQueueSnapshot(
            queueId = "queue\"1\"\n",
            songIds = listOf("content://audio/a\"b", "content://audio/c\\d")
        )

        assertEquals(original, codec.decode(codec.encode(original)))
    }

    @Test
    fun encodeAlwaysUsesCurrentVersionAndExpectedKeys() {
        val encoded = codec.encode(ActiveQueueSnapshot("queue-1", listOf("a")))

        assertTrue(encoded.contains("\"version\":${ActiveQueueCodec.CURRENT_VERSION}"))
        assertTrue(encoded.contains("\"queueId\""))
        assertTrue(encoded.contains("\"songIds\""))
    }

    @Test
    fun encodeNormalizesBlankAndDuplicateSongIds() {
        val original = ActiveQueueSnapshot(
            queueId = "queue-1",
            songIds = listOf("", "a", "a", " ", "b", "a")
        )

        assertEquals(
            ActiveQueueSnapshot("queue-1", listOf("a", "b")),
            codec.decode(codec.encode(original))
        )
    }

    @Test
    fun decodeRemovesDuplicatesPreservingFirstOccurrence() {
        val decoded = codec.decode(
            """{"version":1,"queueId":"queue-1","songIds":["a","b","a","c","b"]}"""
        )

        assertEquals(listOf("a", "b", "c"), decoded.songIds)
    }

    @Test
    fun decodeIgnoresBlankSongIds() {
        val decoded = codec.decode(
            """{"version":1,"queueId":"queue-1","songIds":["","a"," ","b"]}"""
        )

        assertEquals(listOf("a", "b"), decoded.songIds)
    }

    @Test
    fun decodeIgnoresUnknownFields() {
        val decoded = codec.decode(
            """
            {"version":1,"queueId":"queue-1","songIds":["a"],"createdAt":123,"extra":true}
            """.trimIndent()
        )

        assertEquals(ActiveQueueSnapshot("queue-1", listOf("a")), decoded)
    }

    @Test
    fun decodeRejectsCorruptedJson() {
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode("""{"version":1,"queueId":"queue-1","songIds":[""")
        }
    }

    @Test
    fun decodeRejectsEmptyFile() {
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode("")
        }
    }

    @Test
    fun decodeRejectsMissingVersion() {
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode("""{"queueId":"queue-1","songIds":[]}""")
        }
    }

    @Test
    fun decodeRejectsIncompatibleVersion() {
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode("""{"version":999,"queueId":"queue-1","songIds":[]}""")
        }
    }

    @Test
    fun decodeRejectsMissingQueueId() {
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode("""{"version":1,"songIds":[]}""")
        }
    }

    @Test
    fun decodeRejectsNonStringQueueId() {
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode("""{"version":1,"queueId":123,"songIds":[]}""")
        }
    }

    @Test
    fun decodeRejectsBlankQueueId() {
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode("""{"version":1,"queueId":"   ","songIds":[]}""")
        }
    }

    @Test
    fun decodeRejectsMissingSongIds() {
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode("""{"version":1,"queueId":"queue-1"}""")
        }
    }

    @Test
    fun decodeRejectsInvalidSongIdValue() {
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode("""{"version":1,"queueId":"queue-1","songIds":[1]}""")
        }
    }

    @Test
    fun decodeRejectsNonObjectRoot() {
        assertThrows(IllegalArgumentException::class.java) {
            codec.decode("[]")
        }
    }

    @Test
    fun snapshotRequiresNonBlankQueueId() {
        assertThrows(IllegalArgumentException::class.java) {
            ActiveQueueSnapshot("", emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActiveQueueSnapshot("   ", emptyList())
        }
    }
}
