package com.wistream.app.data

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Pure crawl scheduling shared by the HTTP and FTP crawlers.
 *
 * Why not plain breadth-first: on a big library the series tree is
 * category -> letter-range -> thousands of series folders -> Season
 * folders -> episode files. Breadth-first visits every series folder
 * before the first Season folder, so a folder safety cap is exhausted
 * before a single episode is seen and the scan reports zero series.
 * This planner instead:
 *  - round-robins across top-level categories, so one huge movie
 *    category cannot starve the TV category (series-looking
 *    categories get double turns);
 *  - inside a category, Season folders and series-looking folders
 *    jump the queue, so episodes are reached early instead of after
 *    every sibling title folder.
 * Entries stream through in batches; only the folder queue and the
 * distinct-title key sets are held in memory.
 */

object CrawlLimits {
    const val MAX_DEPTH = 10
    const val MAX_DIRS = 20_000
    const val MAX_FILES = 200_000
    const val BATCH_SIZE = 200
}

/** One folder waiting to be listed. [path] stays as the server gave it. */
data class CrawlDir(
    val path: String,
    val depth: Int,
    val category: String,
    val priority: Int
)

/** One entry of a folder listing, protocol-neutral. */
data class CrawlEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long
)

/**
 * What a previous scan already indexed on this server, preloaded
 * before a rescan so unchanged files are verified by path+size
 * only: no filename parsing, no database upsert. Only new or
 * size-changed files are parsed and written.
 */
data class KnownVideo(
    val sizeBytes: Long,
    val mediaKey: String,
    val seriesKey: String?,
    val isEpisode: Boolean
)

data class KnownFiles(
    val videos: Map<String, KnownVideo> = emptyMap(),
    val subtitles: Set<String> = emptySet(),
    val posters: Set<String> = emptySet()
) {
    /**
     * True when [path] is already indexed at the same size. A
     * listing that reports no size (0) cannot prove a change, so
     * a known path still verifies; a known size of 0 with a real
     * listed size is an update worth writing.
     */
    fun unchangedVideo(path: String, sizeBytes: Long): KnownVideo? {
        val known = videos[path] ?: return null
        return if (sizeBytes == 0L || known.sizeBytes == sizeBytes) {
            known
        } else {
            null
        }
    }

    companion object {
        val EMPTY = KnownFiles()
    }
}

data class CrawlOutcome(
    val videoCount: Int,
    val movieCount: Int,
    val seriesCount: Int,
    val dirsVisited: Int,
    val filesSeen: Int,
    /** Files already indexed, verified by path+size only. */
    val verifiedCount: Int = 0,
    /** New or size-changed files sent for parsing/insert. */
    val newCount: Int = 0,
    /** Every path seen, for vanished-file removal after a
     *  complete scan (verified files never reach onBatch). */
    val seenVideoPaths: Set<String> = emptySet(),
    val seenSubtitlePaths: Set<String> = emptySet(),
    val seenPosterPaths: Set<String> = emptySet(),
    /** True when a cap or unreadable folders cut the scan short. */
    val incomplete: Boolean,
    /** Plain-language reason when [incomplete], else null. */
    val incompleteReason: String?,
    val paused: Boolean = false,
    val cancelled: Boolean = false,
    val checkpoint: ScanCheckpoint? = null
)

enum class ScanControl { CONTINUE, PAUSE, CANCEL }

