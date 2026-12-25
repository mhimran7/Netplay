package com.wistream.app.data

import java.net.URLDecoder
import java.net.URLEncoder

/** What a pasted network-stream URL points at. */
enum class StreamKind(val label: String) {
    /** Direct media file over HTTP/HTTPS/FTP. Downloadable. */
    FILE("File"),

    /** HLS playlist (.m3u8); may be live or VOD. */
    HLS("HLS"),

    /** DASH manifest (.mpd); may be live or VOD. */
    DASH("DASH"),

    /** RTSP camera / live stream. */
    RTSP("RTSP")
}

class StreamUrlException(message: String) : Exception(message)

/**
 * A validated network-stream URL. [url] is the full URL including
 * any credentials (needed to play); [displayUrl] never contains
 * credentials and is the only form shown in the UI, titles or
 * history. Credentials are stored encrypted, separately from the
 * display URL (see WiStreamDb streams table).
 */
data class ParsedStream(
    val url: String,
    val displayUrl: String,
    val scheme: String,
    val kind: StreamKind,
    val host: String,
    val port: Int,
    val username: String,
    val password: String,
    /** Raw (still percent-encoded) path, always starting with "/". */
    val path: String,
    val query: String?,
    val fileName: String,
    val suggestedTitle: String
) {
    /** Only direct files can be downloaded; live/manifest streams
     *  (HLS/DASH/RTSP) are play-only, and the UI says so. */
    val downloadable: Boolean get() = kind == StreamKind.FILE

    /** Kinds that are usually live. The player still decides from
     *  the actual stream whether it is live (VOD HLS/DASH exist). */
    val liveKind: Boolean get() = kind != StreamKind.FILE

    val hasCredentials: Boolean get() = username.isNotBlank()

    /** Path + query as one string, for HTTP file access. */
    val pathAndQuery: String
        get() = if (query.isNullOrBlank()) path else "$path?$query"

    /**
     * Synthetic server so HTTP/FTP stream files reuse the existing
     * streaming/download code (auth header, redirects, ranges,
     * segmented download). Null for RTSP, which the player opens
     * directly. Id 0 = not a saved server.
     */
    fun syntheticServer(): Server? {
        val protocol = ServerProtocol.fromScheme(scheme) ?: return null
        return Server(
            id = 0,
            protocol = protocol,
            name = host,
            host = host,
            port = port,
            username = username,
            password = password,
            basePath = "/"
        )
    }

    /** Synthetic source paired with [syntheticServer]. */
    fun syntheticSource(): Source = Source(
        id = 0,
        mediaId = 0,
        serverId = 0,
        serverName = host,
        // FTP paths are real file names (decoded); HTTP paths stay
        // percent-encoded with the query attached.
        path = if (scheme == "ftp") {
            StreamUrls.percentDecode(path)
        } else {
            pathAndQuery
        },
        fileName = fileName,
        sizeBytes = 0,
        quality = kind.label,
        qualityRank = 0,
        serverProtocol = ServerProtocol.fromScheme(scheme)
            ?: ServerProtocol.HTTP
    )
}

/** Pure URL parsing/validation for network streams. No Android. */
object StreamUrls {

    private val supportedSchemes = setOf("http", "https", "ftp", "rtsp")

    private val defaultPorts = mapOf(
        "http" to 80, "https" to 443, "ftp" to 21, "rtsp" to 554
    )

    private val genericNames = setOf(
        "index", "playlist", "stream", "live", "master", "manifest",
        "video", "movie", "file", "download", "play"
    )

