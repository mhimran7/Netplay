package com.wistream.app

import com.wistream.app.data.CategoryLogic
import com.wistream.app.data.ThumbnailLogic
import com.wistream.app.ui.ResponsiveLogic
import com.wistream.app.data.CollectionLogic
import com.wistream.app.data.CollectionSection
import com.wistream.app.data.DownloadItem
import com.wistream.app.data.DownloadStatus
import com.wistream.app.data.HistoryEntry
import com.wistream.app.data.LibraryFilters
import com.wistream.app.data.LibraryLogic
import com.wistream.app.data.LibrarySort
import com.wistream.app.data.MediaCategory
import com.wistream.app.data.MediaEntry
import com.wistream.app.data.MediaType
import com.wistream.app.data.RecentSearches
import com.wistream.app.data.Source
import com.wistream.app.data.SwipeSeekLogic
import com.wistream.app.ui.CarouselLogic
import com.wistream.app.ui.edgeFadeStops
import com.wistream.app.ui.topFadeStops
import com.wistream.app.ui.featuredEdgeFade
import com.wistream.app.ui.fullBleedWidth
import com.wistream.app.ui.watchedAlpha
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.4.0 design logic: categories, Collection, recent searches. */
class DesignLogicTest {

    private var nextId = 1L

    private fun source() = Source(
        id = nextId++, mediaId = 0, serverId = 1,
        serverName = "Server", path = "/file.mkv",
        fileName = "file.mkv", sizeBytes = 1_000,
        quality = "1080p", qualityRank = 3
    )

    private fun episode(
        title: String,
        season: Int,
        episode: Int,
        category: MediaCategory = MediaCategory.NONE
    ) = MediaEntry(
        id = nextId++,
        mediaKey = "series|${title.lowercase()}|s${season}e$episode",
        seriesKey = "series|${title.lowercase()}",
        title = title, year = 2024, type = MediaType.EPISODE,
        season = season, episode = episode, addedAt = 100,
        sources = listOf(source()), category = category
    )

    private fun movie(
        title: String,
        category: MediaCategory = MediaCategory.NONE,
        addedAt: Long = 100
    ) = MediaEntry(
        id = nextId++,
        mediaKey = "movie|${title.lowercase()}|2024",
        seriesKey = null, title = title, year = 2024,
        type = MediaType.MOVIE, season = null, episode = null,
        addedAt = addedAt, sources = listOf(source()),
        category = category
    )

    private fun download(
        entry: MediaEntry?,
        title: String,
        streamId: Long = 0
    ) = DownloadItem(
        id = nextId++, mediaId = entry?.id ?: 0, sourceId = 0,
        title = title, fileName = "$title.mkv",
        localPath = "/tmp/$title.mkv", totalBytes = 1_000,
        downloadedBytes = 1_000, status = DownloadStatus.COMPLETED,
        streamId = streamId
    )

    @Test
    fun categoryFromFolderPath() {
        assertEquals(
            MediaCategory.ANIME,
            CategoryLogic.detect("/Anime/Sky Lantern/Season 1/ep.mkv")
        )
        assertEquals(
            MediaCategory.ANIME,
            CategoryLogic.detect("/Animation/Anime/Film/film.mkv")
        )
        assertEquals(
            MediaCategory.KDRAMA,
            CategoryLogic.detect("/K-Drama/Seoul Story/ep.mkv")
        )
        assertEquals(
            MediaCategory.KDRAMA,
            CategoryLogic.detect("/Korean Drama/Seoul Story/ep.mkv")
        )
        assertEquals(
            MediaCategory.CARTOON,
            CategoryLogic.detect("/Cartoon/Kids Show/ep.mkv")
        )
        assertEquals(
            MediaCategory.CARTOON,
            CategoryLogic.detect("/Animation/Moon Garden/film.mkv")
        )
        assertEquals(
            MediaCategory.NONE,
            CategoryLogic.detect("/Movies/Night Harbor/f.mkv")
        )
        assertEquals(
            MediaCategory.NONE,
            CategoryLogic.detect("/TV Series/Last Signal/S01/ep.mkv")
        )
    }

