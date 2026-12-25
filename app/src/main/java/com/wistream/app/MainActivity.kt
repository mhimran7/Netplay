package com.wistream.app

import android.Manifest
import android.app.Activity
import android.widget.Toast
import android.app.Application
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.util.Rational
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.wistream.app.data.DownloadDedupe
import com.wistream.app.data.DownloadItem
import com.wistream.app.data.DownloadStatus
import com.wistream.app.data.MediaEntry
import com.wistream.app.data.MediaType
import com.wistream.app.data.NetworkStream
import com.wistream.app.data.ParsedStream
import com.wistream.app.data.PlaylistLogic
import com.wistream.app.data.Repository
import com.wistream.app.data.StreamResume
import com.wistream.app.data.Server
import com.wistream.app.data.Source
import com.wistream.app.download.DownloadService
import com.wistream.app.ui.Bg
import com.wistream.app.ui.DetailScreen
import com.wistream.app.ui.CollectionScreen
import com.wistream.app.ui.ContinueWatchingAllScreen
import com.wistream.app.ui.RecentlyAddedAllScreen
import com.wistream.app.ui.Destination
import com.wistream.app.ui.DoubleBackLogic
import com.wistream.app.ui.NavLogic
import com.wistream.app.ui.NavState
import com.wistream.app.ui.Tab
import com.wistream.app.ui.HomeScreen
import com.wistream.app.ui.ImportScreen
import com.wistream.app.ui.WiStreamTheme
import com.wistream.app.ui.PlayerScreen
import com.wistream.app.ui.PlayerWindowEffects
import com.wistream.app.ui.SeriesScreen
import com.wistream.app.ui.ServerFormScreen
import com.wistream.app.ui.AboutScreen
import com.wistream.app.ui.AccountSettingsScreen
import com.wistream.app.ui.AppearanceSettingsScreen
import com.wistream.app.ui.SearchDownloadsScreen
import com.wistream.app.ui.SearchScreen
import com.wistream.app.ui.ServersScreen
import com.wistream.app.ui.SettingsHubScreen
import com.wistream.app.ui.SettingsPage
import com.wistream.app.ui.VideoSettingsScreen
import com.wistream.app.ui.WatchLaterScreen
import com.wistream.app.ui.LoginScreen
import com.wistream.app.ui.SmoothPage
import com.wistream.app.ui.RestoringScreen
import com.wistream.app.ui.VerifyEmailScreen
import com.wistream.app.data.GateLogic
import com.wistream.app.data.GateState
import com.wistream.app.ui.TextMuted
import com.wistream.app.ui.emeraldAura
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class WiStreamApp : Application() {
    lateinit var repository: Repository
        private set

    override fun onCreate() {
        super.onCreate()
        // Last-crash capture: a force close on play left no
        // trace the user could send. Write the stack to a
        // file the About screen shows, then let the
        // previous handler do its normal job.
        val appVersion = runCatching {
            packageManager
                .getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "unknown"
        // A crash recorded by an older version is stale
        // once a newer build is installed; clear it so
        // About never shows a fixed crash as current.
        runCatching {
            val crashFile =
                java.io.File(filesDir, "last_crash.txt")
            if (crashFile.exists() &&
                !crashFile.readText()
                    .contains("version=" + appVersion)
            ) {
                crashFile.delete()
            }
        }
        val previous =
            Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                java.io.File(filesDir, "last_crash.txt")
                    .writeText(
                        "WiStream crash on " + thread.name +
                            " version=" + appVersion +
                            "\n" + error.stackTraceToString()
                    )
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(
                    android.os.Process.myPid()
                )
            }
        }
        repository = Repository(this)
    }
}

class MainActivity : ComponentActivity() {

    private val repository: Repository
        get() = (application as WiStreamApp).repository

    /** PiP on Home press while a video is playing (setting). */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val repo = repository
        if (Build.VERSION.SDK_INT >= 26 && repo.playbackActive &&
            repo.playerPlaying && repo.pipEnabled.value
        ) {
            val width = repo.playerVideoWidth
            val height = repo.playerVideoHeight
            val ratio = if (width > 0 && height > 0) {
                val r = width.toFloat() / height.toFloat()
                when {
                    r > 2.39f -> Rational(239, 100)
                    r < 0.42f -> Rational(42, 100)
                    else -> Rational(width, height)
                }
            } else {
                Rational(16, 9)
            }
            runCatching {
                enterPictureInPictureMode(
                    PictureInPictureParams.Builder()
                        .setAspectRatio(ratio)
                        .build()
                )
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(
            isInPictureInPictureMode, newConfig
        )
        repository.pipActive.value = isInPictureInPictureMode
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val themeColour by repository.themeColour
                .collectAsState()
            WiStreamTheme(themeColour) {
                Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
                    WiStreamGate(repository)
                }
            }
        }
    }
}

