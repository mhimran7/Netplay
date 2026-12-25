package com.wistream.app.data

/**
 * Low-internet playback policy (pure, unit-tested).
 *
 * Two levers, in order:
 * 1. Adaptive buffer: when the measured speed cannot sustain
 *    the current quality, keep a bigger reservoir and wait
 *    for more buffered media before resuming after a stall,
 *    so stalls are rarer (one longer wait instead of many
 *    short ones). The byte cap never grows, so memory use
 *    is unchanged; a lower quality simply fits more seconds
 *    inside the same cap.
 * 2. Lower quality: if speed stays below what the current
 *    quality needs, suggest the best lower-quality source
 *    that fits the measured speed; if the suggestion is
 *    ignored and speed stays low, switch automatically
 *    (keeping position). Dismissing the suggestion stops
 *    both for that source.
 */

enum class BufferProfile { NORMAL, LOW, VERY_LOW }

data class BufferTargets(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    val targetBufferBytes: Int
)

object AdaptiveBufferLogic {

    /** Same memory ceiling in every profile. */
    const val TARGET_BUFFER_BYTES = 64 * 1024 * 1024

    fun targets(profile: BufferProfile): BufferTargets =
        when (profile) {
            // Existing LAN/ISP tuning: start fast.
            BufferProfile.NORMAL -> BufferTargets(
                minBufferMs = 20_000,
                maxBufferMs = 60_000,
                bufferForPlaybackMs = 1_000,
                bufferForPlaybackAfterRebufferMs = 2_500,
                targetBufferBytes = TARGET_BUFFER_BYTES
            )
            BufferProfile.LOW -> BufferTargets(
                minBufferMs = 30_000,
                maxBufferMs = 90_000,
                bufferForPlaybackMs = 1_000,
                bufferForPlaybackAfterRebufferMs = 6_000,
                targetBufferBytes = TARGET_BUFFER_BYTES
            )
            BufferProfile.VERY_LOW -> BufferTargets(
                minBufferMs = 45_000,
                maxBufferMs = 120_000,
                bufferForPlaybackMs = 1_500,
                bufferForPlaybackAfterRebufferMs = 10_000,
                targetBufferBytes = TARGET_BUFFER_BYTES
            )
        }

    /**
     * Bitrate the current quality needs, best evidence first:
     * the selected format's own bitrate (HLS/DASH), then the
     * file's average bitrate (size over duration, progressive
     * files), then a typical value for the quality rank
     * (0 SD, 1 480p, 2 720p, 3 1080p, 4 1440p, 5 4K).
     * 0 only when nothing at all is known.
     */
    fun requiredBitrateBps(
        formatBitrateBps: Long,
        sizeBytes: Long,
        durationMs: Long,
        qualityRank: Int
    ): Long {
        if (formatBitrateBps > 0) return formatBitrateBps
        if (sizeBytes > 0 && durationMs > 60_000) {
            return sizeBytes * 8_000 / durationMs
        }
        return when {
            qualityRank <= 0 -> 800_000L
            qualityRank == 1 -> 1_500_000L
            qualityRank == 2 -> 3_000_000L
            qualityRank == 3 -> 6_000_000L
            qualityRank == 4 -> 10_000_000L
            else -> 20_000_000L
        }
    }

    /**
     * Profile from speed alone. Unknown speed/requirement
     * stays NORMAL here; repeated stalls still raise the
     * profile in [LowSpeedTracker].
     */
    fun profileForSpeed(
        networkBps: Long,
        requiredBps: Long,
        bufferedAheadMs: Long
    ): BufferProfile {
        if (networkBps <= 0 || requiredBps <= 0) {
            return BufferProfile.NORMAL
        }
        val ratio = networkBps.toDouble() / requiredBps
        return when {
            ratio < 0.6 -> BufferProfile.VERY_LOW
            ratio < 1.0 -> BufferProfile.LOW
            // Barely sustaining: only a problem when the
            // reservoir is already thin.
            ratio < 1.25 && bufferedAheadMs < 15_000 ->
                BufferProfile.LOW
            else -> BufferProfile.NORMAL
        }
    }

    /**
     * Cap for adaptive (HLS/DASH) rendition selection when
     * speed cannot sustain the selected rendition, so the
     * player drops quality promptly instead of stalling.
     * 0 = no cap. Never below the lowest rendition, so a
     * track always remains selectable.
     */
    fun abrCapBps(
        networkBps: Long,
        selectedBps: Long,
        lowestBps: Long
    ): Int {
        if (networkBps <= 0 || selectedBps <= 0) return 0
        if (networkBps >= selectedBps * 1.15) return 0
        val cap = (networkBps * 0.85).toLong()
        return maxOf(cap, lowestBps).toInt()
            .coerceAtLeast(200_000)
    }

