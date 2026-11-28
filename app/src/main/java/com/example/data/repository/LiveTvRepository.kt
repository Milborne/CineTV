package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.iptv.InvalidM3uFileException
import com.example.data.iptv.M3uDownloader
import com.example.data.iptv.M3uLineParser
import com.example.data.iptv.M3uParser
import com.example.data.local.AppDatabase
import com.example.data.local.dao.ChannelDao
import com.example.data.local.dao.IptvListDao
import com.example.data.local.entity.Channel
import com.example.data.local.entity.ChannelCategory
import com.example.data.local.entity.IptvList
import com.example.data.settings.LiveTvSettingsPolicy
import com.example.data.settings.SettingsRepository
import java.io.BufferedReader
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

sealed interface M3uRefreshResult {
    data class Success(val loadedChannels: Int) : M3uRefreshResult
    data class Error(val message: String) : M3uRefreshResult
}

data class LiveChannelContext(
    val channel: Channel,
    val numberInCategory: Int,
    val totalInCategory: Int,
)

/**
 * Repositorio para TV en Vivo:
 * - Consulta categorías y canales siempre filtrados por categoría (nunca carga toda la lista en UI).
 * - Refresca listas M3U en streaming en lotes de 500 canales dentro de una transacción atómica,
 *   garantizando que un fallo o cancelación jamás deje la lista vacía.
 * - Registra la marca de última actualización en DataStore al completar un refresco exitoso y
 *   respeta categorías ocultas durante el zapping.
 */
