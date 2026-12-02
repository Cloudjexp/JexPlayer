package com.cloudjex.jexplayer.viewmodel

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.cloudjex.jexplayer.data.local.ActiveQueueSnapshot
import com.cloudjex.jexplayer.data.local.ActiveQueueStore
import com.cloudjex.jexplayer.data.local.AlbumArtStore
import com.cloudjex.jexplayer.data.local.AppearancePreferenceStore
import com.cloudjex.jexplayer.data.local.CustomLibrariesStore
import com.cloudjex.jexplayer.data.local.LibrarySortPreferenceStore
import com.cloudjex.jexplayer.data.local.LibraryCache
import com.cloudjex.jexplayer.data.local.LastSongStore
import com.cloudjex.jexplayer.data.local.ListeningChunk
import com.cloudjex.jexplayer.data.local.ListeningTracker
import com.cloudjex.jexplayer.data.local.PlaybackHistoryStore
import com.cloudjex.jexplayer.data.local.PlaybackStatsStore
import com.cloudjex.jexplayer.data.local.ScrobbleRule
import com.cloudjex.jexplayer.data.local.LyricsSettingsStore
import com.cloudjex.jexplayer.data.local.ScreenPreferenceStore
import com.cloudjex.jexplayer.data.lyrics.LyricsDocument
import com.cloudjex.jexplayer.data.lyrics.LyricsLoadState
import com.cloudjex.jexplayer.data.lyrics.LyricsMatcher
import com.cloudjex.jexplayer.data.lyrics.LyricsRepository
import com.cloudjex.jexplayer.data.lyrics.LyricsSidecar
import com.cloudjex.jexplayer.data.lyrics.LyricsSource
import com.cloudjex.jexplayer.data.model.AudioTags
import com.cloudjex.jexplayer.data.model.LyricsSettings
import com.cloudjex.jexplayer.data.model.AudioTechnicalInfo
import com.cloudjex.jexplayer.data.model.SongAudioTechnicalInfo
import com.cloudjex.jexplayer.data.model.AppearanceTheme
import com.cloudjex.jexplayer.data.model.AppearanceAccent
import com.cloudjex.jexplayer.data.model.CachedSong
import com.cloudjex.jexplayer.data.model.CustomLibrary
import com.cloudjex.jexplayer.data.model.CustomLibraryEditResult
import com.cloudjex.jexplayer.data.model.CustomLibraryNameError
import com.cloudjex.jexplayer.data.model.CustomLibraryRules
import com.cloudjex.jexplayer.data.model.LibrarySortDirection
import com.cloudjex.jexplayer.data.model.LibrarySortField
import com.cloudjex.jexplayer.data.model.LibrarySortSettings
import com.cloudjex.jexplayer.data.model.LibrarySongSorter
import com.cloudjex.jexplayer.data.model.MusicFolder
import com.cloudjex.jexplayer.data.model.Song
import com.cloudjex.jexplayer.data.model.toSong
import com.cloudjex.jexplayer.data.repository.FolderRepository
import com.cloudjex.jexplayer.data.repository.SafMusicScanner
import com.cloudjex.jexplayer.data.repository.ScanOutcome
import com.cloudjex.jexplayer.playback.PlaybackError
import com.cloudjex.jexplayer.playback.PlaybackErrorPolicy
import com.cloudjex.jexplayer.playback.PlaybackService
import com.cloudjex.jexplayer.ui.player.FlacInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import com.cloudjex.jexplayer.data.local.FavoritesStore
import com.cloudjex.jexplayer.data.update.CheckResult
import com.cloudjex.jexplayer.data.update.GithubReleaseClient
import com.cloudjex.jexplayer.data.update.InAppUpdateState
import com.cloudjex.jexplayer.data.update.UpdateChecker
import com.cloudjex.jexplayer.data.update.copyWithProgress
import com.cloudjex.jexplayer.data.update.updateCheckStore
import com.cloudjex.jexplayer.BuildConfig

private const val UPDATE_APK_PREFIX = "JexPlayer-update-"
private const val PROGRESS_STEP_BYTES = 256L * 1024
private const val MAX_REDIRECTS = 5

/** Cada 10 s se vuelca el tiempo escuchado acumulado al almacén de estadísticas. */
private const val LISTENING_FLUSH_INTERVAL_MS = 10_000L

/** Ventana para no contar dos veces el inicio de una canción (playSong + Media3). */
private const val PLAY_DEDUPE_WINDOW_MS = 2_000L



enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

enum class AudioTagsLoadState {
    IDLE,
    LOADING,
    LOADED,
    ERROR
}

class MusicViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val folderRepository = FolderRepository(appContext)
    private val albumArtStore = AlbumArtStore.from(appContext)
    private val scanner = SafMusicScanner(appContext, albumArtStore)
    private val libraryCache = LibraryCache.from(appContext)
    private val librarySortPreferences = LibrarySortPreferenceStore.from(appContext)
    private val screenPreferences = ScreenPreferenceStore.from(appContext)
    private val appearancePreferences =
        AppearancePreferenceStore.from(appContext)
    private val lyricsSettingsStore = LyricsSettingsStore.from(appContext)
    private val lyricsRepository = LyricsRepository(appContext)
    private val updateChecker = UpdateChecker(
        client = GithubReleaseClient(),
        store = updateCheckStore(appContext),
        installedVersion = BuildConfig.VERSION_NAME
    )

    private val favoritesStore = FavoritesStore.from(appContext)
    private val customLibrariesStore = CustomLibrariesStore.from(appContext)
    private val customLibrariesSaveMutex = Mutex()
    private val lastSongStore = LastSongStore(appContext)
    private val playbackHistoryStore = PlaybackHistoryStore.from(appContext)
    private val playbackStatsStore = PlaybackStatsStore.from(appContext)
    private val listeningTracker = ListeningTracker()

    /** Inicio ya contado por [playSong]; Media3 emitirá el mismo cambio después. */
    private var pendingStatsPlay: Pair<String, Long>? = null

    /**
     * Reproducción pendiente de contar. Solo se confirma cuando se han escuchado
     * la mitad de la canción o 4 minutos (lo que antes), como en last.fm.
     */
    private data class PendingScrobble(val songId: String, val thresholdMs: Long)
    private var pendingScrobble: PendingScrobble? = null

    private val restoredLastSong = lastSongStore.load()
    private var scanJob: Job? = null
    private var downloadJob: Job? = null
    private var downloadApkFile: File? = null

    /** Solo para desbloquear la I/O desde [cancelInAppDownload]; el dueño real es la corrutina. */
    private val activeConnection = AtomicReference<Pair<Int, HttpURLConnection?>>(Pair(0, null))

    @Volatile
    private var downloadAttempt = 0
    private var userChangedScreen = false
    private var audioTagsJob: Job? = null
    @Volatile
    private var audioTagsRequestId = 0L
    private var audioTagsRequestedSongId: String? = null
    private var lyricsJob: Job? = null
    private var lyricsRequestId = 0L
    private var lyricsSongId: String? = null
    private var lyricsSidecarsByFolder: Map<String, List<LyricsSidecar>> = emptyMap()
    private var lyricsSidecars: List<LyricsSidecar> = emptyList()
    private val audioTechnicalInfoCache = ConcurrentHashMap<String, AudioTechnicalInfo>()
    private var playbackRestored = false
    private var playbackContext: PlaybackContext = PlaybackContext.Library
    private val activeQueueStore = ActiveQueueStore.from(appContext)
    private var adHocSnapshot: ActiveQueueSnapshot? = null
    private var adHocSnapshotLoading = false
    private var adHocSnapshotLoadJob: Job? = null

    /**
     * Snapshot leído para la sesión persistida (arranque en frío). Es
     * independiente de [adHocSnapshot], que pertenece a la adopción de una
     * sesión viva, para que ambas cargas no se pisen.
     */
    private var restoredSnapshot: ActiveQueueSnapshot? = null

    /** `queueId` cuya lectura ya terminó; `null` si todavía no se intentó. */
    private var restoredSnapshotFor: String? = null

    /** Lectura en curso; evita cargas duplicadas. */
    private var restoredSnapshotJob: Job? = null

    private val queuePersistenceMutex = Mutex()
    private val queuePersistenceGate = QueuePersistenceGate()

    /**
     * `true` si la última operación de persistencia de cola falló. C4 debe
     * tratar el snapshot persistido como potencialmente obsoleto.
     */
    private var queuePersistenceFailed = false

    internal val hasQueuePersistenceFailed: Boolean
        get() = queuePersistenceFailed

    /**
     * Caché en disco tal como la conoce el ViewModel. El flujo espejo permite
     * derivar "Añadido recientemente" sin exponer ni duplicar la caché.
     */
    private val cachedEntriesFlow = MutableStateFlow<List<CachedSong>>(emptyList())
    private var cachedEntries: List<CachedSong> = emptyList()
        set(value) {
            field = value
            cachedEntriesFlow.value = value
        }
    private var cacheLoaded = false
    private var libraryScanCompleted = false
    private var libraryQueueReady = false
    private var canonicalSongs: List<Song> = emptyList()
    private var librarySortJob: Job? = null

    private val playerListener = object : Player.Listener {

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _isPlaying.value = isPlaying
            if (!isPlaying) {
                // Un error deja de reproducir, pero no es una escucha completada.
                val playbackFailed =
                    _playbackError.value != null || controller?.playerError != null
                if (!playbackFailed) {
                    maybeCommitScrobble()
                    flushListening(listeningTracker.take())
                }
            }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _isShuffleEnabled.value = shuffleModeEnabled
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _repeatMode.value = PlaybackRepeatPolicy.fromPlayerMode(repeatMode)
        }

        override fun onPlayerError(error: PlaybackException) {
            val connected = controller ?: return
            // Si ya se inició otra pista, el estado ya no es el IDLE del fallo:
            // evita mostrar un error viejo sobre la canción nueva.
            if (connected.playbackState != Player.STATE_IDLE) return

            _playbackError.value = PlaybackErrorPolicy.from(
                errorCodeName = error.errorCodeName,
                mediaId = connected.currentMediaItem?.mediaId ?: _currentSongId.value
            )
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val songId = mediaItem?.mediaId ?: return
            val songChanged = songId != _currentSongId.value
            if (songChanged) {
                _playbackError.value = null
            }
            flushListening(listeningTracker.switchTo(songId, 0L))
            _currentSongId.value = songId
            _currentPosition.value = 0L
            (activeQueueSongs().find { it.id == songId }
                ?: _songs.value.find { it.id == songId }
                ?: mediaItem?.toSongFallback())?.let { song ->
                _restoredSong.value = song
                lastSongStore.save(song, 0L, playbackContext)
                _duration.value = song.duration
                registerPlayStart(song.id, song.duration)
                // Los tags se cargan solos en cada cambio de canción, así están
                // disponibles en cualquier pantalla sin que la UI lo pida.
                cargarAudioTags(song)
            }
        }
    }

    private val controllerFuture = MediaController.Builder(
        application.applicationContext,
        SessionToken(application, ComponentName(application, PlaybackService::class.java))
    ).buildAsync()

    private var controller: MediaController? = null

    private var pendingAction: ((MediaController) -> Unit)? = null
    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()

    /** `false` hasta que la caché publica su primera lista real de canciones. */
    private val _isLibraryInitialized = MutableStateFlow(false)
    val isLibraryInitialized: StateFlow<Boolean> = _isLibraryInitialized.asStateFlow()

    /** Proyección sin tipos Android de la biblioteca visible; base del panel. */
    val songEntries: StateFlow<List<SongEntry>> =
        _songs.map { songs -> songs.map { it.toEntry() } }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Agrupaciones del panel, calculadas fuera del hilo principal. */
    val albumGroups: StateFlow<List<AlbumGroup>> =
        songEntries.map { entries -> groupAlbumsFor(entries) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val artistGroups: StateFlow<List<ArtistGroup>> =
        songEntries.map { entries -> groupArtistsFor(entries) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Historial de reproducción, más reciente primero. */
    val recentlyPlayed: StateFlow<List<DashboardMediaItem>> =
        combine(playbackHistoryStore.entries, songEntries) { entries, songs ->
            recentlyPlayedItems(entries, songs.associateBy { it.id })
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Ordenado por fecha de modificación del archivo, no por incorporación real. */
    val recentlyAdded: StateFlow<List<CachedSong>> =
        cachedEntriesFlow
            .map { entries -> recentlyAddedSongs(entries) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** `null` mientras la biblioteca se restaura: evita mostrar ceros falsos. */
    val libraryStats: StateFlow<LibraryStats?> =
        combine(songEntries, _isLibraryInitialized) { entries, initialized ->
            if (initialized) libraryStatsFor(entries) else null
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * Rankings semanales e históricos. Se derivan del registro propio de
     * estadísticas; mientras la biblioteca se restaura se publica `null` para
     * no mostrar listas vacías engañosas.
     */
    val dashboardRankings: StateFlow<DashboardRankings?> =
        combine(
            playbackStatsStore.snapshot,
            songEntries,
            _isLibraryInitialized
        ) { snapshot, entries, initialized ->
            if (initialized) rankingsFor(snapshot, entries) else null
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Listas completas (incluidas las de 0 escuchas) para el detalle de estadísticas. */
    val fullDashboardRankings: StateFlow<FullDashboardRankings?> =
        combine(
            playbackStatsStore.snapshot,
            songEntries,
            _isLibraryInitialized
        ) { snapshot, entries, initialized ->
            if (initialized) fullRankingsFor(snapshot, entries) else null
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Días, géneros y ánimo estimado para cada periodo del panel. */
    val listeningInsights: StateFlow<AllListeningInsights?> =
        combine(
            playbackStatsStore.snapshot,
            songEntries,
            _isLibraryInitialized
        ) { snapshot, entries, initialized ->
            if (initialized) allListeningInsights(snapshot, entries) else null
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _librarySortSettings = MutableStateFlow(LibrarySortSettings())
    val librarySortSettings: StateFlow<LibrarySortSettings> =
        _librarySortSettings.asStateFlow()

    private val _currentSongId = MutableStateFlow(restoredLastSong?.song?.id)
    val currentSongId: StateFlow<String?> = _currentSongId.asStateFlow()

    private val _restoredSong = MutableStateFlow(restoredLastSong?.song)
    val restoredSong: StateFlow<Song?> = _restoredSong.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    /** Error de reproducción activo; `null` significa que no hay error pendiente. */
    private val _playbackError = MutableStateFlow<PlaybackError?>(null)
    val playbackError: StateFlow<PlaybackError?> = _playbackError.asStateFlow()

    private val _currentPosition = MutableStateFlow(restoredLastSong?.position ?: 0L)
    val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()

    private val _duration = MutableStateFlow(restoredLastSong?.song?.duration ?: 0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()

    private val _isShuffleEnabled = MutableStateFlow(false)
    val isShuffleEnabled: StateFlow<Boolean> = _isShuffleEnabled.asStateFlow()

    private val _repeatMode = MutableStateFlow(RepeatMode.OFF)
    val repeatMode: StateFlow<RepeatMode> = _repeatMode.asStateFlow()

    private val _folders = MutableStateFlow<List<MusicFolder>>(emptyList())
    val folders: StateFlow<List<MusicFolder>> = _folders.asStateFlow()

    private val _favoriteIds =
        MutableStateFlow<Set<String>>(emptySet())

    val favoriteIds: StateFlow<Set<String>> =
        _favoriteIds.asStateFlow()

    /**
     * `false` hasta que el flujo de favoritos emite su primer valor real.
     * Solo se usa en el hilo principal: la restauración no debe materializar
     * una cola de Favoritos con el conjunto todavía vacío.
     */
    private var favoritesReady = false

    private val _customLibraries =
        MutableStateFlow<List<CustomLibrary>>(emptyList())
    val customLibraries: StateFlow<List<CustomLibrary>> =
        _customLibraries.asStateFlow()

    private val _customLibrariesReady = MutableStateFlow(false)
    val customLibrariesReady: StateFlow<Boolean> =
        _customLibrariesReady.asStateFlow()

    private val _libraryMessage = MutableStateFlow<String?>(null)
    val libraryMessage: StateFlow<String?> =
        _libraryMessage.asStateFlow()

    private val _revokedFolderUris = MutableStateFlow<Set<String>>(emptySet())
    val revokedFolderUris: StateFlow<Set<String>> = _revokedFolderUris.asStateFlow()

    private val _folderMessage = MutableStateFlow<String?>(null)
    val folderMessage: StateFlow<String?> = _folderMessage.asStateFlow()

    private val _inAppUpdate = MutableStateFlow<InAppUpdateState>(InAppUpdateState.Idle)
    val inAppUpdate: StateFlow<InAppUpdateState> = _inAppUpdate.asStateFlow()
    private val _isCheckingUpdates = MutableStateFlow(false)
    val isCheckingUpdates: StateFlow<Boolean> = _isCheckingUpdates.asStateFlow()
    private val _updateMessage = MutableStateFlow<String?>(null)
    val updateMessage: StateFlow<String?> = _updateMessage.asStateFlow()

    private val _audioTags = MutableStateFlow<AudioTags?>(null)
    val audioTags: StateFlow<AudioTags?> = _audioTags.asStateFlow()

    private val _audioTagsLoadState = MutableStateFlow(AudioTagsLoadState.IDLE)
    val audioTagsLoadState: StateFlow<AudioTagsLoadState> = _audioTagsLoadState.asStateFlow()

    private val _lyricsDocument = MutableStateFlow<LyricsDocument?>(null)
    val lyricsDocument: StateFlow<LyricsDocument?> = _lyricsDocument.asStateFlow()

    private val _lyricsSources = MutableStateFlow<List<LyricsSource>>(emptyList())
    val lyricsSources: StateFlow<List<LyricsSource>> = _lyricsSources.asStateFlow()

    private val _selectedLyricsSourceId = MutableStateFlow<String?>(null)
    val selectedLyricsSourceId: StateFlow<String?> =
        _selectedLyricsSourceId.asStateFlow()

    private val _lyricsLoadState = MutableStateFlow(LyricsLoadState.IDLE)
    val lyricsLoadState: StateFlow<LyricsLoadState> = _lyricsLoadState.asStateFlow()

    private val _lyricsSettings = MutableStateFlow(lyricsSettingsStore.loadSettings())
    val lyricsSettings: StateFlow<LyricsSettings> = _lyricsSettings.asStateFlow()

    private val _currentSongAudioTechnicalInfo = MutableStateFlow<SongAudioTechnicalInfo?>(null)
    val currentSongAudioTechnicalInfo: StateFlow<SongAudioTechnicalInfo?> =
        _currentSongAudioTechnicalInfo.asStateFlow()

    /**
     * `true` = reproductor, `false` = biblioteca, `null` = preferencia aún sin
     * resolver. La UI no dibuja ninguna de las dos pantallas hasta que deja de
     * ser `null`, así el destino restaurado aparece desde el primer render.
     */
    private val _showPlayer = MutableStateFlow<Boolean?>(null)
    val showPlayer: StateFlow<Boolean?> = _showPlayer.asStateFlow()

    private val _selectedAppearanceTheme = MutableStateFlow<AppearanceTheme?>(null)
    val selectedAppearanceTheme: StateFlow<AppearanceTheme?> =
        _selectedAppearanceTheme.asStateFlow()

    private val _selectedAppearanceAccent = MutableStateFlow(AppearanceAccent.default)
    val selectedAppearanceAccent: StateFlow<AppearanceAccent> =
        _selectedAppearanceAccent.asStateFlow()

    /** Caché en memoria por canción para no releer el archivo en cada visita. */
    private val audioTagsCache = mutableMapOf<String, AudioTags?>()

    init {
        // Preferencias que el primer frame necesita para no parpadear: tema,
        // acento, pantalla destino y orden de la biblioteca. Son archivos
        // DataStore diminutos leídos una sola vez: resolverlos aquí elimina el
        // círculo de carga centrado, el doble ordenamiento del arranque y la
        // carrera entre la publicación de la caché y el ajuste de orden. El
        // splash del sistema cubre esta espera de pocos milisegundos.
        runBlocking {
            _selectedAppearanceTheme.value = try {
                appearancePreferences.selectedTheme.first()
            } catch (_: IOException) {
                AppearanceTheme.default
            }
            _selectedAppearanceAccent.value = try {
                appearancePreferences.selectedAccent.first()
            } catch (_: IOException) {
                AppearanceAccent.default
            }
            _showPlayer.value = try {
                screenPreferences.lastScreen.first()
            } catch (_: IOException) {
                false
            }
            _librarySortSettings.value = try {
                librarySortPreferences.settings.first()
            } catch (_: IOException) {
                LibrarySortSettings()
            }
        }

        // Lectura única del historial y de las estadísticas fuera del hilo
        // principal; la UI se suscribe cuando el panel se compone.
        viewModelScope.launch { playbackHistoryStore.load() }
        viewModelScope.launch { playbackStatsStore.load() }

        controllerFuture.addListener(
            {
                val connected = runCatching { controllerFuture.get() }.getOrNull()
                    ?: return@addListener
                controller = connected
                connected.addListener(playerListener)

                // Al conectar con una sesión ya activa (p. ej. el servicio sigue
                // reproduciendo tras cerrar la Activity), los Player.Listener no
                // reciben el estado actual. Lo leemos una vez de forma explícita.
                syncStateFromController(connected)
                maybeRestorePlayback()

                pendingAction?.let { action ->
                    action(connected)
                    pendingAction = null

                }
            },
            ContextCompat.getMainExecutor(application.applicationContext)
        )


        startProgressTracking()

        viewModelScope.launch {
            val loaded = customLibrariesStore.load()
            _customLibraries.value = loaded.libraries
            _customLibrariesReady.value = true
            if (loaded.corrupted) {
                _libraryMessage.value =
                    "No se pudieron leer las listas guardadas. Se conservó una copia."
            }

            controller?.let { connected ->
                val previousContext = playbackContext
                inferPlaybackContext(connected)
                if (playbackContext != previousContext && libraryScanCompleted) {
                    syncActiveQueue()
                }
                maybeRestorePlayback()
            }
        }

        reloadLibrary(LibraryReloadCause.Startup)
        restoredLastSong?.song?.let(::cargarAudioTags)

// Observar los favoritos guardados
        viewModelScope.launch {
            android.util.Log.d(
                "JexFavorites",
                "Starting favorites collection"
            )

            try {
                favoritesStore.favoriteIds.collect { ids ->
                    android.util.Log.d(
                        "JexFavorites",
                        "ViewModel received favorites: ${ids.size}"
                    )

                    val changed = _favoriteIds.value != ids
                    _favoriteIds.value = ids
                    val firstEmission = !favoritesReady
                    favoritesReady = true
                    controller?.let(::inferPlaybackContext)
                    if (changed && playbackContext == PlaybackContext.Favorites) {
                        syncActiveQueue()
                    }
                    if (firstEmission) maybeRestorePlayback()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e(
                    "JexFavorites",
                    "Error collecting favorites",
                    e
                )
            }
        }

        // El ViewModel vive una vez por Activity: no depende de recomposiciones ni de
        // cambios de pantalla. El propio checker aplica los intervalos persistidos.
        checkForUpdates(manual = false)
    }

    fun checkForUpdates(manual: Boolean = true) {
        if (_isCheckingUpdates.value) return
        viewModelScope.launch {
            _isCheckingUpdates.value = true
            when (val result = updateChecker.check(force = manual)) {
                CheckResult.Skipped -> if (manual) {
                    _updateMessage.value = "Ya se comprobó recientemente. Inténtalo más tarde."
                }
                CheckResult.Failed -> if (manual) {
                    _updateMessage.value = "No se pudo comprobar si hay actualizaciones."
                }
                is CheckResult.Success -> {
                    if (result.update == null) {
                        if (manual) _updateMessage.value = "Ya tienes la última versión."
                    } else if ((manual || !result.wasDismissed) &&
                        _inAppUpdate.value !is InAppUpdateState.Downloading
                    ) {
                        val update = result.update
                        _inAppUpdate.value = InAppUpdateState.Available(
                            currentVersion = BuildConfig.VERSION_NAME,
                            newVersion = update.version,
                            changelog = update.notes,
                            downloadUrl = update.apkUrl ?: update.htmlUrl
                        )
                        if (manual) _updateMessage.value = "Hay una actualización disponible."
                    }
                }
            }
            _isCheckingUpdates.value = false
        }
    }

    fun dismissUpdate() {
        val version = (_inAppUpdate.value as? InAppUpdateState.Available)?.newVersion ?: return
        _inAppUpdate.value = InAppUpdateState.Idle
        viewModelScope.launch { updateChecker.dismiss(version) }
    }

    /** Cierra el diálogo sin perseguir la versión: vuelve en la próxima comprobación. */
    fun hideUpdate() {
        if (_inAppUpdate.value is InAppUpdateState.Downloading) return
        _inAppUpdate.value = InAppUpdateState.Idle
    }

    fun startInAppDownload(downloadUrl: String) {
        val available = _inAppUpdate.value as? InAppUpdateState.Available ?: return
        if (downloadJob?.isActive == true) return
        if (!available.isApk) {
            runCatching {
                appContext.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            _inAppUpdate.value = InAppUpdateState.Idle
            return
        }
        deleteStaleApks()
        val apkFile = File(appContext.cacheDir, "$UPDATE_APK_PREFIX${System.currentTimeMillis()}.apk")
        downloadApkFile = apkFile
        val attempt = ++downloadAttempt
        activeConnection.set(Pair(attempt, null))
        downloadJob = viewModelScope.launch(Dispatchers.IO) {
            _inAppUpdate.value = InAppUpdateState.Downloading(0L, 0L, 0f)
            var connection: HttpURLConnection? = null
            var unregisterOnCancel: DisposableHandle? = null
            try {
                val active = openDownloadConnection(downloadUrl, attempt)
                connection = active
                // Cancela la I/O bloqueante al instante; el finally la vuelve a cerrar.
                unregisterOnCancel = currentCoroutineContext().job.invokeOnCompletion {
                    active.disconnect()
                }
                val totalBytes = active.contentLengthLong.coerceAtLeast(0L)
                var lastReported = 0L
                var copied = 0L
                active.inputStream.use { input ->
                    FileOutputStream(apkFile).use { output ->
                        copied = copyWithProgress(input, output, totalBytes) { downloaded, total ->
                            ensureActive()
                            if (downloaded - lastReported >= PROGRESS_STEP_BYTES || downloaded == total) {
                                lastReported = downloaded
                                _inAppUpdate.value = InAppUpdateState.Downloading(
                                    downloadedBytes = downloaded,
                                    totalBytes = total,
                                    progress = if (total > 0) downloaded.toFloat() / total else 0f
                                )
                            }
                        }
                    }
                }
                if (copied <= 0L || (totalBytes > 0 && copied != totalBytes)) {
                    error("Descarga incompleta: $copied de $totalBytes bytes")
                }
                _inAppUpdate.value = InAppUpdateState.ReadyToInstall(apkFile)
                installApk(apkFile)
            } catch (cancelled: CancellationException) {
                apkFile.delete()
                throw cancelled
            } catch (_: Exception) {
                apkFile.delete()
                // Si la cancelación interrumpió la lectura, no reabrimos el diálogo.
                if (isActive) {
                    _inAppUpdate.value = available
                    _updateMessage.value = "No se pudo descargar la actualización."
                }
            } finally {
                unregisterOnCancel?.dispose()
                connection?.disconnect()
                if (connection != null) unpublish(attempt, connection)
                // Un intento viejo no debe limpiar el estado de uno nuevo.
                if (downloadAttempt == attempt) downloadJob = null
            }
        }
    }

    /** Borra los APK de intentos anteriores: el nombre es único para no pisar una descarga en curso. */
    private fun deleteStaleApks() {
        appContext.cacheDir.listFiles { file -> file.name.startsWith(UPDATE_APK_PREFIX) }
            ?.forEach { it.delete() }
    }

    fun cancelInAppDownload() {
        // Cancelar primero: el catch no reabre el diálogo. Después se corta la I/O.
        downloadJob?.cancel()
        activeConnection.getAndSet(Pair(-1, null)).second?.disconnect()
        downloadJob = null
        val apkFile = downloadApkFile
        downloadApkFile = null
        _inAppUpdate.value = InAppUpdateState.Idle
        if (apkFile != null) viewModelScope.launch(Dispatchers.IO) { apkFile.delete() }
    }

    /** Sigue redirecciones a mano: GitHub responde 302 hacia S3 y `HttpURLConnection` no las sigue entre hosts. */
    private fun openDownloadConnection(url: String, attempt: Int): HttpURLConnection {
        var target = URL(url)
        repeat(MAX_REDIRECTS) {
            val connection = (target.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "JexPlayer")
            }
            if (!tryPublish(attempt, connection)) {
                // Corrutina zombie de un intento anterior: matamos la conexión recién creada.
                connection.disconnect()
                throw CancellationException("Intento de descarga obsoleto")
            }
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                        ?: error("Redirección sin Location")
                    target = URL(target, location)
                } else {
                    if (code !in 200..299) error("HTTP $code")
                    return connection
                }
            } catch (failure: Exception) {
                connection.disconnect()
                unpublish(attempt, connection)
                throw failure
            }
            connection.disconnect()
            unpublish(attempt, connection)
        }
        error("Demasiadas redirecciones")
    }

    /** Publica la conexión solo si el intento global es exactamente este; si no, devuelve `false`. */
    private fun tryPublish(attempt: Int, connection: HttpURLConnection): Boolean {
        while (true) {
            val current = activeConnection.get()
            if (current.first != attempt) return false
            if (activeConnection.compareAndSet(current, Pair(attempt, connection))) return true
        }
    }

    private fun unpublish(attempt: Int, connection: HttpURLConnection) {
        activeConnection.updateAndGet { current ->
            if (current.first == attempt && current.second === connection) {
                Pair(current.first, null)
            } else {
                current
            }
        }
    }

    fun installApk(apkFile: File) {
        // La caché pudo borrarse (pressure del sistema o process death).
        if (!apkFile.exists() || apkFile.length() == 0L) {
            _inAppUpdate.value = InAppUpdateState.Error(
                "El archivo de actualización no se encontró. Por favor, vuelve a descargarlo."
            )
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !appContext.packageManager.canRequestPackageInstalls()
        ) {
            _updateMessage.value =
                "Activa la instalación de apps desconocidas y pulsa Instalar de nuevo."
            runCatching {
                appContext.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${appContext.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            return
        }
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { appContext.startActivity(intent) }.isFailure) {
            _updateMessage.value = "No se encontró un instalador de paquetes."
        }
    }

    /**
     * Vuelca el estado actual del reproductor en los StateFlow del ViewModel.
     * Necesario al conectar con una MediaSession ya activa: el MediaController no
     * reemite el estado existente a los listeners añadidos tras la conexión.
     * No crea una nueva instancia ni reinicia la reproducción.
     */
    private fun syncStateFromController(controller: MediaController) {
        inferPlaybackContext(controller)
        controller.currentMediaItem?.mediaId?.let { songId ->
            playbackRestored = true
            _currentSongId.value = songId
            // La sesión ya venía reproduciendo: no contamos una reproducción
            // nueva, solo tomamos la posición como referencia del medidor.
            flushListening(
                listeningTracker.switchTo(songId, controller.currentPosition.coerceAtLeast(0L))
            )
            (_songs.value.find { it.id == songId }
                ?: controller.currentMediaItem?.toSongFallback())?.let { song ->
                _restoredSong.value = song
                lastSongStore.save(song, controller.currentPosition, playbackContext)
                _duration.value = song.duration
                cargarAudioTags(song)
            }
        }

        val controllerDuration = controller.duration
        if (controllerDuration != C.TIME_UNSET && controllerDuration > 0L) {
            _duration.value = controllerDuration
        }

        _currentPosition.value = controller.currentPosition.coerceAtLeast(0L)
        _isPlaying.value = controller.isPlaying
        _isShuffleEnabled.value = controller.shuffleModeEnabled
        _repeatMode.value = PlaybackRepeatPolicy.fromPlayerMode(controller.repeatMode)

        // El controller no reemite errores ya existentes al añadir listeners.
        _playbackError.value = controller.playerError?.let { error ->
            PlaybackErrorPolicy.from(
                errorCodeName = error.errorCodeName,
                mediaId = controller.currentMediaItem?.mediaId
            )
        }
    }

    /**
     * Si el servicio quedó vivo al cerrar la Activity, su cola es la fuente de
     * verdad. El contexto viaja en los metadatos de cada [MediaItem]; si una
     * sesión antigua no los tiene, se conserva la inferencia por favoritos.
     */
    private fun inferPlaybackContext(controller: MediaController) {
        if (controller.mediaItemCount == 0) return

        val taggedItem = controller.currentMediaItem ?: controller.getMediaItemAt(0)
        val extras = taggedItem.mediaMetadata.extras
        val taggedContext = PlaybackContext.fromMetadata(
            type = extras?.getString(PlaybackContext.METADATA_CONTEXT_TYPE),
            libraryId = extras?.getString(PlaybackContext.METADATA_LIBRARY_ID),
            queueId = extras?.getString(PlaybackContext.METADATA_QUEUE_ID)
        )

        val inferredContext = when {
            taggedContext is PlaybackContext.Custom &&
                _customLibrariesReady.value &&
                _customLibraries.value.none { it.id == taggedContext.libraryId } ->
                PlaybackContext.Library

            taggedContext != null -> taggedContext

            else -> inferLegacyContext(controller)
        }

        applyInferredContext(inferredContext, controller)
    }

    /**
     * Adopta el contexto de una sesión viva. Para AdHoc, arranca con un
     * snapshot de respaldo tomado del controller y lo sustituye por el
     * snapshot original del store si su queueId coincide. Nunca escribe en el
     * store: C4 se encarga de la restauración persistente.
     */
    private fun applyInferredContext(context: PlaybackContext, controller: MediaController) {
        playbackContext = context
        val adHoc = context as? PlaybackContext.AdHoc
        if (adHoc == null) {
            adHocSnapshotLoadJob?.cancel()
            adHocSnapshotLoadJob = null
            adHocSnapshotLoading = false
            adHocSnapshot = null
            return
        }

        if (adHocSnapshot?.queueId == adHoc.queueId) return

        val controllerIds = controllerMediaIds(controller)
        adHocSnapshot = resolveRestoredAdHocSnapshot(
            stored = null,
            queueId = adHoc.queueId,
            controllerMediaIds = controllerIds
        )
        startAdHocSnapshotLoad(adHoc.queueId, controllerIds)
    }

    private fun startAdHocSnapshotLoad(queueId: String, fallbackIds: List<String>) {
        adHocSnapshotLoadJob?.cancel()
        adHocSnapshotLoading = true
        adHocSnapshotLoadJob = viewModelScope.launch {
            try {
                val stored = activeQueueStore.load()
                if ((playbackContext as? PlaybackContext.AdHoc)?.queueId != queueId) {
                    return@launch
                }

                adHocSnapshot = resolveRestoredAdHocSnapshot(
                    stored = stored,
                    queueId = queueId,
                    controllerMediaIds = fallbackIds
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // Se conserva el respaldo tomado del controller.
            } finally {
                if ((playbackContext as? PlaybackContext.AdHoc)?.queueId == queueId) {
                    adHocSnapshotLoading = false
                }
            }

            if ((playbackContext as? PlaybackContext.AdHoc)?.queueId == queueId) {
                syncActiveQueue()
            }
        }
    }

    /**
     * Lee el snapshot que corresponde a la sesión persistida.
     *
     * Solo la primera llamada para un [queueId] lanza la lectura; mientras
     * tanto no se duplica trabajo. Al terminar se fija [restoredSnapshotFor]
     * aunque no haya snapshot, de modo que "cargando" y "no existe" nunca se
     * confundan. No toca [adHocSnapshot] ni [adHocSnapshotLoadJob]: esos
     * pertenecen a la adopción de una sesión viva.
     *
     * Debe llamarse desde el hilo principal.
     */
    private fun ensureRestoredAdHocSnapshot(queueId: String) {
        if (restoredSnapshotFor == queueId) return
        if (restoredSnapshotJob?.isActive == true) return

        restoredSnapshotJob = viewModelScope.launch {
            val stored = try {
                activeQueueStore.load()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                null
            }

            // Un snapshot de otro queueId no sirve para esta sesión: se
            // registra la lectura como terminada y sin snapshot válido.
            restoredSnapshot = stored?.takeIf { it.queueId == queueId }
            restoredSnapshotFor = queueId
            maybeRestorePlayback()
        }
    }

    private fun controllerMediaIds(controller: MediaController): List<String> =
        (0 until controller.mediaItemCount).map {
            controller.getMediaItemAt(it).mediaId
        }

    private fun inferLegacyContext(controller: MediaController): PlaybackContext {
        val ids = (0 until controller.mediaItemCount).map {
            controller.getMediaItemAt(it).mediaId
        }
        val favoriteIds = _favoriteIds.value

        return if (ids.isNotEmpty() &&
            ids.all { it in favoriteIds } &&
            ids.size <= favoriteIds.size
        ) {
            PlaybackContext.Favorites
        } else {
            PlaybackContext.Library
        }
    }

    /** Prepara la última canción guardada sin iniciar la reproducción. */
    private fun restorePlaybackIfNeeded(controller: MediaController) {
        if (playbackRestored) return

        val saved = restoredLastSong ?: return
        val songs = activeQueueSongs()
        if (songs.isEmpty()) return

        val targetIndex = findMediaIdIndex(songs.map { it.id }, saved.song.id)
        if (targetIndex == -1) return

        val queueIsValid = controllerHasQueue(controller, songs, playbackContext)
        val queueIndex = if (queueIsValid) {
            findMediaIdIndex(
                (0 until controller.mediaItemCount).map { controller.getMediaItemAt(it).mediaId },
                saved.song.id
            )
        } else {
            -1
        }

        if (queueIndex >= 0) {
            controller.seekTo(queueIndex, saved.position)
            controller.prepare()
        } else {
            controller.setMediaItems(
                songs.map { it.toMediaItem(playbackContext) },
                targetIndex,
                saved.position
            )
            controller.shuffleModeEnabled = _isShuffleEnabled.value
            controller.prepare()
        }

        controller.playWhenReady = false
        controller.pause()
        playbackRestored = true
        _currentSongId.value = saved.song.id
        listeningTracker.switchTo(saved.song.id, saved.position)
        _restoredSong.value = songs[targetIndex]
        _currentPosition.value = saved.position
        _duration.value = songs[targetIndex].duration
        lastSongStore.save(songs[targetIndex], saved.position, playbackContext)
        cargarAudioTags(songs[targetIndex])
    }

    /**
     * Punto único de restauración tras la muerte del proceso.
     *
     * Es idempotente: [playbackRestored] corta cualquier reevaluación una vez
     * atendida la sesión. Solo aplica cambios cuando
     * [PlaybackRestorePolicy] dispone de todos los datos y el controller ya
     * está conectado; nunca usa `pendingAction`, así que no interfiere con C5.
     */
    private fun maybeRestorePlayback() {
        if (playbackRestored) return
        val connected = controller ?: return

        val liveSessionActive = connected.currentMediaItem != null
        val persisted = restoredLastSong
        val persistedAdHoc = persisted?.context as? PlaybackContext.AdHoc

        // Mientras la lectura del snapshot no haya terminado no se evalúa la
        // política: un `null` provisional se interpretaría como ausente.
        if (!liveSessionActive && persistedAdHoc != null &&
            restoredSnapshotFor != persistedAdHoc.queueId
        ) {
            ensureRestoredAdHocSnapshot(persistedAdHoc.queueId)
            return
        }

        val librarySongs = visibleLibrarySongs()
        val decision = PlaybackRestorePolicy.resolve(
            session = persisted?.let { state ->
                PersistedPlaybackSession(
                    context = state.context,
                    songId = state.song.id,
                    positionMs = state.position
                )
            },
            snapshot = restoredSnapshot,
            librarySongIds = librarySongs.map(Song::id),
            libraryDurationsMs = librarySongs.associate { it.id to it.duration },
            favoriteIds = _favoriteIds.value,
            customLibrarySongIds = _customLibraries.value.associate { it.id to it.songIds },
            // Conservador hasta el paso 4: no se usa `_isLibraryInitialized`
            // porque puede ser `true` con la biblioteca vacía.
            libraryReady = libraryQueueReady,
            favoritesReady = favoritesReady,
            customLibrariesReady = _customLibrariesReady.value,
            liveSessionActive = liveSessionActive
        )

        when (decision) {
            PlaybackRestoreDecision.Wait -> Unit

            PlaybackRestoreDecision.AlreadyRestored -> playbackRestored = true

            PlaybackRestoreDecision.ClearSession -> clearRestoredSession(connected)

            is PlaybackRestoreDecision.Restore ->
                applyRestoredSession(connected, decision, librarySongs)
        }
    }

    /**
     * Aplica una decisión [PlaybackRestoreDecision.Restore] con la cola ya
     * materializada. Si la aplicación falla, no marca la restauración ni deja
     * el contexto cambiado: el próximo hito vuelve a intentarlo.
     */
    private fun applyRestoredSession(
        controller: MediaController,
        decision: PlaybackRestoreDecision.Restore,
        librarySongs: List<Song>
    ) {
        // Salvaguarda: nunca aplicar sobre una sesión viva, aunque la decisión
        // llegue desincronizada. El rollback de abajo asume que el intento
        // partió sin sesión.
        if (controller.currentMediaItem != null) return

        val songsById = librarySongs.associateBy { it.id }
        val songs = decision.songIds.mapNotNull(songsById::get)
        if (songs.size != decision.songIds.size || decision.songIndex !in songs.indices) {
            return
        }

        val target = songs[decision.songIndex]
        val previousContext = playbackContext
        val previousSnapshot = adHocSnapshot

        playbackContext = decision.context
        adHocSnapshot =
            if (decision.context is PlaybackContext.AdHoc) restoredSnapshot else null

        try {
            controller.setMediaItems(
                songs.map { song -> song.toMediaItem(decision.context) },
                decision.songIndex,
                decision.positionMs
            )
            controller.shuffleModeEnabled = _isShuffleEnabled.value
            controller.prepare()
            controller.playWhenReady = false
            controller.pause()
        } catch (_: Exception) {
            playbackContext = previousContext
            adHocSnapshot = previousSnapshot
            // `setMediaItems` pudo aplicarse antes del fallo: se vacía el
            // controller para que el próximo hito reintente en lugar de
            // confundir el estado parcial con una sesión viva.
            runCatching {
                if (controller.mediaItemCount > 0 || controller.currentMediaItem != null) {
                    controller.clearMediaItems()
                    controller.pause()
                }
            }
            return
        }

        playbackRestored = true
        _currentSongId.value = target.id
        _restoredSong.value = target
        _currentPosition.value = decision.positionMs
        _duration.value = target.duration
        listeningTracker.switchTo(target.id, decision.positionMs)
        lastSongStore.save(target, decision.positionMs, decision.context)
        cargarAudioTags(target)
    }

    /**
     * Descarta la sesión persistida cuando no queda nada recuperable. Nunca
     * toca una sesión viva ni borra `active_queue.json`: un reescaneo puede
     * recuperar las canciones.
     */
    private fun clearRestoredSession(controller: MediaController) {
        if (controller.currentMediaItem != null) {
            // Sesión viva no detectada antes: se conserva intacta.
            playbackRestored = true
            return
        }

        if (controller.mediaItemCount > 0) {
            controller.clearMediaItems()
            controller.pause()
        }

        playbackContext = PlaybackContext.Library
        adHocSnapshot = null
        _currentSongId.value = null
        _restoredSong.value = null
        _currentPosition.value = 0L
        _duration.value = 0L
        lastSongStore.clear()
        playbackRestored = true
    }

    fun onFolderSelected(uri: Uri?) {
        if (uri == null) {
            return
        }

        try {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            _folderMessage.value = "No se pudo conservar el permiso de lectura de la carpeta."
            refreshFolders()
            return
        } catch (_: Exception) {
            _folderMessage.value = "La carpeta seleccionada no es válida."
            refreshFolders()
            return
        }

        val name = resolveFolderName(uri)
        val added = folderRepository.addFolder(uri.toString(), name)

        _folderMessage.value = if (added) {
            "Carpeta añadida: $name"
        } else {
            "Esa carpeta ya estaba registrada."
        }

        reloadLibrary(LibraryReloadCause.FoldersChanged)
    }

    fun removeFolder(folder: MusicFolder) {
        runCatching {
            appContext.contentResolver.releasePersistableUriPermission(
                Uri.parse(folder.uri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }

        folderRepository.removeFolder(folder.uri)
        _folderMessage.value = "Carpeta retirada: ${folder.name}"
        reloadLibrary(LibraryReloadCause.FoldersChanged)
    }

    fun refreshFolders() {
        val stored = folderRepository.getFolders()
        _folders.value = stored
        _revokedFolderUris.value = stored
            .filterNot { hasPersistedReadPermission(Uri.parse(it.uri)) }
            .map { it.uri }
            .toSet()
    }

    private fun reloadLibrary(cause: LibraryReloadCause) {
        refreshFolders()

        val folders = activeFolderUris()
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            if (!cacheLoaded) {
                cachedEntries = libraryCache.load()
                cacheLoaded = true
            }

            setCanonicalSongs(visibleCache(folders).map { it.toSong() })
            // Hito "caché publicada". Hasta el paso 4 la disponibilidad sigue
            // siendo `libraryQueueReady`, así que aquí normalmente espera.
            maybeRestorePlayback()

            updateLibrary(folders, cause)
        }
    }

    fun refreshLibrary() {
        reloadLibrary(LibraryReloadCause.Manual)
    }

    fun setLibrarySort(field: LibrarySortField, direction: LibrarySortDirection) {
        val settings = LibrarySortSettings(field, direction)
        if (_librarySortSettings.value == settings) return

        _librarySortSettings.value = settings
        publishSortedLibrary()
        viewModelScope.launch { librarySortPreferences.save(settings) }
    }

    private fun publishSortedLibrary() {
        // Ordenar miles de canciones incluye normalización y trabajo del comparador.
        // Nunca se hace en el dispatcher principal: cambiar el orden o terminar un
        // escaneo no debe competir con el plazo de un frame de Compose.
        librarySortJob?.cancel()
        val source = canonicalSongs
        val settings = _librarySortSettings.value
        librarySortJob = viewModelScope.launch(Dispatchers.Default) {
            val sorted = LibrarySongSorter.sort(source, settings)
            withContext(Dispatchers.Main.immediate) {
                if (canonicalSongs === source && _librarySortSettings.value == settings) {
                    _songs.value = sorted
                    // La primera emisión real marca la inicialización: hasta
                    // entonces una lista vacía no es una biblioteca vacía.
                    _isLibraryInitialized.value = true
                }
            }
        }
    }

    private fun setCanonicalSongs(songs: List<Song>) {
        canonicalSongs = songs
        publishSortedLibrary()
    }

    /**
     * Cambia de pantalla y la persiste. Solo escribe cuando el valor cambia de
     * verdad, así las recomposiciones de Compose no generan escrituras.
     */
    fun setShowPlayer(showPlayer: Boolean) {
        userChangedScreen = true
        if (_showPlayer.value == showPlayer) return

        _showPlayer.value = showPlayer
        viewModelScope.launch { screenPreferences.save(showPlayer) }
    }

    /** Aplica el tema de inmediato y lo conserva para el siguiente inicio. */
    fun setAppearanceTheme(theme: AppearanceTheme) {
        if (_selectedAppearanceTheme.value == theme) return
        _selectedAppearanceTheme.value = theme
        viewModelScope.launch { appearancePreferences.saveTheme(theme) }
    }

    fun setLyricsSettings(settings: LyricsSettings) {
        val normalizada = settings.normalizada()
        if (_lyricsSettings.value == normalizada) return
        _lyricsSettings.value = normalizada
        lyricsSettingsStore.saveSettings(normalizada)
    }

    /** Cambia la fuente de letra y recuerda la elección para esta canción. */
    fun selectLyricsSource(sourceId: String) {
        val song = cancionActualParaLetras() ?: return
        val source = _lyricsSources.value.firstOrNull { it.id == sourceId } ?: return

        if (source.isEmbedded) {
            lyricsSettingsStore.clearSelectedSource(song.id)
        } else {
            lyricsSettingsStore.saveSelectedSource(song.id, source.id)
        }

        _selectedLyricsSourceId.value = source.id
        cargarDocumentoLetras(
            song = song,
            sources = _lyricsSources.value,
            seleccionada = source,
            embeddedText = letrasIncrustadasDe(song),
            permitirAlternativa = false
        )
    }

    /** Aplica y persiste el acento de la paleta Oscuro inmediatamente. */
    fun setAppearanceAccent(accent: AppearanceAccent) {
        if (_selectedAppearanceAccent.value == accent) return
        _selectedAppearanceAccent.value = accent
        viewModelScope.launch { appearancePreferences.saveAccent(accent) }
    }

    /**
     * Validación síncrona para los diálogos de crear y renombrar. Devuelve
     * `null` si el nombre es válido o si las listas aún se están cargando.
     */
    fun customLibraryNameError(
        rawName: String,
        excludingId: String? = null
    ): CustomLibraryNameError? =
        if (_customLibrariesReady.value) {
            CustomLibraryRules.nameError(_customLibraries.value, rawName, excludingId)
        } else {
            null
        }

    fun createCustomLibrary(rawName: String): Boolean {
        if (!beginCustomLibraryEdit()) return false

        return applyCustomLibraryEdit(
            result = CustomLibraryRules.create(
                libraries = _customLibraries.value,
                id = UUID.randomUUID().toString(),
                rawName = rawName
            ),
            successMessage = "Lista creada: ${CustomLibraryRules.normalizeName(rawName)}"
        )
    }

    /**
     * Crea una lista y añade la canción en una sola actualización de estado.
     * Si el nombre no es válido, no se crea ninguna lista vacía.
     */
    fun createCustomLibraryWithSong(rawName: String, songId: String): Boolean {
        if (!beginCustomLibraryEdit()) return false
        if (songId.isBlank()) {
            _libraryMessage.value = "No se pudo añadir la canción a la lista."
            return false
        }

        return applyCustomLibraryEdit(
            result = CustomLibraryRules.createWithSong(
                libraries = _customLibraries.value,
                id = UUID.randomUUID().toString(),
                rawName = rawName,
                songId = songId
            ),
            successMessage = "Lista creada: ${CustomLibraryRules.normalizeName(rawName)}"
        )
    }

    fun renameCustomLibrary(libraryId: String, rawName: String): Boolean {
        if (!beginCustomLibraryEdit()) return false

        return applyCustomLibraryEdit(
            result = CustomLibraryRules.rename(
                libraries = _customLibraries.value,
                libraryId = libraryId,
                rawName = rawName
            ),
            successMessage = "Lista renombrada."
        )
    }

    fun deleteCustomLibrary(libraryId: String): Boolean {
        if (!beginCustomLibraryEdit()) return false

        val wasActive = isCustomLibraryActive(libraryId)
        val previousLibraries = _customLibraries.value
        val accepted = applyCustomLibraryEdit(
            result = CustomLibraryRules.delete(
                libraries = _customLibraries.value,
                libraryId = libraryId
            ),
            successMessage = "Lista eliminada."
        )

        if (accepted &&
            _customLibraries.value != previousLibraries &&
            wasActive
        ) {
            playbackContext = PlaybackContext.Library
            syncActiveQueue()
        }

        return accepted
    }

    fun addSongToCustomLibrary(libraryId: String, songId: String): Boolean =
        applySongMembershipEdit(
            libraryId = libraryId,
            result = CustomLibraryRules.addSong(
                libraries = _customLibraries.value,
                libraryId = libraryId,
                songId = songId
            )
        )

    fun removeSongFromCustomLibrary(libraryId: String, songId: String): Boolean =
        applySongMembershipEdit(
            libraryId = libraryId,
            result = CustomLibraryRules.removeSong(
                libraries = _customLibraries.value,
                libraryId = libraryId,
                songId = songId
            )
        )

    fun toggleSongInCustomLibrary(libraryId: String, songId: String): Boolean =
        applySongMembershipEdit(
            libraryId = libraryId,
            result = CustomLibraryRules.toggleSong(
                libraries = _customLibraries.value,
                libraryId = libraryId,
                songId = songId
            )
        )

    fun clearLibraryMessage() {
        _libraryMessage.value = null
    }

    private fun beginCustomLibraryEdit(): Boolean {
        if (!_customLibrariesReady.value) {
            _libraryMessage.value = "Cargando listas…"
            return false
        }

        _libraryMessage.value = null
        return true
    }

    private fun applySongMembershipEdit(
        libraryId: String,
        result: CustomLibraryEditResult
    ): Boolean {
        if (!beginCustomLibraryEdit()) return false

        val previousLibraries = _customLibraries.value
        val accepted = applyCustomLibraryEdit(result)

        if (accepted &&
            _customLibraries.value != previousLibraries &&
            isCustomLibraryActive(libraryId)
        ) {
            syncActiveQueue()
        }

        return accepted
    }

    private fun isCustomLibraryActive(libraryId: String): Boolean =
        (playbackContext as? PlaybackContext.Custom)?.libraryId == libraryId

    private fun applyCustomLibraryEdit(
        result: CustomLibraryEditResult,
        successMessage: String? = null
    ): Boolean = when (result) {
        is CustomLibraryEditResult.Updated -> {
            if (_customLibraries.value != result.libraries) {
                _customLibraries.value = result.libraries
                if (successMessage != null) {
                    _libraryMessage.value = successMessage
                }
                persistCustomLibraries()
            }
            true
        }

        is CustomLibraryEditResult.InvalidName -> {
            _libraryMessage.value = customLibraryNameMessage(result.error)
            false
        }

        CustomLibraryEditResult.NotFound -> {
            _libraryMessage.value = "No se encontró la lista."
            false
        }
    }

    private fun customLibraryNameMessage(error: CustomLibraryNameError): String =
        when (error) {
            CustomLibraryNameError.Blank -> "El nombre no puede estar vacío."
            CustomLibraryNameError.TooLong ->
                "El nombre no puede superar los 80 caracteres."
            CustomLibraryNameError.Reserved -> "«Favoritos» es una lista reservada."
            CustomLibraryNameError.Duplicate ->
                "Ya existe una lista con ese nombre."
        }

    private fun persistCustomLibraries() {
        viewModelScope.launch {
            customLibrariesSaveMutex.withLock {
                val snapshot = _customLibraries.value
                if (customLibrariesStore.save(snapshot)) {
                    if (_libraryMessage.value == CUSTOM_LIBRARIES_SAVE_FAILED) {
                        _libraryMessage.value = null
                    }
                } else {
                    _libraryMessage.value = CUSTOM_LIBRARIES_SAVE_FAILED
                }
            }
        }
    }

    private suspend fun updateLibrary(folders: List<Uri>, cause: LibraryReloadCause) {
        libraryScanCompleted = false
        libraryQueueReady = false

        if (folders.isEmpty()) {
            setCanonicalSongs(emptyList())
            // Espera a que publishSortedLibrary publique la lista vacía.
            librarySortJob?.join()
            libraryQueueReady = true
            syncActiveQueue()
            libraryScanCompleted = true
            _isScanning.value = false
            lyricsSidecarsByFolder = emptyMap()
            lyricsSidecars = emptyList()
            cancionActualParaLetras()?.let { song ->
                actualizarLetras(song, letrasIncrustadasDe(song))
            }
            if (cacheLoaded && cachedEntries.isNotEmpty()) {
                cachedEntries = emptyList()
                libraryCache.save(emptyList())
            }
            withContext(Dispatchers.IO) { albumArtStore.prune(emptyList()) }
            return
        }

        // El scan de arranque sobre una caché ya pintada es una revalidación
        // silenciosa: solo la importación inicial y las acciones explícitas
        // del usuario (refresco manual, alta/baja de carpeta) muestran el
        // indicador de escaneo.
        val baselineEntries = visibleCache(folders)
        if (shouldShowScanIndicator(cause, baselineEntries.isNotEmpty())) {
            _isScanning.value = true
        }

        val baseline = baselineEntries.associateBy { it.id }
        val outcome = scanner.scan(folders, baseline)
        actualizarIndiceLetras(folders, outcome)

        val merged = buildList {
            folders.forEach { folder ->
                val key = folder.toString()
                if (key in outcome.failedFolders) {
                    addAll(cachedEntries.filter { belongsToFolder(it.id, key) })
                } else {
                    addAll(outcome.scannedByFolder[key].orEmpty())
                }
            }
        }.distinctBy { it.id }

        // Una revalidación sin cambios no debe re-emitir la lista (una nueva
        // instancia dispararía la recomposición de toda la biblioteca y podría
        // mover el scroll); solo se publica si el scan cambió algo.
        if (shouldRepublishLibrary(merged, baselineEntries)) {
            setCanonicalSongs(merged.map { it.toSong() })
        }
        // Espera a que publishSortedLibrary publique la lista ordenada.
        librarySortJob?.join()
        libraryQueueReady = true
        syncActiveQueue()
        libraryScanCompleted = true
        _isScanning.value = false

        val restoredId = _currentSongId.value
        if (restoredId != null) {
            val resolved = canonicalSongs.find { it.id == restoredId }
            if (resolved != null) {
                _restoredSong.value = resolved
                cargarAudioTags(resolved)
            } else if (controller?.currentMediaItem == null) {
                _currentSongId.value = null
                _restoredSong.value = null
                lastSongStore.clear()
            }
        }

        maybeRestorePlayback()

        if (merged != cachedEntries) {
            cachedEntries = merged
            libraryCache.save(merged)
        }
        withContext(Dispatchers.IO) {
            albumArtStore.prune(merged.map { it.albumArtUri })
        }
    }

        private fun visibleCache(folders: List<Uri>): List<CachedSong> =
        cachedEntries
            .filter { entry -> folders.any { belongsToFolder(entry.id, it.toString()) } }
            .distinctBy { it.id }

    private fun belongsToFolder(documentUri: String, folderUri: String): Boolean =
        documentUri.startsWith("$folderUri/")

    private fun activeFolderUris(): List<Uri> =
        _folders.value
            .filterNot { it.uri in _revokedFolderUris.value }
            .map { Uri.parse(it.uri) }

    /**
     * Conserva el índice de letras de las carpetas que fallaron en esta pasada
     * para no perder las coincidencias que ya se conocían.
     */
    private fun actualizarIndiceLetras(folders: List<Uri>, outcome: ScanOutcome) {
        val porCarpeta = LinkedHashMap<String, List<LyricsSidecar>>()
        folders.forEach { folder ->
            val key = folder.toString()
            porCarpeta[key] = if (key in outcome.failedFolders) {
                lyricsSidecarsByFolder[key].orEmpty()
            } else {
                outcome.sidecarsByFolder[key].orEmpty()
            }
        }

        lyricsSidecarsByFolder = porCarpeta
        lyricsSidecars = porCarpeta.values
            .flatten()
            .distinctBy { it.uri }
    }

    private fun hasPersistedReadPermission(uri: Uri): Boolean =
        appContext.contentResolver.persistedUriPermissions.any { permission ->
            permission.uri == uri && permission.isReadPermission
        }

    private fun resolveFolderName(uri: Uri): String {
        val queriedName = runCatching {
            val documentId = DocumentsContract.getTreeDocumentId(uri)
            val documentUri = DocumentsContract.buildDocumentUriUsingTree(uri, documentId)
            appContext.contentResolver.query(
                documentUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
            }
        }.getOrNull()

        if (!queriedName.isNullOrBlank()) {
            return queriedName
        }

        val fallback = uri.lastPathSegment.orEmpty()
        return fallback.substringAfterLast(':')
            .substringAfterLast('/')
            .ifBlank { fallback.ifBlank { uri.toString() } }
    }

    /**
     * Carga las letras y los metadatos técnicos de [song] desde jAudioTagger.
     * El resultado queda en [audioTags] y se reutiliza mientras la app viva.
     */
    fun cargarAudioTags(song: Song) {
        prepararLetrasPara(song)

        // `containsKey` y no `?.let`: una canción sin letras también queda
        // cacheada (con `null`) y no debe releerse del disco en cada visita.
        if (audioTagsCache.containsKey(song.id)) {
            if (audioTagsRequestedSongId != song.id) {
                audioTagsRequestId++
                audioTagsJob?.cancel()
                audioTagsJob = null
            }
            audioTagsRequestedSongId = song.id
            val tags = audioTagsCache[song.id]
            _audioTags.value = tags
            _audioTagsLoadState.value = AudioTagsLoadState.LOADED
            val technicalInfo = audioTechnicalInfoCache[song.id]
                ?: tags?.let(AudioTechnicalInfo::from)
            _currentSongAudioTechnicalInfo.value = technicalInfo?.let {
                SongAudioTechnicalInfo(song.id, it)
            }
            actualizarLetras(song, tags?.letras)
            return
        }

        // El listener del MediaController y playSong pueden notificar el mismo
        // cambio. No cancelamos y empezamos de nuevo una lectura idéntica.
        if (audioTagsRequestedSongId == song.id &&
            _audioTagsLoadState.value == AudioTagsLoadState.LOADING
        ) {
            return
        }

        val requestId = ++audioTagsRequestId
        audioTagsJob?.cancel()
        audioTagsRequestedSongId = song.id
        _audioTags.value = null
        _audioTagsLoadState.value = AudioTagsLoadState.LOADING
        _currentSongAudioTechnicalInfo.value = audioTechnicalInfoCache[song.id]?.let {
            SongAudioTechnicalInfo(song.id, it)
        }

        audioTagsJob = viewModelScope.launch {
            try {
                val quickInfo = withContext(Dispatchers.IO) {
                    FlacInfo.leerInfoRapida(appContext, song.uri) { availableInfo ->
                        publishAudioTechnicalInfo(song.id, requestId, availableInfo)
                    }
                }
                quickInfo?.let { publishAudioTechnicalInfo(song.id, requestId, it) }

                val tags = withContext(Dispatchers.IO) {
                    FlacInfo.leerTags(appContext, song.uri) { availableInfo ->
                        publishAudioTechnicalInfo(song.id, requestId, availableInfo)
                    }
                }

                if (!isCurrentAudioTagsRequest(song.id, requestId)) return@launch

                if (tags != null) {
                    audioTagsCache[song.id] = tags
                    publishAudioTechnicalInfo(song.id, requestId, AudioTechnicalInfo.from(tags))
                    _audioTags.value = tags
                    _audioTagsLoadState.value = AudioTagsLoadState.LOADED
                    actualizarLetras(song, tags.letras)
                } else {
                    _audioTagsLoadState.value = AudioTagsLoadState.ERROR
                    actualizarLetras(song, null)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                if (isCurrentAudioTagsRequest(song.id, requestId)) {
                    _audioTagsLoadState.value = AudioTagsLoadState.ERROR
                    actualizarLetras(song, null)
                }
            }
        }
    }

    /**
     * Prepara el estado de letras al cambiar de canción. Evita que durante la
     * lectura de etiquetas se muestre la letra de la canción anterior.
     */
    private fun prepararLetrasPara(song: Song) {
        if (lyricsSongId == song.id) return

        lyricsSongId = song.id
        lyricsRequestId++
        lyricsJob?.cancel()
        lyricsJob = null
        _lyricsDocument.value = null
        _lyricsSources.value = emptyList()
        _selectedLyricsSourceId.value = null
        _lyricsLoadState.value = LyricsLoadState.LOADING
    }

    /**
     * Cruza la letra incrustada con los sidecars encontrados en el escaneo y
     * elige la fuente guardada o, por defecto, la etiqueta del archivo.
     */
    private fun actualizarLetras(song: Song, embeddedText: String?) {
        if (lyricsSongId != song.id || _currentSongId.value != song.id) return

        val coincidencias = LyricsMatcher.match(song.id, lyricsSidecars)
        val incrustada = lyricsRepository.embeddedSource(embeddedText)
        val fuentes = buildList {
            incrustada?.let(::add)
            coincidencias.forEach { add(lyricsRepository.sourceFromMatch(it)) }
        }

        _lyricsSources.value = fuentes
        if (fuentes.isEmpty()) {
            lyricsRequestId++
            lyricsJob?.cancel()
            lyricsJob = null
            _lyricsDocument.value = null
            _selectedLyricsSourceId.value = null
            _lyricsLoadState.value = LyricsLoadState.LOADED
            return
        }

        val guardada = lyricsSettingsStore.selectedSource(song.id)
            ?.let { id -> fuentes.firstOrNull { it.id == id } }
        val seleccionada = guardada ?: incrustada ?: fuentes.first()
        _selectedLyricsSourceId.value = seleccionada.id

        cargarDocumentoLetras(
            song = song,
            sources = fuentes,
            seleccionada = seleccionada,
            embeddedText = embeddedText,
            permitirAlternativa = true
        )
    }

    private fun cargarDocumentoLetras(
        song: Song,
        sources: List<LyricsSource>,
        seleccionada: LyricsSource,
        embeddedText: String?,
        permitirAlternativa: Boolean
    ) {
        lyricsRequestId++
        val requestId = lyricsRequestId
        lyricsJob?.cancel()
        _lyricsLoadState.value = LyricsLoadState.LOADING

        lyricsJob = viewModelScope.launch {
            val orden = if (permitirAlternativa) {
                listOf(seleccionada) + sources.filterNot { it.id == seleccionada.id }
            } else {
                listOf(seleccionada)
            }

            var documento: LyricsDocument? = null
            for (fuente in orden) {
                if (!esSolicitudLetrasActual(song.id, requestId)) return@launch
                documento = lyricsRepository.load(fuente, embeddedText)
                if (documento != null) break
            }

            if (!esSolicitudLetrasActual(song.id, requestId)) return@launch

            _lyricsDocument.value = documento
            if (documento != null) {
                _selectedLyricsSourceId.value = documento.source.id
                _lyricsLoadState.value = LyricsLoadState.LOADED
            } else {
                _lyricsLoadState.value = LyricsLoadState.ERROR
            }
        }
    }

    private fun esSolicitudLetrasActual(songId: String, requestId: Long): Boolean =
        requestId == lyricsRequestId &&
            lyricsSongId == songId &&
            _currentSongId.value == songId

    private fun cancionActualParaLetras(): Song? {
        val id = _currentSongId.value ?: return null
        return _restoredSong.value?.takeIf { it.id == id }
            ?: _songs.value.firstOrNull { it.id == id }
            ?: canonicalSongs.firstOrNull { it.id == id }
    }

    private fun letrasIncrustadasDe(song: Song): String? =
        audioTagsCache[song.id]?.letras

    private fun isCurrentAudioTagsRequest(songId: String, requestId: Long): Boolean =
        requestId == audioTagsRequestId && _currentSongId.value == songId

    private fun publishAudioTechnicalInfo(
        songId: String,
        requestId: Long,
        availableInfo: AudioTechnicalInfo
    ) {
        if (!availableInfo.hasValues || !isCurrentAudioTagsRequest(songId, requestId)) return

        var mergedInfo: AudioTechnicalInfo? = null
        audioTechnicalInfoCache.compute(songId) { _, cachedInfo ->
            val visibleInfo = _currentSongAudioTechnicalInfo.value
                ?.takeIf { it.songId == songId }
                ?.info
            (visibleInfo ?: cachedInfo ?: AudioTechnicalInfo())
                .merge(availableInfo)
                .also { mergedInfo = it }
        }

        if (isCurrentAudioTagsRequest(songId, requestId)) {
            mergedInfo?.let { info ->
                _currentSongAudioTechnicalInfo.value = SongAudioTechnicalInfo(songId, info)
            }
        }
    }

    fun playSong(song: Song) {
        playSong(song, null, null)
    }

    /**
     * Reproducción pedida desde el panel de inicio. Si la canción ya está en la
     * cola activa se conserva ese contexto; si no, se reproduce dentro de la
     * biblioteca completa (la cola activa podría no contenerla y `playSong`
     * terminaría sin reproducir nada).
     */
    fun playSongFromDashboard(song: Song) {
        if (activeQueueSongs().any { it.id == song.id }) {
            playSong(song)
        } else {
            playSong(song, PlaybackContext.Library, _songs.value)
        }
    }

    /**
     * Registra el inicio en el historial y prepara la estadística pendiente.
     * El historial sigue reflejando lo que el usuario pulsa; la estadística solo
     * cuenta la reproducción cuando se cumple la regla de last.fm.
     *
     * `playSong` avisa en cuanto el usuario pulsa y Media3 emite después
     * `onMediaItemTransition` con la misma canción. La ventana de deduplicación
     * evita preparar dos veces ese único inicio sin perder las transiciones
     * automáticas (siguiente canción, cola del servicio, etc.).
     */
    private fun registerPlayStart(songId: String, durationMs: Long) {
        if (songId.isBlank()) return
        val now = android.os.SystemClock.elapsedRealtime()
        val pending = pendingStatsPlay
        pendingStatsPlay = null
        if (pending?.first == songId && now - pending.second <= PLAY_DEDUPE_WINDOW_MS) {
            return
        }
        pendingStatsPlay = songId to now
        val duration = durationMs.takeIf { it > 0L } ?: _duration.value
        pendingScrobble = ScrobbleRule.thresholdFor(duration)?.let { threshold ->
            PendingScrobble(songId, threshold)
        }
        flushListening(listeningTracker.switchTo(songId, 0L))
        viewModelScope.launch { playbackHistoryStore.record(songId) }
    }

    /**
     * Confirma una sola reproducción cuando se ha escuchado lo suficiente.
     * Se llama al muestrear el reproductor, al pausar y al terminar la canción.
     */
    private fun maybeCommitScrobble() {
        val pending = pendingScrobble ?: return
        val listenedMs = listeningTracker.currentSongListenedMs()
        if (listenedMs < pending.thresholdMs) return
        pendingScrobble = null
        // El tiempo escuchado antes del umbral no tenía muestra donde apoyarse:
        // se vuelve a meter junto con el contador para no perderlo.
        listeningTracker.take()
        viewModelScope.launch {
            playbackStatsStore.recordPlay(pending.songId)
            playbackStatsStore.addListening(pending.songId, listenedMs)
        }
    }

    private fun flushListening(chunk: ListeningChunk?) {
        if (chunk == null || chunk.listenedMs <= 0L) return
        viewModelScope.launch { playbackStatsStore.addListening(chunk.songId, chunk.listenedMs) }
    }

    /** Volcado final: `viewModelScope` puede estar ya cancelado en `onCleared`. */
    private fun flushListeningNow() {
        val chunk = listeningTracker.take() ?: return
        runBlocking(Dispatchers.IO) {
            playbackStatsStore.addListening(chunk.songId, chunk.listenedMs)
        }
    }

    /**
     * Inicia la canción dentro de la secuencia desde la que se seleccionó.
     * La secuencia se entrega a Media3 una sola vez; los botones siguiente y
     * anterior navegan después por la cola del propio Player.
     */
    fun playSong(
        song: Song,
        context: PlaybackContext?,
        queue: List<Song>? = null
    ) {
        val requestedContext = context ?: playbackContext
        if (requestedContext is PlaybackContext.Custom && !_customLibrariesReady.value) {
            return
        }

        val decision = QueueStartPolicy.resolve(
            requestedContext = requestedContext,
            requestedSongId = song.id,
            requestedSongIds = queue?.map { it.id },
            librarySongIds = visibleLibrarySongs().map { it.id },
            currentContext = playbackContext,
            currentSnapshot = adHocSnapshot,
            newQueueId = { UUID.randomUUID().toString() }
        )
        if (decision is QueueStartDecision.SongNotInQueue) return

        val start = decision as QueueStartDecision.Start
        if (queue != null && song !in queue) return

        val previousContext = playbackContext
        val previousSnapshot = adHocSnapshot
        val previousAdHocQueueId = (previousContext as? PlaybackContext.AdHoc)?.queueId
        val nextAdHocQueueId = (start.context as? PlaybackContext.AdHoc)?.queueId
        if (previousAdHocQueueId != nextAdHocQueueId) {
            adHocSnapshotLoadJob?.cancel()
            adHocSnapshotLoadJob = null
            adHocSnapshotLoading = false
        }

        playbackContext = start.context
        adHocSnapshot = start.snapshot

        val queueContext = start.context
        val queueSongs = queue ?: activeQueueSongs()
        if (song !in queueSongs) {
            playbackContext = previousContext
            adHocSnapshot = previousSnapshot
            return
        }

        persistQueue(start.persistence)

        _playbackError.value = null
        _currentSongId.value = song.id
        _restoredSong.value = song
        _currentPosition.value = 0L
        _duration.value = song.duration
        lastSongStore.save(song, 0L, playbackContext)
        registerPlayStart(song.id, song.duration)
        playbackRestored = true
        cargarAudioTags(song)

        runOnController { controller ->
            val songs = queue ?: activeQueueSongs()
            val startIndex = songs.indexOfFirst { it.id == song.id }

            if (startIndex >= 0) {
                if (controllerHasQueue(controller, songs, queueContext)) {
                    controller.seekTo(startIndex, 0L)
                } else {
                    controller.setMediaItems(
                        songs.map { item -> item.toMediaItem(queueContext) },
                        startIndex,
                        0L
                    )
                    controller.shuffleModeEnabled = _isShuffleEnabled.value
                    controller.prepare()
                }
            } else {
                controller.setMediaItem(song.toMediaItem(queueContext))
                controller.shuffleModeEnabled = _isShuffleEnabled.value
                controller.prepare()
            }

            controller.play()
        }
    }

    /**
     * Serializa las escrituras del snapshot de cola y descarta operaciones
     * obsoletas. El último cambio de cola es el único que puede quedar
     * persistido.
     */
    private fun persistQueue(action: QueuePersistenceAction) {
        if (action == QueuePersistenceAction.None) return

        val token = queuePersistenceGate.next()
        viewModelScope.launch {
            queuePersistenceMutex.withLock {
                if (!queuePersistenceGate.isCurrent(token)) return@withLock

                val success = try {
                    when (action) {
                        is QueuePersistenceAction.Save -> activeQueueStore.save(action.snapshot)
                        QueuePersistenceAction.Clear -> activeQueueStore.clear()
                        QueuePersistenceAction.None -> true
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    false
                }

                if (queuePersistenceGate.isCurrent(token)) {
                    queuePersistenceFailed = !success
                }
            }
        }
    }

    private fun activeQueueSongs(): List<Song> {
        val customLibrarySongIds =
            (playbackContext as? PlaybackContext.Custom)?.let { context ->
                _customLibraries.value
                    .firstOrNull { it.id == context.libraryId }
                    ?.songIds
            }.orEmpty()
        val adHocSongIds =
            (playbackContext as? PlaybackContext.AdHoc)?.let { context ->
                adHocSnapshot
                    ?.takeIf { it.queueId == context.queueId }
                    ?.songIds
            }.orEmpty()

        return PlaybackQueue.songsFor(
            context = playbackContext,
            // _songs es la lista visible y ya respeta el orden elegido por el
            // usuario. Las listas personalizadas sustituyen este orden con su
            // propia secuencia persistida en PlaybackQueue.
            library = visibleLibrarySongs(),
            favoriteIds = _favoriteIds.value,
            customLibrarySongIds = customLibrarySongIds,
            adHocSongIds = adHocSongIds
        )
    }

    private fun visibleLibrarySongs(): List<Song> =
        _songs.value.ifEmpty { canonicalSongs }

    /** Actualiza Media3 solo cuando la lista contextual cambió. */
    private fun syncActiveQueue() {
        runOnController { controller ->
            if (playbackContext is PlaybackContext.Custom &&
                !_customLibrariesReady.value
            ) {
                return@runOnController
            }
            if (playbackContext is PlaybackContext.AdHoc &&
                (adHocSnapshotLoading || !libraryQueueReady)
            ) {
                return@runOnController
            }

            // Sin una cola activa la reproducción se construirá en playSong.
            if (controller.mediaItemCount == 0 && controller.currentMediaItem == null) {
                return@runOnController
            }

            val queueContext = playbackContext
            val songs = activeQueueSongs()
            if (controllerHasQueue(controller, songs, queueContext)) {
                return@runOnController
            }

            val currentId = controller.currentMediaItem?.mediaId ?: _currentSongId.value
            val previousIndex = controller.currentMediaItemIndex
            val targetIndex = PlaybackQueue.resolveIndexAfterChange(
                ids = songs.map(Song::id),
                currentId = currentId,
                previousIndex = previousIndex
            )

            if (songs.isEmpty() || targetIndex < 0) {
                controller.clearMediaItems()
                controller.pause()
                _currentSongId.value = null
                _restoredSong.value = null
                lastSongStore.clear()
                return@runOnController
            }

            val targetSong = songs[targetIndex]
            val currentSongKept = targetSong.id == currentId
            val wasPlaying = controller.isPlaying || controller.playWhenReady
            val position = if (currentSongKept) {
                controller.currentPosition.coerceAtLeast(0L)
            } else {
                0L
            }

            controller.setMediaItems(
                songs.map { it.toMediaItem(queueContext) },
                targetIndex,
                position
            )
            controller.shuffleModeEnabled = _isShuffleEnabled.value
            controller.repeatMode = PlaybackRepeatPolicy.toPlayerMode(_repeatMode.value)
            controller.prepare()
            controller.playWhenReady = wasPlaying

            if (!currentSongKept) {
                _currentSongId.value = targetSong.id
                _restoredSong.value = targetSong
                _currentPosition.value = 0L
                _duration.value = targetSong.duration
                lastSongStore.save(targetSong, 0L, queueContext)
                cargarAudioTags(targetSong)
            }
        }
    }

    private fun controllerHasQueue(
        controller: MediaController,
        songs: List<Song>,
        context: PlaybackContext
    ): Boolean {
        if (controller.mediaItemCount != songs.size) return false

        val expectedType = PlaybackContext.metadataType(context)
        val expectedLibraryId = PlaybackContext.metadataLibraryId(context)
        val expectedQueueId = PlaybackContext.metadataQueueId(context)

        for (index in songs.indices) {
            val item = controller.getMediaItemAt(index)
            if (item.mediaId != songs[index].id) return false

            val extras = item.mediaMetadata.extras
            if (extras?.getString(PlaybackContext.METADATA_CONTEXT_TYPE) != expectedType) {
                return false
            }
            if (extras?.getString(PlaybackContext.METADATA_LIBRARY_ID) != expectedLibraryId) {
                return false
            }
            if (expectedQueueId != null &&
                extras?.getString(PlaybackContext.METADATA_QUEUE_ID) != expectedQueueId
            ) {
                return false
            }
        }

        return true
    }

    private fun runOnController(action: (MediaController) -> Unit) {
        val connected = controller

        if (connected != null) {
            action(connected)
        } else {
            pendingAction = action
        }
    }

    fun togglePlayPause() {
        // Un error deja el player en IDLE: solo en ese caso hace falta preparar
        // antes del reintento explícito. No se toca STATE_ENDED.
        if (_playbackError.value != null) {
            _playbackError.value = null
            runOnController { controller ->
                if (controller.playbackState == Player.STATE_IDLE) {
                    controller.prepare()
                }
                controller.play()
            }
            return
        }

        runOnController { controller ->
            if (controller.isPlaying) {
                controller.pause()
            } else {
                controller.play()
            }
        }
    }

    fun toggleShuffle() {
        _isShuffleEnabled.value = !_isShuffleEnabled.value

        runOnController { controller ->
            controller.shuffleModeEnabled = _isShuffleEnabled.value
        }
    }

    fun toggleRepeat() {
        _repeatMode.value = when (_repeatMode.value) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }

        applyRepeatModeToPlayer()
    }

    private fun applyRepeatModeToPlayer() {
        val mode = PlaybackRepeatPolicy.toPlayerMode(_repeatMode.value)

        runOnController { controller ->
            controller.repeatMode = mode
        }
    }

    fun nextSong() {
        navigateBy(offset = 1)
    }

    fun previousSong() {
        navigateBy(offset = -1)
    }

    private fun navigateBy(offset: Int) {
        runOnController { controller ->
            if (controller.mediaItemCount == 0) return@runOnController
            _playbackError.value = null
            if (offset > 0) {
                controller.seekToNextMediaItem()
            } else {
                controller.seekToPreviousMediaItem()
            }
        }
    }

    fun toggleFavorite(songId: String) {
        android.util.Log.d(
            "JexFavorites",
            "ViewModel: toggleFavorite called"
        )

        viewModelScope.launch {
            try {
                android.util.Log.d(
                    "JexFavorites",
                    "Saving favorite: $songId"
                )

                favoritesStore.toggleFavorite(songId)

                android.util.Log.d(
                    "JexFavorites",
                    "Favorite saved successfully"
                )

            } catch (e: Exception) {
                android.util.Log.e(
                    "JexFavorites",
                    "Error saving favorite",
                    e
                )
            }
        }
    }

    fun seekTo(position: Long) {
        _currentPosition.value = position
        listeningTracker.onSeek(position)
        _restoredSong.value?.let { lastSongStore.save(it, position, playbackContext) }
        runOnController { controller ->
            controller.seekTo(position)
        }
    }

    /**
     * Posición actual del reproductor. La pantalla de letras la consulta con
     * más frecuencia que [currentPosition] para animar el karaoke sin esperar
     * al muestreo de 500 ms.
     */
    fun currentPlaybackPositionMs(): Long =
        controller?.currentPosition?.coerceAtLeast(0L) ?: _currentPosition.value

    private fun startProgressTracking() {
        viewModelScope.launch {
            while (true) {
                controller?.let { controller ->
                    if (controller.isPlaying) {
                        val position = controller.currentPosition.coerceAtLeast(0L)
                        _currentPosition.value = position
                        _duration.value = controller.duration.coerceAtLeast(0L)
                        _restoredSong.value?.let {
                            lastSongStore.save(it, position, playbackContext)
                        }
                        listeningTracker.onSample(_currentSongId.value, position, true)
                        maybeCommitScrobble()
                        val pending = listeningTracker.peek()
                        if (pending != null && pending.listenedMs >= LISTENING_FLUSH_INTERVAL_MS) {
                            flushListening(listeningTracker.take())
                        }
                    } else {
                        flushListening(listeningTracker.take())
                    }
                }

                delay(500)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        scanJob?.cancel()
        runCatching { flushListeningNow() }
        controller?.removeListener(playerListener)
        controller = null
        pendingAction = null
        _restoredSong.value?.let { lastSongStore.save(it, _currentPosition.value, playbackContext) }
        MediaController.releaseFuture(controllerFuture)
    }
}

private const val CUSTOM_LIBRARIES_SAVE_FAILED = "No se pudieron guardar las listas."

private fun Song.toMediaItem(context: PlaybackContext): MediaItem {
    val artwork = albumArtUri
    val extras = Bundle().apply {
        putString(
            PlaybackContext.METADATA_CONTEXT_TYPE,
            PlaybackContext.metadataType(context)
        )
        PlaybackContext.metadataLibraryId(context)?.let { libraryId ->
            putString(PlaybackContext.METADATA_LIBRARY_ID, libraryId)
        }
        PlaybackContext.metadataQueueId(context)?.let { queueId ->
            putString(PlaybackContext.METADATA_QUEUE_ID, queueId)
        }
    }
    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumTitle(album)
        .setExtras(extras)
        .apply { if (artwork != null) setArtworkUri(artwork) }
        .build()

    return MediaItem.Builder()
        .setUri(uri)
        .setMediaId(id)
        .setMediaMetadata(metadata)
        .build()
}


private fun MediaItem.toSongFallback(): Song? {
    val id = mediaId.takeIf { it.isNotBlank() } ?: return null
    val uri = localConfiguration?.uri ?: return null
    return Song(
        id = id,
        title = mediaMetadata.title?.toString().orEmpty().ifBlank { "Sin título" },
        artist = mediaMetadata.artist?.toString().orEmpty(),
        album = mediaMetadata.albumTitle?.toString().orEmpty(),
        duration = 0L,
        uri = uri,
        albumArtUri = mediaMetadata.artworkUri
    )
}
