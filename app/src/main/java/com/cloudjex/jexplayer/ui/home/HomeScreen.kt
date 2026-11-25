package com.cloudjex.jexplayer.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import androidx.compose.ui.platform.LocalDensity
import com.cloudjex.jexplayer.data.artwork.ArtworkRepository
import com.cloudjex.jexplayer.data.local.AlbumArtStore
import com.cloudjex.jexplayer.data.model.MusicFolder
import com.cloudjex.jexplayer.data.model.Song
import com.cloudjex.jexplayer.viewmodel.MusicViewModel
import com.cloudjex.jexplayer.viewmodel.RepeatMode
import com.cloudjex.jexplayer.viewmodel.PlaybackContext
import com.cloudjex.jexplayer.viewmodel.shouldShowEmptyLibrary
import com.cloudjex.jexplayer.ui.icons.JexSymbol
import com.cloudjex.jexplayer.ui.icons.JexSymbolIcon
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.shareIn

@Composable
fun HomeScreen(
    viewModel: MusicViewModel,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    listState: LazyListState = rememberLazyListState(),
    pendingFollowId: String? = null,
    onPendingFollowHandled: (String) -> Unit = {},
    onOpenSettings: () -> Unit,
    bottomContentPadding: Dp = 0.dp,
    onOpenSearch: () -> Unit = {},
    selectedFolderUri: String? = null,
    onFolderSelected: (String?) -> Unit = {},
    pendingOpenFavorites: Boolean = false,
    onOpenFavoritesHandled: () -> Unit = {}
) {
    val songs by viewModel.songs.collectAsState()
    val favoriteIds by viewModel.favoriteIds.collectAsState()
    val folders by viewModel.folders.collectAsState()
    val revokedFolderUris by viewModel.revokedFolderUris.collectAsState()
    val folderMessage by viewModel.folderMessage.collectAsState()
    val isScanning by viewModel.isScanning.collectAsState()
    val isLibraryInitialized by viewModel.isLibraryInitialized.collectAsState()
    val customLibraries by viewModel.customLibraries.collectAsState()
    val customLibrariesReady by viewModel.customLibrariesReady.collectAsState()
    val libraryMessage by viewModel.libraryMessage.collectAsState()
    val librarySortSettings by viewModel.librarySortSettings.collectAsState()

    var showFilters by rememberSaveable { mutableStateOf(false) }
    var showFavoritesPlaylist by rememberSaveable {
        mutableStateOf(false)
    }
    var selectedLibraryId by rememberSaveable { mutableStateOf<String?>(null) }
    var libraryDialogSongId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(customLibraries, customLibrariesReady, selectedLibraryId) {
        if (customLibrariesReady &&
            selectedLibraryId != null &&
            customLibraries.none { it.id == selectedLibraryId }
        ) {
            selectedLibraryId = null
        }
    }

    LaunchedEffect(songs, libraryDialogSongId) {
        if (libraryDialogSongId != null &&
            songs.none { it.id == libraryDialogSongId }
        ) {
            libraryDialogSongId = null
        }
    }

    LaunchedEffect(pendingOpenFavorites) {
        if (pendingOpenFavorites) {
            selectedLibraryId = null
            showFavoritesPlaylist = true
            onOpenFavoritesHandled()
        }
    }

    BackHandler(
        enabled = (selectedLibraryId != null || showFavoritesPlaylist) &&
            libraryDialogSongId == null
    ) {
        if (selectedLibraryId != null) {
            selectedLibraryId = null
        } else {
            showFavoritesPlaylist = false
        }
    }

    // Estas proyecciones no dependen del progreso. Al recordarlas, una actualización
    // del reproductor no recorre una biblioteca de miles de entradas.
    val filteredSongs = remember(songs, selectedFolderUri) {
        songs.filter { song ->
            selectedFolderUri == null || song.id.startsWith("${selectedFolderUri}/")
        }
    }
    val favoriteSongs = remember(songs, favoriteIds) {
        songs.filter { it.id in favoriteIds }
    }

    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {

            // Un estado guardado de una versión anterior podía apuntar a la
            // extinta pestaña Carpetas; cualquier valor desconocido cae en Música.
            val section = if (selectedTab == 1) 1 else 0

            LibraryHeader(
                isScanning = isScanning,
                onSearch = onOpenSearch,
                onSettings = onOpenSettings
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LibrarySectionSelector(
                    selectedTab = section,
                    onTabSelected = onTabSelected
                )
                Spacer(modifier = Modifier.weight(1f))
                // El orden solo aplica a la biblioteca de canciones.
                if (section == 0) {
                    LibrarySortButton(
                        settings = librarySortSettings,
                        onSelect = viewModel::setLibrarySort
                    )
                }
            }

            // Cambia el contenido según la sección seleccionada
            when (section) {

            // PESTAÑA 0: MÚSICA
            0 -> {
                LibrarySummary(songCount = songs.size)
                if (showFilters) {
                    FoldersFilterRow(
                        folders = folders,
                        revokedFolderUris = revokedFolderUris,
                        selectedFolderUri = selectedFolderUri,
                        onFolderSelected = onFolderSelected
                    )
                }

                folderMessage?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(
                            horizontal = 20.dp,
                            vertical = 2.dp
                        )
                    )
                }

                Box(modifier = Modifier.weight(1f)) {
                    // Mientras la caché restaura (sin scan activo ni primera
                    // publicación) la biblioteca no está vacía: no se muestra
                    // el estado vacío prematuro.
                    if (filteredSongs.isEmpty() &&
                        shouldShowEmptyLibrary(isScanning, isLibraryInitialized)
                    ) {
                        EmptyLibrary(
                            message = when {
                                selectedFolderUri != null ->
                                    "No se encontraron canciones con estos filtros."

                                isScanning ->
                                    "Escaneando carpetas…"

                                else ->
                                    "No se encontraron archivos de audio en las carpetas seleccionadas."
                            }
                        )
                    } else {
                        LibrarySongList(
                            filteredSongs = filteredSongs,
                            favoriteIds = favoriteIds,
                            viewModel = viewModel,
                            listState = listState,
                            pendingFollowId = pendingFollowId,
                            bottomContentPadding = bottomContentPadding,
                            onPendingFollowHandled = onPendingFollowHandled,
                            onAddToLibrary = { song ->
                                libraryDialogSongId = song.id
                            }
                        )
                    }
                }
            }

            // PESTAÑA 1: LISTAS
            1 -> {
                // La pestaña de música no necesita observar la canción actual; al
                // recogerlo aquí, un cambio de pista no recompone la biblioteca.
                val currentSongId by viewModel.currentSongId.collectAsState()
                val selectedLibrary = selectedLibraryId?.let { id ->
                    customLibraries.firstOrNull { it.id == id }
                }

                when {
                    selectedLibrary != null -> {
                        CustomLibraryDetail(
                            modifier = Modifier.weight(1f),
                            viewModel = viewModel,
                            library = selectedLibrary,
                            songs = songs,
                            favoriteIds = favoriteIds,
                            currentSongId = currentSongId,
                            onBack = { selectedLibraryId = null },
                            bottomContentPadding = bottomContentPadding,
                            onAddToLibrary = { song ->
                                libraryDialogSongId = song.id
                            }
                        )
                    }

                    showFavoritesPlaylist -> {
                        FavoritesPlaylist(
                            modifier = Modifier.weight(1f),
                            viewModel = viewModel,
                            favoriteSongs = favoriteSongs,
                            currentSongId = currentSongId,
                            onBack = { showFavoritesPlaylist = false },
                            bottomContentPadding = bottomContentPadding,
                            onAddToLibrary = { song ->
                                libraryDialogSongId = song.id
                            }
                        )
                    }

                    else -> {
                        CustomLibrariesOverview(
                            modifier = Modifier.weight(1f),
                            viewModel = viewModel,
                            songs = songs,
                            favoriteCount = favoriteSongs.size,
                            customLibraries = customLibraries,
                            customLibrariesReady = customLibrariesReady,
                            libraryMessage = libraryMessage,
                            bottomContentPadding = bottomContentPadding,
                            onOpenFavorites = {
                                selectedLibraryId = null
                                showFavoritesPlaylist = true
                            },
                            onOpenLibrary = { libraryId ->
                                showFavoritesPlaylist = false
                                selectedLibraryId = libraryId
                            }
                        )
                    }
                }
            }
            }
        }

        libraryDialogSongId?.let { songId ->
            songs.firstOrNull { it.id == songId }?.let { song ->
                AddToLibraryDialog(
                    viewModel = viewModel,
                    song = song,
                    libraries = customLibraries,
                    librariesReady = customLibrariesReady,
                    onToggle = { libraryId ->
                        viewModel.toggleSongInCustomLibrary(libraryId, song.id)
                    },
                    onDismiss = { libraryDialogSongId = null }
                )
            }
        }

    }

}

