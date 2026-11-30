package com.example.ui.player

import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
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
    val errorInfo: PlaybackErrorInfo? = null,
    val errorMessage: String? = null,
) {
    val isShowingResumePrompt: Boolean
        get() = !isLiveChannel && resumePromptPositionMs != null
}

class PlayerViewModel(
    initialStreamUrl: String,
    initialTitle: String,
    private val mediaRepository: MediaRepository,
    private val settingsRepository: SettingsRepository? = null,
    private val liveTvRepository: LiveTvRepository? = null,
    initialLiveChannelId: Long? = null,
    initialProgressKey: String? = null,
    initialSubtitle: String? = null,
    initialAttemptId: Long = 0L,
    private val persistenceScope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private var activeStreamUrl: String = initialStreamUrl
    private var hasExplicitProgressKey: Boolean = !initialProgressKey.isNullOrBlank()
    private var activeProgressKey: String =
        initialProgressKey?.trim()?.takeIf { it.isNotEmpty() } ?: initialStreamUrl
    private var activeSessionId: Long = Long.MIN_VALUE
    private var activeAttemptId: Long = initialAttemptId
    private var activeLiveChannel: Channel? = null
    private var zapJob: Job? = null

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
        } else if (!initialIsTorrent) {
            loadSavedProgress(activeProgressKey)
        }
    }

    fun openStream(
        streamUrl: String,
        title: String,
        sessionId: Long,
        liveChannelId: Long? = null,
        progressKey: String? = null,
        subtitle: String? = null,
        attemptId: Long = sessionId,
    ) {
        val resolvedProgressKey = progressKey?.trim()?.takeIf { it.isNotEmpty() } ?: streamUrl
        val normalizedSubtitle = subtitle?.trim()?.takeIf { it.isNotEmpty() }
        if (attemptId == activeAttemptId &&
            sessionId == activeSessionId &&
            streamUrl == activeStreamUrl &&
            resolvedProgressKey == activeProgressKey &&
            liveChannelId == _uiState.value.liveChannelId &&
            normalizedSubtitle == _uiState.value.subtitle
        ) {
            return
        }
        zapJob?.cancel()
        activeSessionId = sessionId
        activeAttemptId = attemptId
        activeStreamUrl = streamUrl
        hasExplicitProgressKey = !progressKey.isNullOrBlank()
        activeProgressKey = resolvedProgressKey
        activeLiveChannel = null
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
        } else if (!isTorrent) {
            loadSavedProgress(resolvedProgressKey)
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
        viewModelScope.launch {
            val context = runCatching {
                withContext(ioDispatcher) {
                    repo.getChannelContext(channelId)
                }
            }.onFailure { error ->
                Log.e(LOG_TAG, "Error consultando metadatos del canal en Room", error)
            }.getOrNull() ?: return@launch

            if (activeSessionId != sessionAtStart) return@launch
            activeLiveChannel = context.channel
            activeStreamUrl = context.channel.streamUrl
            _uiState.update { state ->
                state.copy(
                    streamUrl = context.channel.streamUrl,
                    title = context.channel.name,
                    streamFormat = ExoPlayerFactory.detectStreamFormat(context.channel.streamUrl),
                    isLiveChannel = true,
                    liveChannelId = context.channel.id,
                    liveCategoryName = context.channel.groupTitle,
                    liveChannelNumber = context.numberInCategory,
                    liveCategoryTotal = context.totalInCategory,
                    channelSwitchTick = if (incrementTick) state.channelSwitchTick + 1 else state.channelSwitchTick,
                )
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
        activeStreamUrl = streamUrl
        hasExplicitProgressKey = false
        activeProgressKey = streamUrl
        activeLiveChannel = null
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
     * Cambia al canal siguiente (D-Pad Arriba) o anterior (D-Pad Abajo) dentro de la misma categoría
     * con wrap-around en los extremos, respetando categorías ocultas y restableciendo la relación
     * de aspecto al valor por defecto ([VideoResizeMode.FIT]).
     */
    fun zapChannel(next: Boolean) {
        val currentState = _uiState.value
        if (!currentState.isLiveChannel) return
        val repo = liveTvRepository ?: return

        zapJob?.cancel()
        val sessionAtStart = activeSessionId
        zapJob = viewModelScope.launch {
            val currentChannel = activeLiveChannel ?: currentState.liveChannelId?.let { id ->
                runCatching {
                    withContext(ioDispatcher) { repo.getChannelContext(id)?.channel }
                }.getOrNull()
            } ?: return@launch

            val hiddenCategories = runCatching {
                withContext(ioDispatcher) {
                    settingsRepository?.getCurrentSettings()?.hiddenCategoriesFor(currentChannel.listId).orEmpty()
                }
            }.getOrDefault(emptySet())

            val nextContext = runCatching {
                withContext(ioDispatcher) {
                    repo.getAdjacentChannel(
                        currentChannel = currentChannel,
                        next = next,
                        hiddenCategories = hiddenCategories,
                    )
                }
            }.onFailure { error ->
                Log.e(LOG_TAG, "Error consultando canal adyacente en Room", error)
            }.getOrNull() ?: return@launch

            if (activeSessionId != sessionAtStart) return@launch

            val target = nextContext.channel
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
                    liveCategoryName = target.groupTitle,
                    liveChannelNumber = nextContext.numberInCategory,
                    liveCategoryTotal = nextContext.totalInCategory,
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
        val progress = PlaybackProgress(
            streamUrl = targetStreamUrl,
            positionMs = safePosition,
            durationMs = safeDuration,
            lastUpdated = clock(),
            userId = DEFAULT_USER_ID,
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
            initialProgressKey: String? = null,
            initialSubtitle: String? = null,
            initialAttemptId: Long = 0L,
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
                    initialProgressKey = initialProgressKey,
                    initialSubtitle = initialSubtitle,
                    initialAttemptId = initialAttemptId,
                    persistenceScope = persistenceScope,
                ) as T
            }
        }
    }
}
