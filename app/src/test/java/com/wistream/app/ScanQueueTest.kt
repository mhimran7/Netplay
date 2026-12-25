package com.wistream.app

import com.wistream.app.data.HttpFiles
import com.wistream.app.data.ScanQueue
import com.wistream.app.data.ScanRequestResult
import com.wistream.app.data.Server
import com.wistream.app.data.ServerPaths
import com.wistream.app.data.ServerProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanQueueTest {

    @Test
    fun fourthServerQueuesVisiblyInOrder() {
        val queue = ScanQueue(maxConcurrent = 3)
        assertEquals(ScanRequestResult.STARTED, queue.request(1))
        assertEquals(ScanRequestResult.STARTED, queue.request(2))
        assertEquals(ScanRequestResult.STARTED, queue.request(3))
        // Same host, another folder: waits, but visibly, in line.
        assertEquals(ScanRequestResult.QUEUED, queue.request(4))
        assertEquals(ScanRequestResult.QUEUED, queue.request(5))
        assertEquals(listOf(4L, 5L), queue.queuedIds)
        assertEquals(1, queue.queuePosition(4))
        assertEquals(2, queue.queuePosition(5))
    }

    @Test
    fun rescanWhileQueuedOrScanningMakesNoDuplicate() {
        val queue = ScanQueue(maxConcurrent = 1)
        queue.request(1)
        queue.request(2)
        assertEquals(
            ScanRequestResult.ALREADY_ACTIVE, queue.request(1)
        )
        assertEquals(
            ScanRequestResult.ALREADY_ACTIVE, queue.request(2)
        )
        assertEquals(listOf(2L), queue.queuedIds)
    }

    @Test
    fun finishPromotesNextInFifoOrder() {
        val queue = ScanQueue(maxConcurrent = 2)
        queue.request(1); queue.request(2)
        queue.request(3); queue.request(4)
        assertEquals(3L, queue.finish(1))
        assertEquals(listOf(4L), queue.queuedIds)
        assertEquals(4L, queue.finish(2))
        assertEquals(emptyList<Long>(), queue.queuedIds)
        assertNull(queue.finish(3))
        // After finishing, the same server can be asked again
        // (no stale active entry blocking Rescan).
        assertEquals(ScanRequestResult.STARTED, queue.request(3))
    }

    @Test
    fun cancelQueuedMovesLineUpAndCancelRunningPromotes() {
        val queue = ScanQueue(maxConcurrent = 1)
        queue.request(1); queue.request(2); queue.request(3)
        assertNull(queue.cancel(2))
        assertEquals(listOf(3L), queue.queuedIds)
        assertEquals(1, queue.queuePosition(3))
        assertEquals(3L, queue.cancel(1))
        assertEquals(emptyList<Long>(), queue.queuedIds)
        // Cancelled server can be re-added later.
        assertEquals(ScanRequestResult.QUEUED, queue.request(2))
    }

    @Test
    fun sameHostScansOneAtATimeOtherHostsNotBlocked() {
        val queue = ScanQueue(maxConcurrent = 2, maxPerHost = 1)
        assertEquals(
            ScanRequestResult.STARTED, queue.request(1, "isp.example")
        )
        // Second folder on the same host waits, even though a
        // global slot is free.
        assertEquals(
            ScanRequestResult.QUEUED, queue.request(2, "isp.example")
        )
        // A different host is not blocked behind it.
        assertEquals(
            ScanRequestResult.STARTED, queue.request(3, "lan.example")
        )
        assertEquals(
            ScanRequestResult.QUEUED, queue.request(4, "other.example")
        )
        // Host slot frees: the same-host server goes next (FIFO
        // among eligible), ahead of the later other-host one.
        assertEquals(2L, queue.finish(1))
        assertEquals(listOf(4L), queue.queuedIds)
        assertEquals(4L, queue.finish(3))
    }

    @Test
    fun gzipOnlyForPlainListingGets() {
        // Null = header unset, platform negotiates gzip.
        assertNull(HttpFiles.acceptEncoding(true, null))
        assertEquals(
            "identity", HttpFiles.acceptEncoding(true, "bytes=0-0")
        )
        assertEquals(
            "identity", HttpFiles.acceptEncoding(false, null)
        )
    }

    @Test
    fun folderWithSpacesAndParenthesesEncodesOnce() {
        val decoded = "/Library/Animation Movies (1080p)"
        val encoded = "/Library/Animation%20Movies%20%281080p%29"
        val expected = "/Library/Animation%20Movies%20(1080p)"
        assertEquals(expected, HttpFiles.encodePath(decoded))
        // Already-encoded input must not double-encode (%2520).
        assertEquals(expected, HttpFiles.encodePath(encoded))
        assertEquals("/", HttpFiles.encodePath("/"))
        assertEquals(
            "/Hindi%20Movies/(1995)%20%26%20Before/",
            HttpFiles.encodePath("/Hindi Movies/(1995) & Before/")
        )
    }

    @Test
    fun specialCharFoldersEncodeOnce() {
        // Screenshot folders: &, ◆, — plus +, #, %, [ ].
        assertEquals(
            "/Anime%20%26%20Cartoon%20TV%20Series/",
            HttpFiles.encodePath("/Anime & Cartoon TV Series/")
        )
        assertEquals(
            "/Anime-TV%20Series%20%E2%97%86%20N%20%E2%80%94%20S/",
            HttpFiles.encodePath("/Anime-TV Series ◆ N — S/")
        )
        // Already-encoded form encodes identically (no %2526).
        assertEquals(
            HttpFiles.encodePath("/Anime & Cartoon TV Series/"),
            HttpFiles.encodePath(
                "/Anime%20%26%20Cartoon%20TV%20Series/"
            )
        )
        assertEquals(
            "/A%2BB/%23Tag/100%25%20Anime/%5BGroup%5D%20Show/",
            HttpFiles.encodePath("/A+B/#Tag/100% Anime/[Group] Show/")
        )
        assertEquals(
            "/It%27s%20Fine/",
            HttpFiles.encodePath("/It's Fine/")
        )
    }

    @Test
    fun urlForFolderServerIsRequestReady() {
        val server = Server(
            protocol = ServerProtocol.HTTP,
            name = "files",
            host = "files.example.com",
            port = 80,
            basePath = "/Library/Animation Movies (1080p)"
        )
        assertEquals(
            "http://files.example.com/Library/" +
                "Animation%20Movies%20(1080p)",
            HttpFiles.urlFor(server, server.basePath)
        )
        val encoded = server.copy(
            basePath = "/Library/Animation%20Movies%20%281080p%29"
        )
        assertEquals(
            HttpFiles.urlFor(server, server.basePath),
            HttpFiles.urlFor(encoded, encoded.basePath)
        )
    }

    @Test
    fun displayPathsAreDecodedStoredPathsUnchanged() {
        assertEquals(
            "/Hindi Movies/(1995) & Before/",
            ServerPaths.displayFolder(
                "/Hindi%20Movies/%281995%29%20%26%20Before"
            )
        )
        val server = Server(
            protocol = ServerProtocol.HTTP,
            name = "files",
            host = "files.example.com",
            port = 80,
            basePath = "/Library/Animation%20Movies%20%281080p%29"
        )
        assertEquals(
            "http://files.example.com/Library/" +
                "Animation Movies (1080p)",
            server.displayAddress
        )
        // Stored path keeps its encoding.
        assertEquals(
            "/Library/Animation%20Movies%20%281080p%29",
            server.basePath
        )
    }
}
