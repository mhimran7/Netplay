package com.wistream.app

import com.wistream.app.data.SyncSettings
import com.wistream.app.data.TimeDisplayLogic
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncTest {

    @Test
    fun positionClampsToRange() {
        assertEquals(
            SyncSettings.POSITION_MIN,
            SyncSettings.clampPosition(0f), 0.0001f
        )
        assertEquals(
            SyncSettings.POSITION_MAX,
            SyncSettings.clampPosition(1f), 0.0001f
        )
        assertEquals(
            SyncSettings.POSITION_DEFAULT,
            SyncSettings.clampPosition(Float.NaN), 0.0001f
        )
        assertEquals(
            0.20f, SyncSettings.clampPosition(0.20f), 0.0001f
        )
    }

    @Test
    fun delaysClampToRange() {
        assertEquals(
            -5_000, SyncSettings.clampSubtitleDelayMs(-99_000)
        )
        assertEquals(
            5_000, SyncSettings.clampSubtitleDelayMs(99_000)
        )
        assertEquals(-2_000, SyncSettings.clampAudioDelayMs(-9_999))
        assertEquals(2_000, SyncSettings.clampAudioDelayMs(9_999))
        assertEquals(250, SyncSettings.clampAudioDelayMs(250))
    }

    @Test
    fun positiveAudioDelayDelaysPcmOnly() {
        assertEquals(500, SyncSettings.audioPcmDelayMs(500))
        assertEquals(0, SyncSettings.videoDelayMs(500))
        assertEquals(0, SyncSettings.audioPcmDelayMs(0))
        assertEquals(0, SyncSettings.videoDelayMs(0))
    }

    @Test
    fun negativeAudioDelayHoldsVideoBack() {
        assertEquals(0, SyncSettings.audioPcmDelayMs(-500))
        assertEquals(500, SyncSettings.videoDelayMs(-500))
    }

    @Test
    fun subtitleShiftFollowsPictureAndOwnDelay() {
        // No audio delay: only the subtitle delay shifts.
        assertEquals(300, SyncSettings.subtitleShiftMs(300, 0))
        assertEquals(-300, SyncSettings.subtitleShiftMs(-300, 0))
        // Audio later: picture unchanged, subtitle unchanged.
        assertEquals(300, SyncSettings.subtitleShiftMs(300, 500))
        // Audio earlier: video held 500ms, subtitle follows it.
        assertEquals(800, SyncSettings.subtitleShiftMs(300, -500))
        assertEquals(200, SyncSettings.subtitleShiftMs(-300, -500))
    }

    @Test
    fun rightTimeTogglesRemainingAndTotal() {
        // 9:42 into a 1:26:20 movie: 1:16:38 remains.
        val position = (9 * 60 + 42) * 1000L
        val duration = (3600 + 26 * 60 + 20) * 1000L
        assertEquals(
            "-1:16:38",
            TimeDisplayLogic.rightLabel(false, position, duration)
        )
        assertEquals(
            "1:26:20",
            TimeDisplayLogic.rightLabel(true, position, duration)
        )
        // Past the end never shows negative remaining.
        assertEquals(
            "-0:00",
            TimeDisplayLogic.rightLabel(false, duration + 5000, duration)
        )
    }
}
