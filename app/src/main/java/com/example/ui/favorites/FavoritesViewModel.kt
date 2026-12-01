package com.example.ui.favorites

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.catalog.CatalogFavoriteKey
import com.example.data.catalog.CatalogItem
import com.example.data.catalog.CatalogMediaType
import com.example.data.catalog.CatalogProgressKey
import com.example.data.catalog.CatalogRepository
import com.example.data.catalog.CatalogResult
import com.example.data.iptv.ChannelFavoriteKey
import com.example.data.local.DEFAULT_USER_ID
import com.example.data.local.MediaType
import com.example.data.local.entity.Channel
import com.example.data.local.entity.Favorite
import com.example.data.local.entity.PlaybackProgress
import com.example.data.repository.LiveTvRepository
import com.example.data.repository.MediaRepository
import com.example.data.settings.SettingsRepository
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private data class FavoritesFeedbackState(
    val kind: FavoritesFeedbackKind? = null,
    val tick: Int = 0,
)

private data class FavoritesBaseSnapshot(
    val continueWatching: List<ContinueWatchingItem>,
    val movies: List<FavoriteMediaItem>,
    val series: List<FavoriteMediaItem>,
    val channels: List<FavoriteChannelItem>,
)

@OptIn(ExperimentalCoroutinesApi::class)
class FavoritesViewModel(
    private val mediaRepository: MediaRepository,
    private val liveTvRepository: LiveTvRepository,
    private val catalogRepository: CatalogRepository? = null,
    private val settingsRepository: SettingsRepository? = null,
    private val userId: String = DEFAULT_USER_ID,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val feedbackState = MutableStateFlow(FavoritesFeedbackState())
    private val backfillSemaphore = Semaphore(MAX_PARALLEL_BACKFILL)
    private val attemptedBackfillKeys = ConcurrentHashMap.newKeySet<String>()

    private val resumeEnabledFlow: Flow<Boolean> =
        settingsRepository?.settingsFlow
            ?.map { it.resumePlayback }
            ?.distinctUntilChanged()
            ?: flowOf(true)

    private val rawContinueWatchingFlow: Flow<List<PlaybackProgress>> =
        resumeEnabledFlow.flatMapLatest { enabled ->
            if (enabled) {
                mediaRepository.observeContinueWatching(userId = userId)
            } else {
                flowOf(emptyList())
            }
        }

    private val movieFavoritesFlow: Flow<List<Favorite>> =
        mediaRepository.observeFavoritesByType(
            mediaType = MediaType.MOVIE,
            userId = userId,
        )

    private val seriesFavoritesFlow: Flow<List<Favorite>> =
        mediaRepository.observeFavoritesByType(
            mediaType = MediaType.SERIES,
            userId = userId,
        )

    private val channelFavoritesFlow: Flow<List<Favorite>> =
        mediaRepository.observeFavoritesByType(
            mediaType = MediaType.LIVE_TV,
            userId = userId,
        )

    /**
     * Resuelve los canales favoritos contra Room usando únicamente consultas acotadas por
     * `listId` y nombre del canal (sin cargar nunca listas IPTV completas en memoria).
     */
    private val resolvedChannelsFlow: Flow<List<FavoriteChannelItem>> =
        channelFavoritesFlow.flatMapLatest { favorites ->
            if (favorites.isEmpty()) {
                flowOf(emptyList())
            } else {
                val listIds = favorites.mapNotNull { fav ->
                    fav.iptvListId ?: ChannelFavoriteKey.parseKey(fav.streamUrl)?.listId
                }.distinct()
                val exactNames = favorites.flatMap { fav ->
                    listOf(fav.title, fav.title.trim())
                }.filter { it.isNotBlank() }.distinct()
                val lowerNames = favorites.mapNotNull { fav ->
                    fav.channelNormalizedName?.takeIf { it.isNotBlank() }
                        ?: ChannelFavoriteKey.normalizeLookupName(fav.title).takeIf { it.isNotBlank() }
                }.distinct()

                if (listIds.isEmpty() || (exactNames.isEmpty() && lowerNames.isEmpty())) {
                    flowOf(
                        favorites.map { fav ->
                            FavoriteChannelItem(
                                itemKey = channelItemKey(fav.streamUrl),
                                favorite = fav,
                                name = fav.title,
                                logoUrl = fav.posterUrl,
                                resolvedChannel = null,
                            )
                        },
                    )
                } else {
                    liveTvRepository.observeMatchingChannels(
                        listIds = listIds,
                        exactNames = exactNames,
                        lowerNames = lowerNames,
                    ).map { candidateChannels ->
                        val byStableKey: Map<String, Channel> =
                            candidateChannels.associateBy { ChannelFavoriteKey.buildKey(it) }
                        favorites.map { fav ->
                            val resolved = byStableKey[fav.streamUrl]
                            FavoriteChannelItem(
                                itemKey = channelItemKey(fav.streamUrl),
                                favorite = fav,
                                name = resolved?.name ?: fav.title,
                                logoUrl = resolved?.logoUrl ?: fav.posterUrl,
                                resolvedChannel = resolved,
                            )
                        }
                    }
                }
            }
        }

    private val continueWatchingItemsFlow: Flow<List<ContinueWatchingItem>> =
        rawContinueWatchingFlow.map { rows ->
            val resolvedItems = ArrayList<ContinueWatchingItem>(rows.size)
            for (row in rows) {
                val parsedKey = CatalogProgressKey.parse(row.streamUrl)
                val resolvedTitle = row.title?.trim()?.takeIf { it.isNotEmpty() }
                if (resolvedTitle == null) {
                    // Fila antigua sin título en Room v3: solicitar backfill perezoso sin bloquear UI y omitir hasta resolver.
                    if (parsedKey != null) {
                        scheduleLazyMetadataBackfill(row, parsedKey.mediaType, parsedKey.imdbId, parsedKey.season, parsedKey.episode)
                    }
                    continue
                }

                val mediaType = when {
                    row.mediaType == MediaType.SERIES -> CatalogMediaType.SERIES
                    row.mediaType == MediaType.MOVIE -> CatalogMediaType.MOVIE
                    else -> parsedKey?.mediaType
                }
                val imdbId = row.seriesId?.takeIf { it.isNotBlank() } ?: parsedKey?.imdbId
                val season = row.season ?: parsedKey?.season
                val episode = row.episode ?: parsedKey?.episode
                val fraction = if (row.durationMs > 0L) {
                    (row.positionMs.toFloat() / row.durationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    0.05f
                }

                resolvedItems.add(
                    ContinueWatchingItem(
                        itemKey = continueWatchingItemKey(row.streamUrl),
                        progress = row,
                        title = resolvedTitle,
                        posterUrl = row.posterUrl,
                        mediaType = mediaType,
                        imdbId = imdbId,
                        season = season,
                        episode = episode,
                        episodeTitle = row.episodeTitle,
                        progressFraction = fraction,
                    ),
                )
            }
            resolvedItems
        }

    private val baseSnapshotFlow: Flow<FavoritesBaseSnapshot> = combine(
        continueWatchingItemsFlow,
        movieFavoritesFlow,
        seriesFavoritesFlow,
        resolvedChannelsFlow,
    ) { continueWatching, movieFavs, seriesFavs, channelItems ->
        FavoritesBaseSnapshot(
            continueWatching = continueWatching,
            movies = movieFavs.map { fav -> toFavoriteMediaItem(fav, CatalogMediaType.MOVIE) },
            series = seriesFavs.map { fav -> toFavoriteMediaItem(fav, CatalogMediaType.SERIES) },
            channels = channelItems,
        )
    }

    val uiState: StateFlow<FavoritesUiState> = combine(
        baseSnapshotFlow,
        feedbackState,
    ) { base, feedback ->
        FavoritesUiState(
            hasLoaded = true,
            continueWatching = base.continueWatching,
            movies = base.movies,
            series = base.series,
            channels = base.channels,
            feedbackKind = feedback.kind,
            feedbackTick = feedback.tick,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = FavoritesUiState(),
    )

    private fun toFavoriteMediaItem(
        favorite: Favorite,
        expectedType: CatalogMediaType,
    ): FavoriteMediaItem {
        val parsed = CatalogFavoriteKey.parseKey(favorite.streamUrl)
        val catalogItem = parsed?.let {
            CatalogItem(
                id = it.imdbId,
                type = it.type,
                name = favorite.title,
                posterUrl = favorite.posterUrl,
            )
        }
        val keyPrefix = if (expectedType == CatalogMediaType.MOVIE) "movie:" else "series:"
        return FavoriteMediaItem(
            itemKey = "$keyPrefix${favorite.streamUrl}",
            favorite = favorite,
            title = favorite.title,
            posterUrl = favorite.posterUrl,
            catalogItem = catalogItem,
        )
    }

    /**
     * Completa de forma perezosa los metadatos de filas antiguas de `PlaybackProgress` (Room v3)
     * desde el caché local o Cinemeta: máximo 4 llamadas en paralelo, timeout de 10 s y caché
     * persistido en Room para evitar llamadas futuras.
     */
    private fun scheduleLazyMetadataBackfill(
        progress: PlaybackProgress,
        mediaType: CatalogMediaType,
        imdbId: String,
        season: Int?,
        episode: Int?,
    ) {
        val repo = catalogRepository ?: return
        if (!attemptedBackfillKeys.add(progress.streamUrl)) return

        viewModelScope.launch(ioDispatcher) {
            backfillSemaphore.withPermit {
                val result = withTimeoutOrNull(BACKFILL_TIMEOUT_MS) {
                    runCatching { repo.getMeta(mediaType, imdbId) }.getOrNull()
                }
                if (result is CatalogResult.Success) {
                    val detail = result.data
                    val resolvedEpTitle = if (mediaType == CatalogMediaType.SERIES && season != null && episode != null) {
                        detail.seasons
                            .firstOrNull { it.seasonNumber == season }
                            ?.episodes
                            ?.firstOrNull { it.episode == episode }
                            ?.title
                    } else {
                        null
                    }
                    runCatching {
                        mediaRepository.updateProgressMetadata(
                            streamUrl = progress.streamUrl,
                            title = detail.name,
                            posterUrl = detail.posterUrl,
                            mediaType = mediaType.roomMediaType,
                            seriesId = imdbId,
                            season = season,
                            episode = episode,
                            episodeTitle = resolvedEpTitle,
                        )
                    }
                }
            }
        }
    }

    fun removeFavorite(streamUrl: String) {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                mediaRepository.removeFavoriteByStreamUrl(
                    streamUrl = streamUrl,
                    userId = userId,
                )
            }
            emitFeedback(FavoritesFeedbackKind.FAVORITE_REMOVED)
        }
    }

    fun removeFromContinueWatching(item: ContinueWatchingItem) {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                mediaRepository.removeContinueWatchingItem(
                    progress = item.progress,
                    userId = userId,
                )
            }
            emitFeedback(FavoritesFeedbackKind.CONTINUE_WATCHING_REMOVED)
        }
    }

    fun markAsWatched(item: ContinueWatchingItem) {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                mediaRepository.markContinueWatchingAsWatched(
                    progress = item.progress,
                    nowMs = clock(),
                    userId = userId,
                )
            }
            emitFeedback(FavoritesFeedbackKind.MARKED_AS_WATCHED)
        }
    }

    fun onUnavailableChannelClicked() {
        emitFeedback(FavoritesFeedbackKind.CHANNEL_UNAVAILABLE)
    }

    fun dismissFeedback() {
        feedbackState.update { it.copy(kind = null) }
    }

    private fun emitFeedback(kind: FavoritesFeedbackKind) {
        feedbackState.update { current ->
            current.copy(kind = kind, tick = current.tick + 1)
        }
    }

    companion object {
        const val MAX_PARALLEL_BACKFILL = 4
        const val BACKFILL_TIMEOUT_MS = 10_000L

        fun continueWatchingItemKey(streamUrl: String): String = "cw:$streamUrl"
        fun channelItemKey(streamUrl: String): String = "channel:$streamUrl"

        fun provideFactory(
            mediaRepository: MediaRepository,
            liveTvRepository: LiveTvRepository,
            catalogRepository: CatalogRepository? = null,
            settingsRepository: SettingsRepository? = null,
            userId: String = DEFAULT_USER_ID,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(FavoritesViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return FavoritesViewModel(
                    mediaRepository = mediaRepository,
                    liveTvRepository = liveTvRepository,
                    catalogRepository = catalogRepository,
                    settingsRepository = settingsRepository,
                    userId = userId,
                ) as T
            }
        }
    }
}
