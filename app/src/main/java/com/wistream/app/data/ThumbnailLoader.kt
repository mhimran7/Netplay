package com.wistream.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.FileOutputStream

/**
 * Lazy thumbnail loading: folder poster image from the server
 * only. No video data is ever fetched for a thumbnail (the
 * video-frame fallback was removed in v0.6.2 at the user's
 * direction); titles without a folder poster keep the letter
 * placeholder. Only titles actually composed on screen ever
 * call [load], at most [ThumbnailLogic.MAX_CONCURRENT] fetches
 * run at once, results live in a memory cache plus a
 * size-capped disk cache, and failures back off instead of
 * retrying on every scroll. Scrolling never blocks.
 *
 * Slow-link rules: on-screen posters outrank preload warming
 * (preload gets at most one slot, skips entirely while playback,
 * a scan or a download is using the network, and skips known
 * multi-MB posters), a queued fetch whose poster scrolled away
 * is cancelled before it spends bandwidth, and while a scan or
 * download runs, on-screen fetches drop to one at a time.
 */
class ThumbnailLoader(
    context: Context,
    /** True while playback/downloads/scans deserve the network. */
    private val isBusy: () -> Boolean,
    private val isEnabled: () -> Boolean,
    /** True while a scan/download shares the network. */
    private val isBackgroundBusy: () -> Boolean = { false },
    /** Per-server fail-fast guard for poster fetches. */
    private val breaker: ServerCircuitBreaker =
        ServerCircuitBreaker()
) {

    private val appContext = context.applicationContext
    private val cacheDir = File(appContext.cacheDir, "thumbnails")
    // Legacy only: pre-v0.6.2 builds grabbed video frames into
    // this folder. It is never written any more, only swept so
    // leftover frame-grab files cannot linger on the phone.
    private val legacyTempDir = File(appContext.cacheDir, "thumb-temp")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(ThumbnailLogic.MAX_CONCURRENT)
    private val preloadSemaphore =
        Semaphore(ThumbnailLogic.PRELOAD_MAX_CONCURRENT)
    // While a scan/download runs, on-screen fetches use one
    // slot instead of two, leaving the link to the scan.
    private val backgroundSemaphore = Semaphore(1)

    // v0.7.13: posters decode up to 720px (~1.5-3 MB each), so
    // the old fixed 24 MB held only a handful and returning to
    // Home re-decoded everything from disk (blank ~1s). Size
    // the cache to the device heap instead: 1/8 of max heap,
    // clamped 32-96 MB, so a full Home screen of featured +
    // grid posters stays decoded across tab switches.
    private val memoryKb = ThumbnailLogic.memoryCacheKb(
        Runtime.getRuntime().maxMemory()
    )

    private val memory = object : LruCache<String, Bitmap>(memoryKb) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val inFlight = mutableMapOf<String, Deferred<Bitmap?>>()
    /** Waiters per key, so a fetch nobody waits for can stop. */
    private val waiters = mutableMapOf<String, Int>()
    private val visibleWaiters = mutableMapOf<String, Int>()
    /** Keys whose remote fetch already started (bandwidth spent). */
    private val startedRemote = mutableSetOf<String>()
    private val failures = mutableMapOf<String, Pair<Int, Long>>()
    @Volatile
    private var preloadJob: Job? = null
    private var writesSinceTrim = 0
    private val lock = Any()
    private val cleanupLock = Any()

    @Volatile
    private var startupCleanupDone = false

    init {
        // First open repairs an old cache by itself: leftover
        // frame-grab temps are deleted, cached video-frame
        // thumbnails are cleared once (see below), and finished
        // posters are trimmed back to the cache budget.
        scope.launch { runCatching { ensureStartupCleanup() } }
    }

    /**
     * One-time sweep, safe to call from any IO thread. Fetches and
     * size reads wait for it, so it can never delete a temp file
     * belonging to a fetch from this session.
     */
    private fun ensureStartupCleanup() {
        if (startupCleanupDone) return
        synchronized(cleanupLock) {
            if (startupCleanupDone) return
            legacyTempDir.listFiles()?.forEach {
                runCatching { it.delete() }
            }
            runCatching { legacyTempDir.delete() }
            // One-time v0.6.2 upgrade clear: cached thumbnails
            // are hash-named JPEGs, so old video-frame covers
            // cannot be told apart from folder posters on disk.
            // Clearing the whole thumbnail cache once is the
            // only honest way to stop old frames showing; folder
            // posters simply refetch and cache again.
            val prefs = appContext.getSharedPreferences(
                PREFS_NAME, Context.MODE_PRIVATE
            )
            if (!prefs.getBoolean(KEY_POSTER_ONLY_CLEARED, false)) {
                cacheDir.listFiles()?.forEach {
                    runCatching { it.delete() }
                }
                prefs.edit()
                    .putBoolean(KEY_POSTER_ONLY_CLEARED, true)
                    .apply()
            }
            // Legacy builds put sparse .tmp files in cacheDir.
            cacheDir.listFiles()
                ?.filter { !ThumbnailLogic.isThumbnailCacheFile(it.name) }
                ?.forEach { runCatching { it.delete() } }
            trimDisk(keepName = null)
            startupCleanupDone = true
        }
    }

    /**
     * Folder-poster thumbnail for [entry], or null (disabled,
     * no folder poster, backing off, or fetch failed — the
     * placeholder shows). [servers] resolves the poster's
     * server for address + credentials.
     */
    suspend fun load(
        entry: MediaEntry,
        servers: List<Server>,
        preload: Boolean = false
    ): Bitmap? {
        if (!isEnabled()) return null
        // Poster only: no folder poster, no thumbnail. Never
        // fetch video data to make one.
        if (entry.poster == null) return null
        val key = ThumbnailLogic.cacheKey(entry)
        synchronized(lock) { memory.get(key) }?.let { return it }
        val deferred = synchronized(lock) {
            waiters[key] = (waiters[key] ?: 0) + 1
            if (!preload) {
                visibleWaiters[key] = (visibleWaiters[key] ?: 0) + 1
            }
            inFlight.getOrPut(key) {
                scope.async { fetch(entry, servers, key, preload) }
                    .also { created ->
                        created.invokeOnCompletion {
                            synchronized(lock) {
                                if (inFlight[key] === created) {
                                    inFlight.remove(key)
                                }
                                startedRemote.remove(key)
                            }
                        }
                    }
            }
        }
        var cancelled = false
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            cancelled = true
            throw e
        } finally {
            synchronized(lock) {
                if (!preload) {
                    val left = (visibleWaiters[key] ?: 1) - 1
                    if (left <= 0) visibleWaiters.remove(key)
                    else visibleWaiters[key] = left
                }
                val left = (waiters[key] ?: 1) - 1
                if (left <= 0) {
                    waiters.remove(key)
                    // Poster scrolled away (or preload superseded)
                    // and nobody else waits: cancel a fetch that
                    // has not started spending bandwidth yet,
                    // instead of letting a fast scroll queue
                    // hundreds of stale posters ahead of the ones
                    // now on screen. A fetch already downloading
                    // finishes into the cache; its bytes are spent.
                    if (cancelled && key !in startedRemote &&
                        !deferred.isCompleted
                    ) {
                        if (inFlight[key] === deferred) {
                            inFlight.remove(key)
                        }
                        deferred.cancel()
                    }
                } else {
                    waiters[key] = left
                }
            }
        }
    }

    /** True when only preload waiters want this key. */
    private fun isPreloadOnly(key: String, preload: Boolean): Boolean =
        preload && synchronized(lock) {
            (visibleWaiters[key] ?: 0) == 0
        }

    /**
     * Synchronous memory-cache lookup (v0.7.13). PosterImage
     * seeds its first frame from this, so a poster decoded
     * before a tab switch shows instantly on return instead
     * of flashing the dark placeholder while an async load
     * re-runs. Null means genuinely not decoded yet.
     */
    fun peek(entry: MediaEntry): Bitmap? {
        if (!isEnabled() || entry.poster == null) return null
        val key = ThumbnailLogic.cacheKey(entry)
        return synchronized(lock) { memory.get(key) }
    }

    /**
     * Warm the memory cache for titles about to be seen
     * (featured + first grid rows) in small batches, so
     * scrolling/auto-slide never waits on a decode. Already
     * cached entries are skipped; remote fetches still obey
     * the shared semaphore and busy/backoff rules in [load].
     */
    fun preload(entries: List<MediaEntry>, servers: List<Server>) {
        if (!isEnabled() || entries.isEmpty()) return
        val wanted = entries
            .filter { it.poster != null && peek(it) == null }
            .distinctBy { ThumbnailLogic.cacheKey(it) }
            .take(ThumbnailLogic.PRELOAD_LIMIT)
        if (wanted.isEmpty()) return
        // A newer preload list supersedes the old one: queued
        // warming for titles no longer near the top is dropped
        // (load() cancels fetches that have not started).
        preloadJob?.cancel()
        preloadJob = scope.launch {
            wanted.chunked(PRELOAD_BATCH).forEach { batch ->
                coroutineScope {
                    batch.map {
                        async { load(it, servers, preload = true) }
                    }.awaitAll()
                }
            }
        }
    }

    fun cacheSizeBytes(): Long {
        ensureStartupCleanup()
        val files = cacheDir.listFiles()?.map {
            ThumbnailLogic.CacheFile(
                name = it.name,
                sizeBytes = it.length(),
                lastUsedAt = it.lastModified()
            )
        }.orEmpty()
        return ThumbnailLogic.cacheSizeBytes(files)
    }

    fun clearCache() {
        preloadJob?.cancel()
        ensureStartupCleanup()
        synchronized(lock) {
            memory.evictAll()
            failures.clear()
        }
        cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
        legacyTempDir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    /** [recordFailure] false = skipped by throttling, not failed. */
    private class FetchOutcome(
        val bitmap: Bitmap?,
        val recordFailure: Boolean,
        /** False for a disk hit: never rewrite what we just read. */
        val cacheToDisk: Boolean = false
    )

    private suspend fun fetch(
        entry: MediaEntry,
        servers: List<Server>,
        key: String,
        preload: Boolean
    ): Bitmap? {
        val outcome = fetchOutcome(entry, servers, key, preload)
        val bitmap = outcome.bitmap
        if (bitmap == null) {
            if (outcome.recordFailure) {
                synchronized(lock) {
                    val count = (failures[key]?.first ?: 0) + 1
                    failures[key] = count to
                        (System.currentTimeMillis() +
                            ThumbnailLogic.failureBackoffMs(count))
                }
            }
            return null
        }
        synchronized(lock) {
            failures.remove(key)
            memory.put(key, bitmap)
        }
        if (outcome.cacheToDisk) writeDisk(key, bitmap)
        return bitmap
    }

    private suspend fun fetchOutcome(
        entry: MediaEntry,
        servers: List<Server>,
        key: String,
        preload: Boolean
    ): FetchOutcome {
        ensureStartupCleanup()
        // Disk first: no network, no semaphore, no busy check.
        // This is also all preload does while the network is
        // busy or the poster is known to be huge.
        readDisk(key)?.let { return FetchOutcome(it, false) }
        if (!isEnabled()) return FetchOutcome(null, false)
        synchronized(lock) {
            val failure = failures[key]
            if (failure != null &&
                System.currentTimeMillis() < failure.second
            ) {
                return FetchOutcome(null, false)
            }
        }
        if (isPreloadOnly(key, preload)) {
            // Warming never competes: not with playback, not
            // with a scan/download, not for a multi-MB poster,
            // and not when the fetch queue is already deep.
            // Skipped, not failed: no backoff is recorded, so
            // the poster loads normally once it is on screen.
            val posterBytes = entry.poster?.sizeBytes ?: 0
            val pending = synchronized(lock) { inFlight.size }
            if (isBusy() || isBackgroundBusy() ||
                !ThumbnailLogic.shouldPreloadRemote(posterBytes) ||
                pending > ThumbnailLogic.MAX_PENDING_FETCHES
            ) {
                return FetchOutcome(null, false)
            }
        } else {
            // On screen: wait (bounded) while playback uses the
            // network, instead of competing with the stream.
            var waitedMs = 0L
            while (isBusy() && waitedMs < MAX_BUSY_WAIT_MS) {
                delay(BUSY_POLL_MS)
                waitedMs += BUSY_POLL_MS
                if (!isEnabled()) return FetchOutcome(null, false)
            }
        }
        // Hard timeout: a hung fetch must never hold a permit
        // forever and starve every other cover. The abandoned
        // work is bounded by socket timeouts.
        suspend fun fetchTimed(): Bitmap? {
            synchronized(lock) { startedRemote.add(key) }
            val work = scope.async(Dispatchers.IO) {
                if (!isEnabled()) null else fetchRemote(entry, servers)
            }
            return kotlinx.coroutines.withTimeoutOrNull(
                FETCH_TIMEOUT_MS
            ) { work.await() }
        }
        // Circuit breaker: a server that just failed several
        // poster fetches in a row fails fast for a minute
        // instead of every queued poster waiting out its own
        // socket timeout. Disk hits above never reach here,
        // and playback/download never consult the breaker.
        val serverKey = entry.poster?.serverId?.toString()
        if (serverKey != null &&
            !breaker.tryAcquire(serverKey, System.currentTimeMillis())
        ) {
            return FetchOutcome(null, false)
        }
        val fetchStartedAt = System.currentTimeMillis()
        val bitmap = when {
            isPreloadOnly(key, preload) ->
                // At most one warming fetch, leaving a slot
                // free for an on-screen poster.
                preloadSemaphore.withPermit {
                    semaphore.withPermit { fetchTimed() }
                }
            isBackgroundBusy() ->
                // Scan/download running: covers still load,
                // one at a time, instead of two plus the scan.
                backgroundSemaphore.withPermit {
                    semaphore.withPermit { fetchTimed() }
                }
            else -> semaphore.withPermit { fetchTimed() }
        }
        if (serverKey != null) {
            if (bitmap != null) {
                breaker.onSuccess(serverKey)
                PerfLog.posterFetched(
                    System.currentTimeMillis() - fetchStartedAt
                )
            } else {
                breaker.onFailure(
                    serverKey, System.currentTimeMillis()
                )
            }
        }
        return FetchOutcome(
            bitmap,
            recordFailure = bitmap == null,
            cacheToDisk = bitmap != null
        )
    }

    private fun fetchRemote(
        entry: MediaEntry,
        servers: List<Server>
    ): Bitmap? {
        // Folder poster image from the server — the only
        // thumbnail source. No poster, no thumbnail.
        val poster = entry.poster ?: return null
        val server = servers.firstOrNull { it.id == poster.serverId }
            ?: return null
        val bytes = when (server.protocol) {
            ServerProtocol.FTP ->
                Ftp.fetchBytes(server, poster.path, MAX_POSTER_BYTES)
            ServerProtocol.HTTP, ServerProtocol.HTTPS ->
                HttpFiles.fetchBytes(
                    server, poster.path, MAX_POSTER_BYTES
                )
        }
        return bytes?.let {
            decodeDownscaled(
                it,
                ThumbnailLogic.posterMaxDimension(
                    Runtime.getRuntime().maxMemory()
                )
            )
        }
    }

    private fun decodeDownscaled(bytes: ByteArray, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >=
            maxDimension
        ) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
        }
        val bitmap = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size, options
        ) ?: return null
        return downscale(bitmap, maxDimension)
    }

    private fun downscale(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= maxDimension) return bitmap
        val scale = maxDimension.toFloat() / largest
        val scaled = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        )
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    private fun readDisk(key: String): Bitmap? {
        // v0.7.110 writes WebP; older JPEG entries stay
        // readable until LRU trim replaces them naturally.
        val file = File(cacheDir, "$key.webp")
            .takeIf { it.exists() }
            ?: File(cacheDir, "$key.jpg")
        if (!file.exists()) return null
        val bitmap = runCatching {
            BitmapFactory.decodeFile(file.absolutePath)
        }.getOrNull()
        if (bitmap == null) {
            runCatching { file.delete() }
            return null
        }
        // Touch for LRU trimming, at most once a day per file:
        // a metadata write on every poster read is pure flash
        // wear and I/O on the scroll path.
        val now = System.currentTimeMillis()
        if (ThumbnailLogic.shouldTouchCacheFile(
                file.lastModified(), now
            )
        ) {
            runCatching { file.setLastModified(now) }
        }
        return bitmap
    }

    private fun writeDisk(key: String, bitmap: Bitmap) {
        runCatching {
            cacheDir.mkdirs()
            val useWebP = PosterCacheFormat.useWebP(
                android.os.Build.VERSION.SDK_INT
            )
            var file = File(
                cacheDir,
                "$key." + PosterCacheFormat.extension(useWebP)
            )
            // Save at poster size only; the larger bitmap stays
            // in the memory cache for the current screen.
            val (width, height) = ThumbnailLogic.scaledDimensions(
                bitmap.width,
                bitmap.height
            )
            val saved = if (width == bitmap.width &&
                height == bitmap.height
            ) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, width, height, true)
            }
            // Write to a temp name, then rename: a crash or a
            // full disk mid-write must not leave a truncated
            // file that later reads as a corrupt cache entry.
            // Startup cleanup already sweeps leftover .tmp files.
            // A failed/empty encode is never cached blank:
            // WebP falls back to JPEG, and if that fails too
            // nothing is kept (the poster refetches next time).
            val temp = File(cacheDir, "$key.tmp")
            try {
                fun encode(webP: Boolean): Boolean {
                    val format = when {
                        webP &&
                            android.os.Build.VERSION.SDK_INT >= 30 ->
                            Bitmap.CompressFormat.WEBP_LOSSY
                        webP -> @Suppress("DEPRECATION")
                            Bitmap.CompressFormat.WEBP
                        else -> Bitmap.CompressFormat.JPEG
                    }
                    val quality = if (webP) {
                        PosterCacheFormat.WEBP_QUALITY
                    } else {
                        PosterCacheFormat.JPEG_QUALITY
                    }
                    val ok = FileOutputStream(temp).use { output ->
                        saved.compress(format, quality, output)
                    }
                    return ok && temp.length() > 0L
                }
                var encoded = encode(useWebP)
                if (!encoded && useWebP) {
                    file = File(cacheDir, "$key.jpg")
                    encoded = encode(false)
                }
                if (encoded) {
                    if (!temp.renameTo(file)) {
                        file.delete()
                        temp.renameTo(file)
                    }
                    // The other encoding of the same poster is
                    // now stale; keep exactly one cache file.
                    val stale = File(
                        cacheDir,
                        "$key." + PosterCacheFormat.extension(
                            !file.name.endsWith(".webp")
                        )
                    )
                    if (stale != file) {
                        runCatching { stale.delete() }
                    }
                }
            } finally {
                if (saved !== bitmap) saved.recycle()
                runCatching { temp.delete() }
            }
            // Trimming lists + sorts the whole cache folder;
            // doing it on every poster write is wasted I/O.
            // Every 16 writes is plenty (overshoot is ~1 MB).
            val shouldTrim = synchronized(lock) {
                writesSinceTrim++
                if (writesSinceTrim >= TRIM_EVERY_WRITES) {
                    writesSinceTrim = 0
                    true
                } else {
                    false
                }
            }
            if (shouldTrim) trimDisk(keepName = file.name)
        }
    }

    private fun trimDisk(keepName: String?) {
        val files = cacheDir.listFiles()
            ?.filter { ThumbnailLogic.isThumbnailCacheFile(it.name) }
            ?: return
        val selection = ThumbnailLogic.trimSelection(
            files = files.map {
                ThumbnailLogic.CacheFile(
                    name = it.name,
                    sizeBytes = it.length(),
                    lastUsedAt = it.lastModified()
                )
            },
            maxBytes = ThumbnailLogic.MAX_CACHE_BYTES,
            keepName = keepName
        )
        for (name in selection) {
            runCatching { File(cacheDir, name).delete() }
        }
    }

    private companion object {
        const val MAX_DIMENSION = 720
        const val MAX_POSTER_BYTES = 8 * 1024 * 1024
        const val FETCH_TIMEOUT_MS = 45_000L
        const val PRELOAD_BATCH = 2
        const val TRIM_EVERY_WRITES = 16
        const val BUSY_POLL_MS = 1_500L
        const val MAX_BUSY_WAIT_MS = 30_000L
        const val PREFS_NAME = "thumbnail_loader"
        const val KEY_POSTER_ONLY_CLEARED = "poster_only_cleared_v062"
    }
}
