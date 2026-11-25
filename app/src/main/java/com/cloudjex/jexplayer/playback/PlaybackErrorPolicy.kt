package com.cloudjex.jexplayer.playback

/** Tipo de fallo de reproducción que la UI puede explicar al usuario. */
enum class PlaybackErrorKind(val userMessage: String) {
    FILE_UNAVAILABLE(
        "No se pudo leer el archivo. Puede haber sido movido o eliminado."
    ),
    UNSUPPORTED_FORMAT(
        "Este formato de audio no es compatible."
    ),
    DECODING(
        "No se pudo decodificar este audio."
    ),
    UNKNOWN(
        "No se pudo reproducir esta canción."
    )
}

/**
 * Estado inmutable de un error de reproducción.
 *
 * No conserva la [androidx.media3.common.PlaybackException] completa: la UI solo
 * necesita el tipo de fallo y, para diagnóstico, el nombre del código de error.
 */
data class PlaybackError(
    val kind: PlaybackErrorKind,
    val mediaId: String? = null,
    val errorCodeName: String? = null
)

/**
 * Clasificación pura de los errores de Media3.
 *
 * Se basa en [androidx.media3.common.PlaybackException.errorCodeName] para no
 * depender de constantes Android ni del runtime de Media3 en las pruebas JVM.
 */
object PlaybackErrorPolicy {

    fun classify(errorCodeName: String?): PlaybackErrorKind {
        val code = errorCodeName?.trim().orEmpty()
        return when {
            code.isEmpty() -> PlaybackErrorKind.UNKNOWN
            code.startsWith("ERROR_CODE_IO") -> PlaybackErrorKind.FILE_UNAVAILABLE
            code.startsWith("ERROR_CODE_PARSING") -> PlaybackErrorKind.UNSUPPORTED_FORMAT
            code.startsWith("ERROR_CODE_UNSUPPORTED") -> PlaybackErrorKind.UNSUPPORTED_FORMAT
            code.startsWith("ERROR_CODE_DECODING") -> PlaybackErrorKind.DECODING
            else -> PlaybackErrorKind.UNKNOWN
        }
    }

    fun from(errorCodeName: String?, mediaId: String?): PlaybackError =
        PlaybackError(
            kind = classify(errorCodeName),
            mediaId = mediaId,
            errorCodeName = errorCodeName
        )
}
