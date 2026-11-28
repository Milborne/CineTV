package com.example.data.catalog

import com.example.data.local.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CinemetaParserTest {

    @Test
    fun `parses complete catalog JSON with all supported fields`() {
        val json = """
            {
              "metas": [
                {
                  "id": "tt0133093",
                  "type": "movie",
                  "name": "The Matrix",
                  "poster": "https://images.metahub.space/poster/medium/tt0133093/img",
                  "background": "https://images.metahub.space/background/medium/tt0133093/img",
                  "releaseInfo": "1999",
                  "description": "A computer hacker learns about the true nature of reality.",
                  "genres": ["Action", "Sci-Fi"],
                  "imdbRating": "8.7",
                  "runtime": "136 min"
                }
              ]
            }
        """.trimIndent()

        val page = CinemetaParser.parseCatalogPage(json, CatalogMediaType.MOVIE)
        assertEquals(1, page.items.size)
        assertEquals(1, page.receivedCount)
        assertTrue(page.hasMore)

        val item = page.items.first()
        assertEquals("tt0133093", item.id)
        assertEquals(CatalogMediaType.MOVIE, item.type)
        assertEquals("The Matrix", item.name)
        assertEquals("https://images.metahub.space/poster/medium/tt0133093/img", item.posterUrl)
        assertEquals("https://images.metahub.space/background/medium/tt0133093/img", item.backgroundUrl)
        assertEquals("1999", item.year)
        assertEquals("A computer hacker learns about the true nature of reality.", item.description)
        assertEquals(listOf("Action", "Sci-Fi"), item.genres)
        assertEquals("8.7", item.imdbRating)
        assertEquals("136 min", item.runtime)
    }

    @Test
    fun `parses catalog JSON with missing null and invalid fields safely`() {
        val json = """
            {
              "metas": [
                {
                  "id": "tt9999999",
                  "name": "Minimal Entry",
                  "poster": null,
                  "background": "not-a-valid-url",
                  "year": 2024,
                  "imdbRating": "N/A",
                  "runtime": ""
                },
                {
                  "id": "",
                  "name": "Missing Id Should Be Skipped"
                }
              ]
            }
        """.trimIndent()

        val page = CinemetaParser.parseCatalogPage(json, CatalogMediaType.SERIES)
        assertEquals(1, page.items.size)
        assertEquals(2, page.receivedCount)

        val item = page.items.first()
        assertEquals("tt9999999", item.id)
        assertEquals(CatalogMediaType.SERIES, item.type)
        assertEquals("Minimal Entry", item.name)
        assertNull(item.posterUrl)
        assertNull(item.backgroundUrl)
        assertEquals("2024", item.year)
        assertNull(item.description)
        assertTrue(item.genres.isEmpty())
        assertNull(item.imdbRating)
        assertNull(item.runtime)
    }

    @Test
    fun `parses empty catalog JSON cleanly with hasMore false`() {
        val emptyMetas = CinemetaParser.parseCatalogPage("""{"metas": []}""", CatalogMediaType.MOVIE)
        assertTrue(emptyMetas.items.isEmpty())
        assertEquals(0, emptyMetas.receivedCount)
        assertFalse(emptyMetas.hasMore)

        val missingMetas = CinemetaParser.parseCatalogPage("""{}""", CatalogMediaType.SERIES)
        assertTrue(missingMetas.items.isEmpty())
        assertFalse(missingMetas.hasMore)
    }

    @Test
    fun `search catalog defaults hasMore to false unless server indicates more`() {
        val defaultSearch = """
            {"metas": [{"id": "tt0133093", "type": "movie", "name": "The Matrix"}]}
        """.trimIndent()
        val pageNoFlag = CinemetaParser.parseCatalogPage(defaultSearch, CatalogMediaType.MOVIE, isSearch = true)
        assertEquals(1, pageNoFlag.items.size)
        assertFalse(pageNoFlag.hasMore)

        val explicitMoreSearch = """
            {"hasMore": true, "metas": [{"id": "tt0133093", "type": "movie", "name": "The Matrix"}]}
        """.trimIndent()
        val pageWithFlag = CinemetaParser.parseCatalogPage(explicitMoreSearch, CatalogMediaType.MOVIE, isSearch = true)
        assertTrue(pageWithFlag.hasMore)
    }

    @Test
    fun `parses series meta and groups episodes by season sorted ascending ignoring season 0`() {
        val json = """
            {
              "meta": {
                "id": "tt0903747",
                "type": "series",
                "name": "Breaking Bad",
                "releaseInfo": "2008–2013",
                "imdbRating": "9.5",
                "runtime": "49 min",
                "genres": ["Crime", "Drama", "Thriller"],
                "description": "A chemistry teacher diagnosed with cancer turns to manufacturing meth.",
                "videos": [
                  {"id": "tt0903747:0:1", "season": 0, "episode": 1, "name": "Special Feature"},
                  {"id": "tt0903747:2:3", "season": 2, "number": 3, "name": "Bit by a Dead Bee", "released": "2009-03-22T00:00:00.000Z"},
                  {"id": "tt0903747:1:2", "season": 1, "episode": 2, "title": "Cat's in the Bag...", "released": "2008-01-27T05:00:00.000Z"},
                  {"id": "tt0903747:1:1", "season": 1, "episode": 1, "title": "Pilot", "released": "2008-01-20T05:00:00.000Z"},
                  {"id": "tt0903747:2:1", "season": 2, "number": 1, "title": "Seven Thirty-Seven", "released": "2009-03-08T00:00:00.000Z"}
                ]
              }
            }
        """.trimIndent()

        val detail = CinemetaParser.parseMediaDetail(json, CatalogMediaType.SERIES, "tt0903747")
        assertEquals("Breaking Bad", detail.name)
        assertEquals("2008–2013", detail.year)
        assertEquals("9.5", detail.imdbRating)
        assertEquals("49 min", detail.runtime)
        assertEquals(2, detail.seasons.size)

        // Season 0 ignored because regular seasons 1 and 2 exist
        assertEquals(listOf(1, 2), detail.seasons.map { it.seasonNumber })

        val s1 = detail.seasons[0]
        assertEquals(listOf(1, 2), s1.episodes.map { it.episode })
        assertEquals("Pilot", s1.episodes[0].title)
        assertEquals("20/01/2008", s1.episodes[0].released)
        assertEquals("Cat's in the Bag...", s1.episodes[1].title)

        val s2 = detail.seasons[1]
        assertEquals(listOf(1, 3), s2.episodes.map { it.episode })
        assertEquals("Seven Thirty-Seven", s2.episodes[0].title)
        assertEquals("Bit by a Dead Bee", s2.episodes[1].title)
    }

    @Test
    fun `keeps season 0 when it is the only season available`() {
        val json = """
            {
              "meta": {
                "id": "tt1111111",
                "type": "series",
                "name": "Specials Only",
                "videos": [
                  {"id": "tt1111111:0:2", "season": 0, "episode": 2, "title": "Part 2"},
                  {"id": "tt1111111:0:1", "season": 0, "episode": 1, "title": "Part 1"}
                ]
              }
            }
        """.trimIndent()

        val detail = CinemetaParser.parseMediaDetail(json, CatalogMediaType.SERIES, "tt1111111")
        assertEquals(1, detail.seasons.size)
        assertEquals(0, detail.seasons.first().seasonNumber)
        assertEquals(listOf(1, 2), detail.seasons.first().episodes.map { it.episode })
    }

    @Test
    fun `builds Cinemeta URLs for popular skip genre search with special characters and meta`() {
        assertEquals(
            "https://v3-cinemeta.strem.io/catalog/movie/top.json",
            CinemetaParser.buildCatalogUrl(CatalogMediaType.MOVIE),
        )
        assertEquals(
            "https://v3-cinemeta.strem.io/catalog/series/top/skip=40.json",
            CinemetaParser.buildCatalogUrl(CatalogMediaType.SERIES, skip = 40),
        )
        assertEquals(
            "https://v3-cinemeta.strem.io/catalog/movie/top/genre=Sci-Fi.json",
            CinemetaParser.buildCatalogUrl(CatalogMediaType.MOVIE, genre = "Sci-Fi"),
        )
        assertEquals(
            "https://v3-cinemeta.strem.io/catalog/movie/top/genre=Sci-Fi&skip=80.json",
            CinemetaParser.buildCatalogUrl(CatalogMediaType.MOVIE, genre = "Sci-Fi", skip = 80),
        )
        assertEquals(
            "https://v3-cinemeta.strem.io/catalog/movie/top/search=El%20Se%C3%B1or%20%26%20M%C3%A1s%3F.json",
            CinemetaParser.buildCatalogUrl(CatalogMediaType.MOVIE, searchQuery = "El Señor & Más?"),
        )
        assertEquals(
            "https://v3-cinemeta.strem.io/meta/series/tt0903747.json",
            CinemetaParser.buildMetaUrl(CatalogMediaType.SERIES, "tt0903747"),
        )
        assertEquals(
            "https://v3-cinemeta.strem.io/manifest.json",
            CinemetaParser.buildManifestUrl(),
        )
    }

    @Test
    fun `parses genres from Cinemeta manifest extra options and translates known genres to Spanish`() {
        val manifest = """
            {
              "id": "com.linvo.cinemeta",
              "catalogs": [
                {
                  "type": "movie",
                  "id": "top",
                  "extra": [
                    {"name": "genre", "options": ["Action", "Sci-Fi", "CustomIndie"]},
                    {"name": "skip"}
                  ]
                },
                {
                  "type": "series",
                  "id": "top",
                  "genres": ["Drama", "Reality-TV"]
                }
              ]
            }
        """.trimIndent()

        val movieGenres = CinemetaParser.parseManifestGenres(manifest, CatalogMediaType.MOVIE)
        assertEquals(
            listOf(
                CatalogGenre("Action", "Acción"),
                CatalogGenre("Sci-Fi", "Ciencia ficción"),
                CatalogGenre("CustomIndie", "CustomIndie"),
            ),
            movieGenres,
        )

        val seriesGenres = CinemetaParser.parseManifestGenres(manifest, CatalogMediaType.SERIES)
        assertEquals(
            listOf(
                CatalogGenre("Drama", "Drama"),
                CatalogGenre("Reality-TV", "Reality"),
            ),
            seriesGenres,
        )
    }

    @Test
    fun `catalog favorite key builds parses and marks key as non-playable`() {
        val key = CatalogFavoriteKey.buildKey(CatalogMediaType.MOVIE, "tt0133093")
        assertEquals("cinemeta:movie:tt0133093", key)
        assertTrue(CatalogFavoriteKey.isCatalogKey(key))
        assertFalse(CatalogFavoriteKey.isPlayableStreamUrl(key))

        val parsed = CatalogFavoriteKey.parseKey(key)
        assertEquals(ParsedCatalogFavoriteKey(CatalogMediaType.MOVIE, "tt0133093"), parsed)

        assertTrue(CatalogFavoriteKey.isPlayableStreamUrl("https://example.com/stream.m3u8"))
        assertTrue(CatalogFavoriteKey.isPlayableStreamUrl("magnet:?xt=urn:btih:1234"))
        assertFalse(CatalogFavoriteKey.isCatalogKey("https://example.com/stream.m3u8"))

        val fav = CatalogFavoriteKey.toFavorite(
            CatalogItem(id = "tt0903747", type = CatalogMediaType.SERIES, name = "Breaking Bad"),
        )
        assertEquals("cinemeta:series:tt0903747", fav.streamUrl)
        assertEquals(MediaType.SERIES, fav.mediaType)
        assertEquals("Breaking Bad", fav.title)
    }
}