@Composable
private fun FavoritesPlaylist(
    modifier: Modifier = Modifier,
    viewModel: MusicViewModel,
    favoriteSongs: List<Song>,
    currentSongId: String?,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onAddToLibrary: (Song) -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Text(
            text = "← Favoritos",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier
                .clickable(onClick = onBack)
                .padding(bottom = 16.dp)
        )

        if (favoriteSongs.isEmpty()) {
            Text(
                text = "Todavía no tienes canciones favoritas.",
                style = MaterialTheme.typography.bodyMedium
            )
        } else {
            val listState = rememberLazyListState()
            val scrollIdle = rememberScrollIdleSignal(listState)
            LazyColumn(
                state = listState,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    top = 0.dp,
                    bottom = bottomContentPadding + 8.dp
                )
            ) {
                items(
                    favoriteSongs,
                    key = { it.id },
                    contentType = { "song" }
                ) { song ->
                    SongItem(
                        song = song,
                        isCurrent = song.id == currentSongId,
                        isFavorite = true,
                        onClick = {
                            viewModel.playSong(song, PlaybackContext.Favorites, favoriteSongs)
                        },
                        onFavoriteClick = {
                            viewModel.toggleFavorite(song.id)
                        },
                        onAddToLibraryClick = {
                            onAddToLibrary(song)
                        },
                        scrollIdle = scrollIdle
                    )
                }
            }
        }
    }
}

