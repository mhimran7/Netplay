package com.wistream.app

import com.wistream.app.data.CrawlEntry
import com.wistream.app.data.CrawlLimits
import com.wistream.app.data.CrawlTraversal
import com.wistream.app.data.CrawledFile
import com.wistream.app.data.FilenameParser
import com.wistream.app.data.HttpFiles
import com.wistream.app.data.MediaType
import com.wistream.app.data.ScanProgressText
import com.wistream.app.data.ScanProgressThrottle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrawlTest {

    /** h5ai-style fallback row: fb-n name cell, fb-d date, fb-s size. */
    private fun h5aiPage(rows: List<Triple<String, String, String>>): String {
        val body = rows.joinToString("\n") { (name, href, size) ->
            """<tr><td class="fb-i"><img src="/_h5ai/public/images/fallback/folder.png" alt="folder"></td>""" +
                """<td class="fb-n"><a href="$href">$name</a></td>""" +
                """<td class="fb-d">2026-01-01 10:00</td>""" +
                """<td class="fb-s">$size</td></tr>"""
        }
        return """<html><head><title>h5ai</title></head><body>
            <div id="topbar"><a href="#">Menu</a><a href="?search">Search</a></div>
            <table>
            <tr><th class="fb-n"><a href="?sort=name">Name</a></th></tr>
            <tr><td class="fb-n"><a href="..">Parent Directory</a></td></tr>
            $body
            </table></body></html>"""
    }

    private fun crawlFixture(
        base: String,
        pages: Map<String, String>
    ): Pair<List<CrawledFile>, com.wistream.app.data.CrawlOutcome> {
        val files = mutableListOf<CrawledFile>()
        val outcome = CrawlTraversal.traverse(
            basePath = base,
            normalizeDir = { HttpFiles.normalizeBase(it) },
            fetch = { dir ->
                val html = pages[dir.path] ?: return@traverse null
                HttpFiles.parseListing(html, dir.path, "files.example.com")
                    .filter { HttpFiles.isInsideBase(base, it.path) }
                    .map {
                        CrawlEntry(it.name, it.path, it.isDirectory, it.sizeBytes)
                    }
            },
            onProgress = {},
            onBatch = { files.addAll(it) }
        )
        return files to outcome
    }

    @Test
    fun h5aiDeepSeriesTreeIndexesAsSeries() {
        val range = "/TV-WEB-Series/TV%20Series%20%E2%97%86%20M%20%E2%80%94%20R"
        val show = "$range/Harbor%20Lights%20%28TV%20Series%202011%E2%80%932019%29"
        val season = "$show/Season%201"
        val pages = mapOf(
            "/TV-WEB-Series" to h5aiPage(
                listOf(
                    Triple(
                        "TV Series ◆ M — R",
                        "TV%20Series%20%E2%97%86%20M%20%E2%80%94%20R/",
                        "-"
                    )
                )
            ),
            range to h5aiPage(
                listOf(
                    Triple(
                        "Harbor Lights (TV Series 2011–2019)",
                        "Harbor%20Lights%20%28TV%20Series%202011%E2%80%932019%29/",
                        "-"
                    ),
                    Triple(
                        "Quiet Vale (TV Mini Series 2021) 720p",
                        "Quiet%20Vale%20%28TV%20Mini%20Series%202021%29%20720p/",
                        "-"
                    )
                )
            ),
            show to h5aiPage(
                listOf(Triple("Season 1", "Season%201/", "-"))
            ),
            "$range/Quiet%20Vale%20%28TV%20Mini%20Series%202021%29%20720p" to
                h5aiPage(emptyList()),
            season to h5aiPage(
                listOf(
                    Triple(
                        "Harbor Lights S01E01 1080p.mkv",
                        "Harbor%20Lights%20S01E01%201080p.mkv",
                        "1.4 GB"
                    ),
                    Triple(
                        "Harbor Lights S01E02 1080p.mkv",
                        "Harbor%20Lights%20S01E02%201080p.mkv",
                        "1.3 GB"
                    )
                )
            )
        )
        val (files, outcome) = crawlFixture("/TV-WEB-Series", pages)
        assertEquals(2, outcome.videoCount)
        assertEquals(1, outcome.seriesCount)
        assertEquals(0, outcome.movieCount)
        assertFalse(outcome.incomplete)
        assertTrue(files.all { it.sizeBytes > 1_000_000_000 })
        val parsed = FilenameParser.parse(
            files.first().fileName,
            listOf(
                "TV-WEB-Series", "TV Series ◆ M — R",
                "Harbor Lights (TV Series 2011–2019)", "Season 1"
            )
        )
        assertEquals(MediaType.EPISODE, parsed.type)
        assertEquals("Harbor Lights", parsed.title)
        assertEquals(1, parsed.season)
        assertEquals(1, parsed.episode)
    }

    @Test
    fun h5aiAbsoluteHrefsAndEntities() {
        val html = h5aiPage(
            listOf(
                Triple(
                    "Tom &amp; Jerry (TV Series 2020–)",
                    "/TV-WEB-Series/Tom%20&amp;%20Jerry%20%28TV%20Series%202020%E2%80%93%29/",
                    "-"
                ),
                Triple("Season 01", "Season%2001", "-")
            )
        )
        val entries = HttpFiles.parseListing(
            html, "/TV-WEB-Series", "files.example.com"
        )
        assertEquals(2, entries.size)
        assertTrue(entries.all { it.isDirectory })
        assertEquals("Tom & Jerry (TV Series 2020–)", entries[0].name)
        assertEquals("Season 01", entries[1].name)
        assertTrue(HttpFiles.looksLikeListing(html))
    }

    @Test
    fun transientFailureClassification() {
        assertTrue(HttpFiles.isTransientFailure(503, null))
        assertTrue(HttpFiles.isTransientFailure(429, null))
        assertTrue(
            HttpFiles.isTransientFailure(
                null, "Connection timed out"
            )
        )
        assertFalse(HttpFiles.isTransientFailure(404, null))
        assertFalse(HttpFiles.isTransientFailure(403, null))
        assertFalse(
            HttpFiles.isTransientFailure(
                404, "Server answered with code 404"
            )
        )
    }

    @Test
    fun unreadableFolderReasonSurfaces() {
        val outcome = CrawlTraversal.traverse(
            basePath = "/Library",
            normalizeDir = { HttpFiles.normalizeBase(it) },
            fetch = { dir ->
                if (dir.depth == 0) {
                    listOf(
                        CrawlEntry(
                            "Anime & Cartoon TV Series",
                            "/Library/Anime%20%26%20Cartoon/",
                            true, 0
                        )
                    )
                } else {
                    null
                }
            },
            onProgress = {},
            onBatch = {},
            fetchFailureReason = {
                "Server answered with code 503 for /Library/"
            }
        )
        assertTrue(outcome.incomplete)
        assertTrue(
            outcome.incompleteReason!!.contains(
                "1 folder(s) could not be read"
            )
        )
        assertTrue(
            outcome.incompleteReason!!.contains("HTTP 503")
        )
    }

    @Test
    fun boundaryMatchesDecodedBase() {
        assertTrue(
            HttpFiles.isInsideBase(
                "/TV Series ◆ M — R",
                "/TV%20Series%20%E2%97%86%20M%20%E2%80%94%20R/Show/Season%201/E01.mkv"
            )
        )
        assertFalse(
            HttpFiles.isInsideBase(
                "/TV-WEB-Series",
                "/Movies/Film%202026.mkv"
            )
        )
        assertTrue(HttpFiles.isInsideBase("/", "/anything/file.mkv"))
    }

    /**
     * Regression: breadth-first + a 4,000-folder cap visited every
     * series title folder before the first Season folder, so a
     * series-only scan of a big library found zero episodes. The
     * fair scheduler must reach episodes early and finish complete
     * under the raised caps.
     */
    @Test
    fun manySeriesFoldersStillReachEpisodes() {
        val showCount = 4_500
        val files = mutableListOf<CrawledFile>()
        var firstEpisodeAtDir = -1
        var dirsFetched = 0
        val outcome = CrawlTraversal.traverse(
            basePath = "/TV-WEB-Series",
            normalizeDir = { HttpFiles.normalizeBase(it) },
            fetch = { dir ->
                dirsFetched++
                val segments = dir.path.split('/').filter { it.isNotEmpty() }
                when {
                    dir.depth == 0 -> listOf(
                        CrawlEntry(
                            "TV Series ◆ A — Z",
                            "/TV-WEB-Series/TV%20Series%20%E2%97%86%20A%20%E2%80%94%20Z/",
                            true, 0
                        )
                    )
                    segments.size == 2 -> (1..showCount).map { i ->
                        CrawlEntry(
                            "Show $i (TV Series 2020–)",
                            "${dir.path}/Show%20$i%20%28TV%20Series%202020%E2%80%93%29/",
                            true, 0
                        )
                    }
                    segments.size == 3 -> listOf(
                        CrawlEntry(
                            "Season 1", "${dir.path}/Season%201/", true, 0
                        )
                    )
                    else -> {
                        if (firstEpisodeAtDir < 0) {
                            firstEpisodeAtDir = dirsFetched
                        }
                        listOf(
                            CrawlEntry(
                                "Show S01E01 1080p.mkv",
                                "${dir.path}/Show%20S01E01%201080p.mkv",
                                false, 1_000_000_000
                            )
                        )
                    }
                }
            },
            onProgress = {},
            onBatch = { files.addAll(it) }
        )
        assertEquals(showCount, outcome.videoCount)
        assertEquals(showCount, files.size)
        assertFalse(outcome.incomplete)
        // Episodes are reached long before all title folders are read.
        assertTrue(firstEpisodeAtDir in 1..100)
        assertTrue(outcome.dirsVisited <= CrawlLimits.MAX_DIRS)
    }

    @Test
    fun hugeMovieCategoryDoesNotStarveSeries() {
        val visitedCategories = mutableListOf<String>()
        val outcome = CrawlTraversal.traverse(
            basePath = "/",
            normalizeDir = { HttpFiles.normalizeBase(it) },
            fetch = { dir ->
                if (dir.depth > 0) visitedCategories.add(dir.category)
                when {
                    dir.depth == 0 -> listOf(
                        CrawlEntry("Movies", "/Movies/", true, 0),
                        CrawlEntry(
                            "TV-WEB-Series", "/TV-WEB-Series/", true, 0
                        )
                    )
                    dir.path == "/Movies" -> (1..500).map { i ->
                        CrawlEntry(
                            "Film $i (2026)", "/Movies/Film%20$i/", true, 0
                        )
                    }
                    dir.path == "/TV-WEB-Series" -> listOf(
                        CrawlEntry(
                            "Harbor Lights (TV Series 2011–2019)",
                            "/TV-WEB-Series/Harbor%20Lights/",
                            true, 0
                        )
                    )
                    dir.path == "/TV-WEB-Series/Harbor%20Lights" -> listOf(
                        CrawlEntry(
                            "Season 1",
                            "/TV-WEB-Series/Harbor%20Lights/Season%201/",
                            true, 0
                        )
                    )
                    dir.path.endsWith("Season%201") -> listOf(
                        CrawlEntry(
                            "Harbor Lights S01E01 1080p.mkv",
                            "${dir.path}/Harbor%20Lights%20S01E01.mkv",
                            false, 1_000_000_000
                        )
                    )
                    else -> listOf(
                        CrawlEntry(
                            "Film 2026 1080p.mkv",
                            "${dir.path}/Film%202026%201080p.mkv",
                            false, 1_000_000_000
                        )
                    )
                }
            },
            onProgress = {},
            onBatch = {}
        )
        assertEquals(1, outcome.seriesCount)
        assertTrue(outcome.movieCount > 0)
        // The series category is served in the first rounds, not
        // after all 500 movie title folders.
        val firstSeriesVisit = visitedCategories.indexOf("TV-WEB-Series")
        assertTrue(firstSeriesVisit in 0..4)
    }

    @Test
    fun parserEpisodeOnlyNamesUseFolderFacts() {
        val parents = listOf(
            "TV-WEB-Series",
            "Harbor Lights (TV Series 2011–2019) 720p",
            "Season 2"
        )
        val eOnly = FilenameParser.parse("E03.mkv", parents)
        assertEquals(MediaType.EPISODE, eOnly.type)
        assertEquals("Harbor Lights", eOnly.title)
        assertEquals(2, eOnly.season)
        assertEquals(3, eOnly.episode)
        assertEquals("720p", eOnly.quality)
        assertEquals("series|harbor lights|s2e3", eOnly.mediaKey)

        val word = FilenameParser.parse("Episode 4 1080p.mkv", parents)
        assertEquals(4, word.episode)
        assertEquals(2, word.season)
        assertEquals("Harbor Lights", word.title)

        val bare = FilenameParser.parse("05.mkv", parents)
        assertEquals(5, bare.episode)
        assertEquals(2, bare.season)

        val alt = FilenameParser.parse("Harbor Lights 2x07.mkv", parents)
        assertEquals(2, alt.season)
        assertEquals(7, alt.episode)
        assertEquals(eOnly.seriesKey, alt.seriesKey)
    }

    @Test
    fun parserMovieUnchangedByFolders() {
        val movie = FilenameParser.parse(
            "Midnight Harbor 2026 1080p.mkv",
            listOf("Movies", "2026")
        )
        assertEquals(MediaType.MOVIE, movie.type)
        assertEquals("movie|midnight harbor|2026", movie.mediaKey)
    }

    @Test
    fun scanProgressCountsComeFirstNoFakePercent() {
        val text = ScanProgressText.format(
            videosFound = 5678,
            foldersScanned = 1234,
            foldersWaiting = 320,
            movies = 4000,
            series = 291,
            newFiles = 40,
            verifiedFiles = 0,
            currentFolder = "Peace Maker Kurogane"
        )
        // Counts first so the card ellipsis can never cut them;
        // no percentage/total, the total is unknown mid-crawl.
        assertTrue(text.startsWith("5,678 videos found"))
        assertTrue(text.contains("1,234 folders scanned"))
        assertTrue(text.contains("320 waiting"))
        assertTrue(text.contains("4,000 movies"))
        assertTrue(text.contains("291 series"))
        assertTrue(text.contains("40 new"))
        assertFalse(text.contains("%"))
        assertFalse(text.contains("verified"))
        assertTrue(text.endsWith("Peace Maker Kurogane"))
    }

    @Test
    fun scanProgressVerifiedAndLongFolderTruncated() {
        val text = ScanProgressText.format(
            videosFound = 10,
            foldersScanned = 3,
            foldersWaiting = 0,
            movies = 9,
            series = 1,
            newFiles = 2,
            verifiedFiles = 8,
            currentFolder = "A Very Long Folder Name That Keeps Going"
        )
        assertTrue(text.contains("8 verified"))
        assertTrue(text.endsWith("\u2026"))
    }

    @Test
    fun scanProgressThrottleFirstThenInterval() {
        val throttle = ScanProgressThrottle(intervalMs = 300)
        assertTrue(throttle.shouldEmit(1_000))
        assertFalse(throttle.shouldEmit(1_100))
        assertFalse(throttle.shouldEmit(1_299))
        assertTrue(throttle.shouldEmit(1_300))
        assertFalse(throttle.shouldEmit(1_350))
    }

    @Test
    fun traverseProgressCountsIncludeCurrentFolder() {
        val pages = mapOf(
            "/" to listOf(
                CrawlEntry("Movies", "/Movies", true, 0),
                CrawlEntry("Root Film 2024.mkv", "/Root Film 2024.mkv",
                    false, 10)
            ),
            "/Movies" to listOf(
                CrawlEntry("Film One 2023.mkv",
                    "/Movies/Film One 2023.mkv", false, 10),
                CrawlEntry("Film Two 2023.mkv",
                    "/Movies/Film Two 2023.mkv", false, 10)
            )
        )
        val progress = mutableListOf<String>()
        var clock = 0L
        CrawlTraversal.traverse(
            basePath = "/",
            normalizeDir = { it },
            fetch = { dir -> pages[dir.path] },
            onProgress = { progress.add(it) },
            onBatch = {},
            nowMs = { clock += 1_000; clock }
        )
        assertTrue(progress.isNotEmpty())
        // First update already includes the root folder's file.
        assertTrue(progress.first().startsWith("1 videos found"))
        assertTrue(progress.first().contains("1 folders scanned"))
        assertTrue(progress.first().contains("1 waiting"))
        // Counts only ever grow.
        val videos = progress.map {
            it.substringBefore(" videos").replace(",", "").toInt()
        }
        assertEquals(videos.sorted(), videos)
        assertTrue(progress.last().startsWith("3 videos found"))
        assertTrue(progress.last().contains("0 waiting"))
    }
}

