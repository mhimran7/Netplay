package com.wistream.app

import com.wistream.app.data.FolderGrouping
import com.wistream.app.data.GroupItem
import com.wistream.app.data.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderGroupingTest {

    private fun item(server: Long, path: String) =
        GroupItem(server, path, path.substringAfterLast('/'))

    @Test
    fun zorroFolderGroupsLeadingNumberEpisodes() {
        val base = "/DHAKA-FLIX-10/Anime & Cartoon TV Series/" +
            "Anime-TV Series ◆ N — S/Zorro/"
        val result = FolderGrouping.group(
            listOf(
                item(1, base + "13 - Little Zorro At Full Blast.mkv"),
                item(1, base + "34 - The Order To Kill Zorro.mkv"),
                item(1, base + "40 - My Fair Lady Zorro.mkv")
            )
        )
        val episodes = result.values.sortedBy { it.episode }
        assertTrue(episodes.all { it.type == MediaType.EPISODE })
        assertEquals(listOf(13, 34, 40), episodes.map { it.episode })
        assertTrue(episodes.all { it.title == "Zorro" })
        assertEquals(1, episodes.map { it.seriesKey }.toSet().size)
        assertEquals(
            "My Fair Lady Zorro", episodes.last().episodeTitle
        )
    }

    @Test
    fun fansubFilesInShowFolderAreOneSeries() {
        val base = "/Anime/Jigoku Shoujo - Yoi No Togi/"
        val result = FolderGrouping.group(
            listOf(
                item(
                    1,
                    base + "HorribleSubs Jigoku Shoujo - " +
                        "Yoi No Togi - 09.mkv"
                ),
                item(
                    1,
                    base + "[Erai-raws] Jigoku Shoujo - " +
                        "Yoi No Togi - 10.mkv"
                ),
                item(1, base + "Jigoku Shoujo - Yoi No Togi - 09 1080p.mkv")
            )
        )
        val episodes = result.values
        assertTrue(episodes.all { it.type == MediaType.EPISODE })
        // Duplicate episode 9 = two sources of one episode row.
        assertEquals(
            2, episodes.map { it.mediaKey }.toSet().size
        )
        assertEquals(1, episodes.map { it.seriesKey }.toSet().size)
    }

    @Test
    fun seasonSubfolderWinsOverFilenameSeason() {
        val base = "/TV Series/Harbor Lights (TV Series 2011-2019)/"
        val result = FolderGrouping.group(
            listOf(
                item(1, base + "Season 1/Harbor.Lights.S02E01.mkv"),
                item(1, base + "Season 1/E02.mkv"),
                item(1, base + "Season 2/03.mkv"),
                item(1, base + "Season 2/Harbor Lights - 04.mkv")
            )
        )
        val episodes = result.values
            .sortedWith(compareBy({ it.season }, { it.episode }))
        assertEquals(
            listOf(1 to 1, 1 to 2, 2 to 3, 2 to 4),
            episodes.map { it.season to it.episode }
        )
        assertTrue(episodes.all { it.title == "Harbor Lights" })
        assertTrue(episodes.all { it.year == 2011 })
        assertTrue(episodes.all { it.yearEnd == 2019 })
    }

    @Test
    fun franchiseFolderMoviesDoNotMerge() {
        val base = "/English Movies/John Wick Collection/"
        val result = FolderGrouping.group(
            listOf(
                item(1, base + "John Wick (2014) 1080p.mkv"),
                item(1, base + "John Wick Chapter 2 (2017) 1080p.mkv"),
                item(1, base + "John Wick Chapter 3 (2019) 1080p.mkv"),
                item(1, base + "John Wick Chapter 4 (2023) 1080p.mkv")
            )
        )
        assertTrue(
            result.values.all { it.type == MediaType.MOVIE }
        )
        assertEquals(
            4, result.values.map { it.mediaKey }.toSet().size
        )
    }

    @Test
    fun movieQualityVariantsAreOneMovie() {
        val base = "/Animation Movies/Midnight Harbor (2026)/"
        val result = FolderGrouping.group(
            listOf(
                item(1, base + "Midnight Harbor 2026 720p.mkv"),
                item(1, base + "Midnight.Harbor.2026.1080p.mkv")
            )
        )
        assertTrue(
            result.values.all { it.type == MediaType.MOVIE }
        )
        assertEquals(
            1, result.values.map { it.mediaKey }.toSet().size
        )
    }

    @Test
    fun flatFilesFallBackToSiblingEvidence() {
        val result = FolderGrouping.group(
            listOf(
                item(1, "/Movies/Northern Lights - 01.mkv"),
                item(1, "/Movies/Northern Lights - 02.mkv"),
                item(1, "/Movies/Northern Lights - 03.mkv"),
                item(1, "/Movies/John Wick - 4.mkv")
            )
        )
        val series = result.values.filter {
            it.type == MediaType.EPISODE
        }
        assertEquals(3, series.size)
        assertEquals(
            listOf(1, 2, 3),
            series.mapNotNull { it.episode }.sorted()
        )
        val movie = result.values.single {
            it.type == MediaType.MOVIE
        }
        assertTrue(movie.title.contains("John Wick"))
    }

    @Test
    fun crossServerSameShowMergesUnknownYearJoins() {
        val result = FolderGrouping.group(
            listOf(
                item(
                    1,
                    "/TV Series/Zorro (TV Series 1990-1993)/" +
                        "Season 1/E01.mkv"
                ),
                item(2, "/Anime/Zorro/02 - Second.mkv"),
                item(2, "/Anime/Zorro/01 - First.mkv")
            )
        )
        val episodes = result.values
        assertEquals(1, episodes.map { it.seriesKey }.toSet().size)
        assertTrue(episodes.all { it.year == 1990 })
        // Same episode on two servers = one row, two sources.
        assertEquals(
            2, episodes.map { it.mediaKey }.toSet().size
        )
    }

    @Test
    fun sameTitleDifferentYearsStaySeparate() {
        val result = FolderGrouping.group(
            listOf(
                item(
                    1,
                    "/TV Series/Harbor (TV Series 2011-2013)/" +
                        "Season 1/E01.mkv"
                ),
                item(
                    2,
                    "/TV Series/Harbor (TV Series 2024-)/" +
                        "Season 1/E01.mkv"
                )
            )
        )
        assertEquals(
            2, result.values.map { it.seriesKey }.toSet().size
        )
    }

    @Test
    fun messyGenericNamesInSeriesFolderStillGroup() {
        val base = "/Anime-TV Series/Peace Maker Kurogane/"
        val result = FolderGrouping.group(
            listOf(
                item(1, base + "AHQ Peace Maker Kurogane - 01.mkv"),
                item(1, base + "02.mkv"),
                item(1, base + "episode three.mkv")
            )
        )
        val episodes = result.values.sortedBy { it.episode }
        assertTrue(episodes.all { it.type == MediaType.EPISODE })
        assertEquals(listOf(1, 2, 3), episodes.map { it.episode })
        assertTrue(
            episodes.all { it.title == "Peace Maker Kurogane" }
        )
    }

    @Test
    fun yearLedFilmographyKeepsPlaylistWithoutYearEpisodes() {
        // Hitchcock filmography: "1928 - Champagne" etc.
        // Year is never the episode number (no S01E1928);
        // the collection stays one playlist, sequential
        // slots in year order, labelled year + title.
        val base = "/Movies/Alfred Hitchcock-Complete " +
            "Filmography/"
        val result = FolderGrouping.group(
            listOf(
                item(1, base + "1928 - Champagne.avi"),
                item(1, base + "1925 - The Pleasure Garden.avi"),
                item(1, base + "1929 - Blackmail.avi"),
                item(1, base + "1930 - Juno And The Paycock.avi")
            )
        )
        val episodes = result.values.sortedBy { it.episode }
        assertTrue(episodes.all { it.type == MediaType.EPISODE })
        assertEquals(listOf(1, 2, 3, 4), episodes.map { it.episode })
        assertEquals(
            listOf(
                "1925 \u00b7 The Pleasure Garden",
                "1928 \u00b7 Champagne",
                "1929 \u00b7 Blackmail",
                "1930 \u00b7 Juno And The Paycock"
            ),
            episodes.map { it.episodeTitle }
        )
        assertEquals(1, episodes.map { it.seriesKey }.toSet().size)
        assertTrue(
            episodes.none { (it.episode ?: 0) in 1900..2099 }
        )
    }
}
