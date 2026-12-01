package com.example.data.settings

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.example.R

enum class PreferredQuality(
    val storageValue: String,
    @StringRes val labelRes: Int,
) {
    AUTO("auto", R.string.settings_quality_auto),
    P1080("1080p", R.string.settings_quality_1080p),
    P720("720p", R.string.settings_quality_720p);

    companion object {
        fun fromStorage(value: String?): PreferredQuality =
            entries.firstOrNull { it.storageValue == value } ?: AUTO
    }
}

enum class MediaLanguage(
    val storageValue: String,
    val isoCode: String?,
    @StringRes val labelRes: Int,
) {
    AUTO("auto", null, R.string.settings_language_auto),
    ES("es", "es", R.string.settings_language_es),
    EN("en", "en", R.string.settings_language_en),
    PT("pt", "pt", R.string.settings_language_pt);

    companion object {
        fun fromStorage(value: String?): MediaLanguage =
            entries.firstOrNull { it.storageValue == value } ?: ES
    }
}

enum class SubtitleSize(
    val storageValue: String,
    val fractionalTextSize: Float,
    @StringRes val labelRes: Int,
) {
    SMALL("small", 0.042f, R.string.settings_size_small),
    MEDIUM("medium", 0.056f, R.string.settings_size_medium),
    LARGE("large", 0.074f, R.string.settings_size_large);

    companion object {
        fun fromStorage(value: String?): SubtitleSize =
            entries.firstOrNull { it.storageValue == value } ?: MEDIUM
    }
}

enum class SubtitleTextColor(
    val storageValue: String,
    val argbColor: Int,
    @StringRes val labelRes: Int,
) {
    WHITE("white", android.graphics.Color.WHITE, R.string.settings_sub_color_white),
    YELLOW("yellow", android.graphics.Color.YELLOW, R.string.settings_sub_color_yellow);

    companion object {
        fun fromStorage(value: String?): SubtitleTextColor =
            entries.firstOrNull { it.storageValue == value } ?: WHITE
    }
}

enum class SubtitleBackground(
    val storageValue: String,
    val argbColor: Int,
    @StringRes val labelRes: Int,
) {
    NONE("none", android.graphics.Color.TRANSPARENT, R.string.settings_sub_bg_none),
    SEMI_TRANSPARENT("semi", 0xB3000000.toInt(), R.string.settings_sub_bg_semi),
    SOLID("solid", android.graphics.Color.BLACK, R.string.settings_sub_bg_solid);

    companion object {
        fun fromStorage(value: String?): SubtitleBackground =
            entries.firstOrNull { it.storageValue == value } ?: SEMI_TRANSPARENT
    }
}

enum class SubtitleEdge(
    val storageValue: String,
    @StringRes val labelRes: Int,
) {
    NONE("none", R.string.settings_sub_edge_none),
    OUTLINE("outline", R.string.settings_sub_edge_outline),
    SHADOW("shadow", R.string.settings_sub_edge_shadow);

    companion object {
        fun fromStorage(value: String?): SubtitleEdge =
            entries.firstOrNull { it.storageValue == value } ?: SHADOW
    }
}

enum class SubtitleVerticalPosition(
    val storageValue: String,
    val bottomPaddingFraction: Float,
    @StringRes val labelRes: Int,
) {
    LOW("low", 0.08f, R.string.settings_sub_pos_low),
    MEDIUM("medium", 0.16f, R.string.settings_sub_pos_medium),
    HIGH("high", 0.26f, R.string.settings_sub_pos_high);

    companion object {
        fun fromStorage(value: String?): SubtitleVerticalPosition =
            entries.firstOrNull { it.storageValue == value } ?: LOW
    }
}

enum class BufferSize(
    val storageValue: String,
    @StringRes val labelRes: Int,
) {
    SMALL("small", R.string.settings_size_small),
    MEDIUM("medium", R.string.settings_size_medium),
    LARGE("large", R.string.settings_size_large);

    companion object {
        fun fromStorage(value: String?): BufferSize =
            entries.firstOrNull { it.storageValue == value } ?: MEDIUM
    }
}

enum class IptvAutoUpdateInterval(
    val storageValue: String,
    val intervalMs: Long?,
    @StringRes val labelRes: Int,
) {
    DISABLED("disabled", null, R.string.settings_livetv_autoupdate_disabled),
    HOURS_12("12h", 12L * 60L * 60L * 1_000L, R.string.settings_livetv_autoupdate_12h),
    HOURS_24("24h", 24L * 60L * 60L * 1_000L, R.string.settings_livetv_autoupdate_24h),
    DAYS_7("7d", 7L * 24L * 60L * 60L * 1_000L, R.string.settings_livetv_autoupdate_7d);

    companion object {
        fun fromStorage(value: String?): IptvAutoUpdateInterval =
            entries.firstOrNull { it.storageValue == value } ?: DISABLED
    }
}

