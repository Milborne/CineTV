package com.example.data.streams

import androidx.compose.runtime.Immutable
import com.example.data.catalog.CatalogMediaType
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

@Immutable
enum class StreamQuality(
    val badgeLabel: String,
) {
    UHD_4K("4K"),
    FHD_1080P("1080p"),
    HD_720P("720p"),
    SD_480P("480p"),
    OTHER("Otros"),
}

@Immutable
sealed interface StreamSourceKind {

    @Immutable
    data class DirectUrl(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
    ) : StreamSourceKind

    @Immutable
    data class Torrent(
        val infoHash: String,
        val fileIdx: Int? = null,
        val trackers: List<String> = emptyList(),
        val filename: String? = null,
        val dhtNodes: List<String> = emptyList(),
    ) : StreamSourceKind {

        /**
         * Construye un enlace magnet estándar (`xt=urn:btih`, `dn`, `tr`) preservando además
         * los nodos `dht:` (`x.dht`) cuando el addon Stremio los incluye en `sources`.
         */
        fun buildMagnetUri(displayNameFallback: String? = null): String {
            val normalizedHash = infoHash.trim().lowercase(Locale.ROOT)
            val sb = StringBuilder("magnet:?xt=urn:btih:")
            sb.append(normalizedHash)

            val displayName = filename?.trim()?.takeIf { it.isNotEmpty() }
                ?: displayNameFallback?.trim()?.takeIf { it.isNotEmpty() }
            if (displayName != null) {
                sb.append("&dn=").append(encodeQueryComponent(displayName))
            }

            val seenTrackers = LinkedHashSet<String>()
            for (rawTracker in trackers) {
                val cleaned = normalizeTrackerUri(rawTracker) ?: continue
                if (seenTrackers.add(cleaned)) {
                    sb.append("&tr=").append(encodeQueryComponent(cleaned))
                }
            }

            val seenDht = LinkedHashSet<String>()
            for (rawNode in dhtNodes) {
                val cleaned = normalizeDhtNode(rawNode) ?: continue
                if (seenDht.add(cleaned)) {
                    sb.append("&x.dht=").append(encodeQueryComponent(cleaned))
                }
            }
            return sb.toString()
        }
    }

    companion object {
        internal fun normalizeTrackerUri(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val withoutPrefix = if (trimmed.startsWith("tracker:", ignoreCase = true)) {
                trimmed.substring("tracker:".length).trim()
            } else {
                trimmed
            }
            if (withoutPrefix.isEmpty()) return null
            val lower = withoutPrefix.lowercase(Locale.ROOT)
            val supportedScheme = lower.startsWith("udp://") ||
                lower.startsWith("http://") ||
                lower.startsWith("https://") ||
                lower.startsWith("ws://") ||
                lower.startsWith("wss://")
            return if (supportedScheme) withoutPrefix else null
        }

        internal fun normalizeDhtNode(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val withoutPrefix = if (trimmed.startsWith("dht:", ignoreCase = true)) {
                trimmed.substring("dht:".length).trim()
            } else {
                trimmed
            }
            if (withoutPrefix.isEmpty() || withoutPrefix.any { it.isWhitespace() }) return null
            // Acepta formato `host:port` (o `[ipv6]:port`) con puerto válido 1..65535.
            val lastColon = withoutPrefix.lastIndexOf(':')
            if (lastColon <= 0 || lastColon == withoutPrefix.lastIndex) return null
            val host = withoutPrefix.substring(0, lastColon).trim()
            val port = withoutPrefix.substring(lastColon + 1).toIntOrNull() ?: return null
            if (host.isEmpty() || port !in 1..65535) return null
            return "$host:$port"
        }

        private fun encodeQueryComponent(value: String): String {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name())
                .replace("+", "%20")
        }
    }
}

@Immutable
data class StreamSource(
    val id: String,
    val addonName: String,
    val quality: StreamQuality,
    val title: String,
    val sizeBytes: Long? = null,
    val seeders: Int? = null,
    val kind: StreamSourceKind,
    val bingeGroup: String? = null,
    val addonId: Long = 0L,
    val rawDetails: String? = null,
    val languages: List<StreamLanguage> = emptyList(),
    val techTags: List<StreamTechTag> = emptyList(),
    val isSuspiciousSize: Boolean = false,
    val isLikelyIncompatible: Boolean = false,
    val incompatibilityReason: String? = null,
) {
    val isDirect: Boolean
        get() = kind is StreamSourceKind.DirectUrl

    val isTorrent: Boolean
        get() = kind is StreamSourceKind.Torrent

    /** Tamaño formateado una sola vez al crear la instancia para evitar trabajo en cada recomposición. */
    val formattedSize: String? = StreamSourceParser.formatFileSize(sizeBytes)
}