/** Persisted crawl state so a paused scan resumes remaining folders. */
data class ScanCheckpoint(
    val pending: List<CrawlDir> = emptyList(),
    val visited: Set<String> = emptySet(),
    val movieKeys: Set<String> = emptySet(),
    val seriesKeys: Set<String> = emptySet(),
    val seenVideos: Set<String> = emptySet(),
    val seenSubtitles: Set<String> = emptySet(),
    val seenPosters: Set<String> = emptySet(),
    val videoCount: Int = 0, val verifiedCount: Int = 0,
    val newCount: Int = 0, val totalFiles: Int = 0,
    val dirsVisited: Int = 0, val unreadableDirs: Int = 0,
    val depthLimitedDirs: Int = 0
) {
    fun encode(): String {
        fun e(v: String) = URLEncoder.encode(v, "UTF-8")
        val b = StringBuilder("v1\n")
        b.append("counts\t$videoCount\t$verifiedCount\t$newCount\t$totalFiles\t$dirsVisited\t$unreadableDirs\t$depthLimitedDirs\n")
        pending.forEach { b.append("p\t${it.depth}\t${e(it.path)}\n") }
        visited.forEach { b.append("v\t${e(it)}\n") }
        movieKeys.forEach { b.append("m\t${e(it)}\n") }
        seriesKeys.forEach { b.append("s\t${e(it)}\n") }
        seenVideos.forEach { b.append("V\t${e(it)}\n") }
        seenSubtitles.forEach { b.append("S\t${e(it)}\n") }
        seenPosters.forEach { b.append("P\t${e(it)}\n") }
        return b.toString()
    }
    companion object {
        fun decode(text: String): ScanCheckpoint? = try {
            val lines = text.lines()
            if (lines.firstOrNull() != "v1") null else {
                fun d(v: String) = URLDecoder.decode(v, "UTF-8")
                val pending = mutableListOf<CrawlDir>()
                val visited = mutableSetOf<String>(); val movies = mutableSetOf<String>()
                val series = mutableSetOf<String>(); val videos = mutableSetOf<String>()
                val subs = mutableSetOf<String>(); val posters = mutableSetOf<String>()
                var c = IntArray(7)
                lines.drop(1).forEach { line ->
                    val parts = line.split("\t")
                    when (parts.firstOrNull()) {
                        "counts" -> c = parts.drop(1).map { it.toInt() }.toIntArray()
                        "p" -> pending.add(CrawlDir(d(parts[2]), parts[1].toInt(), "", 0))
                        "v" -> visited.add(d(parts[1])); "m" -> movies.add(d(parts[1]))
                        "s" -> series.add(d(parts[1])); "V" -> videos.add(d(parts[1]))
                        "S" -> subs.add(d(parts[1])); "P" -> posters.add(d(parts[1]))
                    }
                }
                ScanCheckpoint(pending, visited, movies, series, videos, subs, posters,
                    c[0], c[1], c[2], c[3], c[4], c[5], c[6])
            }
        } catch (_: Exception) { null }
    }
}

object CrawlNames {

    // "Season 1", "Season 01 (2020)", "Season 1 720p Complete",
    // "S01", "S01 720p", UK-style "Series 1". A digit must follow
    // the word, so title folders like "Season of the Witch"
    // never match.
    private val seasonFolderRegex = Regex(
        """(?i)^(?:season|series)[ ._-]*(\d{1,2})(?:[ ._-].*)?$""" +
            """|^s(\d{1,2})(?:[ ._-]+(?:720p|1080p|480p|2160p|4k|complete|hd))?$"""
    )

    /** Percent-decode one path segment for display/matching. */
    fun decodeSegment(segment: String): String = try {
        URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8")
    } catch (_: Exception) {
        segment
    }

    /** Decoded folder names of a path, outermost first. */
    fun folderNamesOf(path: String): List<String> =
        path.split('/').filter { it.isNotEmpty() }.map { decodeSegment(it) }

    fun seasonOfFolder(name: String): Int? {
        val match = seasonFolderRegex.find(name.trim()) ?: return null
        return (match.groupValues[1].ifEmpty { match.groupValues[2] })
            .toIntOrNull()
    }

    fun isSeasonFolder(name: String): Boolean = seasonOfFolder(name) != null

