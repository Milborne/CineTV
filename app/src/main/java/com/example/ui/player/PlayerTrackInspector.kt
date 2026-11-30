package com.example.ui.player

import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import java.util.Locale

@Immutable
data class PlayerAudioTrack(
    val id: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val subtitle: String? = null,
    val normalizedLanguage: String?,
    val codecLabel: String?,
    val channelLayout: String?,
    val isSelected: Boolean,
    val isSupported: Boolean,
)

@Immutable
data class PlayerSubtitleTrack(
    val id: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val tags: List<String> = emptyList(),
    val normalizedLanguage: String?,
    val isForced: Boolean = false,
    val isSdh: Boolean = false,
    val isImageBased: Boolean = false,
    val isExternal: Boolean = false,
    val isSelected: Boolean,
    val isSupported: Boolean,
)

@Immutable
data class PlayerTracksSnapshot(
    val hasLoadedTracks: Boolean = false,
    val audioTracks: List<PlayerAudioTrack> = emptyList(),
    val subtitleTracks: List<PlayerSubtitleTrack> = emptyList(),
    val selectedAudioLanguage: String? = null,
    val isSubtitlesEnabled: Boolean = false,
)

object LanguageNormalizer {

    private val ISO_TO_CANONICAL_BASE = mapOf(
        "es" to "es",
        "spa" to "es",
        "spn" to "es",
        "esp" to "es",
        "cas" to "es",
        "en" to "en",
        "eng" to "en",
        "pt" to "pt",
        "por" to "pt",
        "fr" to "fr",
        "fra" to "fr",
        "fre" to "fr",
        "de" to "de",
        "deu" to "de",
        "ger" to "de",
        "it" to "it",
        "ita" to "it",
        "ja" to "ja",
        "jpn" to "ja",
        "ko" to "ko",
        "kor" to "ko",
        "zh" to "zh",
        "zho" to "zh",
        "chi" to "zh",
        "ru" to "ru",
        "rus" to "ru",
        "ar" to "ar",
        "ara" to "ar",
        "ca" to "ca",
        "cat" to "ca",
        "gl" to "gl",
        "glg" to "gl",
        "eu" to "eu",
        "eus" to "eu",
        "baq" to "eu",
        "nl" to "nl",
        "nld" to "nl",
        "dut" to "nl",
        "pl" to "pl",
        "pol" to "pl",
        "tr" to "tr",
        "tur" to "tr",
        "sv" to "sv",
        "swe" to "sv",
        "hi" to "hi",
        "hin" to "hi",
        "ro" to "ro",
        "ron" to "ro",
        "rum" to "ro",
        "el" to "el",
        "ell" to "el",
        "gre" to "el",
        "he" to "he",
        "heb" to "he",
        "iw" to "he",
        "th" to "th",
        "tha" to "th",
        "vi" to "vi",
        "vie" to "vi",
        "id" to "id",
        "ind" to "id",
        "uk" to "uk",
        "ukr" to "uk",
        "cs" to "cs",
        "ces" to "cs",
        "cze" to "cs",
        "hu" to "hu",
        "hun" to "hu",
        "da" to "da",
        "dan" to "da",
        "fi" to "fi",
        "fin" to "fi",
        "no" to "no",
        "nor" to "no",
        "nb" to "no",
        "nn" to "no",
    )

    private val LATIN_SPANISH_REGIONS = setOf(
        "419", "la", "lat", "latam", "mx", "ar", "co", "cl", "pe", "ve",
        "ec", "gt", "cu", "bo", "do", "hn", "py", "sv", "ni", "cr", "pa", "uy", "pr",
    )

    private val SPANISH_DISPLAY_NAMES = mapOf(
        "es" to "Español",
        "es-419" to "Español (Latino)",
        "en" to "Inglés",
        "pt" to "Portugués",
        "pt-BR" to "Portugués (Brasil)",
        "fr" to "Francés",
        "de" to "Alemán",
        "it" to "Italiano",
        "ja" to "Japonés",
        "ko" to "Coreano",
        "zh" to "Chino",
        "ru" to "Ruso",
        "ar" to "Árabe",
        "ca" to "Catalán",
        "gl" to "Gallego",
        "eu" to "Euskera",
        "nl" to "Neerlandés",
        "pl" to "Polaco",
        "tr" to "Turco",
        "sv" to "Sueco",
        "hi" to "Hindi",
        "ro" to "Rumano",
        "el" to "Griego",
        "he" to "Hebreo",
        "th" to "Tailandés",
        "vi" to "Vietnamita",
        "id" to "Indonesio",
        "uk" to "Ucraniano",
        "cs" to "Checo",
        "hu" to "Húngaro",
        "da" to "Danés",
        "fi" to "Finés",
        "no" to "Noruego",
    )

