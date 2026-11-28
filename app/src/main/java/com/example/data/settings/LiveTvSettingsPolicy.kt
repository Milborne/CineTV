package com.example.data.settings

import com.example.data.addons.StremioAddonValidator
import com.example.data.local.entity.ChannelCategory
import com.example.data.local.entity.IptvList
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface EpgUrlValidationResult {
    data class Valid(val normalizedUrl: String) : EpgUrlValidationResult
    data class Invalid(val errorMessage: String) : EpgUrlValidationResult
}

/**
 * Funciones puras y deterministas para las reglas de negocio de "TV en Vivo" en Configuración:
 * - Resolución de lista por defecto con fallback a la primera lista guardada.
 * - Filtrado de categorías ocultas.
 * - Cálculo de intervalo de actualización automática con reloj inyectable.
 * - Validación de URL XMLTV (solo http:// o https://, sin descargar ni parsear en este paso).
 */
object LiveTvSettingsPolicy {

    fun resolveDefaultIptvList(
        lists: List<IptvList>,
        defaultListId: Long?,
    ): IptvList? {
        if (lists.isEmpty()) return null
        if (defaultListId != null) {
            lists.firstOrNull { it.id == defaultListId }?.let { return it }
        }
        return lists.first()
    }

    fun filterVisibleCategories(
        categories: List<ChannelCategory>,
        hiddenCategories: Set<String>,
    ): List<ChannelCategory> {
        if (hiddenCategories.isEmpty()) return categories
        return categories.filterNot { it.groupTitle in hiddenCategories }
    }

    /**
     * Determina si la lista activa debe actualizarse automáticamente.
     * - Nunca actualiza mientras haya un video reproduciéndose (respeta modo ahorro de memoria y Fluidez).
     * - Nunca actualiza si el intervalo está en [IptvAutoUpdateInterval.DISABLED].
     * - Si nunca se actualizó ([lastUpdatedMs] == null o <= 0), solicita actualización.
     * - Si el tiempo transcurrido desde [lastUpdatedMs] alcanza o supera el intervalo, actualiza.
     */
    fun shouldAutoUpdateList(
        interval: IptvAutoUpdateInterval,
        lastUpdatedMs: Long?,
        nowMs: Long,
        isVideoPlaying: Boolean,
    ): Boolean {
        if (isVideoPlaying) return false
        val intervalMs = interval.intervalMs ?: return false
        if (lastUpdatedMs == null || lastUpdatedMs <= 0L) return true
        val elapsedMs = nowMs - lastUpdatedMs
        return elapsedMs >= intervalMs
    }

    fun validateEpgUrl(rawInput: String): EpgUrlValidationResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return EpgUrlValidationResult.Valid("")
        }
        if (!StremioAddonValidator.isValidHttpUrl(trimmed)) {
            return EpgUrlValidationResult.Invalid(
                "Ingresa una URL válida que comience con http:// o https://.",
            )
        }
        return EpgUrlValidationResult.Valid(StremioAddonValidator.normalizeHttpUrl(trimmed))
    }

    fun formatLastUpdatedDate(
        timestampMs: Long?,
        locale: Locale = Locale.forLanguageTag("es"),
    ): String? {
        if (timestampMs == null || timestampMs <= 0L) return null
        val formatter = SimpleDateFormat("d MMM, HH:mm", locale)
        return formatter.format(Date(timestampMs))
    }
}