    @Test
    fun titleWordsNeverClassify() {
        // Screenshot 2026-12-23: live-action "Kids ..." movies
        // showed under the Cartoon chip.
        assertEquals(
            MediaCategory.NONE,
            CategoryLogic.detect(
                "/Movies/English/K/Kids In Love (2016)/" +
                    "Kids.In.Love.2016.720p.mkv"
            )
        )
        assertEquals(
            MediaCategory.NONE,
            CategoryLogic.detect(
                "/Movies/English/K/Kids Vs Monsters (2015)/" +
                    "Kids.Vs.Monsters.2015.720p.mkv"
            )
        )
        assertEquals(
            MediaCategory.NONE,
            CategoryLogic.detect(
                "/Movies/English/K/Kids (1995)/Kids.1995.480p.mkv"
            )
        )
        // "Kids Movies" is a family shelf, not cartoon proof.
        assertEquals(
            MediaCategory.NONE,
            CategoryLogic.detect(
                "/Kids Movies/Kids In Love (2016)/film.mkv"
            )
        )
        assertEquals(
            MediaCategory.NONE,
            CategoryLogic.detect("/Kids/Kids (1995)/film.mkv")
        )
        // Category word buried in a title folder.
        assertEquals(
            MediaCategory.NONE,
            CategoryLogic.detect("/Movies/Anime Girl (2020)/film.mkv")
        )
        assertEquals(
            MediaCategory.NONE,
            CategoryLogic.detect("/Movies/The Cartoon Hero/film.mkv")
        )
        assertEquals(
            MediaCategory.NONE,
            CategoryLogic.detect(
                "/Movies/Animation Studio Story/film.mkv"
            )
        )
        // A title literally named like a category, under Movies.
        assertEquals(
            MediaCategory.NONE,
            CategoryLogic.detect("/Movies/Cartoon/film.mkv")
        )
        // Korean Movies is not K-Drama.
        assertEquals(
            MediaCategory.NONE,
            CategoryLogic.detect(
                "/Korean Movies/Seoul Story (2024)/film.mkv"
            )
        )
    }

    @Test
    fun categoryShelvesClassify() {
        assertEquals(
            MediaCategory.CARTOON,
            CategoryLogic.detect(
                "/Cartoon Movies/Tom and Jerry (2021)/film.mkv"
            )
        )
        assertEquals(
            MediaCategory.CARTOON,
            CategoryLogic.detect("/Kids Cartoon/Tom and Jerry/ep.mkv")
        )
        assertEquals(
            MediaCategory.CARTOON,
            CategoryLogic.detect("/Bangla Cartoon/Meena/ep.mkv")
        )
        assertEquals(
            MediaCategory.CARTOON,
            CategoryLogic.detect("/Cartoon Bangla/Meena/ep.mkv")
        )
        assertEquals(
            MediaCategory.ANIME,
            CategoryLogic.detect("/Anime Movies/Spirited Away/f.mkv")
        )
        assertEquals(
            MediaCategory.ANIME,
            CategoryLogic.detect(
                "/Hindi Dubbed Anime/Naruto/Season 1/ep.mkv"
            )
        )
        assertEquals(
            MediaCategory.KDRAMA,
            CategoryLogic.detect("/KDrama/Seoul Story/ep.mkv")
        )
        assertEquals(
            MediaCategory.KDRAMA,
            CategoryLogic.detect("/Korean Series/Seoul Story/ep.mkv")
        )
        // File directly inside the category folder.
        assertEquals(
            MediaCategory.CARTOON,
            CategoryLogic.detect("/Cartoon/film.mkv")
        )
        // Percent-encoded shelf names still match.
        assertEquals(
            MediaCategory.KDRAMA,
            CategoryLogic.detect("/K%2DDrama/Seoul%20Story/ep.mkv")
        )
    }

