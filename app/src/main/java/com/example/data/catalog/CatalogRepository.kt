package com.example.data.catalog

/**
 * Repositorio de catálogo que encapsula el [CatalogProvider] activo (Cinemeta por defecto).
 */
class CatalogRepository(
    private val provider: CatalogProvider,
) {

    suspend fun getCatalog(
        type: CatalogMediaType,
        genre: String? = null,
        searchQuery: String? = null,
        skip: Int = 0,
    ): CatalogResult<CatalogPage> = provider.getCatalog(
        type = type,
        genre = genre,
        searchQuery = searchQuery,
        skip = skip,
    )

    suspend fun getMeta(
        type: CatalogMediaType,
        imdbId: String,
    ): CatalogResult<MediaDetail> = provider.getMeta(
        type = type,
        imdbId = imdbId,
    )

    suspend fun getGenres(type: CatalogMediaType): List<CatalogGenre> =
        provider.getGenres(type)
}
