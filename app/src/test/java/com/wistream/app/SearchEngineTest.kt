package com.wistream.app

import com.wistream.app.data.FilenameParser
import com.wistream.app.data.LibraryFilters
import com.wistream.app.data.LibraryLogic
import com.wistream.app.data.LibrarySort
import com.wistream.app.data.MediaEntry
import com.wistream.app.data.MediaType
import com.wistream.app.data.SearchEngine
import com.wistream.app.data.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.4.1 advanced fuzzy search: partial words, any word order,
 * joined words, typos, real-title suggestions, exact-above-fuzzy
 * ranking. Titles here are test fixtures only.
 */
class SearchEngineTest {

    private data class Fixture(
        val title: String,
        val year: Int? = null,
        val addedAt: Long = 0
    )

    private val library = listOf(
        Fixture("The Hunters", 2023, addedAt = 10),
        Fixture("Hunter", 2011, addedAt = 5),
        Fixture("The Avengers", 2012, addedAt = 9),
        Fixture("Spider-Man: No Way Home", 2021, addedAt = 8),
        Fixture("John Wick: Chapter 4", 2023, addedAt = 7),
        Fixture("John Wick", 2014, addedAt = 6),
        Fixture("The Dark Knight", 2008, addedAt = 4),
        Fixture("Knight and Day", 2010, addedAt = 3),
        Fixture("Amélie", 2001, addedAt = 2),
        Fixture("The Movies", 2020, addedAt = 1)
    )

    private fun search(query: String): List<String> =
        SearchEngine.rank(
            library, query,
            titleOf = { it.title },
            yearOf = { it.year },
            addedAtOf = { it.addedAt }
        ).map { it.item.title }

    @Test
    fun endWordFindsTitle() {
        // "hunter" finds "The Hunters" (article + plural).
        assertTrue(search("hunter").contains("The Hunters"))
        // Exact single-word title still ranks first.
        assertEquals("Hunter", search("hunter").first())
    }

    @Test
    fun fullTitleWithArticle() {
        assertEquals("The Hunters", search("the hunters").first())
        assertEquals("The Hunters", search("hunters").first())
    }

    @Test
    fun prefixFindsTitle() {
        assertTrue(search("hunt").contains("The Hunters"))
        assertTrue(search("aven").contains("The Avengers"))
    }

    @Test
    fun typosFindTitle() {
        assertTrue(search("huntrs").contains("The Hunters"))
        assertTrue(search("huntar").contains("The Hunters"))
        assertTrue(search("hunetr").contains("The Hunters"))
        assertEquals("The Avengers", search("avangers").first())
        assertEquals(
            "The Dark Knight", search("dark knigt").first()
        )
    }

    @Test
    fun joinedWordsFindTitle() {
        assertEquals(
            "Spider-Man: No Way Home",
            search("spiderman").first()
        )
        assertTrue(search("johnwick").contains("John Wick"))
    }

    @Test
    fun tokenOrderDoesNotMatter() {
        assertEquals("The Hunters", search("hunters the").first())
        assertEquals(
            "John Wick: Chapter 4",
            search("chapter wick john").first()
        )
        assertEquals(
            "Knight and Day", search("day knight").first()
        )
    }

    @Test
    fun partialTitleFindsLongerTitle() {
        assertTrue(
            search("john wick").contains("John Wick: Chapter 4")
        )
        // Exact full title above the longer sequel.
        assertEquals("John Wick", search("john wick").first())
    }

    @Test
    fun yearInQueryBoostsThatYear() {
        assertEquals(
            "John Wick: Chapter 4",
            search("john wick 2023").first()
        )
        assertEquals("John Wick", search("john wick 2014").first())
        assertEquals(
            listOf("The Hunters", "John Wick: Chapter 4")
                .sorted(),
            search("2023").sorted()
        )
    }

    @Test
    fun exactAboveFuzzy() {
        val results = search("hunter")
        assertTrue(
            results.indexOf("Hunter") <
                results.indexOf("The Hunters")
        )
        // A typo query still surfaces the real title first.
        assertEquals("The Hunters", search("huntar").first())
    }

    @Test
    fun articleAndPluralHandling() {
        assertEquals("The Movies", search("movie").first())
        assertEquals("The Movies", search("movies").first())
        assertEquals(
            "The Dark Knight", search("dark knight").first()
        )
    }

    @Test
    fun diacriticsIgnored() {
        assertEquals("Amélie", search("amelie").first())
    }

    @Test
    fun noMatchReturnsEmpty() {
        assertTrue(search("zzzzqq").isEmpty())
        assertTrue(search("xylophone zebra").isEmpty())
    }