    @Test
    fun nearestCategoryShelfWins() {
        assertEquals(
            MediaCategory.ANIME,
            CategoryLogic.detect("/Animation/Anime/Naruto/ep.mkv")
        )
        assertEquals(
            MediaCategory.CARTOON,
            CategoryLogic.detect("/Anime/Cartoon/Tom and Jerry/ep.mkv")
        )
        assertEquals(
            MediaCategory.CARTOON,
            CategoryLogic.detect(
                "/Anime/Animation Movies/Tom and Jerry/film.mkv"
            )
        )
    }

    @Test
    fun categoryVoteAcrossServers() {
        assertEquals(
            MediaCategory.NONE,
            CategoryLogic.detectFromPaths(
                listOf(
                    "/Movies/K/Kids In Love (2016)/film.mkv",
                    "/English Movies/Kids In Love/film.mkv"
                )
            )
        )
        // One server's plain shelf does not erase another's
        // category shelf.
        assertEquals(
            MediaCategory.ANIME,
            CategoryLogic.detectFromPaths(
                listOf(
                    "/Movies/Naruto/film.mkv",
                    "/Anime/Naruto/film.mkv"
                )
            )
        )
    }

    @Test
    fun categoryFilterMatchesTitles() {
        val library = listOf(
            movie("Night Harbor"),
            episode("Sky Lantern", 1, 1, MediaCategory.ANIME),
            episode("Seoul Story", 1, 1, MediaCategory.KDRAMA)
        )
        val titles = LibraryLogic.titles(library)
        val anime = LibraryLogic.apply(
            titles,
            LibraryFilters(category = MediaCategory.ANIME),
            LibrarySort.RECENT
        )
        assertEquals(listOf("Sky Lantern"), anime.map { it.title })
        assertEquals(MediaCategory.ANIME, anime.first().category)
        assertTrue(anime.first().detailLine.contains("Anime"))
    }

    @Test
    fun collectionGroupsFoldersBySection() {
        val ep1 = episode("The Orchard", 1, 1)
        val ep2 = episode("The Orchard", 1, 2)
        val film = movie("Night Harbor")
        val animeEp = episode(
            "Sky Lantern", 1, 1, MediaCategory.ANIME
        )
        val library = listOf(ep1, ep2, film, animeEp)
        val downloads = listOf(
            download(ep2, "The Orchard S01E02"),
            download(ep1, "The Orchard S01E01"),
            download(film, "Night Harbor"),
            download(animeEp, "Sky Lantern S01E01"),
            download(null, "Stream File", streamId = 7)
        )
        val groups = CollectionLogic.group(downloads, library)
        val sections = CollectionLogic.sections(groups)
        assertEquals(
            listOf(
                CollectionSection.SERIES,
                CollectionSection.MOVIES,
                CollectionSection.ANIME
            ),
            sections.map { it.first }
        )
        val orchard = groups.first { it.title == "The Orchard" }
        assertEquals(2, orchard.items.size)
        assertEquals("Season 1 · 2 episodes", orchard.detailLine)
        // Episodes sorted S01E01 before S01E02.
        assertEquals(
            "S01 E01",
            CollectionLogic.itemLabel(orchard.items[0], ep1)
        )
        val streamGroup = groups.first { it.title == "Stream File" }
        assertEquals(CollectionSection.MOVIES, streamGroup.section)
        assertEquals("1 file", streamGroup.detailLine)
    }

    @Test
    fun collectionSearchMatchesFolderAndFile() {
        val ep1 = episode("The Orchard", 1, 1)
        val film = movie("Night Harbor")
        val groups = CollectionLogic.group(
            listOf(
                download(ep1, "The Orchard S01E01"),
                download(film, "Night Harbor")
            ),
            listOf(ep1, film)
        )
        assertEquals(
            listOf("The Orchard"),
            CollectionLogic.search(groups, "orchard")
                .map { it.title }
        )
        assertEquals(
            1,
            CollectionLogic.search(groups, "harbor")
                .sumOf { it.items.size }
        )
        assertEquals(2, CollectionLogic.search(groups, "").size)
    }

