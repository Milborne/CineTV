package com.example.ui.player

import com.example.data.catalog.CatalogMediaType
import com.example.data.settings.AppSettings
import com.example.data.settings.SeriesTrackChoice

object SeriesIdResolver {

    /**
     * Extrae el identificador base de la serie SIN temporada ni episodio:
     * - Si viene `contentMediaType == SERIES` y `stremioContentId` (p. ej. `tt0903747:1:2`), devuelve `tt0903747`.
     * - Si viene `progressKey` con formato `cinemeta:series:{seriesId}:{season}:{episode}`, devuelve `{seriesId}`.
     * - Para películas o TV en vivo devuelve `null`.
     */
    fun resolveSeriesId(
        contentMediaType: CatalogMediaType? = null,
        stremioContentId: String? = null,
        progressKey: String? = null,
    ): String? {
        if (contentMediaType == CatalogMediaType.MOVIE) {
            return null
        }
        val cleanContentId = stremioContentId?.trim().orEmpty()
        if (contentMediaType == CatalogMediaType.SERIES && cleanContentId.isNotEmpty()) {
            return stripSeasonEpisodeSuffix(cleanContentId)
        }

        val cleanKey = progressKey?.trim().orEmpty()
        if (cleanKey.startsWith("cinemeta:series:")) {
            val remainder = cleanKey.removePrefix("cinemeta:series:")
            return stripSeasonEpisodeSuffix(remainder)
        }
        return null
    }

    private fun stripSeasonEpisodeSuffix(raw: String): String? {
        val parts = raw.split(':')
        return when {
            parts.size >= 3 &&
                parts[parts.lastIndex].toIntOrNull() != null &&
                parts[parts.lastIndex - 1].toIntOrNull() != null -> {
                parts.dropLast(2).joinToString(":").trim().takeIf { it.isNotEmpty() }
            }
            else -> raw.trim().takeIf { it.isNotEmpty() }
        }
    }
}

sealed interface TrackDefaultAction {
    data object NoOp : TrackDefaultAction
    data object DisableSubtitles : TrackDefaultAction
    data class SelectSubtitle(val track: PlayerSubtitleTrack) : TrackDefaultAction
    data class SelectAudioAndSubtitle(
        val audioTrack: PlayerAudioTrack?,
        val subtitleTrack: PlayerSubtitleTrack?,
        val disableSubtitles: Boolean,
    ) : TrackDefaultAction
}

object PlaybackTrackDefaultsPlanner {

    fun effectivePreferredAudioIso(
        settings: AppSettings,
        seriesChoice: SeriesTrackChoice?,
    ): String? {
        val seriesAudio = seriesChoice?.audioLanguage?.trim()?.takeIf { it.isNotEmpty() }
        return seriesAudio ?: settings.audioLanguage.isoCode
    }

    fun effectivePreferredSubtitleIso(
        settings: AppSettings,
        seriesChoice: SeriesTrackChoice?,
    ): String? {
        val seriesSub = seriesChoice?.subtitleChoice?.trim()?.takeIf { it.isNotEmpty() }
        if (seriesSub == SeriesTrackChoice.SUBTITLE_OFF_VALUE) {
            return null
        }
        return seriesSub ?: settings.subtitleLanguage.isoCode
    }

