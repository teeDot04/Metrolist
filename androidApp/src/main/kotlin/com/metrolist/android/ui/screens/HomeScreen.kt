/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.ui.screens

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.android.LocalMiniPlayerBottomInset
import com.metrolist.android.LocalStartupPresentation
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.android.ui.component.tabContentTopPadding
import com.metrolist.android.ui.components.handleItemClick
import com.metrolist.android.ui.menu.MediaMenuBottomSheet
import com.metrolist.android.ui.utils.playSong
import com.metrolist.android.viewmodels.HomeViewModel
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.home_load_failed
import com.metrolist.shared.generated.resources.home_offline_empty
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.no_playable_items
import com.metrolist.shared.generated.resources.pin_to_speed_dial
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.player_not_ready
import com.metrolist.shared.generated.resources.recognize_music
import com.metrolist.shared.generated.resources.refresh
import com.metrolist.shared.generated.resources.refreshing
import com.metrolist.shared.generated.resources.show_more
import com.metrolist.shared.generated.resources.shuffle
import com.metrolist.shared.generated.resources.speed_dial
import com.metrolist.shared.generated.resources.try_again
import com.metrolist.shared.generated.resources.unpin_from_speed_dial
import com.metrolist.shared.model.BrowseItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.isAvailableOffline
import com.metrolist.shared.settings.LibraryFilterType
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.components.HomeLoadingPlaceholder
import com.metrolist.shared.ui.components.PlayerMenuAction
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.components.RefreshIndicator
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.localizedYouTubeRequestError
import com.metrolist.shared.ui.menu.MediaMenuModel
import com.metrolist.shared.ui.menu.MediaMenuSheetContent
import com.metrolist.shared.ui.navigation.LocalRootContentActive
import com.metrolist.shared.ui.requestErrorMessage
import com.metrolist.shared.ui.screens.HomeContent
import com.metrolist.shared.ui.screens.HomeShelf
import com.metrolist.shared.ui.screens.homeContentText
import com.metrolist.shared.ui.wrapped.WrappedHomeCard
import com.metrolist.shared.viewmodels.HomeFeedMode
import com.metrolist.shared.viewmodels.HomeViewModel as SharedHomeViewModel
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import java.io.File
import java.net.URI

