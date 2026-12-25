package com.wistream.app

import com.wistream.app.data.HttpFiles
import com.wistream.app.data.Server
import com.wistream.app.data.ServerListParser
import com.wistream.app.data.ServerPaths
import com.wistream.app.data.ServerProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportTest {

    @Test
    fun extractsUrlsFromMessyText() {
        val text = """
            Working (3) Not Working (1)
            Alpha FILE ftp://files.example.com/movies
            Beta http://192.168.1.10:8080/media/
            Gamma https://media.example.org/
            Some random words with no address at all.
        """.trimIndent()
        val result = ServerListParser.extract(text)
        assertEquals(3, result.servers.size)
        val byHost = result.servers.associateBy { it.host }
        assertEquals(ServerProtocol.FTP, byHost["files.example.com"]?.protocol)
        assertEquals("/movies", byHost["files.example.com"]?.basePath)
        assertEquals(ServerProtocol.HTTP, byHost["192.168.1.10"]?.protocol)
        assertEquals(8080, byHost["192.168.1.10"]?.port)
        assertEquals(ServerProtocol.HTTPS, byHost["media.example.org"]?.protocol)
        assertFalse(result.truncated)
    }

    @Test
    fun namePipeAddressKeepsName() {
        val result = ServerListParser.extract(
            "My ISP Server | http://10.0.0.5/\nOther | ftp.example.net"
        )
        assertEquals(2, result.servers.size)
        assertEquals("My ISP Server", result.servers[0].name)
        assertEquals("10.0.0.5", result.servers[0].host)
        assertEquals("Other", result.servers[1].name)
        // Bare ftp.* host guesses FTP.
        assertEquals(ServerProtocol.FTP, result.servers[1].protocol)
        assertTrue(result.servers[1].protocolGuessed)
    }

    @Test
    fun bareIpAndDomainGuessHttp() {
        val result = ServerListParser.extract(
            "try 172.16.0.9 or files.example.com:8000/movies please"
        )
        assertEquals(2, result.servers.size)
        assertTrue(result.servers.all { it.protocol == ServerProtocol.HTTP })
        assertTrue(result.servers.all { it.protocolGuessed })
        assertEquals(8000, result.servers[1].port)
        assertEquals("/movies", result.servers[1].basePath)
    }

    @Test
    fun duplicatesAndJunkAreDropped() {
        val text = """
            http://files.example.com/
            http://files.example.com/
            Midnight.Harbor.2026.1080p.mkv
            version 1.2.3 is out, mail me at home
            http://files.example.com/
        """.trimIndent()
        val result = ServerListParser.extract(text)
        assertEquals(1, result.servers.size)
        assertEquals("files.example.com", result.servers[0].host)
    }

    @Test
    fun userinfoIsLiftedOutOfUrl() {
        val result = ServerListParser.extract(
            "http://user:secret@files.example.com/media"
        )
        assertEquals(1, result.servers.size)
        val server = result.servers[0]
        assertEquals("user", server.username)
        assertEquals("secret", server.password)
        assertFalse(server.displayAddress.contains("secret"))
        assertEquals("http://files.example.com/media", server.displayAddress)
    }

    @Test
    fun fileLinkBecomesFolder() {
        val result = ServerListParser.extract(
            "http://files.example.com/movies/Midnight.Harbor.mkv"
        )
        assertEquals("/movies", result.servers[0].basePath)
    }

    @Test
    fun capIsReported() {
        val text = (1..250).joinToString("\n") { "http://host$it.example.com/" }
        val result = ServerListParser.extract(text)
        assertEquals(250, result.totalFound)
        assertEquals(ServerListParser.MAX_SERVERS, result.servers.size)
        assertTrue(result.truncated)
    }

    @Test
    fun invalidAddressesRejected() {
        val result = ServerListParser.extract(
            "http://999.1.1.1/ and http://host:99999/ and notaurl"
        )
        assertTrue(result.servers.isEmpty())
    }

    // ---- HTTP listing parsing ----------------------------------------

    @Test
    fun apacheListing() {
        val html = """
            <html><head><title>Index of /movies</title></head><body>
            <h1>Index of /movies</h1>
            <a href="?C=N;O=D">Name</a>
            <a href="/">Parent Directory</a>
            <a href="Action/">Action/</a> 2026-01-01 10:00 -
            <a href="Midnight%20Harbor%202026.mkv">Midnight Harbor 2026.mkv</a>
              2026-01-02 11:00 1.4G
            <a href="Midnight%20Harbor%202026.srt">Midnight Harbor 2026.srt</a>
              2026-01-02 11:00 92K
            </body></html>
        """.trimIndent()
        val entries = HttpFiles.parseListing(html, "/movies", "files.example.com")
        assertEquals(3, entries.size)
        val dir = entries.first { it.isDirectory }
        assertEquals("/movies/Action/", dir.path)
        val movie = entries.first { it.name.endsWith(".mkv") }
        assertEquals("Midnight Harbor 2026.mkv", movie.name)
        assertEquals("/movies/Midnight%20Harbor%202026.mkv", movie.path)
        assertTrue(movie.sizeBytes > 1_000_000_000)
        assertTrue(HttpFiles.looksLikeListing(html))
    }

    @Test
    fun nginxListingSkipsParentAndSort() {
        val html = """
            <html><head><title>Index of /</title></head><body>
            <h1>Index of /</h1><hr><pre>
            <a href="../">../</a>
            <a href="Series/">Series/</a> 01-Jan-2026 10:00 -
            <a href="Monsoon%20City.mp4">Monsoon City.mp4</a>
              02-Jan-2026 11:00 700M
            </pre><hr></body></html>
        """.trimIndent()
        val entries = HttpFiles.parseListing(html, "/", "files.example.com")
        assertEquals(2, entries.size)
        assertEquals("/Series/", entries[0].path)
        assertEquals("Monsoon City.mp4", entries[1].name)
        assertTrue(entries[1].sizeBytes in 600_000_000..800_000_000)
    }

    @Test
    fun listingIgnoresOtherHosts() {
        val html = """
            <a href="http://other.example.net/evil.mkv">evil</a>
            <a href="http://files.example.com/good.mkv">good</a>
            <a href="/local.mkv">local</a>
        """.trimIndent()
        val entries = HttpFiles.parseListing(html, "/", "files.example.com")
        assertEquals(2, entries.size)
        assertTrue(entries.none { it.path.contains("evil") })
    }

    @Test
    fun websiteIsNotAListing() {
        val html = """
            <html><body><h1>Welcome</h1>
            <a href="/about">About</a><a href="/contact">Contact</a>
            </body></html>
        """.trimIndent()
        assertFalse(HttpFiles.looksLikeListing(html))
    }

    @Test
    fun resolvePathNormalizesDots() {
        assertEquals(
            "/movies/Action/",
            HttpFiles.resolvePath("/movies/", "Action/")
        )
        assertEquals(
            "/movies/a.mkv",
            HttpFiles.resolvePath("/movies/sub/", "../a.mkv")
        )
        assertEquals("/x.mkv", HttpFiles.resolvePath("/", "/x.mkv"))
    }

    // ---- pasted URL -> protocol/port (server form) -------------------

    @Test
    fun pastedUrlSelectsProtocolAndDefaultPort() {
        val http = ServerListParser.parseAddress(
            "http://files.example.com/movies", null
        )!!
        assertEquals(ServerProtocol.HTTP, http.protocol)
        assertEquals(80, http.port)
        assertFalse(http.explicitPort)
        assertEquals("files.example.com", http.host)
        assertEquals("/movies", http.basePath)

        val https = ServerListParser.parseAddress(
            "https://files.example.com:8443/media/", null
        )!!
        assertEquals(ServerProtocol.HTTPS, https.protocol)
        assertEquals(8443, https.port)
        assertTrue(https.explicitPort)
        assertEquals("/media", https.basePath)

        val ftp = ServerListParser.parseAddress(
            "ftp://files.example.com/", null
        )!!
        assertEquals(ServerProtocol.FTP, ftp.protocol)
        assertEquals(21, ftp.port)
        assertEquals("/", ftp.basePath)
    }

    @Test
    fun chipSwitchSwapsOnlyDefaultPorts() {
        assertEquals(
            80,
            ServerProtocol.portAfterChipSwitch(21, ServerProtocol.HTTP)
        )
        assertEquals(
            443,
            ServerProtocol.portAfterChipSwitch(80, ServerProtocol.HTTPS)
        )
        assertEquals(
            21,
            ServerProtocol.portAfterChipSwitch(443, ServerProtocol.FTP)
        )
        assertEquals(
            80,
            ServerProtocol.portAfterChipSwitch(80, ServerProtocol.HTTP)
        )
        // Custom port typed by the user is kept.
        assertEquals(
            8080,
            ServerProtocol.portAfterChipSwitch(8080, ServerProtocol.HTTP)
        )
        assertEquals(
            2121,
            ServerProtocol.portAfterChipSwitch(2121, ServerProtocol.HTTPS)
        )
        assertEquals(
            80,
            ServerProtocol.portAfterChipSwitch(null, ServerProtocol.HTTP)
        )
    }

    // ---- path normalization -------------------------------------------

    @Test
    fun basePathNormalization() {
        assertEquals("/", ServerPaths.normalizeBasePath(""))
        assertEquals("/", ServerPaths.normalizeBasePath(null))
        assertEquals("/", ServerPaths.normalizeBasePath("/"))
        assertEquals("/", ServerPaths.normalizeBasePath("/."))
        assertEquals("/", ServerPaths.normalizeBasePath("/.."))
        assertEquals("/", ServerPaths.normalizeBasePath("."))
        assertEquals("/", ServerPaths.normalizeBasePath(".."))
        assertEquals("/", ServerPaths.normalizeBasePath("/%2e/"))
        assertEquals("/movies", ServerPaths.normalizeBasePath("movies"))
        assertEquals("/movies", ServerPaths.normalizeBasePath("/movies"))
        assertEquals("/movies", ServerPaths.normalizeBasePath("/movies//"))
        assertEquals(
            "/movies/Action",
            ServerPaths.normalizeBasePath("/movies/./Action/")
        )
        assertEquals(
            "/Series",
            ServerPaths.normalizeBasePath("/movies/../Series")
        )
        assertEquals("/etc", ServerPaths.normalizeBasePath("/../../etc"))
        // Encoded names survive untouched.
        assertEquals(
            "/My%20Movies",
            ServerPaths.normalizeBasePath("/My%20Movies/")
        )
        // A folder with a dot in its name is not a dot segment.
        assertEquals(
            "/movies.v1",
            ServerPaths.normalizeBasePath("/movies.v1")
        )
        // File links become their folder only when asked.
        assertEquals(
            "/movies",
            ServerPaths.normalizeBasePath(
                "/movies/index.html", fileLinkToFolder = true
            )
        )
        assertEquals(
            "/movies/index.html",
            ServerPaths.normalizeBasePath("/movies/index.html")
        )
        assertEquals("/", ServerPaths.displayFolder("/."))
        assertEquals("/movies/", ServerPaths.displayFolder("/movies"))
    }

    @Test
    fun dotPathsInPastedAddressesBecomeRoot() {
        assertEquals(
            "/",
            ServerListParser.parseAddress(
                "http://files.example.com/.", null
            )?.basePath
        )
        assertEquals(
            "/",
            ServerListParser.parseAddress(
                "http://files.example.com/movies/..", null
            )?.basePath
        )
        val result = ServerListParser.extract("http://files.example.com/.")
        assertEquals("/", result.servers[0].basePath)
        assertEquals(
            "http://files.example.com",
            result.servers[0].displayAddress
        )
    }

    // ---- redirects ------------------------------------------------------

    @Test
    fun redirectResolution() {
        assertEquals(
            "http://files.example.com/movies/",
            HttpFiles.resolveRedirect("http://files.example.com/", "movies/")
        )
        assertEquals(
            "http://files.example.com/movies/Action/",
            HttpFiles.resolveRedirect(
                "http://files.example.com/movies/", "Action/"
            )
        )
        assertEquals(
            "http://files.example.com/Series/",
            HttpFiles.resolveRedirect(
                "http://files.example.com/movies/", "../Series/"
            )
        )
        assertEquals(
            "https://files.example.com/movies/",
            HttpFiles.resolveRedirect(
                "http://files.example.com/",
                "https://files.example.com/movies/"
            )
        )
        assertEquals(
            "http://other.example.net/media/",
            HttpFiles.resolveRedirect(
                "http://files.example.com/", "//other.example.net/media/"
            )
        )
        assertEquals(
            "http://files.example.com/movies/?page=2",
            HttpFiles.resolveRedirect(
                "http://files.example.com/movies/", "?page=2"
            )
        )
        assertEquals(
            "http://files.example.com/movies/",
            HttpFiles.resolveRedirect(
                "http://files.example.com/", "/movies/#top"
            )
        )
        assertNull(HttpFiles.resolveRedirect("http://h.example.com/", ""))
        assertNull(HttpFiles.resolveRedirect("http://h.example.com/", null))
        assertTrue(HttpFiles.isRedirectCode(301))
        assertTrue(HttpFiles.isRedirectCode(308))
        assertFalse(HttpFiles.isRedirectCode(200))
        assertFalse(HttpFiles.isRedirectCode(404))
        assertEquals(5, HttpFiles.MAX_REDIRECTS)
    }

    @Test
    fun redirectAuthAndDowngradeRules() {
        assertTrue(
            HttpFiles.shouldSendAuth("files.example.com", "FILES.example.com")
        )
        assertFalse(
            HttpFiles.shouldSendAuth("files.example.com", "other.example.net")
        )
        assertFalse(HttpFiles.shouldSendAuth("files.example.com", null))
        assertFalse(HttpFiles.shouldSendAuth("", "files.example.com"))

        // http -> https upgrade anywhere is fine.
        assertNull(
            HttpFiles.redirectBlockReason(
                "http://files.example.com/",
                "https://files.example.com/movies/"
            )
        )
        // https -> http on the same host is followed.
        assertNull(
            HttpFiles.redirectBlockReason(
                "https://files.example.com/",
                "http://files.example.com/movies/"
            )
        )
        // https -> http to another host is blocked.
        assertTrue(
            HttpFiles.redirectBlockReason(
                "https://files.example.com/",
                "http://other.example.net/movies/"
            ) != null
        )
        // Non-HTTP schemes are never followed.
        assertTrue(
            HttpFiles.redirectBlockReason(
                "http://files.example.com/",
                "ftp://files.example.com/movies/"
            ) != null
        )
    }

    @Test
    fun finalUrlAdoption() {
        val original = Server(
            protocol = ServerProtocol.HTTP,
            name = "Mine",
            host = "files.example.com",
            port = 80,
            username = "user",
            password = "secret",
            basePath = "/"
        )
        val upgraded = HttpFiles.serverFromFinalUrl(
            original, "https://files.example.com/movies/"
        )
        assertEquals(ServerProtocol.HTTPS, upgraded.protocol)
        assertEquals(443, upgraded.port)
        assertEquals("/movies", upgraded.basePath)
        // Same host: credentials stay.
        assertEquals("user", upgraded.username)
        assertEquals("secret", upgraded.password)
        assertTrue(
            HttpFiles.redirectNote(original, upgraded)
                ?.contains("https://files.example.com/movies") == true
        )

        val folderOnly = HttpFiles.serverFromFinalUrl(
            original, "http://files.example.com/media/"
        )
        assertEquals("/media", folderOnly.basePath)
        assertTrue(
            HttpFiles.redirectNote(original, folderOnly)
                ?.contains("/media/") == true
        )

        // Cross-host: credentials are dropped, never carried over.
        val moved = HttpFiles.serverFromFinalUrl(
            original, "http://other.example.net/media/"
        )
        assertEquals("other.example.net", moved.host)
        assertEquals("", moved.username)
        assertEquals("", moved.password)

        // Redirect to a listing page adopts its folder.
        val page = HttpFiles.serverFromFinalUrl(
            original, "http://files.example.com/movies/index.html"
        )
        assertEquals("/movies", page.basePath)

        // No change, no note.
        val same = HttpFiles.serverFromFinalUrl(
            original, "http://files.example.com/"
        )
        assertNull(HttpFiles.redirectNote(original, same))
    }
}