    @Test
    fun watchedLabelsFromHistory() {
        val ep = episode("The Orchard", 1, 1)
        assertEquals(
            "new", CollectionLogic.watchedLabel(ep, null)
        )
        assertEquals(
            "48% watched",
            CollectionLogic.watchedLabel(
                ep,
                HistoryEntry(ep.id, 480_000, 1_000_000, 0, 0)
            )
        )
        assertEquals(
            "watched",
            CollectionLogic.watchedLabel(
                ep.copy(watched = true), null
            )
        )
    }

    @Test
    fun recentSearchesDedupeAndCap() {
        var list = emptyList<String>()
        list = RecentSearches.add(list, "night")
        list = RecentSearches.add(list, "orchard")
        list = RecentSearches.add(list, "Night")
        assertEquals(listOf("Night", "orchard"), list)
        assertEquals(list, RecentSearches.decode(
            RecentSearches.encode(list)
        ))
        repeat(15) { list = RecentSearches.add(list, "q$it") }
        assertEquals(RecentSearches.MAX, list.size)
        assertEquals(list, RecentSearches.add(list, "  "))
    }

    @Test
    fun featuredNewestTenCategoryAndTieBreak() {
        // 12 movies, addedAt 1..12: featured = newest 10 first.
        val entries = (1..12).map {
            movie("Film %02d".format(it), addedAt = it.toLong())
        } + movie(
            "Anime New", MediaCategory.ANIME, addedAt = 99
        )
        val titles = LibraryLogic.titles(entries)
        val featured = LibraryLogic.featured(
            titles, LibraryFilters(), limit = 10
        )
        assertEquals(10, featured.size)
        assertEquals("Anime New", featured.first().title)
        assertEquals("Film 12", featured[1].title)
        assertEquals("Film 04", featured.last().title)
        // Category filter: only that category, fewer than 10 ok.
        val animeOnly = LibraryLogic.featured(
            titles,
            LibraryFilters(category = MediaCategory.ANIME),
            limit = 10
        )
        assertEquals(listOf("Anime New"), animeOnly.map { it.title })
        // Equal addedAt: stable title order, no reshuffle.
        val tied = LibraryLogic.titles(
            listOf(
                movie("Beta", addedAt = 5),
                movie("Alpha", addedAt = 5),
                movie("Gamma", addedAt = 5)
            )
        )
        assertEquals(
            listOf("Alpha", "Beta", "Gamma"),
            LibraryLogic.featured(tied, LibraryFilters())
                .map { it.title }
        )
        assertTrue(
            LibraryLogic.featured(emptyList(), LibraryFilters())
                .isEmpty()
        )
    }

    @Test
    fun featuredCarouselLoopsBothDirections() {
        // 10 cards: virtual pages wrap last->first, first->last.
        val size = 10
        val start = CarouselLogic.startPage(size)
        assertEquals(Int.MAX_VALUE, CarouselLogic.virtualPageCount(size))
        assertEquals(0, CarouselLogic.realIndex(start, size))
        assertEquals(9, CarouselLogic.realIndex(start - 1, size))
        assertEquals(1, CarouselLogic.realIndex(start + 1, size))
        assertEquals(9, CarouselLogic.realIndex(start + 9, size))
        assertEquals(0, CarouselLogic.realIndex(start + 10, size))
        assertEquals(0, CarouselLogic.realIndex(start - 10, size))
        // Dots follow the real card after many loops.
        assertEquals(3, CarouselLogic.realIndex(start + 103, size))
        assertEquals(7, CarouselLogic.realIndex(start - 103, size))
        // Start sits mid-range: huge room both directions.
        assertTrue(start > 1_000_000)
        assertTrue(Int.MAX_VALUE - start > 1_000_000)
        // Single/no card does not loop.
        assertEquals(1, CarouselLogic.virtualPageCount(1))
        assertEquals(0, CarouselLogic.virtualPageCount(0))
        assertEquals(0, CarouselLogic.startPage(1))
        assertEquals(0, CarouselLogic.realIndex(0, 1))
        // Recentre only near a virtual edge, same real card.
        assertTrue(CarouselLogic.needsRecenter(0, size))
        assertEquals(
            0,
            CarouselLogic.realIndex(
                CarouselLogic.recenteredPage(0, size), size
            )
        )
        assertTrue(!CarouselLogic.needsRecenter(start, size))
    }