@Composable
private fun LibrarySongList(
    filteredSongs: List<Song>,
    favoriteIds: Set<String>,
    viewModel: MusicViewModel,
    listState: LazyListState,
    bottomContentPadding: Dp,
    pendingFollowId: String?,
    onPendingFollowHandled: (String) -> Unit,
    onAddToLibrary: (Song) -> Unit
) {
    val currentSongId by viewModel.currentSongId.collectAsState()
    var observedSongId by remember { mutableStateOf(currentSongId) }
    var hasObservedSong by remember { mutableStateOf(false) }
    var localFollowId by remember { mutableStateOf<String?>(null) }

    // Una sola señal de scroll para toda la lista: las filas no registran
    // observadores propios del estado de scroll.
    val scrollIdle = rememberScrollIdleSignal(listState)

    // Solo una nueva identidad de canción genera una solicitud. Los cambios de
    // progreso, reproducción y visualizador no pasan por este efecto.
    LaunchedEffect(currentSongId) {
        if (!hasObservedSong) {
            hasObservedSong = true
            observedSongId = currentSongId
        } else if (
            currentSongId != null &&
            currentSongId != observedSongId
        ) {
            observedSongId = currentSongId
            localFollowId = currentSongId
        }
    }

    val followId = pendingFollowId ?: localFollowId
    LaunchedEffect(followId, filteredSongs) {
        val songId = followId ?: return@LaunchedEffect
        val index = filteredSongs.indexOfFirst { it.id == songId }
        if (index == -1) return@LaunchedEffect

        // Mantener una canción ya visible evita reposicionamientos innecesarios.
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            listState.scrollToItem(index)
        }

        if (pendingFollowId == songId) onPendingFollowHandled(songId)
        if (localFollowId == songId) localFollowId = null
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            // Expone un recurso estable para el Macrobenchmark de scroll.
            .testTag("library_list")
            .semantics { testTagsAsResourceId = true },
        state = listState,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            top = 8.dp,
            bottom = bottomContentPadding + 8.dp
        )
    ) {
        items(
            items = filteredSongs,
            key = { it.id },
            contentType = { "song" }
        ) { song ->
            SongItem(
                song = song,
                isCurrent = song.id == currentSongId,
                isFavorite = song.id in favoriteIds,
                onClick = { viewModel.playSong(song, PlaybackContext.Library, filteredSongs) },
                onFavoriteClick = { viewModel.toggleFavorite(song.id) },
                onAddToLibraryClick = { onAddToLibrary(song) },
                scrollIdle = scrollIdle
            )
        }
    }
}

