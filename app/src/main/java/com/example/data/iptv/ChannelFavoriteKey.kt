package com.example.data.iptv

import com.example.data.local.DEFAULT_USER_ID
import com.example.data.local.MediaType
import com.example.data.local.entity.Channel
import com.example.data.local.entity.Favorite
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

data class ParsedChannelFavoriteKey(
    val listId: Long,
    val normalizedName: String,
    val streamUrlHash: String,
)

/**
 * Clave estable para canales favoritos que sobrevive a recargas completas de la lista M3U
 * (donde Room regenera `Channel.id`) sin almacenar ni registrar nunca la URL en texto claro.
 *
 * Formato: `channel:<listId>:<nombreNormalizado>:<sha256_16(streamUrl)>`
 */
object ChannelFavoriteKey {

    private const val PREFIX = "channel:"
    private const val HASH_HEX_LENGTH = 16
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val COLON_REGEX = Regex(":+")

    fun isChannelKey(raw: String?): Boolean {
        return raw?.trim()?.startsWith(PREFIX, ignoreCase = true) == true
    }

    /**
     * Normaliza el nombre para incrustarlo en la clave estable (sin espacios repetidos ni ':').
     */
    fun normalizeNameForKey(name: String): String {
        return name
            .trim()
            .replace(WHITESPACE_REGEX, " ")
            .replace(COLON_REGEX, " ")
            .trim()
            .lowercase(Locale.ROOT)
    }

    /**
     * Normalización compatible con `LOWER(TRIM(name))` en SQLite para acotar consultas sin cargar toda la lista.
     */
    fun normalizeLookupName(name: String): String {
        return name.trim().lowercase(Locale.ROOT)
    }

    fun hashStreamUrl(streamUrl: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(streamUrl.trim().toByteArray(StandardCharsets.UTF_8))
        val sb = StringBuilder(HASH_HEX_LENGTH)
        for (i in 0 until (HASH_HEX_LENGTH / 2)) {
            sb.append(String.format(Locale.ROOT, "%02x", digest[i]))
        }
        return sb.toString()
    }

    fun buildKey(
        listId: Long,
        channelName: String,
        streamUrl: String,
    ): String {
        val safeName = normalizeNameForKey(channelName).ifEmpty { "canal" }
        val urlHash = hashStreamUrl(streamUrl)
        return "$PREFIX$listId:$safeName:$urlHash"
    }

    fun buildKey(channel: Channel): String = buildKey(
        listId = channel.listId,
        channelName = channel.name,
        streamUrl = channel.streamUrl,
    )

    fun parseKey(raw: String?): ParsedChannelFavoriteKey? {
        val trimmed = raw?.trim() ?: return null
        if (!trimmed.startsWith(PREFIX, ignoreCase = true)) return null
        val remainder = trimmed.substring(PREFIX.length)
        val firstSep = remainder.indexOf(':')
        val lastSep = remainder.lastIndexOf(':')
        if (firstSep <= 0 || lastSep <= firstSep + 1 || lastSep >= remainder.lastIndex) {
            return null
        }
        val listId = remainder.substring(0, firstSep).toLongOrNull() ?: return null
        val normalizedName = remainder.substring(firstSep + 1, lastSep)
        val urlHash = remainder.substring(lastSep + 1)
        if (normalizedName.isBlank() || urlHash.isBlank()) return null
        return ParsedChannelFavoriteKey(
            listId = listId,
            normalizedName = normalizedName,
            streamUrlHash = urlHash,
        )
    }

    fun matchesChannel(favoriteKey: String, channel: Channel): Boolean {
        return buildKey(channel) == favoriteKey
    }

    fun toFavorite(
        channel: Channel,
        userId: String = DEFAULT_USER_ID,
    ): Favorite = Favorite(
        title = channel.name,
        streamUrl = buildKey(channel),
        mediaType = MediaType.LIVE_TV,
        userId = userId,
        posterUrl = channel.logoUrl,
        iptvListId = channel.listId,
        channelNormalizedName = normalizeLookupName(channel.name),
    )
}
