package com.example.ui.catalog

import com.example.data.catalog.CatalogGenre
import com.example.data.catalog.CatalogItem
import com.example.data.catalog.CatalogMediaType
import com.example.data.catalog.CatalogPage
import com.example.data.catalog.CatalogProvider
import com.example.data.catalog.CatalogRepository
import com.example.data.catalog.CatalogResult
import com.example.data.catalog.MediaDetail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogViewModelPaginationTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `pagination uses skip equal to total received items and stops on empty page`() = runTest {
        val requestedSkips = mutableListOf<Int>()
        val fakeProvider = object : CatalogProvider {
            override val providerId: String = "fake"
            override suspend fun getCatalog(
                type: CatalogMediaType,
                genre: String?,
                searchQuery: String?,
                skip: Int,
            ): CatalogResult<CatalogPage> {
                requestedSkips.add(skip)
                return when (skip) {
                    0 -> CatalogResult.Success(
                        CatalogPage(
                            items = (1..35).map { idx ->
                                CatalogItem(id = "tt$idx", type = type, name = "Movie $idx")
                            },
                            hasMore = true,
                            receivedCount = 35,
                        ),
                    )
                    35 -> CatalogResult.Success(
                        CatalogPage(
                            items = (36..55).map { idx ->
                                CatalogItem(id = "tt$idx", type = type, name = "Movie $idx")
                            },
                            hasMore = true,
                            receivedCount = 20,
                        ),
                    )
                    else -> CatalogResult.Success(
                        CatalogPage(items = emptyList(), hasMore = false, receivedCount = 0),
                    )
                }
            }

            override suspend fun getMeta(type: CatalogMediaType, imdbId: String): CatalogResult<MediaDetail> {
                error("Not used")
            }

            override suspend fun getGenres(type: CatalogMediaType): List<CatalogGenre> = emptyList()
        }

        val viewModel = CatalogViewModel(CatalogRepository(fakeProvider))
        viewModel.ensureLoaded(CatalogMediaType.MOVIE)
        advanceUntilIdle()

        assertEquals(35, viewModel.uiState.value.movies.items.size)
        assertEquals(listOf(0), requestedSkips)

        // Approaching end triggers skip = 35 (not hardcoded 100)
        viewModel.onItemApproachingEnd(CatalogMediaType.MOVIE, 30)
        advanceUntilIdle()
        assertEquals(55, viewModel.uiState.value.movies.items.size)
        assertEquals(listOf(0, 35), requestedSkips)

        // Approaching end again triggers skip = 55, receives empty page -> stops paginating
        viewModel.onItemApproachingEnd(CatalogMediaType.MOVIE, 52)
        advanceUntilIdle()
        assertEquals(listOf(0, 35, 55), requestedSkips)
        assertFalse(viewModel.uiState.value.movies.hasMore)
        assertFalse(viewModel.uiState.value.movies.reachedItemCap)
    }

    @Test
    fun `stops auto-loading at 400 item cap without evicting top items`() = runTest {
        var calls = 0
        val fakeProvider = object : CatalogProvider {
            override val providerId: String = "fake_cap"
            override suspend fun getCatalog(
                type: CatalogMediaType,
                genre: String?,
                searchQuery: String?,
                skip: Int,
            ): CatalogResult<CatalogPage> {
                calls += 1
                val items = (skip + 1..skip + 150).map { idx ->
                    CatalogItem(id = "tt$idx", type = type, name = "Item $idx")
                }
                return CatalogResult.Success(
                    CatalogPage(items = items, hasMore = true, receivedCount = items.size),
                )
            }

            override suspend fun getMeta(type: CatalogMediaType, imdbId: String): CatalogResult<MediaDetail> {
                error("Not used")
            }

            override suspend fun getGenres(type: CatalogMediaType): List<CatalogGenre> = emptyList()
        }

        val viewModel = CatalogViewModel(CatalogRepository(fakeProvider))
        viewModel.ensureLoaded(CatalogMediaType.MOVIE)
        advanceUntilIdle()
        assertEquals(150, viewModel.uiState.value.movies.items.size)

        viewModel.loadNextPage(CatalogMediaType.MOVIE)
        advanceUntilIdle()
        assertEquals(300, viewModel.uiState.value.movies.items.size)

        viewModel.loadNextPage(CatalogMediaType.MOVIE)
        advanceUntilIdle()

        val state = viewModel.uiState.value.movies
        assertEquals(400, state.items.size)
        assertTrue(state.reachedItemCap)
        assertFalse(state.hasMore)
        // Top items must never be evicted
        assertEquals("tt1", state.items.first().id)
        assertEquals("tt400", state.items.last().id)

        val callsAtCap = calls
        viewModel.onItemApproachingEnd(CatalogMediaType.MOVIE, 399)
        advanceUntilIdle()
        assertEquals(callsAtCap, calls)
    }

    @Test
    fun `search results are not paginated unless provider reports hasMore true`() = runTest {
        var searchCalls = 0
        val fakeProvider = object : CatalogProvider {
            override val providerId: String = "fake_search"
            override suspend fun getCatalog(
                type: CatalogMediaType,
                genre: String?,
                searchQuery: String?,
                skip: Int,
            ): CatalogResult<CatalogPage> {
                searchCalls += 1
                return CatalogResult.Success(
                    CatalogPage(
                        items = (1..15).map { idx ->
                            CatalogItem(id = "tt_s_$idx", type = type, name = "Search $idx")
                        },
                        hasMore = false,
                        receivedCount = 15,
                    ),
                )
            }

            override suspend fun getMeta(type: CatalogMediaType, imdbId: String): CatalogResult<MediaDetail> {
                error("Not used")
            }

            override suspend fun getGenres(type: CatalogMediaType): List<CatalogGenre> = emptyList()
        }

        val viewModel = CatalogViewModel(CatalogRepository(fakeProvider))
        viewModel.submitSearch(CatalogMediaType.SERIES, "Breaking")
        advanceUntilIdle()
        assertEquals(1, searchCalls)
        assertFalse(viewModel.uiState.value.series.hasMore)

        viewModel.onItemApproachingEnd(CatalogMediaType.SERIES, 14)
        advanceUntilIdle()
        assertEquals(1, searchCalls)
    }
}
