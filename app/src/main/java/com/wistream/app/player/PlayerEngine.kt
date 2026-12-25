package com.wistream.app.player

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.CaptionStyleCompat
import com.wistream.app.data.AdaptiveBufferLogic
import com.wistream.app.data.AspectMode
import com.wistream.app.data.BufferProfile
import com.wistream.app.data.HttpFiles
import com.wistream.app.data.MediaContainers
import com.wistream.app.data.NetworkStream
import com.wistream.app.data.Server
import com.wistream.app.data.ServerProtocol
import com.wistream.app.data.Source
import com.wistream.app.data.SyncSettings
import com.wistream.app.data.StreamKind
import com.wistream.app.player.legacy.FfmpegDemuxExtractor
import com.wistream.app.player.legacy.FfmpegLegacy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.nio.ByteBuffer

enum class TrackKind { AUDIO, SUBTITLE }

data class TrackInfo(
    val id: String,
    val kind: TrackKind,
    val label: String,
    val selected: Boolean
)

/** Real playback facts for the info line; nulls stay hidden. */
data class PlayerInfo(
    val width: Int = 0,
    val height: Int = 0,
    val frameRate: Float = 0f,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val bitrateBps: Long = 0,
    val videoDecoder: String? = null,
    val audioDecoder: String? = null,
    val hdr: String? = null
) {
    val line: String
        get() = listOfNotNull(
            if (width > 0 && height > 0) "${width}x$height" else null,
            if (frameRate > 0) {
                val fps = if (frameRate % 1f == 0f) {
                    frameRate.toInt().toString()
                } else {
                    String.format("%.2f", frameRate)
                }
                "${fps}fps"
            } else {
                null
            },
            videoCodec,
            hdr,
            if (bitrateBps > 0) {
                String.format("%.1f Mbps", bitrateBps / 1_000_000.0)
            } else {
                null
            },
            videoDecoder?.let { "${if (LegacyDecoderPolicy.isSoftwareDecoderName(it)) "SW" else "HW"}: $it" }
        ).joinToString(" · ")
}

data class EngineState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val tracks: List<TrackInfo> = emptyList(),
    val errorMessage: String? = null,
    /** Playback reached the end (autoplay-next / watched). */
    val ended: Boolean = false,
    /** Live stream (HLS/DASH/RTSP live window): no seekbar. */
    val isLive: Boolean = false,
    val bufferedPercent: Int = 0,
    /** Media buffered ahead of the playhead, ms. */
    val bufferedAheadMs: Long = 0,
    /** Estimated network speed, bits per second (0 = unknown). */
    val networkSpeedBps: Long = 0,
    /**
     * False until the bandwidth meter has a real transfer
     * sample; before that its estimate is a built-in default
     * and must not drive quality decisions.
     */
    val networkSpeedKnown: Boolean = false,
    /** Adaptive buffer profile currently in force. */
    val bufferProfile: BufferProfile = BufferProfile.NORMAL,
    val info: PlayerInfo = PlayerInfo(),
    /**
     * Set when neither hardware nor the lightweight legacy
     * software fallback can decode this file (codec named),
     * instead of a black screen.
     */
    val unsupportedReason: String? = null,
    /** One-off info toast (for example legacy retry). */
    val noticeMessage: String? = null
)

/**
 * Playback abstraction. The implementation is a lightweight
 * Media3/ExoPlayer player: hardware MediaCodec first for
 * every codec/profile/size the phone supports. Normal
 * files it cannot decode (legacy codecs, Hi10P-class
 * profiles, ProRes/DNxHD class, TrueHD/DTS class audio)
 * fall back to a minimal bundled FFmpeg. Dolby Vision and
 * heavy software targets are excluded. Formats no path
 * can decode are reported honestly instead of playing
 * black/silent.
 */
interface PlayerEngine {
    val state: StateFlow<EngineState>

    /** Stream [source] from [server]; [subtitleFiles] are local cache files. */
    fun prepare(
        server: Server,
        source: Source,
        subtitleFiles: List<Pair<File, String>>,
        startPositionMs: Long
    )

    /** Play an already-downloaded local file. */
    fun prepareLocal(file: File, startPositionMs: Long)

    /** Play a user-added network stream (file/HLS/DASH/RTSP). */
    fun prepareStream(stream: NetworkStream, startPositionMs: Long)

    /** Fit / Fill / Zoom video aspect. */
    /** Attach an external subtitle file to the current playback,
     *  keeping the position. */
    fun addExternalSubtitle(file: File)

    fun setAspectMode(mode: AspectMode)

    /** Low-internet buffer profile (see AdaptiveBufferLogic). */
    fun setBufferProfile(profile: BufferProfile)

    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setSpeed(speed: Float)
    fun selectTrack(track: TrackInfo)
    fun disableSubtitles()
    /** Subtitle text scale from Settings (0.8 / 1 / 1.3). */
    fun setSubtitleScale(scale: Float)
    /** Subtitle bottom padding fraction (up/down), live. */
    fun setSubtitlePosition(position: Float)
    /** Subtitle delay ms (+ later / - earlier), live. */
    fun setSubtitleDelayMs(delayMs: Int)
    /** Audio delay ms (+ later / - earlier), live. */
    fun setAudioDelayMs(delayMs: Int)
    fun refreshPosition()
    fun clearError()
    fun clearNotice()
    fun createView(context: Context): View
    fun release()
}

class Media3PlayerEngine(context: Context) : PlayerEngine {

    private val appContext = context.applicationContext
    private var currentServer: Server? = null
    private var currentSource: Source? = null
    private var prepareStartPositionMs: Long = 0
    // Decoder-stall / decoder-error recovery state. The
    // old code retried a legacy file once from 0:00 and
    // lost the resume point for good; recovery now rolls
    // back to an earlier keyframe in stages and only
    // touches 0:00 as a last stage, returning to the
    // resume point once frames flow again.
    private var intendedPositionMs: Long = 0
    private var pendingResumeMs: Long = 0
    private var recoveryAttempt: Int = 0
    private var lastRecoveryAtMs: Long = 0
    private var lastRecoveryPositionMs: Long = 0
    private var bufferingStartPositionMs: Long = 0
    private var currentVideoMime: String? = null
    private var lastProgressPositionMs: Long = 0
    private var lastProgressAtMs: Long = System.currentTimeMillis()
    private var bufferingStuckReported: Boolean = false
    private var lastBufferedAheadMs: Long = 0
    private var bufferingSinceMs: Long = 0
    // Start-stall recovery (episode switch buffering at
    // 0:00 with data flowing, no first frame): bounded
    // reopen attempts per item, reset once frames play.
    private var hasPlayedCurrentItem: Boolean = false
    private var startStallAttempt: Int = 0
    private var lastStartRecoveryAtMs: Long = 0
    // Container routing: legacy containers open through
    // the FFmpeg demuxer; a Media3 container rejection
    // retries the same item once through it (position
    // kept) before source fallback. Keys that needed the
    // fallback are remembered so source retries do not
    // fail through Media3 again first.
    private var currentExtension: String = ""
    private var currentItemKey: String = ""
    private var currentKnownSizeBytes: Long = 0
    private var currentUseFfmpegDemux: Boolean = false
    private var demuxFallbackTried: Boolean = false
    private val demuxFallbackKeys = mutableSetOf<String>()
    // Hardware decoder failed/unsupported at start: one
    // FFmpeg decode retry at the same position, then the
    // source is remembered so it starts on FFmpeg directly
    // next time instead of failing on hardware first.
    @Volatile private var forceFfmpegVideo: Boolean = false
    @Volatile private var forceFfmpegAudio: Boolean = false
    private var ffmpegDecodeRetryTried: Boolean = false
    private val ffmpegVideoKeys = mutableSetOf<String>()
    private val ffmpegAudioKeys = mutableSetOf<String>()
    private var currentVideoFormat: Format? = null
    private var currentAudioFormat: Format? = null
    private var abrCapBps: Int = 0
    private var abrCapUpdatedAtMs: Long = 0
    private var abrNoticeShown: Boolean = false

    private val _state = MutableStateFlow(EngineState())
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    private val realDataSourceFactory = DataSource.Factory {
        RoutingDataSource(
            ftp = FtpDataSource({ currentServer }, { currentSource?.path }),
            httpFactory = { createHttpDataSource() },
            fallback = DefaultDataSource.Factory(appContext).createDataSource()
        )
    }

    /**
     * HTTP streaming with range/seek. Basic-auth credentials go in
     * the Authorization header, never in the media URI.
     */
    private fun createHttpDataSource(): DataSource {
        val builder = DefaultHttpDataSource.Factory()
            .setUserAgent("WiStream/0.7.0")
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(45_000)
            .setAllowCrossProtocolRedirects(true)
        val server = currentServer
        if (server != null && server.username.isNotBlank()) {
            val credentials = "${server.username}:${server.password}"
            val encoded = android.util.Base64.encodeToString(
                credentials.toByteArray(Charsets.UTF_8),
                android.util.Base64.NO_WRAP
            )
            builder.setDefaultRequestProperties(
                mapOf("Authorization" to "Basic $encoded")
            )
        }
        return builder.createDataSource()
    }

