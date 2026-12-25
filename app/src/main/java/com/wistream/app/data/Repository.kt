package com.wistream.app.data

import android.content.Context
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.wistream.app.cloud.CloudManager

enum class ImportCheckState { PENDING, CHECKING, WORKING, NOT_WORKING }

data class ImportCheck(
    val candidate: ImportedServer,
    val state: ImportCheckState = ImportCheckState.PENDING,
    val message: String = "",
    /** Set when working; protocol may differ from a guessed one. */
    val resolved: Server? = null
)

/** Connection-test outcome; [server] is the address to save. */
data class ServerTestResult(
    val message: String,
    val server: Server
)

/**
 * Single source of truth for the UI. Owns the database, the scan
 * queue (at most 2 servers indexing at once, 1 per host, the rest
 * wait) and the observable state flows the Compose screens collect.
 */
class Repository(context: Context) {

    private val appContext = context.applicationContext
    val db = WiStreamDb(appContext)

    /** Login + cloud backup (no-op until cloud is set up). */
    val cloud: CloudManager by lazy { CloudManager(appContext, this) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Explicit FIFO scan queue (max 2 at once, 1 per host: on a
    // slow link 3 parallel crawls — often several folders on the
    // same ISP host — timed each other out and retried, and
    // starved posters/playback; each crawl is already sequential
    // folder-by-folder). The old semaphore only set SCANNING
    // after a permit was acquired, so a server waiting behind
    // running scans kept its old "Not scanned" status with no
    // sign the tap registered. Now the queue state is published
    // synchronously on request: Queued (position N) first,
    // Scanning when its slot comes.
    private val scanQueue =
        ScanQueue(maxConcurrent = 2, maxPerHost = 1)
    private val scanLock = Any()
    private val scanJobs = mutableMapOf<Long, Job>()
    private val scanControls =
        java.util.concurrent.ConcurrentHashMap<Long, ScanControl>()
    private val _pausedScanIds = MutableStateFlow<Set<Long>>(emptySet())
    val pausedScanIds: StateFlow<Set<Long>> = _pausedScanIds.asStateFlow()
    private val _runningScanIds = MutableStateFlow<Set<Long>>(emptySet())
    val runningScanIds: StateFlow<Set<Long>> = _runningScanIds.asStateFlow()

    private fun checkpointFile(id: Long) =
        File(appContext.filesDir, "scan-checkpoint-$id.txt")
    private fun loadCheckpoint(id: Long): ScanCheckpoint? = try {
        val f = checkpointFile(id)
        if (f.exists()) ScanCheckpoint.decode(f.readText()) else null
    } catch (_: Exception) { null }
    private fun saveCheckpoint(id: Long, cp: ScanCheckpoint) {
        try { checkpointFile(id).writeText(cp.encode()) } catch (_: Exception) {}
    }
    private fun clearCheckpoint(id: Long) {
        try { checkpointFile(id).delete() } catch (_: Exception) {}
        _pausedScanIds.value = _pausedScanIds.value - id
    }
    fun pauseScan(id: Long) {
        if (id in _runningScanIds.value) {
            scanControls[id] = ScanControl.PAUSE
            setProgress(id, "Pausing scan...")
        }
    }
    fun resumeScan(id: Long) { scanServer(id) }
    fun cancelScan(id: Long) {
        if (id in _runningScanIds.value) {
            scanControls[id] = ScanControl.CANCEL
            setProgress(id, "Cancelling scan...")
        } else {
            // Queued or paused: drop queue place + checkpoint.
            val next: Long?
            synchronized(scanLock) {
                next = scanQueue.cancel(id); publishQueueLocked()
            }
            clearCheckpoint(id)
            setProgress(id, "Scan cancelled. Library kept as it was.")
            next?.let { launchScan(it) }
        }
    }
    private var discoveryJob: Job? = null

    /**
     * False until the first database read finishes. The flows below
     * start empty, so without this the UI would claim "No server
     * yet / Nothing to search yet" on every launch (and forever if
     * a read failed) even when the saved library exists.
     */
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val _servers = MutableStateFlow<List<Server>>(emptyList())
    val servers: StateFlow<List<Server>> = _servers.asStateFlow()

    private val _library = MutableStateFlow<List<MediaEntry>>(emptyList())
    val library: StateFlow<List<MediaEntry>> = _library.asStateFlow()

    private val _history = MutableStateFlow<Map<Long, HistoryEntry>>(emptyMap())
    val history: StateFlow<Map<Long, HistoryEntry>> = _history.asStateFlow()

    private val _downloads = MutableStateFlow<List<DownloadItem>>(emptyList())
    val downloads: StateFlow<List<DownloadItem>> = _downloads.asStateFlow()

    private val _savedStreams =
        MutableStateFlow<List<NetworkStream>>(emptyList())
    val savedStreams: StateFlow<List<NetworkStream>> =
        _savedStreams.asStateFlow()
    private val _recentStreams =
        MutableStateFlow<List<NetworkStream>>(emptyList())
    val recentStreams: StateFlow<List<NetworkStream>> =
        _recentStreams.asStateFlow()

    /** serverId -> human-readable scan progress. */
    private val _scanProgress = MutableStateFlow<Map<Long, String>>(emptyMap())
    val scanProgress: StateFlow<Map<Long, String>> = _scanProgress.asStateFlow()

    /** Server ids waiting for a scan slot, in run order. */
    private val _scanQueueIds = MutableStateFlow<List<Long>>(emptyList())
    val scanQueueIds: StateFlow<List<Long>> = _scanQueueIds.asStateFlow()

    private val _discoveryProgress = MutableStateFlow<String?>(null)
    val discoveryProgress: StateFlow<String?> = _discoveryProgress.asStateFlow()

    // Null until the saved setting has loaded, so a disabled
    // auto-scan is never run once by mistake at launch.
    private val _autoScan = MutableStateFlow<Boolean?>(null)
    val autoScan: StateFlow<Boolean?> = _autoScan.asStateFlow()

    // Null until loaded; thumbnails default on.
    private val _thumbnailsEnabled = MutableStateFlow<Boolean?>(null)
    val thumbnailsEnabled: StateFlow<Boolean?> =
        _thumbnailsEnabled.asStateFlow()


    // Playback settings, persisted.
    private val _autoplayNext = MutableStateFlow(true)
    val autoplayNext: StateFlow<Boolean> = _autoplayNext.asStateFlow()
    private val _resumePlayback = MutableStateFlow(true)
    val resumePlayback: StateFlow<Boolean> = _resumePlayback.asStateFlow()
    private val _qualityMode = MutableStateFlow(QualityMode.AUTO)
    val qualityMode: StateFlow<QualityMode> = _qualityMode.asStateFlow()
    private val _defaultSpeed = MutableStateFlow(1f)
    val defaultSpeed: StateFlow<Float> = _defaultSpeed.asStateFlow()
    private val _subtitleSize = MutableStateFlow(SubtitleSize.MEDIUM)
    val subtitleSize: StateFlow<SubtitleSize> = _subtitleSize.asStateFlow()
    private val _subtitlePosition =
        MutableStateFlow(SyncSettings.POSITION_DEFAULT)
    val subtitlePosition: StateFlow<Float> =
        _subtitlePosition.asStateFlow()
    private val _subtitleDelayMs = MutableStateFlow(0)
    val subtitleDelayMs: StateFlow<Int> =
        _subtitleDelayMs.asStateFlow()
    private val _audioDelayMs = MutableStateFlow(0)
    val audioDelayMs: StateFlow<Int> = _audioDelayMs.asStateFlow()
    // Right player time: false = remaining (-1:16:38),
    // true = total duration. Tapping it toggles (MHUSIQ-style).
    private val _showTotalTime = MutableStateFlow(false)
    val showTotalTime: StateFlow<Boolean> =
        _showTotalTime.asStateFlow()

    // Lightweight hardware-player settings (More > Settings).
    private val _pipEnabled = MutableStateFlow(true)
    val pipEnabled: StateFlow<Boolean> = _pipEnabled.asStateFlow()
    private val _gesturesEnabled = MutableStateFlow(true)
    val gesturesEnabled: StateFlow<Boolean> =
        _gesturesEnabled.asStateFlow()
    private val _themeColour =
        MutableStateFlow(ThemeColour.DEFAULT)
    val themeColour: StateFlow<ThemeColour> =
        _themeColour.asStateFlow()
    private val _aspectMode = MutableStateFlow(AspectMode.FIT)
    val aspectMode: StateFlow<AspectMode> = _aspectMode.asStateFlow()

    /** Live per-download speed/status from the service. */
    private val _recentSearches =
        MutableStateFlow<List<String>>(emptyList())
    val recentSearches: StateFlow<List<String>> =
        _recentSearches.asStateFlow()

    private val _downloadLive =
        MutableStateFlow<Map<Long, DownloadLiveState>>(emptyMap())
    val downloadLive: StateFlow<Map<Long, DownloadLiveState>> =
        _downloadLive.asStateFlow()

    fun updateDownloadLive(state: DownloadLiveState) {
        _downloadLive.value = _downloadLive.value + (state.downloadId to state)
    }

    fun clearDownloadLive(downloadId: Long) {
        _downloadLive.value = _downloadLive.value - downloadId
    }

    /** Set by the UI while the player is on screen. */
    @Volatile
    var playbackActive: Boolean = false

    /** Live player state for picture-in-picture: the activity
     *  reads these when the user presses Home. */
    @Volatile
    var playerPlaying: Boolean = false

    @Volatile
    var playerVideoWidth: Int = 0

    @Volatile
    var playerVideoHeight: Int = 0

    /** True while the activity is in picture-in-picture mode;
     *  the player hides its controls then. */
    val pipActive = MutableStateFlow(false)

    /** Shared per-server breaker: poster fetches are gated,
     *  scans only record outcomes, play/download ignore it. */
    val serverBreaker = ServerCircuitBreaker()

    val thumbnailLoader = ThumbnailLoader(
        context = appContext,
        // Playback: on-screen covers wait (bounded) rather than
        // compete with the stream. Scan/download: covers still
        // load (they run for minutes), but one at a time and
        // with no preload warming, so a slow link is shared
        // instead of saturated.
        isBusy = { playbackActive },
        isEnabled = { _thumbnailsEnabled.value != false },
        isBackgroundBusy = {
            _runningScanIds.value.isNotEmpty() ||
                _downloadLive.value.isNotEmpty() ||
                _downloads.value.any {
                    it.status == DownloadStatus.DOWNLOADING
                }
        },
        breaker = serverBreaker
    )

    init {
        scope.launch {
            // First-entry safety: this runs while the login gate
            // is on screen. An uncaught exception in a launched
            // coroutine kills the whole process (force close on
            // tapping Continue offline), so a failed first read
            // must degrade to empty state, never crash. The
            // next refresh/scan re-reads everything.
            try {
                loadSettings()
                resumeLegacyWifiPausedDownloads()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Defaults already in the flows stay in effect.
            }
            refreshAll()
        }
    }

    /** Re-read settings + all data (after a cloud restore). */
    suspend fun reloadSettingsAndData() {
        loadSettings()
        _servers.value = db.allServers()
        _library.value = db.library()
        _history.value = db.history()
        _downloads.value = db.allDownloads()
        _savedStreams.value = db.streams(saved = true)
        _recentStreams.value = db.streams(saved = false)
        _loaded.value = true
    }

    private fun loadSettings() {
            _autoScan.value = db.getSetting(KEY_AUTO_SCAN, "0") == "1"
            _thumbnailsEnabled.value =
                db.getSetting(KEY_THUMBNAILS, "1") == "1"
            _autoplayNext.value = db.getSetting(KEY_AUTOPLAY_NEXT, "1") == "1"
            _resumePlayback.value = db.getSetting(KEY_RESUME, "1") == "1"
            _qualityMode.value = runCatching {
                QualityMode.valueOf(db.getSetting(KEY_QUALITY_MODE, "AUTO"))
            }.getOrDefault(QualityMode.AUTO)
            _defaultSpeed.value =
                db.getSetting(KEY_DEFAULT_SPEED, "1").toFloatOrNull()
                    ?.takeIf { it in SPEEDS } ?: 1f
            _subtitleSize.value = runCatching {
                SubtitleSize.valueOf(
                    db.getSetting(KEY_SUBTITLE_SIZE, "MEDIUM")
                )
            }.getOrDefault(SubtitleSize.MEDIUM)
            _subtitlePosition.value = SyncSettings.clampPosition(
                db.getSetting(KEY_SUBTITLE_POSITION, "")
                    .toFloatOrNull() ?: SyncSettings.POSITION_DEFAULT
            )
            _subtitleDelayMs.value =
                SyncSettings.clampSubtitleDelayMs(
                    db.getSetting(KEY_SUBTITLE_DELAY, "0")
                        .toIntOrNull() ?: 0
                )
            _audioDelayMs.value = SyncSettings.clampAudioDelayMs(
                db.getSetting(KEY_AUDIO_DELAY, "0").toIntOrNull() ?: 0
            )
            _showTotalTime.value =
                db.getSetting(KEY_SHOW_TOTAL_TIME, "0") == "1"
            _pipEnabled.value = db.getSetting(KEY_PIP, "1") == "1"
            _gesturesEnabled.value = db.getSetting(KEY_GESTURES, "1") == "1"
            _aspectMode.value = runCatching {
                AspectMode.valueOf(db.getSetting(KEY_ASPECT, "FIT"))
            }.getOrDefault(AspectMode.FIT)
            _themeColour.value = runCatching {
                ThemeColour.valueOf(
                    db.getSetting(KEY_THEME_COLOUR, ThemeColour.DEFAULT.name)
                )
            }.getOrDefault(ThemeColour.DEFAULT)
            _recentSearches.value = RecentSearches.decode(
                db.getSetting(KEY_RECENT_SEARCHES, "")
            )
    }

    fun refreshAll() {
        scope.launch {
            val startedAt = System.currentTimeMillis()
            try {
                _servers.value = db.allServers()
                _library.value = db.library()
                _history.value = db.history()
                _downloads.value = db.allDownloads()
                _savedStreams.value = db.streams(saved = true)
                _recentStreams.value = db.streams(saved = false)
                val paused = _servers.value.map { it.id }
                    .filter { loadCheckpoint(it) != null }.toSet()
                _pausedScanIds.value = paused
                paused.forEach {
                    if (_scanProgress.value[it] == null) setProgress(
                        it, "Scan paused. Resume continues " +
                            "from the remaining folders."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A failed read (e.g. first-launch database
                // creation racing the gate) must not force-close
                // the app; whatever was read stays visible.
            } finally {
                PerfLog.libraryLoaded(
                    System.currentTimeMillis() - startedAt,
                    _library.value.size
                )
                // Even if a read fails, stop claiming "loading";
                // whatever was read stays visible and nothing is
                // wiped. The v2->v3 migration only adds columns,
                // so an upgrade cannot empty these tables.
                _loaded.value = true
            }
        }
    }

    fun refreshDownloads() {
        scope.launch { _downloads.value = db.allDownloads() }
    }

    fun setThemeColour(colour: ThemeColour) {
        _themeColour.value = colour
        scope.launch { db.putSetting(KEY_THEME_COLOUR, colour.name) }
    }

    fun setAutoScan(enabled: Boolean) {
        _autoScan.value = enabled
        scope.launch { db.putSetting(KEY_AUTO_SCAN, if (enabled) "1" else "0") }
    }

    fun setThumbnailsEnabled(enabled: Boolean) {
        _thumbnailsEnabled.value = enabled
        scope.launch {
            db.putSetting(KEY_THUMBNAILS, if (enabled) "1" else "0")
        }
    }

    fun setAutoplayNext(enabled: Boolean) {
        _autoplayNext.value = enabled
        scope.launch {
            db.putSetting(KEY_AUTOPLAY_NEXT, if (enabled) "1" else "0")
        }
    }

    fun setResumePlayback(enabled: Boolean) {
        _resumePlayback.value = enabled
        scope.launch {
            db.putSetting(KEY_RESUME, if (enabled) "1" else "0")
        }
    }

    fun setQualityMode(mode: QualityMode) {
        _qualityMode.value = mode
        scope.launch { db.putSetting(KEY_QUALITY_MODE, mode.name) }
    }

    fun setDefaultSpeed(speed: Float) {
        if (speed !in SPEEDS) return
        _defaultSpeed.value = speed
        scope.launch { db.putSetting(KEY_DEFAULT_SPEED, speed.toString()) }
    }

    fun setSubtitleSize(size: SubtitleSize) {
        _subtitleSize.value = size
        scope.launch { db.putSetting(KEY_SUBTITLE_SIZE, size.name) }
    }

    fun setSubtitlePosition(position: Float) {
        val clamped = SyncSettings.clampPosition(position)
        _subtitlePosition.value = clamped
        scope.launch {
            db.putSetting(KEY_SUBTITLE_POSITION, clamped.toString())
        }
    }

    fun setSubtitleDelayMs(delayMs: Int) {
        val clamped = SyncSettings.clampSubtitleDelayMs(delayMs)
        _subtitleDelayMs.value = clamped
        scope.launch {
            db.putSetting(KEY_SUBTITLE_DELAY, clamped.toString())
        }
    }

    fun setShowTotalTime(showTotal: Boolean) {
        _showTotalTime.value = showTotal
        scope.launch {
            db.putSetting(
                KEY_SHOW_TOTAL_TIME, if (showTotal) "1" else "0"
            )
        }
    }

    fun setAudioDelayMs(delayMs: Int) {
        val clamped = SyncSettings.clampAudioDelayMs(delayMs)
        _audioDelayMs.value = clamped
        scope.launch {
            db.putSetting(KEY_AUDIO_DELAY, clamped.toString())
        }
    }


    /**
     * Toggle favorite for a whole title (series = all
     * episodes). Optimistic (v0.7.110): the in-memory
     * library flips instantly so the tap feels immediate
     * instead of waiting on a DB write + full library
     * reload; the write follows, and only a failed write
     * reloads from the database (the truth).
     */
    fun setFavorite(entry: MediaEntry, favorite: Boolean) {
        _library.value = OptimisticToggles.applyFavorite(
            _library.value, entry.id, entry.seriesKey, favorite
        )
        scope.launch {
            try {
                db.setFavorite(entry.id, entry.seriesKey, favorite)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _library.value = db.library()
            }
        }
    }

    fun setWatched(entry: MediaEntry, watched: Boolean) {
        _library.value = OptimisticToggles.applyWatched(
            _library.value, entry.id, watched
        )
        scope.launch {
            try {
                db.setWatched(entry.id, watched)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _library.value = db.library()
            }
        }
    }

    fun setSeriesWatched(seriesKey: String, watched: Boolean) {
        _library.value = OptimisticToggles.applySeriesWatched(
            _library.value, seriesKey, watched
        )
        scope.launch {
            try {
                db.setSeriesWatched(seriesKey, watched)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _library.value = db.library()
            }
        }
    }

    /** Wi-Fi-only was removed; downloads it paused resume on any network. */
    private fun resumeLegacyWifiPausedDownloads() {
        db.allDownloads().filter {
            it.status == DownloadStatus.PAUSED &&
                it.note == LEGACY_WAITING_FOR_WIFI_NOTE
        }.forEach { item ->
            com.wistream.app.download.DownloadService.send(
                appContext,
                com.wistream.app.download.DownloadService.ACTION_RESUME,
                item.id
            )
        }
    }

    suspend fun thumbnailCacheSize(): Long =
        withContext(Dispatchers.IO) { thumbnailLoader.cacheSizeBytes() }

    suspend fun clearThumbnailCache() {
        withContext(Dispatchers.IO) { thumbnailLoader.clearCache() }
    }

    // ---- servers ----------------------------------------------------

    suspend fun testServer(server: Server): Result<ServerTestResult> =
        withContext(Dispatchers.IO) {
            runCatching { testOne(server) }
        }

    /**
     * Test one server. For HTTP, a redirect target (https upgrade
     * or a real folder) is adopted into the returned server, so
     * the form/import saves the address that actually answered.
     */
    private fun testOne(server: Server): ServerTestResult =
        when (server.protocol) {
            ServerProtocol.FTP -> ServerTestResult(
                message = Ftp.testConnection(server),
                server = server.copy(
                    basePath = ServerPaths.normalizeBasePath(server.basePath)
                )
            )
            ServerProtocol.HTTP, ServerProtocol.HTTPS -> {
                val result = HttpFiles.testConnection(server)
                ServerTestResult(result.message, result.server)
            }
        }

    /**
     * Reachability-check imported candidates with bounded
     * concurrency, reporting progress through [onUpdate]. A guessed
     * protocol that fails is retried as the other protocol, so a
     * bare address works whether it is FTP or HTTP.
     */
    suspend fun checkImported(
        candidates: List<ImportedServer>,
        onUpdate: (List<ImportCheck>) -> Unit
    ): List<ImportCheck> = coroutineScope {
        val checks = candidates.map { ImportCheck(it) }.toMutableList()
        val lock = Any()
        fun publish() {
            synchronized(lock) { onUpdate(checks.toList()) }
        }
        publish()
        // 4 at once, not 8: each check can try two protocols
        // with redirects, and 8 simultaneous connects saturate
        // a weak link/router so working servers time out.
        val semaphore = Semaphore(4)
        candidates.mapIndexed { index, candidate ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    synchronized(lock) {
                        checks[index] = checks[index].copy(
                            state = ImportCheckState.CHECKING
                        )
                    }
                    publish()
                    val result = checkOne(candidate)
                    synchronized(lock) { checks[index] = result }
                    publish()
                }
            }
        }.awaitAll()
        checks.toList()
    }

    private fun checkOne(candidate: ImportedServer): ImportCheck {
        val attempts = mutableListOf(candidate.protocol)
        if (candidate.protocolGuessed) {
            when (candidate.protocol) {
                ServerProtocol.HTTP -> attempts.add(ServerProtocol.FTP)
                ServerProtocol.FTP -> attempts.add(ServerProtocol.HTTP)
                ServerProtocol.HTTPS -> Unit
            }
        }
        var lastError = "Could not connect."
        for (protocol in attempts) {
            val server = candidate.toServer(protocol)
            try {
                val result = testOne(server)
                return ImportCheck(
                    candidate = candidate,
                    state = ImportCheckState.WORKING,
                    message = result.message,
                    // Adopted redirect target is what gets saved.
                    resolved = result.server
                )
            } catch (e: Exception) {
                lastError = e.message ?: "Could not connect."
            }
        }
        return ImportCheck(
            candidate = candidate,
            state = ImportCheckState.NOT_WORKING,
            message = lastError
        )
    }

    /**
     * Save the working imported servers (skipping duplicates) and
     * start scanning them. Returns (added, skippedDuplicates).
     */
    suspend fun addImportedWorking(checks: List<ImportCheck>): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            val existingKeys = db.allServers().map { it.addressKey }.toMutableSet()
            var added = 0
            var skipped = 0
            val newIds = mutableListOf<Long>()
            for (check in checks) {
                val server = check.resolved ?: continue
                if (!existingKeys.add(server.addressKey)) {
                    skipped++
                    continue
                }
                newIds.add(db.upsertServer(server))
                added++
            }
            _servers.value = db.allServers()
            newIds.forEach { scanServer(it) }
            added to skipped
        }

    fun saveServer(server: Server, scanAfterSave: Boolean = true) {
        scope.launch {
            val id = db.upsertServer(server)
            _servers.value = db.allServers()
            if (scanAfterSave) scanServer(id)
        }
    }

    fun deleteServer(id: Long) {
        // Cancel whether it is scanning now or still waiting in
        // the queue; freeing a running slot starts the next server.
        val nextToStart: Long?
        val runningJob: Job?
        synchronized(scanLock) {
            nextToStart = scanQueue.cancel(id)
            runningJob = scanJobs.remove(id)
            publishQueueLocked()
        }
        runningJob?.cancel()
        clearCheckpoint(id)
        _scanProgress.value = _scanProgress.value - id
        nextToStart?.let { launchScan(it) }
        scope.launch {
            db.deleteServer(id)
            refreshAll()
        }
    }

    fun recordOutcome(serverId: Long, success: Boolean) {
        scope.launch {
            db.recordServerOutcome(serverId, success)
            _servers.value = db.allServers()
            _library.value = db.library()
        }
    }

    // ---- scanning -----------------------------------------------------

    /** Launch behaviour: rescan saved servers, discover LAN FTP. */
    fun autoScanAll() {
        // v0.7.108: no network at all (airplane mode) =
        // nothing to scan; skip instead of every server
        // timing out behind the offline Home. A connected
        // Wi-Fi still scans LAN/ISP servers as before.
        if (!cloud.hasNetwork()) return
        scope.launch {
            val saved = db.allServers()
            _servers.value = saved
            saved.filter { loadCheckpoint(it.id) == null }
                .forEach { scanServer(it.id) }
        }
        discoverLan()
    }

    fun discoverLan() {
        if (discoveryJob?.isActive == true) return
        discoveryJob = scope.launch {
            _discoveryProgress.value = "Looking for FTP servers on this Wi-Fi..."
            try {
                val found = Discovery.scanLan(appContext) { checked, total ->
                    _discoveryProgress.value =
                        "Checking Wi-Fi addresses $checked of $total..."
                }
                var added = 0
                val newIds = mutableListOf<Long>()
                for (candidate in found) {
                    if (db.serverByHostPort(candidate.host, candidate.port) == null) {
                        newIds.add(db.upsertServer(candidate))
                        added++
                    }
                }
                // Refresh before scanning so scanServer knows
                // each host for the per-host scan cap.
                _servers.value = db.allServers()
                newIds.forEach { scanServer(it) }
                _discoveryProgress.value = when {
                    found.isEmpty() ->
                        "No anonymous FTP server found on this Wi-Fi."
                    added > 0 -> "Found $added new FTP server(s)."
                    else -> "FTP servers on this Wi-Fi are already added."
                }
            } catch (e: Exception) {
                _discoveryProgress.value =
                    "Wi-Fi scan failed: ${e.message ?: "unknown error"}"
            }
        }
    }

    /**
     * Ask to scan one server. Feedback is immediate and truthful:
     * a free slot starts scanning, otherwise the server shows as
     * Queued with its place in line until its turn. Asking again
     * while queued/scanning never creates a duplicate job.
     */
    fun scanServer(serverId: Long) {
        val result: ScanRequestResult
        val position: Int
        // Host key for the per-host cap; unknown server (not in
        // the flow yet) gets an empty key and is only capped by
        // the global limit.
        val hostKey = _servers.value
            .firstOrNull { it.id == serverId }
            ?.host?.lowercase() ?: ""
        synchronized(scanLock) {
            result = scanQueue.request(serverId, hostKey)
            position = scanQueue.queuePosition(serverId)
            publishQueueLocked()
        }
        when (result) {
            ScanRequestResult.STARTED -> launchScan(serverId)
            ScanRequestResult.QUEUED -> setProgress(
                serverId,
                "Queued for scanning (place $position in line). " +
                    "It starts by itself when a running scan ends."
            )
            ScanRequestResult.ALREADY_ACTIVE -> Unit
        }
    }

    /** Caller holds [scanLock]. Refresh queued progress texts. */
    private fun publishQueueLocked() {
        _scanQueueIds.value = scanQueue.queuedIds
        // Places shift as scans finish; keep each waiting server's
        // progress text honest without waiting for its turn.
        scanQueue.queuedIds.forEachIndexed { index, id ->
            setProgress(
                id,
                "Queued for scanning (place ${index + 1} in line). " +
                    "It starts by itself when a running scan ends."
            )
        }
    }

    private fun launchScan(serverId: Long) {
        scanControls[serverId] = ScanControl.CONTINUE
        _runningScanIds.value = _runningScanIds.value + serverId
        _pausedScanIds.value = _pausedScanIds.value - serverId
        val job = scope.launch {
            try {
                runScan(serverId)
            } finally {
                // Always release the slot and forget the job, even
                // on error/cancel, so Rescan works again afterwards
                // and the next queued server starts.
                val nextToStart: Long?
                synchronized(scanLock) {
                    scanJobs.remove(serverId)
                    nextToStart = scanQueue.finish(serverId)
                    publishQueueLocked()
                }
                _runningScanIds.value = _runningScanIds.value - serverId
                scanControls.remove(serverId)
                nextToStart?.let { launchScan(it) }
                // Library changed: debounced cloud auto-backup
                // (no-op when signed out / cloud not set up).
                cloud.scheduleAutoBackup()
            }
        }
        synchronized(scanLock) {
            // A scan that failed instantly may already be done;
            // never leave a stale completed job in the map.
            if (job.isActive) scanJobs[serverId] = job
        }
        job.invokeOnCompletion {
            synchronized(scanLock) {
                if (scanJobs[serverId] === job) {
                    scanJobs.remove(serverId)
                }
            }
        }
    }

    private suspend fun runScan(serverId: Long) {
        val scanStartedAt = System.currentTimeMillis()
        val server = db.serverById(serverId) ?: return
        db.updateServerState(serverId, ServerStatus.SCANNING)
        _servers.value = db.allServers()
        setProgress(serverId, "Connecting to ${server.displayAddress}...")
        try {
            // Incremental rescan: preload what this server
            // already indexed, so unchanged files verify by
            // path+size with no parsing or DB writes. Only
            // new/size-changed files reach onBatch.
            val known = db.knownFiles(serverId)
            var lastLibraryRefresh = 0L
            val onBatch: (List<CrawledFile>) -> Unit = { batch ->
                db.upsertCrawled(serverId, batch)
                // Reloading the whole library after every
                // batch is expensive on big libraries;
                // refresh at most every ~2s (and always at
                // the end, in finally). Progress text from
                // the crawler still updates every folder.
                val now = System.currentTimeMillis()
                if (now - lastLibraryRefresh >= 2_000) {
                    lastLibraryRefresh = now
                    _library.value = db.library()
                }
            }
            val resumeCheckpoint = loadCheckpoint(serverId)
            if (resumeCheckpoint != null) setProgress(
                serverId, "Resuming scan from remaining folders..."
            )
            var scanPaused = false
            var scanCancelled = false
            var redirectNote: String? = null
            var incompleteReason: String? = null
            var verified = 0
            var added = 0
            var seenVideos: Set<String> = emptySet()
            var seenSubtitles: Set<String> = emptySet()
            var seenPosters: Set<String> = emptySet()
            val count = when (server.protocol) {
                ServerProtocol.FTP -> {
                    val result = Ftp.crawl(
                        server = server,
                        onProgress = { text ->
                            setProgress(serverId, text)
                        },
                        onBatch = onBatch,
                        known = known,
                        resume = resumeCheckpoint,
                        control = { scanControls[serverId] ?: ScanControl.CONTINUE },
                        onCheckpoint = { saveCheckpoint(serverId, it) }
                    )
                    scanPaused = result.paused
                    scanCancelled = result.cancelled
                    incompleteReason = result.incompleteReason
                    verified = result.verifiedCount
                    added = result.newCount
                    seenVideos = result.seenVideoPaths
                    seenSubtitles = result.seenSubtitlePaths
                    seenPosters = result.seenPosterPaths
                    result.videoCount
                }
                ServerProtocol.HTTP, ServerProtocol.HTTPS -> {
                    val result = HttpFiles.crawl(
                        server = server,
                        onProgress = { text ->
                            setProgress(serverId, text)
                        },
                        onBatch = onBatch,
                        known = known,
                        resume = resumeCheckpoint,
                        control = { scanControls[serverId] ?: ScanControl.CONTINUE },
                        onCheckpoint = { saveCheckpoint(serverId, it) }
                    )
                    scanPaused = result.paused
                    scanCancelled = result.cancelled
                    redirectNote = result.redirectNote
                    incompleteReason = result.incompleteReason
                    verified = result.verifiedCount
                    added = result.newCount
                    seenVideos = result.seenVideoPaths
                    seenSubtitles = result.seenSubtitlePaths
                    seenPosters = result.seenPosterPaths
                    // Persist the adopted redirect target so
                    // playback/download use the final
                    // protocol, host and folder.
                    if (result.server != server) {
                        db.upsertServer(result.server)
                    }
                    result.videoCount
                }
            }
            // Only a complete scan may drop vanished files:
            // a capped/partial scan must never delete the
            // part of the index it did not reach.
            if (scanPaused) {
                _pausedScanIds.value = _pausedScanIds.value + serverId
            } else {
                clearCheckpoint(serverId)
            }
            var removed = 0
            if (incompleteReason == null && !scanPaused && !scanCancelled) {
                removed = db.removeStaleSources(
                    serverId, seenVideos, seenSubtitles,
                    seenPosters
                )
            }
            // Folder-first verification over the whole library
            // (v0.6.1): folders split across batches, verified
            // files and cross-server copies group by the server
            // folder tree, exactly as the migration does.
            db.reclassifyAll()
            val (movies, series) = db.serverCounts(serverId)
            db.updateServerState(
                id = serverId,
                status = ServerStatus.CONNECTED,
                lastError = incompleteReason ?: "",
                lastScanAt = System.currentTimeMillis(),
                movieCount = movies,
                seriesCount = series
            )
            setProgress(
                serverId,
                if (scanPaused) {
                    "Scan paused. Resume continues from the " +
                        "remaining folders. Verified $verified · " +
                        "$added new so far."
                } else if (scanCancelled) {
                    "Scan cancelled. Library kept as it was."
                } else if (incompleteReason != null) {
                    "$incompleteReason Verified $verified · " +
                        "$added new. Indexed so far: " +
                        "$movies movies, $series series."
                } else {
                    "Scan complete: Verified $verified · " +
                        "$added new · $removed removed " +
                        "($count videos: $movies movies, " +
                        "$series series)." +
                        (redirectNote?.let { " $it" } ?: "")
                }
            )
            // Scan outcome feeds the breaker (never gated by
            // it): success closes it, an incomplete scan
            // counts unless it was an auth problem.
            if (incompleteReason == null && !scanCancelled) {
                serverBreaker.onSuccess(serverId.toString())
            } else if (incompleteReason != null) {
                serverBreaker.onFailure(
                    serverId.toString(),
                    System.currentTimeMillis(),
                    countable = !ServerCircuitBreaker
                        .isAuthFailure(incompleteReason)
                )
            }
            PerfLog.scanFinished(
                System.currentTimeMillis() - scanStartedAt, count
            )
        } catch (e: CancellationException) {
            // Removed/cancelled mid-scan: not an error, and
            // the queue slot is released by launchScan.
            throw e
        } catch (e: Exception) {
            serverBreaker.onFailure(
                serverId.toString(),
                System.currentTimeMillis(),
                countable = !ServerCircuitBreaker
                    .isAuthFailure(e.message)
            )
            db.updateServerState(
                id = serverId,
                status = ServerStatus.ERROR,
                lastError = e.message ?: "Scan failed."
            )
            setProgress(serverId, e.message ?: "Scan failed.")
        } finally {
            _servers.value = db.allServers()
            _library.value = db.library()
        }
    }

    private fun setProgress(serverId: Long, text: String) {
        _scanProgress.value = _scanProgress.value + (serverId to text)
    }

    // ---- history / settings -------------------------------------------

    fun saveHistory(mediaId: Long, positionMs: Long, durationMs: Long, sourceId: Long) {
        scope.launch {
            db.saveHistory(mediaId, positionMs, durationMs, sourceId)
            _history.value = db.history()
        }
    }

    fun setPipEnabled(enabled: Boolean) {
        _pipEnabled.value = enabled
        scope.launch { db.putSetting(KEY_PIP, if (enabled) "1" else "0") }
    }

    fun setGesturesEnabled(enabled: Boolean) {
        _gesturesEnabled.value = enabled
        scope.launch {
            db.putSetting(KEY_GESTURES, if (enabled) "1" else "0")
        }
    }

    fun setAspectMode(mode: AspectMode) {
        _aspectMode.value = mode
        scope.launch { db.putSetting(KEY_ASPECT, mode.name) }
    }

    // ---- network streams ----------------------------------------------

    fun refreshStreams() {
        scope.launch {
            _savedStreams.value = db.streams(saved = true)
            _recentStreams.value = db.streams(saved = false)
        }
    }

    /**
     * Persist a stream being played/downloaded (saved list when
     * [save], otherwise recent) and return its row, so playback
     * position and downloads can reference it.
     */
    suspend fun recordStream(
        parsed: ParsedStream,
        title: String,
        save: Boolean,
        playedNow: Boolean
    ): NetworkStream = withContext(Dispatchers.IO) {
        val id = db.upsertStream(parsed, title, save, playedNow)
        _savedStreams.value = db.streams(saved = true)
        _recentStreams.value = db.streams(saved = false)
        db.streamById(id) ?: NetworkStream(
            id = id,
            title = title.ifBlank { parsed.suggestedTitle },
            url = parsed.url,
            displayUrl = parsed.displayUrl,
            kind = parsed.kind,
            saved = save
        )
    }

    fun renameStream(id: Long, title: String) {
        scope.launch {
            db.renameStream(id, title)
            _savedStreams.value = db.streams(saved = true)
            _recentStreams.value = db.streams(saved = false)
        }
    }

    fun deleteStream(id: Long) {
        scope.launch {
            db.deleteStream(id)
            _savedStreams.value = db.streams(saved = true)
            _recentStreams.value = db.streams(saved = false)
        }
    }

    fun clearRecentStreams() {
        scope.launch {
            db.clearRecentStreams()
            _recentStreams.value = db.streams(saved = false)
        }
    }

    fun saveStreamPosition(id: Long, positionMs: Long, durationMs: Long) {
        scope.launch {
            db.saveStreamPosition(id, positionMs, durationMs)
            _savedStreams.value = db.streams(saved = true)
            _recentStreams.value = db.streams(saved = false)
        }
    }

    /** Remember a submitted search (Search page, v0.4.0). */
    fun addRecentSearch(query: String) {
        val updated = RecentSearches.add(_recentSearches.value, query)
        if (updated == _recentSearches.value) return
        _recentSearches.value = updated
        scope.launch {
            db.putSetting(
                KEY_RECENT_SEARCHES, RecentSearches.encode(updated)
            )
        }
    }

    fun clearRecentSearches() {
        _recentSearches.value = emptyList()
        scope.launch { db.putSetting(KEY_RECENT_SEARCHES, "") }
    }

    fun clearIndex() {
        scope.launch {
            db.clearIndex()
            refreshAll()
        }
    }

    fun clearHistory() {
        scope.launch {
            db.clearHistory()
            _history.value = db.history()
            _savedStreams.value = db.streams(saved = true)
            _recentStreams.value = db.streams(saved = false)
        }
    }

    companion object {
        private const val KEY_AUTO_SCAN = "auto_scan"
        private const val KEY_THUMBNAILS = "thumbnails"
        private const val KEY_AUTOPLAY_NEXT = "autoplay_next"
        private const val KEY_RESUME = "resume_playback"
        private const val KEY_QUALITY_MODE = "quality_mode"
        private const val KEY_DEFAULT_SPEED = "default_speed"
        private const val KEY_SUBTITLE_SIZE = "subtitle_size"
        private const val KEY_SUBTITLE_POSITION = "subtitle_position"
        private const val KEY_SUBTITLE_DELAY = "subtitle_delay_ms"
        private const val KEY_AUDIO_DELAY = "audio_delay_ms"
        private const val KEY_SHOW_TOTAL_TIME = "show_total_time"
        private const val KEY_PIP = "player_pip"
        private const val KEY_GESTURES = "player_gestures"
        private const val KEY_ASPECT = "player_aspect"
        private const val KEY_RECENT_SEARCHES = "recent_searches"
        private const val KEY_THEME_COLOUR = "theme_colour"
        val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
        private const val LEGACY_WAITING_FOR_WIFI_NOTE =
            "Waiting for Wi-Fi (Wi-Fi only downloads is on). " +
                "It will resume on Wi-Fi."
    }
}