class LiveTvRepository(
    private val database: AppDatabase,
    private val iptvListDao: IptvListDao = database.iptvListDao(),
    private val channelDao: ChannelDao = database.channelDao(),
    private val settingsRepository: SettingsRepository? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val streamOpener: suspend (url: String, block: suspend (BufferedReader) -> Int) -> Int = { url, block ->
        M3uDownloader.openStreamReader(url, ioDispatcher, block)
    },
) {

    private val inFlightRefreshes: MutableSet<Long> =
        Collections.synchronizedSet(mutableSetOf())

    fun observeIptvLists(): Flow<List<IptvList>> = iptvListDao.observeAll()

    fun observeCategories(listId: Long): Flow<List<ChannelCategory>> =
        channelDao.observeCategories(listId)

    fun observeChannelsByCategory(
        listId: Long,
        groupTitle: String,
    ): Flow<List<Channel>> = channelDao.observeChannelsByCategory(listId, groupTitle)

    fun observeChannelCount(listId: Long): Flow<Int> = channelDao.observeChannelCount(listId)

    suspend fun getChannelContext(channelId: Long): LiveChannelContext? = withContext(ioDispatcher) {
        val channel = channelDao.getChannelById(channelId) ?: return@withContext null
        buildChannelContext(channel)
    }

    /**
     * Obtiene el canal siguiente o anterior dentro de la misma categoría por `position`,
     * haciendo wrap-around al llegar al inicio o final de la categoría y excluyendo categorías ocultas.
     */
    suspend fun getAdjacentChannel(
        currentChannel: Channel,
        next: Boolean,
        hiddenCategories: Set<String> = emptySet(),
    ): LiveChannelContext? = withContext(ioDispatcher) {
        val targetGroupTitle = if (currentChannel.groupTitle in hiddenCategories) {
            val allCategories = channelDao.observeCategories(currentChannel.listId).first()
            val visible = LiveTvSettingsPolicy.filterVisibleCategories(allCategories, hiddenCategories)
            val fallbackCategory = visible.firstOrNull() ?: return@withContext null
            val fallbackChannel = if (next) {
                channelDao.getFirstChannelInCategory(
                    listId = currentChannel.listId,
                    groupTitle = fallbackCategory.groupTitle,
                )
            } else {
                channelDao.getLastChannelInCategory(
                    listId = currentChannel.listId,
                    groupTitle = fallbackCategory.groupTitle,
                )
            } ?: return@withContext null
            return@withContext buildChannelContext(fallbackChannel)
        } else {
            currentChannel.groupTitle
        }

        val target = if (next) {
            channelDao.getNextChannelInCategory(
                listId = currentChannel.listId,
                groupTitle = targetGroupTitle,
                currentPosition = currentChannel.position,
            ) ?: channelDao.getFirstChannelInCategory(
                listId = currentChannel.listId,
                groupTitle = targetGroupTitle,
            )
        } else {
            channelDao.getPreviousChannelInCategory(
                listId = currentChannel.listId,
                groupTitle = targetGroupTitle,
                currentPosition = currentChannel.position,
            ) ?: channelDao.getLastChannelInCategory(
                listId = currentChannel.listId,
                groupTitle = targetGroupTitle,
            )
        } ?: return@withContext null

        buildChannelContext(target)
    }

    private suspend fun buildChannelContext(channel: Channel): LiveChannelContext {
        val total = channelDao.getCategoryChannelCount(
            listId = channel.listId,
            groupTitle = channel.groupTitle,
        ).coerceAtLeast(1)
        val number = channelDao.getCategoryNumberForPosition(
            listId = channel.listId,
            groupTitle = channel.groupTitle,
            position = channel.position,
        ).coerceIn(1, total)
        return LiveChannelContext(
            channel = channel,
            numberInCategory = number,
            totalInCategory = total,
        )
    }

    suspend fun refreshList(
        iptvList: IptvList,
        batchSize: Int = M3uParser.DEFAULT_BATCH_SIZE,
        onProgress: (loadedSoFar: Int) -> Unit = {},
    ): M3uRefreshResult = withContext(ioDispatcher) {
        if (!inFlightRefreshes.add(iptvList.id)) {
            return@withContext M3uRefreshResult.Error("La lista ya se está actualizando.")
        }
        try {
            val totalInserted = streamOpener(iptvList.url) { reader ->
                replaceChannelsFromReaderAtomically(
                    reader = reader,
                    listId = iptvList.id,
                    batchSize = batchSize,
                    onProgress = onProgress,
                )
            }
            settingsRepository?.setListLastUpdated(iptvList.id, clock())
            M3uRefreshResult.Success(loadedChannels = totalInserted)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            M3uRefreshResult.Error(M3uDownloader.mapErrorToSpanish(error))
        } finally {
            inFlightRefreshes.remove(iptvList.id)
        }
    }

    /**
     * Evalúa si la lista indicada venció según el intervalo configurado en DataStore y,
     * si corresponde y no hay reproducción activa, ejecuta un refresco atómico en segundo plano.
     * Devuelve `null` si no correspondía actualizar o ya había una actualización en curso.
     */
    suspend fun autoRefreshListIfDue(
        iptvList: IptvList,
        isVideoPlaying: Boolean,
        onProgress: (loadedSoFar: Int) -> Unit = {},
    ): M3uRefreshResult? = withContext(ioDispatcher) {
        val repo = settingsRepository ?: return@withContext null
        val settings = runCatching { repo.getCurrentSettings() }.getOrNull() ?: return@withContext null
        val shouldUpdate = LiveTvSettingsPolicy.shouldAutoUpdateList(
            interval = settings.iptvAutoUpdateInterval,
            lastUpdatedMs = settings.lastUpdatedFor(iptvList.id),
            nowMs = clock(),
            isVideoPlaying = isVideoPlaying,
        )
        if (!shouldUpdate || iptvList.id in inFlightRefreshes) {
            return@withContext null
        }
        refreshList(iptvList = iptvList, onProgress = onProgress)
    }

    suspend fun autoRefreshDefaultListIfDue(
        isVideoPlaying: Boolean,
    ): M3uRefreshResult? = withContext(ioDispatcher) {
        if (isVideoPlaying) return@withContext null
        val repo = settingsRepository ?: return@withContext null
        val lists = runCatching { iptvListDao.observeAll().first() }.getOrNull().orEmpty()
        if (lists.isEmpty()) return@withContext null
        val settings = runCatching { repo.getCurrentSettings() }.getOrNull() ?: return@withContext null
        val target = LiveTvSettingsPolicy.resolveDefaultIptvList(
            lists = lists,
            defaultListId = settings.defaultIptvListId,
        ) ?: return@withContext null
        autoRefreshListIfDue(iptvList = target, isVideoPlaying = isVideoPlaying)
    }

    internal suspend fun replaceChannelsFromReaderAtomically(
        reader: BufferedReader,
        listId: Long,
        batchSize: Int = M3uParser.DEFAULT_BATCH_SIZE,
        onProgress: (loadedSoFar: Int) -> Unit = {},
    ): Int {
        val lineParser = M3uLineParser(listId = listId)
        var firstChannel: Channel? = null
        var lineCounter = 0

        // Leer hasta confirmar al menos un canal válido ANTES de abrir la transacción en Room.
        while (firstChannel == null) {
            if ((lineCounter and 127) == 0) {
                currentCoroutineContext().ensureActive()
            }
            val line = reader.readLine() ?: break
            lineCounter += 1
            firstChannel = lineParser.feedLine(line)
        }

        val confirmedFirst = firstChannel ?: throw InvalidM3uFileException()

        var totalInserted = 0
        database.withTransaction {
            channelDao.deleteByListId(listId)

            val batch = ArrayList<Channel>(batchSize)
            batch.add(confirmedFirst)
            totalInserted = 1
            onProgress(totalInserted)

            while (true) {
                if ((lineCounter and 127) == 0) {
                    currentCoroutineContext().ensureActive()
                }
                val line = reader.readLine() ?: break
                lineCounter += 1

                val nextChannel = lineParser.feedLine(line) ?: continue
                batch.add(nextChannel)
                totalInserted += 1

                if (batch.size >= batchSize) {
                    currentCoroutineContext().ensureActive()
                    channelDao.insertBatch(batch)
                    batch.clear()
                    onProgress(totalInserted)
                } else if (totalInserted % PROGRESS_REPORT_STEP == 0) {
                    onProgress(totalInserted)
                }
            }

            if (batch.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                channelDao.insertBatch(batch)
                batch.clear()
                onProgress(totalInserted)
            }
        }

        return totalInserted
    }

    companion object {
        private const val PROGRESS_REPORT_STEP = 100
    }
}