    /**
     * Evalúa qué pista de audio/subtítulos debe activarse tras recibir `onTracksChanged`
     * la primera vez que carga un contenido:
     * 1. Si hay memoria de serie para subtítulos: `"off"` desactiva subtítulos; idioma busca pista compatible.
     * 2. Si hay memoria de serie para audio: prioriza pista de audio compatible.
     * 3. Si `autoEnableSubtitles` está activo y no hay anulación manual de la serie:
     *    si el audio activo NO coincide con el idioma preferido de audio, habilita el subtítulo
     *    integrado que coincida con el idioma preferido de subtítulos; si el audio SÍ coincide,
     *    desactiva subtítulos completos automáticos.
     */
    fun planInitialTrackAction(
        snapshot: PlayerTracksSnapshot,
        settings: AppSettings,
        seriesChoice: SeriesTrackChoice?,
    ): TrackDefaultAction {
        if (!snapshot.hasLoadedTracks) return TrackDefaultAction.NoOp

        val preferredAudioIso = effectivePreferredAudioIso(settings, seriesChoice)
        val selectedAudio = snapshot.audioTracks.firstOrNull { it.isSelected }
        val matchingSeriesAudio = seriesChoice?.audioLanguage?.let { savedAudio ->
            findBestAudioTrack(snapshot.audioTracks, savedAudio)
        }
        val audioOverride = if (matchingSeriesAudio != null && !matchingSeriesAudio.isSelected) {
            matchingSeriesAudio
        } else {
            null
        }
        val resolvedAudioLang = (audioOverride ?: selectedAudio)?.normalizedLanguage
            ?: snapshot.selectedAudioLanguage

        val savedSubChoice = seriesChoice?.subtitleChoice?.trim()?.takeIf { it.isNotEmpty() }
        if (savedSubChoice != null) {
            return if (savedSubChoice == SeriesTrackChoice.SUBTITLE_OFF_VALUE) {
                if (audioOverride != null) {
                    TrackDefaultAction.SelectAudioAndSubtitle(
                        audioTrack = audioOverride,
                        subtitleTrack = null,
                        disableSubtitles = true,
                    )
                } else {
                    TrackDefaultAction.DisableSubtitles
                }
            } else {
                val targetSub = findBestSubtitleTrack(snapshot.subtitleTracks, savedSubChoice)
                if (audioOverride != null) {
                    TrackDefaultAction.SelectAudioAndSubtitle(
                        audioTrack = audioOverride,
                        subtitleTrack = targetSub,
                        disableSubtitles = false,
                    )
                } else if (targetSub != null && !targetSub.isSelected) {
                    TrackDefaultAction.SelectSubtitle(targetSub)
                } else {
                    TrackDefaultAction.NoOp
                }
            }
        }

        if (!settings.autoEnableSubtitles) {
            return if (audioOverride != null) {
                TrackDefaultAction.SelectAudioAndSubtitle(
                    audioTrack = audioOverride,
                    subtitleTrack = null,
                    disableSubtitles = false,
                )
            } else {
                TrackDefaultAction.NoOp
            }
        }

        val audioMatchesPreferred = preferredAudioIso != null &&
            resolvedAudioLang != null &&
            LanguageNormalizer.areCompatible(resolvedAudioLang, preferredAudioIso)

        if (audioMatchesPreferred) {
            return if (audioOverride != null || snapshot.isSubtitlesEnabled) {
                TrackDefaultAction.SelectAudioAndSubtitle(
                    audioTrack = audioOverride,
                    subtitleTrack = null,
                    disableSubtitles = snapshot.isSubtitlesEnabled,
                )
            } else {
                TrackDefaultAction.NoOp
            }
        }

        val targetSubLanguage = settings.subtitleLanguage.isoCode
            ?: LanguageNormalizer.normalizeCode(java.util.Locale.getDefault().language)
            ?: "es"
        val matchingSub = findBestSubtitleTrack(snapshot.subtitleTracks, targetSubLanguage)
        return when {
            audioOverride != null -> TrackDefaultAction.SelectAudioAndSubtitle(
                audioTrack = audioOverride,
                subtitleTrack = matchingSub,
                disableSubtitles = false,
            )
            matchingSub != null && !matchingSub.isSelected -> TrackDefaultAction.SelectSubtitle(matchingSub)
            else -> TrackDefaultAction.NoOp
        }
    }

    fun findBestAudioTrack(
        tracks: List<PlayerAudioTrack>,
        targetLanguageCode: String,
    ): PlayerAudioTrack? {
        val supported = tracks.filter { it.isSupported }
        val normalizedTarget = LanguageNormalizer.normalizeCode(targetLanguageCode) ?: return null
        return supported.firstOrNull {
            it.normalizedLanguage != null && it.normalizedLanguage.equals(normalizedTarget, ignoreCase = true)
        } ?: supported.firstOrNull {
            LanguageNormalizer.areCompatible(it.normalizedLanguage, normalizedTarget)
        }
    }

    fun findBestSubtitleTrack(
        tracks: List<PlayerSubtitleTrack>,
        targetLanguageCode: String,
    ): PlayerSubtitleTrack? {
        val supported = tracks.filter { it.isSupported }
        val normalizedTarget = LanguageNormalizer.normalizeCode(targetLanguageCode) ?: return null
        val exactMatches = supported.filter {
            it.normalizedLanguage != null && it.normalizedLanguage.equals(normalizedTarget, ignoreCase = true)
        }
        val compatibleMatches = if (exactMatches.isNotEmpty()) {
            exactMatches
        } else {
            supported.filter { LanguageNormalizer.areCompatible(it.normalizedLanguage, normalizedTarget) }
        }
        if (compatibleMatches.isEmpty()) return null
        // Priorizar subtítulos completos no forzados y de texto antes que forzados/SDH/imagen
        return compatibleMatches.minByOrNull { track ->
            var score = 0
            if (track.isForced) score += 10
            if (track.isSdh) score += 2
            if (track.isImageBased) score += 1
            score
        }
    }
}