    @Test
    fun suggestionsAreRealTitles() {
        val sugg = SearchEngine.suggestions(
            library, "huntar",
            titleOf = { it.title },
            yearOf = { it.year },
            addedAtOf = { it.addedAt }
        ).map { it.item.title }
        assertTrue(sugg.isNotEmpty())
        assertTrue(sugg.all { title ->
            library.any { it.title == title }
        })
        assertEquals("The Hunters", sugg.first())
        assertTrue(
            SearchEngine.suggestions(
                library, "",
                titleOf = { it.title }
            ).isEmpty()
        )
    }

    @Test
    fun didYouMeanOnlyWhenNoExactMatch() {
        val mean = SearchEngine.didYouMean(
            library, "avangers",
            titleOf = { it.title },
            yearOf = { it.year },
            addedAtOf = { it.addedAt }
        )
        assertEquals("The Avengers", mean?.item?.title)
        // Exact/prefix typing needs no correction.
        assertNull(
            SearchEngine.didYouMean(
                library, "hunter",
                titleOf = { it.title },
                yearOf = { it.year },
                addedAtOf = { it.addedAt }
            )
        )
        assertNull(
            SearchEngine.didYouMean(
                library, "zzzzqq",
                titleOf = { it.title }
            )
        )
    }

    @Test
    fun editDistanceBasics() {
        assertEquals(0, SearchEngine.editDistance("hunter", "hunter", 2))
        assertEquals(1, SearchEngine.editDistance("huntar", "hunter", 2))
        assertEquals(1, SearchEngine.editDistance("hunetr", "hunter", 2))
        assertTrue(
            SearchEngine.editDistance("abc", "xyz", 1) > 1
        )
    }

    @Test
    fun libraryApplyUsesFuzzyRanking() {
        var nextId = 1L
        fun movie(title: String, year: Int) = MediaEntry(
            id = nextId++,
            mediaKey = "movie|${title.lowercase()}|$year",
            seriesKey = null,
            title = title,
            year = year,
            type = MediaType.MOVIE,
            season = null,
            episode = null,
            addedAt = nextId,
            sources = listOf(
                Source(
                    id = nextId++, mediaId = 0, serverId = 1,
                    serverName = "Server", path = "/f.mkv",
                    fileName = "f.mkv", sizeBytes = 1000,
                    quality = "1080p", qualityRank = 3
                )
            )
        )
        val titles = LibraryLogic.titles(
            listOf(
                movie("The Hunters", 2023),
                movie("The Avengers", 2012)
            )
        )
        val found = LibraryLogic.apply(
            titles, LibraryFilters(), LibrarySort.RECENT, "huntar"
        )
        assertEquals(
            listOf("The Hunters"), found.map { it.title }
        )
        // Filters still apply to fuzzy results.
        val filteredOut = LibraryLogic.apply(
            titles,
            LibraryFilters(years = setOf(2012)),
            LibrarySort.RECENT,
            "huntar"
        )
        assertTrue(filteredOut.isEmpty())
    }

    @Test
    fun searchShowsGroupedSeriesOnce() {
        // v0.5.9: leading-number episodes in a show folder
        // group into one series, so search/suggestions show
        // "Zorro" once with all episodes, never one row per
        // episode. Search runs on grouped LibraryTitles.
        val folders = listOf("Anime", "Zorro")
        var nextId = 1L
        val entries = listOf(
            "40 - My Fair Lady Zorro.mkv",
            "34 - The Order To Kill Zorro.mkv",
            "13 - Little Zorro At Full Blast.mkv"
        ).map { name ->
            val parsed = FilenameParser.parse(name, folders)
            MediaEntry(
                id = nextId++,
                mediaKey = parsed.mediaKey,
                seriesKey = parsed.seriesKey,
                title = parsed.title,
                year = parsed.year,
                type = parsed.type,
                season = parsed.season,
                episode = parsed.episode,
                addedAt = nextId,
                sources = listOf(
                    Source(
                        id = nextId++, mediaId = 0, serverId = 1,
                        serverName = "Server",
                        path = "/Zorro/$name",
                        fileName = name, sizeBytes = 1000,
                        quality = "SD", qualityRank = 0
                    )
                ),
                episodeTitle = parsed.episodeTitle
            )
        }
        val titles = LibraryLogic.titles(entries)
        assertEquals(1, titles.size)
        assertTrue(titles.single().isSeries)
        assertEquals("Zorro", titles.single().title)
        assertEquals(3, titles.single().episodeCount)
        val ranked = SearchEngine.rank(
            titles, "zorro",
            titleOf = { it.title },
            yearOf = { it.year },
            yearEndOf = { it.yearEnd },
            addedAtOf = { it.addedAt }
        )
        assertEquals(
            listOf("Zorro"), ranked.map { it.item.title }
        )
    }
}