@Immutable
data class StreamTarget(
    val mediaType: CatalogMediaType,
    val imdbId: String,
    val title: String,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    val episodeId: String? = null,
    val posterUrl: String? = null,
) {
    /**
     * Devuelve el identificador del protocolo Stremio:
     * - Películas: `tt1234567`
     * - Episodios de series: `episodeId` de Cinemeta si está disponible, o `tt1234567:{season}:{episode}`.
     */
    fun stremioStreamId(): String {
        val cleanImdbId = imdbId.trim()
        if (mediaType == CatalogMediaType.MOVIE) {
            return cleanImdbId
        }
        val cleanEpisodeId = episodeId?.trim().orEmpty()
        if (cleanEpisodeId.isNotEmpty() && cleanEpisodeId.contains(':')) {
            return cleanEpisodeId
        }
        val resolvedSeason = season ?: 1
        val resolvedEpisode = episode ?: 1
        return "$cleanImdbId:$resolvedSeason:$resolvedEpisode"
    }

    /**
     * Clave estable de progreso en Room (`PlaybackProgress.streamUrl`) independiente de la URL temporal del addon.
     * - Películas: `cinemeta:movie:{imdbId}`
     * - Episodios: `cinemeta:series:{imdbId}:{season}:{episode}`
     */
    fun progressKey(): String {
        val cleanImdbId = imdbId.trim()
        return when (mediaType) {
            CatalogMediaType.MOVIE -> "cinemeta:movie:$cleanImdbId"
            CatalogMediaType.SERIES -> {
                val resolvedSeason = season ?: 1
                val resolvedEpisode = episode ?: 1
                "cinemeta:series:$cleanImdbId:$resolvedSeason:$resolvedEpisode"
            }
        }
    }

    /**
     * Título para el HUD del reproductor:
     * - Películas: título de la película
     * - Series: `{Título de la serie} - S{s}E{e} - {Título del episodio}`
     */
    fun playerHudTitle(): String {
        val cleanTitle = title.trim()
        if (mediaType != CatalogMediaType.SERIES || season == null || episode == null) {
            return cleanTitle
        }
        val code = "S${season}E${episode}"
        val cleanEpisodeTitle = episodeTitle?.trim().orEmpty()
        return if (cleanEpisodeTitle.isNotEmpty()) {
            "$cleanTitle - $code - $cleanEpisodeTitle"
        } else {
            "$cleanTitle - $code"
        }
    }

    /**
     * Subtítulo compacto de episodio para la cabecera del selector de fuentes.
     */
    fun episodeHeaderSubtitle(): String? {
        if (mediaType != CatalogMediaType.SERIES || season == null || episode == null) {
            return null
        }
        val code = "S${season}E${episode}"
        val cleanEpisodeTitle = episodeTitle?.trim().orEmpty()
        return if (cleanEpisodeTitle.isNotEmpty()) {
            "$code • $cleanEpisodeTitle"
        } else {
            code
        }
    }

    fun cacheKey(): String = "${mediaType.apiValue}:${stremioStreamId()}"
}

@Immutable
enum class AddonErrorReason {
    TIMEOUT,
    HTTP_ERROR,
    NETWORK,
    GENERIC,
}

@Immutable
sealed interface AddonQueryState {
    data object Loading : AddonQueryState
    data class Success(val count: Int) : AddonQueryState
    data object Empty : AddonQueryState
    data class Error(
        val reason: AddonErrorReason = AddonErrorReason.GENERIC,
        val httpCode: Int? = null,
    ) : AddonQueryState
}

@Immutable
data class AddonQueryStatus(
    val addonId: Long,
    val addonName: String,
    val state: AddonQueryState,
)

@Immutable
data class StreamResolutionState(
    val hasEnabledAddons: Boolean = true,
    val hasEligibleStreamAddons: Boolean = true,
    val allAddonsExcluded: Boolean = false,
    val addonStatuses: List<AddonQueryStatus> = emptyList(),
    val sources: List<StreamSource> = emptyList(),
    val isLoading: Boolean = true,
)
