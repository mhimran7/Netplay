package com.wistream.app

import com.wistream.app.data.FilenameParser
import com.wistream.app.data.LibraryFilter
import com.wistream.app.data.LibraryFilters
import com.wistream.app.data.LibraryLogic
import com.wistream.app.data.LibrarySort
import com.wistream.app.data.MediaEntry
import com.wistream.app.data.MediaCategory
import com.wistream.app.data.MediaType
import com.wistream.app.data.QualityMode
import com.wistream.app.data.SourceCandidate
import com.wistream.app.data.SourceOrdering
import com.wistream.app.data.WatchedFilter
import com.wistream.app.data.Source
import com.wistream.app.data.formatYearLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {

    private var nextId = 1L

    private fun source(
        quality: String = "720p",
        rank: Int = 2,
        serverId: Long = 1,
        serverName: String = "Server"
    ) = Source(
        id = nextId++,
        mediaId = 0,
        serverId = serverId,
        serverName = serverName,
        path = "/file.mkv",
        fileName = "file.mkv",
        sizeBytes = 1_000_000,
        quality = quality,
        qualityRank = rank
    )

    private fun episode(
        title: String,
        season: Int,
        episode: Int,
        year: Int? = 2018,
        yearEnd: Int? = 2024,
        addedAt: Long = 100,
        withSource: Boolean = true
    ) = MediaEntry(
        id = nextId++,
        mediaKey = "series|${title.lowercase()}|s${season}e$episode",
        seriesKey = "series|${title.lowercase()}",
        title = title,
        year = year,
        yearEnd = yearEnd,
        type = MediaType.EPISODE,
        season = season,
        episode = episode,
        addedAt = addedAt,
        sources = if (withSource) listOf(source()) else emptyList()
    )

    private fun movie(
        title: String,
        year: Int?,
        addedAt: Long = 100,
        sources: List<Source>? = null
    ) = MediaEntry(
        id = nextId++,
        mediaKey = "movie|${title.lowercase()}|${year ?: 0}",
        seriesKey = null,
        title = title,
        year = year,
        type = MediaType.MOVIE,
        season = null,
        episode = null,
        addedAt = addedAt,
        sources = sources ?: listOf(source("1080p", 3))
    )

    @Test
    fun seasonChipsAndHeaderCountsAgree() {
        // 6 seasons, but season 6 has no playable episode: it must
        // be neither counted nor chipped.
        val episodes = (1..5).flatMap { season ->
            (1..3).map { ep -> episode("Harbor Lights", season, ep) }
        } + episode("Harbor Lights", 6, 1, withSource = false)
        val seasons = LibraryLogic.seasonsOf(episodes)
        assertEquals(listOf(1, 2, 3, 4, 5), seasons.map { it.first })
        assertEquals(15, seasons.sumOf { it.second.size })
        val title = LibraryLogic.titles(episodes).single()
        assertEquals(seasons.size, title.seasonCount)
        assertEquals(15, title.episodeCount)
    }

    @Test
    fun totalsCountDeduplicatedTitles() {
        val library = listOf(
            movie("Alpha", 2020),
            movie("Beta", 2021),
            episode("Harbor Lights", 1, 1),
            episode("Harbor Lights", 1, 2),
            episode("Harbor Lights", 2, 1),
            episode("Northern Lights", 1, 1)
        )
        assertEquals(2 to 2, LibraryLogic.totals(library))
    }

    @Test
    fun filterAndSortAndSearchTogether() {
        val library = listOf(
            movie("Zulu Harbor", 2024, addedAt = 10),
            movie("Alpha Harbor", 1999, addedAt = 30),
            movie("No Year", null, addedAt = 20),
            episode("Harbor Lights", 1, 1, addedAt = 40)
        )
        val titles = LibraryLogic.titles(library)

        val moviesOnly = LibraryLogic.apply(
            titles, LibraryFilter.MOVIES, LibrarySort.AZ
        )
        assertEquals(
            listOf("Alpha Harbor", "No Year", "Zulu Harbor"),
            moviesOnly.map { it.title }
        )

        val byYear = LibraryLogic.apply(
            titles, LibraryFilter.ALL, LibrarySort.YEAR
        )
        // Newest first, unknown year last.
        assertEquals("Zulu Harbor", byYear.first().title)
        assertEquals("No Year", byYear.last().title)

        val recent = LibraryLogic.apply(
            titles, LibraryFilter.ALL, LibrarySort.RECENT
        )
        assertEquals("Harbor Lights", recent.first().title)

        val searched = LibraryLogic.apply(
            titles, LibraryFilter.SERIES, LibrarySort.AZ, "harbor"
        )
        assertEquals(listOf("Harbor Lights"), searched.map { it.title })
        assertTrue(
            LibraryLogic.apply(
                titles, LibraryFilter.MOVIES, LibrarySort.AZ, "lights"
            ).isEmpty()
        )
    }

    @Test
    fun yearRangeFromSeriesFolder() {
        val ranged = FilenameParser.parse(
            "Harbor Lights S01E01 720p.mkv",
            listOf(
                "TV-WEB-Series",
                "TV Series ◆ H — L",
                "Harbor Lights (TV Series 2018–2024) 720p",
                "Season 1"
            )
        )
        assertEquals(2018, ranged.year)
        assertEquals(2024, ranged.yearEnd)
        assertEquals(false, ranged.yearOngoing)
        assertEquals(
            "2018–2024",
            formatYearLabel(ranged.year, ranged.yearEnd, ranged.yearOngoing)
        )

        val ongoing = FilenameParser.parse(
            "E01.mkv",
            listOf("Harbor Lights (TV Series 2021–) 720p", "Season 1")
        )
        assertEquals(2021, ongoing.year)
        assertNull(ongoing.yearEnd)
        assertEquals(true, ongoing.yearOngoing)
        assertEquals(
            "2021–",
            formatYearLabel(ongoing.year, ongoing.yearEnd, ongoing.yearOngoing)
        )

        val single = FilenameParser.parse(
            "E01.mkv",
            listOf("Harbor Lights (TV Mini Series 2019)", "Season 1")
        )
        assertEquals(2019, single.year)
        assertNull(single.yearEnd)
        assertEquals(
            "2019",
            formatYearLabel(single.year, single.yearEnd, single.yearOngoing)
        )
        assertNull(formatYearLabel(null, null, false))
    }

    @Test
    fun detailLineShowsYearSeasonsQuality() {
        val episodes = (1..2).map { episode("Harbor Lights", 1, it) }
        val title = LibraryLogic.titles(episodes).single()
        assertEquals(
            "2018–2024 · Series · 1 season · 2 episodes · 720p",
            title.detailLine
        )
    }

    @Test
    fun specificYearMatchesSeriesRangeAndExcludesUnknown() {
        val library = listOf(
            movie("Alpha", 2020),
            movie("Beta", 2021),
            movie("No Year", null),
            episode("Harbor Lights", 1, 1, year = 2018, yearEnd = 2024)
        )
        val titles = LibraryLogic.titles(library)
        fun names(filters: LibraryFilters) = LibraryLogic.apply(
            titles, filters, LibrarySort.AZ
        ).map { it.title }

        // Specific year inside the series range matches the series.
        assertEquals(
            listOf("Alpha", "Harbor Lights"),
            names(LibraryFilters(years = setOf(2020)))
        )
        // Multiple specific years are OR-ed.
        assertEquals(
            listOf("Alpha", "Beta", "Harbor Lights"),
            names(LibraryFilters(years = setOf(2020, 2021)))
        )
        // Unknown year excluded only while a year filter is active.
        assertEquals(4, names(LibraryFilters()).size)
        assertTrue(
            "No Year" !in names(LibraryFilters(years = setOf(1999)))
        )
        // Range intersects the series span; bounds are inclusive.
        assertEquals(
            listOf("Beta", "Harbor Lights"),
            names(LibraryFilters(yearFrom = 2021, yearTo = 2021))
        )
        assertEquals(
            listOf("Harbor Lights"),
            names(LibraryFilters(yearFrom = 2022))
        )
        assertEquals(
            listOf("Alpha", "Harbor Lights"),
            names(LibraryFilters(yearTo = 2020))
        )
        // Specific years AND range both apply.
        assertEquals(
            listOf("Beta", "Harbor Lights"),
            names(
                LibraryFilters(
                    years = setOf(2020, 2021), yearFrom = 2021
                )
            )
        )
    }

    @Test
    fun qualityAndServerFiltersCombine() {
        val library = listOf(
            movie(
                "Alpha", 2020,
                sources = listOf(
                    source("720p", 2, serverId = 1, serverName = "ISP One"),
                    source("1080p", 3, serverId = 2, serverName = "ISP Two")
                )
            ),
            movie(
                "Beta", 2020,
                sources = listOf(
                    source("480p", 1, serverId = 2, serverName = "ISP Two")
                )
            ),
            episode("Harbor Lights", 1, 1, year = 2020, yearEnd = 2020)
        )
        val titles = LibraryLogic.titles(library)
        fun names(filters: LibraryFilters) = LibraryLogic.apply(
            titles, filters, LibrarySort.AZ
        ).map { it.title }

        // Any source with the quality matches.
        assertEquals(
            listOf("Alpha"),
            names(LibraryFilters(qualities = setOf("1080p")))
        )
        assertEquals(
            listOf("Alpha", "Harbor Lights"),
            names(LibraryFilters(qualities = setOf("720p")))
        )
        // Server filter matches any source on that server.
        assertEquals(
            listOf("Alpha", "Beta"),
            names(LibraryFilters(serverIds = setOf(2L)))
        )
        // All groups combine with AND, plus search text.
        assertEquals(
            listOf("Alpha"),
            names(
                LibraryFilters(
                    type = LibraryFilter.MOVIES,
                    years = setOf(2020),
                    qualities = setOf("720p"),
                    serverIds = setOf(2L)
                )
            )
        )
        assertEquals(
            listOf("Alpha"),
            LibraryLogic.apply(
                titles,
                LibraryFilters(serverIds = setOf(2L)),
                LibrarySort.AZ,
                "alpha"
            ).map { it.title }
        )
        // Options carry honest counts.
        assertEquals(
            listOf("1080p" to 1, "720p" to 2, "480p" to 1),
            LibraryLogic.availableQualities(titles)
        )
        assertEquals(
            listOf(
                Triple(1L, "ISP One", 2),
                Triple(2L, "ISP Two", 2)
            ),
            LibraryLogic.availableServers(titles)
        )
    }

    @Test
    fun availableYearsCountsSeriesRange() {
        val titles = LibraryLogic.titles(
            listOf(
                movie("Alpha", 2020),
                episode(
                    "Harbor Lights", 1, 1, year = 2018, yearEnd = 2020
                ),
                movie("No Year", null)
            )
        )
        assertEquals(
            listOf(2020 to 2, 2019 to 1, 2018 to 1),
            LibraryLogic.availableYears(titles, currentYear = 2026)
        )
    }

    @Test
    fun sortDirectionsUnknownYearLastBothWays() {
        val titles = LibraryLogic.titles(
            listOf(
                movie("Beta", 2021),
                movie("Alpha", 1999),
                movie("No Year", null)
            )
        )
        fun names(sort: LibrarySort) = LibraryLogic.apply(
            titles, LibraryFilters(), sort
        ).map { it.title }
        assertEquals(
            listOf("Alpha", "Beta", "No Year"), names(LibrarySort.AZ)
        )
        assertEquals(
            listOf("No Year", "Beta", "Alpha"), names(LibrarySort.ZA)
        )
        assertEquals(
            listOf("Beta", "Alpha", "No Year"), names(LibrarySort.YEAR)
        )
        assertEquals(
            listOf("Alpha", "Beta", "No Year"),
            names(LibrarySort.YEAR_OLD)
        )
        assertEquals(0, LibraryFilters().activeCount)
        assertEquals(
            4,
            LibraryFilters(
                type = LibraryFilter.SERIES,
                years = setOf(2020),
                qualities = setOf("720p"),
                serverIds = setOf(2L)
            ).activeCount
        )
    }

    @Test
    fun favoritesAndWatchedFilters() {
        val favMovie = movie("Fav", 2020).copy(
            favorite = true, watched = true
        )
        val plainMovie = movie("Plain", 2021)
        val favEpisode = episode("Show", 1, 1).copy(favorite = true)
        val watchedEpisode = episode("Show", 1, 2).copy(watched = true)
        val entries = listOf(
            favMovie, plainMovie, favEpisode, watchedEpisode
        )
        val titles = LibraryLogic.titles(entries)
        fun names(filters: LibraryFilters) = LibraryLogic.apply(
            titles, filters, LibrarySort.AZ
        ).map { it.title }
        assertEquals(
            listOf("Fav", "Show"),
            names(LibraryFilters(favoritesOnly = true))
        )
        // Series is watched only when every episode is watched.
        assertEquals(
            listOf("Fav"),
            names(LibraryFilters(watched = WatchedFilter.WATCHED))
        )
        assertEquals(
            listOf("Plain", "Show"),
            names(LibraryFilters(watched = WatchedFilter.UNWATCHED))
        )
        assertEquals(
            2,
            LibraryFilters(
                favoritesOnly = true,
                watched = WatchedFilter.WATCHED
            ).activeCount
        )
    }

    @Test
    fun qualityModeOrdering() {
        fun candidate(id: Long, rank: Int) = SourceCandidate(
            sourceId = id, serverId = 1, qualityRank = rank,
            sizeBytes = 1_000_000, serverSuccess = 0, serverFailure = 0
        )
        val candidates = listOf(
            candidate(1, 2), candidate(2, 4), candidate(3, 1)
        )
        assertEquals(
            listOf(2L, 1L, 3L),
            SourceOrdering.ordered(candidates, QualityMode.HIGHEST)
                .map { it.sourceId }
        )
        assertEquals(
            listOf(3L, 1L, 2L),
            SourceOrdering.ordered(candidates, QualityMode.LOWEST)
                .map { it.sourceId }
        )
        assertEquals(
            SourceOrdering.bestFirst(candidates).map { it.sourceId },
            SourceOrdering.ordered(candidates, QualityMode.AUTO)
                .map { it.sourceId }
        )
    }

    @Test
    fun serverRemovalSummaryCountsLeavingAndStaying() {
        val onlyHere = movie("Only Here", 2020)
        val anime = movie("Anime Film", 2021)
            .copy(category = MediaCategory.ANIME)
        val shared = movie(
            "Shared", 2022,
            sources = listOf(
                source(serverId = 1), source(serverId = 2)
            )
        )
        val eps = (1..3).map { episode("Show", 1, it) }
        val summary = LibraryLogic.serverRemovalSummary(
            listOf(onlyHere, anime, shared) + eps, serverId = 1
        )
        assertEquals(2, summary.leavingMovies)
        assertEquals(1, summary.leavingSeries)
        assertEquals(1, summary.leavingAnime)
        assertEquals(1, summary.stayingTitles)
        val message = summary.message()
        assertTrue(message.contains("2 movies and 1 series"))
        assertTrue(message.contains("1 anime"))
        assertTrue(message.contains("also on another server"))
        assertTrue(message.contains("Downloaded files stay"))

        val empty = LibraryLogic.serverRemovalSummary(
            listOf(onlyHere), serverId = 99
        )
        assertEquals(0, empty.leavingTitles)
        assertTrue(
            empty.message().contains("No movies or series")
        )
    }
}
