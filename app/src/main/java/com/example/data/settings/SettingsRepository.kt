package com.example.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private const val SETTINGS_DATASTORE_NAME = "cinetv_settings"

private val Context.cineTvSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = SETTINGS_DATASTORE_NAME,
)

class SettingsRepository(
    private val dataStore: DataStore<Preferences>,
) {
    val settingsFlow: Flow<AppSettings> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs -> prefs.toAppSettings() }
        .distinctUntilChanged()

    val resumePlaybackFlow: Flow<Boolean> = settingsFlow
        .map { it.resumePlayback }
        .distinctUntilChanged()

    val effectiveBufferSizeFlow: Flow<BufferSize> = settingsFlow
        .map { it.effectiveBufferSize }
        .distinctUntilChanged()

    suspend fun getCurrentSettings(): AppSettings = settingsFlow.first()

    // TODO: Conectar preferredQuality a la selección de resolución de video en pasos futuros.
    suspend fun setPreferredQuality(quality: PreferredQuality) {
        dataStore.edit { prefs ->
            prefs[Keys.PREFERRED_QUALITY] = quality.storageValue
        }
    }

    // TODO: Conectar autoPlayNextEpisode al flujo de reproducción continua de Series en pasos futuros.
    suspend fun setAutoPlayNextEpisode(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.AUTO_PLAY_NEXT_EPISODE] = enabled
        }
    }

    suspend fun setResumePlayback(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.RESUME_PLAYBACK] = enabled
        }
    }

    suspend fun setSubtitleLanguage(language: MediaLanguage) {
        dataStore.edit { prefs ->
            prefs[Keys.SUBTITLE_LANGUAGE] = language.storageValue
        }
    }

    suspend fun setAudioLanguage(language: MediaLanguage) {
        dataStore.edit { prefs ->
            prefs[Keys.AUDIO_LANGUAGE] = language.storageValue
        }
    }

    suspend fun setSubtitleSize(size: SubtitleSize) {
        dataStore.edit { prefs ->
            prefs[Keys.SUBTITLE_SIZE] = size.storageValue
        }
    }

    suspend fun setAutoEnableSubtitles(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.AUTO_ENABLE_SUBTITLES] = enabled
        }
    }

    suspend fun setBufferSize(size: BufferSize) {
        dataStore.edit { prefs ->
            prefs[Keys.BUFFER_SIZE] = size.storageValue
        }
    }

    suspend fun setLowMemoryMode(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.LOW_MEMORY_MODE] = enabled
        }
    }

    suspend fun setTorrentMaxCacheSize(size: TorrentMaxCacheSize) {
        dataStore.edit { prefs ->
            prefs[Keys.TORRENT_MAX_CACHE_SIZE] = size.storageValue
        }
    }

    suspend fun setTorrentDownloadLimit(limit: TorrentDownloadLimit) {
        dataStore.edit { prefs ->
            prefs[Keys.TORRENT_DOWNLOAD_LIMIT] = limit.storageValue
        }
    }

    suspend fun setTorrentUploadLimit(limit: TorrentUploadLimit) {
        dataStore.edit { prefs ->
            prefs[Keys.TORRENT_UPLOAD_LIMIT] = limit.storageValue
        }
    }

    suspend fun setTorrentWifiOnly(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.TORRENT_WIFI_ONLY] = enabled
        }
    }

    suspend fun setTorrentDeleteOnExit(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.TORRENT_DELETE_ON_EXIT] = enabled
        }
    }

    suspend fun setExcludedStreamAddonIds(excludedIds: Set<Long>) {
        dataStore.edit { prefs ->
            if (excludedIds.isEmpty()) {
                prefs.remove(Keys.EXCLUDED_STREAM_ADDON_IDS)
            } else {
                prefs[Keys.EXCLUDED_STREAM_ADDON_IDS] = excludedIds.map { it.toString() }.toSet()
            }
        }
    }

    suspend fun getRuntimeVideoFailureKeys(): Set<String> =
        dataStore.data
            .catch { exception ->
                if (exception is IOException) {
                    emit(emptyPreferences())
                } else {
                    throw exception
                }
            }
            .map { prefs -> prefs[Keys.RUNTIME_VIDEO_FAILURES].orEmpty() }
            .first()

    suspend fun setRuntimeVideoFailureKeys(keys: Set<String>) {
        dataStore.edit { prefs ->
            if (keys.isEmpty()) {
                prefs.remove(Keys.RUNTIME_VIDEO_FAILURES)
            } else {
                prefs[Keys.RUNTIME_VIDEO_FAILURES] = keys
            }
        }
    }

    suspend fun setDefaultIptvListId(listId: Long?) {
        dataStore.edit { prefs ->
            if (listId == null) {
                prefs.remove(Keys.DEFAULT_IPTV_LIST_ID)
            } else {
                prefs[Keys.DEFAULT_IPTV_LIST_ID] = listId
            }
        }
    }

    suspend fun setIptvAutoUpdateInterval(interval: IptvAutoUpdateInterval) {
        dataStore.edit { prefs ->
            prefs[Keys.IPTV_AUTO_UPDATE_INTERVAL] = interval.storageValue
        }
    }

    suspend fun setEpgUrl(url: String) {
        val trimmed = url.trim()
        dataStore.edit { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(Keys.EPG_URL)
            } else {
                prefs[Keys.EPG_URL] = trimmed
            }
        }
    }

    suspend fun setListLastUpdated(listId: Long, timestampMs: Long) {
        dataStore.edit { prefs ->
            prefs[Keys.lastUpdatedKey(listId)] = timestampMs
        }
    }

    suspend fun setCategoryHidden(
        listId: Long,
        categoryName: String,
        hidden: Boolean,
    ) {
        val key = Keys.hiddenCategoriesKey(listId)
        dataStore.edit { prefs ->
            val current = prefs[key].orEmpty().toMutableSet()
            if (hidden) {
                current.add(categoryName)
            } else {
                current.remove(categoryName)
            }
            if (current.isEmpty()) {
                prefs.remove(key)
            } else {
                prefs[key] = current
            }
        }
    }

    suspend fun showAllCategories(listId: Long) {
        dataStore.edit { prefs ->
            prefs.remove(Keys.hiddenCategoriesKey(listId))
        }
    }

    suspend fun cleanupDeletedList(listId: Long) {
        dataStore.edit { prefs ->
            if (prefs[Keys.DEFAULT_IPTV_LIST_ID] == listId) {
                prefs.remove(Keys.DEFAULT_IPTV_LIST_ID)
            }
            prefs.remove(Keys.lastUpdatedKey(listId))
            prefs.remove(Keys.hiddenCategoriesKey(listId))
        }
    }

    suspend fun pruneOrphanedLists(existingListIds: Set<Long>) {
        dataStore.edit { prefs ->
            val currentDefault = prefs[Keys.DEFAULT_IPTV_LIST_ID]
            if (currentDefault != null && currentDefault !in existingListIds) {
                prefs.remove(Keys.DEFAULT_IPTV_LIST_ID)
            }
            val keysToRemove = mutableListOf<Preferences.Key<*>>()
            for (key in prefs.asMap().keys) {
                val lastUpdatedId = key.name
                    .takeIf { it.startsWith(Keys.LAST_UPDATED_PREFIX) }
                    ?.removePrefix(Keys.LAST_UPDATED_PREFIX)
                    ?.toLongOrNull()
                if (lastUpdatedId != null && lastUpdatedId !in existingListIds) {
                    keysToRemove.add(key)
                    continue
                }
                val hiddenId = key.name
                    .takeIf { it.startsWith(Keys.HIDDEN_CATEGORIES_PREFIX) }
                    ?.removePrefix(Keys.HIDDEN_CATEGORIES_PREFIX)
                    ?.toLongOrNull()
                if (hiddenId != null && hiddenId !in existingListIds) {
                    keysToRemove.add(key)
                }
            }
            for (key in keysToRemove) {
                prefs.remove(key)
            }
        }
    }

    private fun Preferences.toAppSettings(): AppSettings {
        val lastUpdatedMap = mutableMapOf<Long, Long>()
        val hiddenMap = mutableMapOf<Long, Set<String>>()

        for ((key, value) in asMap()) {
            val keyName = key.name
            when {
                keyName.startsWith(Keys.LAST_UPDATED_PREFIX) -> {
                    val listId = keyName.removePrefix(Keys.LAST_UPDATED_PREFIX).toLongOrNull()
                    val timestamp = value as? Long
                    if (listId != null && timestamp != null && timestamp > 0L) {
                        lastUpdatedMap[listId] = timestamp
                    }
                }

                keyName.startsWith(Keys.HIDDEN_CATEGORIES_PREFIX) -> {
                    val listId = keyName.removePrefix(Keys.HIDDEN_CATEGORIES_PREFIX).toLongOrNull()
                    val rawSet = value as? Set<*>
                    if (listId != null && rawSet != null) {
                        val categories = rawSet.filterIsInstance<String>().toSet()
                        if (categories.isNotEmpty()) {
                            hiddenMap[listId] = categories
                        }
                    }
                }
            }
        }

        return AppSettings(
            preferredQuality = PreferredQuality.fromStorage(this[Keys.PREFERRED_QUALITY]),
            autoPlayNextEpisode = this[Keys.AUTO_PLAY_NEXT_EPISODE] ?: true,
            resumePlayback = this[Keys.RESUME_PLAYBACK] ?: true,
            subtitleLanguage = MediaLanguage.fromStorage(this[Keys.SUBTITLE_LANGUAGE]),
            audioLanguage = MediaLanguage.fromStorage(this[Keys.AUDIO_LANGUAGE]),
            subtitleSize = SubtitleSize.fromStorage(this[Keys.SUBTITLE_SIZE]),
            autoEnableSubtitles = this[Keys.AUTO_ENABLE_SUBTITLES] ?: false,
            bufferSize = BufferSize.fromStorage(this[Keys.BUFFER_SIZE]),
            lowMemoryMode = this[Keys.LOW_MEMORY_MODE] ?: false,
            defaultIptvListId = this[Keys.DEFAULT_IPTV_LIST_ID],
            iptvAutoUpdateInterval = IptvAutoUpdateInterval.fromStorage(
                this[Keys.IPTV_AUTO_UPDATE_INTERVAL],
            ),
            epgUrl = this[Keys.EPG_URL].orEmpty(),
            listLastUpdatedMs = lastUpdatedMap.toMap(),
            hiddenCategoriesByList = hiddenMap.toMap(),
            torrentMaxCacheSize = TorrentMaxCacheSize.fromStorage(this[Keys.TORRENT_MAX_CACHE_SIZE]),
            torrentDownloadLimit = TorrentDownloadLimit.fromStorage(this[Keys.TORRENT_DOWNLOAD_LIMIT]),
            torrentUploadLimit = TorrentUploadLimit.fromStorage(this[Keys.TORRENT_UPLOAD_LIMIT]),
            torrentWifiOnly = this[Keys.TORRENT_WIFI_ONLY] ?: true,
            torrentDeleteOnExit = this[Keys.TORRENT_DELETE_ON_EXIT] ?: true,
            excludedStreamAddonIds = this[Keys.EXCLUDED_STREAM_ADDON_IDS]
                .orEmpty()
                .mapNotNull { it.toLongOrNull() }
                .toSet(),
        )
    }

    private object Keys {
        val PREFERRED_QUALITY = stringPreferencesKey("preferred_quality")
        val AUTO_PLAY_NEXT_EPISODE = booleanPreferencesKey("auto_play_next_episode")
        val RESUME_PLAYBACK = booleanPreferencesKey("resume_playback")
        val SUBTITLE_LANGUAGE = stringPreferencesKey("subtitle_language")
        val AUDIO_LANGUAGE = stringPreferencesKey("audio_language")
        val SUBTITLE_SIZE = stringPreferencesKey("subtitle_size")
        val AUTO_ENABLE_SUBTITLES = booleanPreferencesKey("auto_enable_subtitles")
        val BUFFER_SIZE = stringPreferencesKey("buffer_size")
        val LOW_MEMORY_MODE = booleanPreferencesKey("low_memory_mode")
        val DEFAULT_IPTV_LIST_ID = longPreferencesKey("default_iptv_list_id")
        val IPTV_AUTO_UPDATE_INTERVAL = stringPreferencesKey("iptv_auto_update_interval")
        val EPG_URL = stringPreferencesKey("epg_url")
        val TORRENT_MAX_CACHE_SIZE = stringPreferencesKey("torrent_max_cache_size")
        val TORRENT_DOWNLOAD_LIMIT = stringPreferencesKey("torrent_download_limit")
        val TORRENT_UPLOAD_LIMIT = stringPreferencesKey("torrent_upload_limit")
        val TORRENT_WIFI_ONLY = booleanPreferencesKey("torrent_wifi_only")
        val TORRENT_DELETE_ON_EXIT = booleanPreferencesKey("torrent_delete_on_exit")
        val EXCLUDED_STREAM_ADDON_IDS = stringSetPreferencesKey("excluded_stream_addon_ids")
        val RUNTIME_VIDEO_FAILURES = stringSetPreferencesKey("runtime_video_failures")

        const val LAST_UPDATED_PREFIX = "iptv_last_updated_"
        const val HIDDEN_CATEGORIES_PREFIX = "iptv_hidden_categories_"

        fun lastUpdatedKey(listId: Long) = longPreferencesKey("$LAST_UPDATED_PREFIX$listId")
        fun hiddenCategoriesKey(listId: Long) =
            stringSetPreferencesKey("$HIDDEN_CATEGORIES_PREFIX$listId")
    }

    companion object {
        fun create(context: Context): SettingsRepository =
            SettingsRepository(context.applicationContext.cineTvSettingsDataStore)
    }
}