    /** Scheme routing in one place: ftp:// to [FtpDataSource],
     *  http(s):// to the HTTP source (range/seek), everything else
     *  (external subtitle cache files) to the default source. */
    private class RoutingDataSource(
        private val ftp: DataSource,
        private val httpFactory: () -> DataSource,
        private val fallback: DataSource
    ) : DataSource {
        private var active: DataSource = fallback
        private var http: DataSource? = null
        private var listener: androidx.media3.datasource.TransferListener? = null

        override fun addTransferListener(
            transferListener: androidx.media3.datasource.TransferListener
        ) {
            listener = transferListener
            ftp.addTransferListener(transferListener)
            fallback.addTransferListener(transferListener)
            http?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
            active = when (dataSpec.uri.scheme) {
                "ftp" -> ftp
                "http", "https" -> http ?: httpFactory().also { created ->
                    http = created
                    listener?.let { created.addTransferListener(it) }
                }
                else -> fallback
            }
            return active.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            active.read(buffer, offset, length)

        override fun getUri(): Uri? = active.uri

        override fun close() = active.close()
    }

    /**
     * Loader-facing factory. In FFmpeg-demux mode the
     * extractor opens its own random-access DataSource
     * through AVIO, so the progressive loader's input
     * must not also connect (a second FTP/HTTP connection
     * held idle can fail on single-connection servers):
     * the main item URI gets a placeholder that connects
     * to nothing, while external subtitle files (file://
     * .srt/.vtt/.ass) still read for real.
     */
    private val dataSourceFactory = DataSource.Factory {
        DemuxPlaceholderDataSource(
            realDataSourceFactory,
            shouldPlaceholder = { uri ->
                if (!currentUseFfmpegDemux) {
                    false
                } else when (uri.scheme) {
                    "http", "https", "ftp" -> true
                    "file", "content" ->
                        MediaContainers.extensionOf(
                            uri.path
                        ) == currentExtension &&
                            currentExtension.isNotBlank()
                    else -> false
                }
            }
        )
    }

    private class DemuxPlaceholderDataSource(
        private val realFactory: DataSource.Factory,
        private val shouldPlaceholder: (Uri) -> Boolean
    ) : DataSource {
        private var delegate: DataSource? = null
        private var placeholderUri: Uri? = null
        private var listener:
                androidx.media3.datasource.TransferListener? =
            null

        override fun addTransferListener(
            transferListener:
                    androidx.media3.datasource.TransferListener
        ) {
            listener = transferListener
            delegate?.addTransferListener(transferListener)
        }

        override fun open(
            dataSpec: androidx.media3.datasource.DataSpec
        ): Long {
            if (shouldPlaceholder(dataSpec.uri)) {
                placeholderUri = dataSpec.uri
                delegate = null
                return C.LENGTH_UNSET.toLong()
            }
            val created = realFactory.createDataSource()
            listener?.let { created.addTransferListener(it) }
            delegate = created
            placeholderUri = null
            return created.open(dataSpec)
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int
        ): Int = delegate?.read(buffer, offset, length)
            ?: C.RESULT_END_OF_INPUT

        override fun getUri(): Uri? =
            delegate?.uri ?: placeholderUri

        override fun close() {
            delegate?.close()
            delegate = null
            placeholderUri = null
        }
    }

    private val bandwidthMeter =
        DefaultBandwidthMeter.getSingletonInstance(appContext)
            .also { meter ->
                // The meter is a process singleton; once any
                // real transfer has been sampled its estimate
                // is meaningful for later sources too. Before
                // that it reports a built-in default, which
                // must not trigger a quality drop. Register
                // once: engines are recreated per title.
                if (bandwidthListenerRegistered
                        .compareAndSet(false, true)
                ) {
                    meter.addEventListener(
                        Handler(Looper.getMainLooper())
                    ) { _, _, _ -> bandwidthSampleSeen = true }
                }
            }

    /**
     * Routing, decided before playback starts so nothing
     * wastes time failing first: a codec/profile the phone
     * hardware supports plays on the phone decoder; a
     * normal codec/profile it cannot decode starts
     * directly on the bundled FFmpeg renderer (see
     * WiStreamRenderersFactory), so the phone's limited
     * built-in software MediaCodec is not tried at all
     * when FFmpeg is available. It stays only as the
     * fallback if the native library cannot load, or for
     * codecs FFmpeg does not bundle. Audio prefers
     * hardware but keeps built-in software (AAC is
     * software on many phones).
     */
    private val hardwareSelector = MediaCodecSelector {
            mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
        // A decoder query failure must degrade to the
        // default list, never crash track selection.
        val all = runCatching {
            MediaCodecSelector.DEFAULT.getDecoderInfos(
                mimeType, requiresSecureDecoder,
                requiresTunnelingDecoder
            )
        }.getOrDefault(emptyList())
        val hardware = all.filter {
            it.hardwareAccelerated && !it.softwareOnly
        }
        when {
            !mimeType.startsWith("video/") ->
                all.sortedByDescending { it.hardwareAccelerated }
            LegacyDecoderPolicy.allowSoftwareFallback(mimeType) &&
                FfmpegLegacy.isAvailable() -> hardware
            LegacyDecoderPolicy.allowSoftwareFallback(mimeType) ->
                hardware + all.filter { it !in hardware }
            else -> hardware
        }
    }

    // Live sync values read on renderer/audio threads.
    @Volatile private var subtitleDelayMs: Int = 0
    @Volatile private var audioDelayMs: Int = 0

    private val renderersFactory =
        WiStreamRenderersFactory(
            appContext,
            forceFfmpegVideo = { forceFfmpegVideo },
            forceFfmpegAudio = { forceFfmpegAudio },
            subtitleShiftMs = {
                SyncSettings.subtitleShiftMs(
                    subtitleDelayMs, audioDelayMs
                )
            },
            videoDelayMs = {
                SyncSettings.videoDelayMs(audioDelayMs)
            },
            audioPcmDelayMs = {
                SyncSettings.audioPcmDelayMs(audioDelayMs)
            }
        )
            .setExtensionRendererMode(
                DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
            )
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(hardwareSelector)

    private val trackSelector = DefaultTrackSelector(appContext).apply {
        // Tunneling where the device class supports it (TV);
        // on phones it can fight PiP/surface changes.
        val uiMode = appContext.getSystemService(
            android.app.UiModeManager::class.java
        )?.currentModeType
        if (uiMode ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        ) {
            parameters = parameters.buildUpon()
                .setTunnelingEnabled(true)
                .build()
        }
    }

    // LAN/ISP tuning: start fast, then keep a generous buffer
    // so a busy local server does not cause rebuffering. Size
    // cap is honoured (prioritise-time off): with time-first,
    // a high-bitrate file could pin hundreds of MB of samples
    // and GC pressure stuttered playback on the phone.
    // Start/rebuffer thresholds are short (1s/2.5s) so
    // legacy software-decoded files do not sit in a long
    // loading state; the 20-60s reservoir behind them
    // still absorbs a busy server once playing.
    // On a slow connection the profile rises (LOW/VERY_LOW):
    // a bigger reservoir and a longer wait before resuming
    // after a stall, inside the same byte cap. See
    // AdaptiveBufferLogic / LowSpeedTracker.
    private val loadControl = AdaptiveLoadControl(
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                20_000, 60_000, 1_000, 2_500
            )
            .setTargetBufferBytes(
                AdaptiveBufferLogic.TARGET_BUFFER_BYTES
            )
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
    )

    // Media3 1.5.1: extractors go through the
    // constructor (no setExtractorsFactory setter).
    private val defaultMediaSourceFactory =
        DefaultMediaSourceFactory(
            dataSourceFactory,
            object : ExtractorsFactory {
                override fun createExtractors():
                        Array<Extractor> =
                    if (currentUseFfmpegDemux &&
                        FfmpegLegacy.isAvailable()
                    ) {
                        arrayOf<Extractor>(
                            FfmpegDemuxExtractor(
                                realDataSourceFactory,
                                bandwidthMeter,
                                { currentKnownSizeBytes },
                                currentExtension,
                                {
                                    currentMediaItem
                                        ?.localConfiguration
                                        ?.uri
                                }
                            )
                        )
                    } else {
                        DefaultExtractorsFactory()
                            .createExtractors()
                    }
            }
        )

    private val rtspMediaSourceFactory = RtspMediaSource.Factory()
        .setUserAgent("WiStream/0.7.0")
        .setTimeoutMs(10_000)
        .setForceUseRtpTcp(true)

    /** RTSP needs its own source; everything else (progressive,
     *  HLS, DASH) goes through the default factory, which picks
     *  the right source from the manifest type. */
    private val mediaSourceFactory = object : MediaSource.Factory {
        override fun createMediaSource(mediaItem: MediaItem): MediaSource =
            if (mediaItem.localConfiguration?.uri?.scheme == "rtsp") {
                rtspMediaSourceFactory.createMediaSource(mediaItem)
            } else {
                defaultMediaSourceFactory.createMediaSource(mediaItem)
            }

        override fun getSupportedTypes(): IntArray =
            defaultMediaSourceFactory.supportedTypes +
                rtspMediaSourceFactory.supportedTypes

        override fun setDrmSessionManagerProvider(
            drmSessionManagerProvider:
                androidx.media3.exoplayer.drm.DrmSessionManagerProvider
        ): MediaSource.Factory = this

        override fun setLoadErrorHandlingPolicy(
            loadErrorHandlingPolicy:
                androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
        ): MediaSource.Factory = this
    }

