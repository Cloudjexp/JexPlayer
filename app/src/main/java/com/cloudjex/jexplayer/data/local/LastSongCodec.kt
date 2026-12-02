package com.cloudjex.jexplayer.data.local

import com.cloudjex.jexplayer.viewmodel.PlaybackContext

/**
 * Estado de sesión que persiste [LastSongStore].
 *
 * Las URIs viajan como texto para que la serialización no dependa de
 * `android.net.Uri` y pueda probarse en JVM.
 */
internal data class LastSongRecord(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val uri: String,
    val albumArtUri: String?,
    val position: Long,
    val context: PlaybackContext
)

/**
 * Serialización JSON del último estado de reproducción.
 *
 * Compatibilidad:
 * - Los datos de versiones anteriores no tienen `contextType` y se interpretan
 *   como [PlaybackContext.Library], que es el contexto por defecto histórico.
 * - `custom` sin `libraryId` o `adhoc` sin `queueId` degradan a Library: sin
 *   identidad no se puede reconstruir la cola, así que no se inventa una.
 * - Los campos desconocidos se ignoran y los tipos inesperados se tratan como
 *   ausentes.
 *
 * [decode] devuelve `null` solo cuando el texto no es un objeto JSON o faltan
 * `id`/`uri`, porque sin ellos no hay canción que restaurar.
 */
internal class LastSongCodec {

    fun encode(record: LastSongRecord): String {
        val builder = StringBuilder()
        builder.append("{\"id\":").append(MiniJson.writeString(record.id))
        builder.append(",\"title\":").append(MiniJson.writeString(record.title))
        builder.append(",\"artist\":").append(MiniJson.writeString(record.artist))
        builder.append(",\"album\":").append(MiniJson.writeString(record.album))
        builder.append(",\"duration\":").append(record.duration)
        builder.append(",\"uri\":").append(MiniJson.writeString(record.uri))
        builder.append(",\"artwork\":").append(MiniJson.writeString(record.albumArtUri.orEmpty()))
        builder.append(",\"position\":").append(record.position)
        builder.append(",\"contextType\":")
            .append(MiniJson.writeString(PlaybackContext.metadataType(record.context)))

        PlaybackContext.metadataLibraryId(record.context)
            ?.takeIf { it.isNotBlank() }
            ?.let { builder.append(",\"libraryId\":").append(MiniJson.writeString(it)) }

        PlaybackContext.metadataQueueId(record.context)
            ?.takeIf { it.isNotBlank() }
            ?.let { builder.append(",\"queueId\":").append(MiniJson.writeString(it)) }

        builder.append('}')
        return builder.toString()
    }

    fun decode(raw: String): LastSongRecord? {
        val root = runCatching { MiniJson.parse(raw) }.getOrNull() as? Map<*, *>
            ?: return null

        val id = root.text(KEY_ID)?.takeIf { it.isNotBlank() } ?: return null
        val uri = root.text(KEY_URI)?.takeIf { it.isNotBlank() } ?: return null

        return LastSongRecord(
            id = id,
            title = root.text(KEY_TITLE).orEmpty().ifBlank { "Sin título" },
            artist = root.text(KEY_ARTIST).orEmpty(),
            album = root.text(KEY_ALBUM).orEmpty(),
            duration = root.nonNegativeLong(KEY_DURATION),
            uri = uri,
            albumArtUri = root.text(KEY_ARTWORK)?.takeIf { it.isNotBlank() },
            position = root.nonNegativeLong(KEY_POSITION),
            context = PlaybackContext.fromMetadata(
                type = root.text(KEY_CONTEXT_TYPE),
                libraryId = root.text(KEY_LIBRARY_ID),
                queueId = root.text(KEY_QUEUE_ID)
            ) ?: PlaybackContext.Library
        )
    }

    private fun Map<*, *>.text(key: String): String? = this[key] as? String

    private fun Map<*, *>.nonNegativeLong(key: String): Long =
        (this[key] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L

    private companion object {
        const val KEY_ID = "id"
        const val KEY_TITLE = "title"
        const val KEY_ARTIST = "artist"
        const val KEY_ALBUM = "album"
        const val KEY_DURATION = "duration"
        const val KEY_URI = "uri"
        const val KEY_ARTWORK = "artwork"
        const val KEY_POSITION = "position"
        const val KEY_CONTEXT_TYPE = "contextType"
        const val KEY_LIBRARY_ID = "libraryId"
        const val KEY_QUEUE_ID = "queueId"
    }
}
