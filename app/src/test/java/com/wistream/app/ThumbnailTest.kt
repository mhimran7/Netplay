package com.wistream.app

import com.wistream.app.data.CrawlEntry
import com.wistream.app.data.CrawlTraversal
import com.wistream.app.data.CrawledFile
import com.wistream.app.data.KnownFiles
import com.wistream.app.data.KnownVideo
import com.wistream.app.data.MediaEntry
import com.wistream.app.data.MediaType
import com.wistream.app.data.PosterMatching
import com.wistream.app.data.PosterNames
import com.wistream.app.data.PosterRef
import com.wistream.app.data.ServerProtocol
import com.wistream.app.data.Source
import com.wistream.app.data.ThumbnailLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailTest {

    // ---- poster name detection ------------------------------------

    @Test
    fun posterNamesDetectedWithRank() {
        assertEquals(0, PosterNames.rankOf("poster.jpg"))
        assertEquals(0, PosterNames.rankOf("Poster.PNG"))
        assertEquals(1, PosterNames.rankOf("folder.jpg"))
        assertEquals(2, PosterNames.rankOf("cover.webp"))
        assertEquals(3, PosterNames.rankOf("backdrop.jpeg"))
        assertEquals(4, PosterNames.rankOf("fanart.jpg"))
        assertEquals(0, PosterNames.rankOf("Harbor Lights-poster.jpg"))
        assertEquals(0, PosterNames.rankOf("title_poster.png"))
    }

    @Test
    fun nonPostersRejected() {
        assertNull(PosterNames.rankOf("poster.mkv"))
        assertNull(PosterNames.rankOf("poster"))
        assertFalse(PosterNames.isPoster("cover.txt"))
    }

    @Test
    fun anyImageInTitleFolderIsPosterCandidate() {
        // Screenshot: a_AL_.jpg beside the movie file.
        assertEquals(PosterNames.GENERIC_RANK,
            PosterNames.rankOf("a_AL_.jpg"))
        assertTrue(PosterNames.isPosterCandidate(
            "/Movies/A Walk in the Clouds (1995)/a_AL_.jpg",
            508L * 1024
        ))
        // Tiny icons and thumbs/screenshot folders are skipped.
        assertFalse(PosterNames.isPosterCandidate(
            "/Movies/Title/icon.jpg", 2L * 1024
        ))
        assertFalse(PosterNames.isPosterCandidate(
            "/Movies/Title/thumbs/a_AL_.jpg", 508L * 1024
        ))
        val assigned = PosterMatching.assign(
            candidates = listOf(candidate(
                1, "walk",
                "/Movies/A Walk in the Clouds (1995)/film.mkv"
            )),
            posters = listOf(PosterRef(
                1, "/Movies/A Walk in the Clouds (1995)/a_AL_.jpg",
                "/Movies/A Walk in the Clouds (1995)",
                PosterNames.GENERIC_RANK, 508L * 1024
            ))
        )
        assertTrue(assigned[1]?.path?.endsWith("a_AL_.jpg") == true)
    }

    @Test
    fun namedBeatsGenericAndLargestGenericWins() {
        val dir = "/TV/Show"
        val assigned = PosterMatching.assign(
            candidates = listOf(
                candidate(1, "show", "$dir/Season 1/e1.mkv")
            ),
            posters = listOf(
                PosterRef(1, "$dir/small.jpg", dir, 9, 50_000),
                PosterRef(1, "$dir/big.jpg", dir, 9, 500_000)
            )
        )
        assertEquals("$dir/big.jpg", assigned[1]?.path)
        val named = PosterMatching.assign(
            candidates = listOf(
                candidate(1, "show", "$dir/Season 1/e1.mkv")
            ),
            posters = listOf(
                PosterRef(1, "$dir/big.jpg", dir, 9, 500_000),
                PosterRef(1, "$dir/poster.jpg", dir, 0, 20_000)
            )
        )
        assertEquals("$dir/poster.jpg", named[1]?.path)
    }

    @Test
    fun categoryImageNeedsTitleNameMatch() {
        val candidates = listOf(
            PosterMatching.Candidate(
                1, "a", 1,
                PosterMatching.candidateDirsOf("/Movies/film-a.mkv"),
                title = "Film A"
            ),
            PosterMatching.Candidate(
                2, "b", 1,
                PosterMatching.candidateDirsOf("/Movies/film-b.mkv"),
                title = "Film B"
            )
        )
        val generic = PosterMatching.assign(
            candidates,
            listOf(PosterRef(1, "/Movies/a_AL_.jpg", "/Movies", 9, 500_000))
        )
        assertTrue(generic.isEmpty())
        val matched = PosterMatching.assign(
            candidates,
            listOf(PosterRef(1, "/Movies/Film B.jpg", "/Movies", 9, 500_000))
        )
        assertEquals("/Movies/Film B.jpg", matched[2]?.path)
        assertNull(matched[1])
    }

    // ---- poster-to-title matching ---------------------------------

    private fun candidate(
        entryId: Long,
        titleKey: String,
        path: String,
        serverId: Long = 1
    ) = PosterMatching.Candidate(
        entryId = entryId,
        titleKey = titleKey,
        serverId = serverId,
        dirs = PosterMatching.candidateDirsOf(path)
    )

    @Test
    fun posterInTitleFolderAttaches() {
        val assigned = PosterMatching.assign(
            candidates = listOf(
                candidate(1, "movie-a", "/Movies/Harbor Lights (2020)/film.mkv")
            ),
            posters = listOf(
                PosterRef(1, "/Movies/Harbor Lights (2020)/poster.jpg",
                    "/Movies/Harbor Lights (2020)", 0)
            )
        )
        assertEquals(
            "/Movies/Harbor Lights (2020)/poster.jpg",
            assigned[1]?.path
        )
    }

    @Test
    fun seriesRootPosterAttachesToAllEpisodes() {
        val assigned = PosterMatching.assign(
            candidates = listOf(
                candidate(1, "show", "/TV/Show/Season 1/e1.mkv"),
                candidate(2, "show", "/TV/Show/Season 2/e1.mkv")
            ),
            posters = listOf(
                PosterRef(1, "/TV/Show/poster.jpg", "/TV/Show", 0)
            )
        )
        assertEquals(2, assigned.size)
    }

    @Test
    fun sharedCategoryPosterAttachesToNone() {
        val assigned = PosterMatching.assign(
            candidates = listOf(
                candidate(1, "movie-a", "/Movies/film-a.mkv"),
                candidate(2, "movie-b", "/Movies/film-b.mkv")
            ),
            posters = listOf(
                PosterRef(1, "/Movies/poster.jpg", "/Movies", 0)
            )
        )
        assertTrue(assigned.isEmpty())
    }

    @Test
    fun namedPosterBeatsCloserGenericRank() {
        val assigned = PosterMatching.assign(
            candidates = listOf(
                candidate(1, "show", "/TV/Show/Season 1/e1.mkv")
            ),
            posters = listOf(
                PosterRef(1, "/TV/Show/poster.jpg", "/TV/Show", 0),
                PosterRef(1, "/TV/Show/Season 1/fanart.jpg",
                    "/TV/Show/Season 1", 4),
                PosterRef(1, "/TV/Show/Season 1/cover.jpg",
                    "/TV/Show/Season 1", 2)
            )
        )
        assertEquals("/TV/Show/poster.jpg", assigned[1]?.path)
    }

    // ---- cache key / trim / backoff ------------------------------

    private fun source(
        path: String,
        size: Long,
        protocol: ServerProtocol = ServerProtocol.HTTP,
        rank: Int = 2
    ) = Source(
        id = 1, mediaId = 1, serverId = 1, serverName = "S",
        path = path, fileName = path.substringAfterLast('/'),
        sizeBytes = size, quality = "720p", qualityRank = rank,
        serverProtocol = protocol
    )

    private fun entry(
        poster: PosterRef? = null,
        sources: List<Source> = listOf(source("/a/film.mkv", 1000))
    ) = MediaEntry(
        id = 1, mediaKey = "movie-a", seriesKey = null,
        title = "A", year = 2020, type = MediaType.MOVIE,
        season = null, episode = null, addedAt = 0,
        sources = sources, poster = poster
    )

    @Test
    fun cacheKeyStableAndPosterChangesIt() {
        val noPoster = ThumbnailLogic.cacheKey(entry())
        assertEquals(noPoster, ThumbnailLogic.cacheKey(entry()))
        val withPoster = ThumbnailLogic.cacheKey(
            entry(poster = PosterRef(1, "/a/poster.jpg", "/a", 0))
        )
        assertNotEquals(noPoster, withPoster)
    }

    @Test
    fun trimSelectionDeletesOldestFirstKeepsNew() {
        val files = listOf(
            ThumbnailLogic.CacheFile("old.jpg", 50, 1),
            ThumbnailLogic.CacheFile("mid.jpg", 50, 2),
            ThumbnailLogic.CacheFile("new.jpg", 50, 3)
        )
        assertEquals(
            listOf("old.jpg"),
            ThumbnailLogic.trimSelection(files, 100, keepName = "new.jpg")
        )
        assertTrue(
            ThumbnailLogic.trimSelection(files, 200).isEmpty()
        )
        // Keep-file is never deleted even when oldest.
        assertEquals(
            listOf("mid.jpg", "new.jpg"),
            ThumbnailLogic.trimSelection(files, 50, keepName = "old.jpg")
        )
    }

    @Test
    fun cacheSizeAndTrimIgnoreLegacyTempFiles() {
        val files = listOf(
            ThumbnailLogic.CacheFile("old.jpg", 50, 1),
            ThumbnailLogic.CacheFile("new.jpg", 50, 2),
            // Legacy frame-grab temp from a pre-v0.6.2 build.
            ThumbnailLogic.CacheFile("head-1.tmp", 1_800_000_000, 0)
        )
        assertEquals(100, ThumbnailLogic.cacheSizeBytes(files))
        assertEquals(
            listOf("old.jpg"),
            ThumbnailLogic.trimSelection(files, 50, keepName = "new.jpg")
        )
        assertFalse(ThumbnailLogic.isThumbnailCacheFile("head-1.tmp"))
        assertTrue(ThumbnailLogic.isThumbnailCacheFile("cover.JPG"))
    }

    @Test
    fun diskDimensionsFitPosterWithoutUpscaling() {
        assertEquals(
            360 to 540,
            ThumbnailLogic.scaledDimensions(720, 1080)
        )
        assertEquals(
            360 to 202,
            ThumbnailLogic.scaledDimensions(1280, 720)
        )
        assertEquals(
            300 to 450,
            ThumbnailLogic.scaledDimensions(300, 450)
        )
        assertEquals(
            180 to 540,
            ThumbnailLogic.scaledDimensions(240, 720)
        )
    }

    @Test
    fun failureBackoffGrowsAndCaps() {
        assertEquals(15_000, ThumbnailLogic.failureBackoffMs(1))
        assertTrue(
            ThumbnailLogic.failureBackoffMs(2) >
                ThumbnailLogic.failureBackoffMs(1)
        )
        assertEquals(
            ThumbnailLogic.failureBackoffMs(4),
            ThumbnailLogic.failureBackoffMs(99)
        )
    }

    @Test
    fun uiRetryIsBounded() {
        assertEquals(16_000L, ThumbnailLogic.uiRetryDelayMs(0))
        assertNull(ThumbnailLogic.uiRetryDelayMs(3))
    }

    // ---- incremental rescan -----------------------------------------

    private fun traverse(
        tree: Map<String, List<CrawlEntry>>,
        known: KnownFiles
    ): Pair<List<CrawledFile>, com.wistream.app.data.CrawlOutcome> {
        val files = mutableListOf<CrawledFile>()
        val outcome = CrawlTraversal.traverse(
            basePath = "/",
            normalizeDir = { it.trimEnd('/').ifEmpty { "/" } },
            fetch = { dir -> tree[dir.path] },
            onProgress = {},
            onBatch = { files.addAll(it) },
            known = known
        )
        return files to outcome
    }

    private fun fileEntry(path: String, size: Long) = CrawlEntry(
        name = path.substringAfterLast('/'),
        path = path,
        isDirectory = false,
        sizeBytes = size
    )

    // Poster size is realistic (> PosterNames.MIN_POSTER_BYTES):
    // images under 10 KB are icons/spacers and are skipped by design.
    private val tree = mapOf(
        "/" to listOf(
            CrawlEntry("Movies", "/Movies", true, 0)
        ),
        "/Movies" to listOf(
            fileEntry("/Movies/Harbor Lights 2020 720p.mkv", 1000),
            fileEntry("/Movies/Harbor Lights 2020 720p.srt", 10),
            fileEntry("/Movies/poster.jpg", 50_000)
        )
    )

    private val knownAll = KnownFiles(
        videos = mapOf(
            "/Movies/Harbor Lights 2020 720p.mkv" to KnownVideo(
                sizeBytes = 1000, mediaKey = "harbor",
                seriesKey = null, isEpisode = false
            )
        ),
        subtitles = setOf("/Movies/Harbor Lights 2020 720p.srt"),
        posters = setOf("/Movies/poster.jpg")
    )

    @Test
    fun unchangedRescanInsertsNothing() {
        val (files, outcome) = traverse(tree, knownAll)
        assertTrue(files.isEmpty())
        assertEquals(3, outcome.verifiedCount)
        assertEquals(0, outcome.newCount)
        assertEquals(1, outcome.videoCount)
        assertEquals(1, outcome.movieCount)
        assertEquals(
            setOf("/Movies/Harbor Lights 2020 720p.mkv"),
            outcome.seenVideoPaths
        )
    }

    @Test
    fun newFileInsertsOnlyItself() {
        val bigger = tree + ("/Movies" to (tree.getValue("/Movies") +
            fileEntry("/Movies/Quiet Vale 2021 720p.mkv", 2000)))
        val (files, outcome) = traverse(bigger, knownAll)
        assertEquals(1, files.size)
        assertEquals("Quiet Vale 2021 720p.mkv", files.first().fileName)
        assertEquals(3, outcome.verifiedCount)
        assertEquals(1, outcome.newCount)
    }

    @Test
    fun sizeChangedFileUpdates() {
        val changed = mapOf(
            "/" to tree.getValue("/"),
            "/Movies" to listOf(
                fileEntry("/Movies/Harbor Lights 2020 720p.mkv", 1500),
                fileEntry("/Movies/Harbor Lights 2020 720p.srt", 10),
                fileEntry("/Movies/poster.jpg", 50_000)
            )
        )
        val (files, outcome) = traverse(changed, knownAll)
        assertEquals(1, files.size)
        assertEquals(1500, files.first().sizeBytes)
        assertEquals(1, outcome.newCount)
        assertEquals(2, outcome.verifiedCount)
    }

    @Test
    fun vanishedFileAbsentFromSeenPaths() {
        // Removal itself happens in Db.removeStaleSources, which
        // Repository only calls after a complete scan; here the
        // contract is that the vanished path is not "seen".
        val shrunk = mapOf(
            "/" to tree.getValue("/"),
            "/Movies" to listOf(
                fileEntry("/Movies/Harbor Lights 2020 720p.srt", 10)
            )
        )
        val (_, outcome) = traverse(shrunk, knownAll)
        assertFalse(outcome.incomplete)
        assertTrue(outcome.seenVideoPaths.isEmpty())
        assertEquals(1, outcome.verifiedCount)
    }

    @Test
    fun firstScanCountsEverythingNew() {
        val (files, outcome) = traverse(tree, KnownFiles.EMPTY)
        assertEquals(3, files.size)
        assertEquals(0, outcome.verifiedCount)
        assertEquals(3, outcome.newCount)
        assertTrue(files.any { it.isPoster })
    }

    @Test
    fun preloadSkipsKnownHugePostersOnly() {
        // Unknown size (older index rows) still preloads; a
        // known multi-MB poster waits until it is on screen.
        assertTrue(ThumbnailLogic.shouldPreloadRemote(0))
        assertTrue(ThumbnailLogic.shouldPreloadRemote(500_000))
        assertTrue(
            ThumbnailLogic.shouldPreloadRemote(
                ThumbnailLogic.PRELOAD_MAX_POSTER_BYTES
            )
        )
        assertFalse(
            ThumbnailLogic.shouldPreloadRemote(
                ThumbnailLogic.PRELOAD_MAX_POSTER_BYTES + 1
            )
        )
        // Preload can never take every fetch slot.
        assertTrue(
            ThumbnailLogic.PRELOAD_MAX_CONCURRENT <
                ThumbnailLogic.MAX_CONCURRENT
        )
    }

    @Test
    fun cacheTouchAtMostDaily() {
        val day = ThumbnailLogic.CACHE_TOUCH_INTERVAL_MS
        assertFalse(ThumbnailLogic.shouldTouchCacheFile(1_000, 2_000))
        assertTrue(
            ThumbnailLogic.shouldTouchCacheFile(1_000, 1_000 + day)
        )
    }

    @Test
    fun memoryCacheScalesWithHeapAndClamps() {
        // Small heap: floor 48 MB. Flagship heap: ceiling
        // 160 MB so scroll passes never evict seen posters.
        // Mid heap: exactly 1/4.
        assertEquals(
            48 * 1024,
            ThumbnailLogic.memoryCacheKb(128L * 1024 * 1024)
        )
        assertEquals(
            128 * 1024,
            ThumbnailLogic.memoryCacheKb(512L * 1024 * 1024)
        )
        assertEquals(
            160 * 1024,
            ThumbnailLogic.memoryCacheKb(2L * 1024 * 1024 * 1024)
        )
    }
}
