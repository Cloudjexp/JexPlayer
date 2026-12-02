package com.cloudjex.jexplayer.data.local

import android.content.Context
import android.net.Uri
import com.cloudjex.jexplayer.data.model.Song
import com.cloudjex.jexplayer.viewmodel.PlaybackContext

/**
 * Persiste el estado visual mínimo necesario para reconstruir el mini
 * reproductor, incluido el contexto de reproducción que lo originó.
 *
 * La lectura tolera datos de versiones anteriores sin contexto (se interpretan
 * como [PlaybackContext.Library]) y campos incompletos o inválidos.
 */
class LastSongStore(context: Context) {
    private val preferences = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
    private val codec = LastSongCodec()

    data class State(
        val song: Song,
        val position: Long,
        val context: PlaybackContext
    )

    fun load(): State? = runCatching {
        val record = codec.decode(preferences.getString(KEY_SONG, null) ?: return null)
            ?: return null
        State(
            song = Song(
                id = record.id,
                title = record.title,
                artist = record.artist,
                album = record.album,
                duration = record.duration,
                uri = Uri.parse(record.uri),
                albumArtUri = record.albumArtUri?.let(Uri::parse)
            ),
            position = record.position,
            context = record.context
        )
    }.getOrNull()

    /**
     * [context] no tiene valor por defecto a propósito: cada punto de guardado
     * debe indicar el contexto real para no sobrescribir el persistido con
     * Library por descuido.
     */
    fun save(song: Song, position: Long, context: PlaybackContext) {
        preferences.edit().putString(
            KEY_SONG,
            codec.encode(
                LastSongRecord(
                    id = song.id,
                    title = song.title,
                    artist = song.artist,
                    album = song.album,
                    duration = song.duration,
                    uri = song.uri.toString(),
                    albumArtUri = song.albumArtUri?.toString(),
                    position = position.coerceAtLeast(0L),
                    context = context
                )
            )
        ).apply()
    }

    fun clear() = preferences.edit().remove(KEY_SONG).apply()

    private companion object {
        const val NAME = "jexplayer_last_song"
        const val KEY_SONG = "song"
    }
}
