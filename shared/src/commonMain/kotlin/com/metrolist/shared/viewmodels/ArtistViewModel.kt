package com.metrolist.shared.viewmodels

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.api.artistSectionsWithLatestRelease
import com.metrolist.shared.api.artwork.AnimatedArtworkService
import com.metrolist.shared.api.artwork.ArtistArtworkFetchResult
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.ArtistEntity
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.songs
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.HomeFeedPreference
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.resolveArtistSubscribed
import com.metrolist.shared.state.setArtistSubscribed
import com.metrolist.shared.ui.components.CollectionPreviews
import com.metrolist.shared.ui.localizedPageLoadError
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString

internal fun visibleArtistSections(
    sections: Map<String, List<YTItem>>,
    artistId: String?,
): Map<String, List<YTItem>> {
    val artistInfo =
        sections["header"]?.filterIsInstance<ArtistItem>()?.firstOrNull()?.copy(
            isBlocked = BlockedContent.isArtistBlocked(artistId),
        )
    return artistSectionsWithLatestRelease(BlockedContent.filterItemSections(sections)).toMutableMap().apply {
        artistInfo?.let { put("header", listOf(it)) }
    }
}

data class ArtistCatalogEvidence(
    val songs: List<String> = emptyList(),
    val albums: List<String> = emptyList(),
) {
    fun normalizedKey(): String {
        val normSongs =
            songs
                .map { it.trim().lowercase() }
                .filter(String::isNotBlank)
                .distinct()
                .sorted()
        val normAlbums =
            albums
                .map { it.trim().lowercase() }
                .filter(String::isNotBlank)
                .distinct()
                .sorted()
        if (normSongs.isEmpty() && normAlbums.isEmpty()) return ""
        return "s:${normSongs.joinToString("\u0000") { "${it.length}:$it" }}|" +
            "a:${normAlbums.joinToString("\u0000") { "${it.length}:$it" }}"
    }
}

fun artistCatalogEvidence(sections: Map<String, List<YTItem>>): ArtistCatalogEvidence {
    val headerArtistId =
        sections["header"]
            ?.filterIsInstance<ArtistItem>()
            ?.firstOrNull()
            ?.id
            ?.takeIf(String::isNotBlank)
    val items = sections.values.flatten()
    return ArtistCatalogEvidence(
        songs =
            items
                .filterIsInstance<SongItem>()
                .filter { song ->
                    headerArtistId == null ||
                        !song.isVideoSong ||
                        song.artists.any { it.id == headerArtistId }
                }.map(YTItem::title),
        albums = items.filterIsInstance<AlbumItem>().map(YTItem::title),
    )
}

fun artistCatalogTitles(sections: Map<String, List<YTItem>>): List<String> =
    sections.values
        .flatten()
        .filter { it is SongItem || it is AlbumItem }
        .map(YTItem::title)

