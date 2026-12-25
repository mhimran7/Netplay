package com.wistream.app.data

import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

class FtpException(message: String, cause: Throwable? = null) :
    IOException(message, cause)

/**
 * Thin wrapper over commons-net FTPClient. Every operation opens its
 * own connection: FTP has no multiplexing, and a fresh connection per
 * stream is what makes seek (restart offset) and source fallback
 * reliable. Passwords are never put into URLs or log messages.
 */
object Ftp {

    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val SOCKET_TIMEOUT_MS = 30_000
    private const val MAX_SUBTITLE_BYTES = 5L * 1024 * 1024

    fun connect(
        server: Server,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS
    ): FTPClient {
        val client = FTPClient()
        client.controlEncoding = "UTF-8"
        client.connectTimeout = connectTimeoutMs
        client.setSoTimeout(SOCKET_TIMEOUT_MS)
        client.bufferSize = 256 * 1024
        try {
            client.connect(server.host, server.port)
            if (!FTPReply.isPositiveCompletion(client.replyCode)) {
                throw FtpException(
                    "Server refused the connection (code ${client.replyCode})."
                )
            }
            val user = if (server.username.isBlank()) "anonymous" else server.username
            val pass = if (server.username.isBlank()) "wistream@example.com"
            else server.password
            if (!client.login(user, pass)) {
                throw FtpException(
                    if (server.username.isBlank()) {
                        "This server does not allow anonymous login. " +
                            "Add it manually with a username and password."
                    } else {
                        "Login failed. Check the username and password."
                    }
                )
            }
            client.enterLocalPassiveMode()
            client.setFileType(FTP.BINARY_FILE_TYPE)
            return client
        } catch (e: FtpException) {
            runCatching { client.disconnect() }
            throw e
        } catch (e: Exception) {
            runCatching { client.disconnect() }
            throw FtpException(friendlyError(server, e), e)
        }
    }

    fun disconnectQuietly(client: FTPClient?) {
        if (client == null) return
        try {
            if (client.isConnected) {
                runCatching { client.logout() }
                client.disconnect()
            }
        } catch (_: Exception) {
            // Closing must never mask the real result.
        }
    }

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

    /** Connect, log in and list the base path. Throws FtpException. */
    fun testConnection(server: Server): String {
        val client = connect(server)
        try {
            val base = normalizeBase(server.basePath)
            val files = client.listFiles(base)
            if (files == null) {
                throw FtpException("Connected, but folder $base could not be read.")
            }
            return "Connected. ${files.size} items in $base."
        } finally {
            disconnectQuietly(client)
        }
    }

    fun normalizeBase(basePath: String): String =
        ServerPaths.normalizeBasePath(basePath)

    private fun joinPath(dir: String, name: String): String =
        if (dir == "/") "/$name" else "$dir/$name"

    /** Result of a crawl, mirroring the HTTP crawler. */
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
        val cancelled: Boolean = false
    )

    /**
     * Crawl with the fair scheduler (round-robin across top-level
     * categories, Season/series folders first), streaming batches
     * into the library while scanning continues.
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
        val client = connect(server)
        var lastFetchError: String? = null
        try {
            val base = normalizeBase(server.basePath)
            val outcome = CrawlTraversal.traverse(
                basePath = base,
                normalizeDir = { normalizeBase(it) },
                fetch = { dir ->
                    // One retry for transient FTP failures before
                    // counting the folder unreadable.
                    var listed: Array<org.apache.commons.net.ftp.FTPFile>? =
                        null
                    var lastError: Exception? = null
                    for (attempt in 0..1) {
                        try {
                            listed = client.listFiles(dir.path)
                            lastError = null
                            break
                        } catch (e: Exception) {
                            lastError = e
                            if (attempt == 0) Thread.sleep(1_000)
                        }
                    }
                    if (listed == null) {
                        lastFetchError = lastError?.message
                            ?: "FTP code ${client.replyCode}"
                        // One unreadable folder must not kill the scan.
                        if (dir.depth == 0 && lastError != null) {
                            throw lastError
                        }
                        return@traverse null
                    }
                    val entries = listed
                    entries.mapNotNull { entry ->
                        val name = entry.name ?: return@mapNotNull null
                        if (name == "." || name == "..") {
                            return@mapNotNull null
                        }
                        // Symbolic links are skipped: they can loop
                        // forever or point outside the library.
                        if (!entry.isDirectory && !entry.isFile) {
                            return@mapNotNull null
                        }
                        CrawlEntry(
                            name = name,
                            path = joinPath(dir.path, name),
                            isDirectory = entry.isDirectory,
                            sizeBytes = entry.size
                        )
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
                cancelled = outcome.cancelled
            )
        } finally {
            disconnectQuietly(client)
        }
    }

    /**
     * Open a readable stream at [offset] for playback. The caller
     * owns the returned pair and must close the stream, then call
     * [closeStream] so the FTP command completes cleanly.
     */
    fun openStream(
        server: Server,
        path: String,
        offset: Long
    ): Pair<FTPClient, InputStream> {
        val client = connect(server)
        try {
            if (offset > 0) client.restartOffset = offset
            val stream = client.retrieveFileStream(path)
                ?: throw FtpException(
                    "Server would not open the file (code ${client.replyCode})."
                )
            return client to stream
        } catch (e: Exception) {
            disconnectQuietly(client)
            if (e is FtpException) throw e
            throw FtpException(friendlyError(server, e), e)
        }
    }

    fun closeStream(client: FTPClient?, stream: InputStream?) {
        try {
            stream?.close()
        } catch (_: Exception) {
        }
        try {
            client?.completePendingCommand()
        } catch (_: Exception) {
        }
        disconnectQuietly(client)
    }

    /**
     * Abort a stream mid-file (segmented download segment end or
     * pause): close and disconnect without completing the pending
     * command, which would wait for the rest of the file.
     */
    fun abortStream(client: FTPClient?, stream: InputStream?) {
        try {
            stream?.close()
        } catch (_: Exception) {
        }
        disconnectQuietly(client)
    }

    /**
     * Fetch a small file (poster image) into memory. Null on any
     * failure or when the file exceeds [maxBytes]; never throws.
     * Aborts the transfer as soon as the cap is passed.
     */
    fun fetchBytes(server: Server, path: String, maxBytes: Int): ByteArray? {
        val opened = try {
            openStream(server, path, 0)
        } catch (_: Exception) {
            return null
        }
        val (client, stream) = opened
        return try {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            var total = 0
            var overCap = false
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    overCap = true
                    break
                }
                out.write(buffer, 0, read)
            }
            if (overCap) null else out.toByteArray()
        } catch (_: Exception) {
            null
        } finally {
            closeStream(client, stream)
        }
    }

    /** Download a small file (external subtitle) into the cache. */
    fun fetchToFile(server: Server, path: String, target: File): Boolean {
        val (client, stream) = openStream(server, path, 0)
        try {
            target.parentFile?.mkdirs()
            var copied = 0L
            stream.use { input ->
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
        } finally {
            closeStream(client, null)
        }
    }
}
