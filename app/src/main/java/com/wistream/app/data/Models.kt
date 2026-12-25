package com.wistream.app.data

enum class ServerStatus { UNKNOWN, CONNECTED, SCANNING, ERROR }

enum class ServerProtocol(val scheme: String, val defaultPort: Int, val label: String) {
    FTP("ftp", 21, "FTP"),
    HTTP("http", 80, "HTTP"),
    HTTPS("https", 443, "HTTPS");

    val isCleartext: Boolean get() = this != HTTPS

    companion object {
        /** Ports that count as "untouched default" in the server form. */
        val defaultPorts: Set<Int>
            get() = entries.map { it.defaultPort }.toSet()

        /**
         * Port to show after tapping a protocol chip: swap only when
         * the current port is some protocol's default (untouched);
         * a custom port the user typed is kept.
         */
        fun portAfterChipSwitch(currentPort: Int?, next: ServerProtocol): Int =
            if (currentPort == null || currentPort in defaultPorts) {
                next.defaultPort
            } else {
                currentPort
            }

        fun fromScheme(scheme: String?): ServerProtocol? = when (scheme?.lowercase()) {
            "ftp" -> FTP
            "http" -> HTTP
            "https" -> HTTPS
            else -> null
        }
    }
}

/**
 * One path normalization used everywhere a server folder is typed,
 * pasted, imported, stored or read back, so the root is always "/"
 * and never "/." or "/..". Segments stay URL-encoded; only literal
 * (or percent-encoded) "." and ".." segments are resolved, and
 * ".." can never climb above the root.
 */
object ServerPaths {

    // A pasted/redirected link to one file means "scan its folder".
    private val fileExtensions = setOf(
        "mkv", "mp4", "avi", "mov", "webm", "ts", "m2ts", "mpg", "mpeg",
        "wmv", "flv", "3gp", "m4v", "rm", "rmvb", "asf", "divx", "vob",
        "ogv", "ogm", "f4v", "mts", "m2v", "qt", "3g2", "wtv", "mxf",
        "mod", "tod", "vro", "dv",
        "srt", "vtt", "ass", "ssa", "sub",
        "mp3", "flac", "jpg", "jpeg", "png", "gif", "zip", "rar", "txt",
        "pdf", "apk", "html", "htm", "php", "css", "js", "json", "xml",
        "asp", "aspx", "jsp"
    )

    /**
     * Normalize a server folder path: "" / "." / "/." / "/.." all
     * become "/", "movies" becomes "/movies", "/movies//" becomes
     * "/movies". With [fileLinkToFolder], a final file segment
     * ("/movies/list.html") becomes its folder ("/movies").
     */
    fun normalizeBasePath(
        rawPath: String?,
        fileLinkToFolder: Boolean = false
    ): String {
        var path = rawPath?.trim().orEmpty()
        path = path.substringBefore('?').substringBefore('#')
        if (path.isEmpty()) return "/"
        val segments = mutableListOf<String>()
        for (segment in path.split('/')) {
            when {
                segment.isEmpty() -> Unit
                isDotSegment(segment) -> Unit
                isDotDotSegment(segment) ->
                    if (segments.isNotEmpty()) {
                        segments.removeAt(segments.lastIndex)
                    }
                else -> segments.add(segment)
            }
        }
        if (fileLinkToFolder && segments.isNotEmpty()) {
            val last = segments.last()
            val extension = last.substringAfterLast('.', "")
                .lowercase()
            if (last.contains('.') && extension in fileExtensions) {
                segments.removeAt(segments.lastIndex)
            }
        }
        if (segments.isEmpty()) return "/"
        return "/" + segments.joinToString("/")
    }

    /**
     * Folder as shown to the user: "/" or "/movies/".
     * Percent-decoded for display only ("/Hindi Movies/" instead
     * of "/Hindi%20Movies/"); the stored path stays encoded.
     */
    fun displayFolder(rawPath: String?): String {
        val base = decodeForDisplay(normalizeBasePath(rawPath))
        return if (base == "/") "/" else "$base/"
    }

    /** Percent-decode a path for display; '+' stays a plus. */
    fun decodeForDisplay(path: String): String = try {
        java.net.URLDecoder.decode(
            path.replace("+", "%2B"), "UTF-8"
        )
    } catch (_: Exception) {
        path
    }