    private val player: ExoPlayer = ExoPlayer.Builder(appContext)
        .setRenderersFactory(renderersFactory)
        .setTrackSelector(trackSelector)
        .setLoadControl(loadControl)
        .setBandwidthMeter(bandwidthMeter)
        .setMediaSourceFactory(mediaSourceFactory)
        .build()

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                runCatching { updateState(
                    isBuffering = playbackState == Player.STATE_BUFFERING,
                    isPlaying = player.isPlaying,
                    ended = playbackState == Player.STATE_ENDED
                ) }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                runCatching { updateState(isPlaying = isPlaying) }
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                runCatching { onTracksChangedGuarded(tracks) }
            }

            private fun onTracksChangedGuarded(
                tracks: androidx.media3.common.Tracks
            ) {
                currentVideoFormat = runCatching {
                    tracks.groups.firstOrNull {
                        it.type == C.TRACK_TYPE_VIDEO
                    }?.getTrackFormat(0)
                }.getOrNull()
                currentAudioFormat = runCatching {
                    tracks.groups.firstOrNull {
                        it.type == C.TRACK_TYPE_AUDIO
                    }?.getTrackFormat(0)
                }.getOrNull()
                currentVideoMime =
                    currentVideoFormat?.sampleMimeType
                loadControl.legacyStart =
                    currentUseFfmpegDemux ||
                        forceFfmpegVideo ||
                        currentVideoFormat?.let { format ->
                            val mime = format.sampleMimeType
                            mime != null &&
                                LegacyDecoderPolicy
                                    .allowSoftwareFallback(mime) &&
                                !LegacyDecoderPolicy
                                    .phoneHardwareSupports(
                                        mime, format.codecs,
                                        format.width,
                                        format.height,
                                        format.frameRate,
                                        format.bitrate
                                    )
                        } == true
                maybeDemuxRetryForUnsupported(tracks)
                updateState(
                    tracks = readTracks(),
                    unsupportedReason = unsupportedReason()
                )
            }

            override fun onVideoSizeChanged(
                videoSize: androidx.media3.common.VideoSize
            ) {
                runCatching {
                    applyFrameRateHint()
                    updateState()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                runCatching { onPlayerErrorGuarded(error) }
                    .onFailure {
                        _state.value = _state.value.copy(
                            isBuffering = false,
                            isPlaying = false,
                            errorMessage = "Playback failed " +
                                "on this source. Try another " +
                                "source, or download the file."
                        )
                    }
            }

            private fun onPlayerErrorGuarded(
                error: PlaybackException
            ) {
                // Decoder died mid-file (legacy MPEG-4/DivX
                // resume seeks can land past the VOL header /
                // on a non-key frame; hardware decoders wedge
                // the same way on damaged encodes). Recover
                // in stages -- roll back 10s, then 30s, then
                // 60s to an earlier keyframe and re-prepare --
                // instead of the old single retry from 0:00
                // that threw the resume point away. Only a
                // rollback that reaches 0:00 plays from the
                // start, and then only until frames flow,
                // when refreshPosition seeks back to the
                // resume point. Hardware gets one rollback,
                // software three; unsupported/start failures
                // first get the one FFmpeg decode retry.
                val legacy = isSoftwareDecoding()
                // Unsupported/init failure, or decoding
                // failure before frames really flowed: the
                // hardware decoder cannot take this file.
                // One FFmpeg decode retry at the same
                // position before rollback/source fallback.
                val startFailure =
                    error.errorCode ==
                        PlaybackException
                            .ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                        error.errorCode ==
                        PlaybackException
                            .ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                        error.errorCode ==
                        PlaybackException
                            .ERROR_CODE_DECODER_INIT_FAILED ||
                        error.errorCode ==
                        PlaybackException
                            .ERROR_CODE_DECODER_QUERY_FAILED ||
                        (error.errorCode ==
                            PlaybackException
                                .ERROR_CODE_DECODING_FAILED &&
                            !hasPlayedCurrentItem)
                if (startFailure &&
                    tryFfmpegDecodeFallback(error)
                ) {
                    return
                }
                val targetMs = maxOf(
                    intendedPositionMs,
                    pendingResumeMs,
                    player.currentPosition.coerceAtLeast(0)
                )
                if (error.errorCode ==
                    PlaybackException.ERROR_CODE_DECODING_FAILED &&
                    BufferLogic.canRecoverDecoder(
                        legacy = legacy,
                        targetMs = targetMs,
                        attempt = recoveryAttempt
                    )
                ) {
                    val item = currentMediaItem
                    if (item != null) {
                        recoveryAttempt++
                        val rollbackMs =
                            BufferLogic.recoveryTargetMs(
                                targetMs, recoveryAttempt - 1
                            )
                        if (rollbackMs == 0L && targetMs > 3_000) {
                            pendingResumeMs = targetMs
                        }
                        intendedPositionMs = rollbackMs
                        prepareStartPositionMs = rollbackMs
                        lastRecoveryAtMs =
                            System.currentTimeMillis()
                        lastRecoveryPositionMs = rollbackMs
                        lastProgressPositionMs = rollbackMs
                        lastProgressAtMs = lastRecoveryAtMs
                        bufferingStuckReported = false
                        bufferingSinceMs = 0L
                        player.setSeekParameters(
                            if (legacy) {
                                SeekParameters.CLOSEST_SYNC
                            } else {
                                SeekParameters.EXACT
                            }
                        )
                        player.setMediaItem(item, rollbackMs)
                        player.prepare()
                        player.play()
                        _state.value = _state.value.copy(
                            isBuffering = true,
                            isPlaying = false,
                            errorMessage = null,
                            noticeMessage =
                                "Playback hit a bad spot, " +
                                "recovering..."
                        )
                        return
                    }
                }
                // Rollback stages exhausted on hardware:
                // FFmpeg decode gets its one retry before
                // demux/source fallback.
                if (tryFfmpegDecodeFallback(error)) return
                if (tryDemuxFallback(error)) return
                val unsupported = unsupportedMessage(error)
                updateState(
                    isBuffering = false,
                    isPlaying = false,
                    errorMessage = unsupported
                        ?: cleanErrorMessage(error),
                    unsupportedReason = unsupported
                        ?: _state.value.unsupportedReason
                )
            }
        })
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                _state.value = _state.value.copy(
                    info = _state.value.info.copy(
                        videoDecoder = decoderName
                    )
                )
            }

            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                _state.value = _state.value.copy(
                    info = _state.value.info.copy(
                        audioDecoder = decoderName
                    )
                )
            }
        })
    }

    /** True when video is (or will be) software-decoded:
     *  forced FFmpeg, FFmpeg decoder running, or hardware
     *  capability check failed for the current format.
     *  Seek/recovery behaviour keys on this, not merely
     *  FFmpeg eligibility, so hardware H.264/HEVC keeps
     *  exact seeks. */
    private fun isSoftwareDecoding(): Boolean {
        if (forceFfmpegVideo) return true
        val decoder = _state.value.info.videoDecoder ?: ""
        if (decoder.startsWith("ffmpeg-")) return true
        val format = currentVideoFormat ?: return false
        val mime = format.sampleMimeType ?: return false
        return LegacyDecoderPolicy.allowSoftwareFallback(mime) &&
            !LegacyDecoderPolicy.phoneHardwareSupports(
                mime, format.codecs, format.width,
                format.height, format.frameRate, format.bitrate
            )
    }

    /**
     * Hardware decoder failed or rejected the format:
     * one FFmpeg decode retry of the same item at the
     * same position, remembered per source so the next
     * open starts on FFmpeg directly. Only normal
     * FFmpeg-eligible codecs; Dolby Vision never enters.
     * If FFmpeg was already decoding, this returns false
     * and the honest error / source fallback runs.
     */
    private fun tryFfmpegDecodeFallback(
        error: PlaybackException
    ): Boolean {
        if (ffmpegDecodeRetryTried ||
            !FfmpegLegacy.isAvailable()
        ) {
            return false
        }
        val item = currentMediaItem ?: return false
        // Which track failed: renderer type from the
        // cause chain when present, else the track the
        // phone hardware cannot decode. Only that track
        // switches to FFmpeg; the other stays hardware.
        var failedType: Int? = null
        var cause: Throwable? = error
        while (cause != null && failedType == null) {
            val exo = cause as?
                androidx.media3.exoplayer.ExoPlaybackException
            if (exo != null &&
                exo.type == androidx.media3.exoplayer
                    .ExoPlaybackException.TYPE_RENDERER
            ) {
                failedType = exo.rendererFormat?.let {
                    when {
                        it.sampleMimeType
                            ?.startsWith("video/") == true ->
                            C.TRACK_TYPE_VIDEO
                        it.sampleMimeType
                            ?.startsWith("audio/") == true ->
                            C.TRACK_TYPE_AUDIO
                        else -> null
                    }
                }
            }
            if (failedType == null) {
                val text = (cause.javaClass.name + " " +
                    (cause.message ?: "")).lowercase()
                failedType = when {
                    "videorenderer" in text ||
                        "video decoder" in text ->
                        C.TRACK_TYPE_VIDEO
                    "audiorenderer" in text ||
                        "audio decoder" in text ||
                        "audiosink" in text ->
                        C.TRACK_TYPE_AUDIO
                    else -> null
                }
            }
            cause = cause.cause
        }
        val videoUnsupported =
            currentVideoFormat?.let { format ->
                val mime = format.sampleMimeType
                mime != null &&
                    LegacyDecoderPolicy
                        .allowSoftwareFallback(mime) &&
                    !LegacyDecoderPolicy
                        .phoneHardwareSupports(
                            mime, format.codecs,
                            format.width, format.height,
                            format.frameRate, format.bitrate
                        )
            } == true
        val audioUnsupported =
            currentAudioFormat?.let { format ->
                LegacyDecoderPolicy
                    .allowSoftwareAudioFallback(
                        format.sampleMimeType,
                        format.codecs
                    ) && !LegacyDecoderPolicy
                        .phoneSupportsAudio(
                            format.sampleMimeType,
                            format.channelCount,
                            format.sampleRate
                        )
            } == true
        val videoFailed = when (failedType) {
            C.TRACK_TYPE_VIDEO -> true
            C.TRACK_TYPE_AUDIO -> false
            else -> videoUnsupported ||
                (!audioUnsupported &&
                    currentVideoFormat != null)
        }
        val audioFailed = when (failedType) {
            C.TRACK_TYPE_AUDIO -> true
            C.TRACK_TYPE_VIDEO -> false
            else -> audioUnsupported
        }
        val videoMime = currentVideoFormat?.sampleMimeType
            ?: currentVideoMime
        val videoFormat = currentVideoFormat
        val videoEligible = videoFailed &&
            videoMime != null &&
            videoFormat != null &&
            LegacyDecoderPolicy.allowSoftwareFallback(videoMime) &&
            FfmpegLegacy.codecNameForFormat(videoFormat) != null
        val audioFormat = currentAudioFormat
        val audioEligible = audioFailed &&
            audioFormat != null &&
            LegacyDecoderPolicy.allowSoftwareAudioFallback(
                audioFormat.sampleMimeType,
                audioFormat.codecs
            ) &&
            FfmpegLegacy.audioCodecNameForFormat(
                audioFormat
            ) != null
        if (!videoEligible && !audioEligible) return false
        // Already on FFmpeg for the eligible track: a
        // second identical attempt helps nothing.
        val videoDecoder =
            _state.value.info.videoDecoder ?: ""
        val audioDecoder =
            _state.value.info.audioDecoder ?: ""
        val videoAlreadyFfmpeg = forceFfmpegVideo ||
            videoDecoder.startsWith("ffmpeg-")
        val audioAlreadyFfmpeg = forceFfmpegAudio ||
            audioDecoder.startsWith("ffmpeg-")
        if ((!videoEligible || videoAlreadyFfmpeg) &&
            (!audioEligible || audioAlreadyFfmpeg)
        ) {
            return false
        }
        ffmpegDecodeRetryTried = true
        if (videoEligible && !videoAlreadyFfmpeg) {
            forceFfmpegVideo = true
            if (currentItemKey.isNotBlank()) {
                ffmpegVideoKeys.add(currentItemKey)
            }
        }
        if (audioEligible && !audioAlreadyFfmpeg) {
            forceFfmpegAudio = true
            if (currentItemKey.isNotBlank()) {
                ffmpegAudioKeys.add(currentItemKey)
            }
        }
        val positionMs = maxOf(
            intendedPositionMs,
            pendingResumeMs,
            prepareStartPositionMs,
            player.currentPosition.coerceAtLeast(0)
        )
        intendedPositionMs = positionMs
        prepareStartPositionMs = positionMs
        bufferingSinceMs = System.currentTimeMillis()
        bufferingStartPositionMs = positionMs
        lastProgressPositionMs = positionMs
        lastProgressAtMs = bufferingSinceMs
        bufferingStuckReported = false
        hasPlayedCurrentItem = false
        startStallAttempt = 0
        loadControl.legacyStart = true
        runCatching { player.stop() }
        player.setMediaItem(item, positionMs)
        player.prepare()
        player.play()
        _state.value = _state.value.copy(
            isBuffering = true,
            isPlaying = false,
            errorMessage = null,
            unsupportedReason = null,
            noticeMessage =
                "Phone decoder cannot play this file, " +
                    "trying FFmpeg..."
        )
        return true
    }

    /**
     * Media3 rejected the container (or a format inside it
     * that the FFmpeg demuxer/legacy decoders may handle):
     * retry the same item once through the FFmpeg demuxer,
     * keeping the position, before source fallback runs.
     * Legacy containers route there directly and never
     * reach this; modern codecs inside still decode on
     * the phone hardware.
     */
    private fun tryDemuxFallback(
        error: PlaybackException
    ): Boolean {
        if (currentUseFfmpegDemux || demuxFallbackTried ||
            !FfmpegLegacy.isAvailable()
        ) {
            return false
        }
        val item = currentMediaItem ?: return false
        val containerError = error.errorCode ==
            PlaybackException
                .ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
            error.errorCode ==
            PlaybackException
                .ERROR_CODE_PARSING_CONTAINER_MALFORMED
        val formatError = error.errorCode ==
            PlaybackException
                .ERROR_CODE_DECODING_FORMAT_UNSUPPORTED &&
            currentExtension in
                MediaContainers.scannedExtensions
        if (!containerError && !formatError) return false
        demuxFallbackTried = true
        currentUseFfmpegDemux = true
        if (currentItemKey.isNotBlank()) {
            demuxFallbackKeys.add(currentItemKey)
        }
        val positionMs = maxOf(
            intendedPositionMs,
            pendingResumeMs,
            prepareStartPositionMs
        )
        intendedPositionMs = positionMs
        bufferingSinceMs = System.currentTimeMillis()
        bufferingStartPositionMs = positionMs
        lastProgressPositionMs = positionMs
        lastProgressAtMs = bufferingSinceMs
        bufferingStuckReported = false
        hasPlayedCurrentItem = false
        startStallAttempt = 0
        runCatching { player.stop() }
        player.setMediaItem(item, positionMs)
        player.prepare()
        player.play()
        _state.value = _state.value.copy(
            isBuffering = true,
            isPlaying = false,
            errorMessage = null,
            unsupportedReason = null,
            noticeMessage =
                "Trying another way to open this file..."
        )
        return true
    }

    /**
     * Container opened but a track has no supported
     * renderer (unknown codec inside an MP4/MKV, say):
     * reopen once through the FFmpeg demuxer so the exact
     * codec name/extradata reaches the FFmpeg renderers.
     * Hardware-first routing is unchanged inside.
     */
    private fun maybeDemuxRetryForUnsupported(
        tracks: androidx.media3.common.Tracks
    ) {
        if (currentUseFfmpegDemux || demuxFallbackTried ||
            !FfmpegLegacy.isAvailable() ||
            currentMediaItem == null
        ) {
            return
        }
        val unsupported = tracks.groups.any { group ->
            (group.type == C.TRACK_TYPE_VIDEO ||
                group.type == C.TRACK_TYPE_AUDIO) &&
                group.length > 0 &&
                (0 until group.length).none {
                    group.isTrackSupported(it)
                }
        }
        if (!unsupported) return
        Handler(Looper.getMainLooper()).post {
            runCatching {
                if (currentUseFfmpegDemux ||
                    demuxFallbackTried
                ) {
                    return@runCatching
                }
                val item = currentMediaItem
                    ?: return@runCatching
                demuxFallbackTried = true
                currentUseFfmpegDemux = true
                if (currentItemKey.isNotBlank()) {
                    demuxFallbackKeys.add(currentItemKey)
                }
                val positionMs = maxOf(
                    intendedPositionMs,
                    player.currentPosition.coerceAtLeast(0)
                )
                intendedPositionMs = positionMs
                bufferingSinceMs =
                    System.currentTimeMillis()
                bufferingStartPositionMs = positionMs
                lastProgressPositionMs = positionMs
                lastProgressAtMs = bufferingSinceMs
                hasPlayedCurrentItem = false
                runCatching { player.stop() }
                player.setMediaItem(item, positionMs)
                player.prepare()
                player.play()
                _state.value = _state.value.copy(
                    isBuffering = true,
                    isPlaying = false,
                    errorMessage = null,
                    unsupportedReason = null,
                    noticeMessage =
                        "Trying another way to open " +
                            "this file..."
                )
            }
        }
    }

    /** Decide Media3 vs FFmpeg demuxer for a new item. */
    private fun routeContainer(
        nameOrPath: String?,
        key: String,
        knownSizeBytes: Long,
        forceMedia3: Boolean = false
    ) {
        currentExtension =
            MediaContainers.extensionOf(nameOrPath)
        currentItemKey = key
        currentKnownSizeBytes = knownSizeBytes
        val direct = MediaContainers
            .routeForExtension(currentExtension) ==
            MediaContainers.Route.FFMPEG_DEMUX
        currentUseFfmpegDemux = !forceMedia3 &&
            FfmpegLegacy.isAvailable() &&
            (direct || key in demuxFallbackKeys)
        // Direct legacy route and remembered fallback both
        // count as the demux attempt; only a Media3-first
        // item may still fall back on container error.
        demuxFallbackTried = currentUseFfmpegDemux
        forceFfmpegVideo = FfmpegLegacy.isAvailable() &&
            key in ffmpegVideoKeys
        forceFfmpegAudio = FfmpegLegacy.isAvailable() &&
            key in ffmpegAudioKeys
        ffmpegDecodeRetryTried =
            forceFfmpegVideo || forceFfmpegAudio
        currentVideoFormat = null
        currentAudioFormat = null
    }

    /**
     * Name the codec neither hardware nor the legacy software
     * fallback can decode, from the
     * actual track formats, instead of a generic failure.
     */
    private fun unsupportedReason(): String? {
        val groups = player.currentTracks.groups
        for (group in groups) {
            if (group.type == C.TRACK_TYPE_AUDIO) {
                var anySupported = false
                var codec: String? = null
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)
                    codec = format.codecs ?: format.sampleMimeType
                    if (group.isTrackSupported(i)) anySupported = true
                }
                if (!anySupported && codec != null) {
                    return "This phone cannot decode the audio " +
                        "($codec), so there " +
                        "will be no sound. Video can still play; " +
                        "another source may have different audio."
                }
                continue
            }
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            val anySupported = (0 until group.length).any {
                group.isTrackSupported(it)
            }
            if (!anySupported && group.length > 0) {
                val format = group.getTrackFormat(0)
                val codec = format.codecs ?: format.sampleMimeType
                    ?: "video"
                val heavy = format.width.toLong() *
                    format.height > 4096L * 2160L ||
                    (format.width.toLong() * format.height >
                        1920L * 1080L &&
                        format.frameRate > 60f)
                return "This phone cannot decode " +
                    "$codec video" +
                    (if (format.width > 0) {
                        " (${format.width}x${format.height})"
                    } else {
                        ""
                    }) +
                    (if (heavy) {
                        " in hardware, and it is too heavy " +
                            "for software decoding."
                    } else {
                        "."
                    }) +
                    " Try another source/quality, or download " +
                    "the file to play it elsewhere."
            }
        }
        return null
    }

    private fun unsupportedMessage(error: PlaybackException): String? {
        val videoFormat = runCatching {
            player.currentTracks.groups
                .firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
                ?.getTrackFormat(0)
        }.getOrNull()
        val codecHint = videoFormat?.codecs
            ?: videoFormat?.sampleMimeType
        // Policy keys on the MIME type; codecs can be a
        // profile string such as mp4v.20.240 instead.
        val legacy = videoFormat?.sampleMimeType?.let {
            LegacyDecoderPolicy.allowSoftwareFallback(it)
        } == true
        val causeText = generateSequence<Throwable>(error) {
            it.cause
        }.joinToString(" ") { it.message ?: "" }
        if ("WiStreamDemuxFormat" in causeText) {
            return "This " +
                MediaContainers.displayName(currentExtension) +
                " could not be opened, even by the built-in " +
                "FFmpeg demuxer; the file may be damaged or " +
                "use a variant that is not supported. Try " +
                "another source, or download the file."
        }
        if ("WiStreamDemuxIO" in causeText) {
            return "Could not read this file from the " +
                "server. Check the server is reachable, or " +
                "try another source."
        }
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_DECODING_FAILED ->
                if (legacy) {
                    "This file could not be decoded even " +
                        "by the built-in FFmpeg fallback; " +
                        "it may be damaged or too heavy for " +
                        "software decoding. Try another " +
                        "source/quality, or download the file."
                } else {
                    "The phone decoder stopped on this " +
                        "file. Try another source/quality, " +
                        "or download the file."
                }
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
                "This phone cannot decode this file" +
                    (codecHint?.let { " ($it)" } ?: "") +
                    ", even with the FFmpeg fallback. " +
                    "Try another source/quality, or download " +
                    "the file."
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ->
                "This " +
                    MediaContainers.displayName(
                        currentExtension
                    ) +
                    " is not supported by the phone player" +
                    (if (FfmpegLegacy.isAvailable()) {
                        " or the built-in FFmpeg demuxer"
                    } else {
                        ""
                    }) +
                    ". Try another source, or download " +
                    "the file."
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ->
                "This stream's playlist/manifest is not supported " +
                    "or is damaged."
            else -> null
        }
    }

    /** Never show raw MediaCodec/ExoPlayer internals. */
    private fun cleanErrorMessage(
        error: PlaybackException
    ): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
            "Could not read this file from the server. " +
                "Check the server is reachable, or try " +
                "another source."
        else -> "Playback failed on this source. " +
            "Try another source, or download the file."
    }

    private fun readInfo(): PlayerInfo {
        var info = _state.value.info
        for (group in player.currentTracks.groups) {
            val selected = (0 until group.length).firstOrNull {
                group.isTrackSelected(it)
            } ?: continue
            val format = group.getTrackFormat(selected)
            info = when (group.type) {
                C.TRACK_TYPE_VIDEO -> info.copy(
                    width = format.width,
                    height = format.height,
                    frameRate = format.frameRate,
                    videoCodec = format.codecs
                        ?: format.sampleMimeType,
                    bitrateBps = format.bitrate.toLong()
                        .takeIf { it > 0 } ?: info.bitrateBps,
                    hdr = when {
                        format.colorInfo?.colorTransfer ==
                            C.COLOR_TRANSFER_ST2084 -> "HDR10"
                        format.colorInfo?.colorTransfer ==
                            C.COLOR_TRANSFER_HLG -> "HLG"
                        format.codecs?.contains(
                            "dvh", ignoreCase = true
                        ) == true -> "Dolby Vision"
                        else -> info.hdr
                    }
                )
                C.TRACK_TYPE_AUDIO -> info.copy(
                    audioCodec = format.codecs
                        ?: format.sampleMimeType
                )
                else -> info
            }
        }
        return info
    }

    private fun updateState(
        isPlaying: Boolean = _state.value.isPlaying,
        isBuffering: Boolean = _state.value.isBuffering,
        tracks: List<TrackInfo> = _state.value.tracks,
        errorMessage: String? = _state.value.errorMessage,
        ended: Boolean = _state.value.ended,
        unsupportedReason: String? = _state.value.unsupportedReason
    ) {
        // Position/buffered are whole seconds in state (the
        // seekbar steps in whole seconds): sub-second churn
        // recomposed the whole player screen twice a second
        // and stuttered frames / ghosted overlay text.
        val positionSecMs =
            (player.currentPosition.coerceAtLeast(0) / 1000) * 1000
        val next = _state.value.copy(
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            positionMs = positionSecMs,
            durationMs = player.duration.let { if (it == C.TIME_UNSET) 0 else it },
            speed = player.playbackParameters.speed,
            tracks = tracks,
            errorMessage = errorMessage,
            ended = ended,
            isLive = runCatching {
                player.isCurrentMediaItemLive
            }.getOrDefault(false),
            bufferedPercent = BufferLogic.aheadPercent(
                positionMs = positionSecMs,
                bufferedPositionMs = runCatching {
                    player.bufferedPosition
                }.getOrDefault(player.currentPosition),
                durationMs = player.duration.let {
                    if (it == C.TIME_UNSET) 0 else it
                }
            ),
            bufferedAheadMs = (BufferLogic.aheadMs(
                positionMs = positionSecMs,
                bufferedPositionMs = runCatching {
                    player.bufferedPosition
                }.getOrDefault(positionSecMs)
            ) / 1000) * 1000,
            // Bucket to 0.1 Mbps so the estimate jitter does
            // not emit a new state every refresh.
            networkSpeedBps = (runCatching {
                bandwidthMeter.bitrateEstimate
            }.getOrDefault(0) / 100_000) * 100_000,
            networkSpeedKnown = bandwidthSampleSeen,
            bufferProfile = loadControl.profile,
            info = readInfo(),
            unsupportedReason = unsupportedReason
        )
        if (next != _state.value) _state.value = next
    }

    override fun refreshPosition() {
        runCatching {
            updateState()
            val now = System.currentTimeMillis()
            val pos = _state.value.positionMs
            val aheadMs = _state.value.bufferedAheadMs
            // A long rebuffer wait on a slow connection is
            // deliberate (adaptive profile), but never let
            // it feel endless: after 25s of buffering, resume
            // with whatever buffer has built up.
            if (_state.value.isBuffering) {
                if (bufferingSinceMs == 0L) {
                    bufferingSinceMs = now
                    bufferingStartPositionMs = pos
                }
                loadControl.rebufferCapMs =
                    if (now - bufferingSinceMs > 25_000) {
                        3_000L
                    } else {
                        Long.MAX_VALUE
                    }
            } else {
                bufferingSinceMs = 0L
                loadControl.rebufferCapMs = Long.MAX_VALUE
            }
            updateAbrCap(now)
            // Last-stage recovery played from 0:00 only to
            // get the decoder initialised; once frames flow,
            // return to the resume point instead of leaving
            // the viewer at the credits.
            if (pendingResumeMs > 3_000 &&
                player.isPlaying && pos >= 1_500
            ) {
                val resumeMs = pendingResumeMs
                pendingResumeMs = 0
                intendedPositionMs = resumeMs
                lastProgressPositionMs = resumeMs
                lastProgressAtMs = now
                bufferingSinceMs = 0L
                player.setSeekParameters(
                    SeekParameters.CLOSEST_SYNC
                )
                player.seekTo(resumeMs)
                _state.value = _state.value.copy(
                    noticeMessage =
                        "Back to where you left off."
                )
            }
            if (player.isPlaying) {
                intendedPositionMs = pos
                // Real progress past the recovery point:
                // a later, separate incident gets its own
                // recovery stages instead of inheriting an
                // exhausted count.
                if (recoveryAttempt > 0 &&
                    pos > lastRecoveryPositionMs + 30_000
                ) {
                    recoveryAttempt = 0
                }
            }
            if (player.isPlaying &&
                pos > prepareStartPositionMs + 500
            ) {
                hasPlayedCurrentItem = true
                startStallAttempt = 0
            }
            // Start stall (episode switch: buffering at
            // 0:00, Mbps flowing, play icon, no first
            // frame). Checked BEFORE the buffer-building
            // exemption below: a growing buffer at the
            // start with no frames is exactly this wedge,
            // and exempting it left the switch buffering
            // until the 45s watchdog. Recover by fully
            // reopening the item (stop flushes renderer +
            // FFmpeg decoder), bounded; then surface the
            // error so source fallback runs.
            val bufferingForMs = if (bufferingSinceMs > 0) {
                now - bufferingSinceMs
            } else {
                0L
            }
            if (BufferLogic.isStartStall(
                    isBuffering = _state.value.isBuffering,
                    playWhenReady = player.playWhenReady,
                    hasPlayed = hasPlayedCurrentItem,
                    bufferingForMs = bufferingForMs,
                    bufferedAheadMs = aheadMs,
                    attempt = startStallAttempt,
                    sinceLastRecoveryMs =
                        now - lastStartRecoveryAtMs
                )
            ) {
                val item = currentMediaItem
                if (item != null) {
                    startStallAttempt++
                    lastStartRecoveryAtMs = now
                    bufferingSinceMs = now
                    bufferingStartPositionMs = intendedPositionMs
                    lastBufferedAheadMs = 0L
                    lastProgressPositionMs = intendedPositionMs
                    lastProgressAtMs = now
                    runCatching { player.stop() }
                    player.setMediaItem(item, intendedPositionMs)
                    player.prepare()
                    player.play()
                    _state.value = _state.value.copy(
                        isBuffering = true,
                        isPlaying = false,
                        errorMessage = null,
                        noticeMessage =
                            "Playback stalled, recovering..."
                    )
                    return@runCatching
                }
            }
            if (!hasPlayedCurrentItem &&
                _state.value.isBuffering &&
                player.playWhenReady &&
                startStallAttempt >= 2 &&
                bufferingForMs >= 10_000 &&
                !bufferingStuckReported
            ) {
                bufferingStuckReported = true
                runCatching { player.pause() }
                _state.value = _state.value.copy(
                    isBuffering = false,
                    isPlaying = false,
                    errorMessage = "Playback could not start " +
                        "on this source. Try another " +
                        "source/quality, or download the file."
                )
                return@runCatching
            }
            // Data still arriving and the buffer still
            // building is a slow connection, not a wedge:
            // keep the stuck timer from killing it, but
            // only while the buffer is thin. A large
            // buffer with no frames is a decoder stall
            // (checked below), however fast it grew.
            val bufferBuilding = _state.value.isBuffering &&
                aheadMs < 10_000 &&
                AdaptiveBufferLogic.isBufferBuilding(
                    lastBufferedAheadMs, aheadMs
                )
            lastBufferedAheadMs = aheadMs
            if (pos > lastProgressPositionMs + 250 ||
                !_state.value.isBuffering || bufferBuilding
            ) {
                lastProgressPositionMs = pos
                lastProgressAtMs = now
                if (!_state.value.isBuffering) {
                    bufferingStuckReported = false
                }
            } else if (
                BufferLogic.isDecoderStall(
                    isBuffering = _state.value.isBuffering,
                    playWhenReady = player.playWhenReady,
                    bufferingForMs = if (bufferingSinceMs > 0) {
                        now - bufferingSinceMs
                    } else {
                        0
                    },
                    bufferedAheadMs = aheadMs,
                    positionAdvancedMs =
                        pos - bufferingStartPositionMs,
                    attempt = recoveryAttempt,
                    sinceLastRecoveryMs =
                        now - lastRecoveryAtMs
                )
            ) {
                // Plenty of media is buffered (data arrived
                // fine) but no frame comes out: the decoder
                // is wedged on this spot, not the network.
                // Flush it by rolling back to an earlier
                // keyframe in stages; the third stage
                // re-prepares the item. Only after these
                // real attempts may the stuck error below
                // surface to source fallback.
                recoveryAttempt++
                val stuckMs = maxOf(
                    intendedPositionMs, pos, pendingResumeMs
                )
                val rollbackMs = BufferLogic.recoveryTargetMs(
                    stuckMs, recoveryAttempt - 1
                )
                if (rollbackMs == 0L && stuckMs > 3_000) {
                    pendingResumeMs = stuckMs
                }
                intendedPositionMs = rollbackMs
                lastRecoveryAtMs = now
                lastRecoveryPositionMs = rollbackMs
                lastProgressPositionMs = rollbackMs
                lastProgressAtMs = now
                bufferingSinceMs = 0L
                lastBufferedAheadMs = 0L
                val legacy = isSoftwareDecoding()
                player.setSeekParameters(
                    if (legacy) SeekParameters.CLOSEST_SYNC
                    else SeekParameters.EXACT
                )
                val item = currentMediaItem
                if (recoveryAttempt >= 3 && item != null) {
                    prepareStartPositionMs = rollbackMs
                    player.setMediaItem(item, rollbackMs)
                    player.prepare()
                } else {
                    player.seekTo(rollbackMs)
                }
                player.play()
                _state.value = _state.value.copy(
                    isBuffering = true,
                    errorMessage = null,
                    noticeMessage =
                        "Playback stalled, recovering..."
                )
            } else if (
                BufferLogic.isStuckBuffering(
                    isBuffering = _state.value.isBuffering,
                    playWhenReady = player.playWhenReady,
                    nowMs = now,
                    lastProgressAtMs = lastProgressAtMs,
                    alreadyReported = bufferingStuckReported
                )
            ) {
                // Decoder/extractor wedged (seen on legacy
                // MPEG-4 after a seek near the end: data
                // arrives at high Mbps but no frame ever
                // comes out, and the process later died).
                // Stop hammering it and surface a clean
                // error so source fallback / dialog runs
                // instead of buffering forever.
                bufferingStuckReported = true
                runCatching { player.pause() }
                _state.value = _state.value.copy(
                    isBuffering = false,
                    isPlaying = false,
                    errorMessage = "Buffering got stuck on " +
                        "this source (the decoder stopped " +
                        "producing frames). Try another " +
                        "source/quality, or download the file."
                )
            }
        }
    }

    override fun clearError() {
        _state.value = _state.value.copy(errorMessage = null)
    }

    override fun clearNotice() {
        _state.value = _state.value.copy(noticeMessage = null)
    }

    private fun readTracks(): List<TrackInfo> {
        val result = mutableListOf<TrackInfo>()
        val groups = player.currentTracks.groups
        for ((groupIndex, group) in groups.withIndex()) {
            val kind = when (group.type) {
                C.TRACK_TYPE_AUDIO -> TrackKind.AUDIO
                C.TRACK_TYPE_TEXT -> TrackKind.SUBTITLE
                else -> continue
            }
            for (trackIndex in 0 until group.length) {
                if (!group.isTrackSupported(trackIndex)) continue
                val format = group.getTrackFormat(trackIndex)
                val label = buildString {
                    append(format.label ?: format.language ?: "Track ${trackIndex + 1}")
                    format.language?.let { language ->
                        if (format.label != null) append(" ($language)")
                    }
                    if (kind == TrackKind.AUDIO && format.channelCount > 0) {
                        append(" · ${format.channelCount}ch")
                    }
                }
                result.add(
                    TrackInfo(
                        id = "$groupIndex:$trackIndex",
                        kind = kind,
                        label = label,
                        selected = group.isTrackSelected(trackIndex)
                    )
                )
            }
        }
        return result
    }

    /**
     * Start a new item cleanly (episode/quality/source
     * switch, resume): stop first so the previous load,
     * renderer and FFmpeg decoder are fully cancelled/
     * flushed, reset every watchdog/recovery counter so
     * nothing stale from the previous item blocks this
     * one, show buffering at once, and playWhenReady
     * true from the first moment.
     */
    private fun beginItem(item: MediaItem, startPositionMs: Long) {
        _state.value = EngineState(
            isBuffering = true,
            positionMs = startPositionMs,
            speed = _state.value.speed,
            networkSpeedKnown = bandwidthSampleSeen
        )
        resetAdaptiveState()
        currentMediaItem = item
        externalSubtitles.clear()
        currentVideoMime = null
        currentVideoFormat = null
        currentAudioFormat = null
        loadControl.legacyStart = currentUseFfmpegDemux
        prepareStartPositionMs = startPositionMs
        recoveryAttempt = 0
        startStallAttempt = 0
        lastStartRecoveryAtMs = 0
        hasPlayedCurrentItem = false
        pendingResumeMs = 0
        intendedPositionMs = startPositionMs
        lastRecoveryAtMs = 0
        lastRecoveryPositionMs = startPositionMs
        bufferingStuckReported = false
        bufferingSinceMs = System.currentTimeMillis()
        bufferingStartPositionMs = startPositionMs
        lastBufferedAheadMs = 0L
        lastProgressPositionMs = startPositionMs
        lastProgressAtMs = System.currentTimeMillis()
        runCatching { player.stop() }
        runCatching { player.clearMediaItems() }
        player.setMediaItem(item, startPositionMs)
        player.prepare()
        player.play()
    }

    override fun prepare(
        server: Server,
        source: Source,
        subtitleFiles: List<Pair<File, String>>,
        startPositionMs: Long
    ) {
        currentServer = server
        currentSource = source
        routeContainer(
            source.fileName.ifBlank { source.path },
            "source:${server.id}:${source.id}:${source.path}",
            source.sizeBytes
        )
        val subtitles = subtitleFiles.mapNotNull { (file, ext) ->
            val mime = when (ext.lowercase()) {
                "srt" -> MimeTypes.APPLICATION_SUBRIP
                "vtt" -> MimeTypes.TEXT_VTT
                "ass", "ssa" -> MimeTypes.TEXT_SSA
                else -> return@mapNotNull null
            }
            MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
                .setMimeType(mime)
                .setLanguage("und")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        }
        // FTP uses a stable identifier URI (FtpDataSource opens the
        // real server/path pair); HTTP uses the real file URL.
        // Credentials are never put in either URI.
        val mediaUri = when (server.protocol) {
            ServerProtocol.FTP -> "ftp://server-${server.id}/source-${source.id}"
            ServerProtocol.HTTP, ServerProtocol.HTTPS ->
                HttpFiles.urlFor(server, source.path)
        }
        val item = MediaItem.Builder()
            .setUri(mediaUri)
            .setSubtitleConfigurations(subtitles)
            .build()
        beginItem(item, startPositionMs)
    }

    override fun prepareLocal(file: File, startPositionMs: Long) {
        currentServer = null
        currentSource = null
        routeContainer(
            file.name,
            "local:${file.absolutePath}",
            file.length()
        )
        val item = MediaItem.Builder().setUri(Uri.fromFile(file)).build()
        beginItem(item, startPositionMs)
    }

    override fun prepareStream(
        stream: NetworkStream,
        startPositionMs: Long
    ) {
        val parsed = stream.parsed()
        if (parsed == null) {
            _state.value = _state.value.copy(
                errorMessage = "That stream URL is not valid anymore."
            )
            return
        }
        // Synthetic server/source carry credentials + path for the
        // HTTP/FTP data sources; credentials never enter the URI
        // for HTTP/FTP. RTSP keeps userinfo in the URI because
        // RtspMediaSource reads it from there.
        currentServer = parsed.syntheticServer()
        currentSource = parsed.syntheticSource()
        routeContainer(
            parsed.fileName,
            "stream:${stream.id}:${parsed.displayUrl}",
            0,
            forceMedia3 = parsed.kind != StreamKind.FILE
        )
        val mediaUri = when (parsed.scheme) {
            "ftp" -> "ftp://stream/${stream.id}"
            "rtsp" -> parsed.url
            else -> parsed.displayUrl
        }
        val mimeType = when (parsed.kind) {
            StreamKind.HLS -> MimeTypes.APPLICATION_M3U8
            StreamKind.DASH -> MimeTypes.APPLICATION_MPD
            else -> null
        }
        val item = MediaItem.Builder()
            .setUri(mediaUri)
            .apply { mimeType?.let { setMimeType(it) } }
            .build()
        // Live streams ignore a resume position.
        beginItem(
            item,
            if (parsed.liveKind) 0 else startPositionMs
        )
    }

    private var aspectMode: AspectMode = AspectMode.FIT

    override fun addExternalSubtitle(file: File) {
        val item = currentMediaItem ?: return
        val mime = when (file.extension.lowercase()) {
            "vtt" -> MimeTypes.TEXT_VTT
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            else -> MimeTypes.APPLICATION_SUBRIP
        }
        externalSubtitles += MediaItem.SubtitleConfiguration.Builder(
            Uri.fromFile(file)
        )
            .setMimeType(mime)
            .setLanguage("und")
            .setLabel(file.name)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
        val position = player.currentPosition
        val wasPlaying = player.playWhenReady
        val existing = item.localConfiguration
            ?.subtitleConfigurations ?: emptyList()
        val rebuilt = item.buildUpon()
            .setSubtitleConfigurations(
                (existing + externalSubtitles).distinctBy { it.uri }
            )
            .build()
        currentMediaItem = rebuilt
        bufferingSinceMs = System.currentTimeMillis()
        bufferingStartPositionMs = position
        runCatching { player.stop() }
        player.setMediaItem(rebuilt, position)
        player.prepare()
        if (wasPlaying) player.play() else player.pause()
    }

    override fun setBufferProfile(profile: BufferProfile) {
        if (loadControl.profile == profile) return
        loadControl.profile = profile
        _state.value = _state.value.copy(bufferProfile = profile)
    }

    private fun resetAdaptiveState() {
        loadControl.profile = BufferProfile.NORMAL
        loadControl.rebufferCapMs = Long.MAX_VALUE
        bufferingSinceMs = 0L
        lastBufferedAheadMs = 0L
        abrCapUpdatedAtMs = 0L
        abrNoticeShown = false
        if (abrCapBps != 0) {
            abrCapBps = 0
            runCatching {
                player.trackSelectionParameters =
                    player.trackSelectionParameters.buildUpon()
                        .setMaxVideoBitrate(Int.MAX_VALUE)
                        .build()
            }
        }
    }

    /**
     * HLS/DASH only: when measured speed cannot sustain the
     * selected rendition, cap the rendition bitrate so the
     * player drops quality promptly instead of stalling.
     * Single-track (progressive) files are never capped --
     * there is no lower rendition to drop to, and capping
     * could leave no selectable track. Changes are throttled
     * so renditions do not flap every second.
     */
    private fun updateAbrCap(nowMs: Long) {
        // Local files have no connection to adapt to.
        if (currentServer == null) return
        val group = player.currentTracks.groups
            .firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
        val bitrates = if (group == null) {
            emptyList()
        } else {
            (0 until group.length)
                .map { group.getTrackFormat(it).bitrate }
                .filter { it > 0 }
        }
        val selectedBps = if (group == null) {
            0
        } else {
            (0 until group.length)
                .firstOrNull { group.isTrackSelected(it) }
                ?.let { group.getTrackFormat(it).bitrate } ?: 0
        }
        val desired = if (bitrates.size < 2 || selectedBps <= 0 ||
            !bandwidthSampleSeen
        ) {
            0
        } else {
            AdaptiveBufferLogic.abrCapBps(
                networkBps = bandwidthMeter.bitrateEstimate,
                selectedBps = selectedBps.toLong(),
                lowestBps = bitrates.min().toLong()
            )
        }
        if (desired == abrCapBps) return
        if (abrCapBps != 0 &&
            nowMs - abrCapUpdatedAtMs < 10_000
        ) {
            return
        }
        abrCapBps = desired
        abrCapUpdatedAtMs = nowMs
        runCatching {
            player.trackSelectionParameters =
                player.trackSelectionParameters.buildUpon()
                    .setMaxVideoBitrate(
                        if (desired > 0) desired else Int.MAX_VALUE
                    )
                    .build()
        }
        if (desired > 0 && !abrNoticeShown) {
            abrNoticeShown = true
            _state.value = _state.value.copy(
                noticeMessage = "Slow connection: quality " +
                    "lowered to keep playing smoothly."
            )
        }
    }

    override fun setAspectMode(mode: AspectMode) {
        aspectMode = mode
        applyAspectMode()
    }

    private fun applyAspectMode() {
        playerView?.resizeMode = when (aspectMode) {
            AspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            AspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            AspectMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        }
    }

    /**
     * Ask the display to match the video frame rate (Android 11+
     * Surface.setFrameRate), so 24/25/30fps content does not
     * judder on a 60/120Hz panel. Best-effort only.
     */
    private fun applyFrameRateHint() {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        val fps = runCatching {
            player.currentTracks.groups
                .firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
                ?.let { group ->
                    (0 until group.length).firstOrNull {
                        group.isTrackSelected(it)
                    }?.let { group.getTrackFormat(it).frameRate }
                }
        }.getOrNull() ?: return
        if (fps <= 0f) return
        val surfaceView = playerView?.videoSurfaceView
            as? android.view.SurfaceView ?: return
        runCatching {
            surfaceView.holder.surface?.setFrameRate(
                fps,
                android.view.Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
            )
        }
    }

    override fun play() {
        runCatching {
            val item = currentMediaItem
            // Tap play while buffering must actually start:
            // if a stuck/error state paused the player,
            // reopen the item instead of play() on a dead
            // load that never produces a frame.
            if (item != null &&
                (bufferingStuckReported ||
                    _state.value.errorMessage != null ||
                    player.playbackState == Player.STATE_IDLE)
            ) {
                bufferingStuckReported = false
                startStallAttempt = 0
                hasPlayedCurrentItem = false
                bufferingSinceMs = System.currentTimeMillis()
                bufferingStartPositionMs = intendedPositionMs
                lastProgressAtMs = System.currentTimeMillis()
                _state.value = _state.value.copy(
                    isBuffering = true,
                    errorMessage = null
                )
                runCatching { player.stop() }
                player.setMediaItem(item, intendedPositionMs)
                player.prepare()
            }
            player.play()
        }
    }

    override fun pause() { runCatching { player.pause() } }

    override fun seekTo(positionMs: Long) {
        runCatching {
            // Whole-second stepping, like MHUSIQ.
            val snapped = (positionMs / 1000) * 1000
            val duration = player.duration.let {
                if (it == C.TIME_UNSET) 0 else it
            }
            val target = BufferLogic.clampSeekMs(snapped, duration)
            // Legacy software decoding: land on a sync frame.
            // Exact seeks into old MPEG-4/DivX encodes land
            // on non-key frames -> pixelated corruption and
            // a wedged decoder. Modern codecs keep exact.
            val legacy = isSoftwareDecoding()
            player.setSeekParameters(
                if (legacy) SeekParameters.CLOSEST_SYNC
                else SeekParameters.EXACT
            )
            lastProgressPositionMs = target
            lastProgressAtMs = System.currentTimeMillis()
            bufferingStuckReported = false
            intendedPositionMs = target
            // A seek during a start buffering spell must
            // not reset the stall timer (the video showed
            // seek resetting 0:00 and buffering on): keep
            // the original spell start so recovery fires.
            if (!_state.value.isBuffering ||
                bufferingSinceMs == 0L
            ) {
                bufferingSinceMs = 0L
            }
            bufferingStartPositionMs = target
            // A deliberate seek supersedes any pending
            // return-to-resume from recovery.
            pendingResumeMs = 0
            player.seekTo(target)
            updateState()
        }
    }

    override fun setSpeed(speed: Float) {
        runCatching {
            player.setPlaybackSpeed(speed.coerceIn(0.25f, 4f))
        }
        updateState()
    }

    override fun selectTrack(track: TrackInfo) {
        val parts = track.id.split(":")
        if (parts.size != 2) return
        val groupIndex = parts[0].toIntOrNull() ?: return
        val trackIndex = parts[1].toIntOrNull() ?: return
        val groups = player.currentTracks.groups
        if (groupIndex !in groups.indices) return
        val group = groups[groupIndex]
        if (trackIndex !in 0 until group.length) return
        val override = TrackSelectionOverride(group.mediaTrackGroup, trackIndex)
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(group.type, false)
            .setOverrideForType(override)
            .build()
        updateState(tracks = readTracks())
    }

    override fun disableSubtitles() {
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        updateState(tracks = readTracks())
    }

    private var subtitleScale: Float = 1f
    private var subtitlePosition: Float =
        SyncSettings.POSITION_DEFAULT
    private var playerView: PlayerView? = null
    private var currentMediaItem: MediaItem? = null
    private val externalSubtitles = mutableListOf<MediaItem.SubtitleConfiguration>()

    override fun setSubtitleScale(scale: Float) {
        subtitleScale = scale
        applySubtitleScale()
    }

    private fun applySubtitleScale() {
        // Default fractional size is 0.0533 of view height.
        playerView?.subtitleView?.setFractionalTextSize(
            0.0533f * subtitleScale
        )
    }

    override fun setSubtitlePosition(position: Float) {
        subtitlePosition = SyncSettings.clampPosition(position)
        applySubtitlePosition()
    }

    private fun applySubtitlePosition() {
        playerView?.subtitleView?.setBottomPaddingFraction(
            subtitlePosition
        )
    }

    private fun applySubtitleStyle() {
        // No background/window box: white text with only a
        // soft dark drop shadow so it stays readable.
        playerView?.subtitleView?.apply {
            setApplyEmbeddedStyles(false)
            setApplyEmbeddedFontSizes(false)
            setStyle(
                CaptionStyleCompat(
                    Color.WHITE,
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                    Color.BLACK,
                    null
                )
            )
        }
    }

    override fun setSubtitleDelayMs(delayMs: Int) {
        subtitleDelayMs =
            SyncSettings.clampSubtitleDelayMs(delayMs)
    }

    override fun setAudioDelayMs(delayMs: Int) {
        audioDelayMs = SyncSettings.clampAudioDelayMs(delayMs)
    }

    override fun createView(context: Context): View {
        return PlayerView(context).apply {
            player = this@Media3PlayerEngine.player
            useController = false
            setKeepContentOnPlayerReset(true)
            playerView = this
            runCatching { applySubtitleScale() }
            runCatching { applySubtitlePosition() }
            runCatching { applySubtitleStyle() }
            runCatching { applyAspectMode() }
        }
    }

    override fun release() {
        player.release()
    }

    companion object {
        /** A real transfer sample was seen (process-wide). */
        @Volatile
        var bandwidthSampleSeen: Boolean = false

        val bandwidthListenerRegistered =
            java.util.concurrent.atomic.AtomicBoolean(false)
    }
}