private val AlwaysEnabledHomeItem: (YTItem) -> Boolean = { true }

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalFoundationApi::class,
    ExperimentalMaterial3ExpressiveApi::class,
)
@Composable
fun HomeScreen(
    onNavigateToAlbum: (String) -> Unit = {},
    onNavigateToArtist: (String) -> Unit = {},
    onNavigateToPlaylist: (String, String?) -> Unit = { _, _ -> },
    onNavigateToPodcast: (String) -> Unit = {},
    onNavigateToRecognition: () -> Unit = {},
    onNavigateToWrapped: () -> Unit = {},
    onNavigateToBrowse: (String, String?, String) -> Unit = { _, _, _ -> },
    onNavigateToVideoBrowse: (String, String?, String) -> Unit = onNavigateToBrowse,
    onNavigateToHomeSection: (HomeShelf) -> Unit = {},
    onNavigateToLibrary: (LibraryFilterType?) -> Unit = {},
    floatingActionsBottomInset: State<Dp>,
    scrollToTopEvents: Flow<Long> = emptyFlow(),
    viewModel: HomeViewModel = koinViewModel<HomeViewModel>(),
) {
    val playerNotReadyText = stringResource(Res.string.player_not_ready)
    val noPlayableItemsText = stringResource(Res.string.no_playable_items)
    val shuffleText = stringResource(Res.string.shuffle)
    val playText = stringResource(Res.string.play)

    val rootActive = LocalRootContentActive.current
    val context = LocalContext.current
    val uiState by viewModel.shared.uiState.collectAsStateWithLifecycle()
    val startupPresentation = LocalStartupPresentation.current
    SideEffect { startupPresentation?.homeCacheReady = !uiState.isRestoringCache }
    val playerConnection = LocalPlayerConnection.current
    val currentSong = playerConnection?.currentSong?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
    val isPlaying = playerConnection?.isPlaying?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
    val database: MusicDatabase = koinInject()
    val scope = rememberCoroutineScope()
    val networkState by PlaybackNetworkStateStore.state.collectAsStateWithLifecycle()
    val isOffline = !networkState.connected
    val cachedSongIds by remember(database, isOffline) {
        if (isOffline) {
            database
                .dao()
                .cachedAudioIds()
                .map { it.toSet() }
                .distinctUntilChanged()
        } else {
            emptyFlow()
        }
    }.collectAsStateWithLifecycle(initialValue = emptySet())
    val isHomeItemEnabled: (YTItem) -> Boolean =
        remember(uiState.feedMode, isOffline, cachedSongIds) {
            if (uiState.feedMode == HomeFeedMode.OFFLINE || !isOffline) {
                AlwaysEnabledHomeItem
            } else {
                { item -> item.isAvailableOffline(cachedSongIds) }
            }
        }

    val listState = rememberLazyListState()

    var lastScrollToTopEvent by rememberSaveable { mutableLongStateOf(-1L) }
    LaunchedEffect(scrollToTopEvents) {
        scrollToTopEvents.collect { event ->
            if (event != lastScrollToTopEvent) {
                lastScrollToTopEvent = event
                listState.scrollToItem(0)
            }
        }
    }

    var selectedMenuItem by remember { mutableStateOf<YTItem?>(null) }
    var showSpeedDialSurpriseMenu by remember { mutableStateOf(false) }
    var isRefreshing by remember { mutableStateOf(false) }
    val resourceEnvironment by rememberUpdatedState(rememberResourceEnvironment())

    LifecycleStartEffect(viewModel) {
        viewModel.shared.retryFailedLoad()
        onStopOrDispose { }
    }

    fun refreshHome() {
        isRefreshing = true
        viewModel.shared.refresh {
            isRefreshing = false
            viewModel.shared.errorOverContent?.let { error ->
                scope.launch {
                    val message = error.requestErrorMessage(Res.string.home_load_failed, resourceEnvironment)
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val showTopRefreshIndicator = isRefreshing || uiState.isRefreshing
    val isTv = LocalIsTv.current
    val showFloatingActions = remember { mutableStateOf(true) }
    val fabNestedScrollConnection =
        remember {
            object : NestedScrollConnection {
                override fun onPreScroll(
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source == NestedScrollSource.UserInput) {
                        when {
                            available.y < -1f -> if (showFloatingActions.value) showFloatingActions.value = false
                            available.y > 1f -> if (!showFloatingActions.value) showFloatingActions.value = true
                        }
                    }
                    return Offset.Zero
                }
            }
        }

    val miniPlayerInset = LocalMiniPlayerBottomInset.current
    val enablePullToRefresh = !isTv
    val topPadding = tabContentTopPadding()

    fun shuffleHomeContent() {
        if (playerConnection == null) {
            Toast.makeText(context, playerNotReadyText, Toast.LENGTH_SHORT).show()
            return
        }
        val songs = uiState.loadedHomeSongs().filter(isHomeItemEnabled)
        if (songs.isEmpty()) {
            Toast.makeText(context, noPlayableItemsText, Toast.LENGTH_SHORT).show()
            return
        }
        playerConnection.shuffleQueue(
            songs,
            queueTitle = shuffleText,
        )
    }

    val renderOfflineFeed = uiState.feedMode == HomeFeedMode.OFFLINE
    val currentPlayerConnection by rememberUpdatedState(playerConnection)
    val currentOnNavigateToAlbum by rememberUpdatedState(onNavigateToAlbum)
    val currentOnNavigateToArtist by rememberUpdatedState(onNavigateToArtist)
    val currentOnNavigateToPlaylist by rememberUpdatedState(onNavigateToPlaylist)
    val currentOnNavigateToPodcast by rememberUpdatedState(onNavigateToPodcast)
    val currentOnNavigateToBrowse by rememberUpdatedState(onNavigateToBrowse)
    val currentOnNavigateToVideoBrowse by rememberUpdatedState(onNavigateToVideoBrowse)
    val sharedText = homeContentText()
    val currentSharedText by rememberUpdatedState(sharedText)
    val onHomeItemClick: (YTItem) -> Unit =
        remember(scope) {
            { item ->
                handleItemClick(
                    item,
                    currentOnNavigateToAlbum,
                    currentOnNavigateToArtist,
                    currentOnNavigateToPlaylist,
                    currentOnNavigateToPodcast,
                    currentPlayerConnection,
                    scope,
                    currentOnNavigateToBrowse,
                    startVideo = false,
                )
            }
        }
    val onVideoItemClick: (YTItem) -> Unit =
        remember(scope) {
            { item ->
                when (item) {
                    is SongItem -> playSong(item, currentPlayerConnection, scope)
                    is BrowseItem -> currentOnNavigateToVideoBrowse(item.id, item.params, item.title)
                    else -> Unit
                }
            }
        }
    val onSpeedDialItemClick: (YTItem) -> Unit =
        remember(uiState.speedDialItems, isHomeItemEnabled, isOffline, scope) {
            { item ->
                if (item is SongItem) {
                    if (isOffline || item.isLocal || item.id.startsWith("local_")) {
                        val dialSongs = uiState.speedDialItems.filterIsInstance<SongItem>().filter(isHomeItemEnabled)
                        val startIndex = dialSongs.indexOfFirst { it.id == item.id }
                        val connection = currentPlayerConnection
                        if (connection != null && startIndex >= 0) {
                            connection.playQueue(dialSongs, startIndex, queueTitle = currentSharedText.speedDial, finite = true)
                        } else {
                            playSong(item, currentPlayerConnection, scope)
                        }
                    } else {
                        currentPlayerConnection?.startRadio(item)
                    }
                } else {
                    onHomeItemClick(item)
                }
            }
        }
    val onPlayShelfSongs: (List<SongItem>, Int, String) -> Unit =
        remember(context, playerNotReadyText) {
            { shelfSongs, startIndex, shelfTitle ->
                val connection = currentPlayerConnection
                if (connection == null) {
                    Toast.makeText(context, playerNotReadyText, Toast.LENGTH_SHORT).show()
                } else {
                    connection.playQueue(shelfSongs, startIndex, queueTitle = shelfTitle, finite = true)
                }
            }
        }
    val onItemLongClick: (YTItem) -> Unit = remember { { selectedMenuItem = it } }
    val onShuffleSongs: (List<SongItem>) -> Unit =
        remember {
            { songs -> currentPlayerConnection?.shuffleQueue(songs, queueTitle = currentSharedText.shuffle) }
        }
    val onPlaySongs: (List<SongItem>) -> Unit =
        remember {
            { songs -> currentPlayerConnection?.playQueue(songs, queueTitle = currentSharedText.quickPicks) }
        }
    val onShowSurpriseMenu: () -> Unit = remember { { showSpeedDialSurpriseMenu = true } }
    val currentSongId = remember(currentSong) { derivedStateOf { currentSong.value?.id } }

    val homeContent: @Composable () -> Unit = {
        val layoutTrackModifier =
            if (startupPresentation != null && !startupPresentation.homeLaidOut) {
                Modifier.onPlaced { startupPresentation.homeLaidOut = true }
            } else {
                Modifier
            }
        if (renderOfflineFeed) {
            OfflineHomeFeed(
                uiState = uiState,
                listState = listState,
                contentPadding =
                    PaddingValues(
                        top = topPadding,
                        bottom = miniPlayerInset + 16.dp,
                    ),
                currentSongId = currentSong.value?.id,
                playLabel = playText,
                shuffleLabel = shuffleText,
                onOpenLibrary = { onNavigateToLibrary(null) },
                onSpeedDialItemClick = { item ->
                    if (item is SongItem) {
                        val connection = playerConnection
                        if (connection == null) {
                            Toast.makeText(context, playerNotReadyText, Toast.LENGTH_SHORT).show()
                        } else {
                            val dialSongs = uiState.speedDialItems.take(8).filterIsInstance<SongItem>()
                            val startIndex = dialSongs.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
                            if (dialSongs.isNotEmpty()) {
                                connection.playQueue(dialSongs, startIndex, queueTitle = sharedText.speedDial, finite = true)
                            } else {
                                playSong(item, playerConnection, scope)
                            }
                        }
                    } else {
                        onHomeItemClick(item)
                    }
                },
                onSongClick = { shelfSongs, index, shelfTitle ->
                    val connection = playerConnection
                    if (connection == null) {
                        Toast.makeText(context, playerNotReadyText, Toast.LENGTH_SHORT).show()
                    } else {
                        connection.playQueue(shelfSongs, index, queueTitle = shelfTitle, finite = true)
                    }
                },
                onPlayShelf = { shelfSongs, shelfTitle ->
                    val connection = playerConnection
                    if (connection == null) {
                        Toast.makeText(context, playerNotReadyText, Toast.LENGTH_SHORT).show()
                    } else if (shelfSongs.isNotEmpty()) {
                        connection.playQueue(shelfSongs, queueTitle = shelfTitle, finite = true)
                    }
                },
                onShuffleShelf = { shelfSongs, shelfTitle ->
                    val connection = playerConnection
                    if (connection == null) {
                        Toast.makeText(context, playerNotReadyText, Toast.LENGTH_SHORT).show()
                    } else if (shelfSongs.isNotEmpty()) {
                        connection.shuffleQueue(shelfSongs, queueTitle = shelfTitle, finite = true)
                    }
                },
                onShuffleAll = ::shuffleHomeContent,
                onItemLongClick = { selectedMenuItem = it },
                onShowSurpriseMenu = { showSpeedDialSurpriseMenu = true },
                modifier =
                    Modifier
                        .fillMaxSize()
                        .then(layoutTrackModifier).focusGroup()
                        .focusRestorer(),
            )
        } else {
            HomeContent(
                uiState = uiState,
                shelfCache = viewModel.shared.shelfCache,
                onLoadMore = viewModel.shared::loadMoreSections,
                text = sharedText,
                onVideoItemClick = onVideoItemClick,
                onItemClick = onHomeItemClick,
                onSpeedDialItemClick = onSpeedDialItemClick,
                onItemLongClick = onItemLongClick,
                onShuffleSongs = onShuffleSongs,
                onPlaySongs = onPlaySongs,
                onPlayShelfSongs = onPlayShelfSongs,
                onLibraryClick = onNavigateToLibrary,
                onLocalShelfClick = onNavigateToHomeSection,
                onArtistClick = onNavigateToArtist,
                isItemEnabled = isHomeItemEnabled,
                onShowSurpriseMenu = onShowSurpriseMenu,
                currentSongId = currentSongId,
                isPlaying = isPlaying,
                speedDialSurpriseAtEndOfFirstPage = true,
                listState = listState,
                contentPadding =
                    PaddingValues(
                        top = topPadding,
                        bottom = miniPlayerInset + 16.dp,
                    ),
                modifier =
                    Modifier
                        .fillMaxSize()
                        .then(layoutTrackModifier)
                        .focusRestorer(),
                header = { horizontalShelves ->
                    if (isTv) {
                        item(key = "tv_refresh") {
                            Button(
                                // Disabling the button while it refreshes would drop the remote's focus.
                                onClick = { if (!showTopRefreshIndicator) refreshHome() },
                                enabled = rootActive,
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                                shapes = ButtonDefaults.shapes(),
                            ) {
                                Text(stringResource(if (showTopRefreshIndicator) Res.string.refreshing else Res.string.refresh))
                            }
                        }
                    }

                    when {
                        uiState.showLoadingPlaceholder -> {
                            item(key = "home_loading") {
                                HomeLoadingPlaceholder(horizontalShelves = horizontalShelves)
                            }
                        }

                        isOffline && uiState.hasNoHomeContent() -> {
                            item(key = "home_offline") {
                                Text(stringResource(Res.string.home_offline_empty), modifier = Modifier.padding(24.dp))
                            }
                        }

                        !isOffline && uiState.error != null -> {
                            item(key = "home_error") {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                ) {
                                    Text(stringResource(Res.string.error_occurred))
                                    ErrorBox(
                                        uiState.error?.localizedYouTubeRequestError(Res.string.home_load_failed)
                                            ?: stringResource(Res.string.home_load_failed),
                                    )
                                    TextButton(onClick = { viewModel.shared.refresh {} }, shapes = ButtonDefaults.shapes()) {
                                        Text(stringResource(Res.string.try_again))
                                    }
                                }
                            }
                        }

                        else -> {
                            if (uiState.feedMode == HomeFeedMode.ONLINE) {
                                item(key = "wrapped_card") {
                                    WrappedHomeCard(
                                        onClick = onNavigateToWrapped,
                                        onDismissed = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() },
                                    )
                                }
                            }
                        }
                    }
                },
            )
        }
    }

    Box(
        modifier = Modifier.fillMaxSize().nestedScroll(fabNestedScrollConnection),
    ) {
        if (enablePullToRefresh) {
            val pullToRefreshState = rememberPullToRefreshState()
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = ::refreshHome,
                state = pullToRefreshState,
                indicator = {
                    RefreshIndicator(
                        state = pullToRefreshState,
                        isRefreshing = isRefreshing,
                        modifier =
                            Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = topPadding),
                    )
                },
                modifier = Modifier.fillMaxSize(),
            ) {
                homeContent()
            }
        } else {
            homeContent()
        }

        if (!isTv) {
            HomeFloatingActions(
                visibleState = showFloatingActions,
                bottomInsetState = floatingActionsBottomInset,
                onRecognizeMusic = onNavigateToRecognition,
                onShuffle = ::shuffleHomeContent,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }

    HomeItemMenu(
        selectedItem = selectedMenuItem,
        onDismiss = { selectedMenuItem = null },
        onNavigateToAlbum = onNavigateToAlbum,
        onNavigateToArtist = onNavigateToArtist,
        onNavigateToPodcast = onNavigateToPodcast,
        onSongMetadataUpdated = viewModel.shared::updateSongMetadata,
        active = rootActive,
    )

    PopupVisibility(visible = rootActive && showSpeedDialSurpriseMenu) {
        HomeSpeedDialSurpriseMenu(
            isPinned = uiState.speedDialSurprisePinned,
            onDismiss = { showSpeedDialSurpriseMenu = false },
            onSetPinned = viewModel.shared::setSpeedDialSurprisePinned,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OfflineHomeFeed(
    uiState: SharedHomeViewModel.HomeUiState,
    listState: LazyListState,
    contentPadding: PaddingValues,
    currentSongId: String?,
    playLabel: String,
    shuffleLabel: String,
    onOpenLibrary: () -> Unit,
    onSpeedDialItemClick: (YTItem) -> Unit,
    onSongClick: (List<SongItem>, Int, String) -> Unit,
    onPlayShelf: (List<SongItem>, String) -> Unit,
    onShuffleShelf: (List<SongItem>, String) -> Unit,
    onShuffleAll: () -> Unit,
    onItemLongClick: (YTItem) -> Unit,
    onShowSurpriseMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val speedDialCandidates = remember(uiState.speedDialItems) { uiState.speedDialItems.take(8) }
    val hasAnyContent =
        speedDialCandidates.isNotEmpty() ||
            uiState.localMixSongs.isNotEmpty() ||
            uiState.recentlyAddedLocalSongs.isNotEmpty() ||
            uiState.mostPlayedLocalSongs.isNotEmpty()

    LazyColumn(
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier,
    ) {
        item(key = "offline_speed_dial_grid") {
            OfflineSpeedDialSection(
                items = speedDialCandidates,
                pinnedIds = uiState.speedDialPinnedIds.toSet(),
                shuffleLabel = shuffleLabel,
                onOpenLibrary = onOpenLibrary,
                onItemClick = onSpeedDialItemClick,
                onItemLongClick = onItemLongClick,
                onShuffleAll = onShuffleAll,
                onShowSurpriseMenu = onShowSurpriseMenu,
            )
        }

        if (!hasAnyContent) {
            item(key = "offline_empty_notice") {
                Card(
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(Res.string.home_offline_empty),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        TextButton(
                            onClick = onOpenLibrary,
                            modifier = Modifier.testTag("offline_open_library_button"),
                        ) {
                            Text("Scan or open Library")
                        }
                    }
                }
            }
        }

        if (uiState.localMixSongs.isNotEmpty()) {
            item(key = "offline_time_of_day_mix") {
                OfflineSongShelf(
                    title = uiState.localMixTitle,
                    songs = uiState.localMixSongs,
                    currentSongId = currentSongId,
                    playLabel = playLabel,
                    shuffleLabel = shuffleLabel,
                    onSongClick = { index -> onSongClick(uiState.localMixSongs, index, uiState.localMixTitle) },
                    onSongLongClick = onItemLongClick,
                    onPlayAll = { onPlayShelf(uiState.localMixSongs, uiState.localMixTitle) },
                    onShuffleAll = { onShuffleShelf(uiState.localMixSongs, uiState.localMixTitle) },
                    shelfTestTag = "shelf_time_of_day_mix",
                )
            }
        }

        if (uiState.recentlyAddedLocalSongs.isNotEmpty()) {
            item(key = "offline_recently_added") {
                val shelfTitle = "Recently added"
                OfflineSongShelf(
                    title = shelfTitle,
                    songs = uiState.recentlyAddedLocalSongs,
                    currentSongId = currentSongId,
                    playLabel = playLabel,
                    shuffleLabel = shuffleLabel,
                    onSongClick = { index -> onSongClick(uiState.recentlyAddedLocalSongs, index, shelfTitle) },
                    onSongLongClick = onItemLongClick,
                    onPlayAll = { onPlayShelf(uiState.recentlyAddedLocalSongs, shelfTitle) },
                    onShuffleAll = { onShuffleShelf(uiState.recentlyAddedLocalSongs, shelfTitle) },
                    shelfTestTag = "shelf_recently_added_local",
                )
            }
        }

        if (uiState.mostPlayedLocalSongs.isNotEmpty()) {
            item(key = "offline_most_played") {
                val shelfTitle = "Most played local"
                OfflineSongShelf(
                    title = shelfTitle,
                    songs = uiState.mostPlayedLocalSongs,
                    currentSongId = currentSongId,
                    playLabel = playLabel,
                    shuffleLabel = shuffleLabel,
                    onSongClick = { index -> onSongClick(uiState.mostPlayedLocalSongs, index, shelfTitle) },
                    onSongLongClick = onItemLongClick,
                    onPlayAll = { onPlayShelf(uiState.mostPlayedLocalSongs, shelfTitle) },
                    onShuffleAll = { onShuffleShelf(uiState.mostPlayedLocalSongs, shelfTitle) },
                    shelfTestTag = "shelf_most_played_local",
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OfflineSpeedDialSection(
    items: List<YTItem>,
    pinnedIds: Set<String>,
    shuffleLabel: String,
    onOpenLibrary: () -> Unit,
    onItemClick: (YTItem) -> Unit,
    onItemLongClick: (YTItem) -> Unit,
    onShuffleAll: () -> Unit,
    onShowSurpriseMenu: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenLibrary)
                    .padding(vertical = 4.dp)
                    .testTag("speed_dial_open_library_button"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.speed_dial),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            ChevronRightIcon(contentDescription = stringResource(Res.string.show_more))
        }

        val tiles: List<YTItem?> =
            remember(items) {
                items.take(8).map<YTItem, YTItem?> { it } + null
            }
        val rows = remember(tiles) { tiles.chunked(3) }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { rowTiles ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowTiles.forEach { tileItem ->
                        if (tileItem != null) {
                            OfflineSpeedDialTile(
                                item = tileItem,
                                isPinned = tileItem.id in pinnedIds,
                                onClick = { onItemClick(tileItem) },
                                onLongClick = { onItemLongClick(tileItem) },
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .combinedClickable(
                                            onClick = onShuffleAll,
                                            onLongClick = onShowSurpriseMenu,
                                        ).testTag("speed_dial_shuffle_tile"),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.padding(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = MetrolistIcons.Rounded.Shuffle,
                                            contentDescription = shuffleLabel,
                                            modifier = Modifier.size(28.dp),
                                        )
                                        Text(
                                            text = shuffleLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    repeat(3 - rowTiles.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OfflineSpeedDialTile(
    item: YTItem,
    isPinned: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                ).testTag("speed_dial_tile_${item.id}"),
    ) {
        LocalArtworkImage(
            thumbnailUrl = item.thumbnail,
            contentDescription = item.title,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                        ),
                    ),
        )
        if (isPinned) {
            Icon(
                imageVector = MetrolistIcons.Filled.PushPin,
                contentDescription = null,
                tint = Color.White,
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(16.dp),
            )
        }
        val tileTitle =
            if (item is SongItem) {
                item.customTitle?.takeIf { it.isNotBlank() } ?: item.title
            } else {
                item.title
            }
        Text(
            text = tileTitle,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp),
        )
    }
}

@Composable
private fun OfflineSongShelf(
    title: String,
    songs: List<SongItem>,
    currentSongId: String?,
    playLabel: String,
    shuffleLabel: String,
    onSongClick: (Int) -> Unit,
    onSongLongClick: (SongItem) -> Unit,
    onPlayAll: () -> Unit,
    onShuffleAll: () -> Unit,
    shelfTestTag: String,
) {
    val songColumns = remember(songs) { songs.chunked(4) }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag(shelfTestTag),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onPlayAll) {
                Text(playLabel)
            }
            IconButton(onClick = onShuffleAll) {
                Icon(
                    imageVector = MetrolistIcons.Rounded.Shuffle,
                    contentDescription = shuffleLabel,
                )
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(
                items = songColumns,
                key = { columnIndex, column -> "${columnIndex}_${column.firstOrNull()?.id.orEmpty()}" },
            ) { columnIndex, columnSongs ->
                val baseIndex = columnIndex * 4
                Column(
                    modifier = Modifier.width(312.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    columnSongs.forEachIndexed { offset, song ->
                        LocalSongRow(
                            song = song,
                            isCurrent = song.id == currentSongId,
                            onClick = { onSongClick(baseIndex + offset) },
                            onLongClick = { onSongLongClick(song) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LocalSongRow(
    song: SongItem,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val displayTitle = song.customTitle?.takeIf { it.isNotBlank() } ?: song.title
    val subtitle = remember(song) { formatLocalSongSubtitle(song) }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                ).padding(horizontal = 4.dp, vertical = 6.dp)
                .testTag("local_song_row_${song.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LocalArtworkImage(
            thumbnailUrl = song.thumbnail,
            contentDescription = displayTitle,
            modifier =
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp)),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayTitle,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onLongClick) {
            Icon(
                imageVector = MetrolistIcons.Default.MoreVert,
                contentDescription = stringResource(Res.string.more_options),
            )
        }
    }
}

@Composable
private fun LocalArtworkImage(
    thumbnailUrl: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(initialValue = null, thumbnailUrl) {
        value =
            if (thumbnailUrl.isNullOrBlank()) {
                null
            } else {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val decoded =
                            when {
                                thumbnailUrl.startsWith("file:") -> {
                                    val path = URI(thumbnailUrl).path
                                    path?.let { File(it) }?.takeIf(File::exists)?.let {
                                        BitmapFactory.decodeFile(it.absolutePath)
                                    }
                                }

                                thumbnailUrl.startsWith("content:") -> {
                                    context.contentResolver.openInputStream(thumbnailUrl.toUri())?.use { stream ->
                                        BitmapFactory.decodeStream(stream)
                                    }
                                }

                                else -> null
                            }
                        decoded?.asImageBitmap()
                    }.getOrNull()
                }
            }
    }

    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = MetrolistIcons.AutoMirrored.Rounded.QueueMusic,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun ChevronRightIcon(
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val tint = LocalContentColor.current
    Box(
        modifier =
            modifier
                .size(24.dp)
                .semantics {
                    if (contentDescription != null) {
                        this.contentDescription = contentDescription
                    }
                },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(14.dp)) {
            val path =
                Path().apply {
                    moveTo(size.width * 0.30f, size.height * 0.15f)
                    lineTo(size.width * 0.75f, size.height * 0.50f)
                    lineTo(size.width * 0.30f, size.height * 0.85f)
                }
            drawPath(
                path = path,
                color = tint,
                style =
                    Stroke(
                        width = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
            )
        }
    }
}

private fun formatDurationSeconds(durationSeconds: Int?): String? {
    val total = durationSeconds?.takeIf { it > 0 } ?: return null
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

private fun formatLocalSongSubtitle(song: SongItem): String {
    val artistLabel =
        song.customArtist
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: song.artists
                .mapNotNull { it.name.trim().takeIf(String::isNotEmpty) }
                .distinct()
                .joinToString(", ")
                .takeIf { it.isNotEmpty() }
    val albumLabel = song.album?.name?.trim()?.takeIf { it.isNotEmpty() }
    val durationLabel = formatDurationSeconds(song.duration?.toInt())
    return listOfNotNull(artistLabel, albumLabel, durationLabel).joinToString(" • ")
}

@Composable
private fun HomeFloatingActions(
    visibleState: State<Boolean>,
    bottomInsetState: State<Dp>,
    onRecognizeMusic: () -> Unit,
    onShuffle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visibleState.value,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier.padding(bottom = bottomInsetState.value),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SmallFloatingActionButton(
                onClick = onRecognizeMusic,
                shape = RoundedCornerShape(8.dp),
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Icon(
                    imageVector = MetrolistIcons.Outlined.AudioCapture,
                    contentDescription = stringResource(Res.string.recognize_music),
                )
            }
            FloatingActionButton(
                onClick = onShuffle,
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = MetrolistIcons.Rounded.Shuffle,
                    contentDescription = stringResource(Res.string.shuffle),
                )
            }
        }
    }
}

@Composable
private fun HomeSpeedDialSurpriseMenu(
    isPinned: Boolean,
    onDismiss: () -> Unit,
    onSetPinned: (Boolean) -> Unit,
) {
    val model =
        MediaMenuModel(
            title = stringResource(Res.string.shuffle),
            subtitle = null,
            thumbnail = null,
            fallbackIcon = MetrolistIcons.Rounded.Shuffle,
            actionGroups =
                listOf(
                    listOf(
                        PlayerMenuAction(
                            icon = if (isPinned) MetrolistIcons.Outlined.KeepOff else MetrolistIcons.Filled.PushPin,
                            title = stringResource(if (isPinned) Res.string.unpin_from_speed_dial else Res.string.pin_to_speed_dial),
                        ) {
                            onSetPinned(!isPinned)
                            onDismiss()
                        },
                    ),
                ),
        )
    MediaMenuBottomSheet(model = model, onDismissRequest = onDismiss) {
        MediaMenuSheetContent(model)
    }
}
