package com.cloudjex.jexplayer.data.local

import com.cloudjex.jexplayer.viewmodel.PlaybackContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LastSongCodecTest {

    private val codec = LastSongCodec()

    private fun record(context: PlaybackContext = PlaybackContext.Library) = LastSongRecord(
        id = "content://audio/song-1",
        title = "Canción",
        artist = "Artista",
        album = "Álbum",
        duration = 180_000L,
        uri = "content://audio/song-1",
        albumArtUri = "content://audio/art-1",
        position = 42_000L,
        context = context
    )

    @Test
    fun roundTripPreservesLibraryContext() {
        val original = record(PlaybackContext.Library)
        assertEquals(original, codec.decode(codec.encode(original)))
    }

    @Test
    fun roundTripPreservesFavoritesContext() {
        val original = record(PlaybackContext.Favorites)
        assertEquals(original, codec.decode(codec.encode(original)))
    }

    @Test
    fun roundTripPreservesCustomLibraryId() {
        val original = record(PlaybackContext.Custom("lista-1"))
        assertEquals(original, codec.decode(codec.encode(original)))
    }

    @Test
    fun roundTripPreservesAdHocQueueId() {
        val original = record(PlaybackContext.AdHoc("queue-1"))
        assertEquals(original, codec.decode(codec.encode(original)))
    }

    @Test
    fun roundTripPreservesPositionAndSongFields() {
        val original = record(PlaybackContext.Favorites).copy(position = 1_234L)

        val decoded = codec.decode(codec.encode(original))!!

        assertEquals(1_234L, decoded.position)
        assertEquals(original.id, decoded.id)
        assertEquals(original.title, decoded.title)
        assertEquals(original.uri, decoded.uri)
        assertEquals(original.albumArtUri, decoded.albumArtUri)
        assertEquals(original.duration, decoded.duration)
    }

    @Test
    fun roundTripPreservesSpecialCharacters() {
        val original = record(PlaybackContext.Custom("lista\"1\"\n")).copy(
            title = "Título \"raro\"\n\t\\",
            uri = "content://audio/a b/ñ"
        )

        assertEquals(original, codec.decode(codec.encode(original)))
    }

    @Test
    fun encodeWritesContextFieldsOnlyWhenApplicable() {
        val library = codec.encode(record(PlaybackContext.Library))
        assertTrue(library.contains("\"contextType\":\"library\""))
        assertFalse(library.contains("\"libraryId\""))
        assertFalse(library.contains("\"queueId\""))

        val favorites = codec.encode(record(PlaybackContext.Favorites))
        assertTrue(favorites.contains("\"contextType\":\"favorites\""))
        assertFalse(favorites.contains("\"libraryId\""))

        val custom = codec.encode(record(PlaybackContext.Custom("lista-1")))
        assertTrue(custom.contains("\"contextType\":\"custom\""))
        assertTrue(custom.contains("\"libraryId\":\"lista-1\""))
        assertFalse(custom.contains("\"queueId\""))

        val adHoc = codec.encode(record(PlaybackContext.AdHoc("queue-1")))
        assertTrue(adHoc.contains("\"contextType\":\"adhoc\""))
        assertTrue(adHoc.contains("\"queueId\":\"queue-1\""))
        assertFalse(adHoc.contains("\"libraryId\""))
    }

    @Test
    fun encodeWritesDurationAndPositionAsNumbers() {
        val encoded = codec.encode(record())

        assertTrue(encoded.contains("\"duration\":180000"))
        assertTrue(encoded.contains("\"position\":42000"))
    }

    @Test
    fun legacyDataWithoutContextIsReadAsLibrary() {
        val legacy = """{"id":"content://audio/song-1","title":"Canción",""" +
            """"artist":"Artista","album":"Álbum","duration":180000,""" +
            """"uri":"content://audio/song-1",""" +
            """"artwork":"content://audio/art-1","position":42000}"""

        val decoded = codec.decode(legacy)

        assertEquals(record(PlaybackContext.Library), decoded)
    }

    @Test
    fun legacyDataEscapedByJsonObjectIsDecoded() {
        val legacy = """{"id":"content:\/\/audio\/song-1","title":"Canci\u00f3n",""" +
            """"artist":"Artista","album":"\u00c1lbum","duration":180000,""" +
            """"uri":"content:\/\/audio\/song-1","artwork":"","position":42000}"""

        val decoded = codec.decode(legacy)!!

        assertEquals("content://audio/song-1", decoded.id)
        assertEquals("Canción", decoded.title)
        assertEquals("Álbum", decoded.album)
        assertNull(decoded.albumArtUri)
        assertEquals(PlaybackContext.Library, decoded.context)
    }

    @Test
    fun unknownContextTypeFallsBackToLibrary() {
        val decoded = codec.decode(
            """{"id":"a","uri":"b","contextType":"playlist"}"""
        )!!

        assertEquals(PlaybackContext.Library, decoded.context)
    }

    @Test
    fun nonStringContextTypeFallsBackToLibrary() {
        val decoded = codec.decode(
            """{"id":"a","uri":"b","contextType":7}"""
        )!!

        assertEquals(PlaybackContext.Library, decoded.context)
    }

    @Test
    fun customWithoutLibraryIdFallsBackToLibrary() {
        val decoded = codec.decode(
            """{"id":"a","uri":"b","contextType":"custom"}"""
        )!!

        assertEquals(PlaybackContext.Library, decoded.context)
    }

    @Test
    fun customWithBlankLibraryIdFallsBackToLibrary() {
        val decoded = codec.decode(
            """{"id":"a","uri":"b","contextType":"custom","libraryId":"   "}"""
        )!!

        assertEquals(PlaybackContext.Library, decoded.context)
    }

    @Test
    fun adHocWithoutQueueIdFallsBackToLibrary() {
        val decoded = codec.decode(
            """{"id":"a","uri":"b","contextType":"adhoc"}"""
        )!!

        assertEquals(PlaybackContext.Library, decoded.context)
    }

    @Test
    fun adHocWithBlankQueueIdFallsBackToLibrary() {
        val decoded = codec.decode(
            """{"id":"a","uri":"b","contextType":"adhoc","queueId":""}"""
        )!!

        assertEquals(PlaybackContext.Library, decoded.context)
    }

    @Test
    fun corruptJsonIsRejected() {
        assertNull(codec.decode(""))
        assertNull(codec.decode("{"))
        assertNull(codec.decode("no es json"))
        assertNull(codec.decode("[]"))
    }

    @Test
    fun missingIdOrUriIsRejected() {
        assertNull(codec.decode("""{"uri":"b"}"""))
        assertNull(codec.decode("""{"id":"a"}"""))
        assertNull(codec.decode("""{"id":"a","uri":""}"""))
    }

    @Test
    fun blankIdOrUriIsRejected() {
        assertNull(codec.decode("""{"id":"  ","uri":"b"}"""))
        assertNull(codec.decode("""{"id":"a","uri":"   "}"""))
    }

    @Test
    fun nonStringIdOrUriIsRejected() {
        assertNull(codec.decode("""{"id":1,"uri":"b"}"""))
        assertNull(codec.decode("""{"id":"a","uri":1}"""))
    }

    @Test
    fun incompleteDataUsesSafeDefaults() {
        val decoded = codec.decode("""{"id":"a","uri":"b"}""")!!

        assertEquals("Sin título", decoded.title)
        assertEquals("", decoded.artist)
        assertEquals("", decoded.album)
        assertEquals(0L, decoded.duration)
        assertEquals(0L, decoded.position)
        assertNull(decoded.albumArtUri)
        assertEquals(PlaybackContext.Library, decoded.context)
    }

    @Test
    fun blankTitleUsesDefault() {
        val decoded = codec.decode("""{"id":"a","uri":"b","title":"   "}""")!!

        assertEquals("Sin título", decoded.title)
    }

    @Test
    fun negativeOrInvalidNumbersAreClamped() {
        val negative = codec.decode(
            """{"id":"a","uri":"b","duration":-5,"position":-7}"""
        )!!
        assertEquals(0L, negative.duration)
        assertEquals(0L, negative.position)

        val wrongType = codec.decode(
            """{"id":"a","uri":"b","duration":"180","position":true}"""
        )!!
        assertEquals(0L, wrongType.duration)
        assertEquals(0L, wrongType.position)
    }

    @Test
    fun blankArtworkIsReadAsNull() {
        val decoded = codec.decode("""{"id":"a","uri":"b","artwork":""}""")!!

        assertNull(decoded.albumArtUri)
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val decoded = codec.decode(
            """{"id":"a","uri":"b","contextType":"adhoc","queueId":"q","extra":123}"""
        )!!

        assertEquals(PlaybackContext.AdHoc("q"), decoded.context)
    }
}
