package com.wistream.app.data

/**
 * v0.7.110 optimization batch, pure logic (unit-tested):
 * per-server circuit breaker, p95 tracking, render-window
 * pagination, WebP cache decision and optimistic toggles.
 * No Android types here so every rule is testable on the JVM.
 */

/**
 * Fail-fast guard for background work against one server
 * (poster fetches). After [failureThreshold] consecutive
 * failures the breaker opens for [openMs]: calls fail fast
 * instead of each waiting out a socket timeout on a dead
 * server. After that, one half-open probe is allowed; its
 * success closes the breaker, a countable failure re-opens
 * it, and a non-countable error (auth / wrong password —
 * the server answered, it is not down) releases the probe
 * slot without counting, so the next call may probe again.
 *
 * Scope: only background poster fetches are gated. Scans
 * record success/failure but are never blocked (the user
 * asked for them), and playback/download retries never
 * consult the breaker at all.
 */
class ServerCircuitBreaker(
    private val failureThreshold: Int = 3,
    private val openMs: Long = 60_000L
) {
    private class State {
        var failures = 0
        var openedAtMs = -1L
        var probeInFlight = false
    }

    private val states = mutableMapOf<String, State>()
    private val lock = Any()

    /** True when a background call to [key] may proceed. */
    fun tryAcquire(key: String, nowMs: Long): Boolean =
        synchronized(lock) {
            val state = states[key] ?: return true
            if (state.openedAtMs < 0L) return true
            if (nowMs - state.openedAtMs < openMs) return false
            // Half-open: exactly one probe at a time.
            if (state.probeInFlight) return false
            state.probeInFlight = true
            true
        }

    fun onSuccess(key: String) {
        synchronized(lock) { states.remove(key) }
    }

    /**
     * [countable] false = auth/wrong-password style error:
     * releases a half-open probe slot, never counts toward
     * opening and never re-opens.
     */
    fun onFailure(key: String, nowMs: Long, countable: Boolean = true) {
        synchronized(lock) {
            val state = states.getOrPut(key) { State() }
            val wasProbe = state.probeInFlight
            state.probeInFlight = false
            if (!countable) return
            state.failures++
            if (wasProbe || state.failures >= failureThreshold) {
                state.openedAtMs = nowMs
            }
        }
    }

    /** Test/diagnostic view: is the breaker open right now? */
    fun isOpen(key: String, nowMs: Long): Boolean =
        synchronized(lock) {
            val state = states[key] ?: return false
            state.openedAtMs >= 0L &&
                nowMs - state.openedAtMs < openMs
        }

    companion object {
        /** Auth-style failures must not trip the breaker. */
        fun isAuthFailure(message: String?): Boolean {
            val text = message?.lowercase() ?: return false
            return "401" in text || "403" in text ||
                "password" in text || "login" in text ||
                "authentication" in text || "unauthorized" in text
        }
    }
}

/** Bounded sample window with a p95 readout (numbers only). */
class P95Tracker(private val maxSamples: Int = 200) {
    private val samples = ArrayDeque<Long>()
    private val lock = Any()

    /** Records one duration; returns (p95Ms, sampleCount). */
    fun record(durationMs: Long): Pair<Long, Int> =
        synchronized(lock) {
            samples.addLast(durationMs.coerceAtLeast(0L))
            while (samples.size > maxSamples) samples.removeFirst()
            p95Locked() to samples.size
        }

    fun p95(): Long = synchronized(lock) { p95Locked() }

    fun count(): Int = synchronized(lock) { samples.size }

    private fun p95Locked(): Long {
        if (samples.isEmpty()) return 0L
        val sorted = samples.sorted()
        // Nearest-rank p95.
        val rank = (95 * sorted.size + 99) / 100
        return sorted[(rank - 1).coerceIn(0, sorted.lastIndex)]
    }
}

/**
 * Render-window pagination: grids compose only the first
 * [window] titles and grow the window as the user nears the
 * end. The window only ever grows within a screen session,
 * so a refresh/scan republishing the library can never
 * shrink the list under the scroll position or reshuffle
 * what is already shown. Counts, search and filters still
 * run over the full library.
 */
object PageWindow {
    const val PAGE_SIZE = 60

    /** Rows/items from the end that trigger growing. */
    const val GROW_MARGIN = 12

    fun initial(total: Int): Int = minOf(PAGE_SIZE, total)

    /**
     * Next window given the last visible item index.
     * Never shrinks, never exceeds [total].
     */
    fun next(
        current: Int,
        total: Int,
        lastVisibleIndex: Int
    ): Int {
        val capped = current.coerceAtMost(total)
        if (capped >= total) return capped
        return if (lastVisibleIndex >= capped - GROW_MARGIN) {
            minOf(total, capped + PAGE_SIZE)
        } else {
            capped
        }
    }
}

/** Poster disk-cache encoding decision (v0.7.110). */
object PosterCacheFormat {
    const val WEBP_QUALITY = 85
    const val JPEG_QUALITY = 80

    /**
     * WebP lossy encoding exists on every supported device
     * (API 26+ here; the dedicated WEBP_LOSSY constant needs
     * API 30, handled at the call site). Same decode size as
     * before, smaller files, same look at poster size.
     */
    fun useWebP(sdkInt: Int): Boolean = sdkInt >= 26

    fun extension(webP: Boolean): String =
        if (webP) "webp" else "jpg"
}

/**
 * Optimistic watch-later / watched toggles: the in-memory
 * library updates instantly (the tap must feel immediate),
 * the database write follows; on failure the caller reloads
 * from the database, which is the truth.
 */
object OptimisticToggles {

    fun applyFavorite(
        library: List<MediaEntry>,
        entryId: Long,
        seriesKey: String?,
        favorite: Boolean
    ): List<MediaEntry> = library.map { entry ->
        val matches = if (seriesKey != null) {
            entry.seriesKey == seriesKey
        } else {
            entry.id == entryId
        }
        if (matches && entry.favorite != favorite) {
            entry.copy(favorite = favorite)
        } else {
            entry
        }
    }

    fun applyWatched(
        library: List<MediaEntry>,
        entryId: Long,
        watched: Boolean
    ): List<MediaEntry> = library.map { entry ->
        if (entry.id == entryId && entry.watched != watched) {
            entry.copy(watched = watched)
        } else {
            entry
        }
    }

    fun applySeriesWatched(
        library: List<MediaEntry>,
        seriesKey: String,
        watched: Boolean
    ): List<MediaEntry> = library.map { entry ->
        if (entry.seriesKey == seriesKey &&
            entry.watched != watched
        ) {
            entry.copy(watched = watched)
        } else {
            entry
        }
    }
}