    fun normalizeCode(rawCode: String?, labelHint: String? = null): String? {
        val cleaned = rawCode
            ?.trim()
            ?.replace('_', '-')
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() && it != "und" && it != "unknown" && it != "none" }
        val normalizedLabel = labelHint?.trim()?.lowercase(Locale.ROOT).orEmpty()

        if (cleaned == null) {
            return null
        }

        if (cleaned == "lat" || cleaned == "latam" || cleaned == "spl" || cleaned == "es-la") {
            return "es-419"
        }
        if (cleaned == "pob" || cleaned == "pb" || cleaned == "pt-br") {
            return "pt-BR"
        }

        val parts = cleaned.split('-').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val canonicalBase = ISO_TO_CANONICAL_BASE[parts[0]] ?: parts[0]
        val region = parts.getOrNull(1)

        return when (canonicalBase) {
            "es" -> when {
                region != null && region in LATIN_SPANISH_REGIONS -> "es-419"
                region == null && isLatinoHint(normalizedLabel) -> "es-419"
                else -> "es"
            }

            "pt" -> if (region == "br") "pt-BR" else "pt"

            else -> canonicalBase
        }
    }

    fun spanishNameFor(rawCode: String?, labelHint: String? = null): String? {
        val normalized = normalizeCode(rawCode, labelHint) ?: return null
        SPANISH_DISPLAY_NAMES[normalized]?.let { return it }

        val base = baseLanguage(normalized)
        SPANISH_DISPLAY_NAMES[base]?.let { return it }

        val display = Locale.forLanguageTag(normalized)
            .getDisplayLanguage(Locale("es", "ES"))
            .trim()
        return if (display.isNotEmpty() && !display.equals(normalized, ignoreCase = true)) {
            display.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase(Locale("es", "ES")) else ch.toString()
            }
        } else {
            normalized.uppercase(Locale.ROOT)
        }
    }

    fun baseLanguage(code: String?): String {
        val normalized = normalizeCode(code) ?: return ""
        return normalized.substringBefore('-')
    }

    fun areCompatible(actualCode: String?, preferredCode: String?): Boolean {
        val actualNorm = normalizeCode(actualCode) ?: return false
        val prefNorm = normalizeCode(preferredCode) ?: return false
        if (actualNorm.equals(prefNorm, ignoreCase = true)) return true
        return baseLanguage(actualNorm) == baseLanguage(prefNorm)
    }

    private fun isLatinoHint(lowerLabel: String): Boolean {
        if (lowerLabel.isEmpty()) return false
        if (lowerLabel.contains("castellano") || lowerLabel.contains("españa")) return false
        return lowerLabel.contains("latino") ||
            lowerLabel.contains("latam") ||
            lowerLabel.contains("latin")
    }
}

/**
 * Capacidades reales del decodificador FFmpeg (`org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1`)
 * verificadas contra `FfmpegLibrary` y `libffmpegJNI.so`.
 */
object FfmpegAudioCapabilities {

    /**
     * Códecs compilados en `libffmpegJNI.so` + mapeados en `FfmpegLibrary.getCodecName`:
     * aac, ac3, eac3, eac3-joc, true-hd, mlp, vnd.dts, vnd.dts.hd, flac, alac, mpeg (MP3),
     * g711-mlaw, g711-alaw.
     * Vorbis/Opus/AMR dependen del `MediaCodecAudioRenderer` nativo de Android, y formatos como
     * AC-4 o DTS:X Profile 2 (`audio/vnd.dts.uhd`) no están cubiertos por FFmpeg.
     */
    val SUPPORTED_FFMPEG_AUDIO_MIMES: Set<String> = setOf(
        MimeTypes.AUDIO_AAC,
        MimeTypes.AUDIO_AC3,
        MimeTypes.AUDIO_E_AC3,
        MimeTypes.AUDIO_E_AC3_JOC,
        MimeTypes.AUDIO_TRUEHD,
        MimeTypes.AUDIO_MLAW,
        MimeTypes.AUDIO_ALAW,
        MimeTypes.AUDIO_DTS,
        MimeTypes.AUDIO_DTS_HD,
        MimeTypes.AUDIO_FLAC,
        MimeTypes.AUDIO_ALAC,
        MimeTypes.AUDIO_MPEG,
        "audio/mlp",
    ).map { it.lowercase(Locale.ROOT) }.toSet()