    /**
     * A buffering spell is "building" (data arriving, worth
     * waiting for) while the buffered-ahead amount grows,
     * at any size. The old thin-buffer cap meant a fast
     * server (60+ Mbps on an SD file) filled past the cap
     * in a second, growth stopped counting, and the stuck
     * watchdog then failed a spell data was still feeding.
     * A large buffer that stops growing with no frames is
     * caught separately as a decoder stall.
     */
    fun isBufferBuilding(
        previousAheadMs: Long,
        aheadMs: Long
    ): Boolean = aheadMs > previousAheadMs
}

/**
 * Sustained-low-speed detector, sampled about once a second
 * by the player screen. One slow second never triggers
 * anything; the suggestion needs [SUGGEST_AFTER_MS] of
 * continuous low speed with a thin/empty buffer, and the
 * automatic switch needs a further [AUTO_SWITCH_GRACE_MS]
 * after the suggestion while speed is still low.
 */
class LowSpeedTracker {

    data class Decision(
        val profile: BufferProfile = BufferProfile.NORMAL,
        val suggestLowerQuality: Boolean = false,
        val autoSwitch: Boolean = false
    )

    private var profile = BufferProfile.NORMAL
    private var lowSinceMs = 0L
    private var suggestedAtMs = 0L
    private var dismissed = false
    private var hasPlayed = false
    private var wasBuffering = false
    private val stallTimesMs = mutableListOf<Long>()

    /** New source (manual pick, fallback, auto-switch). */
    fun resetForSource() {
        profile = BufferProfile.NORMAL
        lowSinceMs = 0L
        suggestedAtMs = 0L
        dismissed = false
        hasPlayed = false
        wasBuffering = false
        stallTimesMs.clear()
    }

    /** User pressed Keep: no suggestion/auto-switch here. */
    fun dismissSuggestion() {
        dismissed = true
        suggestedAtMs = 0L
    }

    fun onSample(
        nowMs: Long,
        networkBps: Long,
        requiredBps: Long,
        isBuffering: Boolean,
        isPlaying: Boolean,
        bufferedAheadMs: Long,
        hasLowerQuality: Boolean
    ): Decision {
        if (isPlaying) hasPlayed = true
        // Count stalls only after playback actually started;
        // the initial load is not a stall.
        if (isBuffering && !wasBuffering && hasPlayed) {
            stallTimesMs.add(nowMs)
        }
        wasBuffering = isBuffering
        stallTimesMs.removeAll { nowMs - it > STALL_WINDOW_MS }

        // Paused by the user: never suggest or switch, and
        // do not let paused time count as low speed.
        if (!isPlaying && !isBuffering) {
            lowSinceMs = 0L
            return Decision(profile = profile)
        }

        val lowSample = networkBps > 0 && requiredBps > 0 &&
            networkBps < requiredBps * 0.9 &&
            (isBuffering || bufferedAheadMs < 10_000)
        if (lowSample) {
            if (lowSinceMs == 0L) lowSinceMs = nowMs
        } else {
            lowSinceMs = 0L
            // Speed recovered: withdraw the suggestion.
            if (suggestedAtMs != 0L &&
                networkBps > 0 && requiredBps > 0 &&
                networkBps >= requiredBps * 1.15
            ) {
                suggestedAtMs = 0L
            }
        }

        // Profile upgrades immediately, downgrades only on a
        // clearly recovered sample, so thresholds do not
        // flap every second.
        var wanted = AdaptiveBufferLogic.profileForSpeed(
            networkBps, requiredBps, bufferedAheadMs
        )
        if (stallTimesMs.size >= 3) {
            wanted = BufferProfile.VERY_LOW
        } else if (stallTimesMs.size >= 2 &&
            wanted == BufferProfile.NORMAL
        ) {
            wanted = BufferProfile.LOW
        }
        val recovered = !isBuffering &&
            bufferedAheadMs >= 25_000 &&
            (networkBps <= 0 || requiredBps <= 0 ||
                networkBps >= requiredBps * 1.15)
        profile = when {
            wanted.ordinal > profile.ordinal -> wanted
            recovered -> wanted
            else -> profile
        }

        var suggest = false
        var autoSwitch = false
        if (hasLowerQuality && !dismissed && lowSinceMs != 0L) {
            if (suggestedAtMs == 0L &&
                nowMs - lowSinceMs >= SUGGEST_AFTER_MS
            ) {
                suggestedAtMs = nowMs
            }
            if (suggestedAtMs != 0L) {
                suggest = true
                if (nowMs - suggestedAtMs >=
                    AUTO_SWITCH_GRACE_MS
                ) {
                    autoSwitch = true
                }
            }
        }
        return Decision(
            profile = profile,
            suggestLowerQuality = suggest,
            autoSwitch = autoSwitch
        )
    }

    companion object {
        const val SUGGEST_AFTER_MS = 8_000L
        const val AUTO_SWITCH_GRACE_MS = 12_000L
        const val STALL_WINDOW_MS = 90_000L
    }
}