/**
 * Login gate: configured cloud + signed out = login screen
 * first, no bypass. Signed in = auto restore runs with a
 * progress screen, then Home. Cloud not set up yet = the
 * login screen explains and offers Continue offline, so the
 * app is never bricked during one-time setup. A signed-in
 * user is never locked out offline either: no network or a
 * restore over ~10s enters with local data (downloads play)
 * and sync finishes in the background.
 */
@Composable
private fun WiStreamGate(repository: Repository) {
    val cloud = repository.cloud
    val status by cloud.status.collectAsState()
    var offlineContinued by rememberSaveable {
        mutableStateOf(false)
    }
    LaunchedEffect(Unit) { cloud.start() }
    // v0.7.108: the restore screen can never trap a
    // signed-in user. No network = enter immediately with
    // local library/downloads; a restore still running
    // after ~10s (slow link, Firestore queueing) also
    // enters and finishes in the background.
    LaunchedEffect(
        status.initialSyncRunning, status.user?.uid
    ) {
        if (!status.initialSyncRunning) {
            // Sync finished (or never ran): clear a stale
            // offline flag so the next sign-in shows its
            // restore normally. Entering via Continue on
            // the verify screen is unaffected (no sync
            // state change happens there).
            if (status.user?.canEnter == true) {
                offlineContinued = false
            }
            return@LaunchedEffect
        }
        var waitedMs = 0L
        while (waitedMs < 10_000L) {
            if (!cloud.hasNetwork()) break
            delay(500L)
            waitedMs += 500L
        }
        offlineContinued = true
    }
    val gateState = GateLogic.state(
            configured = status.configured,
            signedIn = status.user != null,
            initialSyncRunning = status.initialSyncRunning,
            offlineContinued = offlineContinued,
            emailVerified = status.user?.canEnter ?: true
        )
    SmoothPage(pageKey = gateState) {
    when (gateState) {
        GateState.NOT_CONFIGURED, GateState.LOGIN -> LoginScreen(
            cloud = cloud,
            onContinueOffline = { offlineContinued = true }
        )
        GateState.VERIFY_EMAIL -> VerifyEmailScreen(
            cloud = cloud,
            onContinueOffline = { offlineContinued = true }
        )
        GateState.SYNCING -> RestoringScreen(
            cloud = cloud,
            onContinueOffline = { offlineContinued = true }
        )
        GateState.APP -> WiStreamRoot(repository)
    }
    }
}

