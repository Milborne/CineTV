package com.example.data.torrent

/**
 * Instantánea inmutable en Kotlin de los metadatos de un torrent, copiada de forma síncrona
 * desde `TorrentInfo` para no retener nunca punteros SWIG prestados (`torrent_file_ptr()`).
 */
data class TorrentMetadataSnapshot(
    val name: String?,
    val infoHashHex: String,
    val numFiles: Int,
    val numPieces: Int,
    val pieceLengthBytes: Int,
    val files: List<TorrentVideoFile>,
) {
    val isValid: Boolean
        get() = numFiles > 0 && numPieces > 0 && pieceLengthBytes > 0 && files.size == numFiles
}

enum class TorrentInfoHashKind {
    SHA1_V1,
    SHA256_V2,
}

/**
 * Clave inmutable validada para localizar un `TorrentHandle` con propiedad nativa (`swigCMemOwn = true`)
 * mediante `SessionManager.find(Sha1Hash)` o `session.find_torrent(sha256_hash)`.
 */
data class TorrentLookupKey(
    val hex: String,
    val kind: TorrentInfoHashKind,
) {
    companion object {
        private val SHA1_HEX_REGEX = Regex("^[0-9a-f]{40}$")
        private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
        private val ZERO_SHA1 = "0".repeat(40)
        private val ZERO_SHA256 = "0".repeat(64)

        fun fromHex(rawHex: String?): TorrentLookupKey? {
            val normalized = rawHex?.trim()?.lowercase().orEmpty()
            return when {
                normalized.length == 40 &&
                    normalized != ZERO_SHA1 &&
                    SHA1_HEX_REGEX.matches(normalized) ->
                    TorrentLookupKey(hex = normalized, kind = TorrentInfoHashKind.SHA1_V1)

                normalized.length == 64 &&
                    normalized != ZERO_SHA256 &&
                    SHA256_HEX_REGEX.matches(normalized) ->
                    TorrentLookupKey(hex = normalized, kind = TorrentInfoHashKind.SHA256_V2)

                else -> null
            }
        }
    }
}

/**
 * Valores puros JVM extraídos de forma síncrona dentro de `AlertListener.alert(AddTorrentAlert)`
 * antes de que `libtorrent` libere el búfer de alertas en el siguiente `pop_alerts()`.
 */
data class AddTorrentAlertEvent(
    val infoHashHex: String?,
    val hasError: Boolean,
    val errorCodeValue: Int,
    val errorMessage: String,
) {
    fun isDuplicateTorrentError(): Boolean {
        if (!hasError) return false
        val lower = errorMessage.lowercase()
        return lower.contains("duplicate") ||
            lower.contains("already in session") ||
            lower.contains("already exists")
    }

    fun classifyErrorType(): TorrentErrorType {
        val lower = errorMessage.lowercase()
        return when {
            lower.contains("no space") || lower.contains("enospc") ->
                TorrentErrorType.INSUFFICIENT_STORAGE
            lower.contains("invalid") || lower.contains("magnet") || lower.contains("metadata") ->
                TorrentErrorType.INVALID_SOURCE
            else -> TorrentErrorType.UNKNOWN
        }
    }
}