    @Test
    fun featuredCardIsNarrowPortraitWithDimmedSides() {
        // Centre card ~62% width, portrait; sides shrink+dim.
        assertTrue(
            CarouselLogic.CENTER_WIDTH_FRACTION in 0.60f..0.65f
        )
        // Exact 2:3 poster ratio so the full poster shows
        // uncropped in the featured card (v0.7.9).
        assertEquals(
            1.5f, CarouselLogic.CARD_HEIGHT_RATIO, 0.001f
        )
        assertEquals(1f, CarouselLogic.cardScale(0f), 0.001f)
        assertEquals(1f, CarouselLogic.cardAlpha(0f), 0.001f)
        assertTrue(CarouselLogic.cardScale(1f) < 0.92f)
        assertTrue(CarouselLogic.cardScale(-1f) < 0.92f)
        assertEquals(0.72f, CarouselLogic.cardAlpha(1f), 0.001f)
        assertEquals(0.72f, CarouselLogic.cardAlpha(-1f), 0.001f)
        // Halfway is between centre and side values.
        assertTrue(
            CarouselLogic.cardAlpha(0.5f) in
                CarouselLogic.cardAlpha(1f)..1f
        )
    }

    @Test
    fun featuredCarouselAutoAdvancesEvery4Seconds() {
        assertEquals(4_000L, CarouselLogic.AUTO_ADVANCE_MS)
        // Next page wraps last -> first through the loop.
        val size = 10
        val start = CarouselLogic.startPage(size)
        assertEquals(
            0,
            CarouselLogic.realIndex(
                CarouselLogic.nextPage(start + 9), size
            )
        )
        assertEquals(
            1,
            CarouselLogic.realIndex(
                CarouselLogic.nextPage(start), size
            )
        )
        // Only with 2+ cards and no finger on the carousel.
        assertTrue(CarouselLogic.shouldAutoAdvance(10, false))
        assertTrue(!CarouselLogic.shouldAutoAdvance(10, true))
        assertTrue(!CarouselLogic.shouldAutoAdvance(1, false))
        assertTrue(!CarouselLogic.shouldAutoAdvance(0, false))
    }

    @Test
    fun featuredCardCentresWithEqualPeekAndSettles() {
        // Active card dead centre: padding is half the
        // leftover width, identical both sides, so each
        // neighbour peeks in by the same amount.
        val viewport = 393f
        val card = (viewport - 32f) *
            CarouselLogic.CENTER_WIDTH_FRACTION
        val pad = CarouselLogic.sidePadding(viewport, card)
        assertEquals((viewport - card) / 2f, pad, 0.001f)
        assertEquals(viewport, pad + card + pad, 0.001f)
        assertEquals(
            pad - CarouselLogic.PAGE_SPACING_DP,
            CarouselLogic.peekWidth(viewport, card), 0.001f
        )
        assertTrue(CarouselLogic.peekWidth(viewport, card) > 0f)
        // A card wider than the viewport never pads negative.
        assertEquals(
            0f, CarouselLogic.sidePadding(300f, 320f), 0.001f
        )
        // Resting between pages must settle; on-page or
        // mid-scroll must not be fought.
        assertTrue(CarouselLogic.needsSettle(0.3f, false))
        assertTrue(CarouselLogic.needsSettle(-0.3f, false))
        assertTrue(!CarouselLogic.needsSettle(0f, false))
        assertTrue(!CarouselLogic.needsSettle(0.3f, true))
        // Auto-advance only after a full quiet interval
        // since the last page change / touch release.
        assertTrue(!CarouselLogic.autoAdvanceDue(3_999L, 0L))
        assertTrue(CarouselLogic.autoAdvanceDue(4_000L, 0L))
        assertTrue(!CarouselLogic.autoAdvanceDue(5_000L, 2_000L))
    }