    fun isCoveredByBundledFfmpeg(mimeType: String?): Boolean {
        val clean = mimeType?.trim()?.lowercase(Locale.ROOT) ?: return false
        return clean in SUPPORTED_FFMPEG_AUDIO_MIMES
    }
}

object PlayerTrackInspector {

    const val EXTERNAL_SUBTITLE_ID_PREFIX: String = "cinetv-ext:"

    @OptIn(UnstableApi::class)
    fun inspect(
        tracks: Tracks,
        isTextDisabled: Boolean = false,
    ): PlayerTracksSnapshot {
        val groups = tracks.groups
        if (groups.isEmpty()) {
            return PlayerTracksSnapshot(
                hasLoadedTracks = false,
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                selectedAudioLanguage = null,
                isSubtitlesEnabled = false,
            )
        }

        val audioList = ArrayList<PlayerAudioTrack>()
        val subtitleList = ArrayList<PlayerSubtitleTrack>()
        var selectedAudioLang: String? = null
        var anySubtitleSelected = false
        var audioCounter = 1
        var subtitleCounter = 1

        groups.forEachIndexed { groupIndex, group ->
            when (group.type) {
                C.TRACK_TYPE_AUDIO -> {
                    for (trackIndex in 0 until group.length) {
                        val format = group.getTrackFormat(trackIndex)
                        val isSelected = group.isTrackSelected(trackIndex)
                        val isSupported = group.isTrackSupported(trackIndex)
                        val normalizedLang = LanguageNormalizer.normalizeCode(
                            rawCode = format.language,
                            labelHint = format.label,
                        )
                        if (isSelected && selectedAudioLang == null) {
                            selectedAudioLang = normalizedLang
                        }
                        val codec = formatCodecLabel(format)
                        val channels = formatChannelLayout(format.channelCount)
                        val built = buildAudioDisplayLabel(
                            trackNumber = audioCounter,
                            languageName = LanguageNormalizer.spanishNameFor(
                                rawCode = format.language,
                                labelHint = format.label,
                            ),
                            codec = codec,
                            channelLayout = channels,
                            containerLabel = format.label,
                        )
                        audioList.add(
                            PlayerAudioTrack(
                                id = "a_${groupIndex}_$trackIndex",
                                groupIndex = groupIndex,
                                trackIndex = trackIndex,
                                label = built.title,
                                subtitle = built.metadata,
                                normalizedLanguage = normalizedLang,
                                codecLabel = codec,
                                channelLayout = channels,
                                isSelected = isSelected,
                                isSupported = isSupported,
                            ),
                        )
                        audioCounter += 1
                    }
                }

                C.TRACK_TYPE_TEXT -> {
                    for (trackIndex in 0 until group.length) {
                        val format = group.getTrackFormat(trackIndex)
                        val isSelected = !isTextDisabled && group.isTrackSelected(trackIndex)
                        if (isSelected) {
                            anySubtitleSelected = true
                        }
                        val isSupported = group.isTrackSupported(trackIndex)
                        val isForced = isForcedSubtitle(format)
                        val isSdh = isSdhSubtitle(format)
                        val imageFormat = detectImageSubtitleFormat(format.sampleMimeType)
                        val isExternal = format.id?.startsWith(EXTERNAL_SUBTITLE_ID_PREFIX) == true
                        val normalizedLang = LanguageNormalizer.normalizeCode(
                            rawCode = format.language,
                            labelHint = format.label,
                        )
                        val languageName = LanguageNormalizer.spanishNameFor(
                            rawCode = format.language,
                            labelHint = format.label,
                        )
                        val builtLabel = buildSubtitleDisplayLabel(
                            trackNumber = subtitleCounter,
                            languageName = languageName,
                            containerLabel = format.label,
                            isForced = isForced,
                            isSdh = isSdh,
                            imageFormatLabel = imageFormat,
                        )
                        subtitleList.add(
                            PlayerSubtitleTrack(
                                id = "s_${groupIndex}_$trackIndex",
                                groupIndex = groupIndex,
                                trackIndex = trackIndex,
                                label = builtLabel.primaryLabel,
                                tags = builtLabel.tags,
                                normalizedLanguage = normalizedLang,
                                isForced = isForced,
                                isSdh = isSdh,
                                isImageBased = imageFormat != null,
                                isExternal = isExternal,
                                isSelected = isSelected,
                                isSupported = isSupported,
                            ),
                        )
                        subtitleCounter += 1
                    }
                }
            }
        }

        return PlayerTracksSnapshot(
            hasLoadedTracks = true,
            audioTracks = audioList,
            subtitleTracks = subtitleList,
            selectedAudioLanguage = selectedAudioLang,
            isSubtitlesEnabled = anySubtitleSelected,
        )
    }

