package com.wistream.app.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.util.Base64

open class HttpServerException(
    message: String,
    cause: Throwable? = null,
    /** HTTP status when the server answered, else null. */
    val httpCode: Int? = null
) : IOException(message, cause)

/**
 * HTTP 416: the requested range starts at or past the real end
 * of the file. [actualTotal] is the server's real file size from
 * the Content-Range header (bytes, star, slash, then the total), or 0 when the
 * server did not send it. This is not by itself "already fully
 * downloaded": the caller must compare it with the bytes on
 * disk and either finalize (all bytes present) or resume the
 * remaining part another way.
 */
class RangeNotSatisfiableException(
    val actualTotal: Long
) : HttpServerException(
    "Server refused the resume position.",
    httpCode = 416
)

/** One entry of an HTTP directory listing. [path] stays URL-encoded. */
data class ListingEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long
)

/**
 * HTTP/HTTPS directory-listing servers (Apache, nginx, lighttpd
 * autoindex and similar), using only HttpURLConnection. Paths are
 * kept URL-encoded end to end so names with spaces or non-ASCII
 * characters survive; display names are decoded separately.
 * Credentials travel in the Authorization header only, never in URLs.
 */
object HttpFiles {

    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_LISTING_BYTES = 2 * 1024 * 1024
    private const val MAX_SUBTITLE_BYTES = 5L * 1024 * 1024

    /** Redirects followed manually, including http -> https. */
    const val MAX_REDIRECTS = 5

    fun urlFor(server: Server, path: String): String {
        val hostPart = when {
            server.host.startsWith("[") -> server.host
            server.host.contains(':') -> "[${server.host}]"
            else -> server.host
        }
        val portPart = if (server.port == server.protocol.defaultPort) {
            ""
        } else {
            ":${server.port}"
        }
        val cleanPath = resolvePath("/", path) ?: "/"
        return "${server.protocol.scheme}://$hostPart$portPart" +
            encodePath(cleanPath)
    }

    /**
     * Encode a path for the request line, exactly once. A folder
     * typed or pasted decoded ("Animation Movies (1080p)") gets
     * its spaces encoded; an already-encoded path
     * ("Animation%20Movies%20%281080p%29") is decoded first, so it
     * never double-encodes to %2520. Parentheses and other path
     * sub-delimiters stay literal, as servers expect.
     */
    fun encodePath(path: String): String {
        val trailingSlash = path.endsWith("/") && path.length > 1
        val segments = path.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return "/"
        val encoded = segments.joinToString("/") { segment ->
            encodeSegment(percentDecode(segment))
        }
        return "/" + encoded + if (trailingSlash) "/" else ""
    }

    private fun encodeSegment(segment: String): String {
        val out = StringBuilder()
        for (byte in segment.toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt().toChar()
            val keep = c in 'A'..'Z' || c in 'a'..'z' ||
                c in '0'..'9' || c in "-._~!$()*,:@"
            if (keep) {
                out.append(c)
            } else {
                out.append('%')
                out.append(
                    "%02X".format(byte.toInt() and 0xFF)
                )
            }
        }
        return out.toString()
    }

    /** A response after following redirects, with its final URL. */
    private class FollowedResponse(
        val connection: HttpURLConnection,
        val finalUrl: String,
        val redirectCount: Int
    )

    fun isRedirectCode(code: Int): Boolean =
        code == 301 || code == 302 || code == 303 ||
            code == 307 || code == 308

    /**
     * Failures worth retrying during a crawl: timeouts, resets
     * and server-busy codes. 401/403/404 will fail identically
     * on every retry, so they are not transient.
     */
    fun isTransientFailure(code: Int?, message: String?): Boolean {
        if (code != null) {
            return code == 408 || code == 429 || code >= 500
        }
        val text = message.orEmpty().lowercase()
        return "timed out" in text || "timeout" in text ||
            "reset" in text || "refused" in text ||
            "broken pipe" in text || "eof" in text
    }

    /** Credentials are only ever sent to the original host. */
    fun shouldSendAuth(originalHost: String, targetHost: String?): Boolean =
        originalHost.isNotBlank() && targetHost != null &&
            originalHost.equals(targetHost, ignoreCase = true)

    /** Host part of a URL string, or null when it cannot be read. */
    fun hostOf(url: String): String? {
        runCatching { URI(url).host }.getOrNull()?.let { return it }
        val authority = url.substringAfter("://", "")
            .substringBefore('/').substringBefore('?')
            .substringAfterLast('@')
        if (authority.isBlank()) return null
        return if (authority.startsWith("[")) {
            authority.substringBefore(']').removePrefix("[")
        } else {
            authority.substringBefore(':')
        }.ifBlank { null }
    }

