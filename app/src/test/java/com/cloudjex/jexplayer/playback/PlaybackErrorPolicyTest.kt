package com.cloudjex.jexplayer.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackErrorPolicyTest {

    @Test
    fun ioErrorsAreFileUnavailable() {
        assertEquals(
            PlaybackErrorKind.FILE_UNAVAILABLE,
            PlaybackErrorPolicy.classify("ERROR_CODE_IO_FILE_NOT_FOUND")
        )
        assertEquals(
            PlaybackErrorKind.FILE_UNAVAILABLE,
            PlaybackErrorPolicy.classify("ERROR_CODE_IO_NO_PERMISSION")
        )
        assertEquals(
            PlaybackErrorKind.FILE_UNAVAILABLE,
            PlaybackErrorPolicy.classify("ERROR_CODE_IO_UNSPECIFIED")
        )
    }

    @Test
    fun parsingErrorsAreUnsupportedFormat() {
        assertEquals(
            PlaybackErrorKind.UNSUPPORTED_FORMAT,
            PlaybackErrorPolicy.classify("ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED")
        )
        assertEquals(
            PlaybackErrorKind.UNSUPPORTED_FORMAT,
            PlaybackErrorPolicy.classify("ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED")
        )
    }

    @Test
    fun unsupportedErrorsAreUnsupportedFormat() {
        assertEquals(
            PlaybackErrorKind.UNSUPPORTED_FORMAT,
            PlaybackErrorPolicy.classify("ERROR_CODE_UNSUPPORTED_FORMAT_UNSUPPORTED")
        )
    }

    @Test
    fun decodingErrorsAreDecodingFailures() {
        assertEquals(
            PlaybackErrorKind.DECODING,
            PlaybackErrorPolicy.classify("ERROR_CODE_DECODING_FAILED")
        )
        assertEquals(
            PlaybackErrorKind.DECODING,
            PlaybackErrorPolicy.classify("ERROR_CODE_DECODING_FORMAT_UNSUPPORTED")
        )
    }

    @Test
    fun unknownOrMissingCodeIsUnknown() {
        assertEquals(
            PlaybackErrorKind.UNKNOWN,
            PlaybackErrorPolicy.classify("ERROR_CODE_DRM_LICENSE_EXPIRED")
        )
        assertEquals(PlaybackErrorKind.UNKNOWN, PlaybackErrorPolicy.classify(null))
        assertEquals(PlaybackErrorKind.UNKNOWN, PlaybackErrorPolicy.classify(""))
        assertEquals(PlaybackErrorKind.UNKNOWN, PlaybackErrorPolicy.classify("   "))
    }

    @Test
    fun fromKeepsMediaIdAndErrorCodeForDiagnostics() {
        val error = PlaybackErrorPolicy.from(
            errorCodeName = "ERROR_CODE_DECODING_FAILED",
            mediaId = "content://song/1"
        )

        assertEquals(PlaybackErrorKind.DECODING, error.kind)
        assertEquals("content://song/1", error.mediaId)
        assertEquals("ERROR_CODE_DECODING_FAILED", error.errorCodeName)
    }

    @Test
    fun fromAllowsMissingDiagnosticFields() {
        val error = PlaybackErrorPolicy.from(errorCodeName = null, mediaId = null)

        assertEquals(PlaybackErrorKind.UNKNOWN, error.kind)
        assertNull(error.mediaId)
        assertNull(error.errorCodeName)
    }

    @Test
    fun everyKindHasANonBlankUserMessage() {
        PlaybackErrorKind.entries.forEach { kind ->
            assertTrue("Mensaje vacío para $kind", kind.userMessage.isNotBlank())
        }
    }
}
