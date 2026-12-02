package com.cloudjex.jexplayer.viewmodel

import com.cloudjex.jexplayer.data.local.ActiveQueueSnapshot

/** Acción de persistencia que debe aplicar el ViewModel al iniciar una cola. */
internal sealed interface QueuePersistenceAction {
    data object None : QueuePersistenceAction
    data class Save(val snapshot: ActiveQueueSnapshot) : QueuePersistenceAction
    data object Clear : QueuePersistenceAction
}

/** Resultado puro de decidir cómo iniciar una reproducción. */
internal sealed interface QueueStartDecision {
    data class Start(
        val context: PlaybackContext,
        val snapshot: ActiveQueueSnapshot?,
        val persistence: QueuePersistenceAction
    ) : QueueStartDecision

    /** La canción solicitada no pertenece al snapshot AdHoc normalizado. */
    data object SongNotInQueue : QueueStartDecision
}

/**
 * Decide si una cola solicitada es `Library`, `Favorites`, `Custom` o AdHoc.
 *
 * Reglas:
 * - Solo `Library` puede convertirse en AdHoc.
 * - Una cola `Library` cuyos IDs y orden coinciden con la biblioteca visible
 *   sigue siendo `Library`.
 * - Si coincide con el snapshot AdHoc activo, se reutiliza su `queueId`.
 * - Si no coincide, se genera un `queueId` nuevo y se guarda el snapshot.
 * - Al abandonar un AdHoc se solicita `Clear`.
 * - La canción solicitada debe pertenecer a los IDs normalizados del snapshot
 *   AdHoc; si no, se rechaza sin cambiar de cola.
 */
internal object QueueStartPolicy {

    fun resolve(
        requestedContext: PlaybackContext,
        requestedSongId: String,
        requestedSongIds: List<String>?,
        librarySongIds: List<String>,
        currentContext: PlaybackContext,
        currentSnapshot: ActiveQueueSnapshot?,
        newQueueId: () -> String
    ): QueueStartDecision {
        val normalizedLibraryIds = normalize(librarySongIds)
        val normalizedRequestedIds = requestedSongIds?.let(::normalize)

        return when (requestedContext) {
            PlaybackContext.Library -> {
                if (normalizedRequestedIds == null ||
                    normalizedRequestedIds == normalizedLibraryIds
                ) {
                    derivableDecision(
                        context = PlaybackContext.Library,
                        currentContext = currentContext,
                        currentSnapshot = currentSnapshot
                    )
                } else {
                    if (requestedSongId !in normalizedRequestedIds) {
                        return QueueStartDecision.SongNotInQueue
                    }

                    val reusable = reusableAdHoc(
                        currentContext = currentContext,
                        currentSnapshot = currentSnapshot,
                        requestedIds = normalizedRequestedIds
                    )
                    if (reusable != null) {
                        QueueStartDecision.Start(
                            context = reusable.first,
                            snapshot = reusable.second,
                            persistence = persistenceForReusedSnapshot(
                                currentSnapshot = currentSnapshot,
                                reusedSnapshot = reusable.second
                            )
                        )
                    } else {
                        val queueId = newQueueId()
                        val snapshot = ActiveQueueSnapshot(
                            queueId = queueId,
                            songIds = normalizedRequestedIds
                        )
                        QueueStartDecision.Start(
                            context = PlaybackContext.AdHoc(queueId),
                            snapshot = snapshot,
                            persistence = QueuePersistenceAction.Save(snapshot)
                        )
                    }
                }
            }

            PlaybackContext.Favorites,
            is PlaybackContext.Custom -> derivableDecision(
                context = requestedContext,
                currentContext = currentContext,
                currentSnapshot = currentSnapshot
            )

            is PlaybackContext.AdHoc -> {
                val currentIds = currentSnapshot
                    ?.takeIf {
                        currentContext == requestedContext &&
                            it.queueId == requestedContext.queueId
                    }
                    ?.songIds
                    ?.let(::normalize)

                val songIds = normalizedRequestedIds ?: currentIds.orEmpty()
                if (requestedSongId !in songIds) {
                    return QueueStartDecision.SongNotInQueue
                }

                val snapshot = ActiveQueueSnapshot(
                    queueId = requestedContext.queueId,
                    songIds = songIds
                )
                QueueStartDecision.Start(
                    context = requestedContext,
                    snapshot = snapshot,
                    persistence = if (snapshot == currentSnapshot) {
                        QueuePersistenceAction.None
                    } else {
                        QueuePersistenceAction.Save(snapshot)
                    }
                )
            }
        }
    }

    private fun derivableDecision(
        context: PlaybackContext,
        currentContext: PlaybackContext,
        currentSnapshot: ActiveQueueSnapshot?
    ): QueueStartDecision.Start {
        val wasAdHoc = currentContext is PlaybackContext.AdHoc || currentSnapshot != null
        return QueueStartDecision.Start(
            context = context,
            snapshot = null,
            persistence = if (wasAdHoc) {
                QueuePersistenceAction.Clear
            } else {
                QueuePersistenceAction.None
            }
        )
    }

    private fun reusableAdHoc(
        currentContext: PlaybackContext,
        currentSnapshot: ActiveQueueSnapshot?,
        requestedIds: List<String>
    ): Pair<PlaybackContext.AdHoc, ActiveQueueSnapshot>? {
        val adHoc = currentContext as? PlaybackContext.AdHoc ?: return null
        val snapshot = currentSnapshot ?: return null
        if (snapshot.queueId != adHoc.queueId) return null

        val normalizedCurrentIds = normalize(snapshot.songIds)
        if (normalizedCurrentIds != requestedIds) return null

        return adHoc to snapshot.copy(songIds = normalizedCurrentIds)
    }

    private fun persistenceForReusedSnapshot(
        currentSnapshot: ActiveQueueSnapshot?,
        reusedSnapshot: ActiveQueueSnapshot
    ): QueuePersistenceAction =
        if (currentSnapshot == reusedSnapshot) {
            QueuePersistenceAction.None
        } else {
            QueuePersistenceAction.Save(reusedSnapshot)
        }

    private fun normalize(songIds: List<String>): List<String> =
        songIds
            .filter { it.isNotBlank() }
            .distinct()
}

/**
 * Elige el snapshot al adoptar una sesión AdHoc viva.
 *
 * Si el store contiene el mismo [queueId], se conserva entero, incluidos los
 * IDs que ya no estén disponibles. En caso contrario se usa el respaldo de los
 * `mediaId` del controller. Esta función nunca escribe en el store.
 */
internal fun resolveRestoredAdHocSnapshot(
    stored: ActiveQueueSnapshot?,
    queueId: String,
    controllerMediaIds: List<String>
): ActiveQueueSnapshot =
    stored?.takeIf { it.queueId == queueId }
        ?: ActiveQueueSnapshot(queueId = queueId, songIds = controllerMediaIds)

/**
 * Generación monotónica para descartar operaciones de persistencia obsoletas.
 * Solo el token más reciente es válido.
 */
internal class QueuePersistenceGate {
    private var generation = 0L

    fun next(): Long = ++generation

    fun isCurrent(token: Long): Boolean = token == generation
}