class ScanCheckpointTest {
    @org.junit.Test fun checkpointRoundTrip() {
        val cp = com.wistream.app.data.ScanCheckpoint(
            pending = listOf(com.wistream.app.data.CrawlDir("/Movies/A B", 2, "", 0)),
            visited = setOf("/Movies"), seenVideos = setOf("/Movies/A B/x.mkv"),
            videoCount = 5, dirsVisited = 3
        )
        val back = com.wistream.app.data.ScanCheckpoint.decode(cp.encode())
        org.junit.Assert.assertEquals(cp.pending, back?.pending)
        org.junit.Assert.assertEquals(cp.seenVideos, back?.seenVideos)
        org.junit.Assert.assertEquals(5, back?.videoCount)
    }
    @org.junit.Test fun pauseStopsAndResumeContinues() {
        val tree = mapOf(
            "/" to listOf(com.wistream.app.data.CrawlEntry("A", "/A", true, 0), com.wistream.app.data.CrawlEntry("B", "/B", true, 0)),
            "/A" to listOf(com.wistream.app.data.CrawlEntry("a.mkv", "/A/a.mkv", false, 10)),
            "/B" to listOf(com.wistream.app.data.CrawlEntry("b.mkv", "/B/b.mkv", false, 10))
        )
        var calls = 0
        val first = com.wistream.app.data.CrawlTraversal.traverse(
            basePath = "/", normalizeDir = { it },
            fetch = { tree[it.path] }, onProgress = {}, onBatch = {},
            control = { if (++calls > 2) com.wistream.app.data.ScanControl.PAUSE else com.wistream.app.data.ScanControl.CONTINUE }
        )
        org.junit.Assert.assertTrue(first.paused)
        org.junit.Assert.assertNotNull(first.checkpoint)
        val second = com.wistream.app.data.CrawlTraversal.traverse(
            basePath = "/", normalizeDir = { it },
            fetch = { tree[it.path] }, onProgress = {}, onBatch = {},
            resume = first.checkpoint
        )
        org.junit.Assert.assertEquals(2, second.videoCount)
        org.junit.Assert.assertFalse(second.incomplete)
    }
}