class ArtistViewModel(
    private val artistId: String?,
    private val scope: CoroutineScope,
    private val animatedArtworkService: AnimatedArtworkService,
    private val database: MusicDatabase,
    private val mutationScope: CoroutineScope = scope,
) {
    val subscription = ArtistSubscriptionState()

    private fun resolveFeedMode(
        preference: HomeFeedPreference = Settings.shared.homeFeedPreference,
        connected: Boolean = PlaybackNetworkStateStore.current.connected,
    ): HomeFeedMode =
        when (preference) {
            HomeFeedPreference.AUTO -> if (connected) HomeFeedMode.ONLINE else HomeFeedMode.OFFLINE
            HomeFeedPreference.ONLINE -> HomeFeedMode.ONLINE
            HomeFeedPreference.OFFLINE -> HomeFeedMode.OFFLINE
        }

    private fun isOnlineRemoteMode(
        mode: HomeFeedMode = resolvedFeedMode.value,
        connected: Boolean = PlaybackNetworkStateStore.current.connected,
    ): Boolean =
        artistId != null &&
            !artistId.startsWith("local_") &&
            mode == HomeFeedMode.ONLINE &&
            connected

    private val resolvedFeedMode: StateFlow<HomeFeedMode> =
        combine(
            snapshotFlow { Settings.shared.homeFeedPreference }.distinctUntilChanged(),
            PlaybackNetworkStateStore.state.map { it.connected }.distinctUntilChanged(),
        ) { preference, connected ->
            resolveFeedMode(preference, connected)
        }.stateIn(scope, SharingStarted.Eagerly, resolveFeedMode())

    private val songsSectionTitle = MutableStateFlow("Songs")
    private val _remoteUiState =
        MutableStateFlow(
            ArtistUiState(
                isLoading = artistId != null && !artistId.startsWith("local_") && resolvedFeedMode.value == HomeFeedMode.ONLINE && PlaybackNetworkStateStore.current.connected,
                feedMode = resolvedFeedMode.value,
                isOfflineLocalMode =
                    artistId != null &&
                        (artistId.startsWith("local_") || resolvedFeedMode.value == HomeFeedMode.OFFLINE || !PlaybackNetworkStateStore.current.connected),
            ),
        )
    private var loadGeneration = 0L
    private var loadArtistJob: Job? = null
    private val tracksLoader = ArtistTracksLoader(artistId, scope, _remoteUiState)
    private var appleMusicArtworkRequestKey: String? = null
    private var lastAutoAttemptedCatalogKey: String? = null
    private var lastFmCacheJob: Job? = null
    private var lastFmRefreshJob: Job? = null
    private var lastFmLanguage: String? = null
    private var appleMusicArtworkJob: Job? = null

    private val localArtistFlow: Flow<ArtistEntity?> =
        if (artistId == null) {
            flowOf(null)
        } else {
            database
                .dao()
                .artist(artistId)
                .map { it?.artist }
                .distinctUntilChanged()
        }

    private val localSongsFlow: Flow<List<SongItem>> =
        if (artistId == null) {
            flowOf(emptyList())
        } else {
            database
                .dao()
                .localArtistSongs(artistId)
                .map { songs -> songs.map { it.toSongItem() } }
                .distinctUntilChanged()
        }

    private val localDataFlow =
        combine(
            localArtistFlow,
            localSongsFlow,
            BlockedContent.version,
            songsSectionTitle,
        ) { artistEntity, localSongs, _, sectionTitle ->
            Triple(artistEntity, BlockedContent.filterSongs(localSongs), sectionTitle)
        }

    val uiState: StateFlow<ArtistUiState> =
        combine(
            _remoteUiState,
            resolvedFeedMode,
            PlaybackNetworkStateStore.state.map { it.connected }.distinctUntilChanged(),
            localDataFlow,
        ) { remoteState, feedMode, connected, (artistEntity, filteredLocalSongs, sectionTitle) ->
            buildUiState(
                remoteState = remoteState,
                feedMode = feedMode,
                connected = connected,
                artistEntity = artistEntity,
                filteredLocalSongs = filteredLocalSongs,
                songsTitle = sectionTitle,
            )
        }.stateIn(
            scope,
            SharingStarted.Eagerly,
            buildUiState(
                remoteState = _remoteUiState.value,
                feedMode = resolvedFeedMode.value,
                connected = PlaybackNetworkStateStore.current.connected,
                artistEntity = null,
                filteredLocalSongs = emptyList(),
                songsTitle = songsSectionTitle.value,
            ),
        )

    init {
        scope.launch {
            runCatching { getString(Res.string.songs) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { songsSectionTitle.value = it }
        }
        scope.launch {
            BlockedContent.version.drop(1).collect {
                applyBlockedContentFilter()
            }
        }
        combine(
            PlaybackNetworkStateStore.state,
            snapshotFlow { Settings.shared.disableAnimatedArtworkOnMobileData },
        ) { network, _ -> Settings.shared.isAnimatedArtworkAllowedOnNetwork(network) }
            .distinctUntilChanged()
            .drop(1)
            .onEach { refreshAppleMusicArtwork() }
            .launchIn(scope)

        scope.launch {
            combine(
                resolvedFeedMode,
                PlaybackNetworkStateStore.state.map { it.connected }.distinctUntilChanged(),
            ) { mode, connected -> mode to connected }
                .distinctUntilChanged()
                .drop(1)
                .collect { (mode, connected) ->
                    if (isOnlineRemoteMode(mode, connected)) {
                        val remote = _remoteUiState.value
                        if (remote.unfilteredSections.isEmpty() || remote.errorMessage != null) {
                            loadArtist()
                        } else {
                            refreshAppleMusicArtwork()
                            refreshLastFmForLanguage()
                        }
                    } else {
                        cancelRemoteWork()
                    }
                }
        }

        _remoteUiState
            .map { state ->
                val name = state.artistInfo?.title
                val evidence = artistCatalogEvidence(state.unfilteredSections)
                val complete = state.isAppleMusicImageLookupComplete
                listOf(name, evidence.normalizedKey(), complete) to evidence
            }.distinctUntilChanged { old, new -> old.first == new.first }
            .onEach { (meta, evidence) ->
                if (!isOnlineRemoteMode()) return@onEach
                val name = meta[0] as String?
                val key = meta[1] as String
                val complete = meta[2] as Boolean
                val state = _remoteUiState.value
                val unresolved =
                    state.appleMusicArtworkUrl == null &&
                        state.appleMusicVideoUrl == null &&
                        state.appleMusicLogoUrl == null
                if (name != null && key.isNotEmpty() && unresolved && complete && key != lastAutoAttemptedCatalogKey) {
                    lastAutoAttemptedCatalogKey = key
                    fetchAppleMusicArtwork(name, evidence)
                }
            }.launchIn(scope)
        if (isOnlineRemoteMode()) {
            loadArtist()
        }
    }

    private fun buildUiState(
        remoteState: ArtistUiState,
        feedMode: HomeFeedMode,
        connected: Boolean,
        artistEntity: ArtistEntity?,
        filteredLocalSongs: List<SongItem>,
        songsTitle: String,
    ): ArtistUiState {
        val offlineLocalMode = artistId != null && !isOnlineRemoteMode(feedMode, connected)
        if (!offlineLocalMode) {
            return remoteState.copy(
                feedMode = feedMode,
                isOfflineLocalMode = false,
                localSongs = filteredLocalSongs,
            )
        }

        val id = artistId
        val preview = CollectionPreviews.artist(id)
        val firstSong = filteredLocalSongs.firstOrNull()
        val matchedSongArtistName =
            firstSong
                ?.artists
                ?.firstOrNull { it.id == id }
                ?.name
                ?.takeIf { it.isNotBlank() }
        val persistedDescription =
            artistEntity
                ?.description
                ?.takeIf { it.isNotBlank() }
                ?: remoteState.artistInfo?.description?.takeIf { it.isNotBlank() }
                ?: preview?.description?.takeIf { it.isNotBlank() }
        val resolvedTitle =
            artistEntity
                ?.name
                ?.takeIf { it.isNotBlank() }
                ?: remoteState.artistInfo?.title?.takeIf { it.isNotBlank() }
                ?: preview?.title?.takeIf { it.isNotBlank() }
                ?: matchedSongArtistName
                ?: ""
        val resolvedThumbnail =
            artistEntity
                ?.thumbnailUrl
                ?.takeIf { it.isNotBlank() }
                ?: remoteState.artistInfo?.thumbnail?.takeIf { it.isNotBlank() }
                ?: preview?.thumbnail?.takeIf { it.isNotBlank() }
                ?: firstSong?.thumbnail?.takeIf { it.isNotBlank() }
        val resolvedBanner =
            remoteState.artistInfo?.banner?.takeIf { it.isNotBlank() }
                ?: preview?.banner?.takeIf { it.isNotBlank() }
                ?: resolvedThumbnail
        val offlineArtistInfo =
            ArtistItem(
                id = id,
                channelId = artistEntity?.channelId ?: remoteState.artistInfo?.channelId ?: preview?.channelId,
                title = resolvedTitle,
                thumbnail = resolvedThumbnail,
                subscribers = remoteState.artistInfo?.subscribers ?: preview?.subscribers,
                banner = resolvedBanner,
                description = persistedDescription,
                monthlyListeners = remoteState.artistInfo?.monthlyListeners,
                viewCount = remoteState.artistInfo?.viewCount,
                isSubscribed = artistEntity?.bookmarkedAt != null,
                isBlocked = BlockedContent.isArtistBlocked(id),
            )
        val offlineSections: Map<String, List<YTItem>> =
            if (filteredLocalSongs.isEmpty()) {
                emptyMap()
            } else {
                mapOf(songsTitle to filteredLocalSongs)
            }

        return ArtistUiState(
            artistInfo = offlineArtistInfo,
            unfilteredSections = offlineSections,
            sections = offlineSections,
            sectionBrowseIds = emptyMap(),
            sectionContinuations = emptyMap(),
            loadingSections = emptySet(),
            failedSections = emptySet(),
            isLoading = false,
            errorMessage = null,
            lastFmPhotoUrl = null,
            lastFmBio = null,
            appleMusicArtworkUrl = null,
            appleMusicVideoUrl = null,
            isAppleMusicImageLookupComplete = true,
            feedMode = feedMode,
            isOfflineLocalMode = true,
            localSongs = filteredLocalSongs,
        )
    }

    private fun cancelRemoteWork() {
        loadGeneration++
        loadArtistJob?.cancel()
        loadArtistJob = null
        lastFmCacheJob?.cancel()
        lastFmCacheJob = null
        lastFmRefreshJob?.cancel()
        lastFmRefreshJob = null
        appleMusicArtworkJob?.cancel()
        appleMusicArtworkJob = null
        appleMusicArtworkRequestKey = null
        tracksLoader.reset()
        _remoteUiState.update {
            it.copy(
                isLoading = false,
                errorMessage = null,
                loadingSections = emptySet(),
                failedSections = emptySet(),
            )
        }
    }

    fun loadArtist(onComplete: () -> Unit = {}) {
        if (artistId == null || !isOnlineRemoteMode()) {
            onComplete()
            return
        }

        val subscriptionRevision = subscription.revision
        val generation = ++loadGeneration
        val metadataToReload = tracksLoader.reset()
        loadArtistJob?.cancel()
        loadArtistJob =
            scope.launch {
                _remoteUiState.update {
                    it.copy(isLoading = true, errorMessage = null, loadingSections = emptySet(), failedSections = emptySet())
                }
                try {
                    val artistPage = withContext(Dispatchers.Default) { GlobalYouTubeRepository.instance.getArtist(artistId) }
                    val filteredSections = visibleArtistSections(artistPage.sections, artistId)
                    val artistInfo = filteredSections["header"]?.filterIsInstance<ArtistItem>()?.firstOrNull()
                    if (artistInfo != null) {
                        withContext(Dispatchers.Default) {
                            database.dao().upsertArtistMetadata(
                                artistId = artistId,
                                name = artistInfo.title,
                                thumbnailUrl = artistInfo.thumbnail ?: artistInfo.banner,
                                channelId = artistInfo.channelId,
                                description = artistInfo.description,
                            )
                        }
                    }
                    val subscribed =
                        database.resolveArtistSubscribed(
                            GlobalYouTubeRepository.instance,
                            artistId,
                            artistInfo?.isSubscribed == true,
                        )
                    if (generation != loadGeneration || !isOnlineRemoteMode()) return@launch
                    subscription.applyBrowse(subscribed, subscriptionRevision)
                    _remoteUiState.update { state ->
                        state.copy(
                            unfilteredSections = artistPage.sections,
                            sections = filteredSections,
                            sectionBrowseIds = artistPage.sectionBrowseIds,
                            sectionContinuations = emptyMap(),
                            artistInfo = artistInfo,
                            isLoading = false,
                        )
                    }
                    loadItemMetadata(filteredSections.values.flatten().filter { it.id in metadataToReload })
                    val artistName = artistInfo?.title
                    if (artistName != null) {
                        fetchLastFmMetadata(artistInfo.id, artistName, artistCatalogTitles(artistPage.sections))
                        fetchAppleMusicArtwork(artistName, artistCatalogEvidence(artistPage.sections))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    val message = t.localizedPageLoadError()
                    if (generation == loadGeneration) {
                        _remoteUiState.update { it.copy(errorMessage = message, isLoading = false) }
                    }
                } finally {
                    onComplete()
                }
            }
    }

    fun loadSection(title: String) {
        if (!isOnlineRemoteMode()) return
        tracksLoader.loadSection(title)
    }

    fun loadItemMetadata(items: List<YTItem>) {
        if (!isOnlineRemoteMode()) return
        tracksLoader.loadItemMetadata(items)
    }

    fun toggleSubscription(onError: suspend () -> Unit) {
        val artist = uiState.value.artistInfo ?: return
        val requested = subscription.beginToggle() ?: return
        val result =
            mutationScope.async(Dispatchers.Main.immediate) {
                subscription.requestToggle(requested) {
                    database.setArtistSubscribed(GlobalYouTubeRepository.instance, artist.id, artist.title, it, artist.thumbnail)
                }
            }
        scope.launch { if (!result.await()) onError() }
    }

    fun refresh(onComplete: () -> Unit) {
        if (!isOnlineRemoteMode()) {
            onComplete()
            return
        }
        loadArtist(onComplete)
    }

    fun refreshAppleMusicArtwork() {
        if (!isOnlineRemoteMode()) return
        val state = _remoteUiState.value
        state.artistInfo
            ?.title
            ?.let { fetchAppleMusicArtwork(it, artistCatalogEvidence(state.unfilteredSections)) }
    }

    fun refreshLastFmForLanguage() {
        if (!isOnlineRemoteMode()) return
        val state = _remoteUiState.value
        val artist = state.artistInfo ?: return
        if (lastFmLanguage != LastFmArtistCache.shared.currentLanguage()) {
            fetchLastFmMetadata(artist.id, artist.title, artistCatalogTitles(state.unfilteredSections))
        }
    }

    private fun applyBlockedContentFilter() {
        _remoteUiState.update { state ->
            val sections = visibleArtistSections(state.unfilteredSections, artistId)
            state.copy(
                sections = sections,
                artistInfo = sections["header"]?.filterIsInstance<ArtistItem>()?.firstOrNull(),
            )
        }
    }

    private fun fetchAppleMusicArtwork(
        artistName: String,
        catalog: ArtistCatalogEvidence = ArtistCatalogEvidence(),
    ) {
        if (!isOnlineRemoteMode()) return
        val requestKey =
            listOf(
                artistId,
                artistName,
                catalog.normalizedKey(),
                Settings.shared.enableAppleMusicArtistImages,
                Settings.shared.enableAppleMusicArtistVideos,
                Settings.shared.isAnimatedArtworkAllowedOnNetwork(),
                Settings.shared.appleMusicArtistVideoResolution,
                Settings.shared.lastResolvedContentCountry,
                Settings.shared.lastResolvedContentLanguage,
            ).joinToString("|")
        if (appleMusicArtworkRequestKey == requestKey) return
        appleMusicArtworkRequestKey = requestKey
        lastAutoAttemptedCatalogKey = catalog.normalizedKey()
        appleMusicArtworkJob?.cancel()
        val includeImage = Settings.shared.enableAppleMusicArtistImages
        val includeLogo = includeImage || Settings.shared.enableAppleMusicArtistVideos
        _remoteUiState.update {
            it.copy(
                appleMusicArtworkUrl = it.appleMusicArtworkUrl.takeIf { includeImage },
                appleMusicVideoUrl = null,
                appleMusicLogoUrl = it.appleMusicLogoUrl.takeIf { includeLogo },
                isAppleMusicImageLookupComplete = !includeImage || it.appleMusicArtworkUrl != null,
            )
        }
        appleMusicArtworkJob =
            scope.launch {
                when (val result = animatedArtworkService.fetchArtistArtwork(artistName, catalog.songs, catalog.albums)) {
                    is ArtistArtworkFetchResult.Found -> {
                        if (appleMusicArtworkRequestKey != requestKey || !isOnlineRemoteMode()) return@launch
                        if (result.videoFailed) appleMusicArtworkRequestKey = null
                        _remoteUiState.update {
                            it.copy(
                                appleMusicArtworkUrl = result.artwork.imageUrl,
                                appleMusicVideoUrl = result.artwork.videoUrl,
                                appleMusicLogoUrl = result.artwork.logoUrl,
                                isAppleMusicImageLookupComplete = true,
                            )
                        }
                    }

                    ArtistArtworkFetchResult.Missing -> {
                        if (appleMusicArtworkRequestKey != requestKey || !isOnlineRemoteMode()) return@launch
                        _remoteUiState.update {
                            it.copy(
                                appleMusicArtworkUrl = null,
                                appleMusicVideoUrl = null,
                                appleMusicLogoUrl = null,
                                isAppleMusicImageLookupComplete = true,
                            )
                        }
                    }

                    ArtistArtworkFetchResult.Unavailable -> {
                        if (appleMusicArtworkRequestKey == requestKey) {
                            appleMusicArtworkRequestKey = null
                            _remoteUiState.update { it.copy(isAppleMusicImageLookupComplete = true) }
                        }
                    }
                }
            }
    }

    private fun fetchLastFmMetadata(
        cacheId: String,
        artistName: String,
        catalogTitles: List<String>,
    ) {
        if (!isOnlineRemoteMode()) return
        val cache = LastFmArtistCache.shared
        lastFmLanguage = cache.currentLanguage()
        lastFmCacheJob?.cancel()
        lastFmRefreshJob?.cancel()
        lastFmCacheJob =
            scope.launch(Dispatchers.Default) {
                cache.artist(cacheId).filterNotNull().collect { data ->
                    if (!isOnlineRemoteMode()) return@collect
                    _remoteUiState.update {
                        it.copy(lastFmPhotoUrl = data.photos.firstOrNull()?.url ?: it.lastFmPhotoUrl, lastFmBio = data.summary)
                    }
                    val bio = data.summary?.trim()?.takeIf { it.isNotEmpty() }
                    if (bio != null && _remoteUiState.value.artistInfo?.description.isNullOrBlank()) {
                        if (database.dao().getArtistById(cacheId)?.description.isNullOrBlank()) {
                            database.dao().upsertArtistMetadata(
                                artistId = cacheId,
                                name = artistName,
                                description = bio,
                            )
                        }
                    }
                }
            }
        lastFmRefreshJob =
            scope.launch(Dispatchers.Default) {
                if (!isOnlineRemoteMode()) return@launch
                Logger.d(TAG, "metadata load start artistId=$artistId")
                try {
                    cache.refresh(cacheId, artistName, catalogTitles)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "metadata load failed artistId=$artistId type=${e::class.simpleName ?: "unknown"}", e)
                }
            }
    }

    data class ArtistUiState(
        val artistInfo: ArtistItem? = null,
        val unfilteredSections: Map<String, List<YTItem>> = emptyMap(),
        val sections: Map<String, List<YTItem>> = emptyMap(),
        val sectionBrowseIds: Map<String, Pair<String?, String?>> = emptyMap(),
        val sectionContinuations: Map<String, String?> = emptyMap(),
        val loadingSections: Set<String> = emptySet(),
        val failedSections: Set<String> = emptySet(),
        val isLoading: Boolean = false,
        val errorMessage: String? = null,
        val lastFmPhotoUrl: String? = null,
        val lastFmBio: String? = null,
        val appleMusicArtworkUrl: String? = null,
        val appleMusicVideoUrl: String? = null,
        val appleMusicLogoUrl: String? = null,
        val isAppleMusicImageLookupComplete: Boolean = false,
        val feedMode: HomeFeedMode = HomeFeedMode.ONLINE,
        val isOfflineLocalMode: Boolean = false,
        val localSongs: List<SongItem> = emptyList(),
    ) {
        val loadableSections: Set<String> =
            sectionBrowseIds.keys.filterTo(mutableSetOf()) { title ->
                sectionBrowseIds[title]?.first != null && (title !in sectionContinuations || sectionContinuations[title] != null)
            }
    }

    private companion object {
        const val TAG = "ArtistViewModel"
    }
}
