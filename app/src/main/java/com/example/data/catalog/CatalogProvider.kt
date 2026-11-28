package com.example.data.catalog

/**
 * Interfaz desacoplada para proveedores de catálogo y metadatos compatibles con Stremio.
 * En el Paso 7A se implementa con Cinemeta como proveedor integrado por defecto; en pasos
 * posteriores podrán conectarse catálogos de otros addons Stremio sin cambiar la UI.
 */
interface CatalogProvider {
    val providerId: String

    suspend fun getCatalog(
        type: CatalogMediaType,
        genre: String? = null,
        searchQuery: String? = null,
        skip: Int = 0,
    ): CatalogResult<CatalogPage>

    suspend fun getMeta(
        type: CatalogMediaType,
        imdbId: String,
    ): CatalogResult<MediaDetail>

    suspend fun getGenres(type: CatalogMediaType): List<CatalogGenre>
}