    private fun schemeOf(url: String): String? =
        url.substringBefore("://", "").lowercase().ifBlank { null }

    /**
     * Resolve a redirect Location against the current URL. Handles
     * relative paths, scheme-relative "//host/path", absolute URLs,
     * query-only and dot segments. Returns null when unusable.
     */
    fun resolveRedirect(currentUrl: String, location: String?): String? {
        val target = location?.trim().orEmpty()
        if (target.isEmpty()) return null
        var cleaned = target.replace(" ", "%20")
            .replace("|", "%7C").replace("{", "%7B")
            .replace("}", "%7D").replace("^", "%5E")
        if (cleaned.any { it.code > 127 }) {
            // Raw ◆ / — in a Location header: percent-encode
            // the UTF-8 bytes so URI parsing cannot reject it.
            cleaned = buildString {
                for (ch in cleaned) {
                    if (ch.code <= 127) {
                        append(ch)
                    } else {
                        for (byte in ch.toString()
                            .toByteArray(Charsets.UTF_8)) {
                            append('%')
                            append("%02X".format(byte.toInt() and 0xFF))
                        }
                    }
                }
            }
        }
        if (cleaned.startsWith("?")) {
            val base = currentUrl.substringBefore('?').substringBefore('#')
            return base + cleaned.substringBefore('#')
        }
        if (cleaned.startsWith("#")) {
            return currentUrl.substringBefore('#')
        }
        val resolved = runCatching {
            URI(currentUrl).resolve(cleaned).normalize().toString()
        }.getOrNull() ?: runCatching {
            URL(URL(currentUrl), cleaned).toExternalForm()
        }.getOrNull() ?: return null
        return resolved.substringBefore('#')
    }

    /**
     * Why a redirect must not be followed, or null when it may.
     * http -> https upgrades are fine; https -> http downgrades are
     * followed only on the same host (the cleartext warning was
     * already shown); other schemes are never followed.
     */
    fun redirectBlockReason(currentUrl: String, nextUrl: String): String? {
        val nextScheme = schemeOf(nextUrl)
        if (nextScheme != "http" && nextScheme != "https") {
            return "This server redirected to an address WiStream " +
                "cannot open, so it stopped. Check the address."
        }
        if (schemeOf(currentUrl) == "https" && nextScheme == "http" &&
            !shouldSendAuth(hostOf(currentUrl) ?: "", hostOf(nextUrl))
        ) {
            return "This server redirected from HTTPS to plain HTTP " +
                "on a different host, so WiStream stopped for safety. " +
                "Check the address."
        }
        return null
    }

    /**
     * The server as it should be saved after a redirect: final
     * protocol, host, port and folder. Credentials are kept only
     * when the host did not change, so they can never leak to a
     * different host through the saved server either.
     */
    fun serverFromFinalUrl(original: Server, finalUrl: String): Server {
        val uri = runCatching { URI(finalUrl) }.getOrNull()
        val protocol = ServerProtocol.fromScheme(uri?.scheme)
            ?: original.protocol
        val host = (uri?.host ?: hostOf(finalUrl) ?: original.host)
            .lowercase()
        val port = if (uri != null && uri.port != -1) {
            uri.port
        } else {
            protocol.defaultPort
        }
        val rawPath = uri?.rawPath ?: "/"
        val basePath = ServerPaths.normalizeBasePath(
            rawPath,
            // ".../index.html" means its folder; ".../movies.mkv/"
            // with a trailing slash is a folder with that name.
            fileLinkToFolder = !rawPath.endsWith("/")
        )
        val sameHost = shouldSendAuth(original.host, host)
        return original.copy(
            protocol = protocol,
            host = host,
            port = port,
            basePath = basePath,
            username = if (sameHost) original.username else "",
            password = if (sameHost) original.password else ""
        )
    }

    /** Human note when a redirect changed the saved address. */
    fun redirectNote(original: Server, adopted: Server): String? {
        val before = original.copy(
            basePath = ServerPaths.normalizeBasePath(original.basePath)
        )
        if (before.protocol == adopted.protocol &&
            before.host.equals(adopted.host, ignoreCase = true) &&
            before.port == adopted.port &&
            before.basePath == adopted.basePath
        ) {
            return null
        }
        return if (before.protocol == adopted.protocol &&
            before.host.equals(adopted.host, ignoreCase = true) &&
            before.port == adopted.port
        ) {
            "Server redirected to " +
                "${ServerPaths.displayFolder(adopted.basePath)} " +
                "\u2014 using that folder."
        } else {
            "Server redirected to ${adopted.displayAddress} " +
                "\u2014 using that address."
        }
    }

