package com.wistream.app.ui

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.os.Build
import android.util.Rational
import android.view.Surface
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.wistream.app.data.AdaptiveBufferLogic
import com.wistream.app.data.AspectMode
import com.wistream.app.data.BufferProfile
import com.wistream.app.data.LowSpeedTracker
import com.wistream.app.data.Ftp
import com.wistream.app.data.HttpFiles
import com.wistream.app.data.MediaEntry
import com.wistream.app.data.NetworkStream
import com.wistream.app.data.PlaylistLogic
import com.wistream.app.data.Repository
import com.wistream.app.data.ServerProtocol
import com.wistream.app.data.Source
import com.wistream.app.data.SourceOrdering
import com.wistream.app.data.SwipeSeekLogic
import com.wistream.app.data.SyncSettings
import com.wistream.app.data.TimeDisplayLogic
import com.wistream.app.data.formatBytes
import com.wistream.app.data.formatDuration
import com.wistream.app.player.Media3PlayerEngine
import com.wistream.app.player.PlayerEngine
import com.wistream.app.player.TrackKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class PlayerMenu {
    NONE, SUBTITLE, AUDIO, SOURCE, SPEED, MORE, PLAYLIST
}

private const val BUFFER_WATCHDOG_MS = 45_000L
private const val MAX_SOURCE_RETRIES = 2


/**
 * Player window state: landscape lock, keep-screen-on,
 * immersive bars, brightness restore. Applied ONCE at
 * the player destination, OUTSIDE the per-episode key:
 * episode/quality/source switches replace the screen
 * under that key, and when this lived inside the screen
 * its dispose restored the previous orientation and the
 * new screen re-requested landscape -- the player
 * visibly rotated/flipped on every switch. Now the lock
 * is held through switches and restored only on exit.
 */
@Composable
fun PlayerWindowEffects() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val activity = context as? Activity
        val previousOrientation = activity?.requestedOrientation
            ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        // Fixed landscape on the side the phone is already
        // held (never SENSOR_LANDSCAPE: the sensor can flip
        // between the two landscape sides mid-playback and
        // on episode switch). Rotation 270 = reverse side.
        @Suppress("DEPRECATION")
        val rotation = activity?.windowManager
            ?.defaultDisplay?.rotation
        activity?.requestedOrientation =
            if (rotation == Surface.ROTATION_270) {
                ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val previousBrightness =
            activity?.window?.attributes?.screenBrightness ?: -1f
        onDispose {
            activity?.window?.let { window ->
                val attrs = window.attributes
                attrs.screenBrightness = previousBrightness
                window.attributes = attrs
            }
            activity?.requestedOrientation = previousOrientation
            activity?.window?.clearFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
    }

    // Immersive: hide status + navigation bars while playing
    // (swipe from edge reveals them briefly), restore on exit.
    DisposableEffect(Unit) {
        val activity = context as? Activity
        val window = activity?.window
        val controller = window?.let {
            WindowCompat.getInsetsController(it, it.decorView)
        }
        val previousCutout = if (Build.VERSION.SDK_INT >= 28) {
            window?.attributes?.layoutInDisplayCutoutMode
        } else {
            null
        }
        if (window != null && Build.VERSION.SDK_INT >= 28) {
            val attrs = window.attributes
            attrs.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams
                    .LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = attrs
        }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat
                .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            if (window != null && previousCutout != null &&
                Build.VERSION.SDK_INT >= 28
            ) {
                val attrs = window.attributes
                attrs.layoutInDisplayCutoutMode = previousCutout
                window.attributes = attrs
            }
        }
    }
}

/**
 * Full-screen lightweight hardware-decoder player for library
 * titles and network streams. Library playback owns source
 * fallback (error or ~20s buffering moves to the next source,
 * keeping position); a stream has one source, so failures are
 * explained honestly with Download/Back instead.
 */
