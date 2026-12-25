package com.wistream.app.data

/**
 * Pure segmented-download decisions (MHUSIQ-style behaviour,
 * adapted to WiStream sources): how a file is split across
 * multiple connections on the current network, how segment state
 * persists across app kills, live speed aggregation and retry
 * backoff. No Android dependencies; unit-tested on JVM.
 *
 * There is deliberately no mobile-data combining: downloads use
 * the current network only, and the Wi-Fi-only setting pauses
 * them instead of ever silently using mobile data.
 */

/** One byte range of a download. [done] bytes are already on disk. */
data class DownloadSegment(
    val index: Int,
    val start: Long,
    /** Exclusive end. */
    val end: Long,
    val done: Long = 0
) {
    val length: Long get() = end - start
    val remaining: Long get() = (length - done).coerceAtLeast(0)
    val isComplete: Boolean get() = done >= length
    /** Absolute file offset to resume this segment at. */
    val resumeOffset: Long get() = start + done
}

object SegmentPlanner {

    /** Segments smaller than this are not worth splitting. */
    const val MIN_SEGMENT_BYTES = 4L * 1024 * 1024
    const val MAX_SEGMENTS = 8

    /** Parallel connections per protocol (current network only). */
    const val HTTP_CONNECTIONS = 4
    const val FTP_CONNECTIONS = 2

    /**
     * Split [totalBytes] into at most [connections] segments.
     * Unknown size or a small file means one segment (the caller
     * then streams single-connection). Segments tile the file
     * exactly with no gaps or overlaps.
     */
    /**
     * Exact total to plan against. A probed server size wins,
     * then a previously confirmed persisted total, then the
     * rounded listing size (which can be ~2.4% too large and
     * must never override an exact value).
     */
    fun confirmedTotal(
        probed: Long,
        persisted: Long,
        listing: Long
    ): Long = when {
        probed > 0 -> probed
        persisted > 0 -> persisted
        else -> listing
    }

    fun plan(totalBytes: Long, connections: Int): List<DownloadSegment> {
        if (totalBytes <= 0) {
            return listOf(DownloadSegment(0, 0, Long.MAX_VALUE))
        }
        val wanted = connections.coerceIn(1, MAX_SEGMENTS)
        val bySize = (totalBytes / MIN_SEGMENT_BYTES).toInt()
            .coerceAtLeast(1)
        return tile(totalBytes, minOf(wanted, bySize))
    }

    /**
     * Adaptive plan: many more, smaller segments than there are
     * connections, sized from the last measured speed (see
     * [AdaptiveDownloadPolicy]). Workers claim segments one at a
     * time, so the connection count can shrink or grow mid-
     * download at segment boundaries without replanning (which
     * would invalidate persisted resume state), and one stalled
     * connection only ever holds a small segment hostage instead
     * of a quarter of the file. Persisted plans from older
     * versions are still resumed exactly as stored; only fresh
     * plans use this.
     */
    fun planAdaptive(
        totalBytes: Long,
        bytesPerSec: Long,
        ftp: Boolean
    ): List<DownloadSegment> {
        if (totalBytes <= 0) {
            return listOf(DownloadSegment(0, 0, Long.MAX_VALUE))
        }
        return tile(
            totalBytes,
            AdaptiveDownloadPolicy.segmentCountFor(
                totalBytes, bytesPerSec, ftp
            )
        )
    }

    /** Split [totalBytes] into [count] segments tiling it exactly. */
    private fun tile(
        totalBytes: Long,
        count: Int
    ): List<DownloadSegment> {
        if (count <= 1) {
            return listOf(DownloadSegment(0, 0, totalBytes))
        }
        val base = totalBytes / count
        val segments = mutableListOf<DownloadSegment>()
        var start = 0L
        for (index in 0 until count) {
            val end = if (index == count - 1) {
                totalBytes
            } else {
                start + base
            }
            segments.add(DownloadSegment(index, start, end))
            start = end
        }
        return segments
    }

