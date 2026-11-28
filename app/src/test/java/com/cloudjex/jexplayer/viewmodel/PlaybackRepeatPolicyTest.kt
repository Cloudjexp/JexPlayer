package com.cloudjex.jexplayer.viewmodel

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackRepeatPolicyTest {

    @Test
    fun offMapsToPlayerRepeatOff() {
        assertEquals(
            Player.REPEAT_MODE_OFF,
            PlaybackRepeatPolicy.toPlayerMode(RepeatMode.OFF)
        )
    }

    @Test
    fun allMapsToPlayerRepeatAll() {
        assertEquals(
            Player.REPEAT_MODE_ALL,
            PlaybackRepeatPolicy.toPlayerMode(RepeatMode.ALL)
        )
    }

    @Test
    fun oneMapsToPlayerRepeatOne() {
        assertEquals(
            Player.REPEAT_MODE_ONE,
            PlaybackRepeatPolicy.toPlayerMode(RepeatMode.ONE)
        )
    }

    @Test
    fun playerModesMapBackToRepeatMode() {
        assertEquals(RepeatMode.OFF, PlaybackRepeatPolicy.fromPlayerMode(Player.REPEAT_MODE_OFF))
        assertEquals(RepeatMode.ALL, PlaybackRepeatPolicy.fromPlayerMode(Player.REPEAT_MODE_ALL))
        assertEquals(RepeatMode.ONE, PlaybackRepeatPolicy.fromPlayerMode(Player.REPEAT_MODE_ONE))
    }

    @Test
    fun unknownPlayerModesFallBackToOff() {
        assertEquals(RepeatMode.OFF, PlaybackRepeatPolicy.fromPlayerMode(-1))
        assertEquals(RepeatMode.OFF, PlaybackRepeatPolicy.fromPlayerMode(Int.MIN_VALUE))
        assertEquals(RepeatMode.OFF, PlaybackRepeatPolicy.fromPlayerMode(Int.MAX_VALUE))
    }

    @Test
    fun everyModeRoundTrips() {
        RepeatMode.entries.forEach { mode ->
            assertEquals(
                mode,
                PlaybackRepeatPolicy.fromPlayerMode(PlaybackRepeatPolicy.toPlayerMode(mode))
            )
        }
    }
}
