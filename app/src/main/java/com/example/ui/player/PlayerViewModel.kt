package com.example.ui.player

import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.catalog.CatalogFavoriteKey
import com.example.data.catalog.CatalogMediaType
import com.example.data.catalog.CatalogProgressKey
import com.example.data.iptv.ChannelFavoriteKey
import com.example.data.local.DEFAULT_USER_ID
import com.example.data.local.entity.Channel
import com.example.data.local.entity.PlaybackProgress
import com.example.data.repository.LiveTvRepository
import com.example.data.repository.MediaRepository
import com.example.data.settings.SettingsRepository
import com.example.data.torrent.TorrentSourceParser
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class PlayerUiState(
    val attemptId: Long = 0L,
    val streamUrl: String,
    val title: String,
    val subtitle: String? = null,
    val streamFormat: StreamFormat,
    val isLiveChannel: Boolean = false,
    val isTorrentStream: Boolean = false,
    val liveChannelId: Long? = null,
    val liveCategoryName: String? = null,
    val liveChannelNumber: Int = 0,
    val liveCategoryTotal: Int = 0,
    val channelSwitchTick: Int = 0,
    val isCheckingSavedProgress: Boolean = true,
    val resumePromptPositionMs: Long? = null,
    val resumePromptDurationMs: Long = 0L,
    val shouldStartPlayback: Boolean = false,
    val pendingSeekPositionMs: Long? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = true,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val resizeMode: VideoResizeMode = VideoResizeMode.FIT,
    val isAudioIncompatible: Boolean = false,
    val canToggleFavorite: Boolean = false,
    val isFavorite: Boolean = false,
    val favoriteFeedbackAdded: Boolean? = null,
    val favoriteFeedbackTick: Int = 0,
    val errorInfo: PlaybackErrorInfo? = null,
    val errorMessage: String? = null,
) {
    val isShowingResumePrompt: Boolean
        get() = !isLiveChannel && resumePromptPositionMs != null
}

private sealed interface PlayerFavoriteTarget {
    val favoriteKey: String

    data class Catalog(
        override val favoriteKey: String,
        val title: String,
        val mediaType: CatalogMediaType,
        val posterUrl: String?,
    ) : PlayerFavoriteTarget

    data class LiveChannel(
        override val favoriteKey: String,
        val channel: Channel,
    ) : PlayerFavoriteTarget
}