/**
 * Renderer whose render position is shifted back by a live
 * delay, so its frames/cues appear that much later against
 * the (audio) playback clock. Used for subtitle delay and
 * for holding video back when audio must come earlier.
 */
@OptIn(UnstableApi::class)
private class ShiftedRenderer(
    renderer: Renderer,
    private val shiftMs: () -> Int
) : ForwardingRenderer(renderer) {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        super.render(
            positionUs - shiftMs() * 1_000L, elapsedRealtimeUs
        )
    }

    override fun getDurationToProgressUs(
        positionUs: Long,
        elapsedRealtimeUs: Long
    ): Long = super.getDurationToProgressUs(
        positionUs - shiftMs() * 1_000L, elapsedRealtimeUs
    )
}

/**
 * PCM delay line for positive audio delay: outputs exactly
 * as many bytes as it receives, holding the newest audio
 * back behind silence. Raising the delay inserts silence,
 * lowering it drops the oldest held audio, both live.
 * Encoded passthrough/offload audio bypasses PCM processing
 * in Media3, so delay applies to decoded PCM playback.
 */
@OptIn(UnstableApi::class)
private class AudioDelayProcessor(
    private val delayMs: () -> Int
) : BaseAudioProcessor() {

    private var sampleRate = 0
    private var frameSize = 0
    private var pending = ByteArray(0)
    private var pendingStart = 0
    private var pendingSize = 0
    private var appliedDelayBytes = 0

    override fun onConfigure(
        inputAudioFormat: AudioProcessor.AudioFormat
    ): AudioProcessor.AudioFormat {
        sampleRate = inputAudioFormat.sampleRate
        val bytesPerSample = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_8BIT -> 1
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> 0
        }
        frameSize = bytesPerSample * inputAudioFormat.channelCount
        return if (frameSize > 0 && sampleRate > 0) {
            inputAudioFormat
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    private fun delayBytes(): Int {
        if (frameSize <= 0 || sampleRate <= 0) return 0
        val frames = sampleRate.toLong() *
            delayMs().coerceAtLeast(0) / 1_000L
        return (frames * frameSize).toInt()
    }

    private fun ensureCapacity(extra: Int) {
        if (pendingStart + pendingSize + extra <= pending.size) {
            return
        }
        if (pendingSize + extra <= pending.size) {
            System.arraycopy(
                pending, pendingStart, pending, 0, pendingSize
            )
            pendingStart = 0
            return
        }
        val grown = ByteArray(
            maxOf(pendingSize + extra, pending.size * 2, 8192)
        )
        System.arraycopy(
            pending, pendingStart, grown, 0, pendingSize
        )
        pending = grown
        pendingStart = 0
    }

    private fun appendSilence(count: Int) {
        if (count <= 0) return
        ensureCapacity(count)
        // Silence goes in front of held audio: shift it back.
        System.arraycopy(
            pending, pendingStart,
            pending, pendingStart + count, pendingSize
        )
        java.util.Arrays.fill(
            pending, pendingStart, pendingStart + count, 0
        )
        pendingSize += count
    }

    private fun dropOldest(count: Int) {
        val drop = minOf(count, pendingSize)
        pendingStart += drop
        pendingSize -= drop
        if (pendingSize == 0) pendingStart = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        runCatching { queueInputGuarded(inputBuffer) }
            .onFailure {
                // Delay bookkeeping failed: pass audio
                // through untouched rather than crash.
                runCatching {
                    val output =
                        replaceOutputBuffer(
                            inputBuffer.remaining()
                        )
                    output.put(inputBuffer)
                    output.flip()
                }
            }
    }

    private fun queueInputGuarded(inputBuffer: ByteBuffer) {
        val inputSize = inputBuffer.remaining()
        if (inputSize == 0) return
        // Reconcile held audio with the live delay value.
        val target = delayBytes()
        when {
            target > appliedDelayBytes ->
                appendSilence(target - appliedDelayBytes)
            target < appliedDelayBytes ->
                dropOldest(appliedDelayBytes - target)
        }
        appliedDelayBytes = target
        ensureCapacity(inputSize)
        inputBuffer.get(
            pending, pendingStart + pendingSize, inputSize
        )
        pendingSize += inputSize
        val output = replaceOutputBuffer(inputSize)
        output.put(pending, pendingStart, inputSize)
        output.flip()
        dropOldest(inputSize)
    }

    override fun onFlush() {
        runCatching { onFlushGuarded() }
    }

    private fun onFlushGuarded() {
        pendingStart = 0
        pendingSize = 0
        appliedDelayBytes = 0
        // Re-prime with silence on the next input so a seek
        // keeps the same delay instead of losing it.
        appendSilence(delayBytes())
        appliedDelayBytes = delayBytes()
    }

    override fun onReset() {
        pending = ByteArray(0)
        pendingStart = 0
        pendingSize = 0
        appliedDelayBytes = 0
        sampleRate = 0
        frameSize = 0
    }
}

/**
 * Default renderers, with text/video renderers wrapped for
 * live sync shifts and the audio sink carrying the PCM
 * delay processor. Everything else (hardware selector,
 * extension mode, decoder fallback) stays as configured.
 */
@OptIn(UnstableApi::class)
private class WiStreamRenderersFactory(
    context: Context,
    private val forceFfmpegVideo: () -> Boolean,
    private val forceFfmpegAudio: () -> Boolean,
    private val subtitleShiftMs: () -> Int,
    private val videoDelayMs: () -> Int,
    private val audioPcmDelayMs: () -> Int
) : DefaultRenderersFactory(context) {

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>
    ) {
        // FFmpeg fallback renderer FIRST, but it only
        // claims a format when no phone hardware decoder
        // accepts that codec/profile/size/fps (checked in
        // supportsFormat before playback, so there is no
        // failed attempt first), or on a forced retry after
        // hardware failed at start. Hardware-supported
        // files go to the MediaCodec renderer below.
        // Registration failure degrades to hardware-only
        // playback instead of force-closing every video.
        val legacyAdded = runCatching {
        if (FfmpegLegacy.isAvailable()) {
            out.add(
                ShiftedRenderer(
                    FfmpegLegacy.Renderer(
                        allowedVideoJoiningTimeMs,
                        eventHandler,
                        eventListener,
                        50,
                        java.util.function.Predicate { format ->
                            !forceFfmpegVideo() &&
                                LegacyDecoderPolicy
                                    .phoneHardwareSupports(
                                        format.sampleMimeType,
                                        format.codecs,
                                        format.width,
                                        format.height,
                                        format.frameRate,
                                        format.bitrate
                                    )
                        }
                    ),
                    videoDelayMs
                )
            )
        }
        }.isSuccess
        val before = out.size
        super.buildVideoRenderers(
            context, extensionRendererMode, mediaCodecSelector,
            enableDecoderFallback, eventHandler, eventListener,
            allowedVideoJoiningTimeMs, out
        )
        for (index in before until out.size) {
            out[index] = ShiftedRenderer(out[index], videoDelayMs)
        }
    }

    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>
    ) {
        val before = out.size
        super.buildTextRenderers(
            context, output, outputLooper,
            extensionRendererMode, out
        )
        for (index in before until out.size) {
            out[index] =
                ShiftedRenderer(out[index], subtitleShiftMs)
        }
    }

    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>
    ) {
        // FFmpeg audio renderer FIRST, but it only claims
        // a codec/channel/rate the phone cannot decode
        // (TrueHD/MLP, DTS, WMA, RealAudio, ALAC...), or
        // on a forced retry, so supported AAC/MP3/Opus/
        // Vorbis/FLAC stay on the phone decoder below.
        // Same audio sink: sync, speed and audio delay
        // behave identically.
        val phoneRenderers = ArrayList<Renderer>()
        super.buildAudioRenderers(
            context, extensionRendererMode,
            mediaCodecSelector, enableDecoderFallback,
            audioSink, eventHandler, eventListener,
            phoneRenderers
        )
        runCatching {
            if (FfmpegLegacy.isAvailable()) {
                out.add(
                    FfmpegLegacy.AudioRenderer(
                        eventHandler,
                        eventListener,
                        audioSink,
                        java.util.function.Predicate { format ->
                            !forceFfmpegAudio() &&
                                LegacyDecoderPolicy
                                    .phoneSupportsAudio(
                                        format.sampleMimeType,
                                        format.channelCount,
                                        format.sampleRate
                                    )
                        }
                    )
                )
            }
        }.isSuccess
        out.addAll(phoneRenderers)
    }

    // Media3 1.5.1 signature (no enableOffload parameter;
    // that arrived in a later Media3 version).
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink {
        // Float output disables audio processing in Media3;
        // it was already off by default, and the delay
        // processor needs the PCM chain. Offload likewise
        // bypasses processing and was not enabled.
        return DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(false)
            .setEnableAudioTrackPlaybackParams(
                enableAudioTrackPlaybackParams
            )
            .setAudioProcessors(
                arrayOf<AudioProcessor>(
                    AudioDelayProcessor(audioPcmDelayMs)
                )
            )
            .build()
    }
}