    /**
     * Validate and parse [raw]. A missing scheme on a host-like
     * address ("example.com/movie.mp4") is treated as https.
     * Spaces in the path are percent-encoded, as pasted links from
     * file servers often contain them. Throws [StreamUrlException]
     * with a user-readable reason.
     */
    fun parse(raw: String): ParsedStream {
        var text = raw.trim()
        if (text.isEmpty()) {
            throw StreamUrlException("Paste a stream URL first.")
        }
        if (text.any { it.isISOControl() }) {
            throw StreamUrlException(
                "That URL contains invalid characters."
            )
        }
        // Fragment is never sent to a server; drop it.
        text = text.substringBefore('#')
        if (!text.contains("://")) {
            // magnet:, file:, content: etc. name their scheme
            // without "//" — say so plainly instead of guessing.
            val schemeMatch = Regex(
                "^([A-Za-z][A-Za-z0-9+.-]*):(?![0-9])"
            ).find(text)
            if (schemeMatch != null &&
                '.' !in schemeMatch.groupValues[1]
            ) {
                throw StreamUrlException(
                    "Unsupported link type " +
                        "\"${schemeMatch.groupValues[1].lowercase()}\". " +
                        "Supported: http, https, ftp and rtsp streams."
                )
            }
            // Require a path too: a bare "movie.mp4" is a file
            // name, not a host, and must not become https://movie.mp4
            val looksLikeHost = '/' in text && text.substringBefore('/')
                .substringBefore('?')
                .substringAfterLast('@')
                .substringBefore(':')
                .let { it.contains('.') || it == "localhost" }
            if (!looksLikeHost) {
                throw StreamUrlException(
                    "Enter a full URL, for example " +
                        "https://example.com/movie.mp4 or " +
                        "rtsp://camera/live"
                )
            }
            text = "https://$text"
        }
        val scheme = text.substringBefore("://").lowercase()
        if (scheme !in supportedSchemes) {
            throw StreamUrlException(
                "Unsupported link type \"$scheme\". Supported: " +
                    "http, https, ftp and rtsp streams."
            )
        }
        val rest = text.substringAfter("://")
        val authority = rest.substringBefore('/').substringBefore('?')
        val afterAuthority = rest.substring(authority.length)
        if (authority.isBlank()) {
            throw StreamUrlException("That URL has no server address.")
        }
        val userInfo = if ('@' in authority) {
            authority.substringBeforeLast('@')
        } else {
            ""
        }
        val hostPort = authority.substringAfterLast('@')
        val (host, explicitPort) = splitHostPort(hostPort)
            ?: throw StreamUrlException(
                "Could not read the server address in that URL."
            )
        if (host.isBlank() || host.any { it.isWhitespace() }) {
            throw StreamUrlException(
                "Could not read the server address in that URL."
            )
        }
        val port = explicitPort ?: defaultPorts.getValue(scheme)
        if (port !in 1..65535) {
            throw StreamUrlException("That URL has an invalid port.")
        }
        val username = percentDecode(userInfo.substringBefore(':'))
        val password = if (':' in userInfo) {
            percentDecode(userInfo.substringAfter(':'))
        } else {
            ""
        }
        val rawPath = afterAuthority.substringBefore('?')
            .ifBlank { "/" }
        val path = rawPath.replace(" ", "%20")
        val query = afterAuthority.substringAfter('?', "")
            .replace(" ", "%20")
            .ifBlank { null }
        val kind = kindOf(scheme, path)
        val fileName = fileNameOf(path, host, kind)
        val displayUrl = buildString {
            append(scheme).append("://")
            append(if (host.contains(':')) "[$host]" else host)
            if (port != defaultPorts.getValue(scheme)) {
                append(':').append(port)
            }
            append(path)
            if (query != null) append('?').append(query)
        }
        val url = joinCredentials(displayUrl, username, password)
        return ParsedStream(
            url = url,
            displayUrl = displayUrl,
            scheme = scheme,
            kind = kind,
            host = host,
            port = port,
            username = username,
            password = password,
            path = path,
            query = query,
            fileName = fileName,
            suggestedTitle = suggestedTitleOf(path, host)
        )
    }

    fun parseOrNull(raw: String): ParsedStream? =
        try {
            parse(raw)
        } catch (_: StreamUrlException) {
            null
        }

    /** Error message for [raw], or null when it parses. */
    fun errorOf(raw: String): String? =
        try {
            parse(raw)
            null
        } catch (e: StreamUrlException) {
            e.message
        }

    fun kindOf(scheme: String, path: String): StreamKind {
        if (scheme == "rtsp") return StreamKind.RTSP
        return when (path.substringAfterLast('.', "").lowercase()) {
            "m3u8" -> StreamKind.HLS
            "mpd" -> StreamKind.DASH
            else -> StreamKind.FILE
        }
    }

    /** Display form of any stored URL: credentials removed. */
    fun displayOf(url: String): String =
        parseOrNull(url)?.displayUrl ?: url.substringAfterLast('@')

    /**
     * Rebuild a playable URL from the stored display URL plus the
     * separately stored credentials.
     */
    fun joinCredentials(
        displayUrl: String,
        username: String,
        password: String
    ): String {
        if (username.isBlank()) return displayUrl
        val schemeEnd = displayUrl.indexOf("://")
        if (schemeEnd < 0) return displayUrl
        val userInfo = buildString {
            append(encodeUserInfo(username))
            if (password.isNotEmpty()) {
                append(':').append(encodeUserInfo(password))
            }
            append('@')
        }
        return displayUrl.substring(0, schemeEnd + 3) + userInfo +
            displayUrl.substring(schemeEnd + 3)
    }