    /**
     * Folder names that mark a series tree: category names like
     * "TV-WEB-Series", letter ranges like "TV Series ◆ M — R", and
     * title folders like "Harbor Lights (TV Series 2011–2019)".
     */
    fun isSeriesLikeName(name: String): Boolean {
        val lower = name.lowercase()
            .replace(Regex("""[^a-z0-9]+"""), " ")
        val n = lower.trim().replace(Regex("""\s+"""), " ")
        return n.contains("tv series") ||
            n.contains("tv mini series") ||
            n.contains("web series") ||
            n.contains("webseries") ||
            n.contains("tv web") ||
            n == "series" ||
            n == "tv shows" || n == "tv show" ||
            n.contains(" series ") ||
            n.endsWith(" series")
    }

    fun isSeriesLikePath(path: String): Boolean =
        folderNamesOf(path).any { isSeriesLikeName(it) || isSeasonFolder(it) }

    /**
     * Queue priority inside one category. Season folders first (they
     * hold the episode files), then series title folders, then
     * anything else in a series tree, then deeper folders before
     * shallow group folders so title folders are reached promptly.
     */
    fun priorityOf(path: String, depth: Int): Int {
        val names = folderNamesOf(path)
        val last = names.lastOrNull().orEmpty()
        return when {
            isSeasonFolder(last) -> 100
            isSeriesLikeName(last) -> 80
            names.any { isSeriesLikeName(it) } -> 60 + depth
            else -> depth
        }
    }
}

/**
 * Round-robin folder queue across top-level categories. The root
 * folder is its own category and is always served first.
 */
class FairCrawlQueue(private val basePath: String) {

    private val buckets = LinkedHashMap<String, ArrayDeque<CrawlDir>>()
    private val order = mutableListOf<String>()
    private var cursor = 0
    private var turnsLeftInCategory = 0

    val isNotEmpty: Boolean get() = buckets.values.any { it.isNotEmpty() }

    /** Folders discovered so far and still waiting to be listed.
     *  Grows as new subfolders are found, so it is a live queue
     *  size, never a total (the total is unknown until the end). */
    val pendingCount: Int get() = buckets.values.sumOf { it.size }

    /** Top-level category of [path] relative to the crawl base. */
    fun categoryOf(path: String): String {
        val base = basePath.trimEnd('/')
        val relative = when {
            base.isEmpty() || base == "/" -> path
            path == base -> return ""
            path.startsWith("$base/") -> path.substring(base.length)
            else -> path
        }
        val first = relative.split('/').firstOrNull { it.isNotEmpty() }
            ?: return ""
        return CrawlNames.decodeSegment(first)
    }

    fun offer(path: String, depth: Int) {
        val category = if (depth == 0) "" else categoryOf(path)
        val dir = CrawlDir(
            path = path,
            depth = depth,
            category = category,
            priority = CrawlNames.priorityOf(path, depth)
        )
        val bucket = buckets.getOrPut(category) {
            // Series-looking categories are served before plain ones
            // in each round; the root always goes first.
            val insertAt = when {
                category.isEmpty() -> 0
                CrawlNames.isSeriesLikeName(category) ->
                    order.indexOfFirst {
                        it.isNotEmpty() && !CrawlNames.isSeriesLikeName(it)
                    }.let { if (it < 0) order.size else it }
                else -> order.size
            }
            order.add(insertAt, category)
            ArrayDeque()
        }
        // Insert by priority, stable for equal priority (FIFO), so a
        // Season folder found inside a series folder is listed next
        // in its category instead of after every sibling title.
        var index = bucket.size
        while (index > 0 && bucket[index - 1].priority < dir.priority) {
            index--
        }
        bucket.add(index, dir)
    }

    fun snapshot(): List<CrawlDir> =
        order.flatMap { buckets[it].orEmpty() }

    fun poll(): CrawlDir? {
        if (order.isEmpty()) return null
        var guard = order.size + 1
        while (guard-- > 0) {
            if (cursor >= order.size) cursor = 0
            val category = order[cursor]
            val bucket = buckets[category]
            if (bucket.isNullOrEmpty()) {
                cursor++
                turnsLeftInCategory = 0
                continue
            }
            if (turnsLeftInCategory <= 0) {
                turnsLeftInCategory =
                    if (CrawlNames.isSeriesLikeName(category)) 2 else 1
            }
            val dir = bucket.removeFirst()
            turnsLeftInCategory--
            if (bucket.isEmpty() || turnsLeftInCategory <= 0) {
                cursor++
                turnsLeftInCategory = 0
            }
            return dir
        }
        return null
    }
}