/**
 * DefaultLoadControl with a runtime-switchable profile.
 * Media3 fixes the load control at player build time, so
 * the NORMAL tuning lives in the delegate and this wrapper
 * only widens two decisions when the profile rises:
 * keep loading to a bigger reservoir (same byte cap), and
 * wait for more buffered media before resuming after a
 * stall. Everything else (allocator, lifecycle, back
 * buffer) is the delegate's.
 *
 * Every LoadControl method is forwarded EXPLICITLY:
 * Kotlin interface delegation (`by delegate`) only
 * generates forwarders for abstract methods, and in
 * Media3 1.5.1 every LoadControl method except
 * getAllocator() is a Java default whose body throws
 * "not implemented". Relying on delegation therefore
 * crashed player creation with "getBackBufferDurationUs
 * not implemented" (device crash, v0.7.105). Do not
 * remove these forwarders.
 * Read on the playback thread, written from the UI thread.
 */
@OptIn(UnstableApi::class)
private class AdaptiveLoadControl(
    private val delegate: DefaultLoadControl
) : LoadControl by delegate {

    @Volatile
    var profile: BufferProfile = BufferProfile.NORMAL

    /**
     * Upper bound on the rebuffer wait, lowered by the
     * engine when one buffering spell has already lasted
     * a long time so playback resumes with what it has.
     */
    @Volatile
    var rebufferCapMs: Long = Long.MAX_VALUE

    /** Legacy FFmpeg item: start on a small buffer
     *  instead of waiting for the full threshold at 0:00
     *  (software decode of SD files needs little lead). */
    @Volatile
    var legacyStart: Boolean = false

    // Explicit forwarders for every non-deprecated
    // LoadControl method (see class doc: delegation does
    // not forward Java default methods, and Media3 1.5.1
    // defaults throw "not implemented").
    override fun onPrepared(playerId: PlayerId) =
        delegate.onPrepared(playerId)

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<ExoTrackSelection?>
    ) = delegate.onTracksSelected(
        parameters, trackGroups, trackSelections
    )

    override fun onStopped(playerId: PlayerId) =
        delegate.onStopped(playerId)

    override fun onReleased(playerId: PlayerId) =
        delegate.onReleased(playerId)

    override fun getAllocator(): Allocator =
        delegate.getAllocator()

    override fun getBackBufferDurationUs(
        playerId: PlayerId
    ): Long = delegate.getBackBufferDurationUs(playerId)

    override fun retainBackBufferFromKeyframe(
        playerId: PlayerId
    ): Boolean =
        delegate.retainBackBufferFromKeyframe(playerId)

    override fun shouldContinuePreloading(
        timeline: Timeline,
        mediaPeriodId: MediaSource.MediaPeriodId,
        bufferedDurationUs: Long
    ): Boolean = delegate.shouldContinuePreloading(
        timeline, mediaPeriodId, bufferedDurationUs
    )

    // Media3 1.5 calls the Parameters overloads; the
    // deprecated primitive overloads are never invoked by
    // the player, so overriding those would silently do
    // nothing.
    override fun shouldContinueLoading(
        parameters: LoadControl.Parameters
    ): Boolean {
        if (delegate.shouldContinueLoading(parameters)) {
            return true
        }
        val targets = AdaptiveBufferLogic.targets(profile)
        if (targets.maxBufferMs <=
            AdaptiveBufferLogic.targets(BufferProfile.NORMAL)
                .maxBufferMs
        ) {
            return false
        }
        return parameters.bufferedDurationUs <
            targets.maxBufferMs * 1_000L &&
            delegate.getAllocator()
                .totalBytesAllocated <
            targets.targetBufferBytes
    }

    override fun shouldStartPlayback(
        parameters: LoadControl.Parameters
    ): Boolean {
        if (!delegate.shouldStartPlayback(parameters)) {
            // Legacy start: 250ms buffered is enough to
            // produce first frames; waiting for the full
            // 1s+ threshold at 0:00 read as a stall.
            return legacyStart &&
                parameters.bufferedDurationUs >= 250_000L
        }
        // Live: never add latency for a bigger reservoir.
        if (parameters.targetLiveOffsetUs != C.TIME_UNSET) {
            return true
        }
        val targets = AdaptiveBufferLogic.targets(profile)
        val requiredMs = if (parameters.rebuffering) {
            minOf(
                targets.bufferForPlaybackAfterRebufferMs.toLong(),
                rebufferCapMs,
                if (legacyStart) 1_000L else Long.MAX_VALUE
            )
        } else if (legacyStart) {
            minOf(targets.bufferForPlaybackMs.toLong(), 250L)
        } else {
            targets.bufferForPlaybackMs.toLong()
        }
        // At 2x the buffer drains twice as fast.
        val requiredUs = requiredMs * 1_000.0 *
            parameters.playbackSpeed.coerceAtLeast(0.25f)
        return parameters.bufferedDurationUs >= requiredUs
    }
}