    private fun splitHostPort(hostPort: String): Pair<String, Int?>? {
        if (hostPort.startsWith("[")) {
            val close = hostPort.indexOf(']')
            if (close < 0) return null
            val host = hostPort.substring(1, close)
            val rest = hostPort.substring(close + 1)
            val port = when {
                rest.isEmpty() -> null
                rest.startsWith(":") ->
                    rest.substring(1).toIntOrNull() ?: return null
                else -> return null
            }
            return host to port
        }
        val colon = hostPort.lastIndexOf(':')
        if (colon < 0) return hostPort to null
        val portText = hostPort.substring(colon + 1)
        if (portText.isEmpty()) return hostPort.substring(0, colon) to null
        val port = portText.toIntOrNull() ?: return null
        return hostPort.substring(0, colon) to port
    }

    private fun fileNameOf(
        path: String,
        host: String,
        kind: StreamKind
    ): String {
        val last = percentDecode(
            path.trimEnd('/').substringAfterLast('/')
        )
        if (last.isNotBlank() && '.' in last) return last
        val base = suggestedTitleOf(path, host)
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .ifBlank { "stream" }
        return if (kind == StreamKind.FILE) "$base.mp4" else base
    }

    private fun suggestedTitleOf(path: String, host: String): String {
        val last = percentDecode(
            path.trimEnd('/').substringAfterLast('/')
        )
        val stem = last.substringBeforeLast('.', last)
        val cleaned = stem
            .replace(Regex("[_.\\-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (cleaned.isBlank() ||
            cleaned.lowercase() in genericNames
        ) {
            host
        } else {
            cleaned
        }
    }

    fun percentDecode(value: String): String = try {
        // URLDecoder turns '+' into space, wrong outside queries.
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    } catch (_: Exception) {
        value
    }

    private fun encodeUserInfo(value: String): String =
        URLEncoder.encode(value, "UTF-8")
            .replace("+", "%20")
            .replace("%7E", "~")
}

/** Resume/continue-watching rules for network streams. */
object StreamResume {

    /** Start position for playback; 0 when resume is off, the
     *  stream is live/unknown-length, or it was nearly finished. */
    fun startPositionMs(
        positionMs: Long,
        durationMs: Long,
        resumeEnabled: Boolean,
        kind: StreamKind = StreamKind.FILE
    ): Long {
        // RTSP is live; HLS/DASH positions are only ever saved
        // for VOD (the player never saves a live position).
        if (kind == StreamKind.RTSP) return 0
        if (!resumeEnabled) return 0
        if (positionMs <= 0 || durationMs <= 0) return 0
        if (positionMs >= durationMs - 30_000) return 0
        return positionMs
    }

    /** Worth showing in Continue Watching. */
    fun isResumable(positionMs: Long, durationMs: Long): Boolean =
        positionMs > 10_000 && durationMs > 0 &&
            positionMs < durationMs - 30_000
}

/**
 * Streams shown inside Home's single Continue Watching section
 * (v0.6.5): every saved stream plus resumable recent streams,
 * each stream once even when it is both saved and resumable.
 * Order: resumable first, most recently played first; then the
 * remaining saved streams, newest first.
 */
object HomeContinueStreams {
    fun merged(
        saved: List<NetworkStream>,
        recent: List<NetworkStream>
    ): List<NetworkStream> =
        (saved + recent)
            .groupBy { it.id }
            .values
            .map { copies ->
                copies.maxByOrNull { it.lastPlayedAt } ?: copies.first()
            }
            .filter {
                it.saved ||
                    StreamResume.isResumable(it.positionMs, it.durationMs)
            }
            .sortedWith(
                compareByDescending<NetworkStream> {
                    StreamResume.isResumable(it.positionMs, it.durationMs)
                }.thenByDescending { it.lastPlayedAt }
                    .thenByDescending { it.createdAt }
            )
}

/** Recent-stream list rules (dedupe + cap), pure for tests. */
object RecentStreams {
    const val MAX_RECENT = 10

    fun <T> addRecent(
        current: List<T>,
        item: T,
        keyOf: (T) -> String
    ): List<T> =
        (listOf(item) + current.filter { keyOf(it) != keyOf(item) })
            .take(MAX_RECENT)
}
