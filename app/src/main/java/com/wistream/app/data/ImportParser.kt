package com.wistream.app.data

import java.net.URLDecoder

/**
 * Extracts server addresses from messy pasted text: a copied checker
 * page, a friend's message, an ISP notice, a plain list. The user
 * should never have to format anything by hand. Pure JVM code, unit
 * tested. Nothing is hardcoded here; every address comes from the
 * user's own paste or file.
 */
data class ImportedServer(
    val name: String,
    val protocol: ServerProtocol,
    /** True when the scheme was guessed from a bare address; the
     *  checker then also tries the other protocol. */
    val protocolGuessed: Boolean,
    val host: String,
    val port: Int,
    val basePath: String,
    val username: String = "",
    val password: String = "",
    /** True when the pasted address itself carried a port. */
    val explicitPort: Boolean = false
) {
    fun toServer(resolvedProtocol: ServerProtocol = protocol): Server = Server(
        protocol = resolvedProtocol,
        name = name,
        host = host,
        port = if (resolvedProtocol == protocol) port else resolvedProtocol.defaultPort,
        username = username,
        password = password,
        basePath = ServerPaths.normalizeBasePath(basePath)
    )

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

    val dedupeKey: String
        get() = "${protocol.name}|${host.lowercase()}|$port|" +
            ServerPaths.normalizeBasePath(basePath)
}

object ServerListParser {

    const val MAX_SERVERS = 200

    data class Result(
        val servers: List<ImportedServer>,
        val totalFound: Int,
        val truncated: Boolean
    )

    private val urlRegex = Regex(
        """(?i)\b(ftp|https?)://[^\s<>"'\)\]}|]+"""
    )
    private val ipv4Regex = Regex(
        """\b(?:\d{1,3}\.){3}\d{1,3}(?::\d{1,5})?(?:/[^\s<>"'\)\]}|]*)?"""
    )
    private val domainRegex = Regex(
        """(?i)\b(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z]{2,24}""" +
            """(?::\d{1,5})?(?:/[^\s<>"'\)\]}|]*)?"""
    )

    // A pasted file name must not be mistaken for a server domain.
    private val fileExtensions = setOf(
        "mkv", "mp4", "avi", "mov", "webm", "ts", "m2ts", "mpg", "mpeg",
        "wmv", "flv", "3gp", "m4v", "rm", "rmvb", "asf", "divx", "vob",
        "ogv", "ogm", "f4v", "mts", "m2v", "qt", "3g2", "wtv", "mxf",
        "mod", "tod", "vro", "dv",
        "srt", "vtt", "ass", "ssa", "sub",
        "mp3", "flac", "jpg", "jpeg", "png", "gif", "zip", "rar", "txt",
        "pdf", "apk", "html", "htm", "php", "css", "js", "json", "xml"
    )

    fun extract(text: String): Result {
        val found = mutableListOf<ImportedServer>()
        val seen = mutableSetOf<String>()

        fun add(candidate: ImportedServer?) {
            if (candidate == null) return
            if (seen.add(candidate.dedupeKey)) found.add(candidate)
        }

        var working = text

        // 1) "Name | address" lines first, so the name is kept.
        val lines = working.lines().toMutableList()
        for (index in lines.indices) {
            val line = lines[index]
            val bar = line.indexOf('|')
            if (bar <= 0) continue
            val name = line.substring(0, bar).trim()
                .trim('-', ':', ' ').take(60)
            val rest = line.substring(bar + 1)
            val address = firstAddressIn(rest) ?: continue
            add(parseAddress(address, name.ifBlank { null }))
            lines[index] = ""
        }
        working = lines.joinToString("\n")

        // 2) Explicit URLs anywhere in the text.
        for (match in urlRegex.findAll(working)) {
            add(parseAddress(match.value, null))
        }
        working = urlRegex.replace(working, " ")

        // 3) Bare IP addresses.
        for (match in ipv4Regex.findAll(working)) {
            add(parseAddress(match.value, null))
        }
        working = ipv4Regex.replace(working, " ")

        // 4) Bare domains.
        for (match in domainRegex.findAll(working)) {
            val token = match.value
            val hostPart = token.substringBefore('/').substringBefore(':')
            val tld = hostPart.substringAfterLast('.').lowercase()
            if (tld in fileExtensions) continue
            // A sentence like "check this.file" is not a server:
            // require a dot-TLD that looks real, already enforced,
            // and skip single-label noise handled by the regex.
            add(parseAddress(token, null))
        }

        val total = found.size
        val capped = found.take(MAX_SERVERS)
        return Result(capped, total, total > MAX_SERVERS)
    }

