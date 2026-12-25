package com.wistream.app

import com.wistream.app.data.FilenameParser
import com.wistream.app.data.MediaType
import com.wistream.app.data.SourceCandidate
import com.wistream.app.data.SourceOrdering
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserTest {

    @Test
    fun movieWithYearAndQuality() {
        val parsed = FilenameParser.parse(
            "Midnight.Harbor.2026.1080p.BluRay.x264.mkv"
        )
        assertEquals("Midnight Harbor", parsed.title)
        assertEquals(2026, parsed.year)
        assertEquals("1080p", parsed.quality)
        assertEquals(3, parsed.qualityRank)
        assertEquals(MediaType.MOVIE, parsed.type)
        assertNull(parsed.season)
        assertEquals("movie|midnight harbor|2026", parsed.mediaKey)
    }

    @Test
    fun sameMovieDifferentServersSameKey() {
        val a = FilenameParser.parse("Midnight Harbor (2026) 720p WEBRip.mp4")
        val b = FilenameParser.parse("Midnight.Harbor.2026.2160p.WEB-DL.mkv")
        assertEquals(a.mediaKey, b.mediaKey)
        assertEquals("4K", b.quality)
        assertEquals(5, b.qualityRank)
    }

    @Test
    fun episodeSeasonEpisode() {
        val parsed = FilenameParser.parse(
            "Northern.Lights.S02E05.1080p.WEB-DL.mkv"
        )
        assertEquals("Northern Lights", parsed.title)
        assertEquals(MediaType.EPISODE, parsed.type)
        assertEquals(2, parsed.season)
        assertEquals(5, parsed.episode)
        assertEquals("series|northern lights|s2e5", parsed.mediaKey)
        assertEquals("series|northern lights", parsed.seriesKey)
    }

    @Test
    fun episodeAltPattern() {
        val parsed = FilenameParser.parse("Northern Lights 1x05 720p.mkv")
        assertEquals(MediaType.EPISODE, parsed.type)
        assertEquals(1, parsed.season)
        assertEquals(5, parsed.episode)
    }

    @Test
    fun seriesFolderRange() {
        val parsed = FilenameParser.parse(
            "Breaking.Bad.S01E01.720p.mkv",
            listOf(
                "TV Series", "B",
                "Breaking Bad (TV Series 2008-2013)", "Season 1"
            )
        )
        assertEquals(MediaType.EPISODE, parsed.type)
        assertEquals("Breaking Bad", parsed.title)
        assertEquals(2008, parsed.year)
        assertEquals(2013, parsed.yearEnd)
        assertEquals(1, parsed.season)
        assertEquals(1, parsed.episode)
    }

    @Test
    fun episodeNumberingUnderCategoryShelf() {
        // Anime bare E-number, no Season folder.
        val anime = FilenameParser.parse(
            "Naruto E03 720p.mkv",
            listOf("Anime", "Naruto")
        )
        assertEquals(MediaType.EPISODE, anime.type)
        assertEquals("Naruto", anime.title)
        assertEquals(1, anime.season)
        assertEquals(3, anime.episode)
        // K-Drama "Episode N".
        val kdrama = FilenameParser.parse(
            "Seoul Story Episode 5.mkv",
            listOf("Korean Drama", "Seoul Story")
        )
        assertEquals(MediaType.EPISODE, kdrama.type)
        assertEquals(5, kdrama.episode)
        // Series shelf + bare number, title from folder.
        val bare = FilenameParser.parse(
            "03.mkv",
            listOf("TV Series", "Breaking Bad")
        )
        assertEquals(MediaType.EPISODE, bare.type)
        assertEquals("Breaking Bad", bare.title)
        assertEquals(3, bare.episode)
        assertEquals("series|breaking bad", bare.seriesKey)
    }

    @Test
    fun genericEpisodeNameTakesFolderTitle() {
        val a = FilenameParser.parse(
            "E01.mkv", listOf("TV Series", "Breaking Bad")
        )
        val b = FilenameParser.parse(
            "E01.mkv", listOf("TV Series", "Better Call Saul")
        )
        assertEquals("Breaking Bad", a.title)
        assertEquals("Better Call Saul", b.title)
        // Different shows never merge into one bogus series.
        assertTrue(a.seriesKey != b.seriesKey)
        val c = FilenameParser.parse(
            "Episode 3.mkv",
            listOf("Korean Drama", "Seoul Story")
        )
        assertEquals("Seoul Story", c.title)
        assertEquals(3, c.episode)
    }

    @Test
    fun seasonWordInFileName() {
        val parsed = FilenameParser.parse(
            "Seoul Story Season 2 Episode 3.mkv",
            listOf("Korean Drama", "Seoul Story")
        )
        assertEquals(MediaType.EPISODE, parsed.type)
        assertEquals(2, parsed.season)
        assertEquals(3, parsed.episode)
        assertEquals("Seoul Story", parsed.title)
    }

    @Test
    fun numberedMoviesStayMovies() {
        val kids = FilenameParser.parse(
            "Kids.1995.480p.mkv",
            listOf("Movies", "English", "K", "Kids (1995)")
        )
        assertEquals(MediaType.MOVIE, kids.type)
        assertEquals("Kids", kids.title)
        assertEquals(1995, kids.year)
        val part = FilenameParser.parse(
            "Harbor Lights Part 2 2024 720p.mkv",
            listOf("Movies", "Harbor Lights Part 2 (2024)")
        )
        assertEquals(MediaType.MOVIE, part.type)
        val bare = FilenameParser.parse(
            "300.2006.720p.mkv", listOf("Movies", "300 (2006)")
        )
        assertEquals(MediaType.MOVIE, bare.type)
        assertEquals("300", bare.title)
        // Bare-number file under a plain Movies shelf: movie.
        val plain = FilenameParser.parse(
            "300.mkv", listOf("Movies", "English")
        )
        assertEquals(MediaType.MOVIE, plain.type)
    }

    @Test
    fun fansubTrailingEpisode() {
        // Screenshot 2026-12-23: single episodes showed as
        // separate movies. Group prefix + trailing "- 09",
        // show title itself contains a dash.
        val a = FilenameParser.parse(
            "HorribleSubs Jigoku Shoujo - Yoi No Togi - 09.mkv",
            listOf("Animation Movies")
        )
        assertEquals(MediaType.EPISODE, a.type)
        assertEquals("Jigoku Shoujo - Yoi No Togi", a.title)
        assertEquals(1, a.season)
        assertEquals(9, a.episode)
        val b = FilenameParser.parse(
            "HorribleSubs Jigoku Shoujo - Yoi No Togi - 10.mkv",
            listOf("Animation Movies")
        )
        // Same series, different episode.
        assertEquals(a.seriesKey, b.seriesKey)
        assertTrue(a.mediaKey != b.mediaKey)
        // Bracket group + quality tag.
        val c = FilenameParser.parse(
            "[Erai-raws] Jigoku Shoujo - Yoi No Togi - 09 " +
                "[720p].mkv"
        )
        assertEquals(MediaType.EPISODE, c.type)
        assertEquals(9, c.episode)
        assertEquals(a.seriesKey, c.seriesKey)
        // Episode title after the number.
        val d = FilenameParser.parse(
            "AHQ Peace Maker Kurogane - 01 - Chapter One.mkv",
            listOf("Anime")
        )
        assertEquals(MediaType.EPISODE, d.type)
        assertEquals("Peace Maker Kurogane", d.title)
        assertEquals(1, d.episode)
        // v2 re-release and absolute numbering.
        val e = FilenameParser.parse(
            "[SubsPlease] Long Show - 105v2 (1080p).mkv"
        )
        assertEquals(MediaType.EPISODE, e.type)
        assertEquals(105, e.episode)
        // EP09 / #09 forms.
        assertEquals(
            9,
            FilenameParser.parse("Some Show EP09.mkv").episode
        )
        assertEquals(
            9,
            FilenameParser.parse("Some Show #09.mkv").episode
        )
    }

    @Test
    fun trailingNumberGuardrails() {
        // Lone numbered sequel under Movies stays a movie.
        val sequel = FilenameParser.parse(
            "John Wick - 4.mkv", listOf("Movies", "English")
        )
        assertEquals(MediaType.MOVIE, sequel.type)
        // Trailing year is never an episode.
        val year = FilenameParser.parse(
            "Harbor Lights - 2024.mkv", listOf("Anime")
        )
        assertEquals(MediaType.MOVIE, year.type)
        // No proof at all: plain trailing number is a movie
        // until sibling evidence promotes it.
        val lone = FilenameParser.parse(
            "Quiet Show - 09.mkv", listOf("Movies")
        )
        assertEquals(MediaType.MOVIE, lone.type)
        val candidate = FilenameParser.siblingCandidate(
            "Quiet Show - 09.mkv", listOf("Movies")
        )
        assertEquals(MediaType.EPISODE, candidate?.type)
        assertEquals(9, candidate?.episode)
        assertEquals("series|quiet show", candidate?.seriesKey)
        // Single-digit sequel never becomes a candidate.
        assertNull(
            FilenameParser.siblingCandidate(
                "John Wick - 4.mkv", listOf("Movies")
            )
        )
        // Already an episode: no candidate needed.
        assertNull(
            FilenameParser.siblingCandidate(
                "HorribleSubs Quiet Show - 09.mkv",
                listOf("Movies")
            )
        )
    }

    @Test
    fun leadingNumberEpisodeInShowFolder() {
        // Screenshot 2026-12-23 21:34: search "solo" showed
        // single Zorro episodes as separate titles. The
        // leading number is the episode, the show name is
        // the parent folder, the rest is the episode name.
        val folders = listOf(
            "Anime & Cartoon TV Series",
            "Anime-TV Series \u25c6 N \u2014 S",
            "Zorro"
        )
        val a = FilenameParser.parse(
            "40 - My Fair Lady Zorro.mkv", folders
        )
        assertEquals(MediaType.EPISODE, a.type)
        assertEquals("Zorro", a.title)
        assertEquals(1, a.season)
        assertEquals(40, a.episode)
        assertEquals("My Fair Lady Zorro", a.episodeTitle)
        assertEquals("series|zorro", a.seriesKey)
        val b = FilenameParser.parse(
            "34 - The Order To Kill Zorro.mkv", folders
        )
        val c = FilenameParser.parse(
            "13 - Little Zorro At Full Blast.mkv", folders
        )
        // One series, three episodes.
        assertEquals(a.seriesKey, b.seriesKey)
        assertEquals(a.seriesKey, c.seriesKey)
        assertTrue(a.mediaKey != b.mediaKey)
        // Three-digit absolute numbering.
        val d = FilenameParser.parse(
            "098 - Child Psychology.mkv",
            listOf("Anime", "Some Show")
        )
        assertEquals(MediaType.EPISODE, d.type)
        assertEquals(98, d.episode)
        assertEquals("Some Show", d.title)
        // Season folder above the file keeps its season.
        val e = FilenameParser.parse(
            "02. Second Episode.mkv",
            listOf("TV Series", "Harbor Lights", "Season 2")
        )
        assertEquals(MediaType.EPISODE, e.type)
        assertEquals("Harbor Lights", e.title)
        assertEquals(2, e.season)
        assertEquals(2, e.episode)
    }

    @Test
    fun leadingNumberGuardrails() {
        // Numbered movies: no separator, never episodes.
        for (name in listOf(
            "300.mkv", "1917.mkv", "12 Angry Men.mkv",
            "50 First Dates.mkv", "2001 A Space Odyssey.mkv"
        )) {
            assertEquals(
                name, MediaType.MOVIE,
                FilenameParser.parse(
                    name, listOf("Movies", "English")
                ).type
            )
        }
        // Separator but no series shelf: movie until sibling
        // evidence (3+ same show) promotes it.
        val lone = FilenameParser.parse(
            "40 - My Fair Lady Zorro.mkv",
            listOf("Downloads", "Zorro")
        )
        assertEquals(MediaType.MOVIE, lone.type)
        val candidate = FilenameParser.siblingCandidate(
            "40 - My Fair Lady Zorro.mkv",
            listOf("Downloads", "Zorro")
        )
        assertEquals(MediaType.EPISODE, candidate?.type)
        assertEquals("series|zorro", candidate?.seriesKey)
        assertEquals(40, candidate?.episode)
        // Year-like lead under a shelf: not an episode.
        val yearLead = FilenameParser.parse(
            "1917 - The Movie.mkv", listOf("Anime", "War Films")
        )
        assertEquals(MediaType.MOVIE, yearLead.type)
        // Filmography file: year + title, never episode.
        val filmography = FilenameParser.parse(
            "1928 - Champagne.avi",
            listOf("Movies", "Alfred Hitchcock Filmography")
        )
        assertEquals(MediaType.MOVIE, filmography.type)
        assertEquals("Champagne", filmography.title)
        assertEquals(1928, filmography.year)
        assertNull(
            FilenameParser.siblingCandidate(
                "1928 - Champagne.avi",
                listOf("Movies", "Alfred Hitchcock Filmography")
            )
        )
        // Normal SxxExx unchanged.
        val normal = FilenameParser.parse(
            "Harbor Lights S01E05.mkv", listOf("TV Series")
        )
        assertEquals(MediaType.EPISODE, normal.type)
        assertEquals(5, normal.episode)
        // Directly under a shelf with no show folder: the
        // server root must not become a show name.
        val noShow = FilenameParser.parse(
            "40 - Something.mkv", listOf("SERVER-ROOT", "Anime")
        )
        assertEquals(MediaType.MOVIE, noShow.type)
        assertNull(
            FilenameParser.siblingCandidate(
                "40 - Something.mkv",
                listOf("SERVER-ROOT", "Anime")
            )
        )
    }

    @Test
    fun plainNameNoMarkers() {
        val parsed = FilenameParser.parse("Monsoon City.mp4")
        assertEquals("Monsoon City", parsed.title)
        assertNull(parsed.year)
        assertEquals("SD", parsed.quality)
        assertEquals(MediaType.MOVIE, parsed.type)
    }

    @Test
    fun extensions() {
        assertTrue(FilenameParser.isVideo("a.MKV"))
        assertTrue(FilenameParser.isSubtitle("a.srt"))
        assertEquals("movie.name", FilenameParser.stemOf("movie.name.mkv"))
    }

    @Test
    fun normalizeForSearch() {
        assertEquals(
            "midnight harbor 2026",
            FilenameParser.normalize("Midnight-Harbor (2026)!")
        )
    }

    private fun candidate(
        id: Long,
        rank: Int,
        success: Int = 0,
        failure: Int = 0,
        size: Long = 1_000_000_000
    ) = SourceCandidate(id, id, rank, size, success, failure)

    @Test
    fun bestFirstPrefersQualityThenReliability() {
        val ordered = SourceOrdering.bestFirst(
            listOf(
                candidate(1, rank = 2, success = 10),
                candidate(2, rank = 3, success = 1, failure = 9),
                candidate(3, rank = 3, success = 9, failure = 1)
            )
        )
        assertEquals(listOf(3L, 2L, 1L), ordered.map { it.sourceId })
    }

    @Test
    fun fallbackPrefersSameQualityAndSkipsTried() {
        val failed = candidate(1, rank = 3)
        val all = listOf(
            failed,
            candidate(2, rank = 2),
            candidate(3, rank = 3),
            candidate(4, rank = 5)
        )
        val order = SourceOrdering.fallbackOrder(all, failed, setOf(1L))
        assertEquals(3L, order.first().sourceId)
        assertTrue(order.none { it.sourceId == 1L })
        assertEquals(3, order.size)
    }
}