@Composable
private fun LibraryHeader(
    isScanning: Boolean,
    onSearch: () -> Unit,
    onSettings: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = "Biblioteca",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (isScanning) "Actualizando tu música…" else "Tu música local",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        IconButton(onClick = onSearch) {
            JexSymbolIcon(
                symbol = JexSymbol.Search,
                contentDescription = "Buscar canciones",
                tint = MaterialTheme.colorScheme.onSurface
            )
        }

        IconButton(onClick = onSettings) {
            JexSymbolIcon(
                symbol = JexSymbol.Settings,
                contentDescription = "Ajustes",
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
    }

    if (isScanning) {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 2.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    }
}

/**
 * Selector compacto de sección. La píldora activa usa el acento del tema y la
 * inactiva queda como texto discreto; los colores se animan al cambiar.
 */
@Composable
private fun LibrarySectionSelector(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf("Música", "Listas").forEachIndexed { index, label ->
            SectionChip(
                label = label,
                selected = selectedTab == index,
                onClick = { onTabSelected(index) }
            )
        }
    }
}

@Composable
private fun SectionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    val container by animateColorAsState(
        targetValue = if (selected) accent.copy(alpha = 0.18f) else Color.Transparent,
        animationSpec = tween(180),
        label = "sectionChipContainer"
    )
    val content by animateColorAsState(
        targetValue = if (selected) accent
        else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(180),
        label = "sectionChipContent"
    )
    val border by animateColorAsState(
        targetValue = if (selected) accent.copy(alpha = 0.55f)
        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        animationSpec = tween(180),
        label = "sectionChipBorder"
    )

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = container,
        border = BorderStroke(1.dp, border)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = content
        )
    }
}

@Composable
private fun LibrarySummary(songCount: Int) {
    Text(
        text = if (songCount == 1) "1 canción" else "$songCount canciones",
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
    )
}

@Composable
private fun FoldersFilterRow(
    folders: List<MusicFolder>,
    revokedFolderUris: Set<String>,
    selectedFolderUri: String?,
    onFolderSelected: (String?) -> Unit
) {
    if (folders.isEmpty()) return

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = selectedFolderUri == null,
                onClick = { onFolderSelected(null) },
                label = { Text("Todas") },
                leadingIcon = {
                    JexSymbolIcon(
                        symbol = JexSymbol.LibraryMusic,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            )
            folders.forEach { folder ->
                val isRevoked = folder.uri in revokedFolderUris
                FilterChip(
                    selected = selectedFolderUri == folder.uri,
                    onClick = { onFolderSelected(folder.uri) },
                    label = {
                        Text(
                            text = folder.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 160.dp)
                        )
                    },
                    leadingIcon = {
                        JexSymbolIcon(
                            symbol = JexSymbol.Folder,
                            contentDescription = null,
                            tint = if (isRevoked) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    border = if (isRevoked) androidx.compose.material3.FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selectedFolderUri == folder.uri,
                        borderColor = MaterialTheme.colorScheme.error
                    ) else null
                )
            }
        }

        if (revokedFolderUris.isNotEmpty()) {
            Text(
                text = "Permiso revocado en ${revokedFolderUris.size} carpeta(s): vuelve a seleccionarla.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
            )
        }

    }
}

