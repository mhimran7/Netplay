package com.wistream.app

import com.wistream.app.data.AdaptiveBufferLogic
import com.wistream.app.data.BufferProfile
import com.wistream.app.data.LowSpeedTracker
import com.wistream.app.data.SourceCandidate
import com.wistream.app.data.SourceOrdering
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptivePlaybackTest {

    private fun candidate(
        id: Long,
        rank: Int,
        sizeBytes: Long = 0,
        success: Int = 0,
        failure: Int = 0
    ) = SourceCandidate(id, id, rank, sizeBytes, success, failure)

    @Test
    fun requiredBitratePrefersFormatThenFileAverageThenRank() {
        // HLS/DASH selected rendition bitrate wins.
        assertEquals(
            5_000_000L,
            AdaptiveBufferLogic.requiredBitrateBps(
                5_000_000, 900_000_000, 3_600_000, 3
            )
        )
        // Progressive file: 900 MB over 1 hour = 2 Mbps.
        assertEquals(
            2_000_000L,
            AdaptiveBufferLogic.requiredBitrateBps(
                0, 900_000_000, 3_600_000, 3
            )
        )
        // Nothing measured yet: typical value for the rank.
        assertEquals(
            6_000_000L,
            AdaptiveBufferLogic.requiredBitrateBps(0, 0, 0, 3)
        )
        assertEquals(
            1_500_000L,
            AdaptiveBufferLogic.requiredBitrateBps(0, 0, 0, 1)
        )
    }

    @Test
    fun bufferTargetsGrowReservoirInsideSameByteCap() {
        val normal = AdaptiveBufferLogic.targets(
            BufferProfile.NORMAL
        )
        val low = AdaptiveBufferLogic.targets(BufferProfile.LOW)
        val veryLow = AdaptiveBufferLogic.targets(
            BufferProfile.VERY_LOW
        )
        assertTrue(low.maxBufferMs > normal.maxBufferMs)
        assertTrue(veryLow.maxBufferMs > low.maxBufferMs)
        assertTrue(
            veryLow.bufferForPlaybackAfterRebufferMs >
                low.bufferForPlaybackAfterRebufferMs
        )
        // Memory ceiling never grows.
        assertEquals(
            normal.targetBufferBytes, low.targetBufferBytes
        )
        assertEquals(
            normal.targetBufferBytes, veryLow.targetBufferBytes
        )
        // Startup stays fast in every profile.
        assertTrue(veryLow.bufferForPlaybackMs <= 1_500)
    }

    @Test
    fun profileFromSpeedRatio() {
        assertEquals(
            BufferProfile.NORMAL,
            AdaptiveBufferLogic.profileForSpeed(0, 6_000_000, 0)
        )
        assertEquals(
            BufferProfile.VERY_LOW,
            AdaptiveBufferLogic.profileForSpeed(
                2_000_000, 6_000_000, 0
            )
        )
        assertEquals(
            BufferProfile.LOW,
            AdaptiveBufferLogic.profileForSpeed(
                5_000_000, 6_000_000, 0
            )
        )
        // Barely sustaining with a healthy reservoir is fine.
        assertEquals(
            BufferProfile.NORMAL,
            AdaptiveBufferLogic.profileForSpeed(
                6_600_000, 6_000_000, 40_000
            )
        )
        assertEquals(
            BufferProfile.LOW,
            AdaptiveBufferLogic.profileForSpeed(
                6_600_000, 6_000_000, 5_000
            )
        )
        assertEquals(
            BufferProfile.NORMAL,
            AdaptiveBufferLogic.profileForSpeed(
                20_000_000, 6_000_000, 0
            )
        )
    }

    @Test
    fun abrCapOnlyWhenSpeedCannotSustainSelected() {
        assertEquals(
            0,
            AdaptiveBufferLogic.abrCapBps(10_000_000, 6_000_000, 800_000)
        )
        assertEquals(
            0,
            AdaptiveBufferLogic.abrCapBps(0, 6_000_000, 800_000)
        )
        // 2 Mbps measured -> cap near 1.7 Mbps.
        assertEquals(
            1_700_000,
            AdaptiveBufferLogic.abrCapBps(2_000_000, 6_000_000, 800_000)
        )
        // Never below the lowest rendition.
        assertEquals(
            800_000,
            AdaptiveBufferLogic.abrCapBps(500_000, 6_000_000, 800_000)
        )
    }

    @Test
    fun bufferBuildingMeansGrowingAtAnySize() {
        assertTrue(AdaptiveBufferLogic.isBufferBuilding(2_000, 5_000))
        assertFalse(AdaptiveBufferLogic.isBufferBuilding(5_000, 5_000))
        assertFalse(AdaptiveBufferLogic.isBufferBuilding(5_000, 3_000))
        // Fast server filling a large buffer is still data
        // arriving; the watchdog must not fail that spell.
        // A large buffer that stops growing with no frames
        // is the decoder-stall path, tested separately.
        assertTrue(
            AdaptiveBufferLogic.isBufferBuilding(20_000, 25_000)
        )
    }

    private fun LowSpeedTracker.sample(
        nowMs: Long,
        networkBps: Long = 2_000_000,
        requiredBps: Long = 6_000_000,
        buffering: Boolean = true,
        playing: Boolean = false,
        aheadMs: Long = 2_000,
        hasLower: Boolean = true
    ) = onSample(
        nowMs, networkBps, requiredBps, buffering, playing,
        aheadMs, hasLower
    )

    @Test
    fun suggestionThenAutoSwitchAfterSustainedLowSpeed() {
        val tracker = LowSpeedTracker()
        var decision = tracker.sample(1_000)
        assertEquals(BufferProfile.VERY_LOW, decision.profile)
        assertFalse(decision.suggestLowerQuality)
        // 7s of low speed: still no suggestion.
        decision = tracker.sample(8_000)
        assertFalse(decision.suggestLowerQuality)
        // 8s: suggestion appears, no switch yet.
        decision = tracker.sample(9_000)
        assertTrue(decision.suggestLowerQuality)
        assertFalse(decision.autoSwitch)
        // Ignored for the grace period, still low: switch.
        decision = tracker.sample(20_000)
        assertTrue(decision.suggestLowerQuality)
        assertFalse(decision.autoSwitch)
        decision = tracker.sample(21_000)
        assertTrue(decision.autoSwitch)
    }

    @Test
    fun keepDismissesSuggestionAndAutoSwitch() {
        val tracker = LowSpeedTracker()
        tracker.sample(1_000)
        assertTrue(tracker.sample(9_000).suggestLowerQuality)
        tracker.dismissSuggestion()
        val decision = tracker.sample(60_000)
        assertFalse(decision.suggestLowerQuality)
        assertFalse(decision.autoSwitch)
        // Buffer profile still adapts.
        assertEquals(BufferProfile.VERY_LOW, decision.profile)
    }

    @Test
    fun recoveryWithdrawsSuggestionAndProfile() {
        val tracker = LowSpeedTracker()
        tracker.sample(1_000)
        assertTrue(tracker.sample(9_000).suggestLowerQuality)
        val recovered = tracker.sample(
            12_000,
            networkBps = 20_000_000,
            buffering = false,
            playing = true,
            aheadMs = 40_000
        )
        assertFalse(recovered.suggestLowerQuality)
        assertFalse(recovered.autoSwitch)
        assertEquals(BufferProfile.NORMAL, recovered.profile)
    }

    @Test
    fun noLowerQualityMeansBufferOnly() {
        val tracker = LowSpeedTracker()
        tracker.sample(1_000, hasLower = false)
        val decision = tracker.sample(60_000, hasLower = false)
        assertFalse(decision.suggestLowerQuality)
        assertFalse(decision.autoSwitch)
        assertEquals(BufferProfile.VERY_LOW, decision.profile)
    }

    @Test
    fun healthyBufferDoesNotSuggestEvenIfSpeedDips() {
        val tracker = LowSpeedTracker()
        // Playing with 30s ahead: speed below requirement
        // drains the reservoir slowly, no suggestion yet.
        var decision = tracker.sample(
            1_000, buffering = false, playing = true,
            aheadMs = 30_000
        )
        decision = tracker.sample(
            30_000, buffering = false, playing = true,
            aheadMs = 30_000
        )
        assertFalse(decision.suggestLowerQuality)
        assertFalse(decision.autoSwitch)
    }

    @Test
    fun pausedTimeNeverSuggestsOrSwitches() {
        val tracker = LowSpeedTracker()
        tracker.sample(1_000)
        assertTrue(tracker.sample(9_000).suggestLowerQuality)
        val paused = tracker.sample(
            60_000, buffering = false, playing = false
        )
        assertFalse(paused.suggestLowerQuality)
        assertFalse(paused.autoSwitch)
    }

    @Test
    fun repeatedStallsRaiseProfileWithoutSpeedData() {
        val tracker = LowSpeedTracker()
        // Play, then stall three times within the window.
        tracker.sample(
            1_000, networkBps = 0, buffering = false,
            playing = true, aheadMs = 30_000
        )
        var now = 2_000L
        var decision = tracker.sample(now, networkBps = 0)
        repeat(2) {
            now += 5_000
            tracker.sample(
                now, networkBps = 0, buffering = false,
                playing = true, aheadMs = 30_000
            )
            now += 5_000
            decision = tracker.sample(now, networkBps = 0)
        }
        assertEquals(BufferProfile.VERY_LOW, decision.profile)
        // Unknown speed never suggests a quality drop.
        assertFalse(decision.suggestLowerQuality)
    }

    @Test
    fun lowerQualityStepsDownOrFitsMeasuredSpeed() {
        val all = listOf(
            candidate(1, rank = 3),
            candidate(2, rank = 2),
            candidate(3, rank = 1),
            candidate(4, rank = 3)
        )
        // No speed known: one step down (1080p -> 720p).
        assertEquals(
            2L,
            SourceOrdering.lowerQuality(
                all, all[0], emptySet()
            )?.sourceId
        )
        // 2 Mbps: 720p (typical 3 Mbps) does not fit,
        // 480p (1.5 Mbps) does.
        assertEquals(
            3L,
            SourceOrdering.lowerQuality(
                all, all[0], emptySet(), networkBps = 2_000_000
            )?.sourceId
        )
        // Nothing fits: lowest quality available.
        assertEquals(
            3L,
            SourceOrdering.lowerQuality(
                all, all[0], emptySet(), networkBps = 500_000
            )?.sourceId
        )
        // Already lowest: nothing to suggest.
        assertNull(
            SourceOrdering.lowerQuality(all, all[2], emptySet())
        )
    }

    @Test
    fun lowerQualityPrefersUntriedThenReliable() {
        val all = listOf(
            candidate(1, rank = 3),
            candidate(2, rank = 2, success = 10),
            candidate(3, rank = 2, success = 0, failure = 5)
        )
        assertEquals(
            2L,
            SourceOrdering.lowerQuality(
                all, all[0], emptySet()
            )?.sourceId
        )
        // Reliable one already tried: untried wins.
        assertEquals(
            3L,
            SourceOrdering.lowerQuality(
                all, all[0], setOf(2L)
            )?.sourceId
        )
    }
}
