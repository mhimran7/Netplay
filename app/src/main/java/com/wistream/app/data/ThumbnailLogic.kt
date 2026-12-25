package com.wistream.app.data

import java.security.MessageDigest

/**
 * Pure thumbnail decisions (poster detection, poster-to-title
 * matching, cache keys, cache trimming, failure backoff). No Android dependencies, so all of it is covered
 * by plain JVM unit tests. The Android side (fetching, decoding,
 * caching bitmaps) lives in ThumbnailLoader.
 */

/** A poster image found on a server during a scan. */
data class PosterRef(
    val serverId: Long,
    val path: String,
    /** Folder containing the poster, as stored (URL-encoded). */
    val dirPath: String,
    /** Lower is better: poster < folder < cover < backdrop < fanart. */
    val rank: Int,
    val sizeBytes: Long = 0
)

object PosterNames {

    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp")

    private val stemRanks = mapOf(
        "poster" to 0,
        "folder" to 1,
        "cover" to 2,
        "backdrop" to 3,
        "fanart" to 4,
        "thumb" to 5,
        "thumbnail" to 5
    )

    /** Any other image in a single-title folder (e.g. a_AL_.jpg). */
    const val GENERIC_RANK = 9

    /** Below this an image is an icon/spacer, not a poster. */
    const val MIN_POSTER_BYTES = 10L * 1024

    fun isImage(fileName: String): Boolean =
        FilenameParser.extensionOf(
            CrawlNames.decodeSegment(fileName)
        ) in imageExtensions

    /**
     * Rank of an image file name, or null when not an image.
     * Named posters (poster/folder/cover/...) rank first; any
     * other image (a_AL_.jpg, scene1.jpg) is a generic candidate
     * that PosterMatching only attaches inside a folder belonging
     * to one title/show, or when its name matches the title.
     */
    fun rankOf(fileName: String): Int? {
        val decoded = CrawlNames.decodeSegment(fileName)
        if (FilenameParser.extensionOf(decoded) !in imageExtensions) {
            return null
        }
        val stem = FilenameParser.stemOf(decoded).lowercase().trim()
        stemRanks[stem]?.let { return it }
        for ((name, rank) in stemRanks) {
            if (stem.endsWith("-$name") || stem.endsWith("_$name") ||
                stem.endsWith(" $name")
            ) {
                return rank
            }
        }
        return GENERIC_RANK
    }

    fun isPoster(fileName: String): Boolean = rankOf(fileName) != null

    /** Image worth storing as a poster candidate during a scan. */
    fun isPosterCandidate(path: String, sizeBytes: Long): Boolean {
        if (!isImage(path.substringAfterLast('/'))) return false
        if (sizeBytes in 1 until MIN_POSTER_BYTES) return false
        val dirs = path.split('/').dropLast(1).map {
            CrawlNames.decodeSegment(it).lowercase()
        }
        return dirs.none {
            it in setOf("thumbs", ".thumbs", "thumbnails",
                "screenshots", "sample", "samples", "extras")
        }
    }

    /** Normalized stem/title for category-folder name matching. */
    fun normalizedName(value: String): String =
        CrawlNames.decodeSegment(value).lowercase()
            .replace(Regex("[^a-z0-9]"), "")

}

object PosterMatching {

    /** One title's candidate folders on one server. */
    data class Candidate(
        val entryId: Long,
        /** Series key for episodes, media key for movies. */
        val titleKey: String,
        val serverId: Long,
        /** Source folder (distance 0) and its parent (distance 1). */
        val dirs: List<String>,
        val title: String = ""
    )

    fun candidateDirsOf(sourcePath: String): List<String> {
        val dir = sourcePath.substringBeforeLast('/', "")
        val parent = dir.substringBeforeLast('/', "")
        return if (parent == dir) listOf(dir) else listOf(dir, parent)
    }

