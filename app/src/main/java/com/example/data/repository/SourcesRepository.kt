package com.example.data.repository

import android.database.sqlite.SQLiteConstraintException
import com.example.data.addons.AddonUrlResult
import com.example.data.addons.ManifestFetchResult
import com.example.data.addons.StremioAddonValidator
import com.example.data.local.dao.AddonDao
import com.example.data.local.dao.IptvListDao
import com.example.data.local.entity.Addon
import com.example.data.local.entity.IptvList
import com.example.data.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow

sealed interface AddAddonOutcome {
    data class Added(val addon: Addon) : AddAddonOutcome
    data class Error(val message: String) : AddAddonOutcome
}

sealed interface SaveIptvOutcome {
    data class Saved(val iptvList: IptvList, val wasEdit: Boolean) : SaveIptvOutcome
    data class Error(val message: String) : SaveIptvOutcome
}

/**
 * Repositorio para gestionar fuentes externas (Addons de Stremio y Listas IPTV M3U).
 *
 * NOTA Addons: Aquí solo se guarda la definición del addon y su `baseUrl`. En futuros pasos
 * las solicitudes de streams usarán IDs de IMDb (p. ej. `baseUrl/stream/movie/tt1234567.json`).
 *
 * NOTA IPTV: En este paso solo se guarda el nombre y URL de la lista M3U sin descargarla ni
 * parsearla (eso corresponde al Paso 6).
 */
class SourcesRepository(
    private val addonDao: AddonDao,
    private val iptvListDao: IptvListDao,
    private val settingsRepository: SettingsRepository? = null,
    private val manifestFetcher: suspend (String) -> ManifestFetchResult = { url ->
        StremioAddonValidator.fetchAndValidateManifest(url)
    },
) {

    fun observeAddons(): Flow<List<Addon>> = addonDao.observeAll()

    fun observeAddonCount(): Flow<Int> = addonDao.observeCount()

    fun observeIptvLists(): Flow<List<IptvList>> = iptvListDao.observeAll()

    fun observeIptvListCount(): Flow<Int> = iptvListDao.observeCount()

    suspend fun addAddonFromUrl(rawUrl: String): AddAddonOutcome {
        val normalized = when (val urlResult = StremioAddonValidator.normalizeAddonUrl(rawUrl)) {
            is AddonUrlResult.Valid -> urlResult.normalized
            is AddonUrlResult.Invalid -> return AddAddonOutcome.Error(urlResult.errorMessage)
        }

        if (addonDao.findByUrl(normalized.manifestUrl) != null) {
            return AddAddonOutcome.Error("Este addon ya está agregado.")
        }

        val manifest = when (val fetchResult = manifestFetcher(normalized.manifestUrl)) {
            is ManifestFetchResult.Success -> fetchResult.manifest
            is ManifestFetchResult.Error -> return AddAddonOutcome.Error(fetchResult.errorMessage)
        }

        val newAddon = Addon(
            url = normalized.manifestUrl,
            baseUrl = normalized.baseUrl,
            name = manifest.name,
            version = manifest.version,
            enabled = true,
        )

        return try {
            val insertedId = addonDao.insert(newAddon)
            AddAddonOutcome.Added(newAddon.copy(id = insertedId))
        } catch (_: SQLiteConstraintException) {
            AddAddonOutcome.Error("Este addon ya está agregado.")
        }
    }

    suspend fun setAddonEnabled(addonId: Long, enabled: Boolean) {
        addonDao.setEnabled(id = addonId, enabled = enabled)
    }

    suspend fun deleteAddon(addon: Addon) {
        addonDao.delete(addon)
    }

    suspend fun saveIptvList(
        nameInput: String,
        urlInput: String,
        editingId: Long? = null,
    ): SaveIptvOutcome {
        val trimmedName = nameInput.trim()
        if (trimmedName.isEmpty()) {
            return SaveIptvOutcome.Error("Ingresa un nombre para la lista IPTV.")
        }

        val trimmedUrl = urlInput.trim()
        if (!StremioAddonValidator.isValidHttpUrl(trimmedUrl)) {
            return SaveIptvOutcome.Error(
                "Ingresa una URL válida que comience con http:// o https://.",
            )
        }

        val normalizedUrl = StremioAddonValidator.normalizeHttpUrl(trimmedUrl)
        return if (editingId == null) {
            val item = IptvList(name = trimmedName, url = normalizedUrl)
            val id = iptvListDao.insert(item)
            SaveIptvOutcome.Saved(iptvList = item.copy(id = id), wasEdit = false)
        } else {
            val updated = IptvList(id = editingId, name = trimmedName, url = normalizedUrl)
            iptvListDao.update(updated)
            SaveIptvOutcome.Saved(iptvList = updated, wasEdit = true)
        }
    }

    suspend fun deleteIptvList(iptvList: IptvList) {
        iptvListDao.delete(iptvList)
        settingsRepository?.cleanupDeletedList(iptvList.id)
    }
}