@Composable
fun PlayerScreen(
    repository: Repository,
    entry: MediaEntry?,
    stream: NetworkStream? = null,
    initialSource: Source? = null,
    localFile: File? = null,
    startPositionMs: Long = 0,
    nextEntry: MediaEntry? = null,
    previousEntry: MediaEntry? = null,
    playlist: List<MediaEntry> = emptyList(),
    onPlayEpisode: (MediaEntry) -> Unit = {},
    onPlayNext: (MediaEntry) -> Unit = {},
    onPlayPrevious: (MediaEntry) -> Unit = {},
    onBack: () -> Unit,
    onDownload: (MediaEntry, Source) -> Unit = { _, _ -> },
    onDownloadStream: (NetworkStream) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine: PlayerEngine = remember { Media3PlayerEngine(context) }
    val engineState by engine.state.collectAsState()

    var currentSource by remember { mutableStateOf<Source?>(null) }
    var startGeneration by remember { mutableIntStateOf(0) }
    var triedSourceIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var retryCount by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    var fatalError by remember { mutableStateOf<String?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf(PlayerMenu.NONE) }
    var scrubSeconds by remember { mutableFloatStateOf(-1f) }
    var bufferingSince by remember { mutableLongStateOf(0L) }
    var startedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var outcomeRecordedFor by remember { mutableIntStateOf(-1) }
    // Per-incident retry budget: accumulated real playing
    // time / position advance since the last failure.
    var playingAccumMs by remember { mutableLongStateOf(0L) }
    var retryAnchorPositionMs by remember { mutableLongStateOf(0L) }
    var lastGoodPositionMs by remember { mutableLongStateOf(0L) }
    var locked by remember { mutableStateOf(false) }
    var unlockVisible by remember { mutableStateOf(false) }
    // Holder read only by the small overlay composable, so
    // rapid Volume/Brightness % updates during a swipe do
    // not recompose the whole player screen (that made the
    // label ghost/double and frames stutter).
    val gestureLabelState = remember { mutableStateOf<String?>(null) }
    var unsupportedDismissed by remember { mutableStateOf<String?>(null) }
    // Low-internet policy: sustained-low-speed detection,
    // adaptive buffer profile, lower-quality suggestion /
    // auto-switch (see LowSpeedTracker).
    val lowSpeedTracker = remember { LowSpeedTracker() }
    var lowQualitySuggestion by
        remember { mutableStateOf<Source?>(null) }

    val qualityMode by repository.qualityMode.collectAsState()
    val autoplayNext by repository.autoplayNext.collectAsState()
    val defaultSpeed by repository.defaultSpeed.collectAsState()
    val subtitleSize by repository.subtitleSize.collectAsState()
    val subtitlePosition by
        repository.subtitlePosition.collectAsState()
    val subtitleDelayMs by
        repository.subtitleDelayMs.collectAsState()
    val audioDelayMs by repository.audioDelayMs.collectAsState()
    val showTotalTime by repository.showTotalTime.collectAsState()
    val gesturesEnabled by repository.gesturesEnabled.collectAsState()
    val aspectMode by repository.aspectMode.collectAsState()
    val pipActive by repository.pipActive.collectAsState()

    val title = entry?.displayTitle ?: stream?.title ?: "Player"
    val isLive = engineState.isLive ||
        (stream != null && localFile == null &&
            stream.kind == com.wistream.app.data.StreamKind.RTSP)

    // Dialogs/PiP can reveal the bars; re-hide when they close.
    LaunchedEffect(menu, fatalError, pipActive, locked) {
        if (!pipActive && menu == PlayerMenu.NONE &&
            fatalError == null
        ) {
            val activity = context as? Activity
            activity?.window?.let { window ->
                WindowCompat.getInsetsController(
                    window, window.decorView
                ).hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // System back leaves the video, never the app. Locked:
    // show the unlock hint instead of exiting.
    BackHandler {
        when {
            menu != PlayerMenu.NONE -> menu = PlayerMenu.NONE
            locked -> unlockVisible = true
            else -> onBack()
        }
    }

    // Armed only when the PiP window is dismissed mid-playback:
    // playback pauses at once (no background sound) and resumes
    // only when the user comes back into the app.
    val resumeAfterPipDismiss = remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    // Always pause on stop, PiP included: entering
                    // PiP never stops the activity, but dismissing
                    // the PiP window does, and pipActive may still
                    // read true then. Guarding on it left the
                    // sound playing in the background.
                    val wasPip = repository.pipActive.value
                    resumeAfterPipDismiss.value =
                        PipLogic.onStop(
                            pipActive = wasPip,
                            wasPlaying = engine.state.value.isPlaying
                        ) == PipLogic.StopAction
                            .PAUSE_AND_RESUME_ON_RETURN
                    if (wasPip) repository.pipActive.value = false
                    engine.pause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (resumeAfterPipDismiss.value) {
                        resumeAfterPipDismiss.value = false
                        engine.play()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(engineState.isPlaying, engineState.info) {
        repository.playerPlaying = engineState.isPlaying
        repository.playerVideoWidth = engineState.info?.width ?: 0
        repository.playerVideoHeight = engineState.info?.height ?: 0
    }

    fun orderedSources(): List<Source> {
        val e = entry ?: return emptyList()
        val order = SourceOrdering.ordered(
            e.sources.map { it.candidate() }, qualityMode
        ).map { it.sourceId }
        return order.mapNotNull { id -> e.sources.firstOrNull { it.id == id } }
    }

    fun startSource(source: Source, positionMs: Long, isFallback: Boolean) {
        lowSpeedTracker.resetForSource()
        lowQualitySuggestion = null
        val generation = ++startGeneration
        scope.launch {
            val server = runCatching {
                withContext(Dispatchers.IO) {
                    repository.db.serverById(source.serverId)
                }
            }.getOrNull()
            if (generation != startGeneration) return@launch
            if (server == null) {
                fatalError = "That server is no longer saved."
                return@launch
            }
            currentSource = source
            triedSourceIds = triedSourceIds + source.id
            bufferingSince = 0L
            startedAt = System.currentTimeMillis()
            if (isFallback) {
                notice = "Switched to ${source.serverName} (${source.quality})"
            }
            // Bounded subtitle fetch: unbounded sequential
            // fetch left a black screen and tripped the
            // watchdog; attaching later would re-prepare and
            // lose the buffer, so cap the wait instead.
            val subtitleFiles = kotlinx.coroutines.withTimeoutOrNull(
                1_500
            ) {
                withContext(Dispatchers.IO) {
                val matched = runCatching {
                    repository.db.subtitlesFor(source)
                }.getOrDefault(emptyList())
                    .filter {
                        it.second.lowercase() in
                            listOf("srt", "vtt", "ass", "ssa")
                    }
                matched.mapNotNull { (path, ext) ->
                    val target = File(
                        context.cacheDir,
                        "subs/${source.id}_${path.hashCode()}.$ext"
                    )
                    val ok = runCatching {
                        when (server.protocol) {
                            ServerProtocol.FTP ->
                                Ftp.fetchToFile(server, path, target)
                            ServerProtocol.HTTP, ServerProtocol.HTTPS ->
                                HttpFiles.fetchToFile(server, path, target)
                        }
                    }.getOrDefault(false)
                    if (ok) target to ext else null
                }
                }
            } ?: emptyList()
            if (generation != startGeneration) return@launch
            runCatching {
                engine.prepare(
                    server, source, subtitleFiles, positionMs
                )
            }.onFailure {
                fatalError = "Playback could not start on " +
                    "this source. Try another source/quality."
            }
        }
    }

    fun fallback(reason: String) {
        val e = entry
        val failed = currentSource
        if (e == null || localFile != null || failed == null) {
            fatalError = reason
            return
        }
        // Resume point: the engine position (a seek target
        // while buffering), never 0 just because a recovery
        // briefly played from the start.
        val resumeMs = com.wistream.app.player.BufferLogic
            .safeResumeMs(
                if (engineState.positionMs > 0) {
                    engineState.positionMs
                } else {
                    lastGoodPositionMs
                },
                engineState.durationMs
            )
        // Retry the same source twice before giving up on
        // it, each time rolling back to an earlier
        // keyframe (10s, then 30s) instead of re-seeking
        // the exact stuck spot that just failed.
        if (retryCount < MAX_SOURCE_RETRIES) {
            val rollbackMs = com.wistream.app.player
                .BufferLogic.recoveryTargetMs(
                    resumeMs, retryCount
                )
            retryCount++
            playingAccumMs = 0L
            retryAnchorPositionMs = rollbackMs
            notice = "Connection slow, retrying..."
            startSource(
                failed, rollbackMs, isFallback = false
            )
            return
        }
        retryCount = 0
        playingAccumMs = 0L
        repository.recordOutcome(failed.serverId, success = false)
        val nextCandidates = SourceOrdering.fallbackOrder(
            e.sources.map { it.candidate() },
            failed.candidate(),
            triedSourceIds
        )
        val next = nextCandidates.firstOrNull()?.let { candidate ->
            e.sources.firstOrNull { it.id == candidate.sourceId }
        }
        if (next == null) {
            fatalError = "All sources failed for this title. $reason"
        } else {
            notice = "Source problem, switching to ${next.serverName}..."
            retryAnchorPositionMs = resumeMs
            startSource(next, resumeMs, isFallback = true)
        }
    }

    fun savePosition() {
        val state = engine.state.value
        // Never save a buffering/error position: a wedged
        // near-end seek would otherwise be saved and every
        // reopen would resume straight back into the wedge.
        if (state.positionMs <= 0 || state.isBuffering ||
            state.errorMessage != null
        ) return
        val e = entry
        val s = stream
        when {
            e != null -> repository.saveHistory(
                e.id, state.positionMs, state.durationMs,
                currentSource?.id ?: 0
            )
            s != null && !state.isLive -> repository.saveStreamPosition(
                s.id, state.positionMs, state.durationMs
            )
        }
    }

    LaunchedEffect(defaultSpeed) { engine.setSpeed(defaultSpeed) }
    LaunchedEffect(subtitleSize) {
        engine.setSubtitleScale(subtitleSize.scale)
    }
    LaunchedEffect(
        subtitlePosition, subtitleDelayMs, audioDelayMs,
        controlsVisible
    ) {
        // While controls show, lift subtitles clear of the
        // seekbar/button row instead of crossing it.
        engine.setSubtitlePosition(
            if (controlsVisible) {
                maxOf(subtitlePosition, 0.19f)
            } else {
                subtitlePosition
            }
        )
        engine.setSubtitleDelayMs(subtitleDelayMs)
        engine.setAudioDelayMs(audioDelayMs)
    }
    LaunchedEffect(aspectMode) {
        engine.setAspectMode(aspectMode)
    }

    var endHandled by remember { mutableStateOf(false) }
    LaunchedEffect(engineState.ended) {
        if (engineState.ended && !endHandled) {
            endHandled = true
            val e = entry
            val s = stream
            if (e != null) {
                repository.setWatched(e, true)
                val next = nextEntry
                if (autoplayNext && next != null) {
                    notice = "Playing next: ${next.displayTitle}"
                    onPlayNext(next)
                }
            } else if (s != null && engineState.durationMs > 0) {
                repository.saveStreamPosition(
                    s.id, engineState.durationMs, engineState.durationMs
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        when {
            localFile != null -> runCatching {
                engine.prepareLocal(localFile, startPositionMs)
            }.onFailure {
                fatalError = "This downloaded file could " +
                    "not be played."
            }
            stream != null -> runCatching {
                engine.prepareStream(stream, startPositionMs)
            }.onFailure {
                fatalError = "This stream could not be played."
            }
            entry != null -> {
                val first = initialSource ?: orderedSources().firstOrNull()
                if (first == null) {
                    fatalError = "No source is available for this title."
                } else {
                    startSource(first, startPositionMs, isFallback = false)
                }
            }
            else -> fatalError = "Nothing to play."
        }
    }

    LaunchedEffect(Unit) {
        var tick = 0
        var watchedMarked = entry?.watched ?: true
        var lastAheadMs = 0L
        var lastAheadGrowthAt = 0L
        while (true) {
            delay(1_000)
            runCatching { engine.refreshPosition() }
            tick++
            val state = engine.state.value
            val e = entry
            if (e != null && !watchedMarked && state.durationMs > 0 &&
                state.durationMs > 60_000 &&
                state.positionMs >= state.durationMs - 30_000
            ) {
                watchedMarked = true
                repository.setWatched(e, true)
            }
            if (tick % 5 == 0) savePosition()
            val nowMs = System.currentTimeMillis()
            if (AdaptiveBufferLogic.isBufferBuilding(
                    lastAheadMs, state.bufferedAheadMs
                )
            ) {
                lastAheadGrowthAt = nowMs
            }
            lastAheadMs = state.bufferedAheadMs
            // Low-internet sampling (library source or
            // stream; never a downloaded file). Speed counts
            // only once the meter has a real sample.
            if (localFile == null && fatalError == null) {
                val sourceNow = currentSource
                val lower = if (e != null && sourceNow != null) {
                    SourceOrdering.lowerQuality(
                        e.sources.map { it.candidate() },
                        sourceNow.candidate(),
                        triedSourceIds,
                        networkBps = if (state.networkSpeedKnown) {
                            state.networkSpeedBps
                        } else {
                            0
                        },
                        durationMs = state.durationMs
                    )?.let { candidate ->
                        e.sources.firstOrNull {
                            it.id == candidate.sourceId
                        }
                    }
                } else {
                    null
                }
                val requiredBps = when {
                    sourceNow != null ->
                        AdaptiveBufferLogic.requiredBitrateBps(
                            formatBitrateBps = state.info.bitrateBps,
                            sizeBytes = sourceNow.sizeBytes,
                            durationMs = state.durationMs,
                            qualityRank = sourceNow.qualityRank
                        )
                    stream != null -> state.info.bitrateBps
                    else -> 0L
                }
                if (sourceNow != null || stream != null) {
                    val decision = lowSpeedTracker.onSample(
                        nowMs = nowMs,
                        networkBps = if (state.networkSpeedKnown) {
                            state.networkSpeedBps
                        } else {
                            0
                        },
                        requiredBps = requiredBps,
                        isBuffering = state.isBuffering,
                        isPlaying = state.isPlaying,
                        bufferedAheadMs = state.bufferedAheadMs,
                        hasLowerQuality = lower != null
                    )
                    engine.setBufferProfile(decision.profile)
                    // Freeze the first suggested target so
                    // the banner does not change quality
                    // under the user's finger as the speed
                    // estimate moves.
                    lowQualitySuggestion =
                        if (decision.suggestLowerQuality) {
                            lowQualitySuggestion ?: lower
                        } else {
                            null
                        }
                    val autoTarget = lowQualitySuggestion ?: lower
                    if (decision.autoSwitch && autoTarget != null) {
                        // Suggestion was shown and ignored
                        // while speed stayed low: switch,
                        // keeping the position. Rank only
                        // decreases, so this cannot loop.
                        retryCount = 0
                        notice = "Slow connection: switched to " +
                            "${autoTarget.quality} " +
                            "(${autoTarget.serverName}) " +
                            "for smoother playback."
                        startSource(
                            autoTarget,
                            com.wistream.app.player.BufferLogic
                                .safeResumeMs(
                                    state.positionMs,
                                    state.durationMs
                                ),
                            // Notice already set above with
                            // the reason; fallback notice
                            // would overwrite it.
                            isFallback = false
                        )
                    }
                }
            }
            if (state.isBuffering && localFile == null && entry != null) {
                if (bufferingSince == 0L) {
                    bufferingSince = nowMs
                } else if (
                    nowMs - bufferingSince > BUFFER_WATCHDOG_MS &&
                    nowMs - startedAt > BUFFER_WATCHDOG_MS &&
                    // Data still arriving (buffered-ahead
                    // grew within 20s, at any buffer size):
                    // waiting beats discarding the buffer.
                    // A full buffer with no frames is a
                    // decoder stall, recovered in the
                    // engine by keyframe rollback first.
                    nowMs - lastAheadGrowthAt > 20_000
                ) {
                    bufferingSince = 0L
                    fallback("The source stayed buffering for too long.")
                }
            } else {
                bufferingSince = 0L
            }
            if (state.isPlaying && state.positionMs > 0) {
                lastGoodPositionMs = state.positionMs
                playingAccumMs += 1_000
                if (com.wistream.app.player.BufferLogic
                        .shouldResetRetries(
                            playingAccumMs,
                            state.positionMs -
                                retryAnchorPositionMs
                        )
                ) {
                    // Playback really recovered: the next
                    // failure is a new incident with a full
                    // retry budget, and sources tried in an
                    // earlier incident are eligible again.
                    // (Before, the count only reset the
                    // first time a source ever played, so
                    // retries exhausted across incidents and
                    // a later buffering spell failed at once.)
                    retryCount = 0
                    playingAccumMs = 0L
                    retryAnchorPositionMs = state.positionMs
                    currentSource?.let {
                        triedSourceIds = setOf(it.id)
                    }
                }
            }
            val source = currentSource
            if (source != null && state.isPlaying &&
                outcomeRecordedFor != source.id.toInt()
            ) {
                outcomeRecordedFor = source.id.toInt()
                repository.recordOutcome(source.serverId, success = true)
            }
        }
    }

    LaunchedEffect(engineState.noticeMessage) {
        val message = engineState.noticeMessage
        if (message != null) {
            notice = message
            engine.clearNotice()
        }
    }

    LaunchedEffect(engineState.errorMessage) {
        val error = engineState.errorMessage
        if (error != null && fatalError == null) {
            engine.clearError()
            fallback(error)
        }
    }

    LaunchedEffect(controlsVisible, menu, locked, scrubSeconds) {
        if (controlsVisible && menu == PlayerMenu.NONE && !locked &&
            scrubSeconds < 0
        ) {
            delay(4_000)
            controlsVisible = false
        }
    }
    LaunchedEffect(unlockVisible) {
        if (unlockVisible) {
            delay(3_000)
            unlockVisible = false
        }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { gestureLabelState.value }.collect { label ->
            if (label != null) {
                delay(900)
                if (gestureLabelState.value == label) {
                    gestureLabelState.value = null
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            savePosition()
            repository.playerPlaying = false
            engine.release()
        }
    }

    val subtitleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val copied = withContext(Dispatchers.IO) {
                    runCatching {
                        val name = uri.lastPathSegment
                            ?.substringAfterLast('/') ?: "subtitle.srt"
                        val ext = name.substringAfterLast('.', "srt")
                            .lowercase()
                            .filter { it.isLetterOrDigit() }
                            .take(8).ifEmpty { "srt" }
                        val target = File(
                            context.cacheDir,
                            "subs/external_${System.currentTimeMillis()}.$ext"
                        )
                        target.parentFile?.mkdirs()
                        context.contentResolver.openInputStream(uri)
                            ?.use { input ->
                                target.outputStream().use { input.copyTo(it) }
                            } ?: return@runCatching null
                        target
                    }.getOrNull()
                }
                if (copied != null) {
                    engine.addExternalSubtitle(copied)
                    notice = "External subtitle added."
                } else {
                    notice = "That subtitle file could not be read."
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            factory = { ctx -> engine.createView(ctx) },
            modifier = Modifier.fillMaxSize()
        )

        if (!pipActive) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(gesturesEnabled, locked, isLive) {
                        if (!gesturesEnabled || locked) {
                            detectTapGestures {
                                if (locked) {
                                    unlockVisible = !unlockVisible
                                } else {
                                    controlsVisible = !controlsVisible
                                }
                            }
                        } else {
                            val activity = context as? Activity
                            val audio = context.getSystemService(
                                Context.AUDIO_SERVICE
                            ) as? AudioManager
                            var brightness = activity?.window?.attributes
                                ?.screenBrightness?.takeIf { it > 0f }
                                ?: 0.5f
                            var volumeFraction = audio?.let {
                                val max = it.getStreamMaxVolume(
                                    AudioManager.STREAM_MUSIC
                                ).coerceAtLeast(1)
                                it.getStreamVolume(
                                    AudioManager.STREAM_MUSIC
                                ).toFloat() / max
                            } ?: 0.5f
                            var speedBeforeHold = 1f
                            var holdActive = false
                            // System navigation gestures start at
                            // the screen edges (back from left/
                            // right, home/recents from bottom,
                            // shade from top). Player gestures
                            // must ignore touches that start in
                            // those edge zones, otherwise using
                            // phone navigation also changes
                            // brightness/volume (user report).
                            val edgeSide = 32.dp.toPx()
                            val edgeBottom = 36.dp.toPx()
                            val edgeTop = 24.dp.toPx()
                            // Bottom controls zone (seekbar +
                            // button row): a seekbar drag there
                            // must never be stolen by the
                            // brightness/volume vertical drag --
                            // a slightly diagonal seek drag used
                            // to change volume and cancel the
                            // seek, so the video could not be
                            // dragged at all (user video).
                            val controlsZone = 150.dp.toPx()
                            fun safeStart(
                                offset: androidx.compose.ui.geometry.Offset
                            ): Boolean =
                                offset.x >= edgeSide &&
                                    offset.x <= size.width - edgeSide &&
                                    offset.y >= edgeTop &&
                                    offset.y <= size.height - edgeBottom
                            fun safeDragStart(
                                offset: androidx.compose.ui.geometry.Offset
                            ): Boolean =
                                safeStart(offset) &&
                                    offset.y <=
                                        size.height - controlsZone
                            kotlinx.coroutines.coroutineScope {
                                launch {
                                    detectTapGestures(
                                        onTap = {
                                            controlsVisible =
                                                !controlsVisible
                                        },
                                        onDoubleTap = { offset ->
                                            if (!isLive && safeStart(offset)) {
                                                if (offset.x < size.width / 2) {
                                                    engine.seekTo(
                                                        (engineState.positionMs - 10_000)
                                                            .coerceAtLeast(0)
                                                    )
                                                    gestureLabelState.value = "−10s"
                                                } else {
                                                    engine.seekTo(
                                                        engineState.positionMs + 10_000
                                                    )
                                                    gestureLabelState.value = "+10s"
                                                }
                                            }
                                        },
                                        onLongPress = { offset ->
                                            if (safeStart(offset)) {
                                                holdActive = true
                                                speedBeforeHold =
                                                    engineState.speed
                                                engine.setSpeed(2f)
                                                gestureLabelState.value = "2x"
                                            }
                                        },
                                        onPress = {
                                            tryAwaitRelease()
                                            if (holdActive) {
                                                holdActive = false
                                                if (engineState.speed == 2f &&
                                                    speedBeforeHold != 2f
                                                ) {
                                                engine.setSpeed(
                                                    speedBeforeHold
                                                )
                                                gestureLabelState.value = null
                                                }
                                            }
                                        }
                                    )
                                }
                                launch {
                                    var dragActive = false
                                    var dragLeftSide = true
                                    // 0 undecided, 1 vertical
                                    // (brightness/volume),
                                    // 2 horizontal (swipe seek).
                                    // Axis locks to whichever
                                    // direction wins first, so
                                    // a diagonal drag cannot
                                    // do both (user: left-right
                                    // swipe seek was missing).
                                    var dragAxis = 0
                                    var totalX = 0f
                                    var totalY = 0f
                                    var appliedY = 0f
                                    var seekStartMs = 0L
                                    var seekTargetMs = 0L
                                    detectDragGestures(
                                        onDragStart = { offset ->
                                            dragActive = safeDragStart(offset)
                                            dragLeftSide =
                                                offset.x < size.width / 2
                                            dragAxis = 0
                                            totalX = 0f
                                            totalY = 0f
                                            appliedY = 0f
                                            seekStartMs =
                                                engineState.positionMs
                                            seekTargetMs = seekStartMs
                                        },
                                        onDragEnd = {
                                            if (dragActive &&
                                                dragAxis == 2 &&
                                                !isLive &&
                                                seekTargetMs != seekStartMs
                                            ) {
                                                engine.seekTo(seekTargetMs)
                                            }
                                            dragActive = false
                                            dragAxis = 0
                                        },
                                        onDragCancel = {
                                            dragActive = false
                                            dragAxis = 0
                                        }
                                    ) { change, dragAmount ->
                                        if (!dragActive) return@detectDragGestures
                                        change.consume()
                                        totalX += dragAmount.x
                                        totalY += dragAmount.y
                                        if (dragAxis == 0) {
                                            val threshold =
                                                18.dp.toPx()
                                            if (kotlin.math.abs(totalX) <
                                                threshold &&
                                                kotlin.math.abs(totalY) <
                                                threshold
                                            ) {
                                                return@detectDragGestures
                                            }
                                            dragAxis = if (
                                                kotlin.math.abs(totalX) >
                                                kotlin.math.abs(totalY) &&
                                                !isLive
                                            ) 2 else 1
                                        }
                                        if (dragAxis == 2) {
                                            seekTargetMs =
                                                SwipeSeekLogic.targetMs(
                                                    seekStartMs, totalX,
                                                    size.width,
                                                    engineState.durationMs
                                                )
                                            val deltaSec =
                                                (seekTargetMs -
                                                    seekStartMs) / 1000
                                            val sign = if (deltaSec >= 0)
                                                "+" else "−"
                                            val label = sign +
                                                kotlin.math.abs(deltaSec) +
                                                "s · " + formatDuration(
                                                    seekTargetMs
                                                )
                                            if (gestureLabelState.value !=
                                                label
                                            ) {
                                                gestureLabelState.value =
                                                    label
                                            }
                                            return@detectDragGestures
                                        }
                                        val verticalAmount =
                                            totalY - appliedY
                                        appliedY = totalY
                                        val fraction =
                                            -verticalAmount / size.height
                                                .coerceAtLeast(1)
                                        if (dragLeftSide) {
                                            brightness = (brightness +
                                                fraction * 1.6f)
                                                .coerceIn(0.01f, 1f)
                                            activity?.window?.let { window ->
                                                val attrs = window.attributes
                                                attrs.screenBrightness =
                                                    brightness
                                                window.attributes = attrs
                                            }
                                            val label =
                                                "Brightness ${(brightness * 100).toInt()}%"
                                            if (gestureLabelState.value != label) {
                                                gestureLabelState.value = label
                                            }
                                        } else {
                                            volumeFraction =
                                                (volumeFraction +
                                                    fraction * 1.6f)
                                                    .coerceIn(0f, 1f)
                                            audio?.let {
                                                val max =
                                                    it.getStreamMaxVolume(
                                                        AudioManager.STREAM_MUSIC
                                                    )
                                                val step =
                                                    (volumeFraction * max)
                                                        .toInt()
                                                if (it.getStreamVolume(
                                                        AudioManager.STREAM_MUSIC
                                                    ) != step
                                                ) {
                                                    it.setStreamVolume(
                                                        AudioManager.STREAM_MUSIC,
                                                        step,
                                                        0
                                                    )
                                                }
                                            }
                                            val label =
                                                "Volume ${(volumeFraction * 100).toInt()}%"
                                            if (gestureLabelState.value != label) {
                                                gestureLabelState.value = label
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
            )
        }

        if (engineState.isBuffering && !pipActive) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = Accent)
                val aheadSec =
                    (engineState.bufferedAheadMs / 1000).toInt()
                val speed = engineState.networkSpeedBps
                if (aheadSec > 0 || speed > 0) {
                    Text(
                        buildString {
                            append("Buffering")
                            if (aheadSec > 0) {
                                append(" · ${aheadSec}s ahead")
                            }
                            if (speed > 0) {
                                append(
                                    " · " + String.format(
                                        "%.1f Mbps", speed / 1_000_000.0
                                    )
                                )
                            }
                            if (engineState.bufferProfile !=
                                BufferProfile.NORMAL
                            ) {
                                append(
                                    " · slow connection, " +
                                        "building bigger buffer"
                                )
                            }
                        },
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .padding(top = 10.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        GestureLabelOverlay(gestureLabelState)

        // Low-internet suggestion: shown after sustained low
        // speed; auto-switches if ignored while speed stays
        // low (Keep stops that for this source).
        val suggestion = lowQualitySuggestion
        if (suggestion != null && !pipActive && !locked &&
            fatalError == null
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = 16.dp, end = 16.dp, bottom = 118.dp
                    )
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xE60A1012))
                    .border(
                        1.dp,
                        AmberWarn.copy(alpha = 0.55f),
                        RoundedCornerShape(16.dp)
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Column(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        "Slow connection" +
                            if (engineState.networkSpeedBps > 0) {
                                " (" + String.format(
                                    "%.1f Mbps",
                                    engineState.networkSpeedBps /
                                        1_000_000.0
                                ) + ")"
                            } else {
                                ""
                            },
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Switch to ${suggestion.quality} for " +
                            "smoother playback? Switching " +
                            "automatically if speed stays low.",
                        color = Color.White.copy(alpha = 0.82f),
                        fontSize = 11.5.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(Accent)
                        .pressScale {
                            retryCount = 0
                            notice = "Switched to " +
                                "${suggestion.quality} " +
                                "(${suggestion.serverName}) " +
                                "for smoother playback."
                            startSource(
                                suggestion,
                                com.wistream.app.player.BufferLogic
                                    .safeResumeMs(
                                        engineState.positionMs,
                                        engineState.durationMs
                                    ),
                                isFallback = false
                            )
                        }
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    Text(
                        "Switch",
                        color = OnAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .border(
                            1.dp,
                            Color.White.copy(alpha = 0.4f),
                            RoundedCornerShape(99.dp)
                        )
                        .pressScale {
                            lowSpeedTracker.dismissSuggestion()
                            lowQualitySuggestion = null
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                ) {
                    Text(
                        "Keep",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        notice?.let { text ->
            LaunchedEffect(text) {
                delay(4_000)
                if (notice == text) notice = null
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 96.dp, start = 16.dp, end = 16.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xD10A1012))
                    .border(1.dp, GreenOk.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Text(text, color = Color(0xFFDFF7EC), fontSize = 11.5.sp)
            }
        }

        if (locked && unlockVisible && !pipActive) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 36.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color.Black.copy(alpha = 0.65f))
                    .border(
                        1.dp, Color.White.copy(alpha = 0.35f),
                        RoundedCornerShape(99.dp)
                    )
                    .pressScale {
                        locked = false
                        unlockVisible = false
                        controlsVisible = true
                    }
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                AppIconView(
                    AppIcon.LOCK_OPEN, Color.White, size = 18.dp
                )
                Text(
                    "Unlock",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (controlsVisible && !locked && !pipActive) {
            // MHUSIQ-style controls: gradient scrims top/bottom,
            // center transport, thin whole-second seekbar, one
            // evenly spaced option row.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.55f),
                            0.28f to Color.Transparent,
                            0.62f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.68f)
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.4f))
                            .pressScale(onBack),
                        contentAlignment = Alignment.Center
                    ) {
                        AppIconView(
                            AppIcon.BACK, Color.White, size = 22.dp
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            title,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            when {
                                localFile != null -> "Downloaded file"
                                stream != null ->
                                    "${stream.kind.label} · ${stream.host}"
                                else -> currentSource?.let {
                                    "${it.serverName} · ${it.quality} · Auto fallback on"
                                } ?: ""
                            },
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        engineState.info.line.takeIf { it.isNotBlank() }
                            ?.let { infoLine ->
                                Text(
                                    infoLine,
                                    color = Color.White.copy(alpha = 0.6f),
                                    fontSize = 10.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                    }
                    if (isLive) {
                        Row(
                            verticalAlignment =
                                Alignment.CenterVertically,
                            horizontalArrangement =
                                Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(RedError)
                                .padding(
                                    horizontal = 10.dp, vertical = 5.dp
                                )
                        ) {
                            Box(
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                            )
                            Text(
                                "LIVE",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                }
                Spacer(Modifier.weight(1f))

                if (isLive) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(RedError)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "LIVE",
                            color = RedError,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Live stream — no seekbar. " +
                                "Position ${formatDuration(engineState.positionMs)}",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 11.sp
                        )
                    }
                } else if (engineState.durationMs > 0) {
                    val durationSeconds =
                        (engineState.durationMs / 1000).toFloat()
                            .coerceAtLeast(1f)
                    val positionSeconds = if (scrubSeconds >= 0) {
                        scrubSeconds
                    } else {
                        (engineState.positionMs / 1000).toFloat()
                    }
                    // Fixed-width tabular time labels: the
                    // seekbar start/end never move as digits
                    // change (7:02 -> 10:02 -> 1:02:03).
                    val timeLabelWidth =
                        if (engineState.durationMs >= 3_600_000) {
                            54.dp
                        } else {
                            38.dp
                        }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            formatDuration(
                                (positionSeconds * 1000).toLong()
                            ),
                            modifier = Modifier.width(timeLabelWidth),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Start,
                            style = TextStyle(
                                fontFeatureSettings = "tnum"
                            )
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.weight(1f)) {
                            ThinSeekBar(
                                fraction = (positionSeconds / durationSeconds)
                                    .coerceIn(0f, 1f),
                                bufferedFraction = if (
                                    engineState.durationMs > 0
                                ) {
                                    ((engineState.positionMs +
                                        engineState.bufferedAheadMs)
                                        .toFloat() /
                                        engineState.durationMs)
                                        .coerceIn(0f, 1f)
                                } else {
                                    0f
                                },
                                onScrub = { fraction ->
                                    scrubSeconds = kotlin.math.round(
                                        fraction * durationSeconds
                                    )
                                },
                                onScrubFinished = {
                                    if (scrubSeconds >= 0) {
                                        engine.seekTo(
                                            (scrubSeconds * 1000).toLong()
                                        )
                                        scrubSeconds = -1f
                                    }
                                }
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        // Remaining time (-1:16:38) by default;
                        // tap toggles to total duration and back
                        // (MHUSIQ-style), choice is persisted.
                        // Width stays fixed either way, so the
                        // seekbar end never moves.
                        Text(
                            TimeDisplayLogic.rightLabel(
                                showTotalTime,
                                (positionSeconds * 1000).toLong(),
                                engineState.durationMs
                            ),
                            modifier = Modifier
                                .width(timeLabelWidth + 7.dp)
                                .clickable {
                                    repository.setShowTotalTime(
                                        !showTotalTime
                                    )
                                },
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            textAlign = TextAlign.End,
                            style = TextStyle(
                                fontFeatureSettings = "tnum"
                            )
                        )
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            formatDuration(engineState.positionMs),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "--:--",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 11.sp
                        )
                    }
                }

                // Bottom controls (reference layout): left
                // Subtitle/Audio/PiP, centre prev/play/next,
                // right Aspect + Lock + More. Icon-only, clean.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        PlayerIconControl(
                            AppIcon.SUBTITLES, "",
                            tint = if (engineState.tracks.any {
                                    it.kind == TrackKind.SUBTITLE &&
                                        it.selected
                                }
                            ) Accent else Color.White
                        ) { menu = PlayerMenu.SUBTITLE }
                        PlayerIconControl(AppIcon.AUDIO, "") {
                            menu = PlayerMenu.AUDIO
                        }
                        PlayerIconControl(AppIcon.PIP, "") {
                            enterPip(context, engineState.info?.width ?: 0, engineState.info?.height ?: 0)
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        if (previousEntry != null) {
                            TransportIconButton(AppIcon.SKIP_PREVIOUS) {
                                onPlayPrevious(previousEntry)
                            }
                        } else if (!isLive) {
                            TransportButton("-10", true) {
                                engine.seekTo(
                                    (engineState.positionMs - 10_000)
                                        .coerceAtLeast(0)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(Accent)
                                .pressScale {
                                    if (engineState.isPlaying) {
                                        engine.pause()
                                    } else engine.play()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (engineState.isPlaying) {
                                Row(
                                    horizontalArrangement =
                                        Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        Modifier
                                            .size(6.dp, 24.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(Color.White)
                                    )
                                    Box(
                                        Modifier
                                            .size(6.dp, 24.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(Color.White)
                                    )
                                }
                            } else {
                                PlayTriangle(Modifier.size(28.dp))
                            }
                        }
                        if (nextEntry != null) {
                            TransportIconButton(AppIcon.SKIP_NEXT) {
                                onPlayNext(nextEntry)
                            }
                        } else if (!isLive) {
                            TransportButton("+10", true) {
                                engine.seekTo(
                                    engineState.positionMs + 10_000
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (PlaylistLogic.showPlaylist(playlist)) {
                            PlayerIconControl(AppIcon.PLAYLIST, "") {
                                menu = PlayerMenu.PLAYLIST
                            }
                        }
                        PlayerIconControl(
                            AppIcon.ASPECT, "",
                            tint = if (aspectMode != AspectMode.FIT) {
                                Accent
                            } else Color.White
                        ) { repository.setAspectMode(aspectMode.next()) }
                        PlayerIconControl(AppIcon.LOCK, "") {
                            locked = true
                            controlsVisible = false
                            unlockVisible = true
                        }
                        PlayerIconControl(AppIcon.MORE_VERT, "") {
                            menu = PlayerMenu.MORE
                        }
                    }
                }
            }
        }
    }

    when (menu) {
        PlayerMenu.NONE -> Unit
        PlayerMenu.PLAYLIST -> {
            // Series episode playlist (reference layout):
            // right-side panel over the video, current episode
            // highlighted, tap an episode to play it. Tap
            // outside or Back closes; playback keeps running.
            val currentIndex = entry?.let {
                PlaylistLogic.currentIndex(playlist, it.id)
            } ?: -1
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f))
                    .clickable { menu = PlayerMenu.NONE }
            ) {
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 16.dp, top = 24.dp, bottom = 24.dp)
                        .width(340.dp)
                        .heightIn(max = 440.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xF21A2428))
                        .border(
                            1.dp,
                            Color.White.copy(alpha = 0.14f),
                            RoundedCornerShape(18.dp)
                        )
                        .pointerInput(Unit) {
                            detectTapGestures { }
                        }
                        .padding(vertical = 10.dp)
                ) {
                    Text(
                        entry?.title ?: "Episodes",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = 16.dp, vertical = 4.dp
                        )
                    )
                    Text(
                        if (currentIndex >= 0) {
                            "Episode ${currentIndex + 1} / " +
                                "${playlist.size}"
                        } else {
                            "${playlist.size} episodes"
                        },
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(
                            horizontal = 16.dp, vertical = 2.dp
                        )
                    )
                    Spacer(Modifier.height(6.dp))
                    val listState = rememberLazyListState(
                        initialFirstVisibleItemIndex =
                            (currentIndex - 2).coerceAtLeast(0)
                    )
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .padding(horizontal = 8.dp)
                    ) {
                        itemsIndexed(
                            playlist,
                            key = { _, episode -> episode.id }
                        ) { index, episode ->
                            val isCurrent = episode.id == entry?.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (isCurrent) {
                                            Accent.copy(alpha = 0.22f)
                                        } else {
                                            Color.Transparent
                                        }
                                    )
                                    .pressScale {
                                        menu = PlayerMenu.NONE
                                        if (!isCurrent) {
                                            savePosition()
                                            onPlayEpisode(episode)
                                        }
                                    }
                                    .padding(
                                        horizontal = 12.dp,
                                        vertical = 11.dp
                                    ),
                                verticalAlignment =
                                    Alignment.CenterVertically
                            ) {
                                Text(
                                    "${index + 1}",
                                    color = if (isCurrent) {
                                        Accent
                                    } else {
                                        Color.White.copy(
                                            alpha = 0.55f
                                        )
                                    },
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.width(28.dp)
                                )
                                Column(
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        PlaylistLogic
                                            .episodeLabel(episode),
                                        color = if (isCurrent) {
                                            Accent
                                        } else {
                                            Color.White
                                        },
                                        fontSize = 13.5.sp,
                                        fontWeight = if (isCurrent) {
                                            FontWeight.Bold
                                        } else {
                                            FontWeight.Normal
                                        },
                                        maxLines = 1,
                                        overflow =
                                            TextOverflow.Ellipsis
                                    )
                                    Text(
                                        episode.qualitySummary,
                                        color = Color.White.copy(
                                            alpha = 0.55f
                                        ),
                                        fontSize = 11.sp,
                                        maxLines = 1
                                    )
                                }
                                if (isCurrent) {
                                    PlayTriangle(
                                        Modifier.size(14.dp),
                                        color = Accent
                                    )
                                } else if (episode.watched) {
                                    Text(
                                        "✓",
                                        color = Color.White.copy(
                                            alpha = 0.55f
                                        ),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        PlayerMenu.SUBTITLE -> {
            val tracks = engineState.tracks.filter { it.kind == TrackKind.SUBTITLE }
            TrackMenuDialog(
                title = "Subtitle",
                emptyText = "No subtitle track in this file. " +
                    "You can add an external subtitle file below.",
                labels = listOf("Off") + tracks.map { it.label } +
                    listOf("Add external subtitle file..."),
                selectedIndex = when {
                    tracks.none { it.selected } -> 0
                    else -> tracks.indexOfFirst { it.selected } + 1
                },
                onPick = { index ->
                    when {
                        index == 0 -> engine.disableSubtitles()
                        index == tracks.size + 1 -> subtitleLauncher.launch(
                            arrayOf(
                                "application/x-subrip", "text/vtt",
                                "text/plain", "*/*"
                            )
                        )
                        else -> tracks.getOrNull(index - 1)
                            ?.let { engine.selectTrack(it) }
                    }
                    menu = PlayerMenu.NONE
                },
                onDismiss = { menu = PlayerMenu.NONE },
                footer = {
                    SubtitlePositionControl(
                        position = subtitlePosition,
                        onPosition = {
                            repository.setSubtitlePosition(it)
                        }
                    )
                    DelayControl(
                        label = "Subtitle delay",
                        valueMs = subtitleDelayMs,
                        stepMs =
                            SyncSettings.SUBTITLE_DELAY_STEP_MS,
                        onChange = {
                            repository.setSubtitleDelayMs(it)
                        }
                    )
                }
            )
        }
        PlayerMenu.AUDIO -> {
            val tracks = engineState.tracks.filter { it.kind == TrackKind.AUDIO }
            TrackMenuDialog(
                title = "Audio Track",
                emptyText = "Only the default audio is available.",
                labels = tracks.map { it.label },
                selectedIndex = tracks.indexOfFirst { it.selected },
                onPick = { index ->
                    tracks.getOrNull(index)?.let { engine.selectTrack(it) }
                    menu = PlayerMenu.NONE
                },
                onDismiss = { menu = PlayerMenu.NONE },
                footer = {
                    DelayControl(
                        label = "Audio delay",
                        valueMs = audioDelayMs,
                        stepMs = SyncSettings.AUDIO_DELAY_STEP_MS,
                        onChange = {
                            repository.setAudioDelayMs(it)
                        }
                    )
                }
            )
        }
        PlayerMenu.SOURCE -> {
            val sources = orderedSources()
            TrackMenuDialog(
                title = "Quality & Source",
                emptyText = "No other source for this title.",
                labels = sources.map {
                    "${it.quality} · ${it.serverName} · ${formatBytes(it.sizeBytes)}"
                },
                selectedIndex = sources.indexOfFirst { it.id == currentSource?.id },
                onPick = { index ->
                    val picked = sources.getOrNull(index)
                    if (picked != null && picked.id != currentSource?.id) {
                        triedSourceIds = triedSourceIds - picked.id
                        startSource(picked, engineState.positionMs, isFallback = false)
                        lowSpeedTracker.dismissSuggestion()
                    }
                    menu = PlayerMenu.NONE
                },
                onDismiss = { menu = PlayerMenu.NONE }
            )
        }
        PlayerMenu.SPEED -> {
            val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
            TrackMenuDialog(
                title = "Playback Speed",
                emptyText = "",
                labels = speeds.map { "${it}x" },
                selectedIndex = speeds.indexOfFirst { it == engineState.speed },
                onPick = { index ->
                    speeds.getOrNull(index)?.let { engine.setSpeed(it) }
                    menu = PlayerMenu.NONE
                },
                onDismiss = { menu = PlayerMenu.NONE }
            )
        }
        PlayerMenu.MORE -> {
            // 3-dot menu: Quality, Speed, Download,
            // each row showing its current value. Back
            // closes this first (menu != NONE in BackHandler).
            AlertDialog(
                onDismissRequest = { menu = PlayerMenu.NONE },
                title = { Text("More options") },
                text = {
                    Column {
                        if (entry != null) {
                            MoreMenuRow(
                                icon = null,
                                label = "Quality",
                                value = currentSource?.quality
                                    ?: "Local",
                                chevron = true
                            ) { menu = PlayerMenu.SOURCE }
                        }
                        MoreMenuRow(
                            icon = null,
                            label = "Speed",
                            value = "${engineState.speed}x",
                            chevron = true
                        ) { menu = PlayerMenu.SPEED }
                        if (localFile == null && entry != null) {
                            MoreMenuRow(
                                icon = AppIcon.DOWNLOAD,
                                label = "Download",
                                value = currentSource?.let {
                                    formatBytes(it.sizeBytes)
                                } ?: "",
                                chevron = false
                            ) {
                                menu = PlayerMenu.NONE
                                currentSource?.let {
                                    onDownload(entry, it)
                                }
                            }
                        }
                        if (localFile == null && stream != null &&
                            stream.downloadable
                        ) {
                            MoreMenuRow(
                                icon = AppIcon.DOWNLOAD,
                                label = "Download",
                                value = "",
                                chevron = false
                            ) {
                                menu = PlayerMenu.NONE
                                onDownloadStream(stream)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = { menu = PlayerMenu.NONE }
                    ) { Text("Close") }
                }
            )
        }
    }

    val unsupported = engineState.unsupportedReason
    if (unsupported != null && fatalError == null &&
        unsupported != unsupportedDismissed
    ) {
        val audioOnly = unsupported.contains("audio", ignoreCase = true)
        AlertDialog(
            onDismissRequest = {
                if (audioOnly) unsupportedDismissed = unsupported
            },
            title = { Text("Decoder limit") },
            text = { Text(unsupported) },
            confirmButton = {
                Row {
                    val e = entry
                    val untried = if (e != null) {
                        orderedSources().firstOrNull {
                            it.id !in triedSourceIds
                        }
                    } else {
                        null
                    }
                    if (untried != null) {
                        TextButton(onClick = {
                            unsupportedDismissed = unsupported
                            startSource(
                                untried, engineState.positionMs,
                                isFallback = true
                            )
                        }) { Text("Next source") }
                    }
                    if (audioOnly) {
                        TextButton(onClick = {
                            unsupportedDismissed = unsupported
                        }) { Text("Continue") }
                    }
                    TextButton(onClick = onBack) { Text("Back") }
                }
            },
            dismissButton = {
                val e = entry
                val s = stream
                when {
                    localFile == null && e != null &&
                        currentSource != null -> TextButton(onClick = {
                        currentSource?.let { onDownload(e, it) }
                    }) { Text("Download") }
                    localFile == null && s != null && s.downloadable ->
                        TextButton(onClick = { onDownloadStream(s) }) {
                            Text("Download")
                        }
                    else -> Unit
                }
            }
        )
    }

    fatalError?.let { error ->
        AlertDialog(
            onDismissRequest = onBack,
            title = {
                Text(
                    if (stream != null) {
                        "Cannot play this stream"
                    } else {
                        "Cannot play this title"
                    }
                )
            },
            text = { Text(error) },
            confirmButton = {
                TextButton(onClick = onBack) { Text("Back") }
            },
            dismissButton = {
                val e = entry
                val s = stream
                when {
                    localFile == null && e != null &&
                        currentSource != null -> TextButton(onClick = {
                        currentSource?.let { onDownload(e, it) }
                    }) { Text("Download") }
                    localFile == null && s != null && s.downloadable ->
                        TextButton(onClick = { onDownloadStream(s) }) {
                            Text("Download")
                        }
                    else -> Unit
                }
            }
        )
    }
}

/** Centre Volume/Brightness label. Reads its own state so a
 *  swipe updating the % many times a second recomposes only
 *  this small label, never the whole player screen. */
@Composable
private fun GestureLabelOverlay(
    labelState: androidx.compose.runtime.State<String?>
) {
    val label = labelState.value ?: return
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black.copy(alpha = 0.6f))
                .padding(horizontal = 16.dp, vertical = 10.dp)
        )
    }
}

/**
 * Thin MHUSIQ-style seekbar: 4dp track, emerald progress,
 * buffered segment, white round thumb. Scrubbing reports a
 * fraction; the caller rounds to whole seconds.
 */
@Composable
private fun ThinSeekBar(
    fraction: Float,
    bufferedFraction: Float,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .pointerInput(Unit) {
                // One handler for tap + drag: the thumb follows
                // the finger from the first touch (no touch-slop
                // wait, no tap detector competing with the drag
                // detector), and every move is consumed so the
                // full-screen brightness/volume gesture behind
                // can never steal a seek drag.
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown()
                        fun report(x: Float) = onScrub(
                            (x / size.width.coerceAtLeast(1))
                                .coerceIn(0f, 1f)
                        )
                        report(down.position.x)
                        down.consume()
                        drag(down.id) { change ->
                            report(change.position.x)
                            change.consume()
                        }
                        onScrubFinished()
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.32f))
        ) {
            if (bufferedFraction > fraction) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(
                            bufferedFraction.coerceIn(0f, 1f)
                        )
                        .height(4.dp)
                        .background(Color.White.copy(alpha = 0.45f))
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .height(4.dp)
                    .background(Accent)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(13.dp),
            contentAlignment = Alignment.CenterEnd
        ) {
            Box(
                modifier = Modifier
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

@Composable
private fun TransportButton(
    label: String,
    compact: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(if (compact) 42.dp else 52.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.5f))
            .pressScale(onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = Color.White,
            fontSize = if (compact) 12.sp else 14.sp,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

@Composable
private fun TransportIconButton(
    icon: AppIcon,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.5f))
            .pressScale(onClick),
        contentAlignment = Alignment.Center
    ) {
        AppIconView(icon, Color.White, size = 24.dp)
    }
}

/** Enter picture-in-picture, keeping playback running. */
private fun enterPip(context: Context, width: Int, height: Int) {
    if (Build.VERSION.SDK_INT < 26) return
    val activity = context as? Activity ?: return
    val ratio = if (width > 0 && height > 0) {
        val r = width.toFloat() / height.toFloat()
        when {
            r > 2.39f -> Rational(239, 100)
            r < 0.42f -> Rational(42, 100)
            else -> Rational(width, height)
        }
    } else Rational(16, 9)
    runCatching {
        activity.enterPictureInPictureMode(
            PictureInPictureParams.Builder()
                .setAspectRatio(ratio)
                .build()
        )
    }
}

/**
 * Bottom-row player control: vector icon over a small label
 * (Subtitle / Audio / PiP / Aspect / Lock / More), MHUSIQ-style. No text
 * abbreviations, no emoji.
 */
@Composable
private fun PlayerIconControl(
    icon: AppIcon,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .pressScale(onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp)
    ) {
        AppIconView(icon, tint, size = 24.dp)
        if (label.isNotBlank()) Text(
            label,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp)
        )
    }
}

@Composable
private fun MoreMenuRow(
    icon: AppIcon?,
    label: String,
    value: String,
    chevron: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .pressScale(onClick)
            .padding(horizontal = 12.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            AppIconView(icon, Accent, size = 20.dp)
            Spacer(Modifier.width(12.dp))
        }
        Text(
            label,
            color = TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f)
        )
        if (value.isNotBlank()) {
            Text(
                value,
                color = TextMuted,
                fontSize = 13.sp
            )
        }
        if (chevron) {
            Spacer(Modifier.width(6.dp))
            AppIconView(
                AppIcon.CHEVRON_RIGHT, TextMuted, size = 18.dp
            )
        }
    }
}

/**
 * Subtitle up/down: slider plus Down/Up step buttons.
 * Applies live through the repository flow and persists.
 */
@Composable
private fun SubtitlePositionControl(
    position: Float,
    onPosition: (Float) -> Unit
) {
    Spacer(Modifier.height(10.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "Subtitle position",
            color = TextPrimary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        Text(
            "${(position * 100).toInt()}%",
            color = Accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(
            onClick = {
                onPosition(
                    position - SyncSettings.POSITION_STEP
                )
            }
        ) { Text("Down") }
        Slider(
            value = position,
            onValueChange = onPosition,
            valueRange = SyncSettings.POSITION_MIN..
                SyncSettings.POSITION_MAX,
            steps = 18,
            colors = SliderDefaults.colors(
                thumbColor = Accent,
                activeTrackColor = Accent
            ),
            modifier = Modifier.weight(1f)
        )
        TextButton(
            onClick = {
                onPosition(
                    position + SyncSettings.POSITION_STEP
                )
            }
        ) { Text("Up") }
    }
    TextButton(
        onClick = { onPosition(SyncSettings.POSITION_DEFAULT) }
    ) { Text("Reset position") }
}

/**
 * Delay -/+ control (MHUSIQ-style): minus shows/plays
 * earlier, plus later. Applies live and persists.
 */
@Composable
private fun DelayControl(
    label: String,
    valueMs: Int,
    stepMs: Int,
    onChange: (Int) -> Unit
) {
    Spacer(Modifier.height(10.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            color = TextPrimary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        Text(
            when {
                valueMs > 0 -> "+$valueMs ms"
                valueMs < 0 -> "$valueMs ms"
                else -> "0 ms"
            },
            color = Accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        TextButton(onClick = { onChange(valueMs - stepMs) }) {
            Text("- $stepMs ms")
        }
        TextButton(onClick = { onChange(0) }) {
            Text("Reset")
        }
        TextButton(onClick = { onChange(valueMs + stepMs) }) {
            Text("+ $stepMs ms")
        }
    }
}

@Composable
private fun TrackMenuDialog(
    title: String,
    emptyText: String,
    labels: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
    footer: (@Composable () -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (labels.isEmpty()) {
                    Text(emptyText, color = TextMuted, fontSize = 13.sp)
                }
                labels.forEachIndexed { index, label ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (index == selectedIndex) {
                                    Accent.copy(alpha = 0.16f)
                                } else {
                                    Color.Transparent
                                }
                            )
                            .pressScale { onPick(index) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            label,
                            color = TextPrimary,
                            fontSize = 13.5.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (index == selectedIndex) {
                            Text("✓", color = Accent, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                footer?.invoke()
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
