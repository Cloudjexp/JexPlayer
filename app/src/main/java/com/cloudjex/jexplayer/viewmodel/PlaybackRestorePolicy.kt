package com.cloudjex.jexplayer.viewmodel

import com.cloudjex.jexplayer.data.local.ActiveQueueSnapshot

/** Returns the explicit timeline index for a media id, or -1 when it is absent. */
internal fun findMediaIdIndex(mediaIds: List<String>, mediaId: String): Int =
    mediaIds.indexOfFirst { it == mediaId }

/**
 * Sesión persistida por `LastSongStore`, sin tipos Android.
 *
 * Es un DTO de entrada: el coordinador traduce `LastSongStore.State` a esta
 * forma para que la política siga siendo JVM pura.
 */
internal data class PersistedPlaybackSession(
    val context: PlaybackContext,
    val songId: String,
    val positionMs: Long
)

/** Decisión de restauración que debe aplicar el coordinador. */
internal sealed interface PlaybackRestoreDecision {

    /** Faltan datos (biblioteca, favoritos, listas): reintentar en el próximo hito. */
    data object Wait : PlaybackRestoreDecision

    /** Hay una sesión viva de Media3: el estado persistido no debe pisarla. */
    data object AlreadyRestored : PlaybackRestoreDecision

    /**
     * Hay información suficiente para reconstruir la cola.
     *
     * [songIds] es la cola ya materializada y filtrada, en su orden original;
     * [songIndex] apunta a la canción que debe quedar seleccionada y
     * [positionMs] ya está validada contra la duración conocida.
     */
    data class Restore(
        val context: PlaybackContext,
        val songIds: List<String>,
        val songIndex: Int,
        val positionMs: Long
    ) : PlaybackRestoreDecision

    /** No queda nada recuperable: el coordinador debe limpiar la sesión. */
    data object ClearSession : PlaybackRestoreDecision
}

/**
 * Decide cómo restaurar la reproducción tras la muerte del proceso.
 *
 * Reglas:
 * - Una sesión viva de Media3 gana siempre al estado persistido.
 * - Sin sesión persistida, o con una cola materializada vacía, no hay nada
 *   recuperable.
 * - `Library` se reconstruye con la biblioteca visible; `Favorites` y `Custom`
 *   esperan a que sus datos estén cargados.
 * - Una lista `Custom` inexistente degrada a `Library`.
 * - `AdHoc` exige un snapshot con el mismo `queueId` y al menos un ID; si no lo
 *   hay, degrada a `Library` en lugar de resucitar la cola anterior.
 * - Los IDs ausentes de la biblioteca se filtran conservando el orden de los
 *   restantes; los duplicados desaparecen.
 * - Si la canción persistida sigue en la cola se conserva; si no, se elige la
 *   primera y la posición vuelve a cero.
 * - La posición se valida contra la duración que conoce la biblioteca, nunca
 *   contra una duración persistida.
 *
 * La función es pura: no lee, no escribe y no modifica el snapshot recibido.
 */
internal object PlaybackRestorePolicy {

    fun resolve(
        session: PersistedPlaybackSession?,
        snapshot: ActiveQueueSnapshot?,
        librarySongIds: List<String>,
        libraryDurationsMs: Map<String, Long>,
        favoriteIds: Set<String>,
        customLibrarySongIds: Map<String, List<String>>,
        libraryReady: Boolean,
        favoritesReady: Boolean,
        customLibrariesReady: Boolean,
        liveSessionActive: Boolean
    ): PlaybackRestoreDecision {
        if (liveSessionActive) return PlaybackRestoreDecision.AlreadyRestored
        if (session == null) return PlaybackRestoreDecision.ClearSession
        if (!libraryReady) return PlaybackRestoreDecision.Wait

        val context = when (val stored = session.context) {
            PlaybackContext.Library -> PlaybackContext.Library

            PlaybackContext.Favorites -> {
                if (!favoritesReady) return PlaybackRestoreDecision.Wait
                PlaybackContext.Favorites
            }

            is PlaybackContext.Custom -> {
                if (!customLibrariesReady) return PlaybackRestoreDecision.Wait
                if (stored.libraryId in customLibrarySongIds) {
                    stored
                } else {
                    PlaybackContext.Library
                }
            }

            is PlaybackContext.AdHoc -> {
                val snapshotMatches = snapshot != null &&
                    snapshot.queueId == stored.queueId &&
                    snapshot.songIds.isNotEmpty()
                if (snapshotMatches) stored else PlaybackContext.Library
            }
        }

        // Solo se usa cuando el contexto sigue siendo AdHoc, y en ese caso el
        // snapshot ya se validó arriba.
        val adHocSongIds =
            if (context is PlaybackContext.AdHoc) snapshot?.songIds.orEmpty() else emptyList()

        val songIds = PlaybackQueue.idsFor(
            context = context,
            libraryIds = librarySongIds,
            favoriteIds = favoriteIds,
            customLibrarySongIds = (context as? PlaybackContext.Custom)
                ?.let { customLibrarySongIds[it.libraryId] }
                .orEmpty(),
            adHocSongIds = adHocSongIds
        )
        if (songIds.isEmpty()) return PlaybackRestoreDecision.ClearSession

        // En arranque en frío no hay índice previo: se persiste el mediaId, no
        // la posición. Si la canción desapareció se empieza por la primera.
        val songIndex = PlaybackQueue.resolveIndexAfterChange(
            ids = songIds,
            currentId = session.songId,
            previousIndex = 0
        )
        val targetId = songIds[songIndex]
        val positionMs = if (targetId == session.songId) {
            validatedPosition(
                positionMs = session.positionMs,
                durationMs = libraryDurationsMs[targetId] ?: 0L
            )
        } else {
            0L
        }

        return PlaybackRestoreDecision.Restore(
            context = context,
            songIds = songIds,
            songIndex = songIndex,
            positionMs = positionMs
        )
    }

    /**
     * Reanudar en el último instante no reproduce nada, así que una posición
     * que alcanza o supera la duración conocida se reinicia. Si la biblioteca
     * no conoce la duración no hay cota que aplicar y se conserva la posición.
     */
    private fun validatedPosition(positionMs: Long, durationMs: Long): Long = when {
        positionMs <= 0L -> 0L
        durationMs <= 0L -> positionMs
        positionMs >= durationMs -> 0L
        else -> positionMs
    }
}