/** Buffering display + stuck/seek guards (pure, tested). */
internal object BufferLogic {
    const val STUCK_BUFFERING_MS = 45_000L

    fun aheadMs(positionMs: Long, bufferedPositionMs: Long): Long =
        (bufferedPositionMs - positionMs).coerceAtLeast(0)

    /**
     * Percent of the REMAINING media already buffered.
     * ExoPlayer's bufferedPercentage is buffered/duration,
     * which read as a stuck "72%" after a seek near the
     * end even though it says nothing about download
     * progress from the playhead.
     */
    fun aheadPercent(
        positionMs: Long,
        bufferedPositionMs: Long,
        durationMs: Long
    ): Int {
        if (durationMs <= 0 || positionMs >= durationMs) return 0
        val remaining = durationMs - positionMs
        return (aheadMs(positionMs, bufferedPositionMs) * 100 /
            remaining).toInt().coerceIn(0, 100)
    }

    /** Never seek into the last seconds: old containers
     *  wedge the extractor/decoder there. */
    fun clampSeekMs(positionMs: Long, durationMs: Long): Long {
        val pos = positionMs.coerceAtLeast(0)
        if (durationMs <= 10_000) return pos
        return pos.coerceAtMost(durationMs - 5_000)
    }

    /** Rollback target for recovery stage [attempt]
     *  (0-based): 10s, then 30s, then 60s before the
     *  stuck point, so the decoder restarts from an
     *  earlier keyframe instead of the exact bad spot. */
    fun recoveryTargetMs(stuckMs: Long, attempt: Int): Long {
        val backMs = when (attempt) {
            0 -> 10_000L
            1 -> 30_000L
            else -> 60_000L
        }
        return (stuckMs - backMs).coerceAtLeast(0)
    }