    /**
     * Assign posters to entries. A poster only attaches when every
     * title that could claim its folder is the same title: a
     * "poster.jpg" sitting in a category folder full of different
     * movies belongs to none of them, while a series-root poster
     * claimed by many episodes of one series attaches to all of
     * them. Closer folders beat parent folders; lower rank wins
     * inside one folder.
     */
    fun assign(
        candidates: List<Candidate>,
        posters: List<PosterRef>
    ): Map<Long, PosterRef> {
        if (candidates.isEmpty() || posters.isEmpty()) return emptyMap()
        // (serverId, dir) -> titleKey -> title
        val claimants = mutableMapOf<
            Pair<Long, String>, MutableMap<String, String>>()
        for (candidate in candidates) {
            for (dir in candidate.dirs) {
                claimants.getOrPut(candidate.serverId to dir) {
                    mutableMapOf()
                }[candidate.titleKey] = candidate.title
            }
        }
        val byDir = posters.groupBy { it.serverId to it.dirPath }
        val result = mutableMapOf<Long, PosterRef>()
        for (candidate in candidates) {
            var best: PosterRef? = null
            var bestDistance = Int.MAX_VALUE
            candidate.dirs.forEachIndexed { distance, dir ->
                val titles = claimants[candidate.serverId to dir]
                    ?: return@forEachIndexed
                val options = byDir[candidate.serverId to dir]
                    .orEmpty().filter { poster ->
                    // Single-title folder: any image is its poster.
                    // Shared/category folder: only an image whose
                    // name matches this title (and no other title).
                    titles.size == 1 || run {
                        val stem = PosterNames.normalizedName(
                            FilenameParser.stemOf(
                                poster.path.substringAfterLast('/')
                            )
                        )
                        stem.isNotEmpty() &&
                            stem == PosterNames.normalizedName(
                                candidate.title
                            ) && titles.values.count {
                                PosterNames.normalizedName(it) == stem
                            } == 1
                    }
                }
                // Named poster first, then largest image, then
                // the closer folder.
                val chosen = options.minWithOrNull(
                    compareBy<PosterRef> { it.rank }
                        .thenByDescending { it.sizeBytes }
                )
                if (chosen != null && (best == null ||
                        chosen.rank < best!!.rank ||
                        (chosen.rank == best!!.rank &&
                            (chosen.sizeBytes > best!!.sizeBytes ||
                                (chosen.sizeBytes == best!!.sizeBytes &&
                                    distance < bestDistance))))
                ) {
                    best = chosen
                    bestDistance = distance
                }
            }
            best?.let { result[candidate.entryId] = it }
        }
        return result
    }
}

object ThumbnailLogic {

    /**
     * Disk cache budget for thumbnails. 120 MB (was 60): on a
     * slow connection a refetch costs far more than the storage,
     * and saved posters are only ~40-80 KB each, so this holds
     * well over a thousand covers. Still capped, still clearable
     * in Settings, and Android may purge cacheDir under pressure.
     */
    const val MAX_CACHE_BYTES = 120L * 1024 * 1024

    /**
     * Memory-cache budget in KB for decoded posters; see
     * [memoryCacheKb]. Returning to Home must not re-decode
     * from disk and flash blank (v0.7.13).
     */
    /** Poster decode cap by heap: low-end phones decode
     *  smaller posters (less RAM/GC jank). v0.7.107: 720 ->
     *  540. A grid card is ~110dp (~330px) wide, so a 480x720
     *  bitmap (~1.4 MB) was over twice the display size; the
     *  memory cache held so few that scrolling evicted posters
     *  already seen and every pass re-decoded/reloaded them.
     *  360x540 (~0.78 MB) matches the disk cache size and the
     *  card, and roughly doubles how many stay decoded. */
    fun posterMaxDimension(maxHeapBytes: Long): Int =
        if (maxHeapBytes < 256L * 1024 * 1024) 480 else 540

    /** v0.7.107: 1/4 of heap clamped 48-160 MB (was 1/8,
     *  32-96). With 360x540 posters a flagship heap now keeps
     *  well over a hundred decoded, so a Home scroll pass
     *  never evicts a poster the user just saw. */
    fun memoryCacheKb(maxMemoryBytes: Long): Int =
        ((maxMemoryBytes / 4) / 1024).toInt()
            .coerceIn(48 * 1024, 160 * 1024)

    /** Saved poster bounds; on-screen bitmaps may stay larger. */
    const val MAX_DISK_WIDTH = 360
    const val MAX_DISK_HEIGHT = 540

    /** Only finished JPEGs are thumbnail cache; temp files are not. */
    fun isThumbnailCacheFile(name: String): Boolean =
        name.endsWith(".jpg", ignoreCase = true) ||
            name.endsWith(".webp", ignoreCase = true)

    /** Honest cache size: finished posters only, never temps. */
    fun cacheSizeBytes(files: List<CacheFile>): Long =
        files.filter { isThumbnailCacheFile(it.name) }
            .sumOf { it.sizeBytes }