    @Test
    fun edgeFadeOnlyWhereMoreContent() {
        // At rest start: left solid (first chip untouched),
        // right fades because more chips wait that way.
        val start = edgeFadeStops(false, true, 0.08f)
        assertEquals(0f to 1f, start.first())
        assertEquals(1f to 0f, start.last())
        // Scrolled to end: left fades, right solid.
        val end = edgeFadeStops(true, false, 0.08f)
        assertEquals(0f to 0f, end.first())
        assertEquals(1f to 1f, end.last())
        // Everything fits: no fade either side.
        val fits = edgeFadeStops(false, false, 0.08f)
        assertTrue(fits.all { it.second == 1f })
        // Middle is always fully solid.
        val mid = edgeFadeStops(true, true, 0.08f)
        assertEquals(1f, mid[1].second)
        assertEquals(1f, mid[2].second)
    }
    @Test
    fun topFadeOnlyWhenScrolledUnderCategoryRow() {
        // At rest: top solid, Featured untouched.
        assertTrue(topFadeStops(false, 0.03f).all { it.second == 1f })
        // Scrolled: top dissolves, rest solid.
        val scrolled = topFadeStops(true, 0.03f)
        assertEquals(0f to 0f, scrolled.first())
        assertEquals(1f, scrolled[1].second)
        assertEquals(1f to 1f, scrolled.last())
    }
    @Test
    fun featuredPagerFadesBothSidesWhenLooping() {
        // Loop = more content both sides; one card = solid.
        assertEquals(true to true, featuredEdgeFade(10))
        assertEquals(true to true, featuredEdgeFade(2))
        assertEquals(false to false, featuredEdgeFade(1))
        assertEquals(false to false, featuredEdgeFade(0))
    }

    @Test
    fun fullBleedRowReachesScreenEdges() {
        // 16dp page padding each side: row widens by both,
        // contentPadding keeps first card at rest position.
        assertEquals(1080, fullBleedWidth(1080 - 96, 48))
        assertEquals(500, fullBleedWidth(500, 0))
    }

    @Test
    fun swipeSeekDeltaAndClamp() {
        // Half-width drag right = +60s, left = -60s.
        assertEquals(60_000L, SwipeSeekLogic.deltaMs(540f, 1080))
        assertEquals(-60_000L, SwipeSeekLogic.deltaMs(-540f, 1080))
        assertEquals(0L, SwipeSeekLogic.deltaMs(100f, 0))
        // Clamps at start and just before the end.
        assertEquals(0L, SwipeSeekLogic.targetMs(
            10_000, -1080f, 1080, 3_600_000))
        assertEquals(3_599_000L, SwipeSeekLogic.targetMs(
            3_590_000, 1080f, 1080, 3_600_000))
    }

    @Test
    fun watchedTreatmentDimsOnlyWatched() {
        // v0.7.77: movies get the episode watched treatment.
        assertEquals(0.55f, watchedAlpha(true))
        assertEquals(1f, watchedAlpha(false))
    }

    @Test
    fun responsiveColumnsByWidth() {
        assertEquals(3, ResponsiveLogic.posterColumns(360))
        assertEquals(4, ResponsiveLogic.posterColumns(700))
        assertEquals(6, ResponsiveLogic.posterColumns(1000))
        assertEquals(8, ResponsiveLogic.posterColumns(1400))
        assertEquals(2, ResponsiveLogic.continueColumns(360))
        assertEquals(4, ResponsiveLogic.continueColumns(1000))
        assertEquals(
            480,
            ThumbnailLogic.posterMaxDimension(128L * 1024 * 1024)
        )
        assertEquals(
            540,
            ThumbnailLogic.posterMaxDimension(512L * 1024 * 1024)
        )
    }
}