    data class BuiltAudioLabel(
        val title: String,
        val metadata: String?,
    )

    fun buildAudioDisplayLabel(
        trackNumber: Int,
        languageName: String?,
        codec: String?,
        channelLayout: String?,
        containerLabel: String?,
    ): BuiltAudioLabel {
        val cleanContainer = containerLabel?.trim()?.takeIf { it.isNotEmpty() }
        val baseTitle = when {
            languageName != null -> languageName
            cleanContainer != null -> cleanContainer
            else -> "Pista $trackNumber"
        }

        val detailParts = ArrayList<String>(3)
        if (!codec.isNullOrBlank()) {
            detailParts.add(codec)
        }
        if (!channelLayout.isNullOrBlank()) {
            detailParts.add(channelLayout)
        }
        if (cleanContainer != null &&
            !cleanContainer.equals(baseTitle, ignoreCase = true) &&
            !baseTitle.contains(cleanContainer, ignoreCase = true)
        ) {
            detailParts.add(cleanContainer)
        }

        val combined = if (detailParts.isEmpty()) {
            baseTitle
        } else {
            "$baseTitle • ${detailParts.joinToString(" • ")}"
        }
        return BuiltAudioLabel(
            title = combined,
            metadata = detailParts.takeIf { it.isNotEmpty() }?.joinToString(" • "),
        )
    }

    data class BuiltSubtitleLabel(
        val primaryLabel: String,
        val tags: List<String>,
    )

    fun buildSubtitleDisplayLabel(
        trackNumber: Int,
        languageName: String?,
        containerLabel: String?,
        isForced: Boolean,
        isSdh: Boolean,
        imageFormatLabel: String?,
    ): BuiltSubtitleLabel {
        val cleanContainer = containerLabel?.trim()?.takeIf { it.isNotEmpty() }
        val baseTitle = when {
            languageName != null -> languageName
            cleanContainer != null -> cleanContainer
            else -> "Pista $trackNumber"
        }
        val tags = ArrayList<String>(3)
        if (isForced) tags.add("Forzados")
        if (isSdh) tags.add("SDH")
        if (!imageFormatLabel.isNullOrBlank()) tags.add(imageFormatLabel)

        val extraTitle = if (
            cleanContainer != null &&
            !cleanContainer.equals(baseTitle, ignoreCase = true) &&
            !baseTitle.contains(cleanContainer, ignoreCase = true) &&
            !cleanContainer.equals("forced", ignoreCase = true) &&
            !cleanContainer.equals("sdh", ignoreCase = true)
        ) {
            "$baseTitle • $cleanContainer"
        } else {
            baseTitle
        }

        return BuiltSubtitleLabel(
            primaryLabel = extraTitle,
            tags = tags,
        )
    }

