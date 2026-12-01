package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.iptv.UNCATEGORIZED_CATEGORY_KEY
import com.example.data.local.entity.Channel
import com.example.data.local.entity.ChannelCategory
import kotlinx.coroutines.flow.Flow

@Dao
interface ChannelDao {

    @Query(
        """
        SELECT groupTitle, groupTitle AS categoryKey, COUNT(*) AS channelCount
        FROM channels
        WHERE listId = :listId
        GROUP BY groupTitle
        ORDER BY MIN(position) ASC
        """,
    )
    fun observeCategories(listId: Long): Flow<List<ChannelCategory>>

    @Query(
        """
        SELECT primaryCategory AS groupTitle, primaryCategoryKey AS categoryKey, COUNT(*) AS channelCount
        FROM channels
        WHERE listId = :listId AND isDuplicate = 0
        GROUP BY primaryCategoryKey
        ORDER BY
            CASE WHEN primaryCategoryKey = :uncategorizedKey THEN 1 ELSE 0 END ASC,
            MIN(position) ASC
        """,
    )
    fun observePrimaryCategories(
        listId: Long,
        uncategorizedKey: String = UNCATEGORIZED_CATEGORY_KEY,
    ): Flow<List<ChannelCategory>>

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle
        ORDER BY position ASC
        """,
    )
    fun observeChannelsByCategory(
        listId: Long,
        groupTitle: String,
    ): Flow<List<Channel>>

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND isDuplicate = 0 AND primaryCategoryKey = :primaryCategoryKey
        ORDER BY position ASC
        """,
    )
    fun observeChannelsByPrimaryCategory(
        listId: Long,
        primaryCategoryKey: String,
    ): Flow<List<Channel>>

    @Query("SELECT COUNT(*) FROM channels WHERE listId = :listId")
    fun observeChannelCount(listId: Long): Flow<Int>

    @Query("SELECT * FROM channels WHERE id = :id LIMIT 1")
    suspend fun getChannelById(id: Long): Channel?

    @Query(
        """
        SELECT COUNT(*)
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle
        """,
    )
    suspend fun getCategoryChannelCount(
        listId: Long,
        groupTitle: String,
    ): Int

    @Query(
        """
        SELECT COUNT(*)
        FROM channels
        WHERE listId = :listId AND isDuplicate = 0 AND primaryCategoryKey = :primaryCategoryKey
        """,
    )
    suspend fun getPrimaryCategoryChannelCount(
        listId: Long,
        primaryCategoryKey: String,
    ): Int

    @Query(
        """
        SELECT COUNT(*)
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle AND position <= :position
        """,
    )
    suspend fun getCategoryNumberForPosition(
        listId: Long,
        groupTitle: String,
        position: Int,
    ): Int

    @Query(
        """
        SELECT COUNT(*)
        FROM channels
        WHERE listId = :listId AND isDuplicate = 0 AND primaryCategoryKey = :primaryCategoryKey AND position <= :position
        """,
    )
    suspend fun getPrimaryCategoryNumberForPosition(
        listId: Long,
        primaryCategoryKey: String,
        position: Int,
    ): Int

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle AND position > :currentPosition
        ORDER BY position ASC
        LIMIT 1
        """,
    )
    suspend fun getNextChannelInCategory(
        listId: Long,
        groupTitle: String,
        currentPosition: Int,
    ): Channel?

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND isDuplicate = 0 AND primaryCategoryKey = :primaryCategoryKey AND position > :currentPosition
        ORDER BY position ASC
        LIMIT 1
        """,
    )
    suspend fun getNextChannelInPrimaryCategory(
        listId: Long,
        primaryCategoryKey: String,
        currentPosition: Int,
    ): Channel?

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle
        ORDER BY position ASC
        LIMIT 1
        """,
    )
    suspend fun getFirstChannelInCategory(
        listId: Long,
        groupTitle: String,
    ): Channel?

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND isDuplicate = 0 AND primaryCategoryKey = :primaryCategoryKey
        ORDER BY position ASC
        LIMIT 1
        """,
    )
    suspend fun getFirstChannelInPrimaryCategory(
        listId: Long,
        primaryCategoryKey: String,
    ): Channel?

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle AND position < :currentPosition
        ORDER BY position DESC
        LIMIT 1
        """,
    )
    suspend fun getPreviousChannelInCategory(
        listId: Long,
        groupTitle: String,
        currentPosition: Int,
    ): Channel?

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND isDuplicate = 0 AND primaryCategoryKey = :primaryCategoryKey AND position < :currentPosition
        ORDER BY position DESC
        LIMIT 1
        """,
    )
    suspend fun getPreviousChannelInPrimaryCategory(
        listId: Long,
        primaryCategoryKey: String,
        currentPosition: Int,
    ): Channel?

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND groupTitle = :groupTitle
        ORDER BY position DESC
        LIMIT 1
        """,
    )
    suspend fun getLastChannelInCategory(
        listId: Long,
        groupTitle: String,
    ): Channel?

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId AND isDuplicate = 0 AND primaryCategoryKey = :primaryCategoryKey
        ORDER BY position DESC
        LIMIT 1
        """,
    )
    suspend fun getLastChannelInPrimaryCategory(
        listId: Long,
        primaryCategoryKey: String,
    ): Channel?

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId IN (:listIds)
          AND (name IN (:exactNames) OR LOWER(TRIM(name)) IN (:lowerNames))
        ORDER BY isDuplicate ASC, position ASC
        LIMIT :limit
        """,
    )
    fun observeChannelsByListIdsAndNames(
        listIds: List<Long>,
        exactNames: List<String>,
        lowerNames: List<String>,
        limit: Int = 300,
    ): Flow<List<Channel>>

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId
          AND (name IN (:exactNames) OR LOWER(TRIM(name)) IN (:lowerNames))
        ORDER BY isDuplicate ASC, position ASC
        LIMIT :limit
        """,
    )
    fun observeChannelsByListAndNames(
        listId: Long,
        exactNames: List<String>,
        lowerNames: List<String>,
        limit: Int = 300,
    ): Flow<List<Channel>>

    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId = :listId
          AND (
            normalizedName LIKE :queryLower || '%' ESCAPE '\'
            OR normalizedName LIKE '% ' || :queryLower || '%' ESCAPE '\'
            OR normalizedName LIKE '%-' || :queryLower || '%' ESCAPE '\'
            OR normalizedName LIKE '%/' || :queryLower || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE :queryLower || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE '% ' || :queryLower || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE '%-' || :queryLower || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE '%/' || :queryLower || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE :queryLower || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE '% ' || :queryLower || '%' ESCAPE '\'
          )
        ORDER BY
          CASE
            WHEN normalizedName = :queryRaw THEN 0
            WHEN normalizedName LIKE :queryLower || '%' ESCAPE '\' THEN 1
            WHEN normalizedName LIKE '% ' || :queryLower || '%' ESCAPE '\'
              OR normalizedName LIKE '%-' || :queryLower || '%' ESCAPE '\'
              OR normalizedName LIKE '%/' || :queryLower || '%' ESCAPE '\' THEN 2
            ELSE 3
          END ASC,
          position ASC
        LIMIT :limit
        """,
    )
    fun observeSearchChannels(
        listId: Long,
        queryLower: String,
        queryRaw: String = queryLower,
        limit: Int = DEFAULT_SEARCH_LIMIT,
    ): Flow<List<Channel>>

    /**
     * Búsqueda indexada por palabras completas o prefijos (sin sensibilidad a mayúsculas ni acentos)
     * cuando "Agrupar por la primera categoría" está activo:
     * - Consulta únicamente filas no duplicadas (`isDuplicate = 0`).
     * - Soporta búsqueda en todas las listas activas o acotada a una categoría (`categoryKeyFilter`).
     * - Excluye categorías ocultas por lista antes de aplicar `LIMIT` para mantener el tope exacto.
     */
    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId IN (:listIds)
          AND isDuplicate = 0
          AND (:categoryKeyFilter = '' OR primaryCategoryKey = :categoryKeyFilter)
          AND (:hasHiddenExclusions = 0 OR (CAST(listId AS TEXT) || '|' || primaryCategoryKey) NOT IN (:hiddenListCategoryPairs))
          AND (
            normalizedName LIKE :token1 || '%' ESCAPE '\'
            OR normalizedName LIKE '% ' || :token1 || '%' ESCAPE '\'
            OR normalizedName LIKE '%-' || :token1 || '%' ESCAPE '\'
            OR normalizedName LIKE '%/' || :token1 || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE :token1 || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE '% ' || :token1 || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE '%-' || :token1 || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE '%/' || :token1 || '%' ESCAPE '\'
          )
          AND (
            :token2 = ''
            OR normalizedName LIKE :token2 || '%' ESCAPE '\'
            OR normalizedName LIKE '% ' || :token2 || '%' ESCAPE '\'
            OR normalizedName LIKE '%-' || :token2 || '%' ESCAPE '\'
            OR normalizedName LIKE '%/' || :token2 || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE :token2 || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE '% ' || :token2 || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE '%-' || :token2 || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE '%/' || :token2 || '%' ESCAPE '\'
          )
          AND (
            :token3 = ''
            OR normalizedName LIKE :token3 || '%' ESCAPE '\'
            OR normalizedName LIKE '% ' || :token3 || '%' ESCAPE '\'
            OR normalizedName LIKE '%-' || :token3 || '%' ESCAPE '\'
            OR normalizedName LIKE '%/' || :token3 || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE :token3 || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE '% ' || :token3 || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE '%-' || :token3 || '%' ESCAPE '\'
            OR primaryCategoryKey LIKE '%/' || :token3 || '%' ESCAPE '\'
          )
        ORDER BY
          CASE
            WHEN normalizedName = :fullQueryRaw THEN 0
            WHEN normalizedName LIKE :fullQueryEscaped || '%' ESCAPE '\' THEN 1
            WHEN normalizedName LIKE :token1 || '%' ESCAPE '\' THEN 2
            WHEN normalizedName LIKE '% ' || :token1 || '%' ESCAPE '\'
              OR normalizedName LIKE '%-' || :token1 || '%' ESCAPE '\'
              OR normalizedName LIKE '%/' || :token1 || '%' ESCAPE '\' THEN 3
            ELSE 4
          END ASC,
          listId ASC,
          position ASC
        LIMIT :limit
        """,
    )
    fun observeSearchChannelsGrouped(
        listIds: List<Long>,
        fullQueryRaw: String,
        fullQueryEscaped: String,
        token1: String,
        token2: String,
        token3: String,
        categoryKeyFilter: String,
        hasHiddenExclusions: Int,
        hiddenListCategoryPairs: List<String>,
        limit: Int,
    ): Flow<List<Channel>>

    /**
     * Variante equivalente cuando "Agrupar por la primera categoría" está desactivado:
     * conserva el `groupTitle` original y sus categorías ocultas exactas.
     */
    @Query(
        """
        SELECT *
        FROM channels
        WHERE listId IN (:listIds)
          AND (:rawGroupFilter = '' OR groupTitle = :rawGroupFilter)
          AND (:hasHiddenExclusions = 0 OR (CAST(listId AS TEXT) || '|' || groupTitle) NOT IN (:hiddenListCategoryPairs))
          AND (
            normalizedName LIKE :token1 || '%' ESCAPE '\'
            OR normalizedName LIKE '% ' || :token1 || '%' ESCAPE '\'
            OR normalizedName LIKE '%-' || :token1 || '%' ESCAPE '\'
            OR normalizedName LIKE '%/' || :token1 || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE :token1 || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE '% ' || :token1 || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE '%-' || :token1 || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE '%/' || :token1 || '%' ESCAPE '\'
          )
          AND (
            :token2 = ''
            OR normalizedName LIKE :token2 || '%' ESCAPE '\'
            OR normalizedName LIKE '% ' || :token2 || '%' ESCAPE '\'
            OR normalizedName LIKE '%-' || :token2 || '%' ESCAPE '\'
            OR normalizedName LIKE '%/' || :token2 || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE :token2 || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE '% ' || :token2 || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE '%-' || :token2 || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE '%/' || :token2 || '%' ESCAPE '\'
          )
          AND (
            :token3 = ''
            OR normalizedName LIKE :token3 || '%' ESCAPE '\'
            OR normalizedName LIKE '% ' || :token3 || '%' ESCAPE '\'
            OR normalizedName LIKE '%-' || :token3 || '%' ESCAPE '\'
            OR normalizedName LIKE '%/' || :token3 || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE :token3 || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE '% ' || :token3 || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE '%-' || :token3 || '%' ESCAPE '\'
            OR normalizedGroupTitle LIKE '%/' || :token3 || '%' ESCAPE '\'
          )
        ORDER BY
          CASE
            WHEN normalizedName = :fullQueryRaw THEN 0
            WHEN normalizedName LIKE :fullQueryEscaped || '%' ESCAPE '\' THEN 1
            WHEN normalizedName LIKE :token1 || '%' ESCAPE '\' THEN 2
            WHEN normalizedName LIKE '% ' || :token1 || '%' ESCAPE '\'
              OR normalizedName LIKE '%-' || :token1 || '%' ESCAPE '\'
              OR normalizedName LIKE '%/' || :token1 || '%' ESCAPE '\' THEN 3
            ELSE 4
          END ASC,
          listId ASC,
          position ASC
        LIMIT :limit
        """,
    )
    fun observeSearchChannelsRaw(
        listIds: List<Long>,
        fullQueryRaw: String,
        fullQueryEscaped: String,
        token1: String,
        token2: String,
        token3: String,
        rawGroupFilter: String,
        hasHiddenExclusions: Int,
        hiddenListCategoryPairs: List<String>,
        limit: Int,
    ): Flow<List<Channel>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBatch(channels: List<Channel>)

    @Query("DELETE FROM channels WHERE listId = :listId")
    suspend fun deleteByListId(listId: Long)

    companion object {
        const val DEFAULT_SEARCH_LIMIT = 200
    }
}