/**
 * Live scan counts for the server card. Counts come FIRST: the old
 * text put a long folder path before the numbers, so the card's
 * two-line ellipsis cut the counts off and scanning looked like
 * nothing was happening. No percentage/total is shown because the
 * folder total is only known when the crawl ends; "waiting" is the
 * folders discovered so far that are still in the queue.
 */
object ScanProgressText {

    fun format(
        videosFound: Int,
        foldersScanned: Int,
        foldersWaiting: Int,
        movies: Int,
        series: Int,
        newFiles: Int,
        verifiedFiles: Int,
        currentFolder: String
    ): String {
        fun n(value: Int): String =
            "%,d".format(java.util.Locale.US, value)
        val parts = mutableListOf(
            "${n(videosFound)} videos found",
            "${n(foldersScanned)} folders scanned",
            "${n(foldersWaiting)} waiting",
            "${n(movies)} movies",
            "${n(series)} series",
            "${n(newFiles)} new"
        )
        if (verifiedFiles > 0) {
            parts.add("${n(verifiedFiles)} verified")
        }
        val folder = currentFolder.trim()
        if (folder.isNotEmpty()) {
            parts.add(
                if (folder.length > 28) {
                    folder.take(27).trimEnd() + "\u2026"
                } else {
                    folder
                }
            )
        }
        return parts.joinToString(" \u00b7 ")
    }
}

/**
 * Emits at most one progress update per [intervalMs] so a fast
 * crawl does not recompose the server card for every folder.
 * The first update always goes through.
 */
class ScanProgressThrottle(
    private val intervalMs: Long = 300
) {
    private var lastEmitMs: Long? = null

    fun shouldEmit(nowMs: Long): Boolean {
        val last = lastEmitMs
        if (last == null || nowMs - last >= intervalMs) {
            lastEmitMs = nowMs
            return true
        }
        return false
    }
}

object CrawlTraversal {