    /**
     * Open [path] on [server], following up to [MAX_REDIRECTS]
     * redirects by hand. HttpURLConnection's built-in following
     * stops at http -> https (the common 301 from a server root),
     * so it is disabled and every hop is checked here: relative
     * Locations resolve against the current URL, the Range header
     * (download resume) is kept, and Basic auth is re-sent only
     * when the hop stays on the original host.
     */
    private fun openFollowingRedirects(
        server: Server,
        path: String,
        method: String = "GET",
        rangeHeader: String? = null,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        allowGzip: Boolean = false
    ): FollowedResponse {
        var currentUrl = urlFor(server, path)
        var currentMethod = method
        val visited = linkedSetOf(currentUrl)
        var redirects = 0
        while (true) {
            val connection =
                URL(currentUrl).openConnection() as HttpURLConnection
            connection.requestMethod = currentMethod
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "WiStream/0.7.0")
            // Directory listings are large HTML and compress
            // well, so for those the Accept-Encoding header is
            // left unset and Android negotiates + transparently
            // decompresses gzip (a real saving on slow links).
            // Everything else (range/download/poster/subtitle)
            // stays identity: byte offsets and Content-Length
            // must mean exactly what they say.
            acceptEncoding(allowGzip, rangeHeader)?.let {
                connection.setRequestProperty("Accept-Encoding", it)
            }
            if (rangeHeader != null) {
                connection.setRequestProperty("Range", rangeHeader)
            }
            if (server.username.isNotBlank() &&
                shouldSendAuth(server.host, hostOf(currentUrl))
            ) {
                val credentials = "${server.username}:${server.password}"
                val encoded = Base64.getEncoder()
                    .encodeToString(credentials.toByteArray(Charsets.UTF_8))
                connection.setRequestProperty(
                    "Authorization", "Basic $encoded"
                )
            }
            val code = try {
                connection.responseCode
            } catch (e: Exception) {
                connection.disconnect()
                throw HttpServerException(friendlyError(server, e), e)
            }
            if (!isRedirectCode(code)) {
                return FollowedResponse(connection, currentUrl, redirects)
            }
            val location = connection.getHeaderField("Location")
            if (location.isNullOrBlank()) {
                // Redirect code with nowhere to go: let the caller
                // report the code like any other error.
                return FollowedResponse(connection, currentUrl, redirects)
            }
            if (redirects >= MAX_REDIRECTS) {
                connection.disconnect()
                throw HttpServerException(
                    "This server keeps redirecting (more than " +
                        "$MAX_REDIRECTS times), so WiStream stopped. " +
                        "Check the address."
                )
            }
            val nextUrl = resolveRedirect(currentUrl, location)
            if (nextUrl == null) {
                connection.disconnect()
                throw HttpServerException(
                    "This server sent a redirect WiStream could not " +
                        "follow. Check the address."
                )
            }
            redirectBlockReason(currentUrl, nextUrl)?.let { reason ->
                connection.disconnect()
                throw HttpServerException(reason)
            }
            if (!visited.add(nextUrl)) {
                connection.disconnect()
                throw HttpServerException(
                    "This server redirects in a loop, so WiStream " +
                        "stopped. Check the address."
                )
            }
            connection.disconnect()
            redirects++
            // 303 turns the request into GET (HEAD stays HEAD);
            // GET/HEAD are the only methods this app sends.
            if (code == 303 && currentMethod != "HEAD") {
                currentMethod = "GET"
            }
            currentUrl = nextUrl
        }
    }

    /**
     * Accept-Encoding to send, or null to leave the header unset
     * (platform gzip). Gzip is only for plain listing GETs,
     * never with a Range header.
     */
    fun acceptEncoding(
        allowGzip: Boolean,
        rangeHeader: String?
    ): String? =
        if (allowGzip && rangeHeader == null) null else "identity"

    fun friendlyError(server: Server, e: Throwable): String {
        val message = e.message ?: e.javaClass.simpleName
        return when {
            message.contains("Unable to resolve host", ignoreCase = true) ||
                message.contains("UnknownHost", ignoreCase = true) ->
                "Cannot find ${server.host}. Check the address and that " +
                    "you are on the right Wi-Fi."
            message.contains("timed out", ignoreCase = true) ||
                message.contains("timeout", ignoreCase = true) ->
                "Connection to ${server.host} timed out. The server may " +
                    "only work on its own ISP/Wi-Fi network."
            message.contains("refused", ignoreCase = true) ->
                "${server.host} refused the connection on port ${server.port}."
            else -> "Could not connect to ${server.host}: $message"
        }
    }

    private fun readLimited(stream: InputStream, maxBytes: Int): ByteArray {
        val buffer = ByteArray(32 * 1024)
        val out = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    /** Listing page plus where redirects finally landed. */
    private class ListingFetch(
        val html: String,
        val finalUrl: String,
        val redirectCount: Int
    )

    private fun fetchListingHtml(server: Server, path: String): ListingFetch {
        val followed = openFollowingRedirects(server, path, allowGzip = true)
        val connection = followed.connection
        try {
            val code = connection.responseCode
            when {
                code == 401 || code == 403 -> throw HttpServerException(
                    "This server needs a username and password (code $code). " +
                        "Add it manually with credentials.",
                    httpCode = code
                )
                code !in 200..299 -> throw HttpServerException(
                    "Server answered with code $code for " +
                        ServerPaths.displayFolder(
                            runCatching {
                                URI(followed.finalUrl).rawPath
                            }.getOrNull() ?: path
                        ),
                    httpCode = code
                )
            }
            val bytes = connection.inputStream.use {
                readLimited(it, MAX_LISTING_BYTES)
            }
            return ListingFetch(
                String(bytes, Charsets.UTF_8),
                followed.finalUrl,
                followed.redirectCount
            )
        } catch (e: HttpServerException) {
            throw e
        } catch (e: Exception) {
            throw HttpServerException(friendlyError(server, e), e)
        } finally {
            connection.disconnect()
        }
    }

    /** True when the page looks like a browsable directory listing. */
    fun looksLikeListing(html: String): Boolean {
        val lower = html.lowercase()
        if (lower.contains("index of") ||
            lower.contains("parent directory") ||
            lower.contains("directory listing") ||
            // h5ai (fallback table fb-n rows / JS shell with items).
            lower.contains("_h5ai") ||
            lower.contains("fb-n") ||
            lower.contains("id=\"items\"")
        ) {
            return true
        }
        // No banner: accept when several links point at media files
        // or sub-folders, which website pages rarely do.
        val entries = parseListing(html, "/")
        val useful = entries.count {
            it.isDirectory || FilenameParser.isVideo(it.name)
        }
        return useful >= 3
    }

    /** Result of a connection test, with the address to save. */
    data class TestResult(
        val message: String,
        /** Server after adopting any redirect target. */
        val server: Server
    )

    /**
     * Connect and verify the base path is a directory listing.
     * When the server redirects (for example http -> https, or
     * root -> /movies/), the final address is adopted in
     * [TestResult.server] and named in the message.
     */
    fun testConnection(server: Server): TestResult {
        val base = normalizeBase(server.basePath)
        val fetch = fetchListingHtml(server, base)
        if (!looksLikeListing(fetch.html)) {
            throw HttpServerException(
                "Connected, but this address is a website, not a file " +
                    "directory, so there is nothing to index."
            )
        }
        val adopted = serverFromFinalUrl(server, fetch.finalUrl)
        val entries = parseListing(fetch.html, adopted.basePath, adopted.host)
        val note = redirectNote(server, adopted)
        val message = buildString {
            append("Connected.")
            if (note != null) append(" ").append(note)
            append(" ${entries.size} items in ")
            append(ServerPaths.displayFolder(adopted.basePath))
        }
        return TestResult(message, adopted)
    }

    fun normalizeBase(basePath: String): String =
        ServerPaths.normalizeBasePath(basePath)

    private val hrefRegex = Regex(
        """(?i)<a\s[^>]*href\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))"""
    )
    private val sizeRegex = Regex(
        """(?i)(\d+(?:\.\d+)?)\s*(TB|GB|MB|KB|T|G|M|K|B)\b"""
    )

    /**
     * Parse an autoindex page. [basePath] is the encoded path of the
     * folder being listed. Parent, sort and query links are skipped;
     * links leaving the folder tree are kept only when they stay on
     * this server (the crawler enforces the base-path boundary).
     */
    fun parseListing(
        html: String,
        basePath: String,
        expectedHost: String? = null
    ): List<ListingEntry> {
        val base = normalizeBase(basePath)
        val baseDir = if (base == "/") "/" else "$base/"
        val result = mutableListOf<ListingEntry>()
        val seenPaths = mutableSetOf<String>()

        for (match in hrefRegex.findAll(html)) {
            val href = decodeHtmlEntities(
                match.groupValues[1].ifEmpty {
                    match.groupValues[2].ifEmpty { match.groupValues[3] }
                }
            ).trim()
            if (href.isEmpty() || href.startsWith("#") ||
                href.startsWith("?") || href.startsWith("mailto:", true) ||
                href.startsWith("javascript:", true)
            ) {
                continue
            }
            val cleanHref = href.substringBefore('?').substringBefore('#')
            if (cleanHref.isEmpty() || cleanHref == "../" ||
                cleanHref == ".." || cleanHref == "./" ||
                cleanHref == "." || cleanHref == "/"
            ) {
                continue
            }
            // Absolute URLs to another host are not this server.
            val schemeEnd = cleanHref.indexOf("://")
            val pathPart = if (schemeEnd >= 0) {
                val afterHost = cleanHref.substring(schemeEnd + 3)
                val slash = afterHost.indexOf('/')
                if (slash < 0) continue
                val linkHost = afterHost.substring(0, slash)
                    .substringAfter('@').substringBefore(':')
                if (expectedHost != null &&
                    !linkHost.equals(expectedHost, ignoreCase = true)
                ) {
                    continue
                }
                afterHost.substring(slash)
            } else if (cleanHref.startsWith("//")) {
                val afterHost = cleanHref.substring(2)
                val slash = afterHost.indexOf('/')
                if (slash < 0) continue
                val linkHost = afterHost.substring(0, slash)
                    .substringAfter('@').substringBefore(':')
                if (expectedHost != null &&
                    !linkHost.equals(expectedHost, ignoreCase = true)
                ) {
                    continue
                }
                afterHost.substring(slash)
            } else {
                cleanHref
            }
            // Folders normally end in "/", but some listings (h5ai
            // variants, IIS) omit it; an extensionless last segment
            // in a media listing is a folder, not a file.
            val lastSegment = pathPart.trimEnd('/')
                .substringAfterLast('/')
            val isDirectory = pathPart.endsWith("/") ||
                !lastSegment.contains('.')
            val resolved = resolvePath(baseDir, pathPart) ?: continue
            // h5ai's own asset folder is not library content.
            if (resolved.split('/').any { it == "_h5ai" }) continue
            if (resolved == base || resolved == "$base/") continue
            if (!seenPaths.add(resolved)) continue

            val encodedName = resolved.trimEnd('/').substringAfterLast('/')
            if (encodedName.isEmpty() || encodedName == "..") continue
            val name = percentDecode(encodedName)
            if (name.isBlank()) continue

            // Size, when the listing prints one in the same row.
            // h5ai rows carry icon + label + date before the size,
            // so scan to the next link and take the last size-like
            // value in the row (the label may contain "1080p" etc).
            var size = 0L
            if (!isDirectory) {
                val tailStart = match.range.last + 1
                val nextLink = html.indexOf("<a ", tailStart)
                    .let { if (it < 0) html.length else it }
                val tail = html.substring(
                    tailStart,
                    minOf(nextLink, tailStart + 900)
                )
                val textOnly = tail.replace(Regex("<[^>]+>"), " ")
                sizeRegex.findAll(textOnly).lastOrNull()?.let { sizeMatch ->
                    size = parseSize(
                        sizeMatch.groupValues[1],
                        sizeMatch.groupValues[2]
                    )
                }
            }
            result.add(
                ListingEntry(
                    name = name,
                    path = resolved,
                    isDirectory = isDirectory,
                    sizeBytes = size
                )
            )
        }
        return result
    }

    private fun parseSize(number: String, unit: String): Long {
        val value = number.toDoubleOrNull() ?: return 0
        val multiplier = when (unit.uppercase()) {
            "B" -> 1.0
            "K", "KB" -> 1024.0
            "M", "MB" -> 1024.0 * 1024
            "G", "GB" -> 1024.0 * 1024 * 1024
            "T", "TB" -> 1024.0 * 1024 * 1024 * 1024
            else -> 1.0
        }
        return (value * multiplier).toLong()
    }

    /** Resolve [href] against [baseDir], normalizing dot segments. */
    fun resolvePath(baseDir: String, href: String): String? {
        val combined = if (href.startsWith("/")) href else baseDir + href
        val trailingSlash = combined.endsWith("/")
        val segments = mutableListOf<String>()
        for (segment in combined.split('/')) {
            when (segment.lowercase()) {
                "", ".", "%2e" -> Unit
                "..", "%2e%2e", ".%2e", "%2e." ->
                    if (segments.isNotEmpty()) {
                        segments.removeAt(segments.lastIndex)
                    }
                else -> segments.add(segment)
            }
        }
        if (segments.isEmpty()) return "/"
        val joined = "/" + segments.joinToString("/")
        return if (trailingSlash) "$joined/" else joined
    }

    fun percentDecode(value: String): String = try {
        // URLDecoder turns '+' into space, which is wrong in paths.
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    } catch (_: Exception) {
        value
    }


    /** Decode the HTML entities listings put into hrefs (&amp; etc). */
    fun decodeHtmlEntities(value: String): String {
        if (!value.contains('&')) return value
        var result = value
            .replace("&amp;", "&")
            .replace("&#38;", "&")
            .replace("&quot;", "\"")
            .replace("&#34;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
        result = Regex("&#(\\d+);").replace(result) { match ->
            match.groupValues[1].toIntOrNull()
                ?.let { Character.toString(it) } ?: match.value
        }
        result = Regex("&#x([0-9a-fA-F]+);").replace(result) { match ->
            match.groupValues[1].toIntOrNull(16)
                ?.let { Character.toString(it) } ?: match.value
        }
        return result
    }

    /**
     * True when [entryPath] is inside [basePath], comparing
     * percent-decoded segments so a base typed with spaces or
     * symbols still matches encoded listing hrefs.
     */
    fun isInsideBase(basePath: String, entryPath: String): Boolean {
        val base = normalizeBase(basePath)
        if (base == "/") return true
        val baseSegments = CrawlNames.folderNamesOf(base)
        val entrySegments = CrawlNames.folderNamesOf(entryPath)
        if (entrySegments.size < baseSegments.size) return false
        return baseSegments.indices.all {
            baseSegments[it].equals(entrySegments[it], ignoreCase = true)
        }
    }

    /** Result of a crawl, with the address to keep saved. */
    data class CrawlResult(
        val videoCount: Int,
        val movieCount: Int,
        val seriesCount: Int,
        val verifiedCount: Int,
        val newCount: Int,
        val seenVideoPaths: Set<String>,
        val seenSubtitlePaths: Set<String>,
        val seenPosterPaths: Set<String>,
        val incomplete: Boolean,
        val incompleteReason: String?,
        val paused: Boolean = false,
        val cancelled: Boolean = false,
        /** Server after adopting any base redirect target. */
        val server: Server,
        val redirectNote: String?
    )

    /**
     * Crawl a directory-listing server with the fair scheduler:
     * round-robin across top-level categories, Season/series folders
     * first inside a category, batches streaming into the library.
     * Redirects are followed for every folder; when the base
     * folder itself redirects, the final protocol/host/folder is
     * adopted (returned in [CrawlResult.server] for saving) and
     * the crawl boundary and link resolution use the final URL.
     * A sub-folder redirecting to a different host is skipped,
     * because indexed paths belong to the saved server's host.
     * The boundary check compares percent-decoded segments, so a
     * base typed with spaces still matches encoded listing hrefs.
     */
    fun crawl(
        server: Server,
        onProgress: (String) -> Unit,
        onBatch: (List<CrawledFile>) -> Unit,
        known: KnownFiles = KnownFiles.EMPTY,
        resume: ScanCheckpoint? = null,
        control: () -> ScanControl = { ScanControl.CONTINUE },
        onCheckpoint: (ScanCheckpoint) -> Unit = {}
    ): CrawlResult {
        var effective = server.copy(basePath = normalizeBase(server.basePath))
        var base = effective.basePath
        var redirectNote: String? = null
        var lastFetchError: String? = null

        fun insideBase(entryPath: String): Boolean =
            isInsideBase(base, entryPath)

        val outcome = CrawlTraversal.traverse(
            basePath = base,
            normalizeDir = { normalizeBase(it) },
            fetch = { dir ->
                // Retry transient failures (timeout / reset /
                // 5xx) with backoff before counting the folder
                // unreadable; a busy ISP server under parallel
                // scans times out on folders that read fine a
                // second later. 401/403/404 fail fast.
                var fetch: ListingFetch? = null
                var lastError: Exception? = null
                for (attempt in 0..2) {
                    try {
                        fetch = fetchListingHtml(effective, dir.path)
                        lastError = null
                        break
                    } catch (e: Exception) {
                        lastError = e
                        val code =
                            (e as? HttpServerException)?.httpCode
                        if (!isTransientFailure(code, e.message) ||
                            attempt == 2
                        ) {
                            break
                        }
                        Thread.sleep(if (attempt == 0) 1_000 else 3_000)
                    }
                }
                val listing = fetch
                if (listing == null) {
                    val e = lastError
                    lastFetchError = e?.message
                    if (dir.depth == 0 && e != null) throw e
                    return@traverse null
                }
                if (dir.depth == 0 && !looksLikeListing(listing.html)) {
                    throw HttpServerException(
                        "This address is a website, not a file directory, " +
                            "so there is nothing to index."
                    )
                }
                // Where this listing really lives after redirects:
                // links resolve against the final URL, not the
                // requested one.
                val landed = serverFromFinalUrl(effective, listing.finalUrl)
                val listingDir: String
                if (dir.depth == 0) {
                    redirectNote = redirectNote(effective, landed)
                    effective = landed
                    base = effective.basePath
                    listingDir = base
                    redirectNote?.let { onProgress(it) }
                } else {
                    if (!landed.host.equals(effective.host, ignoreCase = true)) {
                        onProgress(
                            "Skipped ${ServerPaths.displayFolder(dir.path)}: " +
                                "it redirects to another server."
                        )
                        return@traverse null
                    }
                    if (landed.protocol != effective.protocol ||
                        landed.port != effective.port
                    ) {
                        // Same host upgraded (http -> https): keep the
                        // adopted scheme for the rest of the crawl and
                        // for the saved server.
                        effective = effective.copy(
                            protocol = landed.protocol,
                            port = landed.port
                        )
                    }
                    listingDir = landed.basePath
                }
                parseListing(listing.html, listingDir, effective.host)
                    .filter { insideBase(it.path) }
                    .map {
                        CrawlEntry(it.name, it.path, it.isDirectory, it.sizeBytes)
                    }
            },
            onProgress = onProgress,
            onBatch = onBatch,
            known = known,
            fetchFailureReason = { lastFetchError },
            resume = resume, control = control,
            onCheckpoint = onCheckpoint
        )
        return CrawlResult(
            videoCount = outcome.videoCount,
            movieCount = outcome.movieCount,
            seriesCount = outcome.seriesCount,
            verifiedCount = outcome.verifiedCount,
            newCount = outcome.newCount,
            seenVideoPaths = outcome.seenVideoPaths,
            seenSubtitlePaths = outcome.seenSubtitlePaths,
            seenPosterPaths = outcome.seenPosterPaths,
            incomplete = outcome.incomplete,
            incompleteReason = outcome.incompleteReason,
            paused = outcome.paused,
            cancelled = outcome.cancelled,
            server = effective,
            redirectNote = redirectNote
        )
    }

    /** Real total from a 416 Content-Range (bytes, star, slash, then N), else 0. */
    private fun unsatisfiedTotal(
        connection: HttpURLConnection
    ): Long = connection.getHeaderField("Content-Range")
        ?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: 0

    /** Size probe for one file, used by downloads when unknown. */
    fun probeSize(server: Server, path: String): Long {
        // HEAD first; some servers refuse it, then a 1-byte range.
        // Redirects are followed for both probes.
        try {
            val head = openFollowingRedirects(
                server, path, method = "HEAD"
            ).connection
            try {
                if (head.responseCode in 200..299 &&
                    head.contentLengthLong > 0
                ) {
                    return head.contentLengthLong
                }
            } finally {
                head.disconnect()
            }
        } catch (_: Exception) {
            // Fall through to the range probe.
        }
        val connection = try {
            openFollowingRedirects(
                server, path, rangeHeader = "bytes=0-0"
            ).connection
        } catch (_: Exception) {
            return 0
        }
        try {
            val code = connection.responseCode
            val contentRange = connection.getHeaderField("Content-Range")
            if (code == 206 && contentRange != null) {
                return contentRange.substringAfterLast('/')
                    .toLongOrNull() ?: 0
            }
            if (code in 200..299) return connection.contentLengthLong
            return 0
        } catch (_: Exception) {
            return 0
        } finally {
            connection.disconnect()
        }
    }

    data class DownloadStream(
        val connection: HttpURLConnection,
        val stream: InputStream,
        /** True when the server honoured the Range request (206). */
        val resumed: Boolean,
        val totalBytes: Long
    )

    /**
     * Open a download stream at [offset], following redirects
     * with the Range header kept on every hop, so resume works
     * across an http -> https redirect too. When the final server
     * ignores the Range header and answers 200,
     * [DownloadStream.resumed] is false and the caller must
     * restart the file from zero.
     */
    fun openDownload(
        server: Server,
        path: String,
        offset: Long
    ): DownloadStream {
        val connection = openFollowingRedirects(
            server, path,
            rangeHeader = if (offset > 0) "bytes=$offset-" else null
        ).connection
        try {
            val code = connection.responseCode
            if (code == 416) {
                throw RangeNotSatisfiableException(
                    unsatisfiedTotal(connection)
                )
            }
            if (code !in 200..299) {
                throw HttpServerException(
                    "Server answered with code $code for the download."
                )
            }
            if (code == 206 && offset > 0) {
                val start = connection.getHeaderField("Content-Range")
                    ?.substringAfter("bytes ", "")
                    ?.substringBefore('-')?.toLongOrNull()
                if (start != null && start != offset) {
                    throw HttpServerException(
                        "Server resumed from the wrong position."
                    )
                }
            }
            val resumed = offset > 0 && code == 206
            val total = when {
                code == 206 -> {
                    val range = connection.getHeaderField("Content-Range")
                    range?.substringAfterLast('/')?.toLongOrNull()
                        ?: if (connection.contentLengthLong > 0) {
                            offset + connection.contentLengthLong
                        } else {
                            0
                        }
                }
                else -> connection.contentLengthLong
            }
            return DownloadStream(
                connection, connection.inputStream, resumed, total
            )
        } catch (e: HttpServerException) {
            connection.disconnect()
            throw e
        } catch (e: Exception) {
            connection.disconnect()
            throw HttpServerException(friendlyError(server, e), e)
        }
    }

    /**
     * Open one byte range [start, endExclusive) for a segmented
     * download. Throws when the server refuses the range
     * (answers 200 instead of 206), so the caller can degrade
     * to single-connection.
     */
    fun openRange(
        server: Server,
        path: String,
        start: Long,
        endExclusive: Long
    ): DownloadStream {
        val range = if (endExclusive == Long.MAX_VALUE) {
            "bytes=$start-"
        } else {
            "bytes=$start-${endExclusive - 1}"
        }
        val connection = openFollowingRedirects(
            server, path,
            rangeHeader = range
        ).connection
        try {
            val code = connection.responseCode
            if (code == 416) {
                throw RangeNotSatisfiableException(
                    unsatisfiedTotal(connection)
                )
            }
            if (code != 206) {
                throw HttpServerException(
                    "Server does not support range requests " +
                        "(answered $code)."
                )
            }
            val rangeHeader = connection.getHeaderField("Content-Range")
            val rangeStart = rangeHeader
                ?.substringAfter("bytes ", "")
                ?.substringBefore('-')?.toLongOrNull()
            if (rangeStart != null && rangeStart != start) {
                throw HttpServerException(
                    "Server sent the wrong byte range."
                )
            }
            val total = rangeHeader
                ?.substringAfterLast('/')?.toLongOrNull() ?: 0
            return DownloadStream(
                connection, connection.inputStream, true, total
            )
        } catch (e: HttpServerException) {
            connection.disconnect()
            throw e
        } catch (e: Exception) {
            connection.disconnect()
            throw HttpServerException(friendlyError(server, e), e)
        }
    }

    /** True when the server honours Range (206) for this file. */
    fun supportsRanges(server: Server, path: String): Boolean {
        val connection = try {
            openFollowingRedirects(
                server, path, rangeHeader = "bytes=0-0"
            ).connection
        } catch (_: Exception) {
            return false
        }
        return try {
            connection.responseCode == 206
        } catch (_: Exception) {
            false
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Fetch a small file (poster image) into memory, following
     * redirects with auth kept same-host. Null on any failure or
     * when the file exceeds [maxBytes]; never throws.
     */
    fun fetchBytes(server: Server, path: String, maxBytes: Int): ByteArray? {
        val connection = try {
            openFollowingRedirects(server, path).connection
        } catch (_: Exception) {
            return null
        }
        return try {
            if (connection.responseCode !in 200..299) {
                null
            } else {
                val bytes = connection.inputStream.use { input ->
                    readLimited(input, maxBytes + 1)
                }
                if (bytes.size > maxBytes) null else bytes
            }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    /** Download a small file (external subtitle) into the cache. */
    fun fetchToFile(server: Server, path: String, target: File): Boolean {
        val connection = try {
            openFollowingRedirects(server, path).connection
        } catch (_: Exception) {
            return false
        }
        try {
            if (connection.responseCode !in 200..299) return false
            target.parentFile?.mkdirs()
            var copied = 0L
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        copied += read
                        if (copied > MAX_SUBTITLE_BYTES) {
                            target.delete()
                            return false
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            return copied > 0
        } catch (_: Exception) {
            return false
        } finally {
            connection.disconnect()
        }
    }
}
