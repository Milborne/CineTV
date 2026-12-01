package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.DEFAULT_USER_ID
import com.example.data.local.entity.PlaybackProgress
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaybackProgressDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgress(progress: PlaybackProgress)

    @Query("SELECT * FROM playback_progress WHERE streamUrl = :streamUrl LIMIT 1")
    suspend fun getProgressByStreamUrl(streamUrl: String): PlaybackProgress?

    @Query("SELECT * FROM playback_progress WHERE userId = :userId ORDER BY lastUpdated DESC")
    fun observeProgressByUser(userId: String = DEFAULT_USER_ID): Flow<List<PlaybackProgress>>

    @Query("DELETE FROM playback_progress WHERE streamUrl = :streamUrl")
    suspend fun deleteProgressByStreamUrl(streamUrl: String)

    @Query(
        """
        DELETE FROM playback_progress
        WHERE userId = :userId
          AND (
            seriesId = :seriesId
            OR streamUrl LIKE :seriesKeyPrefix || '%'
          )
        """,
    )
    suspend fun deleteProgressForSeries(
        seriesId: String,
        seriesKeyPrefix: String,
        userId: String = DEFAULT_USER_ID,
    )

    @Query(
        """
        UPDATE playback_progress
        SET positionMs = :watchedPositionMs,
            durationMs = :watchedDurationMs,
            lastUpdated = :lastUpdated
        WHERE streamUrl = :streamUrl AND userId = :userId
        """,
    )
    suspend fun markAsWatched(
        streamUrl: String,
        watchedPositionMs: Long,
        watchedDurationMs: Long,
        lastUpdated: Long,
        userId: String = DEFAULT_USER_ID,
    )

    @Query(
        """
        UPDATE playback_progress
        SET title = COALESCE(:title, title),
            posterUrl = COALESCE(:posterUrl, posterUrl),
            mediaType = COALESCE(:mediaType, mediaType),
            seriesId = COALESCE(:seriesId, seriesId),
            season = COALESCE(:season, season),
            episode = COALESCE(:episode, episode),
            episodeTitle = COALESCE(:episodeTitle, episodeTitle)
        WHERE streamUrl = :streamUrl
        """,
    )
    suspend fun updateMetadata(
        streamUrl: String,
        title: String?,
        posterUrl: String?,
        mediaType: String?,
        seriesId: String?,
        season: Int?,
        episode: Int?,
        episodeTitle: String?,
    )

    /**
     * Consulta "Continuar viendo" compatible con SQLite 3.9+ (minSdk 24, sin funciones de ventana):
     * - Excluye canales en vivo.
     * - Umbral inferior: >= 2 min o >= 3% (con piso mínimo de 5 s).
     * - Umbral superior: < 95% de la duración.
     * - Para series conserva únicamente el episodio más reciente por serie.
     * - Ordenado por más reciente primero con LIMIT (máximo 30).
     */
    @Query(
        """
        SELECT p.*
        FROM playback_progress p
        WHERE p.userId = :userId
          AND (p.mediaType IS NULL OR p.mediaType != 'LIVE_TV')
          AND p.streamUrl NOT LIKE 'channel:%'
          AND p.positionMs >= :minAbsoluteFloorMs
          AND (
            p.positionMs >= :minPositionMs
            OR (p.durationMs > 0 AND p.positionMs * 100 >= p.durationMs * :minPercent)
          )
          AND (
            p.durationMs <= 0
            OR p.positionMs * 100 < p.durationMs * :maxPercent
          )
          AND NOT EXISTS (
            SELECT 1
            FROM playback_progress p2
            WHERE p2.userId = p.userId
              AND (p2.mediaType IS NULL OR p2.mediaType != 'LIVE_TV')
              AND p2.streamUrl NOT LIKE 'channel:%'
              AND p2.positionMs >= :minAbsoluteFloorMs
              AND (
                p2.positionMs >= :minPositionMs
                OR (p2.durationMs > 0 AND p2.positionMs * 100 >= p2.durationMs * :minPercent)
              )
              AND (
                p2.durationMs <= 0
                OR p2.positionMs * 100 < p2.durationMs * :maxPercent
              )
              AND (
                CASE
                  WHEN p2.seriesId IS NOT NULL AND p2.seriesId != ''
                    AND (p2.mediaType = 'SERIES' OR p2.streamUrl LIKE 'cinemeta:series:%')
                    THEN 'series:' || p2.seriesId
                  WHEN p2.streamUrl LIKE 'cinemeta:series:%'
                    THEN 'series:' || CASE
                      WHEN instr(substr(p2.streamUrl, 17), ':') > 0
                        THEN substr(p2.streamUrl, 17, instr(substr(p2.streamUrl, 17), ':') - 1)
                      ELSE substr(p2.streamUrl, 17)
                    END
                  ELSE p2.streamUrl
                END
              ) = (
                CASE
                  WHEN p.seriesId IS NOT NULL AND p.seriesId != ''
                    AND (p.mediaType = 'SERIES' OR p.streamUrl LIKE 'cinemeta:series:%')
                    THEN 'series:' || p.seriesId
                  WHEN p.streamUrl LIKE 'cinemeta:series:%'
                    THEN 'series:' || CASE
                      WHEN instr(substr(p.streamUrl, 17), ':') > 0
                        THEN substr(p.streamUrl, 17, instr(substr(p.streamUrl, 17), ':') - 1)
                      ELSE substr(p.streamUrl, 17)
                    END
                  ELSE p.streamUrl
                END
              )
              AND (
                p2.lastUpdated > p.lastUpdated
                OR (p2.lastUpdated = p.lastUpdated AND p2.streamUrl > p.streamUrl)
              )
          )
        ORDER BY p.lastUpdated DESC, p.streamUrl DESC
        LIMIT :limit
        """,
    )
    fun observeContinueWatching(
        userId: String = DEFAULT_USER_ID,
        minAbsoluteFloorMs: Long = CONTINUE_WATCHING_MIN_FLOOR_MS,
        minPositionMs: Long = CONTINUE_WATCHING_MIN_POSITION_MS,
        minPercent: Int = CONTINUE_WATCHING_MIN_PERCENT,
        maxPercent: Int = CONTINUE_WATCHING_MAX_PERCENT,
        limit: Int = CONTINUE_WATCHING_LIMIT,
    ): Flow<List<PlaybackProgress>>

    companion object {
        const val CONTINUE_WATCHING_MIN_FLOOR_MS = 5_000L
        const val CONTINUE_WATCHING_MIN_POSITION_MS = 120_000L
        const val CONTINUE_WATCHING_MIN_PERCENT = 3
        const val CONTINUE_WATCHING_MAX_PERCENT = 95
        const val CONTINUE_WATCHING_LIMIT = 30
    }
}