    @OptIn(UnstableApi::class)
    fun formatCodecLabel(format: Format): String? {
        val mime = format.sampleMimeType?.trim()?.lowercase(Locale.ROOT)
        val codecs = format.codecs?.trim()?.lowercase(Locale.ROOT)
        return when (mime) {
            MimeTypes.AUDIO_AAC.lowercase(Locale.ROOT) -> "AAC"
            MimeTypes.AUDIO_AC3.lowercase(Locale.ROOT) -> "AC3"
            MimeTypes.AUDIO_E_AC3.lowercase(Locale.ROOT) -> "E-AC3"
            MimeTypes.AUDIO_E_AC3_JOC.lowercase(Locale.ROOT) -> "E-AC3"
            MimeTypes.AUDIO_DTS.lowercase(Locale.ROOT) -> "DTS"
            MimeTypes.AUDIO_DTS_HD.lowercase(Locale.ROOT) -> "DTS-HD"
            MimeTypes.AUDIO_DTS_EXPRESS.lowercase(Locale.ROOT) -> "DTS"
            MimeTypes.AUDIO_DTS_X.lowercase(Locale.ROOT) -> "DTS:X"
            MimeTypes.AUDIO_TRUEHD.lowercase(Locale.ROOT) -> "TrueHD"
            "audio/mlp" -> "MLP"
            MimeTypes.AUDIO_MPEG_L2.lowercase(Locale.ROOT) -> "MP2"
            MimeTypes.AUDIO_MPEG_L1.lowercase(Locale.ROOT) -> "MP1"
            MimeTypes.AUDIO_MPEG.lowercase(Locale.ROOT) -> "MP3"
            MimeTypes.AUDIO_OPUS.lowercase(Locale.ROOT) -> "Opus"
            MimeTypes.AUDIO_VORBIS.lowercase(Locale.ROOT) -> "Vorbis"
            MimeTypes.AUDIO_FLAC.lowercase(Locale.ROOT) -> "FLAC"
            MimeTypes.AUDIO_ALAC.lowercase(Locale.ROOT) -> "ALAC"
            MimeTypes.AUDIO_AC4.lowercase(Locale.ROOT) -> "AC-4"
            MimeTypes.AUDIO_RAW.lowercase(Locale.ROOT),
            MimeTypes.AUDIO_ALAW.lowercase(Locale.ROOT),
            MimeTypes.AUDIO_MLAW.lowercase(Locale.ROOT),
            -> "PCM"
            else -> when {
                codecs == null -> null
                codecs.startsWith("mp4a") -> "AAC"
                codecs.startsWith("ac-3") || codecs == "ac3" -> "AC3"
                codecs.startsWith("ec-3") || codecs == "ec3" -> "E-AC3"
                codecs.startsWith("dts") -> "DTS"
                codecs.contains("opus") -> "Opus"
                codecs.contains("flac") -> "FLAC"
                else -> null
            }
        }
    }

    fun formatChannelLayout(channelCount: Int): String? {
        if (channelCount <= 0) return null
        return when (channelCount) {
            1 -> "1.0"
            2 -> "2.0"
            3 -> "2.1"
            4 -> "4.0"
            5 -> "5.0"
            6 -> "5.1"
            7 -> "6.1"
            8 -> "7.1"
            else -> "$channelCount ch"
        }
    }

    @OptIn(UnstableApi::class)
    fun isForcedSubtitle(format: Format): Boolean {
        if ((format.selectionFlags and C.SELECTION_FLAG_FORCED) != 0) return true
        val lowerLabel = format.label?.lowercase(Locale.ROOT).orEmpty()
        return lowerLabel.contains("forced") || lowerLabel.contains("forzad")
    }

    @OptIn(UnstableApi::class)
    fun isSdhSubtitle(format: Format): Boolean {
        val sdhRoles = C.ROLE_FLAG_CAPTION or
            C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND or
            C.ROLE_FLAG_DESCRIBES_VIDEO
        if ((format.roleFlags and sdhRoles) != 0) return true
        val lowerLabel = format.label?.lowercase(Locale.ROOT).orEmpty()
        return lowerLabel.contains("sdh") || lowerLabel.contains("[cc]") || lowerLabel == "cc"
    }

    @OptIn(UnstableApi::class)
    fun detectImageSubtitleFormat(mimeType: String?): String? {
        return when (mimeType?.trim()?.lowercase(Locale.ROOT)) {
            MimeTypes.APPLICATION_PGS -> "PGS"
            MimeTypes.APPLICATION_DVBSUBS -> "DVB"
            MimeTypes.APPLICATION_VOBSUB -> "VobSub"
            else -> null
        }
    }
}