/**
 * Señal compartida de "la lista está en reposo" para todas las filas.
 *
 * Antes cada fila observaba `isScrollInProgress` con su propio `snapshotFlow`.
 * Como `snapshotFlow` sin un `SnapshotFlowManager` compartido crea uno por
 * llamada, la biblioteca llegó a registrar un observador de snapshot por fila
 * visible: durante un fling las filas entran y salen constantemente y cada una
 * registraba y deregistraba su observador en el hilo principal.
 *
 * Aquí el `snapshotFlow` se crea una sola vez por lista y se comparte con
 * `shareIn`, de modo que el flujo ascendente se recoge una única vez y hay un
 * solo observador. Las filas reciben el valor por un Flow y lo leen dentro de
 * su propia corrutina, no durante la composición, así que iniciar o terminar
 * un gesto sigue sin recomponer las filas.
 */
@Composable
internal fun rememberScrollIdleSignal(listState: LazyListState): Flow<Boolean> {
    val scope = rememberCoroutineScope()
    return remember(listState, scope) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .shareIn(scope, SharingStarted.WhileSubscribed(), replay = 1)
    }
}

@Composable
internal fun SongArtwork(
    song: Song,
    size: Dp,
    cornerRadius: Dp,
    scrollIdle: Flow<Boolean>? = null
) {
    val placeholderColor = MaterialTheme.colorScheme.secondaryContainer
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val density = LocalDensity.current
    val context = LocalPlatformContext.current
    val repository = remember(context) { ArtworkRepository.from(context) }
    val sizePx = with(density) { size.roundToPx() }
    val cacheKey = remember(song.albumArtUri, sizePx) {
        song.albumArtUri?.let {
            "${AlbumArtStore.contentCacheKey(it.toString())}|$sizePx"
        }
    }
    val imageRequest = remember<ImageRequest?>(song.albumArtUri, cacheKey) {
        val artworkUri = song.albumArtUri
        val key = cacheKey
        if (artworkUri != null && key != null) {
            ImageRequest.Builder(context)
                .data(artworkUri)
                // Se decodifica solo al tamaño de la fila, nunca a resolución
                // completa. La clave por contenido permite que todas las pistas
                // del mismo álbum reutilicen un único bitmap en memoria.
                .size(sizePx)
                .memoryCacheKey(key)
                .build()
        } else {
            null
        }
    }

    // La consulta a la caché de Coil es síncrona pero barata: no hace E/S ni
    // decodifica. Si la portada ya está en memoria se muestra durante el scroll.
    var image by remember(cacheKey) {
        mutableStateOf(cacheKey?.let(repository::peek))
    }

    LaunchedEffect(cacheKey, imageRequest, scrollIdle) {
        val key = cacheKey ?: return@LaunchedEffect
        val request = imageRequest ?: return@LaunchedEffect
        if (image != null) return@LaunchedEffect

        suspend fun loadWhenIdle() {
            if (image == null) {
                repository.load(key, request)?.let { image = it }
            }
        }

        val idle = scrollIdle
        if (idle == null) {
            loadWhenIdle()
        } else {
            // La señal se observa desde la corrutina, no desde la composición:
            // empezar o terminar un gesto ya no recompone las filas.
            idle.collectLatest { scrolling ->
                if (!scrolling) loadWhenIdle()
            }
        }
    }

    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(placeholderColor)
    ) {
        image?.let { bitmap ->
            Image(
                bitmap = bitmap,
                contentDescription = song.album,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        }
    }
}