    /**
     * Adopt a partial file written by an older single-connection
     * download: its first [existingBytes] are valid, so mark the
     * planned segments done in order up to that point.
     */
    fun adoptExisting(
        segments: List<DownloadSegment>,
        existingBytes: Long
    ): List<DownloadSegment> {
        if (existingBytes <= 0) return segments
        return segments.map { segment ->
            val done = (existingBytes - segment.start)
                .coerceIn(0, segment.length)
            segment.copy(done = done)
        }
    }

    /** Bytes valid from offset 0 with no holes. */
    fun contiguousPrefix(segments: List<DownloadSegment>): Long {
        var prefix = 0L
        for (segment in segments.sortedBy { it.start }) {
            if (segment.start != prefix) break
            prefix += segment.done
            if (!segment.isComplete) break
        }
        return prefix
    }

    /**
     * Persist segment state as "start-end-done;start-end-done".
     * Survives app kill in the downloads table.
     */
    fun encode(segments: List<DownloadSegment>): String =
        segments.joinToString(";") {
            "${it.start}-${it.end}-${it.done}"
        }

    /** Parse persisted state; null when absent/corrupt/mismatched. */
    fun decode(
        encoded: String?,
        totalBytes: Long
    ): List<DownloadSegment>? {
        if (encoded.isNullOrBlank() || totalBytes <= 0) return null
        val segments = try {
            encoded.split(';').mapIndexed { index, part ->
                val fields = part.split('-')
                if (fields.size != 3) return null
                val start = fields[0].toLong()
                val end = fields[1].toLong()
                val done = fields[2].toLong()
                if (start < 0 || end <= start || end > totalBytes ||
                    done < 0 || done > end - start
                ) {
                    return null
                }
                DownloadSegment(index, start, end, done)
            }
        } catch (_: Exception) {
            return null
        }
        if (segments.isEmpty()) return null
        // Must tile [0, totalBytes) exactly to be trusted.
        var expectedStart = 0L
        for (segment in segments.sortedBy { it.start }) {
            if (segment.start != expectedStart) return null
            expectedStart = segment.end
        }
        if (expectedStart != totalBytes) return null
        return segments.sortedBy { it.start }
            .mapIndexed { index, segment -> segment.copy(index = index) }
    }

    fun downloadedOf(segments: List<DownloadSegment>): Long =
        segments.sumOf { it.done }

    fun isComplete(segments: List<DownloadSegment>): Boolean =
        segments.isNotEmpty() && segments.all { it.isComplete }

    /**
     * Reconcile a plan with the server's real file size, learned
     * from a 416 (Range Not Satisfiable) answer whose
     * Content-Range carries the actual total. The listing size
     * can be larger than the real file; segments past the real
     * end are dropped and the straddling segment is shortened,
     * so a download whose bytes are all present reads complete
     * instead of failing forever on the phantom tail. Original
     * indices are kept so in-flight workers keep their identity.
     */
    fun trimToTotal(
        segments: List<DownloadSegment>,
        actualTotal: Long
    ): List<DownloadSegment> {
        if (actualTotal <= 0) return segments
        return segments.filter { it.start < actualTotal }
            .map { segment ->
                val end = minOf(segment.end, actualTotal)
                segment.copy(
                    end = end,
                    done = segment.done.coerceAtMost(end - segment.start)
                )
            }
    }
}

/**
 * Byte counter -> live speed. The service feeds bytes as they
 * land from every connection; [bytesPerSec] returns a lightly
 * smoothed rate over the window since the previous call.
 */
class RateAggregator {
    private var totalBytes = 0L
    private var lastAtMs: Long = 0
    private var lastBytes = 0L
    private var smoothed = 0L

    @Synchronized
    fun add(count: Long) {
        if (count > 0) totalBytes += count
    }