    /**
     * Dimensions fitting [maxWidth] x [maxHeight] without
     * upscaling or distorting the aspect ratio.
     */
    fun scaledDimensions(
        width: Int,
        height: Int,
        maxWidth: Int = MAX_DISK_WIDTH,
        maxHeight: Int = MAX_DISK_HEIGHT
    ): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 1 to 1
        if (width <= maxWidth && height <= maxHeight) {
            return width to height
        }
        val scale = minOf(
            maxWidth.toDouble() / width,
            maxHeight.toDouble() / height
        )
        return (width * scale).toInt().coerceAtLeast(1) to
            (height * scale).toInt().coerceAtLeast(1)
    }

    /** At most this many thumbnail fetches at once.
     *  v0.7.107: 2 -> 6. Two at a time made a screenful of
     *  posters queue for many seconds on a slow link (the
     *  generated placeholder showed while scrolling); posters
     *  are small files and the server is local, so six in
     *  parallel fills a screen quickly. Scan/download still
     *  throttle on-screen fetches to one (loader), and
     *  playback still pauses them. */
    const val MAX_CONCURRENT = 6

    /**
     * Preload (off-screen warming) may use at most this many of
     * the [MAX_CONCURRENT] slots, so a poster actually on screen
     * always has a slot free and never queues behind warming.
     */
    const val PRELOAD_MAX_CONCURRENT = 2

    /** Titles warmed per preload call (featured + first rows). */
    const val PRELOAD_LIMIT = 36

    /**
     * Known poster size above which preload skips the remote
     * fetch (disk/memory warming still happens). A multi-MB
     * poster is only worth its bandwidth when it is on screen;
     * unknown size (0, older index rows) is allowed.
     */
    const val PRELOAD_MAX_POSTER_BYTES = 1_500_000L

    fun shouldPreloadRemote(posterSizeBytes: Long): Boolean =
        posterSizeBytes <= 0 ||
            posterSizeBytes <= PRELOAD_MAX_POSTER_BYTES

    /**
     * Beyond this many fetches already in flight/queued, new
     * preload work is dropped instead of piling onto a slow
     * link. On-screen loads are never dropped by this.
     */
    const val MAX_PENDING_FETCHES = 60

    /** LRU touch at most this often per cached file. */
    const val CACHE_TOUCH_INTERVAL_MS = 24L * 60 * 60 * 1000

    fun shouldTouchCacheFile(lastUsedAt: Long, now: Long): Boolean =
        now - lastUsedAt >= CACHE_TOUCH_INTERVAL_MS

    /**
     * Stable cache identity for one title's folder poster.
     * Includes the poster path, so a rescan that finds a
     * different poster does not serve the old image forever.
     * Titles without a poster never reach the cache (the loader
     * returns null and the placeholder shows).
     */
    // v0.7.107: memoised — cacheKey runs on every card
    // composition during scroll (peek), and a SHA-256 plus
    // hex formatting per card per pass is pure jank. The
    // mapping is deterministic, so caching it is exact.
    private val keyCache =
        java.util.concurrent.ConcurrentHashMap<String, String>()

    fun cacheKey(entry: MediaEntry): String {
        val basis = entry.poster?.let {
            "poster|${it.serverId}|${it.path}"
        } ?: "none|${entry.mediaKey}"
        val identity = "${entry.mediaKey}|$basis"
        keyCache[identity]?.let { return it }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
        val key = digest.joinToString("") { "%02x".format(it) }
        if (keyCache.size > 8192) keyCache.clear()
        keyCache[identity] = key
        return key
    }

    /** One cached file for trim decisions. */
    data class CacheFile(
        val name: String,
        val sizeBytes: Long,
        val lastUsedAt: Long
    )

    /**
     * Names to delete so the cache fits [maxBytes], oldest-used
     * first. The just-written file ([keepName]) is never deleted.
     */
    fun trimSelection(
        files: List<CacheFile>,
        maxBytes: Long,
        keepName: String? = null
    ): List<String> {
        val thumbnails = files.filter { isThumbnailCacheFile(it.name) }
        var total = thumbnails.sumOf { it.sizeBytes }
        if (total <= maxBytes) return emptyList()
        val delete = mutableListOf<String>()
        for (file in thumbnails.sortedBy { it.lastUsedAt }) {
            if (total <= maxBytes) break
            if (file.name == keepName) continue
            delete.add(file.name)
            total -= file.sizeBytes
        }
        return delete
    }

    /**
     * How long to wait before retrying a failed thumbnail:
     * 15 s, 1 min, 5 min, then 30 min. Transient failures (scan
     * still running, server busy) recover quickly; a broken
     * server is still not hammered on every scroll. In-memory
     * only — never persisted across restarts.
     */
    fun failureBackoffMs(failureCount: Int): Long = when {
        failureCount <= 1 -> 15_000
        failureCount == 2 -> 60_000
        failureCount == 3 -> 5 * 60_000
        else -> 30 * 60_000
    }

    /** UI retry delay while a cover stays on screen, or null to stop. */
    fun uiRetryDelayMs(attempt: Int): Long? = when (attempt) {
        0 -> 16_000
        1 -> 35_000
        2 -> 70_000
        else -> null
    }
}