    private fun firstAddressIn(text: String): String? {
        urlRegex.find(text)?.let { return it.value }
        ipv4Regex.find(text)?.let { return it.value }
        domainRegex.find(text)?.let { match ->
            val hostPart = match.value.substringBefore('/').substringBefore(':')
            if (hostPart.substringAfterLast('.').lowercase() !in fileExtensions) {
                return match.value
            }
        }
        return null
    }

    /**
     * Parse one address token. Accepts scheme URLs with optional
     * userinfo, bare hosts/IPs with optional port and path.
     * Returns null for anything that is not a plausible server.
     */
    fun parseAddress(rawToken: String, givenName: String?): ImportedServer? {
        // Trim sentence punctuation, but keep a trailing "/." or
        // "/.." path segment for the normalizer to resolve.
        var token = rawToken.trim()
        token = if (token.endsWith("/.") || token.endsWith("/..")) {
            token.trimEnd(',', ';', ')', ']', '}', '"', '\'')
        } else {
            token.trimEnd('.', ',', ';', ')', ']', '}', '"', '\'')
        }
        if (token.isEmpty()) return null

        var protocol: ServerProtocol? = null
        var guessed = false
        val schemeMatch = Regex("""(?i)^(ftp|https?)://""").find(token)
        if (schemeMatch != null) {
            protocol = ServerProtocol.fromScheme(schemeMatch.groupValues[1])
            token = token.substring(schemeMatch.value.length)
        }
        if (token.isEmpty()) return null

        // Split path from authority.
        val slash = token.indexOf('/')
        val authority = if (slash >= 0) token.substring(0, slash) else token
        var path = if (slash >= 0) token.substring(slash) else "/"
        path = path.substringBefore('?').substringBefore('#')
        if (path.isEmpty()) path = "/"

        // Userinfo is lifted into credential fields, never kept in
        // the stored address.
        var username = ""
        var password = ""
        var hostPort = authority
        val at = authority.lastIndexOf('@')
        if (at >= 0) {
            val userinfo = authority.substring(0, at)
            hostPort = authority.substring(at + 1)
            username = percentDecode(userinfo.substringBefore(':'))
            password = percentDecode(userinfo.substringAfter(':', ""))
        }

        val host: String
        var port: Int? = null
        if (hostPort.startsWith("[")) {
            // IPv6 literal, e.g. [::1]:8080
            val close = hostPort.indexOf(']')
            if (close < 0) return null
            host = hostPort.substring(1, close).lowercase()
            val rest = hostPort.substring(close + 1)
            if (rest.startsWith(":")) port = rest.substring(1).toIntOrNull()
        } else {
            host = hostPort.substringBefore(':').lowercase()
            if (hostPort.contains(':')) {
                port = hostPort.substringAfter(':').toIntOrNull()
                    ?: return null
            }
        }
        if (host.isBlank() || host.contains(' ') || host.contains('_')) return null
        if (port != null && port !in 1..65535) return null
        if (isIpv4(host) && !validIpv4(host)) return null
        if (!isIpv4(host) && !host.contains('.') && host != "localhost") {
            return null
        }

        if (protocol == null) {
            guessed = true
            protocol = when {
                host.startsWith("ftp.") -> ServerProtocol.FTP
                port == 21 -> ServerProtocol.FTP
                port == 443 -> ServerProtocol.HTTPS
                else -> ServerProtocol.HTTP
            }
        }

        // A pasted link to one file means "scan its folder".
        val basePath = ServerPaths.normalizeBasePath(
            path, fileLinkToFolder = !path.endsWith("/")
        )
        val name = givenName?.takeIf { it.isNotBlank() } ?: host
        return ImportedServer(
            name = name,
            protocol = protocol,
            protocolGuessed = guessed,
            host = host,
            port = port ?: protocol.defaultPort,
            basePath = basePath,
            username = username,
            password = password,
            explicitPort = port != null
        )
    }

    private fun isIpv4(host: String): Boolean =
        host.all { it.isDigit() || it == '.' } && host.contains('.')

    private fun validIpv4(host: String): Boolean {
        val parts = host.split('.')
        return parts.size == 4 && parts.all {
            it.isNotEmpty() && (it.toIntOrNull() ?: -1) in 0..255
        }
    }

    private fun percentDecode(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (_: Exception) {
        value
    }
}