    private fun isDotSegment(segment: String): Boolean =
        segment == "." || segment.equals("%2e", ignoreCase = true)

    private fun isDotDotSegment(segment: String): Boolean =
        segment == ".." ||
            segment.equals("%2e%2e", ignoreCase = true) ||
            segment.equals(".%2e", ignoreCase = true) ||
            segment.equals("%2e.", ignoreCase = true)
}

data class Server(
    val id: Long = 0,
    val protocol: ServerProtocol = ServerProtocol.FTP,
    val name: String,
    val host: String,
    val port: Int = 21,
    val username: String = "",
    /** Plaintext only in memory; stored encrypted, never logged. */
    val password: String = "",
    val basePath: String = "/",
    val autoDiscovered: Boolean = false,
    val status: ServerStatus = ServerStatus.UNKNOWN,
    val lastScanAt: Long = 0,
    val movieCount: Int = 0,
    val seriesCount: Int = 0,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val lastError: String = ""
) {
    val isAnonymous: Boolean get() = username.isBlank()

    /** Address shown in the UI. Never contains credentials. */
    val displayAddress: String
        get() {
            val portPart = if (port == protocol.defaultPort) "" else ":$port"
            val base = ServerPaths.normalizeBasePath(basePath)
            val pathPart = if (base == "/") {
                ""
            } else {
                ServerPaths.decodeForDisplay(base)
            }
            return "${protocol.scheme}://$host$portPart$pathPart"
        }

    /** Identity used to skip duplicates on import. */
    val addressKey: String
        get() = "${protocol.name}|${host.lowercase()}|$port|" +
            ServerPaths.normalizeBasePath(basePath)
}

data class Source(
    val id: Long,
    val mediaId: Long,
    val serverId: Long,
    val serverName: String,
    val path: String,
    val fileName: String,
    val sizeBytes: Long,
    val quality: String,
    val qualityRank: Int,
    val serverSuccess: Int = 0,
    val serverFailure: Int = 0,
    val serverProtocol: ServerProtocol = ServerProtocol.FTP
) {
    fun candidate(): SourceCandidate = SourceCandidate(
        sourceId = id,
        serverId = serverId,
        qualityRank = qualityRank,
        sizeBytes = sizeBytes,
        serverSuccess = serverSuccess,
        serverFailure = serverFailure
    )
}

/** "2018–2024", "2018–" (ongoing), "2018", or null when unknown. */
fun formatYearLabel(year: Int?, yearEnd: Int?, yearOngoing: Boolean): String? =
    when {
        year == null -> null
        yearEnd != null && yearEnd > year -> "$year–$yearEnd"
        yearOngoing -> "$year–"
        else -> year.toString()
    }

data class MediaEntry(
    val id: Long,
    val mediaKey: String,
    val seriesKey: String?,
    val title: String,
    val year: Int?,
    val yearEnd: Int? = null,
    val yearOngoing: Boolean = false,
    val type: MediaType,
    val season: Int?,
    val episode: Int?,
    val addedAt: Long,
    val sources: List<Source>,
    val hasSubtitle: Boolean = false,
    /** Poster image found in the title/series folder, if any. */
    val poster: PosterRef? = null,
    val favorite: Boolean = false,
    val watched: Boolean = false,
    /** Folder-inferred category (Anime/K-Drama/Cartoon), if any. */
    val category: MediaCategory = MediaCategory.NONE,
    /** Episode's own name ("My Fair Lady Zorro"), if known. */
    val episodeTitle: String? = null
) {
    val bestQuality: String
        get() = sources.maxByOrNull { it.qualityRank }?.quality ?: "SD"

    val qualitySummary: String
        get() = sources.map { it.quality }.distinct()
            .sortedByDescending { q ->
                sources.firstOrNull { it.quality == q }?.qualityRank ?: 0
            }
            .joinToString(" / ")

    /** Year-led collection item ("1928 · Champagne"):
     *  labelled by year + title, never S01E1928. */
    val yearLedLabel: String?
        get() = episodeTitle?.takeIf {
            Regex("^(19|20)\\d{2} · .+").matches(it)
        }

    val displayTitle: String
        get() = when {
            yearLedLabel != null -> "$title · $yearLedLabel"
            type == MediaType.EPISODE && season != null &&
                episode != null ->
                "$title S${season.toString().padStart(2, '0')}" +
                    "E${episode.toString().padStart(2, '0')}"
            else -> title
        }

    val yearLabel: String?
        get() = formatYearLabel(year, yearEnd, yearOngoing)

    val subtitleLine: String
        get() {
            val parts = mutableListOf<String>()
            yearLabel?.let { parts.add(it) }
            parts.add(if (type == MediaType.EPISODE) "Series" else "Movie")
            if (qualitySummary.isNotBlank()) parts.add(qualitySummary)
            return parts.joinToString(" · ")
        }
}

