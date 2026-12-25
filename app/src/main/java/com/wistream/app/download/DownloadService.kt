package com.wistream.app.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.wistream.app.MainActivity
import com.wistream.app.R
import com.wistream.app.WiStreamApp
import com.wistream.app.data.AdaptiveConcurrency
import com.wistream.app.data.AdaptiveDownloadPolicy
import com.wistream.app.data.DownloadItem
import com.wistream.app.data.DownloadLiveState
import com.wistream.app.data.DownloadDefaults
import com.wistream.app.data.DownloadRetry
import com.wistream.app.data.DownloadSegment
import com.wistream.app.data.DownloadStatus
import com.wistream.app.data.Ftp
import com.wistream.app.data.HttpFiles
import com.wistream.app.data.HttpServerException
import com.wistream.app.data.RangeNotSatisfiableException
import com.wistream.app.data.RateAggregator
import com.wistream.app.data.Repository
import com.wistream.app.data.SegmentPlanner
import com.wistream.app.data.Server
import com.wistream.app.data.ServerProtocol
import com.wistream.app.data.Source
import com.wistream.app.data.SourceOrdering
import com.wistream.app.data.formatBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.apache.commons.net.ftp.FTPClient
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.util.Collections

/** Server refused Range requests; degrade to single connection. */
private class RangeRefusedException : Exception()

/** FTP server would not open another parallel connection. */
private class ParallelRefusedException : Exception()