    @Synchronized
    fun bytesPerSec(nowMs: Long): Long {
        if (lastAtMs == 0L) {
            lastAtMs = nowMs
            lastBytes = totalBytes
            return 0
        }
        val elapsedMs = (nowMs - lastAtMs).coerceAtLeast(1)
        val delta = (totalBytes - lastBytes).coerceAtLeast(0)
        val instant = delta * 1000 / elapsedMs
        smoothed = if (smoothed <= 0) {
            instant
        } else {
            (smoothed + instant) / 2
        }
        lastAtMs = nowMs
        lastBytes = totalBytes
        return smoothed
    }
}

object DownloadDefaults {
    const val MAX_CONCURRENT_DOWNLOADS = 3
    const val AUTO_RETRY_COUNT = 2
}

/**
 * How downloads adapt to a slow link. On a fast local (BDIX/LAN)
 * server several connections help; on slow internet they only
 * split an already thin pipe, multiply connect/login overhead
 * and timeouts, and three downloads at once make each other
 * crawl. So connection count, segment size and how many
 * downloads may run at once all follow the measured speed.
 * A speed of 0 means "not measured yet" and keeps the fast
 * defaults, so a first download on a fast server is never
 * slowed down speculatively; it adapts within seconds once
 * real samples arrive, and the service remembers the last
 * measured speed so the next download starts already adapted.
 */
object AdaptiveDownloadPolicy {

    /** Below ~2 Mbps: one connection is all the link can feed. */
    const val VERY_SLOW_BPS = 256L * 1024

    /** Below ~8 Mbps: two connections, no more. */
    const val SLOW_BPS = 1024L * 1024

    /** Segment-count caps; FTP pays a fresh login per segment. */
    const val MAX_HTTP_SEGMENTS = 64
    const val MAX_FTP_SEGMENTS = 16

    /** Parallel connections one download may use at [bytesPerSec]. */
    fun connectionsFor(
        maxConnections: Int,
        bytesPerSec: Long
    ): Int {
        val max = maxConnections.coerceAtLeast(1)
        return when {
            bytesPerSec <= 0 -> max
            bytesPerSec < VERY_SLOW_BPS -> 1
            bytesPerSec < SLOW_BPS -> minOf(2, max)
            else -> max
        }
    }

    /**
     * Downloads allowed to run at once at the aggregate
     * [bytesPerSec]. Already-running downloads are never killed
     * when this drops; it only holds back starting new ones.
     */
    fun concurrentDownloadsFor(bytesPerSec: Long): Int = when {
        bytesPerSec <= 0 ->
            DownloadDefaults.MAX_CONCURRENT_DOWNLOADS
        bytesPerSec < 512L * 1024 -> 1
        bytesPerSec < 2L * 1024 * 1024 -> 2
        else -> DownloadDefaults.MAX_CONCURRENT_DOWNLOADS
    }

    /**
     * Target segment size: small on a slow link so progress is
     * banked often, a stalled connection wastes little, and
     * shrinking the worker pool takes effect quickly; larger
     * when fast so range-request/login overhead stays trivial.
     */
    fun segmentTargetBytes(bytesPerSec: Long): Long = when {
        bytesPerSec in 1 until VERY_SLOW_BPS -> 2L * 1024 * 1024
        bytesPerSec in VERY_SLOW_BPS until SLOW_BPS ->
            4L * 1024 * 1024
        bytesPerSec in SLOW_BPS until 4L * 1024 * 1024 ->
            8L * 1024 * 1024
        else -> 16L * 1024 * 1024
    }

    fun segmentCountFor(
        totalBytes: Long,
        bytesPerSec: Long,
        ftp: Boolean
    ): Int {
        // Small files are not worth splitting at any speed; the
        // caller streams them single-connection.
        if (totalBytes <= 8L * 1024 * 1024) return 1
        val target = segmentTargetBytes(bytesPerSec)
        val bySize = (totalBytes + target - 1) / target
        val cap = if (ftp) MAX_FTP_SEGMENTS else MAX_HTTP_SEGMENTS
        return bySize.coerceIn(1, cap.toLong()).toInt()
    }
}

