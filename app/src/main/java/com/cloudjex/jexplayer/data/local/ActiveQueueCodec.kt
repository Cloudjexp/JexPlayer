package com.cloudjex.jexplayer.data.local

/**
 * Serialización JSON del snapshot de cola activa.
 *
 * Siempre escribe [CURRENT_VERSION]. La lectura es estructural: valida el
 * formato y la versión, pero no comprueba si los IDs existen en la biblioteca.
 */
internal class ActiveQueueCodec {

    fun encode(snapshot: ActiveQueueSnapshot): String {
        val builder = StringBuilder()
        builder.append("{\"version\":").append(CURRENT_VERSION)
        builder.append(",\"queueId\":").append(MiniJson.writeString(snapshot.queueId))
        builder.append(",\"songIds\":[")

        normalizedSongIds(snapshot.songIds).forEachIndexed { index, songId ->
            if (index > 0) builder.append(',')
            builder.append(MiniJson.writeString(songId))
        }

        builder.append("]}")
        return builder.toString()
    }

    fun decode(raw: String): ActiveQueueSnapshot {
        val root = MiniJson.parse(raw) as? Map<*, *>
            ?: throw IllegalArgumentException("La raíz del snapshot no es un objeto")

        val fileVersion = (root["version"] as? Long)?.toInt()
            ?: throw IllegalArgumentException("El snapshot no tiene versión")

        require(fileVersion == CURRENT_VERSION) {
            "Versión de snapshot incompatible: $fileVersion"
        }

        val queueId = root["queueId"] as? String
            ?: throw IllegalArgumentException("Falta el campo 'queueId'")
        require(queueId.isNotBlank()) {
            "El queueId no puede estar vacío"
        }

        val rawSongIds = root["songIds"] as? List<*>
            ?: throw IllegalArgumentException("Falta la lista 'songIds'")
        val songIds = rawSongIds.map { value ->
            value as? String
                ?: throw IllegalArgumentException("'songIds' contiene un valor inválido")
        }

        return ActiveQueueSnapshot(
            queueId = queueId,
            songIds = normalizedSongIds(songIds)
        )
    }

    private fun normalizedSongIds(songIds: List<String>): List<String> =
        songIds
            .filter { it.isNotBlank() }
            .distinct()

    companion object {
        const val CURRENT_VERSION = 1
    }
}