/**
 * Foreground download service, MHUSIQ-style behaviour adapted to
 * WiStream sources: segmented multi-connection downloads on the
 * current network (up to HTTP 4 connections, FTP 2, degrading to
 * a single connection when ranges/parallel logins are refused),
 * segment state persisted so pause/resume survives app kill, a
 * queue (max 3 at once), auto-retry (2) with backoff, source
 * fallback preserving bytes when sizes match, and a progress
 * notification with Pause/Cancel. Downloads run on any network.
 *
 * Slow-link adaptation (see AdaptiveDownloadPolicy): segment
 * size, per-download connection count and how many downloads
 * run at once all follow the measured speed, so on slow
 * internet a download drops to 1-2 connections with small
 * segments and queued downloads wait instead of splitting the
 * thin pipe three ways. Shrinking is graceful — extra workers
 * finish the segment in hand, then park; they rejoin if the
 * speed recovers. Running downloads are never killed by a
 * speed drop. The last measured speed is remembered in memory
 * (not across app kills) so the next download starts adapted.
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val queueLock = Any()
    private val pending = ArrayDeque<Long>()
    private val jobs = mutableMapOf<Long, Job>()
    private val states = mutableMapOf<Long, ActiveState>()
    private val cancelledIds = mutableSetOf<Long>()

    /** Last measured aggregate speed; 0 = not measured yet. */
    @Volatile
    private var lastKnownBytesPerSec: Long = 0
    private val restartPending = mutableSetOf<Long>()

    /** Mutable per-download state shared by segment workers. */
    private inner class ActiveState(val id: Long, val title: String) {
        val lock = Any()
        var totalBytes: Long = 0
        var segments: List<DownloadSegment> = emptyList()
        var singleDownloaded: Long = 0
        private val claimed = mutableSetOf<Int>()
        val rate = RateAggregator()

        @Volatile
        var statusText: String = "Connecting"

        @Volatile
        var connections: Int = 1

        /** Latest smoothed speed of this download, for the queue. */
        @Volatile
        var lastSpeedBps: Long = 0

        /** Connection-count adaptation for the current attempt. */
        @Volatile
        var adaptive: AdaptiveConcurrency? = null

        /** Workers currently allowed to claim a segment. */
        @Volatile
        var allowedWorkers: Int = 1

        private var activeWorkers = 0

        fun beginAdaptive(maxConnections: Int, initial: Int) {
            adaptive = AdaptiveConcurrency(maxConnections, initial)
            allowedWorkers = initial.coerceAtLeast(1)
        }

        /** Take a worker slot if the speed allows another worker. */
        fun tryEnterWorker(): Boolean = synchronized(lock) {
            if (activeWorkers >= allowedWorkers) {
                false
            } else {
                activeWorkers++
                true
            }
        }

        fun exitWorker() {
            synchronized(lock) {
                if (activeWorkers > 0) activeWorkers--
            }
        }

        fun activeWorkerCount(): Int = synchronized(lock) {
            activeWorkers
        }

        @Volatile
        var failure: Throwable? = null

        @Volatile
        var rangeRefused: Boolean = false

        @Volatile
        var lastPublishAt: Long = 0

        val streams: MutableSet<InputStream> =
            Collections.synchronizedSet(mutableSetOf())
        val ftpClients: MutableSet<FTPClient> =
            Collections.synchronizedSet(mutableSetOf())
        val httpConnections: MutableSet<HttpURLConnection> =
            Collections.synchronizedSet(mutableSetOf())

        fun downloaded(): Long = synchronized(lock) {
            if (segments.isNotEmpty()) {
                SegmentPlanner.downloadedOf(segments)
            } else {
                singleDownloaded
            }
        }

        fun segmentSnapshot(): List<DownloadSegment> =
            synchronized(lock) { segments }

        fun segment(index: Int): DownloadSegment? =
            synchronized(lock) { segments.firstOrNull { it.index == index } }

        fun addToSegment(index: Int, count: Long) {
            synchronized(lock) {
                segments = segments.map { segment ->
                    if (segment.index == index) {
                        segment.copy(
                            done = (segment.done + count)
                                .coerceAtMost(segment.length)
                        )
                    } else {
                        segment
                    }
                }
            }
        }

        fun claim(): DownloadSegment? = synchronized(lock) {
            val next = segments.firstOrNull {
                !it.isComplete && it.index !in claimed
            } ?: return null
            claimed.add(next.index)
            next
        }

        fun unclaim(index: Int) {
            synchronized(lock) { claimed.remove(index) }
        }

        fun closeAll() {
            synchronized(streams) {
                streams.forEach { runCatching { it.close() } }
            }
            synchronized(ftpClients) {
                ftpClients.forEach { Ftp.disconnectQuietly(it) }
            }
            synchronized(httpConnections) {
                httpConnections.forEach { runCatching { it.disconnect() } }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        val downloadId = intent?.getLongExtra(EXTRA_ID, -1) ?: -1
        if (downloadId > 0) {
            when (intent?.action) {
                ACTION_START, ACTION_RESUME -> enqueue(downloadId)
                ACTION_PAUSE -> pause(downloadId)
                ACTION_CANCEL -> cancelDownload(downloadId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun db() = (application as WiStreamApp).repository.db
    private fun repository() = (application as WiStreamApp).repository

    // ---- queue -------------------------------------------------------

    private fun enqueue(downloadId: Long) {
        synchronized(queueLock) {
            if (jobs[downloadId]?.isActive == true &&
                jobs[downloadId]?.isCancelled == true
            ) {
                // Pause cancels asynchronously; a quick Resume
                // tap must re-queue once the old job finishes
                // instead of being silently dropped.
                restartPending.add(downloadId)
                cancelledIds.remove(downloadId)
                return
            }
            if (jobs.containsKey(downloadId) ||
                pending.contains(downloadId)
            ) {
                return
            }
            cancelledIds.remove(downloadId)
            pending.addLast(downloadId)
        }
        db().updateDownload(
            downloadId, status = DownloadStatus.QUEUED, note = ""
        )
        repository().updateDownloadLive(
            DownloadLiveState(downloadId, "Queued")
        )
        repository().refreshDownloads()
        startForegroundCompat(summaryNotification())
        pumpQueue()
    }

    /**
     * Aggregate speed of the running downloads, falling back to
     * the last measured speed when none has a sample yet, so a
     * known-slow link holds the queue back from the start.
     */
    private fun aggregateBytesPerSec(): Long {
        val running = synchronized(queueLock) { states.values.toList() }
        val aggregate = running.sumOf { it.lastSpeedBps }
        return if (aggregate > 0) aggregate else lastKnownBytesPerSec
    }

    private fun pumpQueue() {
        // On a slow link, starting another download only splits
        // the pipe further; hold queued downloads until the
        // measured speed can feed them. Running ones continue.
        val maxConcurrent = AdaptiveDownloadPolicy
            .concurrentDownloadsFor(aggregateBytesPerSec())
            .coerceAtMost(DownloadDefaults.MAX_CONCURRENT_DOWNLOADS)
        while (true) {
            val nextId: Long
            synchronized(queueLock) {
                if (jobs.size >= maxConcurrent || pending.isEmpty()) {
                    return
                }
                nextId = pending.removeFirst()
                val job = scope.launch { runDownload(nextId) }
                jobs[nextId] = job
                job.invokeOnCompletion {
                    val restart = synchronized(queueLock) {
                        jobs.remove(nextId)
                        restartPending.remove(nextId)
                    }
                    if (restart) enqueue(nextId)
                    pumpQueue()
                    updateForegroundOrStop()
                }
            }
        }
    }

    private fun pause(downloadId: Long) {
        val job: Job?
        synchronized(queueLock) {
            pending.remove(downloadId)
            job = jobs[downloadId]
        }
        job?.cancel()
        db().updateDownload(
            downloadId, status = DownloadStatus.PAUSED, note = "Paused"
        )
        repository().updateDownloadLive(
            DownloadLiveState(downloadId, "Paused")
        )
        repository().refreshDownloads()
        updateForegroundOrStop()
    }

    private fun cancelDownload(downloadId: Long) {
        val job: Job?
        synchronized(queueLock) {
            pending.remove(downloadId)
            cancelledIds.add(downloadId)
            job = jobs[downloadId]
        }
        job?.cancel()
        val item = db().downloadById(downloadId)
        if (item != null && job == null) {
            File(item.localPath).delete()
        }
        // When a job is running, its finally block deletes the
        // partial file once workers have stopped writing.
        db().updateDownload(
            downloadId,
            status = DownloadStatus.CANCELLED,
            downloadedBytes = 0,
            note = "Cancelled. Partial file deleted.",
            segments = ""
        )
        repository().clearDownloadLive(downloadId)
        repository().refreshDownloads()
        updateForegroundOrStop()
    }

    private fun updateForegroundOrStop() {
        val activeIds: List<Long>
        val queuedIds: List<Long>
        synchronized(queueLock) {
            activeIds = jobs.keys.toList()
            queuedIds = pending.toList()
        }
        if (activeIds.isEmpty() && queuedIds.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            val manager =
                getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, summaryNotification())
        }
    }

    // ---- one download ------------------------------------------------

    private suspend fun runDownload(downloadId: Long) {
        val repo = repository()
        val database = db()
        val item = database.downloadById(downloadId) ?: return
        val state = ActiveState(downloadId, item.title)
        synchronized(queueLock) { states[downloadId] = state }
        currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) state.closeAll()
        }
        try {
            // Attempts are (server, source) pairs. A network-stream
            // download has one synthetic pair built from its URL;
            // a library download tries every source of the title.
            val attempts: List<Pair<Server, Source>> =
                if (item.streamId > 0) {
                    val stream = database.streamById(item.streamId)
                    val parsed = stream?.parsed()
                    val server = parsed?.syntheticServer()
                    if (stream == null || parsed == null ||
                        server == null || !parsed.downloadable
                    ) {
                        database.updateDownload(
                            downloadId,
                            status = DownloadStatus.FAILED,
                            note = "That network stream is no longer " +
                                "saved, or it is a live stream that " +
                                "cannot be downloaded."
                        )
                        repo.clearDownloadLive(downloadId)
                        notifyFinished(
                            item.title, "Download failed", downloadId
                        )
                        return
                    }
                    listOf(server to parsed.syntheticSource())
                } else {
                    val entry = database.library()
                        .firstOrNull { it.id == item.mediaId }
                    val sources = entry?.sources.orEmpty()
                    if (sources.isEmpty()) {
                        database.updateDownload(
                            downloadId,
                            status = DownloadStatus.FAILED,
                            note = "No source is available anymore. " +
                                "Rescan the server."
                        )
                        repo.clearDownloadLive(downloadId)
                        notifyFinished(
                            item.title, "Download failed", downloadId
                        )
                        return
                    }
                    val orderedIds = SourceOrdering.bestFirst(
                        sources.map { it.candidate() }
                    ).map { it.sourceId }
                    val ordered = orderedIds.mapNotNull { id ->
                        sources.firstOrNull { it.id == id }
                    }
                    // The source the user picked goes first.
                    (listOfNotNull(
                        ordered.firstOrNull { it.id == item.sourceId }
                    ) + ordered.filter { it.id != item.sourceId })
                        .distinctBy { it.id }
                        .mapNotNull { source ->
                            database.serverById(source.serverId)
                                ?.let { it to source }
                        }
                }

            val target = File(item.localPath)
            target.parentFile?.mkdirs()
            var lastError = "Download failed."
            for ((index, attempt) in attempts.withIndex()) {
                val (attemptServer, source) = attempt
                var retry = 0
                while (true) {
                    try {
                        if (index > 0 && retry == 0) {
                            noteSourceSwitch(state, item, source, target)
                        }
                        publishStatus(state, "Connecting")
                        downloadFromSource(
                            state, item, attemptServer, source, target
                        )
                        publishStatus(state, "Finalizing")
                        val downloaded = state.downloaded()
                        if (state.totalBytes > 0 &&
                            downloaded != state.totalBytes
                        ) {
                            throw IOException(
                                "Connection ended early at " +
                                    "${formatBytes(downloaded)} of " +
                                    formatBytes(state.totalBytes) + "."
                            )
                        }
                        if (state.totalBytes > 0 &&
                            target.exists() &&
                            target.length() > state.totalBytes
                        ) {
                            // Trim only a preallocated tail; never
                            // zero-extend a short file to fake size.
                            RandomAccessFile(target, "rw").use {
                                it.setLength(state.totalBytes)
                            }
                        }
                        database.updateDownload(
                            downloadId,
                            status = DownloadStatus.COMPLETED,
                            downloadedBytes = downloaded,
                            totalBytes = if (state.totalBytes > 0) {
                                state.totalBytes
                            } else {
                                downloaded
                            },
                            segments = encodeSegments(state),
                            note = "Saved to ${target.parent}"
                        )
                        if (source.serverId > 0) {
                            repo.recordOutcome(
                                source.serverId, success = true
                            )
                        }
                        repo.clearDownloadLive(downloadId)
                        notifyFinished(
                            item.title, "Download complete", downloadId
                        )
                        return
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        lastError = e.message ?: "Download failed."
                        // Keep segment progress on disk before any
                        // retry, so it resumes the remaining part
                        // instead of trusting stale state.
                        persistProgress(state)
                        val maxRetries = DownloadDefaults.AUTO_RETRY_COUNT
                        if (retry < maxRetries) {
                            retry++
                            publishStatus(
                                state,
                                "Retrying ($retry/$maxRetries)…"
                            )
                            delay(DownloadRetry.backoffMs(retry))
                                        } else {
                            if (source.serverId > 0) {
                                repo.recordOutcome(
                                    source.serverId, success = false
                                )
                            }
                            break
                        }
                    }
                }
            }
            persistProgress(state)
            database.updateDownload(
                downloadId,
                status = DownloadStatus.FAILED,
                note = lastError
            )
            repo.clearDownloadLive(downloadId)
            notifyFinished(item.title, "Download failed", downloadId)
        } catch (e: CancellationException) {
            // Pause/cancel already wrote the new status; keep the
            // segment progress so resume continues where it stopped.
            if (!isCancelled(downloadId)) {
                persistProgress(state)
            }
        } finally {
            synchronized(queueLock) { states.remove(downloadId) }
            if (isCancelled(downloadId)) {
                File(item.localPath).delete()
                synchronized(queueLock) { cancelledIds.remove(downloadId) }
            }
            repo.refreshDownloads()
        }
    }

    private fun isCancelled(downloadId: Long): Boolean =
        synchronized(queueLock) { downloadId in cancelledIds }

    private fun noteSourceSwitch(
        state: ActiveState,
        item: DownloadItem,
        source: Source,
        target: File
    ) {
        val fresh = db().downloadById(item.id)
        val existing = state.downloaded().takeIf { it > 0 }
            ?: fresh?.downloadedBytes ?: 0
        val knownTotal = fresh?.totalBytes ?: item.totalBytes
        val sameSize = source.sizeBytes > 0 && knownTotal > 0 &&
            source.sizeBytes == knownTotal
        val note = when {
            existing > 0 && sameSize ->
                "Switched to ${source.serverName}, resuming."
            existing > 0 ->
                "Switched to ${source.serverName}. File size " +
                    "differs or is unknown, so the download " +
                    "restarted."
            else -> "Switched to ${source.serverName}."
        }
        if (existing > 0 && !sameSize) {
            target.delete()
            synchronized(state.lock) {
                state.segments = emptyList()
                state.singleDownloaded = 0
            }
            db().updateDownload(
                item.id, downloadedBytes = 0, segments = ""
            )
        }
        db().updateDownload(item.id, sourceId = source.id, note = note)
        repository().refreshDownloads()
    }

    private fun encodeSegments(state: ActiveState): String {
        val segments = state.segmentSnapshot()
        return if (segments.isEmpty() ||
            segments.first().end == Long.MAX_VALUE
        ) {
            ""
        } else {
            SegmentPlanner.encode(segments)
        }
    }

    private fun persistProgress(state: ActiveState) {
        if (isCancelled(state.id)) return
        db().updateDownload(
            state.id,
            downloadedBytes = state.downloaded(),
            totalBytes = state.totalBytes.takeIf { it > 0 },
            segments = encodeSegments(state)
        )
    }

    // ---- source download ---------------------------------------------

    private suspend fun downloadFromSource(
        state: ActiveState,
        item: DownloadItem,
        server: Server,
        source: Source,
        target: File
    ) {
        // A retry (auto or manual) must start clean: a stale
        // failure/range flag from the previous attempt would make
        // every worker return at once and fail the retry too.
        state.failure = null
        state.rangeRefused = false
        val fresh = db().downloadById(item.id)
        // Listing sizes are rounded human values (e.g. 706.8M)
        // and can be ~2.4% larger than the real file; planning
        // segments against them makes the last segment chase
        // bytes that do not exist and fail at ~97% forever.
        // Always probe the exact HTTP size; fall back to a
        // previously confirmed total, then the listing size.
        val probed = if (server.protocol != ServerProtocol.FTP) {
            HttpFiles.probeSize(server, source.path)
        } else {
            0
        }
        val persisted = if (fresh != null && fresh.totalBytes > 0 &&
            SegmentPlanner.decode(fresh.segments, fresh.totalBytes) != null
        ) {
            fresh.totalBytes
        } else {
            0
        }
        val total = SegmentPlanner.confirmedTotal(
            probed, persisted, source.sizeBytes
        )
        state.totalBytes = total
        if (total > 0) {
            val segments = initialSegments(state, fresh, server, target, total)
            synchronized(state.lock) { state.segments = segments }
            val maxConnections =
                if (server.protocol == ServerProtocol.FTP) {
                    SegmentPlanner.FTP_CONNECTIONS
                } else {
                    SegmentPlanner.HTTP_CONNECTIONS
                }
            // Start already adapted when the last download
            // measured a slow link; otherwise start at full
            // connections and let live samples shrink the pool.
            val initialWorkers = AdaptiveDownloadPolicy
                .connectionsFor(maxConnections, lastKnownBytesPerSec)
            state.beginAdaptive(maxConnections, initialWorkers)
            state.connections = minOf(
                initialWorkers,
                segments.count { !it.isComplete }.coerceAtLeast(1)
            )
            if (SegmentPlanner.isComplete(segments) &&
                target.exists() && target.length() >= total
            ) {
                // All segments present: finalize, dropping any
                // preallocated tail beyond the real size.
                if (target.length() != total) {
                    RandomAccessFile(target, "rw").use {
                        it.setLength(total)
                    }
                }
                return
            }
            markDownloading(state, source)
            if (segments.size > 1) {
                val rangesOk = server.protocol == ServerProtocol.FTP ||
                    HttpFiles.supportsRanges(server, source.path)
                if (rangesOk) {
                    val completed = segmentedDownload(
                        state, server, source, target
                    )
                    if (completed) return
                    // Ranges refused after all: fall through to a
                    // single connection, keeping the valid prefix.
                    db().updateDownload(
                        item.id,
                        note = "This server does not support " +
                            "multi-connection download, so it " +
                            "continued with one connection."
                    )
                } else {
                    db().updateDownload(
                        item.id,
                        note = "This server does not support " +
                            "multi-connection download, so it " +
                            "continued with one connection."
                    )
                }
            }
        } else {
            synchronized(state.lock) {
                state.segments = emptyList()
                state.singleDownloaded =
                    if (target.exists()) target.length() else 0
            }
            state.connections = 1
            markDownloading(state, source)
        }
        singleConnection(state, server, source, target)
    }

    /**
     * Segment state to start from: persisted state when it still
     * matches this file size, otherwise a fresh plan adopting any
     * valid single-connection prefix already on disk.
     */
    private fun initialSegments(
        state: ActiveState,
        fresh: DownloadItem?,
        server: Server,
        target: File,
        total: Long
    ): List<DownloadSegment> {
        val decoded = SegmentPlanner.decode(fresh?.segments, total)
        if (decoded != null) {
            if (!target.exists() || target.length() == 0L) {
                // State without the file is worthless; restart.
                return decoded.map { it.copy(done = 0) }
            }
            val length = target.length()
            // Clamp any segment progress beyond what is on disk.
            return decoded.map { segment ->
                val onDisk = (length - segment.start)
                    .coerceIn(0, segment.length)
                if (segment.done > onDisk && length < total) {
                    segment.copy(done = onDisk)
                } else {
                    segment
                }
            }
        }
        // Fresh plan only (persisted state above is resumed
        // as-is): small segments sized from the last measured
        // speed, many more of them than connections, so the
        // worker pool can shrink/grow without replanning.
        val planned = SegmentPlanner.planAdaptive(
            total,
            lastKnownBytesPerSec,
            ftp = server.protocol == ServerProtocol.FTP
        )
        val recorded = fresh?.downloadedBytes ?: 0
        val onDisk = if (target.exists()) target.length() else 0
        // Only bytes the database recorded are trusted as a valid
        // prefix (a preallocated segmented file is full length
        // even when mostly empty).
        val adopt = minOf(onDisk, recorded).coerceIn(0, total)
        return SegmentPlanner.adoptExisting(planned, adopt)
    }

    private fun markDownloading(state: ActiveState, source: Source) {
        db().updateDownload(
            state.id,
            status = DownloadStatus.DOWNLOADING,
            totalBytes = state.totalBytes.takeIf { it > 0 },
            downloadedBytes = state.downloaded(),
            sourceId = source.id,
            segments = encodeSegments(state)
        )
        repository().refreshDownloads()
        publishStatus(state, "Downloading")
    }

    // ---- segmented ---------------------------------------------------

    /**
     * Download all segments with a small worker pool. Returns
     * false only when the server refused ranges before any new
     * byte landed, so the caller can degrade to one connection.
     */
    private suspend fun segmentedDownload(
        state: ActiveState,
        server: Server,
        source: Source,
        target: File
    ): Boolean {
        val total = state.totalBytes
        val initialDownloaded = state.downloaded()
        val raf = RandomAccessFile(target, "rw")
        try {
            if (raf.length() < total) raf.setLength(total)
            // Spawn the protocol maximum; workers beyond the
            // speed-allowed count park inside segmentWorker and
            // join/leave as the measured speed changes. Never
            // more workers than incomplete segments.
            val incomplete = state.segmentSnapshot()
                .count { !it.isComplete }
            val workers = minOf(
                state.adaptive?.maxConnections ?: 1,
                incomplete.coerceAtLeast(1)
            )
            state.connections = minOf(
                state.allowedWorkers, incomplete.coerceAtLeast(1)
            )
            coroutineScope {
                (0 until workers).map {
                    async(Dispatchers.IO) {
                        segmentWorker(state, server, source, raf)
                    }
                }.awaitAll()
            }
            if (!SegmentPlanner.isComplete(state.segmentSnapshot())) {
                // Ranges refused before any new byte landed and
                // nothing beyond the valid prefix would be lost:
                // degrade to one connection in the caller.
                if (state.rangeRefused &&
                    state.downloaded() == initialDownloaded &&
                    state.downloaded() == SegmentPlanner
                        .contiguousPrefix(state.segmentSnapshot())
                ) {
                    return false
                }
                // Tail handling: the server stopped accepting
                // parallel range requests near the end (or refused
                // parallel FTP logins). Do not throw away a nearly
                // finished download: finish only the remaining
                // segments, one connection at a time, with backoff
                // between tries. Segment progress is kept, so a
                // later Retry resumes exactly here.
                state.failure = null
                finishRemainingSequentially(state, server, source, raf)
            }
            state.failure?.let { throw it }
            return SegmentPlanner.isComplete(state.segmentSnapshot())
        } finally {
            runCatching { raf.close() }
        }
    }

    /**
     * Finish the incomplete segments with a single connection.
     * Each segment gets up to [TAIL_ATTEMPTS] tries with growing
     * backoff, since a server that just refused parallel ranges
     * often accepts one range again after a short wait. If ranges
     * stay refused, throw a clean error WITHOUT discarding the
     * downloaded segments: progress is persisted and Retry (auto
     * or manual) resumes from the same tail.
     */
    private suspend fun finishRemainingSequentially(
        state: ActiveState,
        server: Server,
        source: Source,
        raf: RandomAccessFile
    ) {
        state.allowedWorkers = 1
        state.connections = 1
        publishStatus(state, "Finishing with one connection")
        for (segment in state.segmentSnapshot()) {
            var attempt = 0
            while (true) {
                val current = state.segment(segment.index) ?: break
                if (current.isComplete) break
                try {
                    downloadSegment(state, server, source, raf, current)
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    attempt++
                    if (attempt >= TAIL_ATTEMPTS) {
                        persistProgress(state)
                        throw IOException(
                            if (e is RangeRefusedException) {
                                "Server stopped accepting range " +
                                    "requests. Progress is saved; " +
                                    "tap Retry to resume the " +
                                    "remaining part."
                            } else {
                                e.message ?: "Download failed."
                            }
                        )
                    }
                    publishStatus(
                        state,
                        "Waiting to resume remaining part…"
                    )
                    delay(DownloadRetry.backoffMs(attempt))
                    publishStatus(
                        state, "Finishing with one connection"
                    )
                }
            }
        }
        publishStatus(state, "Downloading")
    }

    /**
     * One worker of the pool. Workers beyond the speed-allowed
     * count park (checking a few times a second) instead of
     * claiming a segment, and rejoin when the speed recovers;
     * a worker that finishes a segment re-checks before
     * claiming the next, so shrinking the pool never aborts a
     * connection mid-segment. Any worker can take a freed slot,
     * so if the only active worker leaves (e.g. FTP refused a
     * parallel login) a parked one takes over instead of the
     * download stalling with segments unclaimed.
     */
    private suspend fun segmentWorker(
        state: ActiveState,
        server: Server,
        source: Source,
        raf: RandomAccessFile
    ) {
        while (true) {
            // Stop hammering a server that refused ranges; the
            // sequential tail finisher takes over from here.
            if (state.failure != null || state.rangeRefused) return
            if (SegmentPlanner.isComplete(state.segmentSnapshot())) {
                return
            }
            if (!state.tryEnterWorker()) {
                delay(WORKER_PARK_POLL_MS)
                continue
            }
            val mayClaimAnother = try {
                downloadClaimedSegment(state, server, source, raf)
            } finally {
                state.exitWorker()
            }
            if (!mayClaimAnother) return
        }
    }

    /**
     * Claim and download one segment. Returns false when this
     * worker should leave the pool (nothing left to claim, a
     * refusal another path handles, or a final failure).
     */
    private suspend fun downloadClaimedSegment(
        state: ActiveState,
        server: Server,
        source: Source,
        raf: RandomAccessFile
    ): Boolean {
        val claimed = state.claim() ?: return false
        var retry = 0
        try {
            while (true) {
                val segment = state.segment(claimed.index)
                    ?: return false
                if (segment.isComplete) return true
                var movedThisAttempt = 0L
                try {
                    movedThisAttempt = downloadSegment(
                        state, server, source, raf, segment
                    )
                    return true
                } catch (e: RangeRefusedException) {
                    state.rangeRefused = true
                    return false
                } catch (e: ParallelRefusedException) {
                    return false
                } catch (e: CancellationException) {
                    state.failure = e
                    throw e
                } catch (e: Exception) {
                    // FTP server would not open this parallel
                    // login: leave the segment to the workers
                    // already downloading. Only when another
                    // worker is really active — if this is the
                    // sole worker the failure is real and must
                    // go through retry/failure below, not loop
                    // forever handing the segment around.
                    if (movedThisAttempt == 0L &&
                        server.protocol == ServerProtocol.FTP &&
                        state.activeWorkerCount() > 1
                    ) {
                        return false
                    }
                    val maxRetries =
                        DownloadDefaults.AUTO_RETRY_COUNT
                    if (retry < maxRetries) {
                        retry++
                        delay(DownloadRetry.backoffMs(retry))
                    } else {
                        state.failure = e
                        return false
                    }
                }
            }
        } finally {
            state.unclaim(claimed.index)
        }
    }

    /** Download one segment; returns bytes moved this attempt. */
    private suspend fun downloadSegment(
        state: ActiveState,
        server: Server,
        source: Source,
        raf: RandomAccessFile,
        segment: DownloadSegment
    ): Long {
        val current = state.segment(segment.index) ?: segment
        if (current.isComplete) return 0L
        val opened = try {
            openSegmentStream(state, server, source, current)
        } catch (e: RangeNotSatisfiableException) {
            // The listing size was larger than the real file:
            // the resume point is at/past the real end. Trim
            // the plan to the server's real total; if this
            // segment's bytes are all present it is complete,
            // otherwise fetch only the real remaining tail.
            val actual = e.actualTotal
            if (actual <= 0) {
                throw IOException(
                    "Server refused the resume position. " +
                        "Progress is saved; tap Retry to resume " +
                        "the remaining part."
                )
            }
            synchronized(state.lock) {
                state.segments = SegmentPlanner.trimToTotal(
                    state.segments, actual
                )
                state.totalBytes = actual
            }
            persistProgress(state)
            val trimmed = state.segment(current.index)
                ?: return 0L
            if (trimmed.isComplete) return 0L
            return downloadSegment(state, server, source, raf, trimmed)
        }
        var moved = 0L
        try {
            val buffer = ByteArray(256 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val latest = state.segment(current.index) ?: current
                val remaining = latest.remaining
                if (remaining <= 0) break
                val read = opened.stream.read(
                    buffer, 0,
                    minOf(buffer.size.toLong(), remaining).toInt()
                )
                if (read < 0) break
                synchronized(raf) {
                    raf.seek(latest.resumeOffset)
                    raf.write(buffer, 0, read)
                }
                moved += read
                state.addToSegment(current.index, read.toLong())
                state.rate.add(read.toLong())
                maybePublish(state)
            }
        } finally {
            opened.close(state)
        }
        val after = state.segment(current.index)
        if (after != null && !after.isComplete) {
            throw IOException("Connection ended early.")
        }
        return moved
    }

    private class OpenedStream(
        val stream: InputStream,
        val ftpClient: FTPClient? = null,
        val httpConnection: HttpURLConnection? = null
    ) {
        fun close(state: ActiveState) {
            state.streams.remove(stream)
            runCatching { stream.close() }
            if (ftpClient != null) {
                state.ftpClients.remove(ftpClient)
                Ftp.abortStream(ftpClient, null)
            }
            val connection = httpConnection
            if (connection != null) {
                state.httpConnections.remove(connection)
                runCatching { connection.disconnect() }
            }
        }
    }

    private fun openSegmentStream(
        state: ActiveState,
        server: Server,
        source: Source,
        segment: DownloadSegment
    ): OpenedStream {
        return if (server.protocol == ServerProtocol.FTP) {
            val (client, stream) = Ftp.openStream(
                server, source.path, segment.resumeOffset
            )
            state.ftpClients.add(client)
            state.streams.add(stream)
            OpenedStream(stream, ftpClient = client)
        } else {
            val download = try {
                HttpFiles.openRange(
                    server, source.path,
                    segment.resumeOffset, segment.end
                )
            } catch (e: HttpServerException) {
                if (e.message?.contains(
                        "does not support range", ignoreCase = true
                    ) == true
                ) {
                    throw RangeRefusedException()
                }
                throw e
            }
            state.httpConnections.add(download.connection)
            state.streams.add(download.stream)
            OpenedStream(
                download.stream, httpConnection = download.connection
            )
        }
    }

    // ---- single connection -------------------------------------------

    private suspend fun singleConnection(
        state: ActiveState,
        server: Server,
        source: Source,
        target: File
    ) {
        // No worker pool here; drop any adaptation left over
        // from a segmented attempt so live state stays at 1.
        state.adaptive = null
        state.allowedWorkers = 1
        state.connections = 1
        var total = state.totalBytes
        var existing = if (state.segmentSnapshot().isNotEmpty()) {
            SegmentPlanner.contiguousPrefix(state.segmentSnapshot())
        } else if (target.exists()) {
            target.length()
        } else {
            0L
        }
        if (total > 0 && existing >= total) {
            synchronized(state.lock) {
                state.segments = SegmentPlanner.adoptExisting(
                    SegmentPlanner.plan(total, 1), total
                )
            }
            return
        }
        // Discard any holes beyond the valid prefix.
        if (target.exists() && target.length() != existing) {
            RandomAccessFile(target, "rw").use { it.setLength(existing) }
        }
        synchronized(state.lock) {
            state.segments = if (total > 0) {
                SegmentPlanner.adoptExisting(
                    SegmentPlanner.plan(total, 1), existing
                )
            } else {
                emptyList()
            }
            state.singleDownloaded = existing
        }

        val opened: OpenedStream
        var skipBytes = 0L
        if (server.protocol == ServerProtocol.FTP) {
            val (client, stream) =
                Ftp.openStream(server, source.path, existing)
            state.ftpClients.add(client)
            state.streams.add(stream)
            opened = OpenedStream(stream, ftpClient = client)
        } else {
            val download = try {
                HttpFiles.openDownload(server, source.path, existing)
            } catch (e: RangeNotSatisfiableException) {
                val actual = e.actualTotal
                if (actual > 0 && existing >= actual) {
                    // Every real byte is already on disk; the
                    // recorded total was simply too large.
                    // Finalize at the real size instead of
                    // failing with "already downloaded".
                    if (target.exists() &&
                        target.length() != actual
                    ) {
                        RandomAccessFile(target, "rw").use {
                            it.setLength(actual)
                        }
                    }
                    state.totalBytes = actual
                    synchronized(state.lock) {
                        state.segments =
                            SegmentPlanner.adoptExisting(
                                SegmentPlanner.plan(actual, 1),
                                actual
                            )
                        state.singleDownloaded = actual
                    }
                    persistProgress(state)
                    return
                }
                // Real bytes remain but the server will not
                // resume by range: stream from the start and
                // discard the prefix already on disk, writing
                // only the remaining part.
                if (actual > 0) {
                    total = actual
                    state.totalBytes = actual
                }
                skipBytes = existing
                HttpFiles.openDownload(server, source.path, 0)
            }
            if (download.totalBytes > 0 && skipBytes == 0L) {
                total = download.totalBytes
                state.totalBytes = total
            }
            if (existing > 0 && !download.resumed && skipBytes == 0L) {
                // Server ignored Range (answered 200): appending
                // would corrupt the file, so restart honestly.
                db().updateDownload(
                    state.id,
                    downloadedBytes = 0,
                    segments = "",
                    note = "This server does not support resume, " +
                        "so the download restarted from the " +
                        "beginning."
                )
                existing = 0
                synchronized(state.lock) {
                    state.segments = if (total > 0) {
                        SegmentPlanner.plan(total, 1)
                    } else {
                        emptyList()
                    }
                    state.singleDownloaded = 0
                }
                if (target.exists()) {
                    RandomAccessFile(target, "rw").use { it.setLength(0) }
                }
            }
            state.httpConnections.add(download.connection)
            state.streams.add(download.stream)
            opened = OpenedStream(
                download.stream, httpConnection = download.connection
            )
        }

        var downloaded = existing
        try {
            if (skipBytes > 0) {
                var toSkip = skipBytes
                val skipBuffer = ByteArray(256 * 1024)
                while (toSkip > 0) {
                    currentCoroutineContext().ensureActive()
                    val read = opened.stream.read(
                        skipBuffer, 0,
                        minOf(skipBuffer.size.toLong(), toSkip)
                            .toInt()
                    )
                    if (read < 0) break
                    toSkip -= read
                }
                if (toSkip > 0) {
                    // Stream ended before the prefix: the real
                    // file is smaller than what is on disk.
                    val actual = existing - toSkip
                    if (target.exists() &&
                        target.length() != actual
                    ) {
                        RandomAccessFile(target, "rw").use {
                            it.setLength(actual)
                        }
                    }
                    state.totalBytes = actual
                    synchronized(state.lock) {
                        state.segments =
                            SegmentPlanner.adoptExisting(
                                SegmentPlanner.plan(actual, 1),
                                actual
                            )
                        state.singleDownloaded = actual
                    }
                    persistProgress(state)
                    return
                }
            }
            RandomAccessFile(target, "rw").use { raf ->
                raf.seek(existing)
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = opened.stream.read(buffer)
                    if (read < 0) break
                    raf.write(buffer, 0, read)
                    downloaded += read
                    state.rate.add(read.toLong())
                    synchronized(state.lock) {
                        state.singleDownloaded = downloaded
                        if (state.segments.isNotEmpty()) {
                            state.segments =
                                SegmentPlanner.adoptExisting(
                                    state.segments, downloaded
                                )
                        }
                    }
                    maybePublish(state)
                }
            }
        } finally {
            opened.close(state)
        }
        if (total <= 0) state.totalBytes = downloaded
        if (state.totalBytes > 0 && downloaded < state.totalBytes) {
            throw IOException(
                "Connection ended early at " +
                    "${formatBytes(downloaded)} of " +
                    formatBytes(state.totalBytes) + "."
            )
        }
    }

    // ---- progress / notifications ------------------------------------

    private fun maybePublish(state: ActiveState) {
        val now = System.currentTimeMillis()
        if (now - state.lastPublishAt < 700) return
        state.lastPublishAt = now
        // Feed the live speed into the adaptation: shrink or
        // grow this download's worker pool (gracefully, at
        // segment boundaries), remember the aggregate speed so
        // the next download and the queue start adapted, and
        // re-pump the queue in case a speed recovery now lets a
        // held-back download start.
        val speed = state.rate.bytesPerSec(now)
        if (speed > 0) {
            state.lastSpeedBps = speed
            val aggregate = aggregateBytesPerSec()
            if (aggregate > 0) lastKnownBytesPerSec = aggregate
            state.adaptive?.let { adaptive ->
                val allowed = adaptive.update(speed, now)
                if (allowed != state.allowedWorkers) {
                    state.allowedWorkers = allowed
                    val incomplete = state.segmentSnapshot()
                        .count { !it.isComplete }
                    state.connections = minOf(
                        allowed, incomplete.coerceAtLeast(1)
                    )
                }
            }
        }
        persistProgress(state)
        repository().refreshDownloads()
        publishLive(state, speed)
        pumpQueue()
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, summaryNotification())
    }

    private fun publishStatus(state: ActiveState, text: String) {
        state.statusText = text
        publishLive(state)
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, summaryNotification())
    }

    private fun publishLive(
        state: ActiveState,
        knownSpeed: Long? = null
    ) {
        if (isCancelled(state.id)) return
        // knownSpeed avoids sampling the rate window twice in
        // the same publish, which would halve the shown speed.
        val speed = knownSpeed
            ?: state.rate.bytesPerSec(System.currentTimeMillis())
        if (speed > 0) state.lastSpeedBps = speed
        val remaining = if (state.totalBytes > 0) {
            (state.totalBytes - state.downloaded()).coerceAtLeast(0)
        } else {
            0
        }
        repository().updateDownloadLive(
            DownloadLiveState(
                downloadId = state.id,
                statusText = state.statusText,
                bytesPerSec = if (state.statusText == "Downloading") {
                    speed
                } else {
                    0
                },
                etaSeconds = DownloadLiveState.etaSeconds(
                    remaining, speed
                ),
                connections = state.connections
            )
        )
    }

    private fun summaryNotification(): Notification {
        val activeId: Long?
        val queuedCount: Int
        synchronized(queueLock) {
            activeId = jobs.keys.firstOrNull() ?: pending.firstOrNull()
            queuedCount = pending.size
        }
        val state = activeId?.let {
            synchronized(queueLock) { states[it] }
        }
        val text = when {
            state != null -> {
                val base = "${state.statusText} ${state.title}"
                if (queuedCount > 0) {
                    "$base · $queuedCount queued"
                } else {
                    base
                }
            }
            activeId != null -> "Preparing download…"
            else -> "Downloads"
        }
        return buildNotification(
            text = text,
            downloaded = state?.downloaded() ?: 0,
            total = state?.totalBytes ?: 0,
            downloadId = activeId ?: -1
        )
    }

    private fun buildNotification(
        text: String,
        downloaded: Long,
        total: Long,
        downloadId: Long
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle("WiStream download")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (downloadId > 0) {
            val pauseIntent = PendingIntent.getService(
                this, 1,
                Intent(this, DownloadService::class.java).apply {
                    action = ACTION_PAUSE
                    putExtra(EXTRA_ID, downloadId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
            )
            val cancelIntent = PendingIntent.getService(
                this, 2,
                Intent(this, DownloadService::class.java).apply {
                    action = ACTION_CANCEL
                    putExtra(EXTRA_ID, downloadId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                android.R.drawable.ic_media_pause, "Pause", pauseIntent
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                cancelIntent
            )
        }
        if (total > 0) {
            val percent =
                ((downloaded * 100) / total).toInt().coerceIn(0, 100)
            builder.setProgress(100, percent, false)
            builder.setContentText(
                "$text · ${formatBytes(downloaded)} of " +
                    formatBytes(total)
            )
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun notifyFinished(
        title: String,
        text: String,
        downloadId: Long
    ) {
        val manager = getSystemService(NotificationManager::class.java)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        manager.notify(
            FINISHED_NOTIFICATION_BASE +
                (downloadId % 10_000).toInt(),
            notification
        )
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        /** Tries per remaining segment in the tail finisher. */
        private const val TAIL_ATTEMPTS = 4
        /** How often a parked worker re-checks the speed gate. */
        private const val WORKER_PARK_POLL_MS = 400L
        private const val CHANNEL_ID = "downloads"
        private const val NOTIFICATION_ID = 42
        private const val FINISHED_NOTIFICATION_BASE = 1000
        private const val EXTRA_ID = "download_id"
        const val ACTION_START = "com.wistream.app.action.DOWNLOAD_START"
        const val ACTION_PAUSE = "com.wistream.app.action.DOWNLOAD_PAUSE"
        const val ACTION_RESUME = "com.wistream.app.action.DOWNLOAD_RESUME"
        const val ACTION_CANCEL = "com.wistream.app.action.DOWNLOAD_CANCEL"

        fun downloadDir(context: Context): File {
            val base = context.getExternalFilesDir(
                Environment.DIRECTORY_MOVIES
            ) ?: context.filesDir
            return File(base, "WiStream").apply { mkdirs() }
        }

        fun send(context: Context, action: String, downloadId: Long) {
            val intent = Intent(context, DownloadService::class.java)
                .apply {
                    this.action = action
                    putExtra(EXTRA_ID, downloadId)
                }
            if (action == ACTION_START || action == ACTION_RESUME) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
