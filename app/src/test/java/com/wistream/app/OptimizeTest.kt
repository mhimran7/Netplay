package com.wistream.app

import com.wistream.app.data.MediaEntry
import com.wistream.app.data.MediaType
import com.wistream.app.data.OptimisticToggles
import com.wistream.app.data.P95Tracker
import com.wistream.app.data.PageWindow
import com.wistream.app.data.PosterCacheFormat
import com.wistream.app.data.ServerCircuitBreaker
import com.wistream.app.data.ThumbnailLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OptimizeTest {

    // ---- circuit breaker -------------------------------------

    @Test
    fun breakerOpensAfterThreeFailuresAndFailsFast() {
        val breaker = ServerCircuitBreaker()
        assertTrue(breaker.tryAcquire("1", 0))
        breaker.onFailure("1", 0)
        breaker.onFailure("1", 1_000)
        assertTrue(breaker.tryAcquire("1", 2_000))
        breaker.onFailure("1", 2_000)
        assertTrue(breaker.isOpen("1", 3_000))
        assertFalse(breaker.tryAcquire("1", 3_000))
        // Other servers are unaffected.
        assertTrue(breaker.tryAcquire("2", 3_000))
    }

    @Test
    fun breakerHalfOpenProbeSingleAndSuccessCloses() {
        val breaker = ServerCircuitBreaker()
        repeat(3) { breaker.onFailure("1", 0) }
        assertFalse(breaker.tryAcquire("1", 59_999))
        // After 60s exactly one probe may pass.
        assertTrue(breaker.tryAcquire("1", 60_000))
        assertFalse(breaker.tryAcquire("1", 60_001))
        breaker.onSuccess("1")
        assertFalse(breaker.isOpen("1", 60_002))
        assertTrue(breaker.tryAcquire("1", 60_002))
    }

    @Test
    fun breakerProbeFailureReopens() {
        val breaker = ServerCircuitBreaker()
        repeat(3) { breaker.onFailure("1", 0) }
        assertTrue(breaker.tryAcquire("1", 60_000))
        breaker.onFailure("1", 61_000)
        assertFalse(breaker.tryAcquire("1", 62_000))
        assertTrue(breaker.tryAcquire("1", 121_000))
    }

    @Test
    fun breakerAuthFailureReleasesProbeWithoutCounting() {
        val breaker = ServerCircuitBreaker()
        // Auth failures never open it.
        repeat(5) {
            breaker.onFailure("1", it * 1_000L, countable = false)
        }
        assertFalse(breaker.isOpen("1", 10_000))
        assertTrue(breaker.tryAcquire("1", 10_000))
        // Open it, probe, auth error: slot released, the
        // next call may probe again at once (server answered).
        repeat(3) { breaker.onFailure("1", 20_000) }
        assertTrue(breaker.tryAcquire("1", 80_000))
        breaker.onFailure("1", 81_000, countable = false)
        assertTrue(breaker.tryAcquire("1", 81_001))
        assertTrue(
            ServerCircuitBreaker.isAuthFailure("HTTP 401")
        )
        assertTrue(
            ServerCircuitBreaker.isAuthFailure(
                "Login failed: wrong password"
            )
        )
        assertFalse(
            ServerCircuitBreaker.isAuthFailure(
                "Connection timed out"
            )
        )
    }

    @Test
    fun breakerSuccessResetsFailureCount() {
        val breaker = ServerCircuitBreaker()
        breaker.onFailure("1", 0)
        breaker.onFailure("1", 0)
        breaker.onSuccess("1")
        breaker.onFailure("1", 0)
        breaker.onFailure("1", 0)
        assertFalse(breaker.isOpen("1", 0))
    }

    // ---- p95 ---------------------------------------------------

    @Test
    fun p95NearestRankAndBoundedWindow() {
        val tracker = P95Tracker(maxSamples = 200)
        assertEquals(0L, tracker.p95())
        for (ms in 1L..100L) tracker.record(ms)
        assertEquals(95L, tracker.p95())
        assertEquals(100, tracker.count())
        // Window stays bounded; oldest samples drop out.
        for (ms in 101L..300L) tracker.record(ms)
        assertEquals(200, tracker.count())
        assertEquals(290L, tracker.p95())
    }

    // ---- pagination window -------------------------------------

    @Test
    fun pageWindowGrowsNearEndAndNeverShrinks() {
        assertEquals(60, PageWindow.initial(5_000))
        assertEquals(30, PageWindow.initial(30))
        // Far from the end: unchanged.
        assertEquals(60, PageWindow.next(60, 5_000, 10))
        // Near the end: grows one page.
        assertEquals(120, PageWindow.next(60, 5_000, 55))
        // Refresh with a smaller total caps, never grows
        // past total; a larger window is kept as-is.
        assertEquals(90, PageWindow.next(120, 90, 80))
        assertEquals(120, PageWindow.next(120, 5_000, 0))
        // Last page partial.
        assertEquals(130, PageWindow.next(120, 130, 119))
    }

    // ---- WebP decision -----------------------------------------

    @Test
    fun webPDecisionAndCacheFileExtensions() {
        assertTrue(PosterCacheFormat.useWebP(26))
        assertTrue(PosterCacheFormat.useWebP(35))
        assertEquals("webp", PosterCacheFormat.extension(true))
        assertEquals("jpg", PosterCacheFormat.extension(false))
        // Both encodings count toward cache size / trim;
        // temp files never do.
        assertTrue(ThumbnailLogic.isThumbnailCacheFile("a.webp"))
        assertTrue(ThumbnailLogic.isThumbnailCacheFile("a.jpg"))
        assertFalse(ThumbnailLogic.isThumbnailCacheFile("a.tmp"))
        val files = listOf(
            ThumbnailLogic.CacheFile("a.webp", 100, 1),
            ThumbnailLogic.CacheFile("b.jpg", 50, 2),
            ThumbnailLogic.CacheFile("c.tmp", 999, 3)
        )
        assertEquals(150L, ThumbnailLogic.cacheSizeBytes(files))
    }

    // ---- optimistic toggles ------------------------------------

    private fun entry(
        id: Long,
        seriesKey: String? = null,
        favorite: Boolean = false,
        watched: Boolean = false
    ) = MediaEntry(
        id = id,
        mediaKey = "k$id",
        seriesKey = seriesKey,
        title = "Title $id",
        year = 2024,
        type = MediaType.MOVIE,
        season = null,
        episode = null,
        addedAt = 0,
        sources = emptyList(),
        favorite = favorite,
        watched = watched
    )

    @Test
    fun optimisticFavoriteSeriesAndWatched() {
        val library = listOf(
            entry(1, seriesKey = "show"),
            entry(2, seriesKey = "show"),
            entry(3)
        )
        val fav = OptimisticToggles.applyFavorite(
            library, entryId = 1, seriesKey = "show",
            favorite = true
        )
        assertTrue(fav[0].favorite)
        assertTrue(fav[1].favorite)
        assertFalse(fav[2].favorite)
        val watched = OptimisticToggles.applyWatched(
            library, entryId = 3, watched = true
        )
        assertFalse(watched[0].watched)
        assertTrue(watched[2].watched)
        val series = OptimisticToggles.applySeriesWatched(
            library, "show", watched = true
        )
        assertTrue(series[0].watched)
        assertTrue(series[1].watched)
        assertFalse(series[2].watched)
    }

    // ---- integration-style: one scroll session -----------------

    @Test
    fun scrollSessionWindowBreakerAndP95Together() {
        // Library of 5,000: window grows page by page as the
        // user scrolls, a dead server's posters fail fast
        // after 3 tries, timings still produce a p95.
        var window = PageWindow.initial(5_000)
        var lastVisible = 0
        repeat(10) {
            lastVisible = window - 1
            window = PageWindow.next(window, 5_000, lastVisible)
        }
        assertEquals(660, window)
        val breaker = ServerCircuitBreaker()
        val tracker = P95Tracker()
        var attempts = 0
        repeat(50) { i ->
            if (breaker.tryAcquire("dead", i * 100L)) {
                attempts++
                breaker.onFailure("dead", i * 100L)
                tracker.record(5_000)
            }
        }
        // Only the first 3 attempts spent real time.
        assertEquals(3, attempts)
        assertEquals(5_000L, tracker.p95())
    }
}