/**
 * Stateful connection-count adaptation with hysteresis: the
 * count only changes after the speed has stayed in the new
 * band for a while — quickly (3s) when shrinking to protect a
 * slow link, slowly (8s) when growing, so a brief speed spike
 * does not open connections the link cannot sustain and the
 * count does not flap around a threshold. Pure and clock-
 * injected for unit tests; the service feeds it the smoothed
 * live rate. Shrinking is graceful: extra workers finish the
 * segment in hand, then park instead of claiming another.
 */
class AdaptiveConcurrency(
    val maxConnections: Int,
    initialConnections: Int = maxConnections
) {
    var current: Int = initialConnections
        .coerceIn(1, maxConnections.coerceAtLeast(1))
        private set

    private var candidate = 0
    private var candidateSinceMs = 0L

    fun update(bytesPerSec: Long, nowMs: Long): Int {
        if (bytesPerSec <= 0) return current
        val wanted = AdaptiveDownloadPolicy.connectionsFor(
            maxConnections, bytesPerSec
        )
        if (wanted == current) {
            candidate = 0
            return current
        }
        if (wanted != candidate) {
            candidate = wanted
            candidateSinceMs = nowMs
            return current
        }
        val holdMs = if (wanted < current) {
            DOWN_HOLD_MS
        } else {
            UP_HOLD_MS
        }
        if (nowMs - candidateSinceMs >= holdMs) {
            current = wanted
            candidate = 0
        }
        return current
    }

    companion object {
        const val DOWN_HOLD_MS = 3_000L
        const val UP_HOLD_MS = 8_000L
    }
}

object DownloadRetry {

    /** Wait before retry number [retry] (1-based), capped. */
    fun backoffMs(retry: Int): Long = when {
        retry <= 1 -> 2_000
        retry == 2 -> 5_000
        retry == 3 -> 10_000
        retry == 4 -> 20_000
        else -> 30_000
    }
}

/** Live download state published to the Downloads UI. */
data class DownloadLiveState(
    val downloadId: Long,
    /** Connecting / Downloading / Paused… */
    val statusText: String,
    val bytesPerSec: Long = 0,
    val etaSeconds: Long? = null,
    /** Parallel connections in use (1 = single connection). */
    val connections: Int = 1
) {
    companion object {
        fun etaSeconds(remainingBytes: Long, bytesPerSec: Long): Long? =
            if (remainingBytes > 0 && bytesPerSec > 0) {
                remainingBytes / bytesPerSec
            } else {
                null
            }

        /** "1:05" / "1:02:03" for the ETA line. */
        fun formatEta(seconds: Long): String {
            val safe = seconds.coerceAtLeast(0)
            val hours = safe / 3600
            val minutes = (safe % 3600) / 60
            val secs = safe % 60
            return if (hours > 0) {
                "%d:%02d:%02d".format(hours, minutes, secs)
            } else {
                "%d:%02d".format(minutes, secs)
            }
        }
    }
}

/** One download per source/stream: repeated taps never duplicate. */
object DownloadDedupe {
    fun existingForSource(
        downloads: List<DownloadItem>, sourceId: Long
    ): DownloadItem? = if (sourceId <= 0) null else downloads
        .filter { it.sourceId == sourceId }
        .maxByOrNull { it.id }

    fun existingForStream(
        downloads: List<DownloadItem>, streamId: Long
    ): DownloadItem? = if (streamId <= 0) null else downloads
        .filter { it.streamId == streamId }
        .maxByOrNull { it.id }

    /** True when tapping again should only report, not add. */
    fun blocksNew(item: DownloadItem?): Boolean = item != null &&
        item.status != DownloadStatus.FAILED &&
        item.status != DownloadStatus.CANCELLED
}
