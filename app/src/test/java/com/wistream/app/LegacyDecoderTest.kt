package com.wistream.app

import com.wistream.app.player.BufferLogic
import com.wistream.app.player.LegacyDecoderPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyDecoderTest {

    @Test
    fun legacyCodecsMayUseSoftwareFallback() {
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareFallback("video/mp4v-es")
        )
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareFallback("video/3gpp")
        )
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareFallback("video/mpeg2")
        )
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareFallback("VIDEO/MP4V-ES")
        )
    }

    @Test
    fun modernCodecsEligibleButHardwareWins() {
        // Eligible for FFmpeg only when hardware cannot
        // decode the profile; route() keeps hardware first.
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareFallback("video/avc")
        )
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareFallback("video/hevc")
        )
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareFallback("video/av01")
        )
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareFallback("video/prores")
        )
        // Dolby Vision is excluded by direction.
        assertFalse(
            LegacyDecoderPolicy.allowSoftwareFallback(
                "video/dolby-vision"
            )
        )
        assertFalse(
            LegacyDecoderPolicy.allowSoftwareFallback("audio/mp4a-latm")
        )
    }

    @Test
    fun requiredProfileParsesModernCodecStrings() {
        // Hi10P / High 4:2:2 / High 4:4:4.
        assertEquals(
            16,
            LegacyDecoderPolicy.requiredProfile(
                "video/avc", "avc1.6e0033"
            )
        )
        assertEquals(
            32,
            LegacyDecoderPolicy.requiredProfile(
                "video/avc", "avc1.7a0033"
            )
        )
        assertEquals(
            64,
            LegacyDecoderPolicy.requiredProfile(
                "video/avc", "avc1.f40033"
            )
        )
        assertEquals(
            8,
            LegacyDecoderPolicy.requiredProfile(
                "video/avc", "avc1.640033"
            )
        )
        // HEVC Main / Main10 / Rext.
        assertEquals(
            1,
            LegacyDecoderPolicy.requiredProfile(
                "video/hevc", "hvc1.1.6.L150"
            )
        )
        assertEquals(
            2,
            LegacyDecoderPolicy.requiredProfile(
                "video/hevc", "hvc1.2.4.L150"
            )
        )
        assertEquals(
            -1,
            LegacyDecoderPolicy.requiredProfile(
                "video/hevc", "hvc1.4.10.L150"
            )
        )
        // VP9 profile 2/3, AV1 professional.
        assertEquals(
            4,
            LegacyDecoderPolicy.requiredProfile(
                "video/x-vnd.on2.vp9", "vp09.02.10.10"
            )
        )
        assertEquals(
            8,
            LegacyDecoderPolicy.requiredProfile(
                "video/x-vnd.on2.vp9", "vp09.03.10.10"
            )
        )
        assertEquals(
            -1,
            LegacyDecoderPolicy.requiredProfile(
                "video/av01", "av01.2.08M.10"
            )
        )
        assertEquals(
            null,
            LegacyDecoderPolicy.requiredProfile(
                "video/mp4v-es", "mpeg4"
            )
        )
    }

    @Test
    fun legacyFailureMidFileRetriesFromStartOnce() {
        assertTrue(
            LegacyDecoderPolicy.shouldRetryFromStart(
                "video/mp4v-es", 32_000, alreadyRetried = false
            )
        )
        assertFalse(
            LegacyDecoderPolicy.shouldRetryFromStart(
                "video/mp4v-es", 32_000, alreadyRetried = true
            )
        )
        assertFalse(
            LegacyDecoderPolicy.shouldRetryFromStart(
                "video/mp4v-es", 0, alreadyRetried = false
            )
        )
        assertTrue(
            LegacyDecoderPolicy.shouldRetryFromStart(
                "video/avc", 32_000, alreadyRetried = false
            )
        )
        assertFalse(
            LegacyDecoderPolicy.shouldRetryFromStart(
                "video/dolby-vision", 32_000,
                alreadyRetried = false
            )
        )
    }

    @Test
    fun softwareDecoderNamesAreLabelledSw() {
        assertTrue(
            LegacyDecoderPolicy.isSoftwareDecoderName(
                "c2.android.mpeg4.decoder"
            )
        )
        assertFalse(
            LegacyDecoderPolicy.isSoftwareDecoderName(
                "c2.qti.hevc.decoder"
            )
        )
    }

    @Test
    fun bufferingPercentIsAheadOfPlayheadNotWholeFile() {
        // Seek near end: buffered at 72% of file must not
        // read as stuck 72% download progress.
        assertEquals(0, BufferLogic.aheadPercent(950_000, 720_000, 1_000_000))
        assertEquals(100, BufferLogic.aheadPercent(950_000, 1_000_000, 1_000_000))
        assertEquals(50, BufferLogic.aheadPercent(0, 500_000, 1_000_000))
        assertEquals(30_000L, BufferLogic.aheadMs(10_000, 40_000))
    }

    @Test
    fun seekClampedAwayFromEndAndResumeRolledBack() {
        assertEquals(995_000L, BufferLogic.clampSeekMs(999_000, 1_000_000))
        assertEquals(500_000L, BufferLogic.clampSeekMs(500_000, 1_000_000))
        assertEquals(940_000L, BufferLogic.safeResumeMs(990_000, 1_000_000))
        assertEquals(500_000L, BufferLogic.safeResumeMs(500_000, 1_000_000))
    }

    @Test
    fun stuckBufferingWatchdogFiresOnce() {
        // Threshold is 45s (matches the player watchdog).
        assertTrue(BufferLogic.isStuckBuffering(true, true, 46_000, 0, false))
        assertFalse(BufferLogic.isStuckBuffering(true, true, 46_000, 0, true))
        assertFalse(BufferLogic.isStuckBuffering(true, true, 30_000, 0, false))
        assertFalse(BufferLogic.isStuckBuffering(false, true, 30_000, 0, false))
        assertFalse(BufferLogic.isStuckBuffering(true, false, 30_000, 0, false))
        assertFalse(BufferLogic.isStuckBuffering(true, true, 10_000, 0, false))
    }

    @Test
    fun recoveryRollsBackInStagesKeepingResume() {
        // Stuck at 22:42: stages land 10s/30s/60s earlier,
        // never straight at 0:00.
        val stuck = 22 * 60_000L + 42_000L
        assertEquals(stuck - 10_000, BufferLogic.recoveryTargetMs(stuck, 0))
        assertEquals(stuck - 30_000, BufferLogic.recoveryTargetMs(stuck, 1))
        assertEquals(stuck - 60_000, BufferLogic.recoveryTargetMs(stuck, 2))
        assertEquals(0L, BufferLogic.recoveryTargetMs(45_000, 2))
        assertTrue(BufferLogic.canRecoverDecoder(true, stuck, 0))
        assertTrue(BufferLogic.canRecoverDecoder(true, stuck, 2))
        assertFalse(BufferLogic.canRecoverDecoder(true, stuck, 3))
        // Modern hardware decoding gets one rollback.
        assertTrue(BufferLogic.canRecoverDecoder(false, stuck, 0))
        assertFalse(BufferLogic.canRecoverDecoder(false, stuck, 1))
        assertFalse(BufferLogic.canRecoverDecoder(true, 2_000, 0))
    }

    @Test
    fun decoderStallNeedsFullBufferAndNoProgress() {
        // 61.5 Mbps, buffer full ahead, position frozen:
        // decoder wedge, recover by rollback.
        assertTrue(
            BufferLogic.isDecoderStall(
                true, true, 12_000, 30_000, 0, 0, 60_000
            )
        )
        // Thin buffer still filling: slow network, wait.
        assertFalse(
            BufferLogic.isDecoderStall(
                true, true, 12_000, 4_000, 0, 0, 60_000
            )
        )
        // Position moving: not a stall.
        assertFalse(
            BufferLogic.isDecoderStall(
                true, true, 12_000, 30_000, 5_000, 0, 60_000
            )
        )
        // Too soon after the last rollback: give it time.
        assertFalse(
            BufferLogic.isDecoderStall(
                true, true, 12_000, 30_000, 0, 1, 5_000
            )
        )
        // Stages exhausted: stuck error may surface.
        assertFalse(
            BufferLogic.isDecoderStall(
                true, true, 12_000, 30_000, 0, 3, 60_000
            )
        )
    }

    @Test
    fun retryBudgetResetsAfterRealPlayback() {
        assertFalse(BufferLogic.shouldResetRetries(9_000, 0))
        assertTrue(BufferLogic.shouldResetRetries(10_000, 0))
        assertTrue(BufferLogic.shouldResetRetries(0, 15_000))
        assertFalse(BufferLogic.shouldResetRetries(0, 14_000))
    }

    @Test
    fun routingPhoneHardwareFirstUnsupportedLegacyDirectFfmpeg() {
        // Phone hardware supports it: phone decoder, even legacy.
        assertEquals(
            LegacyDecoderPolicy.Route.PHONE_HARDWARE,
            LegacyDecoderPolicy.route(
                "video/mp4v-es", true, ffmpegAvailable = true
            )
        )
        assertEquals(
            LegacyDecoderPolicy.Route.PHONE_HARDWARE,
            LegacyDecoderPolicy.route(
                "video/avc", true, ffmpegAvailable = true
            )
        )
        // No phone hardware + legacy: FFmpeg from the start.
        assertEquals(
            LegacyDecoderPolicy.Route.FFMPEG,
            LegacyDecoderPolicy.route(
                "video/mp4v-es", false, ffmpegAvailable = true
            )
        )
        // Modern profile with no hardware goes to FFmpeg.
        assertEquals(
            LegacyDecoderPolicy.Route.FFMPEG,
            LegacyDecoderPolicy.route(
                "video/hevc", false, ffmpegAvailable = true
            )
        )
        // Dolby Vision never goes to FFmpeg.
        assertEquals(
            LegacyDecoderPolicy.Route.PHONE_SOFTWARE,
            LegacyDecoderPolicy.route(
                "video/dolby-vision", false,
                ffmpegAvailable = true
            )
        )
        // FFmpeg unavailable: old phone software fallback.
        assertEquals(
            LegacyDecoderPolicy.Route.PHONE_SOFTWARE,
            LegacyDecoderPolicy.route(
                "video/mp4v-es", false, ffmpegAvailable = false
            )
        )
        assertEquals(
            "video/mp4v-es",
            LegacyDecoderPolicy.canonicalMime("video/divx")
        )
    }

    @Test
    fun ffmpegRendererMapsNormalCodecs() {
        assertEquals(
            "mpeg4",
            com.wistream.app.player.legacy.FfmpegLegacy
                .codecNameForMime("video/mp4v-es")
        )
        assertEquals(
            "mpeg2video",
            com.wistream.app.player.legacy.FfmpegLegacy
                .codecNameForMime("video/mpeg2")
        )
        assertEquals(
            "h264",
            com.wistream.app.player.legacy.FfmpegLegacy
                .codecNameForMime("video/avc")
        )
        assertEquals(
            "hevc",
            com.wistream.app.player.legacy.FfmpegLegacy
                .codecNameForMime("video/hevc")
        )
        assertEquals(
            "prores",
            com.wistream.app.player.legacy.FfmpegLegacy
                .codecNameForMime("video/prores")
        )
        assertEquals(
            "ffv1",
            com.wistream.app.player.legacy.FfmpegLegacy
                .codecNameForMime("video/x-ffmpeg-ffv1")
        )
        assertEquals(
            null,
            com.wistream.app.player.legacy.FfmpegLegacy
                .codecNameForMime("video/dolby-vision")
        )
        assertTrue(
            LegacyDecoderPolicy.isSoftwareDecoderName("ffmpeg-mpeg4")
        )
    }

    @Test
    fun fastSpeedSkipsNonReferenceFrames() {
        assertFalse(
            com.wistream.app.player.legacy.FfmpegLegacy
                .shouldSkipNonRef(1.0f)
        )
        assertFalse(
            com.wistream.app.player.legacy.FfmpegLegacy
                .shouldSkipNonRef(1.25f)
        )
        assertTrue(
            com.wistream.app.player.legacy.FfmpegLegacy
                .shouldSkipNonRef(1.5f)
        )
        assertTrue(
            com.wistream.app.player.legacy.FfmpegLegacy
                .shouldSkipNonRef(2.0f)
        )
    }

    @Test
    fun startStallNeedsDataFlowingAndNoFirstFrame() {
        // Episode switch: buffering 9s at 0:00, 30s
        // buffered ahead, never played: reopen.
        assertTrue(
            BufferLogic.isStartStall(
                true, true, false, 9_000, 30_000, 0, 0
            )
        )
        // Thin buffer: slow connection, wait.
        assertFalse(
            BufferLogic.isStartStall(
                true, true, false, 9_000, 1_000, 0, 0
            )
        )
        // Already played frames: mid-file logic owns it.
        assertFalse(
            BufferLogic.isStartStall(
                true, true, true, 9_000, 30_000, 0, 0
            )
        )
        // Too soon / attempts exhausted / paused.
        assertFalse(
            BufferLogic.isStartStall(
                true, true, false, 5_000, 30_000, 0, 0
            )
        )
        assertFalse(
            BufferLogic.isStartStall(
                true, true, false, 9_000, 30_000, 2, 60_000
            )
        )
        assertFalse(
            BufferLogic.isStartStall(
                true, false, false, 9_000, 30_000, 0, 0
            )
        )
        // Second attempt needs spacing.
        assertFalse(
            BufferLogic.isStartStall(
                true, true, false, 9_000, 30_000, 1, 3_000
            )
        )
        assertTrue(
            BufferLogic.isStartStall(
                true, true, false, 9_000, 30_000, 1, 9_000
            )
        )
    }
}