    /** Legacy gets all three rollback stages; modern
     *  hardware decoding gets one. Near the start there
     *  is nothing to roll back to. */
    fun canRecoverDecoder(
        legacy: Boolean,
        targetMs: Long,
        attempt: Int
    ): Boolean = targetMs > 3_000 &&
        attempt < if (legacy) 3 else 1

    /**
     * Decoder wedge, not a slow network: buffering for a
     * while with plenty of media already buffered ahead
     * and the position not moving. While data is still
     * arriving and the buffer is thin this stays false,
     * so a slow connection is waited out, never failed.
     * Stages are spaced so each rollback gets a real
     * chance before the next.
     */
    /**
     * Start stall: buffering since the item opened, never
     * played a frame, yet data is flowing (buffered ahead
     * built up). Not bandwidth -- reopening the item
     * (stop + prepare) flushes the wedged renderer/
     * decoder. Bounded attempts, spaced so each reopen
     * gets a real chance; a thin buffer is a slow
     * connection and is waited out instead.
     */
    fun isStartStall(
        isBuffering: Boolean,
        playWhenReady: Boolean,
        hasPlayed: Boolean,
        bufferingForMs: Long,
        bufferedAheadMs: Long,
        attempt: Int,
        sinceLastRecoveryMs: Long
    ): Boolean = isBuffering && playWhenReady &&
        !hasPlayed &&
        attempt < 2 &&
        bufferingForMs >= 8_000 &&
        bufferedAheadMs >= 3_000 &&
        (attempt == 0 || sinceLastRecoveryMs >= 8_000)

    fun isDecoderStall(
        isBuffering: Boolean,
        playWhenReady: Boolean,
        bufferingForMs: Long,
        bufferedAheadMs: Long,
        positionAdvancedMs: Long,
        attempt: Int,
        sinceLastRecoveryMs: Long
    ): Boolean = isBuffering && playWhenReady &&
        attempt < 3 &&
        bufferingForMs >= 10_000 &&
        bufferedAheadMs >= 10_000 &&
        positionAdvancedMs < 1_000 &&
        sinceLastRecoveryMs >= 15_000

    /** A retry budget is per incident: once playback has
     *  really run again (10s of playing or 15s of
     *  position advance), the next failure starts fresh
     *  instead of inheriting an exhausted count. */
    fun shouldResetRetries(
        accumulatedPlayingMs: Long,
        positionAdvancedMs: Long
    ): Boolean = accumulatedPlayingMs >= 10_000 ||
        positionAdvancedMs >= 15_000

    fun isStuckBuffering(
        isBuffering: Boolean,
        playWhenReady: Boolean,
        nowMs: Long,
        lastProgressAtMs: Long,
        alreadyReported: Boolean
    ): Boolean = isBuffering && playWhenReady &&
        !alreadyReported &&
        nowMs - lastProgressAtMs > STUCK_BUFFERING_MS

    /** Roll a stuck near-end resume back so reopening the
     *  title does not resume into the same wedge. */
    fun safeResumeMs(positionMs: Long, durationMs: Long): Long =
        if (durationMs > 120_000 &&
            positionMs > durationMs - 30_000
        ) {
            durationMs - 60_000
        } else {
            positionMs.coerceAtLeast(0)
        }
}

/**
 * FFmpeg fallback routing policy (pure parts unit tested).
 *
 * Hardware always wins: a format the phone hardware
 * decoder accepts (codec + profile + size + fps +
 * bitrate) plays on hardware and never enters software.
 * Normal codecs/profiles the phone cannot decode
 * (legacy codecs, Hi10P/4:2:2/4:4:4 H.264, HEVC/VP9/AV1
 * profile failures, ProRes/DNxHD class, TrueHD/MLP/DTS
 * class audio) are eligible for the bundled FFmpeg
 * fallback. Dolby Vision is deliberately excluded.
 */
internal object LegacyDecoderPolicy {
    private val fallbackVideoMimes = setOf(
        "video/avc", "video/hevc", "video/av01",
        "video/x-vnd.on2.vp9", "video/x-vnd.on2.vp8",
        "video/mp4v-es",      // MPEG-4 Part 2 / DivX / Xvid
        "video/divx",
        "video/x-divx",
        "video/3gpp",         // H.263
        "video/h263",
        "video/mpeg2",
        "video/mpeg",
        "video/x-mpeg2",
        "video/mp2v",
        "video/vc1",
        "video/x-ms-vc1",
        "video/x-ms-wmv",
        "video/x-flv",
        "video/sorenson",
        "video/x-sorenson",
        "video/mjpeg",
        "video/x-motion-jpeg",
        "video/vnd.rn-realvideo",
        "video/x-pn-realvideo",
        "video/theora",
        "video/x-ms-wmv1",
        "video/x-ms-wmv2",
        "video/h261",
        "video/x-vp6",
        "video/x-svq",
        "video/cinepak",
        "video/prores",
        "video/x-prores",
        "video/dnxhd",
        "video/x-dnxhd",
        "video/dv",
        "video/jpeg2000",
        "video/x-jpeg2000"
    )

