package com.wistream.app

import com.wistream.app.data.AdaptiveConcurrency
import com.wistream.app.data.AdaptiveDownloadPolicy
import com.wistream.app.data.DownloadDedupe
import com.wistream.app.data.DownloadDefaults
import com.wistream.app.data.DownloadItem
import com.wistream.app.data.DownloadStatus
import com.wistream.app.data.DownloadLiveState
import com.wistream.app.data.DownloadRetry
import com.wistream.app.data.RateAggregator
import com.wistream.app.data.SegmentPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentTest {

    private val mb = 1024L * 1024

    @Test
    fun planTilesExactly() {
        val total = 100 * mb + 12345
        val segments = SegmentPlanner.plan(total, 4)
        assertEquals(4, segments.size)
        assertEquals(0, segments.first().start)
        assertEquals(total, segments.last().end)
        for (i in 1 until segments.size) {
            assertEquals(segments[i - 1].end, segments[i].start)
        }
        assertEquals(total, segments.sumOf { it.length })
    }

    @Test
    fun smallOrUnknownFileIsSingleSegment() {
        assertEquals(1, SegmentPlanner.plan(3 * mb, 4).size)
        assertEquals(1, SegmentPlanner.plan(0, 4).size)
        assertEquals(
            Long.MAX_VALUE,
            SegmentPlanner.plan(0, 4).first().end
        )
        // 10 MB with 4 connections: min segment size caps at 2.
        assertEquals(2, SegmentPlanner.plan(10 * mb, 4).size)
    }

    @Test
    fun encodeDecodeRoundTripResume() {
        val planned = SegmentPlanner.plan(64 * mb, 4)
        val partial = planned.mapIndexed { index, segment ->
            segment.copy(done = segment.length / (index + 2))
        }
        val decoded = SegmentPlanner.decode(
            SegmentPlanner.encode(partial), 64 * mb
        )
        assertEquals(partial, decoded)
        assertEquals(
            partial.sumOf { it.done },
            SegmentPlanner.downloadedOf(decoded!!)
        )
        // Resume offset is start + done for every segment.
        decoded.forEach {
            assertEquals(it.start + it.done, it.resumeOffset)
        }
    }

    @Test
    fun corruptOrMismatchedStateRejected() {
        assertNull(SegmentPlanner.decode(null, 100))
        assertNull(SegmentPlanner.decode("", 100))
        assertNull(SegmentPlanner.decode("garbage", 100))
        // Gap in tiling.
        assertNull(SegmentPlanner.decode("0-50-10;60-100-0", 100))
        // Done beyond segment length.
        assertNull(SegmentPlanner.decode("0-100-101", 100))
        // State for a different file size (source fallback).
        val encoded = SegmentPlanner.encode(
            SegmentPlanner.plan(64 * mb, 4)
        )
        assertNull(SegmentPlanner.decode(encoded, 32 * mb))
    }

    @Test
    fun adoptExistingPrefixAndContiguous() {
        val planned = SegmentPlanner.plan(64 * mb, 4)
        val adopted = SegmentPlanner.adoptExisting(planned, 20 * mb)
        assertEquals(16 * mb, adopted[0].done)
        assertEquals(4 * mb, adopted[1].done)
        assertEquals(0, adopted[2].done)
        assertEquals(20 * mb, SegmentPlanner.contiguousPrefix(adopted))
        // A hole stops the prefix even if later segments are done.
        val holed = planned.mapIndexed { index, segment ->
            if (index == 2) {
                segment.copy(done = segment.length)
            } else {
                segment
            }
        }
        assertEquals(0, SegmentPlanner.contiguousPrefix(holed))
    }

    @Test
    fun rateAggregationAndEta() {
        val rate = RateAggregator()
        rate.add(1000)
        assertEquals(0, rate.bytesPerSec(10_000))
        rate.add(2000)
        // 2000 bytes in 1000 ms = 2000 B/s.
        assertEquals(2000, rate.bytesPerSec(11_000))
        rate.add(0)
        // Smoothed: (2000 + 0) / 2.
        assertEquals(1000, rate.bytesPerSec(12_000))
        assertEquals(
            65L,
            DownloadLiveState.etaSeconds(130_000, 2000)
        )
        assertNull(DownloadLiveState.etaSeconds(100, 0))
        assertEquals("1:05", DownloadLiveState.formatEta(65))
        assertEquals("1:02:03", DownloadLiveState.formatEta(3723))
    }

    @Test
    fun downloadDefaultsAreFixed() {
        assertEquals(3, DownloadDefaults.MAX_CONCURRENT_DOWNLOADS)
        assertEquals(2, DownloadDefaults.AUTO_RETRY_COUNT)
    }

    @Test
    fun tailRemainingIsOnlyIncompleteSegments() {
        // Nearly finished download (like 703 of 720 MB): only the
        // last segment has a tail left, and downloaded bytes are
        // beyond the contiguous prefix, so the tail must be
        // finished segment-wise, never truncated to the prefix.
        val planned = SegmentPlanner.plan(720 * mb, 4)
        val tail = planned.mapIndexed { index, segment ->
            if (index == 2) {
                segment.copy(done = segment.length - 17 * mb)
            } else {
                segment.copy(done = segment.length)
            }
        }
        assertEquals(703 * mb, SegmentPlanner.downloadedOf(tail))
        assertTrue(
            SegmentPlanner.downloadedOf(tail) >
                SegmentPlanner.contiguousPrefix(tail)
        )
        assertEquals(
            1, tail.count { !it.isComplete }
        )
        assertEquals(17 * mb, tail[2].remaining)
    }

    @Test
    fun trimToRealTotalCompletesPhantomTail() {
        // Listing said 706 MB, real file is 690 MB and every
        // real byte is present: trimming the phantom tail must
        // read complete, not fail as "already downloaded".
        val planned = SegmentPlanner.plan(706 * mb, 4)
        val done = planned.map { segment ->
            segment.copy(
                done = (690 * mb - segment.start)
                    .coerceIn(0, segment.length)
            )
        }
        assertEquals(690 * mb, SegmentPlanner.downloadedOf(done))
        assertTrue(!SegmentPlanner.isComplete(done))
        val trimmed = SegmentPlanner.trimToTotal(done, 690 * mb)
        assertTrue(SegmentPlanner.isComplete(trimmed))
        assertEquals(690 * mb, SegmentPlanner.downloadedOf(trimmed))
        // A real remaining tail stays incomplete after trim.
        val partial = SegmentPlanner.trimToTotal(
            planned, 690 * mb
        )
        assertTrue(!SegmentPlanner.isComplete(partial))
        assertEquals(
            690 * mb,
            partial.sumOf { it.length }
        )
        // Unknown actual total leaves the plan untouched.
        assertEquals(planned, SegmentPlanner.trimToTotal(planned, 0))
    }

    @Test
    fun confirmedTotalPrefersExactProbeOverListing() {
        // 706.8M listing vs 690.3M real file (1024/1000 step).
        assertEquals(
            690_300_000L,
            SegmentPlanner.confirmedTotal(
                690_300_000L, 0, 706_800_000L
            )
        )
        assertEquals(
            690_300_000L,
            SegmentPlanner.confirmedTotal(
                0, 690_300_000L, 706_800_000L
            )
        )
        assertEquals(
            706_800_000L,
            SegmentPlanner.confirmedTotal(0, 0, 706_800_000L)
        )
    }

    @Test
    fun adaptiveConnectionsFollowSpeed() {
        val kb = 1024L
        // Unknown speed keeps the fast defaults.
        assertEquals(4, AdaptiveDownloadPolicy.connectionsFor(4, 0))
        assertEquals(2, AdaptiveDownloadPolicy.connectionsFor(2, 0))
        // Very slow (<256 KB/s): one connection.
        assertEquals(
            1, AdaptiveDownloadPolicy.connectionsFor(4, 100 * kb)
        )
        assertEquals(
            1, AdaptiveDownloadPolicy.connectionsFor(2, 255 * kb)
        )
        // Slow (<1 MB/s): two at most, FTP cap respected.
        assertEquals(
            2, AdaptiveDownloadPolicy.connectionsFor(4, 512 * kb)
        )
        assertEquals(
            2, AdaptiveDownloadPolicy.connectionsFor(2, 512 * kb)
        )
        // Fast: protocol maximum.
        assertEquals(
            4, AdaptiveDownloadPolicy.connectionsFor(4, 5 * mb)
        )
    }

    @Test
    fun adaptiveQueueHoldsBackOnSlowLink() {
        val kb = 1024L
        assertEquals(
            3, AdaptiveDownloadPolicy.concurrentDownloadsFor(0)
        )
        assertEquals(
            1,
            AdaptiveDownloadPolicy.concurrentDownloadsFor(300 * kb)
        )
        assertEquals(
            2, AdaptiveDownloadPolicy.concurrentDownloadsFor(1 * mb)
        )
        assertEquals(
            3, AdaptiveDownloadPolicy.concurrentDownloadsFor(10 * mb)
        )
    }

    @Test
    fun adaptivePlanTilesWithSmallSegmentsOnSlowLink() {
        val kb = 1024L
        val total = 700 * mb
        // Known very slow: 2 MB target, capped at 64 segments,
        // still far smaller than the old quarter-file segments.
        val slow = SegmentPlanner.planAdaptive(total, 100 * kb, false)
        assertEquals(64, slow.size)
        assertEquals(total, slow.sumOf { it.length })
        assertEquals(0, slow.first().start)
        assertEquals(total, slow.last().end)
        for (i in 1 until slow.size) {
            assertEquals(slow[i - 1].end, slow[i].start)
        }
        assertTrue(slow.all { it.length < 12 * mb })
        // FTP pays a login per segment: lower cap.
        val ftp = SegmentPlanner.planAdaptive(total, 100 * kb, true)
        assertEquals(16, ftp.size)
        assertEquals(total, ftp.sumOf { it.length })
        // Fast/unknown: 16 MB target.
        val fast = SegmentPlanner.planAdaptive(total, 0, false)
        assertEquals(44, fast.size)
        // Small file stays one segment; state round-trips.
        assertEquals(
            1, SegmentPlanner.planAdaptive(3 * mb, 100 * kb, false).size
        )
        assertEquals(
            slow,
            SegmentPlanner.decode(SegmentPlanner.encode(slow), total)
        )
    }

    @Test
    fun adaptiveConcurrencyHysteresis() {
        val kb = 1024L
        val adaptive = AdaptiveConcurrency(4)
        assertEquals(4, adaptive.current)
        // No sample: unchanged.
        assertEquals(4, adaptive.update(0, 0))
        // Sustained very slow shrinks to 1 after the 3s hold,
        // not on the first sample.
        assertEquals(4, adaptive.update(100 * kb, 1_000))
        assertEquals(4, adaptive.update(100 * kb, 3_999))
        assertEquals(1, adaptive.update(100 * kb, 4_000))
        // A brief spike does not grow the pool back.
        assertEquals(1, adaptive.update(5 * mb, 5_000))
        assertEquals(1, adaptive.update(100 * kb, 6_000))
        // Sustained fast grows back only after the 8s hold.
        assertEquals(1, adaptive.update(5 * mb, 7_000))
        assertEquals(1, adaptive.update(5 * mb, 14_999))
        assertEquals(4, adaptive.update(5 * mb, 15_000))
        // Starting already adapted from a remembered slow speed.
        val remembered = AdaptiveConcurrency(
            4,
            AdaptiveDownloadPolicy.connectionsFor(4, 100 * kb)
        )
        assertEquals(1, remembered.current)
    }

    @Test
    fun retryBackoffGrowsAndCaps() {
        assertTrue(
            DownloadRetry.backoffMs(1) < DownloadRetry.backoffMs(2)
        )
        assertTrue(
            DownloadRetry.backoffMs(2) < DownloadRetry.backoffMs(3)
        )
        assertEquals(
            DownloadRetry.backoffMs(5),
            DownloadRetry.backoffMs(9)
        )
    }

    @Test
    fun repeatedDownloadTapNeverDuplicates() {
        fun item(id: Long, status: DownloadStatus) = DownloadItem(
            id = id, mediaId = 1, sourceId = 7, title = "t",
            fileName = "f.mkv", localPath = "/tmp/f.mkv",
            totalBytes = 100, downloadedBytes = 0, status = status
        )
        val active = item(1, DownloadStatus.DOWNLOADING)
        assertEquals(
            active,
            DownloadDedupe.existingForSource(listOf(active), 7)
        )
        assertTrue(DownloadDedupe.blocksNew(active))
        assertTrue(
            DownloadDedupe.blocksNew(
                item(2, DownloadStatus.COMPLETED)
            )
        )
        // Failed/cancelled may be retried as a fresh download.
        assertTrue(
            !DownloadDedupe.blocksNew(item(3, DownloadStatus.FAILED))
        )
        assertEquals(
            null, DownloadDedupe.existingForSource(listOf(active), 8)
        )
    }
}