class PlayerViewModel(
    initialStreamUrl: String,
    initialTitle: String,
    private val mediaRepository: MediaRepository,
    private val settingsRepository: SettingsRepository? = null,
    private val liveTvRepository: LiveTvRepository? = null,
    initialLiveChannelId: Long? = null,
    initialLiveZapChannelIds: List<Long> = emptyList(),
    initialProgressKey: String? = null,
    initialSubtitle: String? = null,
    initialAttemptId: Long = 0L,
    initialContentMediaType: CatalogMediaType? = null,
    initialStremioContentId: String? = null,
    initialContentTitle: String? = null,
    initialPosterUrl: String? = null,
    initialSeason: Int? = null,
    initialEpisode: Int? = null,
    initialEpisodeTitle: String? = null,
    private val persistenceScope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private var activeStreamUrl: String = initialStreamUrl
    private var hasExplicitProgressKey: Boolean = !initialProgressKey.isNullOrBlank()
    private var activeProgressKey: String =
        initialProgressKey?.trim()?.takeIf { it.isNotEmpty() } ?: initialStreamUrl
    private var activeContentMediaType: CatalogMediaType? = initialContentMediaType
    private var activeStremioContentId: String? = initialStremioContentId?.trim()?.takeIf { it.isNotEmpty() }
    private var activeContentTitle: String? = initialContentTitle?.trim()?.takeIf { it.isNotEmpty() }
    private var activePosterUrl: String? = initialPosterUrl?.trim()?.takeIf { it.isNotEmpty() }
    private var activeSeason: Int? = initialSeason
    private var activeEpisode: Int? = initialEpisode
    private var activeEpisodeTitle: String? = initialEpisodeTitle?.trim()?.takeIf { it.isNotEmpty() }
    private var activeSessionId: Long = Long.MIN_VALUE
    private var activeAttemptId: Long = initialAttemptId
    private var activeLiveChannel: Channel? = null
    private var activeLiveZapChannelIds: List<Long> = if (initialLiveChannelId != null) {
        initialLiveZapChannelIds
    } else {
        emptyList()
    }
    private var zapJob: Job? = null
    private var favoriteObservationJob: Job? = null

    private val initialIsTorrent: Boolean =
        initialLiveChannelId == null && TorrentSourceParser.isTorrentSource(initialStreamUrl)

    private val _uiState = MutableStateFlow(
        PlayerUiState(
            attemptId = initialAttemptId,
            streamUrl = initialStreamUrl,
            title = initialTitle,
            subtitle = initialSubtitle?.trim()?.takeIf { it.isNotEmpty() },
            streamFormat = ExoPlayerFactory.detectStreamFormat(initialStreamUrl),
            isLiveChannel = initialLiveChannelId != null,
            isTorrentStream = initialIsTorrent,
            liveChannelId = initialLiveChannelId,
            isCheckingSavedProgress = initialLiveChannelId == null && !initialIsTorrent,
            shouldStartPlayback = initialLiveChannelId != null,
        ),
    )
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    @Volatile
    private var lastSavedPositionMs: Long = -1L

    init {
        if (initialLiveChannelId != null) {
            loadLiveChannelMetadata(initialLiveChannelId, incrementTick = true)
        } else {
            observeActiveFavorite()
            if (!initialIsTorrent) {
                loadSavedProgress(activeProgressKey)
            }
        }
    }

    fun openStream(
        streamUrl: String,
        title: String,
        sessionId: Long,
        liveChannelId: Long? = null,
        liveZapChannelIds: List<Long> = emptyList(),
        progressKey: String? = null,
        subtitle: String? = null,
        attemptId: Long = sessionId,
        contentMediaType: CatalogMediaType? = activeContentMediaType,
        stremioContentId: String? = activeStremioContentId,
        contentTitle: String? = activeContentTitle,
        posterUrl: String? = activePosterUrl,
        season: Int? = activeSeason,
        episode: Int? = activeEpisode,
        episodeTitle: String? = activeEpisodeTitle,
    ) {
        val resolvedProgressKey = progressKey?.trim()?.takeIf { it.isNotEmpty() } ?: streamUrl
        val normalizedSubtitle = subtitle?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedStremioId = stremioContentId?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedContentTitle = contentTitle?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedPosterUrl = posterUrl?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedEpisodeTitle = episodeTitle?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedZapIds = if (liveChannelId != null) liveZapChannelIds else emptyList()
        if (attemptId == activeAttemptId &&
            sessionId == activeSessionId &&
            streamUrl == activeStreamUrl &&
            resolvedProgressKey == activeProgressKey &&
            liveChannelId == _uiState.value.liveChannelId &&
            resolvedZapIds == activeLiveZapChannelIds &&
            normalizedSubtitle == _uiState.value.subtitle &&
            contentMediaType == activeContentMediaType &&
            normalizedStremioId == activeStremioContentId &&
            normalizedContentTitle == activeContentTitle &&
            normalizedPosterUrl == activePosterUrl &&
            season == activeSeason &&
            episode == activeEpisode &&
            normalizedEpisodeTitle == activeEpisodeTitle
        ) {
            return
        }
        zapJob?.cancel()
        favoriteObservationJob?.cancel()
        activeSessionId = sessionId
        activeAttemptId = attemptId
        activeStreamUrl = streamUrl
        hasExplicitProgressKey = !progressKey.isNullOrBlank()
        activeProgressKey = resolvedProgressKey
        activeContentMediaType = contentMediaType
        activeStremioContentId = normalizedStremioId
        activeContentTitle = normalizedContentTitle
        activePosterUrl = normalizedPosterUrl
        activeSeason = season
        activeEpisode = episode
        activeEpisodeTitle = normalizedEpisodeTitle
        activeLiveChannel = null
        activeLiveZapChannelIds = resolvedZapIds
        lastSavedPositionMs = -1L

        val isLive = liveChannelId != null
        val isTorrent = !isLive && TorrentSourceParser.isTorrentSource(streamUrl)
        _uiState.value = PlayerUiState(
            attemptId = attemptId,
            streamUrl = streamUrl,
            title = title,
            subtitle = normalizedSubtitle,
            streamFormat = ExoPlayerFactory.detectStreamFormat(streamUrl),
            isLiveChannel = isLive,
            isTorrentStream = isTorrent,
            liveChannelId = liveChannelId,
            channelSwitchTick = if (isLive) 1 else 0,
            isCheckingSavedProgress = !isLive && !isTorrent,
            shouldStartPlayback = isLive,
            isBuffering = true,
            resizeMode = VideoResizeMode.FIT,
            isAudioIncompatible = false,
            errorInfo = null,
            errorMessage = null,
        )

        if (liveChannelId != null) {
            loadLiveChannelMetadata(liveChannelId, incrementTick = false)
        } else {
            observeActiveFavorite()
            if (!isTorrent) {
                loadSavedProgress(resolvedProgressKey)
            }
        }
    }

    /**
     * Se invoca cuando el motor de torrents completó el buffer inicial del archivo elegido.
     * - Si se abrió desde el catálogo/selector de fuentes (`cinemeta:...`), conserva la clave de
     *   progreso y el título de la película/episodio para compartir progreso con fuentes directas.
     * - Si se abrió un magnet manual desde Configuración, usa `torrent://<infoHash>/<fileIndex>` y
     *   el nombre del archivo de video.
     */
    fun onTorrentReadyToPlay(
        fileName: String,
        canonicalProgressKey: String,
    ) {
        if (_uiState.value.isLiveChannel) return
        val resolvedKey = if (hasExplicitProgressKey) {
            activeProgressKey
        } else {
            canonicalProgressKey.ifBlank { activeProgressKey }
        }
        activeProgressKey = resolvedKey
        lastSavedPositionMs = -1L
        _uiState.update { state ->
            state.copy(
                title = if (hasExplicitProgressKey) state.title else fileName.ifBlank { state.title },
                isTorrentStream = true,
                isCheckingSavedProgress = true,
                shouldStartPlayback = false,
                isAudioIncompatible = false,
                errorInfo = null,
                errorMessage = null,
            )
        }
        loadSavedProgress(resolvedKey)
    }

    fun onAudioCompatibilityChanged(incompatible: Boolean) {
        _uiState.update { state ->
            if (state.isAudioIncompatible == incompatible) {
                state
            } else {
                state.copy(isAudioIncompatible = incompatible)
            }
        }
    }

    private fun loadLiveChannelMetadata(channelId: Long, incrementTick: Boolean) {
        val repo = liveTvRepository ?: return
        val sessionAtStart = activeSessionId
        val zapIds = activeLiveZapChannelIds
        viewModelScope.launch {
            val groupByFirst = runCatching {
                withContext(ioDispatcher) {
                    settingsRepository?.getCurrentSettings()?.groupByFirstCategory ?: true
                }
            }.getOrDefault(true)

            val resolved: Triple<Channel, Int, Int> = runCatching {
                withContext(ioDispatcher) {
                    if (zapIds.isNotEmpty()) {
                        val channel = repo.getChannelById(channelId)
                        if (channel != null) {
                            val idx = zapIds.indexOf(channel.id)
                            val number = if (idx >= 0) idx + 1 else 1
                            Triple(channel, number, zapIds.size)
                        } else {
                            null
                        }
                    } else {
                        repo.getChannelContext(
                            channelId = channelId,
                            groupByFirstCategory = groupByFirst,
                        )?.let { ctx ->
                            Triple(ctx.channel, ctx.numberInCategory, ctx.totalInCategory)
                        }
                    }
                }
            }.onFailure { error ->
                Log.e(LOG_TAG, "Error consultando metadatos del canal en Room", error)
            }.getOrNull() ?: return@launch

            if (activeSessionId != sessionAtStart) return@launch
            val (channel, numberInList, totalInList) = resolved
            activeLiveChannel = channel
            activeStreamUrl = channel.streamUrl
            _uiState.update { state ->
                state.copy(
                    streamUrl = channel.streamUrl,
                    title = channel.name,
                    streamFormat = ExoPlayerFactory.detectStreamFormat(channel.streamUrl),
                    isLiveChannel = true,
                    liveChannelId = channel.id,
                    liveCategoryName = channel.displayCategory(groupByFirst),
                    liveChannelNumber = numberInList,
                    liveCategoryTotal = totalInList,
                    channelSwitchTick = if (incrementTick) state.channelSwitchTick + 1 else state.channelSwitchTick,
                )
            }
            observeActiveFavorite()
        }
    }

    private fun resolveFavoriteTarget(): PlayerFavoriteTarget? {
        if (_uiState.value.isLiveChannel) {
            val channel = activeLiveChannel ?: return null
            return PlayerFavoriteTarget.LiveChannel(
                favoriteKey = ChannelFavoriteKey.buildKey(channel),
                channel = channel,
            )
        }
        val parsedProgress = CatalogProgressKey.parse(activeProgressKey)
        val mediaType = activeContentMediaType ?: parsedProgress?.mediaType ?: return null
        val imdbId = when (mediaType) {
            CatalogMediaType.SERIES -> {
                parsedProgress?.imdbId
                    ?: SeriesIdResolver.resolveSeriesId(
                        contentMediaType = mediaType,
                        stremioContentId = activeStremioContentId,
                        progressKey = activeProgressKey,
                    )
            }

            CatalogMediaType.MOVIE -> {
                parsedProgress?.imdbId
                    ?: activeStremioContentId?.substringBefore(':')?.trim()?.takeIf { it.isNotEmpty() }
            }
        } ?: return null

        val favoriteTitle = activeContentTitle
            ?: _uiState.value.title.substringBefore(" • ").trim().ifEmpty { _uiState.value.title }

        return PlayerFavoriteTarget.Catalog(
            favoriteKey = CatalogFavoriteKey.buildKey(type = mediaType, imdbId = imdbId),
            title = favoriteTitle,
            mediaType = mediaType,
            posterUrl = activePosterUrl,
        )
    }

    private fun observeActiveFavorite() {
        favoriteObservationJob?.cancel()
        val target = resolveFavoriteTarget()
        if (target == null) {
            _uiState.update { it.copy(canToggleFavorite = false, isFavorite = false) }
            return
        }
        _uiState.update { it.copy(canToggleFavorite = true) }
        val expectedKey = target.favoriteKey
        favoriteObservationJob = viewModelScope.launch {
            mediaRepository
                .observeIsFavorite(expectedKey)
                .distinctUntilChanged()
                .catch { error ->
                    Log.e(LOG_TAG, "Error observando favorito activo en Room", error)
                }
                .collect { fav ->
                    _uiState.update { state ->
                        if (state.canToggleFavorite && state.isFavorite == fav) {
                            state
                        } else {
                            state.copy(canToggleFavorite = true, isFavorite = fav)
                        }
                    }
                }
        }
    }

    fun toggleFavorite() {
        val target = resolveFavoriteTarget() ?: return
        viewModelScope.launch {
            val added = runCatching {
                withContext(ioDispatcher) {
                    when (target) {
                        is PlayerFavoriteTarget.Catalog -> mediaRepository.toggleCatalogFavorite(
                            favoriteKey = target.favoriteKey,
                            title = target.title,
                            mediaType = target.mediaType.roomMediaType,
                            posterUrl = target.posterUrl,
                        )

                        is PlayerFavoriteTarget.LiveChannel -> mediaRepository.toggleChannelFavorite(
                            channel = target.channel,
                        )
                    }
                }
            }.onFailure { error ->
                Log.e(LOG_TAG, "Error alternando favorito desde el reproductor", error)
            }.getOrNull() ?: return@launch

            _uiState.update { state ->
                state.copy(
                    isFavorite = added,
                    favoriteFeedbackAdded = added,
                    favoriteFeedbackTick = state.favoriteFeedbackTick + 1,
                )
            }
        }
    }

    fun dismissFavoriteFeedback() {
        _uiState.update { state ->
            if (state.favoriteFeedbackAdded == null) {
                state
            } else {
                state.copy(favoriteFeedbackAdded = null)
            }
        }
    }

    /**
     * Cambia al siguiente episodio automáticamente en reproducción continua.
     * Reinicia la relación de aspecto a [VideoResizeMode.FIT] al tratarse de un nuevo contenido.
     */
    fun onAutoNextEpisode(
        streamUrl: String,
        title: String,
    ) {
        zapJob?.cancel()
        favoriteObservationJob?.cancel()
        activeStreamUrl = streamUrl
        hasExplicitProgressKey = false
        activeProgressKey = streamUrl
        activeLiveChannel = null
        activeLiveZapChannelIds = emptyList()
        lastSavedPositionMs = -1L

        _uiState.value = PlayerUiState(
            streamUrl = streamUrl,
            title = title,
            streamFormat = ExoPlayerFactory.detectStreamFormat(streamUrl),
            isLiveChannel = false,
            isTorrentStream = false,
            liveChannelId = null,
            channelSwitchTick = _uiState.value.channelSwitchTick + 1,
            isCheckingSavedProgress = true,
            shouldStartPlayback = false,
            isBuffering = true,
            resizeMode = VideoResizeMode.FIT,
            isAudioIncompatible = false,
        )
        loadSavedProgress(streamUrl)
    }

    /**
     * Cambia al canal siguiente (D-Pad Arriba) o anterior (D-Pad Abajo).
     * - Si la reproducción empezó desde resultados de búsqueda, recorre únicamente los resultados
     *   de esa búsqueda con wrap-around.
     * - En caso contrario, recorre la categoría activa (agrupada o sin agrupar según ajuste),
     *   respetando categorías ocultas y restableciendo la relación de aspecto a [VideoResizeMode.FIT].
     */
    fun zapChannel(next: Boolean) {
        val currentState = _uiState.value
        if (!currentState.isLiveChannel) return
        val repo = liveTvRepository ?: return

        zapJob?.cancel()
        val sessionAtStart = activeSessionId
        val zapIds = activeLiveZapChannelIds
        zapJob = viewModelScope.launch {
            val currentSettings = runCatching {
                withContext(ioDispatcher) { settingsRepository?.getCurrentSettings() }
            }.getOrNull()
            val groupByFirst = currentSettings?.groupByFirstCategory ?: true

            val resolvedTarget: Triple<Channel, Int, Int> = if (zapIds.isNotEmpty()) {
                val currentId = activeLiveChannel?.id ?: currentState.liveChannelId ?: return@launch
                val currentIdx = zapIds.indexOf(currentId)
                val size = zapIds.size
                val step = if (next) 1 else -1
                runCatching {
                    withContext(ioDispatcher) {
                        var found: Triple<Channel, Int, Int>? = null
                        for (offset in 1..size) {
                            val candidateIdx = if (currentIdx >= 0) {
                                ((currentIdx + step * offset) % size + size) % size
                            } else {
                                if (next) (offset - 1) % size else (size - offset) % size
                            }
                            val candidate = repo.getChannelById(zapIds[candidateIdx])
                            if (candidate != null) {
                                found = Triple(candidate, candidateIdx + 1, size)
                                break
                            }
                        }
                        found
                    }
                }.onFailure { error ->
                    Log.e(LOG_TAG, "Error consultando canal de búsqueda adyacente en Room", error)
                }.getOrNull()
            } else {
                val currentChannel = activeLiveChannel ?: currentState.liveChannelId?.let { id ->
                    runCatching {
                        withContext(ioDispatcher) {
                            repo.getChannelContext(id, groupByFirstCategory = groupByFirst)?.channel
                        }
                    }.getOrNull()
                } ?: return@launch

                val hiddenCategories = currentSettings?.hiddenCategoriesFor(currentChannel.listId).orEmpty()
                runCatching {
                    withContext(ioDispatcher) {
                        repo.getAdjacentChannel(
                            currentChannel = currentChannel,
                            next = next,
                            hiddenCategories = hiddenCategories,
                            groupByFirstCategory = groupByFirst,
                        )
                    }
                }.onFailure { error ->
                    Log.e(LOG_TAG, "Error consultando canal adyacente en Room", error)
                }.getOrNull()?.let { ctx ->
                    Triple(ctx.channel, ctx.numberInCategory, ctx.totalInCategory)
                }
            } ?: return@launch

            if (activeSessionId != sessionAtStart) return@launch

            val (target, numberInList, totalInList) = resolvedTarget
            activeLiveChannel = target
            activeStreamUrl = target.streamUrl

            _uiState.update { state ->
                // Restablece explícitamente la relación de aspecto a Ajustar (FIT) al cambiar de canal.
                state.copy(
                    streamUrl = target.streamUrl,
                    title = target.name,
                    streamFormat = ExoPlayerFactory.detectStreamFormat(target.streamUrl),
                    isLiveChannel = true,
                    liveChannelId = target.id,
                    liveCategoryName = target.displayCategory(groupByFirst),
                    liveChannelNumber = numberInList,
                    liveCategoryTotal = totalInList,
                    channelSwitchTick = state.channelSwitchTick + 1,
                    isCheckingSavedProgress = false,
                    resumePromptPositionMs = null,
                    shouldStartPlayback = true,
                    pendingSeekPositionMs = null,
                    isPlaying = false,
                    isBuffering = true,
                    currentPositionMs = 0L,
                    durationMs = 0L,
                    bufferedPositionMs = 0L,
                    resizeMode = VideoResizeMode.FIT,
                    isAudioIncompatible = false,
                    errorInfo = null,
                    errorMessage = null,
                )
            }
            observeActiveFavorite()
        }
    }

    private fun loadSavedProgress(targetStreamUrl: String) {
        viewModelScope.launch {
            val resumeEnabled = runCatching {
                withContext(ioDispatcher) {
                    settingsRepository?.getCurrentSettings()?.resumePlayback ?: true
                }
            }.onFailure { error ->
                Log.e(LOG_TAG, "Error leyendo ajuste resumePlayback en DataStore", error)
            }.getOrDefault(true)

            if (targetStreamUrl != activeProgressKey || _uiState.value.isLiveChannel) return@launch

            if (!resumeEnabled) {
                // Ajuste "Reanudar donde lo dejé" desactivado: iniciar desde 0,
                // manteniendo el guardado periódico de progreso en Room sin cambios.
                _uiState.update { state ->
                    state.copy(
                        isCheckingSavedProgress = false,
                        resumePromptPositionMs = null,
                        resumePromptDurationMs = 0L,
                        shouldStartPlayback = true,
                        pendingSeekPositionMs = 0L,
                        currentPositionMs = 0L,
                    )
                }
                return@launch
            }

            val saved = runCatching {
                withContext(ioDispatcher) {
                    mediaRepository.getPlaybackProgress(targetStreamUrl)
                }
            }.onFailure { error ->
                Log.e(LOG_TAG, "Error consultando PlaybackProgress en Room", error)
            }.getOrNull()

            if (targetStreamUrl != activeProgressKey || _uiState.value.isLiveChannel) return@launch

            if (saved != null && isEligibleForResume(saved)) {
                lastSavedPositionMs = saved.positionMs
                _uiState.update { state ->
                    state.copy(
                        isCheckingSavedProgress = false,
                        resumePromptPositionMs = saved.positionMs,
                        resumePromptDurationMs = saved.durationMs,
                        shouldStartPlayback = false,
                        currentPositionMs = saved.positionMs,
                        durationMs = saved.durationMs.coerceAtLeast(0L),
                    )
                }
            } else {
                _uiState.update { state ->
                    state.copy(
                        isCheckingSavedProgress = false,
                        resumePromptPositionMs = null,
                        shouldStartPlayback = true,
                    )
                }
            }
        }
    }

    fun confirmResume(): Long {
        val targetMs = _uiState.value.resumePromptPositionMs ?: 0L
        _uiState.update { state ->
            state.copy(
                resumePromptPositionMs = null,
                shouldStartPlayback = true,
                pendingSeekPositionMs = targetMs,
                currentPositionMs = targetMs,
            )
        }
        return targetMs
    }

    fun startFromBeginning() {
        _uiState.update { state ->
            state.copy(
                resumePromptPositionMs = null,
                shouldStartPlayback = true,
                pendingSeekPositionMs = 0L,
                currentPositionMs = 0L,
            )
        }
    }

    fun consumePendingSeek() {
        if (_uiState.value.pendingSeekPositionMs == null) return
        _uiState.update { it.copy(pendingSeekPositionMs = null) }
    }

    fun cycleResizeMode(): VideoResizeMode {
        val nextMode = _uiState.value.resizeMode.next()
        _uiState.update { it.copy(resizeMode = nextMode) }
        return nextMode
    }

    fun updatePlaybackSnapshot(
        isPlaying: Boolean,
        isBuffering: Boolean,
        positionMs: Long,
        durationMs: Long,
        bufferedPositionMs: Long,
    ) {
        val safePosition = positionMs.coerceAtLeast(0L)
        val safeDuration = durationMs.coerceAtLeast(0L)
        val safeBuffered = bufferedPositionMs.coerceAtLeast(0L)

        _uiState.update { state ->
            if (state.isLiveChannel) {
                return@update state.copy(
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                )
            }
            // Mientras el overlay de reanudación está visible, conservar la marca guardada en UI
            val displayedPosition = if (state.isShowingResumePrompt) {
                state.resumePromptPositionMs ?: safePosition
            } else {
                safePosition
            }
            val displayedDuration = if (safeDuration > 0L) safeDuration else state.durationMs
            state.copy(
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                currentPositionMs = displayedPosition,
                durationMs = displayedDuration,
                bufferedPositionMs = safeBuffered,
            )
        }
    }

    fun onPlayerError(info: PlaybackErrorInfo) {
        _uiState.update { state ->
            state.copy(
                isPlaying = false,
                isBuffering = false,
                errorInfo = info,
                errorMessage = info.userMessage,
            )
        }
    }

    fun onPlayerError(message: String) {
        onPlayerError(
            PlaybackErrorInfo(
                userMessage = message,
                technicalDetails = null,
                errorCodeName = null,
                isCapabilityError = false,
                canRetry = true,
            ),
        )
    }

    fun clearError() {
        _uiState.update { state ->
            state.copy(
                isBuffering = true,
                isAudioIncompatible = false,
                errorInfo = null,
                errorMessage = null,
            )
        }
    }

    fun saveProgress(
        positionMs: Long,
        durationMs: Long,
        force: Boolean = false,
    ) {
        val currentState = _uiState.value
        // Los canales en vivo NUNCA guardan progreso de reproducción en Room.
        if (currentState.isLiveChannel) {
            return
        }
        // No sobrescribir el progreso guardado si el usuario aún no decide en el overlay de reanudación
        if (currentState.isCheckingSavedProgress || currentState.isShowingResumePrompt) {
            return
        }

        val safePosition = positionMs.coerceAtLeast(0L)
        val safeDuration = durationMs.coerceAtLeast(0L)

        if (!force && safePosition == lastSavedPositionMs) {
            return
        }

        // Si el video llegó prácticamente al final (>= 98%), limpiar progreso para reiniciar en la próxima vista
        if (safeDuration > 0L && safePosition >= (safeDuration * CLEAR_PROGRESS_RATIO).toLong()) {
            clearSavedProgress()
            return
        }

        // Evitar guardar posición 0 involuntaria si no se ha reproducido nada significativo
        if (safePosition < MIN_PERSIST_POSITION_MS && !force) {
            return
        }
        if (safePosition < MIN_PERSIST_POSITION_MS && lastSavedPositionMs <= 0L) {
            return
        }

        lastSavedPositionMs = safePosition
        val targetStreamUrl = activeProgressKey
        val parsedKey = CatalogProgressKey.parse(targetStreamUrl)
        val resolvedCatalogType = activeContentMediaType ?: parsedKey?.mediaType
        val resolvedMediaType = resolvedCatalogType?.roomMediaType
        val resolvedSeriesId = if (resolvedCatalogType == CatalogMediaType.SERIES) {
            parsedKey?.imdbId ?: SeriesIdResolver.resolveSeriesId(
                contentMediaType = activeContentMediaType,
                stremioContentId = activeStremioContentId,
                progressKey = targetStreamUrl,
            )
        } else {
            null
        }
        val resolvedSeason = if (resolvedCatalogType == CatalogMediaType.SERIES) {
            activeSeason ?: parsedKey?.season
        } else {
            null
        }
        val resolvedEpisode = if (resolvedCatalogType == CatalogMediaType.SERIES) {
            activeEpisode ?: parsedKey?.episode
        } else {
            null
        }
        val resolvedTitle = activeContentTitle
            ?: currentState.title.trim().takeIf { it.isNotEmpty() }
        val resolvedEpisodeTitle = if (resolvedCatalogType == CatalogMediaType.SERIES) {
            activeEpisodeTitle
        } else {
            null
        }
        val progress = PlaybackProgress(
            streamUrl = targetStreamUrl,
            positionMs = safePosition,
            durationMs = safeDuration,
            lastUpdated = clock(),
            userId = DEFAULT_USER_ID,
            title = resolvedTitle,
            posterUrl = activePosterUrl,
            mediaType = resolvedMediaType,
            seriesId = resolvedSeriesId,
            season = resolvedSeason,
            episode = resolvedEpisode,
            episodeTitle = resolvedEpisodeTitle,
        )

        val scope = persistenceScope ?: viewModelScope
        scope.launch(ioDispatcher) {
            withContext(NonCancellable) {
                runCatching {
                    mediaRepository.savePlaybackProgress(progress)
                }.onFailure { error ->
                    Log.e(LOG_TAG, "Error guardando PlaybackProgress en Room", error)
                }
            }
        }
    }

    fun onPlaybackEnded() {
        val isLive = _uiState.value.isLiveChannel
        _uiState.update { it.copy(isPlaying = false, isBuffering = false) }
        if (!isLive) {
            clearSavedProgress()
        }
    }

    private fun clearSavedProgress() {
        if (_uiState.value.isLiveChannel) return
        lastSavedPositionMs = 0L
        val targetStreamUrl = activeProgressKey
        val scope = persistenceScope ?: viewModelScope
        scope.launch(ioDispatcher) {
            withContext(NonCancellable) {
                runCatching {
                    mediaRepository.removePlaybackProgress(targetStreamUrl)
                }.onFailure { error ->
                    Log.e(LOG_TAG, "Error limpiando PlaybackProgress en Room", error)
                }
            }
        }
    }

    override fun onCleared() {
        zapJob?.cancel()
        favoriteObservationJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val LOG_TAG = "CineTV_Player"
        const val SEEK_INCREMENT_MS = 10_000L
        const val AUTOSAVE_INTERVAL_MS = 10_000L
        const val MIN_RESUME_POSITION_MS = 5_000L
        private const val MIN_PERSIST_POSITION_MS = 1_000L
        const val RESUME_MAX_COMPLETION_RATIO = 0.95f
        const val CLEAR_PROGRESS_RATIO = 0.98f

        internal fun isEligibleForResume(progress: PlaybackProgress): Boolean {
            if (progress.positionMs < MIN_RESUME_POSITION_MS) return false
            if (progress.durationMs > 0L) {
                val maxResumePosition = (progress.durationMs * RESUME_MAX_COMPLETION_RATIO).toLong()
                if (progress.positionMs >= maxResumePosition) return false
            }
            return true
        }

        fun clampSeekPosition(targetMs: Long, durationMs: Long): Long {
            val safeTarget = targetMs.coerceAtLeast(0L)
            if (durationMs <= 0L) return safeTarget
            val maxSafePosition = (durationMs - 1_000L).coerceAtLeast(0L)
            return safeTarget.coerceAtMost(maxSafePosition)
        }

        fun provideFactory(
            streamUrl: String,
            title: String,
            mediaRepository: MediaRepository,
            settingsRepository: SettingsRepository? = null,
            liveTvRepository: LiveTvRepository? = null,
            initialLiveChannelId: Long? = null,
            initialLiveZapChannelIds: List<Long> = emptyList(),
            initialProgressKey: String? = null,
            initialSubtitle: String? = null,
            initialAttemptId: Long = 0L,
            initialContentMediaType: CatalogMediaType? = null,
            initialStremioContentId: String? = null,
            initialContentTitle: String? = null,
            initialPosterUrl: String? = null,
            initialSeason: Int? = null,
            initialEpisode: Int? = null,
            initialEpisodeTitle: String? = null,
            persistenceScope: CoroutineScope? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(PlayerViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return PlayerViewModel(
                    initialStreamUrl = streamUrl,
                    initialTitle = title,
                    mediaRepository = mediaRepository,
                    settingsRepository = settingsRepository,
                    liveTvRepository = liveTvRepository,
                    initialLiveChannelId = initialLiveChannelId,
                    initialLiveZapChannelIds = initialLiveZapChannelIds,
                    initialProgressKey = initialProgressKey,
                    initialSubtitle = initialSubtitle,
                    initialAttemptId = initialAttemptId,
                    initialContentMediaType = initialContentMediaType,
                    initialStremioContentId = initialStremioContentId,
                    initialContentTitle = initialContentTitle,
                    initialPosterUrl = initialPosterUrl,
                    initialSeason = initialSeason,
                    initialEpisode = initialEpisode,
                    initialEpisodeTitle = initialEpisodeTitle,
                    persistenceScope = persistenceScope,
                ) as T
            }
        }
    }
}