@Composable
private fun WiStreamRoot(repository: Repository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library by repository.library.collectAsState()
    val history by repository.history.collectAsState()
    val servers by repository.servers.collectAsState()
    val loaded by repository.loaded.collectAsState()
    val autoScan by repository.autoScan.collectAsState()
    val resumePlayback by repository.resumePlayback.collectAsState()
    val savedStreams by repository.savedStreams.collectAsState()
    val recentStreams by repository.recentStreams.collectAsState()

    // One navigation state for the whole app (ui/Navigation.kt),
    // saved across process recreation. Every screen — Search,
    // Watch later, Collection search, settings subpages,
    // detail, player — is a Destination in this stack, so
    // system back always has somewhere to go.
    var nav by rememberSaveable(
        stateSaver = listSaver(
            save = { NavLogic.encode(it) },
            restore = { NavLogic.decode(it) }
        )
    ) { mutableStateOf(NavState()) }
    val destination = nav.current

    fun navigate(next: Destination) {
        nav = NavLogic.navigate(nav, next)
    }

    fun goBack() {
        // Null means Home root: in-app back buttons never sit
        // there, so this is only a safety net.
        nav = NavLogic.back(nav) ?: NavState()
    }

    // System back goes one level back. At Home root it takes
    // a double back to exit (professional pattern): first
    // back shows a hint toast, a second within 2 seconds
    // exits, after that it re-arms. Dialogs/sheets/menus and
    // the keyboard consume back before this handler sees it.
    // The player installs its own lock/menu-aware handler,
    // so stay out of its way.
    var lastHomeBackAtMs by remember { mutableStateOf(0L) }
    var exitToast by remember { mutableStateOf<Toast?>(null) }
    BackHandler(enabled = !destination.isPlayer) {
        if (nav.canExit) {
            val nowMs = System.currentTimeMillis()
            if (DoubleBackLogic.shouldExit(lastHomeBackAtMs, nowMs)) {
                exitToast?.cancel()
                (context as? Activity)?.finish()
            } else {
                lastHomeBackAtMs = nowMs
                exitToast?.cancel()
                exitToast = Toast.makeText(
                    context,
                    "Press back again to exit",
                    Toast.LENGTH_SHORT
                ).also { it.show() }
            }
        } else {
            lastHomeBackAtMs = 0L
            goBack()
        }
    }

    fun openEntry(entry: MediaEntry) {
        if (entry.type == MediaType.EPISODE && entry.seriesKey != null) {
            navigate(Destination.Series(entry.seriesKey))
        } else {
            navigate(Destination.Detail(entry.id))
        }
    }

    fun play(entry: MediaEntry, source: Source?) {
        // Resume setting off = always from the beginning
        // (Continue Watching still records positions).
        val resume = if (resumePlayback) {
            history[entry.id]?.positionMs ?: 0L
        } else {
            0L
        }
        navigate(
            Destination.Player(
                mediaId = entry.id,
                sourceId = source?.id,
                localPath = null,
                startPositionMs = resume
            )
        )
    }

    fun playStream(stream: NetworkStream) {
        navigate(
            Destination.StreamPlayer(
                streamId = stream.id,
                localPath = null,
                startPositionMs = StreamResume.startPositionMs(
                    stream.positionMs, stream.durationMs,
                    resumePlayback, stream.kind
                )
            )
        )
    }

    fun playNewStream(parsed: ParsedStream, title: String, save: Boolean) {
        scope.launch {
            val stream = repository.recordStream(
                parsed, title, save = save, playedNow = true
            )
            playStream(stream)
        }
    }

    // ---- download start with notification-permission rationale ----
    var pendingDownload by remember {
        mutableStateOf<(() -> Unit)?>(null)
    }
    var showNotificationRationale by remember { mutableStateOf(false) }

    var downloadToast by remember { mutableStateOf<Toast?>(null) }
    // Rapid taps before the downloads list refreshes.
    val pendingDownloadKeys = remember { mutableSetOf<String>() }
    fun showDownloadToast(message: String) {
        downloadToast?.cancel()
        downloadToast = Toast.makeText(
            context, message, Toast.LENGTH_SHORT
        ).also { it.show() }
    }

    fun createAndStartDownload(entry: MediaEntry, source: Source) {
        val existing = DownloadDedupe.existingForSource(
            repository.downloads.value, source.id
        )
        if (DownloadDedupe.blocksNew(existing)) {
            showDownloadToast(
                if (existing?.status == DownloadStatus.COMPLETED) {
                    "Already downloaded"
                } else {
                    "Already in Downloads"
                }
            )
            return
        }
        if (!pendingDownloadKeys.add("source:" + source.id)) {
            showDownloadToast("Already in Downloads")
            return
        }
        // Immediate feedback before any async work.
        showDownloadToast("Added to Downloads")
        scope.launch {
          try {
            val dir = DownloadService.downloadDir(context)
            val safeName = source.fileName.replace(Regex("""[\\/:*?"<>|]"""), "_")
            val target = File(dir, safeName)
            val id = withContext(Dispatchers.IO) {
                repository.db.insertDownload(
                    DownloadItem(
                        id = 0,
                        mediaId = entry.id,
                        sourceId = source.id,
                        title = entry.displayTitle,
                        fileName = source.fileName,
                        localPath = target.absolutePath,
                        totalBytes = source.sizeBytes,
                        downloadedBytes = if (target.exists()) target.length() else 0,
                        status = DownloadStatus.QUEUED
                    )
                )
            }
            repository.refreshDownloads()
            DownloadService.send(context, DownloadService.ACTION_START, id)
          } finally {
            pendingDownloadKeys.remove("source:" + source.id)
          }
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Granted or denied, the download still runs; without the
        // permission Android simply hides its notification.
        pendingDownload?.invoke()
        pendingDownload = null
    }

    fun requestDownload(entry: MediaEntry, source: Source) {
        val needsPermission = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pendingDownload = { createAndStartDownload(entry, source) }
            showNotificationRationale = true
        } else {
            createAndStartDownload(entry, source)
        }
    }

    fun createAndStartStreamDownload(stream: NetworkStream) {
        val existingStream = DownloadDedupe.existingForStream(
            repository.downloads.value, stream.id
        )
        if (DownloadDedupe.blocksNew(existingStream)) {
            showDownloadToast(
                if (existingStream?.status ==
                    DownloadStatus.COMPLETED
                ) {
                    "Already downloaded"
                } else {
                    "Already in Downloads"
                }
            )
            return
        }
        if (!pendingDownloadKeys.add("stream:" + stream.id)) {
            showDownloadToast("Already in Downloads")
            return
        }
        showDownloadToast("Added to Downloads")
        scope.launch {
          try {
            val parsed = stream.parsed()
            if (parsed == null || !parsed.downloadable) return@launch
            val dir = DownloadService.downloadDir(context)
            val safeName = parsed.fileName
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .ifBlank { "stream.mp4" }
            var target = File(dir, safeName)
            val takenPaths = repository.downloads.value
                .map { it.localPath }.toSet()
            var counter = 1
            while (target.exists() &&
                target.absolutePath !in takenPaths
            ) {
                val dot = safeName.lastIndexOf('.')
                val renamed = if (dot > 0) {
                    safeName.substring(0, dot) + " (" + counter + ")" +
                        safeName.substring(dot)
                } else {
                    safeName + " (" + counter + ")"
                }
                target = File(dir, renamed)
                counter++
            }
            val existing = repository.downloads.value.firstOrNull {
                it.localPath == target.absolutePath
            }
            val id = existing?.id ?: withContext(Dispatchers.IO) {
                repository.db.insertDownload(
                    DownloadItem(
                        id = 0,
                        mediaId = 0,
                        sourceId = 0,
                        streamId = stream.id,
                        title = stream.title,
                        fileName = target.name,
                        localPath = target.absolutePath,
                        totalBytes = 0,
                        downloadedBytes = if (target.exists()) {
                            target.length()
                        } else {
                            0
                        },
                        status = DownloadStatus.QUEUED
                    )
                )
            }
            repository.refreshDownloads()
            DownloadService.send(context, DownloadService.ACTION_START, id)
          } finally {
            pendingDownloadKeys.remove("stream:" + stream.id)
          }
        }
    }

    fun requestStreamDownload(stream: NetworkStream) {
        val needsPermission = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pendingDownload = { createAndStartStreamDownload(stream) }
            showNotificationRationale = true
        } else {
            createAndStartStreamDownload(stream)
        }
    }

    fun downloadNewStream(parsed: ParsedStream, title: String) {
        scope.launch {
            val stream = repository.recordStream(
                parsed, title, save = false, playedNow = false
            )
            requestStreamDownload(stream)
        }
    }


    // Auto-scan once per app launch when the setting allows it.
    LaunchedEffect(autoScan) {
        if (autoScan == true) repository.autoScanAll()
    }

    val current = destination
    val homeListState = rememberLazyListState()
    val density = LocalDensity.current
    val imeVisible = with(density) {
        WindowInsets.ime.getBottom(this) > 0
    }
    // Thumbnails yield the network while the player is on screen.
    val playerOnScreen = current is Destination.Player ||
        current is Destination.StreamPlayer
    LaunchedEffect(playerOnScreen) {
        repository.playbackActive = playerOnScreen
    }

    fun playLocal(item: DownloadItem) {
        val entry = library.firstOrNull { it.id == item.mediaId }
        if (item.streamId > 0) {
            val stream = (savedStreams + recentStreams)
                .firstOrNull { it.id == item.streamId }
            if (stream != null) {
                navigate(
                    Destination.StreamPlayer(
                        streamId = stream.id,
                        localPath = item.localPath,
                        startPositionMs =
                            StreamResume.startPositionMs(
                                stream.positionMs,
                                stream.durationMs,
                                resumePlayback,
                                stream.kind
                            )
                    )
                )
            }
        } else if (entry != null) {
            navigate(
                Destination.Player(
                    mediaId = entry.id,
                    sourceId = null,
                    localPath = item.localPath,
                    startPositionMs = if (resumePlayback) {
                        history[entry.id]?.positionMs ?: 0L
                    } else {
                        0L
                    }
                )
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            // One cached aura layer over the opaque background;
            // never in the player video area.
            .then(
                if (playerOnScreen) Modifier
                else Modifier.emeraldAura()
            )
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (playerOnScreen) {
                    Modifier
                } else if (imeVisible) {
                    // IME inset already includes the nav area.
                    Modifier.statusBarsPadding().imePadding()
                } else {
                    Modifier.statusBarsPadding()
                        .navigationBarsPadding()
                }
            )
    ) {
        Box(modifier = Modifier.weight(1f)) {
          // Forward = stack grew, back = stack shrank: the
          // slide direction follows the navigation.
          val previousStackSize = remember {
              androidx.compose.runtime.mutableIntStateOf(nav.stack.size)
          }
          val forward = nav.stack.size >= previousStackSize.intValue
          LaunchedEffect(nav) {
              previousStackSize.intValue = nav.stack.size
          }
          SmoothPage(
              // Player destinations share one stable page key:
              // keying by the destination itself (mediaId in
              // it) recreated the whole page on every episode
              // switch, disposing PlayerWindowEffects, which
              // restored the old orientation and re-requested
              // landscape -- the visible rotate/flip. Episode
              // switches now only replace the keyed
              // PlayerScreen inside; the lock is untouched.
              pageKey = when (current) {
                  is Destination.Player -> "player"
                  is Destination.StreamPlayer -> "stream-player"
                  else -> current
              },
              forward = forward,
              // Video surface must appear instantly (alpha on a
              // SurfaceView can flash black); player controls
              // already fade in inside the player.
              animate = !current.isPlayer
          ) {
            when (current) {
                is Destination.TabScreen -> when (current.tab) {
                    Tab.HOME -> HomeScreen(
                        repository = repository,
                        listState = homeListState,
                        onOpenEntry = { openEntry(it) },
                        onOpenSeries = {
                            navigate(Destination.Series(it))
                        },
                        onResume = { play(it, null) },
                        onGoServers = {
                            navigate(
                                Destination.SettingsSubPage(
                                    SettingsPage.SERVERS
                                )
                            )
                        },
                        onAddServer = {
                            navigate(Destination.ServerForm(null))
                        },
                        onOpenSearch = {
                            navigate(Destination.Search)
                        },
                        onOpenWatchLater = {
                            navigate(Destination.WatchLater)
                        },
                        onOpenCollection = {
                            navigate(
                                Destination.TabScreen(
                                    Tab.COLLECTION
                                )
                            )
                        },
                        onOpenSettings = {
                            navigate(
                                Destination.TabScreen(
                                    Tab.SETTINGS
                                )
                            )
                        },
                        onPlayStream = { playStream(it) },
                        onDownloadStream = {
                            requestStreamDownload(it)
                        },
                        onSeeAllContinue = {
                            navigate(Destination.ContinueWatchingAll)
                        },
                        onSeeAllRecent = {
                            navigate(Destination.RecentlyAddedAll)
                        },
                        onGoHome = {
                            // Logo/name tap: Home root,
                            // pushed pages cleared.
                            nav = NavState()
                        }
                    )
                    Tab.SETTINGS -> SettingsHubScreen(
                        repository = repository,
                        onOpenPage = { page ->
                            navigate(
                                Destination.SettingsSubPage(page)
                            )
                        },
                        onBack = { goBack() }
                    )
                    Tab.COLLECTION -> CollectionScreen(
                        repository = repository,
                        storagePath = DownloadService
                            .downloadDir(context).absolutePath,
                        onPlayLocal = { playLocal(it) },
                        onPause = {
                            DownloadService.send(
                                context,
                                DownloadService.ACTION_PAUSE, it.id
                            )
                        },
                        onResume = {
                            DownloadService.send(
                                context,
                                DownloadService.ACTION_RESUME, it.id
                            )
                        },
                        onCancel = {
                            DownloadService.send(
                                context,
                                DownloadService.ACTION_CANCEL, it.id
                            )
                        },
                        onDelete = { item ->
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    File(item.localPath).delete()
                                    repository.db
                                        .deleteDownload(item.id)
                                }
                                repository.refreshDownloads()
                            }
                        },
                        onOpenSearchDownloads = {
                            navigate(Destination.SearchDownloads)
                        },
                        onPlayStream = { playStream(it) },
                        onPlayNewStream = { parsed, title, save ->
                            playNewStream(parsed, title, save)
                        },
                        onDownloadStream = {
                            requestStreamDownload(it)
                        },
                        onDownloadNewStream = { parsed, title ->
                            downloadNewStream(parsed, title)
                        },
                        onBack = { goBack() }
                    )
                }

                Destination.Search -> SearchScreen(
                    repository = repository,
                    onBack = { goBack() },
                    onOpenEntry = { openEntry(it) },
                    onOpenSeries = {
                        navigate(Destination.Series(it))
                    }
                )

                Destination.WatchLater -> WatchLaterScreen(
                    repository = repository,
                    onBack = { goBack() },
                    onOpenEntry = { openEntry(it) },
                    onOpenSeries = {
                        navigate(Destination.Series(it))
                    },
                    onPlay = { play(it, null) }
                )

                Destination.ContinueWatchingAll ->
                    ContinueWatchingAllScreen(
                        repository = repository,
                        onBack = { goBack() },
                        onResume = { play(it, null) },
                        onPlayStream = { playStream(it) },
                        onDownloadStream = {
                            requestStreamDownload(it)
                        }
                    )

                Destination.RecentlyAddedAll ->
                    RecentlyAddedAllScreen(
                        repository = repository,
                        onBack = { goBack() },
                        onOpenEntry = { openEntry(it) },
                        onOpenSeries = {
                            navigate(Destination.Series(it))
                        }
                    )

                Destination.SearchDownloads ->
                    SearchDownloadsScreen(
                        repository = repository,
                        onBack = { goBack() },
                        onPlayLocal = { playLocal(it) }
                    )

                is Destination.SettingsSubPage -> when (current.page) {
                    SettingsPage.ACCOUNT -> AccountSettingsScreen(
                        repository = repository,
                        onBack = { goBack() }
                    )
                    SettingsPage.APPEARANCE ->
                        AppearanceSettingsScreen(
                            repository = repository,
                            onBack = { goBack() }
                        )
                    SettingsPage.SERVERS -> ServersScreen(
                        repository = repository,
                        onBack = { goBack() },
                        onAddServer = {
                            navigate(Destination.ServerForm(null))
                        },
                        onEditServer = {
                            navigate(Destination.ServerForm(it.id))
                        },
                        onImport = { navigate(Destination.Import) }
                    )
                    SettingsPage.VIDEO -> VideoSettingsScreen(
                        repository = repository,
                        onBack = { goBack() }
                    )
                    SettingsPage.ABOUT -> AboutScreen(
                        onBack = { goBack() }
                    )
                }

                is Destination.Detail -> {
                    val entry = library.firstOrNull { it.id == current.mediaId }
                    if (entry == null && !loaded) {
                        LoadingText()
                    } else if (entry == null) {
                        LaunchedEffect(Unit) { goBack() }
                    } else {
                        DetailScreen(
                            repository = repository,
                            entry = entry,
                            onBack = { goBack() },
                            onPlay = { e, source -> play(e, source) },
                            onDownload = { e, source -> requestDownload(e, source) }
                        )
                    }
                }

                is Destination.Series -> {
                    val episodes = library.filter {
                        it.seriesKey == current.seriesKey
                    }
                    if (episodes.isEmpty() && !loaded) {
                        LoadingText()
                    } else if (episodes.isEmpty()) {
                        LaunchedEffect(Unit) { goBack() }
                    } else {
                        SeriesScreen(
                            repository = repository,
                            title = episodes.first().title,
                            episodes = episodes,
                            onBack = { goBack() },
                            onOpenEpisode = {
                                navigate(Destination.Detail(it.id))
                            },
                            onPlay = { e, source -> play(e, source) },
                            onDownload = { e, source ->
                                requestDownload(e, source)
                            }
                        )
                    }
                }

                is Destination.ServerForm -> {
                    val existing: Server? = current.serverId?.let { id ->
                        servers.firstOrNull { it.id == id }
                    }
                    if (current.serverId != null && existing == null &&
                        !loaded
                    ) {
                        // Never open a blank edit form over a saved
                        // server just because the DB read is pending.
                        LoadingText()
                    } else ServerFormScreen(
                        repository = repository,
                        existing = existing,
                        onBack = { goBack() },
                        onSaved = { goBack() }
                    )
                }

                Destination.Import -> {
                    ImportScreen(
                        repository = repository,
                        onBack = { goBack() }
                    )
                }

                is Destination.Player -> {
                    PlayerWindowEffects()
                    val entry = library.firstOrNull { it.id == current.mediaId }
                    if (entry == null && !loaded) {
                        LoadingText()
                    } else if (entry == null) {
                        LaunchedEffect(Unit) { goBack() }
                    } else {
                        // Series episode playlist: every episode
                        // in season/episode order. Next/previous
                        // (autoplay-next at episode end, skip
                        // buttons) come from the same list, so
                        // playlist order and auto-next agree.
                        // Movies get an empty list = no button.
                        val playlist = PlaylistLogic
                            .orderedEpisodes(library, entry)
                        val nextEntry =
                            PlaylistLogic.next(playlist, entry.id)
                        val previousEntry =
                            PlaylistLogic.previous(playlist, entry.id)
                        val playEpisode: (MediaEntry) -> Unit = { target ->
                            // Replace, not push: Back from the
                            // picked/next episode returns to the
                            // series, not to the previous episode.
                            nav = NavLogic.replace(
                                nav, Destination.Player(
                                mediaId = target.id,
                                sourceId = null,
                                localPath = null,
                                startPositionMs = if (resumePlayback) {
                                    history[target.id]?.positionMs ?: 0L
                                } else {
                                    0L
                                }
                            ))
                        }
                        key(entry.id) {
                            PlayerScreen(
                                repository = repository,
                                entry = entry,
                                nextEntry = nextEntry,
                                previousEntry = previousEntry,
                                playlist = playlist,
                                onPlayEpisode = playEpisode,
                                onPlayPrevious = { previous ->
                                    nav = NavLogic.replace(
                                        nav, Destination.Player(
                                        mediaId = previous.id,
                                        sourceId = null,
                                        localPath = null,
                                        startPositionMs = 0L
                                    ))
                                },
                                onPlayNext = playEpisode,
                                initialSource = current.sourceId?.let { sourceId ->
                                    entry.sources.firstOrNull { it.id == sourceId }
                                },
                                localFile = current.localPath?.let { File(it) },
                                startPositionMs = current.startPositionMs,
                                onBack = { goBack() },
                                onDownload = { e, source -> requestDownload(e, source) }
                            )
                        }
                    }
                }

                is Destination.StreamPlayer -> {
                    PlayerWindowEffects()
                    val stream = (savedStreams + recentStreams)
                        .firstOrNull { it.id == current.streamId }
                    if (stream == null && !loaded) {
                        LoadingText()
                    } else if (stream == null) {
                        LaunchedEffect(Unit) { goBack() }
                    } else {
                        key("stream-" + stream.id) {
                            PlayerScreen(
                                repository = repository,
                                entry = null,
                                stream = stream,
                                localFile = current.localPath?.let { File(it) },
                                startPositionMs = current.startPositionMs,
                                onBack = { goBack() },
                                onDownloadStream = {
                                    requestStreamDownload(it)
                                }
                            )
                        }
                    }
                }
            }
          }
        }

    }

    }

    if (showNotificationRationale) {
        AlertDialog(
            onDismissRequest = { showNotificationRationale = false },
            title = { Text("Download notifications") },
            text = {
                Text(
                    "WiStream shows download progress with Pause and " +
                        "Cancel in a notification. Allow notifications " +
                        "so you can control downloads from there. The " +
                        "download works either way."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showNotificationRationale = false
                    if (Build.VERSION.SDK_INT >= 33) {
                        notificationLauncher.launch(
                            Manifest.permission.POST_NOTIFICATIONS
                        )
                    }
                }) { Text("Allow") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showNotificationRationale = false
                    pendingDownload?.invoke()
                    pendingDownload = null
                }) { Text("Not now") }
            }
        )
    }
}

@Composable
private fun LoadingText() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = androidx.compose.ui.Alignment.Center
    ) {
        Text(
            "Loading your library...",
            color = TextMuted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
