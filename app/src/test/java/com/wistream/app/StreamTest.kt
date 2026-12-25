package com.wistream.app

import com.wistream.app.data.HomeContinueStreams
import com.wistream.app.data.NetworkStream
import com.wistream.app.data.RecentStreams
import com.wistream.app.data.ServerProtocol
import com.wistream.app.data.StreamKind
import com.wistream.app.data.StreamResume
import com.wistream.app.data.StreamUrls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamTest {

    @Test
    fun httpFileIsDownloadableWithSuggestedTitle() {
        val parsed = StreamUrls.parse(
            "http://192.168.1.5:8080/movies/The.Movie.2024.1080p.mkv"
        )
        assertEquals(StreamKind.FILE, parsed.kind)
        assertTrue(parsed.downloadable)
        assertEquals("192.168.1.5", parsed.host)
        assertEquals(8080, parsed.port)
        assertEquals("The.Movie.2024.1080p.mkv", parsed.fileName)
        assertEquals("The Movie 2024 1080p", parsed.suggestedTitle)
        assertEquals(
            "http://192.168.1.5:8080/movies/The.Movie.2024.1080p.mkv",
            parsed.displayUrl
        )
    }

    @Test
    fun hlsAndDashArePlayOnly() {
        val hls = StreamUrls.parse(
            "https://cdn.example.com/live/channel.m3u8?token=abc"
        )
        assertEquals(StreamKind.HLS, hls.kind)
        assertFalse(hls.downloadable)
        assertEquals("channel", hls.suggestedTitle)
        assertEquals("token=abc", hls.query)

        val dash = StreamUrls.parse("https://cdn.example.com/v/manifest.mpd")
        assertEquals(StreamKind.DASH, dash.kind)
        assertFalse(dash.downloadable)
        // Generic manifest name falls back to the host as title.
        assertEquals("cdn.example.com", dash.suggestedTitle)
    }

    @Test
    fun rtspDefaultsPort554AndIsPlayOnly() {
        val rtsp = StreamUrls.parse("rtsp://camera.local/live/main")
        assertEquals(StreamKind.RTSP, rtsp.kind)
        assertEquals(554, rtsp.port)
        assertFalse(rtsp.downloadable)
        assertNull(rtsp.syntheticServer())
    }

    @Test
    fun ftpFileUsesDecodedPathForSyntheticSource() {
        val ftp = StreamUrls.parse(
            "ftp://ftp.example.com/pub/My%20Movie.mkv"
        )
        assertEquals(StreamKind.FILE, ftp.kind)
        assertTrue(ftp.downloadable)
        assertEquals(21, ftp.port)
        val server = ftp.syntheticServer()
        assertNotNull(server)
        assertEquals(ServerProtocol.FTP, server!!.protocol)
        assertEquals("/pub/My Movie.mkv", ftp.syntheticSource().path)
        assertEquals("My Movie.mkv", ftp.fileName)
    }

    @Test
    fun credentialsNeverInDisplayUrlOrTitle() {
        val parsed = StreamUrls.parse(
            "https://user:s3cret@files.example.com/a/movie.mp4"
        )
        assertEquals("user", parsed.username)
        assertEquals("s3cret", parsed.password)
        assertTrue(parsed.hasCredentials)
        assertFalse(parsed.displayUrl.contains("s3cret"))
        assertFalse(parsed.displayUrl.contains("user"))
        assertFalse(parsed.suggestedTitle.contains("s3cret"))
        // Full URL round-trips for playback.
        assertEquals(
            "https://user:s3cret@files.example.com/a/movie.mp4",
            parsed.url
        )
        val server = parsed.syntheticServer()!!
        assertEquals("user", server.username)
        assertEquals("s3cret", server.password)
        assertFalse(server.displayAddress.contains("s3cret"))
    }

    @Test
    fun joinCredentialsEncodesSpecialCharacters() {
        val joined = StreamUrls.joinCredentials(
            "https://example.com/movie.mp4", "a@b", "p:ss/word"
        )
        val parsed = StreamUrls.parse(joined)
        assertEquals("a@b", parsed.username)
        assertEquals("p:ss/word", parsed.password)
        assertEquals(
            "https://example.com/movie.mp4", parsed.displayUrl
        )
    }

    @Test
    fun missingSchemeOnHostLikeAddressBecomesHttps() {
        val parsed = StreamUrls.parse("example.com/movie.mp4")
        assertEquals("https", parsed.scheme)
        assertEquals(443, parsed.port)
    }

    @Test
    fun spacesInPathAreEncoded() {
        val parsed = StreamUrls.parse(
            "http://example.com/my movie file.mp4"
        )
        assertEquals("/my%20movie%20file.mp4", parsed.path)
        assertEquals("my movie file.mp4", parsed.fileName)
    }

    @Test
    fun queryStringKeptForHttpSourcePath() {
        val parsed = StreamUrls.parse(
            "https://example.com/download?id=42&name=movie.mkv"
        )
        assertEquals(StreamKind.FILE, parsed.kind)
        assertEquals(
            "/download?id=42&name=movie.mkv",
            parsed.syntheticSource().path
        )
    }

    @Test
    fun invalidUrlsGiveClearErrors() {
        assertNotNull(StreamUrls.errorOf(""))
        assertNotNull(StreamUrls.errorOf("not a url"))
        assertNotNull(StreamUrls.errorOf("movie.mp4"))
        assertTrue(
            StreamUrls.errorOf("magnet:?xt=urn:btih:abc")!!
                .contains("Unsupported")
        )
        assertNotNull(StreamUrls.errorOf("http://"))
        assertNotNull(StreamUrls.errorOf("http://example.com:99999/x.mp4"))
        assertNotNull(StreamUrls.errorOf("http://example.com:abc/x.mp4"))
        assertNull(StreamUrls.errorOf("https://example.com/x.mp4"))
    }

    @Test
    fun ipv6HostParses() {
        val parsed = StreamUrls.parse("http://[::1]:8080/movie.mp4")
        assertEquals("::1", parsed.host)
        assertEquals(8080, parsed.port)
        assertEquals("http://[::1]:8080/movie.mp4", parsed.displayUrl)
    }

    @Test
    fun resumeRules() {
        assertEquals(
            60_000L,
            StreamResume.startPositionMs(60_000, 3_600_000, true)
        )
        assertEquals(
            0L, StreamResume.startPositionMs(60_000, 3_600_000, false)
        )
        // Live / unknown duration never resumes.
        assertEquals(0L, StreamResume.startPositionMs(60_000, 0, true))
        // Nearly finished restarts.
        assertEquals(
            0L,
            StreamResume.startPositionMs(3_590_000, 3_600_000, true)
        )
        assertTrue(StreamResume.isResumable(60_000, 3_600_000))
        assertFalse(StreamResume.isResumable(5_000, 3_600_000))
        assertFalse(StreamResume.isResumable(60_000, 0))
    }

    @Test
    fun recentListDedupesAndCaps() {
        var recent = emptyList<String>()
        for (i in 1..12) {
            recent = RecentStreams.addRecent(recent, "url$i") { it }
        }
        assertEquals(RecentStreams.MAX_RECENT, recent.size)
        assertEquals("url12", recent.first())
        recent = RecentStreams.addRecent(recent, "url5") { it }
        assertEquals("url5", recent.first())
        assertEquals(1, recent.count { it == "url5" })
    }

    @Test
    fun homeContinueStreamsMergeSavedAndResumableOnce() {
        fun stream(
            id: Long, saved: Boolean, positionMs: Long = 0,
            lastPlayedAt: Long = 0, createdAt: Long = 0
        ) = NetworkStream(
            id = id, title = "S$id", url = "http://h/$id.mkv",
            displayUrl = "http://h/$id.mkv", kind = StreamKind.FILE,
            saved = saved, positionMs = positionMs,
            durationMs = 3_600_000, lastPlayedAt = lastPlayedAt,
            createdAt = createdAt
        )
        val merged = HomeContinueStreams.merged(
            saved = listOf(
                stream(1, saved = true, positionMs = 600_000,
                    lastPlayedAt = 100),
                stream(2, saved = true, createdAt = 50),
                stream(3, saved = true, createdAt = 80)
            ),
            recent = listOf(
                // Same stream as saved id 1: must appear once.
                stream(1, saved = true, positionMs = 600_000,
                    lastPlayedAt = 100),
                stream(4, saved = false, positionMs = 900_000,
                    lastPlayedAt = 200),
                // Unsaved and not resumable: not shown.
                stream(5, saved = false, positionMs = 0,
                    lastPlayedAt = 300)
            )
        )
        // Resumable first by recency, then saved newest first.
        assertEquals(listOf(4L, 1L, 3L, 2L), merged.map { it.id })
        assertTrue(
            HomeContinueStreams.merged(emptyList(), emptyList())
                .isEmpty()
        )
    }
}