enum class TorrentMaxCacheSize(
    val storageValue: String,
    val maxBytes: Long,
    @StringRes val labelRes: Int,
) {
    MB_512("512mb", 512L * 1024L * 1024L, R.string.settings_torrent_cache_512mb),
    GB_1("1gb", 1024L * 1024L * 1024L, R.string.settings_torrent_cache_1gb),
    GB_2("2gb", 2048L * 1024L * 1024L, R.string.settings_torrent_cache_2gb);

    companion object {
        fun fromStorage(value: String?): TorrentMaxCacheSize =
            entries.firstOrNull { it.storageValue == value } ?: GB_1
    }
}

enum class TorrentDownloadLimit(
    val storageValue: String,
    /** 0 indica sin límite para libtorrent. */
    val bytesPerSec: Int,
    @StringRes val labelRes: Int,
) {
    UNLIMITED("unlimited", 0, R.string.settings_torrent_limit_unlimited),
    MBPS_5("5mbps", 5 * 1024 * 1024, R.string.settings_torrent_down_5mb),
    MBPS_10("10mbps", 10 * 1024 * 1024, R.string.settings_torrent_down_10mb),
    MBPS_20("20mbps", 20 * 1024 * 1024, R.string.settings_torrent_down_20mb);

    companion object {
        fun fromStorage(value: String?): TorrentDownloadLimit =
            entries.firstOrNull { it.storageValue == value } ?: UNLIMITED
    }
}

enum class TorrentUploadLimit(
    val storageValue: String,
    /** En libtorrent 0 significa ilimitado; [disableUpload] distingue "0 = no subir" de "sin límite". */
    val bytesPerSec: Int,
    val disableUpload: Boolean,
    @StringRes val labelRes: Int,
) {
    NO_UPLOAD("0", 0, true, R.string.settings_torrent_up_none),
    KBPS_100("100kbps", 100 * 1024, false, R.string.settings_torrent_up_100kb),
    KBPS_500("500kbps", 500 * 1024, false, R.string.settings_torrent_up_500kb),
    UNLIMITED("unlimited", 0, false, R.string.settings_torrent_limit_unlimited);

    companion object {
        fun fromStorage(value: String?): TorrentUploadLimit =
            entries.firstOrNull { it.storageValue == value } ?: KBPS_100
    }
}

@Immutable
data class SeriesTrackChoice(
    val seriesId: String,
    val audioLanguage: String? = null,
    /** Código de idioma normalizado o [SUBTITLE_OFF_VALUE] ("off") para subtítulos desactivados manualmente. */
    val subtitleChoice: String? = null,
    val updatedAtMs: Long = 0L,
) {
    companion object {
        const val SUBTITLE_OFF_VALUE: String = "off"
    }
}

@Immutable
data class AppSettings(
    // TODO: Aplicar preferredQuality al selector de streams adaptativos/fuentes en pasos futuros.
    val preferredQuality: PreferredQuality = PreferredQuality.AUTO,
    // TODO: Aplicar autoPlayNextEpisode cuando se implemente la cola de episodios de Series.
    val autoPlayNextEpisode: Boolean = true,
    val resumePlayback: Boolean = true,
    val subtitleLanguage: MediaLanguage = MediaLanguage.ES,
    val audioLanguage: MediaLanguage = MediaLanguage.ES,
    val subtitleSize: SubtitleSize = SubtitleSize.MEDIUM,
    val subtitleTextColor: SubtitleTextColor = SubtitleTextColor.WHITE,
    val subtitleBackground: SubtitleBackground = SubtitleBackground.SEMI_TRANSPARENT,
    val subtitleEdge: SubtitleEdge = SubtitleEdge.SHADOW,
    val subtitleVerticalPosition: SubtitleVerticalPosition = SubtitleVerticalPosition.LOW,
    val autoEnableSubtitles: Boolean = false,
    val bufferSize: BufferSize = BufferSize.MEDIUM,
    val lowMemoryMode: Boolean = false,
    val defaultIptvListId: Long? = null,
    val iptvAutoUpdateInterval: IptvAutoUpdateInterval = IptvAutoUpdateInterval.DISABLED,
    val epgUrl: String = "",
    val listLastUpdatedMs: Map<Long, Long> = emptyMap(),
    val hiddenCategoriesByList: Map<Long, Set<String>> = emptyMap(),
    val groupByFirstCategory: Boolean = true,
    val torrentMaxCacheSize: TorrentMaxCacheSize = TorrentMaxCacheSize.GB_1,
    val torrentDownloadLimit: TorrentDownloadLimit = TorrentDownloadLimit.UNLIMITED,
    val torrentUploadLimit: TorrentUploadLimit = TorrentUploadLimit.KBPS_100,
    val torrentWifiOnly: Boolean = true,
    val torrentDeleteOnExit: Boolean = true,
    val excludedStreamAddonIds: Set<Long> = emptySet(),
) {
    /**
     * Cuando el modo ahorro de memoria está activo, ExoPlayer siempre utiliza el perfil
     * de buffer Pequeño independientemente del tamaño seleccionado.
     */
    val effectiveBufferSize: BufferSize
        get() = if (lowMemoryMode) BufferSize.SMALL else bufferSize

    fun hiddenCategoriesFor(listId: Long): Set<String> =
        hiddenCategoriesByList[listId].orEmpty()

    fun lastUpdatedFor(listId: Long): Long? =
        listLastUpdatedMs[listId]
}