    /**
     * Walk a folder tree. [fetch] lists one folder (null = unreadable
     * folder, counted and skipped; throwing at depth 0 aborts).
     * [normalizeDir] canonicalizes folder paths for the visited set.
     * Files stream to [onBatch]; progress names the category/folder
     * and the movie/series counts found so far.
     */
    fun traverse(
        basePath: String,
        normalizeDir: (String) -> String,
        fetch: (CrawlDir) -> List<CrawlEntry>?,
        onProgress: (String) -> Unit,
        onBatch: (List<CrawledFile>) -> Unit,
        known: KnownFiles = KnownFiles.EMPTY,
        /** Last fetch failure message, for the unreadable
         *  folder report (first failed folder + reason). */
        fetchFailureReason: () -> String? = { null },
        nowMs: () -> Long = { System.currentTimeMillis() },
        resume: ScanCheckpoint? = null,
        control: () -> ScanControl = { ScanControl.CONTINUE },
        onCheckpoint: (ScanCheckpoint) -> Unit = {}
    ): CrawlOutcome {
        val queue = FairCrawlQueue(basePath)
        val visited = mutableSetOf<String>()
        val base = normalizeDir(basePath)
        if (resume != null && resume.pending.isNotEmpty()) {
            visited.addAll(resume.visited)
            resume.pending.forEach { queue.offer(it.path, it.depth) }
        } else {
            visited.add(base)
            queue.offer(base, 0)
        }

        val batch = mutableListOf<CrawledFile>()
        val movieKeys = (resume?.movieKeys ?: emptySet()).toMutableSet()
        val seriesKeys = (resume?.seriesKeys ?: emptySet()).toMutableSet()
        var videoCount = resume?.videoCount ?: 0
        var verifiedCount = resume?.verifiedCount ?: 0
        var newCount = resume?.newCount ?: 0
        val seenVideos = (resume?.seenVideos ?: emptySet()).toMutableSet()
        val seenSubtitles = (resume?.seenSubtitles ?: emptySet()).toMutableSet()
        val seenPosters = (resume?.seenPosters ?: emptySet()).toMutableSet()
        var totalFiles = resume?.totalFiles ?: 0
        var dirsVisited = resume?.dirsVisited ?: 0
        var unreadableDirs = resume?.unreadableDirs ?: 0
        var firstUnreadable: String? = null
        var depthLimitedDirs = resume?.depthLimitedDirs ?: 0
        var stopControl: ScanControl? = null
        fun checkpoint() = ScanCheckpoint(
            queue.snapshot(), visited.toSet(), movieKeys.toSet(),
            seriesKeys.toSet(), seenVideos.toSet(),
            seenSubtitles.toSet(), seenPosters.toSet(), videoCount,
            verifiedCount, newCount, totalFiles, dirsVisited,
            unreadableDirs, depthLimitedDirs
        )
        var capReason: String? = null
        val progressThrottle = ScanProgressThrottle()

        // Counts first, current folder short at the end; emitted
        // after a folder is processed so its files are included,
        // throttled so the card does not recompose per folder.
        fun emitProgress(dir: CrawlDir) {
            if (!progressThrottle.shouldEmit(nowMs())) return
            onProgress(
                ScanProgressText.format(
                    videosFound = videoCount,
                    foldersScanned = dirsVisited,
                    foldersWaiting = queue.pendingCount,
                    movies = movieKeys.size,
                    series = seriesKeys.size,
                    newFiles = newCount,
                    verifiedFiles = verifiedCount,
                    currentFolder = CrawlNames.folderNamesOf(dir.path)
                        .lastOrNull().orEmpty()
                )
            )
        }

        while (queue.isNotEmpty) {
            val ctl = control()
            if (ctl != ScanControl.CONTINUE) { stopControl = ctl; break }
            if (dirsVisited >= CrawlLimits.MAX_DIRS) {
                capReason = "Scan incomplete: stopped at the safety " +
                    "limit of ${CrawlLimits.MAX_DIRS} folders. " +
                    "Rescan to continue from the indexed library, or " +
                    "add a narrower folder as its own server."
                break
            }
            val dir = queue.poll() ?: break
            dirsVisited++
            val entries = try {
                fetch(dir)
            } catch (e: Exception) {
                if (dir.depth == 0) throw e
                null
            }
            if (entries == null) {
                unreadableDirs++
                if (firstUnreadable == null) {
                    val name = CrawlNames.folderNamesOf(dir.path)
                        .lastOrNull() ?: dir.path
                    val reason = fetchFailureReason()
                        ?.let { message ->
                            Regex("""code (\d{3})""")
                                .find(message)?.let {
                                    "HTTP " + it.groupValues[1]
                                } ?: message.take(90)
                        }
                    firstUnreadable = if (reason.isNullOrBlank()) {
                        "\"$name\""
                    } else {
                        "\"$name\" ($reason)"
                    }
                }
                emitProgress(dir)
                continue
            }
            for (entry in entries) {
                if (entry.isDirectory) {
                    val dirPath = normalizeDir(entry.path)
                    if (dir.depth >= CrawlLimits.MAX_DEPTH) {
                        depthLimitedDirs++
                    } else if (visited.add(dirPath)) {
                        queue.offer(dirPath, dir.depth + 1)
                    }
                } else {
                    totalFiles++
                    if (totalFiles > CrawlLimits.MAX_FILES) {
                        capReason = "Scan incomplete: stopped at the " +
                            "safety limit of ${CrawlLimits.MAX_FILES} " +
                            "files. Add a narrower folder as its own " +
                            "server to index the rest."
                        break
                    }
                    when {
                        FilenameParser.isVideo(entry.name) -> {
                            videoCount++
                            seenVideos.add(entry.path)
                            val unchanged = known.unchangedVideo(
                                entry.path, entry.sizeBytes
                            )
                            if (unchanged != null) {
                                // Verified only: no parsing, no
                                // database write. Keys come from
                                // the preloaded index.
                                verifiedCount++
                                if (unchanged.isEpisode) {
                                    unchanged.seriesKey?.let {
                                        seriesKeys.add(it)
                                    }
                                } else {
                                    movieKeys.add(unchanged.mediaKey)
                                }
                            } else {
                                newCount++
                                val parsed = FilenameParser.parse(
                                    entry.name,
                                    CrawlNames.folderNamesOf(
                                        entry.path
                                            .substringBeforeLast('/', "")
                                    )
                                )
                                if (parsed.type == MediaType.EPISODE) {
                                    parsed.seriesKey?.let {
                                        seriesKeys.add(it)
                                    }
                                } else {
                                    movieKeys.add(parsed.mediaKey)
                                }
                                batch.add(
                                    CrawledFile(
                                        entry.path, entry.name,
                                        entry.sizeBytes, false
                                    )
                                )
                            }
                        }
                        FilenameParser.isSubtitle(entry.name) -> {
                            seenSubtitles.add(entry.path)
                            if (entry.path in known.subtitles) {
                                verifiedCount++
                            } else {
                                newCount++
                                batch.add(
                                    CrawledFile(
                                        entry.path, entry.name,
                                        entry.sizeBytes, true
                                    )
                                )
                            }
                        }
                        PosterNames.isPosterCandidate(entry.path, entry.sizeBytes) -> {
                            seenPosters.add(entry.path)
                            if (entry.path in known.posters) {
                                verifiedCount++
                            } else {
                                newCount++
                                batch.add(
                                    CrawledFile(
                                        entry.path, entry.name,
                                        entry.sizeBytes, false,
                                        isPoster = true
                                    )
                                )
                            }
                        }
                    }
                    if (batch.size >= CrawlLimits.BATCH_SIZE) {
                        onBatch(batch.toList())
                        batch.clear()
                    }
                }
            }
            emitProgress(dir)
            if (dirsVisited % 25 == 0) onCheckpoint(checkpoint())
            if (capReason != null) break
        }
        if (batch.isNotEmpty()) onBatch(batch.toList())
        if (stopControl != null) onCheckpoint(checkpoint())

        val reasons = mutableListOf<String>()
        capReason?.let { reasons.add(it) }
        if (depthLimitedDirs > 0) {
            reasons.add(
                "Scan incomplete: $depthLimitedDirs folder(s) were " +
                    "deeper than ${CrawlLimits.MAX_DEPTH} levels and " +
                    "were not opened."
            )
        }
        if (unreadableDirs > 0) {
            reasons.add(
                "Scan incomplete: $unreadableDirs folder(s) could " +
                    "not be read." +
                    (firstUnreadable?.let { " First: $it." } ?: "")
            )
        }
        return CrawlOutcome(
            videoCount = videoCount,
            movieCount = movieKeys.size,
            seriesCount = seriesKeys.size,
            dirsVisited = dirsVisited,
            filesSeen = totalFiles,
            verifiedCount = verifiedCount,
            newCount = newCount,
            seenVideoPaths = seenVideos,
            seenSubtitlePaths = seenSubtitles,
            seenPosterPaths = seenPosters,
            incomplete = reasons.isNotEmpty() || stopControl != null,
            incompleteReason = when (stopControl) {
                ScanControl.PAUSE -> "Scan paused."
                ScanControl.CANCEL -> "Scan cancelled."
                else -> reasons.joinToString(" ").ifBlank { null }
            },
            paused = stopControl == ScanControl.PAUSE,
            cancelled = stopControl == ScanControl.CANCEL,
            checkpoint = if (stopControl != null) checkpoint() else null
        )
    }
}