data class HistoryEntry(
    val mediaId: Long,
    val positionMs: Long,
    val durationMs: Long,
    val lastPlayedAt: Long,
    val sourceId: Long
) {
    val progress: Float
        get() = if (durationMs > 0) {
            (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f
}

enum class DownloadStatus { QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED, CANCELLED }

data class DownloadItem(
    val id: Long,
    val mediaId: Long,
    val sourceId: Long,
    val title: String,
    val fileName: String,
    val localPath: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val status: DownloadStatus,
    val note: String = "",
    val createdAt: Long = 0,
    /** Persisted segment state (SegmentPlanner.encode). */
    val segments: String = "",
    /** Network-stream download: streams.id, 0 for library files. */
    val streamId: Long = 0
) {
    val progress: Float
        get() = if (totalBytes > 0) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else 0f
}

/**
 * One user-added network stream (the + button beside search).
 * [url] is the full playable URL including credentials, held only
 * in memory; at rest credentials are encrypted separately and
 * [displayUrl] (no credentials) is what the UI shows.
 */
data class NetworkStream(
    val id: Long = 0,
    val title: String,
    val url: String,
    val displayUrl: String,
    val kind: StreamKind,
    val saved: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val lastPlayedAt: Long = 0,
    val createdAt: Long = 0
) {
    val host: String
        get() = StreamUrls.parseOrNull(displayUrl)?.host ?: displayUrl

    val downloadable: Boolean get() = kind == StreamKind.FILE

    fun parsed(): ParsedStream? = StreamUrls.parseOrNull(url)
}

/** One file found while crawling a server. */
data class CrawledFile(
    val path: String,
    val fileName: String,
    val sizeBytes: Long,
    val isSubtitle: Boolean,
    val isPoster: Boolean = false
)

/** Default source choice for Play (Settings). */
enum class QualityMode { AUTO, HIGHEST, LOWEST }

/** App accent colour (Settings > Appearance), MHUSIQ-style. */
enum class ThemeColour(val label: String) {
    EMERALD("Emerald"), ORANGE("Orange"), BLUE("Blue"),
    PURPLE("Purple"), PINK("Pink"), RED("Red"), TEAL("Teal");

    companion object {
        /** Colour for a new install / no saved choice yet.
         * A saved Settings > Appearance choice always wins. */
        val DEFAULT = BLUE
    }
}

/** Player subtitle text size (Settings). */
enum class SubtitleSize(val scale: Float) {
    SMALL(0.8f), MEDIUM(1f), LARGE(1.3f)
}

/**
 * Subtitle position + subtitle/audio delay (MHUSIQ-style),
 * global and persisted. Position is the bottom padding as a
 * fraction of player height (Media3 default 0.08): bigger
 * moves subtitles up, smaller moves them down. Delays are
 * milliseconds; positive shows/plays later, negative earlier.
 */
object SyncSettings {
    const val POSITION_MIN = 0.02f
    const val POSITION_MAX = 0.40f
    const val POSITION_DEFAULT = 0.08f
    const val POSITION_STEP = 0.02f
    const val SUBTITLE_DELAY_MIN_MS = -5_000
    const val SUBTITLE_DELAY_MAX_MS = 5_000
    const val SUBTITLE_DELAY_STEP_MS = 100
    const val AUDIO_DELAY_MIN_MS = -2_000
    const val AUDIO_DELAY_MAX_MS = 2_000
    const val AUDIO_DELAY_STEP_MS = 50

    fun clampPosition(value: Float): Float =
        if (value.isNaN()) POSITION_DEFAULT
        else value.coerceIn(POSITION_MIN, POSITION_MAX)

    fun clampSubtitleDelayMs(value: Int): Int =
        value.coerceIn(SUBTITLE_DELAY_MIN_MS, SUBTITLE_DELAY_MAX_MS)

    fun clampAudioDelayMs(value: Int): Int =
        value.coerceIn(AUDIO_DELAY_MIN_MS, AUDIO_DELAY_MAX_MS)

    /** Video is held back only when audio must come earlier. */
    fun videoDelayMs(audioDelayMs: Int): Int =
        if (audioDelayMs < 0) -audioDelayMs else 0

    /** PCM delay applied in the audio processor (later only). */
    fun audioPcmDelayMs(audioDelayMs: Int): Int =
        if (audioDelayMs > 0) audioDelayMs else 0

    /**
     * How far the text renderer position is shifted back:
     * subtitle delay plus any video hold-back, so subtitles
     * stay with the picture the viewer actually sees.
     */
    fun subtitleShiftMs(subtitleDelayMs: Int, audioDelayMs: Int): Int =
        subtitleDelayMs + videoDelayMs(audioDelayMs)
}

/** Right-hand player time: remaining (default) or total. */
object TimeDisplayLogic {
    fun rightLabel(
        showTotal: Boolean,
        positionMs: Long,
        durationMs: Long
    ): String = if (showTotal) {
        formatDuration(durationMs.coerceAtLeast(0))
    } else {
        "-" + formatDuration(
            (durationMs - positionMs).coerceAtLeast(0)
        )
    }
}

/**
 * Horizontal swipe seek: a full-width drag moves about two
 * minutes, so a short drag is a fine adjustment and a long
 * drag crosses a scene. Target clamps inside the title.
 */
object SwipeSeekLogic {
    const val FULL_WIDTH_MS = 120_000L
    fun deltaMs(dragX: Float, widthPx: Int): Long =
        if (widthPx <= 0) 0 else
            (dragX / widthPx * FULL_WIDTH_MS).toLong()
    fun targetMs(startMs: Long, dragX: Float, widthPx: Int,
                 durationMs: Long): Long {
        val raw = startMs + deltaMs(dragX, widthPx)
        return if (durationMs > 0)
            raw.coerceIn(0, (durationMs - 1_000).coerceAtLeast(0))
        else raw.coerceAtLeast(0)
    }
}

/**
 * Series episode playlist for the player: every episode of the
 * same series in season/episode order, current highlighted,
 * tap plays that episode, end auto-plays the next one (the
 * existing autoplay-next setting governs that last step).
 * Movies and single episodes get no playlist button.
 */
object PlaylistLogic {
    fun orderedEpisodes(
        library: List<MediaEntry>,
        entry: MediaEntry
    ): List<MediaEntry> {
        val key = entry.seriesKey ?: return emptyList()
        if (entry.type != MediaType.EPISODE) return emptyList()
        return library
            .filter {
                it.seriesKey == key && it.type == MediaType.EPISODE
            }
            .sortedWith(
                compareBy<MediaEntry> { it.season ?: 0 }
                    .thenBy { it.episode ?: 0 }
                    .thenBy { it.title.lowercase() }
            )
    }

    fun showPlaylist(playlist: List<MediaEntry>): Boolean =
        playlist.size > 1

    fun currentIndex(
        playlist: List<MediaEntry>,
        entryId: Long
    ): Int = playlist.indexOfFirst { it.id == entryId }

    fun next(
        playlist: List<MediaEntry>,
        entryId: Long
    ): MediaEntry? {
        val index = currentIndex(playlist, entryId)
        return if (index >= 0) playlist.getOrNull(index + 1)
        else null
    }

    fun previous(
        playlist: List<MediaEntry>,
        entryId: Long
    ): MediaEntry? {
        val index = currentIndex(playlist, entryId)
        return if (index > 0) playlist.getOrNull(index - 1)
        else null
    }

    /** "S01E03" plus the episode's own name when known. */
    fun episodeLabel(entry: MediaEntry): String {
        entry.yearLedLabel?.let { return it }
        val code = if (entry.season != null &&
            entry.episode != null
        ) {
            "S${entry.season.toString().padStart(2, '0')}" +
                "E${entry.episode.toString().padStart(2, '0')}"
        } else {
            entry.title
        }
        val name = entry.episodeTitle?.takeIf { it.isNotBlank() }
        return if (name != null) "$code · $name" else code
    }
}

/** Video aspect handling in the player (Settings default). */
enum class AspectMode(val label: String) {
    FIT("Fit"), FILL("Fill"), ZOOM("Zoom");

    fun next(): AspectMode = entries[(ordinal + 1) % entries.size]
}