@Composable
internal fun SongItem(
    song: Song,
    isCurrent: Boolean,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onFavoriteClick: () -> Unit,
    onAddToLibraryClick: () -> Unit,
    onRemoveFromLibraryClick: (() -> Unit)? = null,
    scrollIdle: Flow<Boolean>? = null
) {
    var listActionsExpanded by remember { mutableStateOf(false) }
    val durationLabel = remember(song.duration) { formatDuration(song.duration) }
    val artistLabel = remember(song.artist) {
        song.artist.ifBlank { "Artista desconocido" }
    }
    val rowShape = remember { RoundedCornerShape(14.dp) }

    JexOutlinedCard(
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
        shape = rowShape,
        // La fila activa se reconoce por un tinte y un borde finos, sin
        // convertirla en un bloque de color sólido.
        containerColor = if (isCurrent) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.18f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f)
        },
        border = if (isCurrent) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SongArtwork(
                song = song,
                size = 82.dp,
                cornerRadius = 10.dp,
                scrollIdle = scrollIdle
            )

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = artistLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (song.album.isNotBlank()) {
                    Text(
                        text = song.album,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = durationLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        IconButton(
                            onClick = {
                                if (onRemoveFromLibraryClick == null) {
                                    onAddToLibraryClick()
                                } else {
                                    listActionsExpanded = true
                                }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            JexSymbolIcon(
                                symbol = JexSymbol.QueueMusic,
                                contentDescription = if (onRemoveFromLibraryClick == null) {
                                    "Añadir a lista"
                                } else {
                                    "Acciones de lista"
                                },
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp)
                            )
                        }

                        if (onRemoveFromLibraryClick != null) {
                            DropdownMenu(
                                expanded = listActionsExpanded,
                                onDismissRequest = { listActionsExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Añadir a lista") },
                                    leadingIcon = {
                                        JexSymbolIcon(
                                            symbol = JexSymbol.QueueMusic,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    },
                                    onClick = {
                                        listActionsExpanded = false
                                        onAddToLibraryClick()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Quitar de esta lista") },
                                    leadingIcon = {
                                        JexSymbolIcon(
                                            symbol = JexSymbol.Close,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    },
                                    onClick = {
                                        listActionsExpanded = false
                                        onRemoveFromLibraryClick()
                                    }
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onFavoriteClick,
                        modifier = Modifier.size(34.dp)
                    ) {
                        JexSymbolIcon(
                            symbol = JexSymbol.Favorite,
                            contentDescription = if (isFavorite) {
                                "Quitar de favoritos"
                            } else {
                                "Agregar a favoritos"
                            },
                            tint = if (isFavorite) {
                                androidx.compose.ui.graphics.Color(0xFFE57373)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLibrary(message: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
internal fun MiniPlayer(
    song: Song,
    isPlaying: Boolean,
    isShuffleEnabled: Boolean,
    repeatMode: RepeatMode,
    playbackErrorMessage: String? = null,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onOpenPlayer: () -> Unit,
    onArtworkPositioned: (Rect) -> Unit = {},
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 2.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onOpenPlayer),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.onGloballyPositioned {
                        onArtworkPositioned(it.boundsInRoot())
                    }
                ) {
                    SongArtwork(song = song, size = 48.dp, cornerRadius = 12.dp)
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = playbackErrorMessage
                            ?: song.artist.ifBlank { "Artista desconocido" },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (playbackErrorMessage != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            IconButton(onClick = onShuffle, modifier = Modifier.size(36.dp)) {
                JexSymbolIcon(
                    symbol = JexSymbol.Shuffle,
                    contentDescription = "Aleatorio",
                    tint = if (isShuffleEnabled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp)
                )
            }

            IconButton(onClick = onPrevious, modifier = Modifier.size(36.dp)) {
                JexSymbolIcon(
                    symbol = JexSymbol.SkipPrevious,
                    contentDescription = "Anterior",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }

            PlayPauseButton(isPlaying = isPlaying, onClick = onPlayPause, size = 44.dp)

            IconButton(onClick = onNext, modifier = Modifier.size(36.dp)) {
                JexSymbolIcon(
                    symbol = JexSymbol.SkipNext,
                    contentDescription = "Siguiente",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(onClick = onRepeat, modifier = Modifier.size(36.dp)) {
                JexSymbolIcon(
                    symbol = if (repeatMode == RepeatMode.ONE) JexSymbol.RepeatOne
                    else JexSymbol.Repeat,
                    contentDescription = "Repetición",
                    tint = if (repeatMode == RepeatMode.OFF) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
internal fun PlayPauseButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
    size: Dp = 48.dp
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        JexSymbolIcon(
            symbol = if (isPlaying) JexSymbol.Pause else JexSymbol.PlayArrow,
            contentDescription = if (isPlaying) "Pausar" else "Reproducir",
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(if (size == 48.dp) 22.dp else 20.dp)
        )
    }
}

private fun formatDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60

    return buildString(8) {
        append(minutes)
        append(':')
        if (seconds < 10) append('0')
        append(seconds)
    }
}