    private val fallbackAudioMimes = setOf(
        "audio/x-ms-wma",
        "audio/vnd.rn-realaudio",
        "audio/x-realaudio",
        "audio/atrac",
        "audio/ac3",
        "audio/eac3",
        "audio/vnd.dts",
        "audio/vnd.dts.hd",
        "audio/true-hd",
        "audio/alac",
        "audio/x-ape",
        "audio/x-wavpack",
        "audio/x-tta",
        "audio/gsm",
        "audio/qcelp",
        "audio/evrc",
        "audio/speex",
        // Eligible only when the phone decoder rejects the
        // channel count / sample rate / profile; the
        // renderer predicate still prefers the phone.
        "audio/mp4a-latm",
        "audio/mpeg",
        "audio/opus",
        "audio/vorbis",
        "audio/flac",
        "audio/3gpp",
        "audio/amr-wb"
    )

    private val fallbackAudioCodecs = setOf(
        "wmav1", "wmav2", "wmapro", "wmalossless",
        "wmavoice", "cook", "ra_144", "ra_288", "sipr",
        "ralf", "atrac1", "atrac3", "atrac3p",
        "atrac3plus", "atrac9", "ac3", "eac3", "dts",
        "dca", "truehd", "mlp", "alac", "ape",
        "wavpack", "tta", "aac", "mp3", "mp2", "mp1",
        "opus", "vorbis", "flac", "amr_nb", "amr_wb",
        "amrnb", "amrwb", "gsm", "gsm_ms", "qcelp",
        "evrc", "speex", "binkaudio_dct",
        "binkaudio_rdft", "mpc7", "mpc8", "tak",
        "shorten", "nellymoser", "qdm2", "qdmc",
        "truespeech", "mace3", "mace6", "ilbc",
        "xma1", "xma2", "on2avc", "dss_sp",
        "sol_dpcm", "g722", "g726", "g726le",
        "dsd_lsbf", "dsd_msbf", "dsd_lsbf_planar",
        "dsd_msbf_planar"
    )

    /** Audio the FFmpeg renderer may decode when the
     *  phone has no decoder for it. */
    fun allowSoftwareAudioFallback(
        mimeType: String?,
        codecs: String?
    ): Boolean {
        val mime = mimeType?.lowercase()
        val codec = codecs?.lowercase()
        return mime in fallbackAudioMimes ||
            codec in fallbackAudioCodecs ||
            codec?.startsWith("adpcm_") == true ||
            codec?.startsWith("pcm_") == true ||
            mime?.startsWith("audio/x-ffmpeg-") == true
    }

    private val audioSupportCache =
        java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** True when any phone decoder (hardware or built-in
     *  software) accepts this audio MIME type. */
    fun phoneSupportsAudio(mimeType: String?): Boolean =
        phoneSupportsAudio(mimeType, 0, 0)

    /** Channel/rate-aware: a phone AAC decoder that caps
     *  at 5.1/48kHz does not support 7.1/192kHz, so that
     *  file goes to FFmpeg instead of failing/silence. */
    fun phoneSupportsAudio(
        mimeType: String?,
        channelCount: Int,
        sampleRate: Int
    ): Boolean {
        if (mimeType == null) return false
        val canonical = mimeType.lowercase()
        val key = "$canonical|$channelCount|$sampleRate"
        return audioSupportCache.getOrPut(key) {
            runCatching {
                android.media.MediaCodecList(
                    android.media.MediaCodecList.REGULAR_CODECS
                ).codecInfos.any { info ->
                    // Passthrough-only AC-3/DTS/TrueHD
                    // outputs do not decode to PCM for the
                    // phone speaker; FFmpeg audio is
                    // better there.
                    !info.isEncoder &&
                        !info.name.contains(
                            "passthrough", ignoreCase = true
                        ) &&
                        info.supportedTypes.any {
                            it.equals(
                                canonical, ignoreCase = true
                            )
                        } &&
                        runCatching {
                            val audio = info
                                .getCapabilitiesForType(
                                    canonical
                                ).audioCapabilities
                            audio != null &&
                                (channelCount <= 0 ||
                                    channelCount <=
                                    audio.maxInputChannelCount) &&
                                (sampleRate <= 0 ||
                                    audio.isSampleRateSupported(
                                        sampleRate
                                    ))
                        }.getOrDefault(false)
                }
            }.getOrDefault(false)
        }
    }

    /** FFmpeg-eligible video MIME (hardware still wins;
     *  see route/phoneHardwareSupports). Dolby Vision
     *  MIME types are never eligible. */
    fun allowSoftwareFallback(mimeType: String): Boolean {
        val mime = mimeType.lowercase()
        if (mime.contains("dolby")) return false
        return mime in fallbackVideoMimes ||
            mime.startsWith("video/x-ffmpeg-")
    }

    /** Built-in software decoders, for the honest SW label. */
    fun isSoftwareDecoderName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.startsWith("ffmpeg-") ||
            lower.startsWith("c2.android.") ||
            lower.startsWith("omx.google.") ||
            lower.contains(".android.")
    }

    /** Which decoder a video format starts on. */
    enum class Route { PHONE_HARDWARE, FFMPEG, PHONE_SOFTWARE }

    fun route(
        mimeType: String,
        phoneHardwareSupported: Boolean,
        ffmpegAvailable: Boolean
    ): Route = when {
        phoneHardwareSupported -> Route.PHONE_HARDWARE
        allowSoftwareFallback(mimeType) && ffmpegAvailable ->
            Route.FFMPEG
        else -> Route.PHONE_SOFTWARE
    }

    /** Container aliases -> the MIME Android decoders use. */
    fun canonicalMime(mimeType: String): String =
        when (mimeType.lowercase()) {
            "video/divx", "video/x-divx" -> "video/mp4v-es"
            "video/h263" -> "video/3gpp"
            "video/mpeg", "video/x-mpeg2", "video/mp2v" ->
                "video/mpeg2"
            "video/vc1" -> "video/x-ms-vc1"
            "video/sorenson", "video/x-sorenson" -> "video/x-flv"
            "video/x-motion-jpeg" -> "video/mjpeg"
            "video/x-pn-realvideo" -> "video/vnd.rn-realvideo"
            "video/x-ms-wmv1", "video/x-ms-wmv2" ->
                "video/x-ms-wmv"
            "video/x-prores" -> "video/prores"
            "video/x-dnxhd" -> "video/dnxhd"
            else -> mimeType.lowercase()
        }

    /**
     * Android CodecProfileLevel profile a codec string
     * requires, or null when unknown/not profile-gated.
     * -1 means a known profile no Android hardware
     * decoder class claims (HEVC Rext 12-bit/4:4:4,
     * AV1 Professional), so FFmpeg starts directly.
     * Pure, unit tested.
     */
    fun requiredProfile(
        mimeType: String?,
        codecs: String?
    ): Int? {
        val mime = mimeType?.lowercase() ?: return null
        val codec = codecs?.lowercase()?.trim()
            ?: return null
        return when {
            mime == "video/avc" ||
                codec.startsWith("avc1") ||
                codec.startsWith("avc3") -> {
                // avc1.PPCCLL (hex profile/constraint/level)
                val hex = codec.substringAfter('.', "")
                val profileIdc = hex.take(2)
                    .toIntOrNull(16) ?: return null
                when (profileIdc) {
                    66 -> 1        // Baseline
                    77 -> 2        // Main
                    88 -> 4        // Extended
                    100 -> 8       // High
                    110 -> 16      // High 10 (Hi10P)
                    122 -> 32      // High 4:2:2
                    244 -> 64      // High 4:4:4 Predictive
                    44 -> 64       // CAVLC 4:4:4
                    else -> null
                }
            }
            mime == "video/hevc" ||
                codec.startsWith("hev1") ||
                codec.startsWith("hvc1") -> {
                // hvc1.<profile>... / demuxer hvc1.<profile>
                val profile = codec.split('.')
                    .getOrNull(1)?.filter { it.isDigit() }
                    ?.toIntOrNull() ?: return null
                when (profile) {
                    1 -> 1         // Main
                    2 -> 2         // Main 10
                    3 -> 4         // Main Still Picture
                    4 -> -1        // Rext (12-bit/4:2:2/4:4:4)
                    else -> -1
                }
            }
            mime == "video/x-vnd.on2.vp9" ||
                codec.startsWith("vp09") -> {
                val profile = codec.split('.')
                    .getOrNull(1)?.toIntOrNull()
                    ?: return null
                when (profile) {
                    0 -> 1
                    1 -> 2
                    2 -> 4         // 10/12-bit 4:2:0
                    3 -> 8         // 10/12-bit 4:2:2/4:4:4
                    else -> -1
                }
            }
            mime == "video/x-vnd.on2.vp8" ||
                codec.startsWith("vp08") -> 1
            mime == "video/av01" ||
                codec.startsWith("av01") -> {
                val profile = codec.split('.')
                    .getOrNull(1)?.toIntOrNull()
                    ?: return null
                when (profile) {
                    0 -> 1         // Main (8/10-bit 4:2:0)
                    1 -> 2         // High
                    else -> -1     // Professional
                }
            }
            else -> null
        }
    }

    private val hardwareCache =
        java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private fun isHardwareDecoder(
        info: android.media.MediaCodecInfo
    ): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            return info.isHardwareAccelerated
        }
        val name = info.name.lowercase()
        return !name.startsWith("c2.android") &&
            !name.startsWith("omx.google") &&
            !name.contains(".sw.")
    }

    fun phoneHardwareSupports(
        mimeType: String?,
        width: Int,
        height: Int
    ): Boolean = phoneHardwareSupports(
        mimeType, null, width, height, 0f, 0
    )

    /**
     * True only when a real hardware decoder on this phone
     * accepts this codec at this profile/size/fps/bitrate.
     * Software decoders (c2.android.*) do not count: those
     * files start on FFmpeg instead of failing in the
     * phone decoder first. Unknown profile/size/fps does
     * not block hardware; a start failure then retries
     * once through FFmpeg (remembered per source).
     */
    fun phoneHardwareSupports(
        mimeType: String?,
        codecs: String?,
        width: Int,
        height: Int,
        frameRate: Float,
        bitrate: Int
    ): Boolean {
        if (mimeType == null) return false
        if (mimeType.lowercase().contains("dolby") ||
            codecs?.lowercase()?.startsWith("dvh") == true
        ) {
            return false
        }
        val canonical = canonicalMime(mimeType)
        val required = requiredProfile(mimeType, codecs)
        if (required == -1) return false
        val fpsKey = if (frameRate > 0) {
            kotlin.math.round(frameRate).toInt()
        } else {
            0
        }
        val key = "$canonical|${codecs?.lowercase()}|" +
            "${width}x$height|$fpsKey|$bitrate"
        return hardwareCache.getOrPut(key) {
            runCatching {
                android.media.MediaCodecList(
                    android.media.MediaCodecList.REGULAR_CODECS
                ).codecInfos.any { info ->
                    !info.isEncoder &&
                        info.supportedTypes.any {
                            it.equals(canonical, ignoreCase = true)
                        } &&
                        isHardwareDecoder(info) &&
                        runCatching {
                            val caps = info
                                .getCapabilitiesForType(canonical)
                            val profileOk = required == null ||
                                caps.profileLevels.any {
                                    it.profile == required
                                }
                            val video = caps.videoCapabilities
                            val sizeOk = video == null ||
                                width <= 0 || height <= 0 ||
                                video.isSizeSupported(
                                    width, height
                                )
                            val rateOk = video == null ||
                                width <= 0 || height <= 0 ||
                                frameRate <= 0f ||
                                video.areSizeAndRateSupported(
                                    width, height,
                                    frameRate.toDouble()
                                )
                            val bitrateOk = video == null ||
                                bitrate <= 0 ||
                                video.bitrateRange.contains(
                                    bitrate
                                )
                            profileOk && sizeOk && rateOk &&
                                bitrateOk
                        }.getOrDefault(false)
                }
            }.getOrDefault(false)
        }
    }

    /**
     * Whether a legacy mid-file failure may enter staged
     * keyframe-rollback recovery (see BufferLogic).
     * Kept name for the existing tests; recovery no
     * longer jumps straight to 0:00 and abandons the
     * resume point there.
     */
    fun shouldRetryFromStart(
        mimeType: String,
        startPositionMs: Long,
        alreadyRetried: Boolean
    ): Boolean = allowSoftwareFallback(mimeType) &&
        startPositionMs > 3_000 && !alreadyRetried
}
