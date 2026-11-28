package com.cloudjex.jexplayer.viewmodel

import androidx.media3.common.Player

/**
 * Traducción pura entre el modo de repetición de la UI y el de Media3.
 *
 * Repeat ALL se delega al player nativo: así el bucle lo gobierna ExoPlayer,
 * no el ViewModel, y sobrevive cuando el servicio sigue vivo sin Activity.
 */
internal object PlaybackRepeatPolicy {

    fun toPlayerMode(mode: RepeatMode): Int = when (mode) {
        RepeatMode.OFF -> Player.REPEAT_MODE_OFF
        RepeatMode.ALL -> Player.REPEAT_MODE_ALL
        RepeatMode.ONE -> Player.REPEAT_MODE_ONE
    }

    fun fromPlayerMode(playerMode: Int): RepeatMode = when (playerMode) {
        Player.REPEAT_MODE_ALL -> RepeatMode.ALL
        Player.REPEAT_MODE_ONE -> RepeatMode.ONE
        else -> RepeatMode.OFF
    }
}
