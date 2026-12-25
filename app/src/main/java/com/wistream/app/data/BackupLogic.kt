package com.wistream.app.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Cloud backup payload: servers (never passwords), scanned
 * library, history, watch-later/watched flags, saved streams
 * (credential-free URLs only) and settings. Rows are compact
 * positional arrays to keep the gzipped backup small
 * (a 7,600-title library compresses to roughly 1-3 MB).
 * Pure Kotlin/JVM so serialize/chunk/merge rules unit-test
 * without Android or Firebase.
 */
data class BackupData(
    val version: Int = CURRENT_VERSION,
    val createdAt: Long = 0,
    // [protocol,name,host,port,username,basePath,autoDiscovered,
    //  lastScanAt,movieCount,seriesCount,successCount,failureCount]
    val servers: List<List<Any?>> = emptyList(),
    // [mediaKey,seriesKey,title,year,yearEnd,yearOngoing,type,
    //  season,episode,addedAt,favorite,watched,category]
    val media: List<List<Any?>> = emptyList(),
    // [serverKey,mediaKey,path,fileName,sizeBytes,quality,qualityRank]
    val sources: List<List<Any?>> = emptyList(),
    // [serverKey,path,dirPath,stem,ext]
    val subtitles: List<List<Any?>> = emptyList(),
    // [serverKey,path,dirPath,rank]
    val posters: List<List<Any?>> = emptyList(),
    // [mediaKey,serverKey,sourcePath,positionMs,durationMs,lastPlayedAt]
    val history: List<List<Any?>> = emptyList(),
    // [title,displayUrl,kind,saved,positionMs,durationMs,
    //  lastPlayedAt,createdAt]  (no credentials, ever)
    val streams: List<List<Any?>> = emptyList(),
    val settings: Map<String, String> = emptyMap()
) {
    val titleCount: Int get() = media.size
    val serverCount: Int get() = servers.size

    companion object { const val CURRENT_VERSION = 1 }
}

enum class RestoreMode { MERGE, REPLACE }

/** What the app shows before Home. Pure so it unit-tests. */
enum class GateState {
    /** google-services.json absent: offer Continue offline. */
    NOT_CONFIGURED,

    /** Configured, nobody signed in: login gate. First
     *  sign-in needs internet; there is no bypass for a
     *  never-signed-in user. */
    LOGIN,

    /** Signed in with email, address not verified yet. */
    VERIFY_EMAIL,

    /** Signed in, auto restore/backup running: progress. */
    SYNCING,

    /** Enter the app. */
    APP
}

object GateLogic {
    fun state(
        configured: Boolean,
        signedIn: Boolean,
        initialSyncRunning: Boolean,
        offlineContinued: Boolean,
        emailVerified: Boolean = true
    ): GateState = when {
        !configured ->
            if (offlineContinued) GateState.APP
            else GateState.NOT_CONFIGURED
        !signedIn -> GateState.LOGIN
        // v0.7.108: a previously signed-in user is never
        // locked out offline. Continue offline (button,
        // no-network detection, or the restore timeout)
        // enters with the local library + downloads while
        // sync/verification finish later in the background.
        // Cloud itself stays blocked until verified+online.
        offlineContinued -> GateState.APP
        !emailVerified -> GateState.VERIFY_EMAIL
        initialSyncRunning -> GateState.SYNCING
        else -> GateState.APP
    }
}

object BackupLogic {

    /** ~700 KB of base64 per Firestore doc, safely under 1 MB. */
    const val CHUNK_CHARS = 700_000

    private val SECRET_KEY_PARTS = listOf(
        "password", "token", "secret", "credential", "api_key",
        "apikey", "pin"
    )

    /** Settings that must never leave the device. */
    fun isSecretSetting(key: String): Boolean {
        val k = key.lowercase()
        return k.startsWith("cloud_") || k.startsWith("backup_") ||
            SECRET_KEY_PARTS.any { it in k }
    }

    fun safeSettings(
        settings: Map<String, String>
    ): Map<String, String> =
        settings.filterKeys { !isSecretSetting(it) }

    /**
     * Strip credentials from a stream URL before backup:
     * scheme://user:pass@host/path -> scheme://host/path.
     * Query strings are kept only when they carry no obvious
     * token parameter.
     */
    fun stripUrlCredentials(url: String): String {
        var out = url.trim()
        val schemeEnd = out.indexOf("://")
        if (schemeEnd >= 0) {
            val rest = out.substring(schemeEnd + 3)
            val slash = rest.indexOf('/')
            val authority =
                if (slash >= 0) rest.substring(0, slash) else rest
            val at = authority.lastIndexOf('@')
            if (at >= 0) {
                out = out.substring(0, schemeEnd + 3) +
                    authority.substring(at + 1) +
                    if (slash >= 0) rest.substring(slash) else ""
            }
        }
        val q = out.indexOf('?')
        if (q >= 0) {
            val query = out.substring(q + 1)
            val kept = query.split('&').filter { part ->
                val name = part.substringBefore('=').lowercase()
                SECRET_KEY_PARTS.none { it in name } &&
                    name != "auth" && name != "key" && name != "sig"
            }
            out = out.substring(0, q) +
                if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
        }
        return out
    }

    // ---- serialize -------------------------------------------------

    fun toJson(data: BackupData): String {
        val root = linkedMapOf<String, Any?>(
            "v" to data.version,
            "createdAt" to data.createdAt,
            "servers" to data.servers,
            "media" to data.media,
            "sources" to data.sources,
            "subtitles" to data.subtitles,
            "posters" to data.posters,
            "history" to data.history,
            "streams" to data.streams,
            "settings" to safeSettings(data.settings)
        )
        return MiniJson.write(root)
    }

    fun fromJson(json: String): BackupData {
        val root = MiniJson.parse(json) as? Map<*, *>
            ?: throw IllegalArgumentException("Backup is not an object")
        val version = (root["v"] as? Number)?.toInt()
            ?: throw IllegalArgumentException("Backup version missing")
        if (version > BackupData.CURRENT_VERSION) {
            throw IllegalArgumentException(
                "Backup was made by a newer app version"
            )
        }
        fun rows(key: String): List<List<Any?>> =
            (root[key] as? List<*>)?.map { row ->
                (row as? List<*>)?.toList()
                    ?: throw IllegalArgumentException("Bad $key row")
            } ?: emptyList()
        val settings = (root["settings"] as? Map<*, *>)
            ?.entries?.associate {
                it.key.toString() to it.value.toString()
            } ?: emptyMap()
        return BackupData(
            version = version,
            createdAt = (root["createdAt"] as? Number)?.toLong() ?: 0,
            servers = rows("servers"),
            media = rows("media"),
            sources = rows("sources"),
            subtitles = rows("subtitles"),
            posters = rows("posters"),
            history = rows("history"),
            streams = rows("streams"),
            settings = safeSettings(settings)
        )
    }

    /** Gzipped JSON bytes, ready to chunk. */
    fun pack(data: BackupData): ByteArray {
        val raw = toJson(data).toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(raw) }
        return out.toByteArray()
    }

    fun unpack(bytes: ByteArray): BackupData {
        val raw = GZIPInputStream(ByteArrayInputStream(bytes))
            .use { it.readBytes() }
        return fromJson(raw.toString(Charsets.UTF_8))
    }

    /**
     * Content hash ignoring createdAt, so an unchanged library
     * is never re-uploaded just because time passed.
     */
    fun contentHash(data: BackupData): String =
        sha256Hex(pack(data.copy(createdAt = 0)))

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    // ---- chunking ----------------------------------------------------

    fun chunk(bytes: ByteArray): List<String> {
        val encoded = Base64.getEncoder().encodeToString(bytes)
        if (encoded.isEmpty()) return listOf("")
        return encoded.chunked(CHUNK_CHARS)
    }

    fun unchunk(chunks: List<String>): ByteArray =
        Base64.getDecoder().decode(chunks.joinToString(""))

    // ---- merge rules (pure) -----------------------------------------

    /**
     * History merge: per title keep the entry played most
     * recently (its position wins). Rows are
     * [mediaKey,serverKey,sourcePath,positionMs,durationMs,last].
     */
    fun mergeHistory(
        local: List<List<Any?>>,
        cloud: List<List<Any?>>
    ): List<List<Any?>> {
        val byKey = linkedMapOf<String, List<Any?>>()
        for (row in local + cloud) {
            val key = row.getOrNull(0)?.toString() ?: continue
            val last = (row.getOrNull(5) as? Number)?.toLong() ?: 0
            val existing = byKey[key]
            val existingLast =
                (existing?.getOrNull(5) as? Number)?.toLong() ?: -1
            if (existing == null || last >= existingLast) {
                byKey[key] = row
            }
        }
        return byKey.values.toList()
    }

    /** Settings: cloud wins only when the cloud copy is newer. */
    fun mergeSettings(
        local: Map<String, String>,
        cloud: Map<String, String>,
        cloudNewer: Boolean
    ): Map<String, String> =
        if (cloudNewer) safeSettings(local) + safeSettings(cloud)
        else safeSettings(cloud) + safeSettings(local)
}

/** Minimal JSON writer/parser: enough for the backup format. */
internal object MiniJson {

    fun write(value: Any?): String {
        val sb = StringBuilder()
        writeInto(sb, value)
        return sb.toString()
    }

    private fun writeInto(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(value)
            is Number -> sb.append(value.toString())
            is String -> writeString(sb, value)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(sb, k.toString())
                    sb.append(':')
                    writeInto(sb, v)
                }
                sb.append('}')
            }
            is List<*> -> {
                sb.append('[')
                value.forEachIndexed { i, v ->
                    if (i > 0) sb.append(',')
                    writeInto(sb, v)
                }
                sb.append(']')
            }
            else -> writeString(sb, value.toString())
        }
    }

    private fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) {
                    sb.append("\\u%04x".format(c.code))
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append('"')
    }

    fun parse(text: String): Any? {
        val p = Parser(text)
        val value = p.value()
        p.skipWs()
        if (!p.atEnd()) {
            throw IllegalArgumentException("Trailing data in backup")
        }
        return value
    }

    private class Parser(private val text: String) {
        private var pos = 0
        fun atEnd(): Boolean = pos >= text.length
        fun skipWs() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun value(): Any? {
            skipWs()
            if (atEnd()) throw IllegalArgumentException("Empty backup")
            return when (text[pos]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        private fun literal(word: String, result: Any?): Any? {
            if (!text.startsWith(word, pos)) {
                throw IllegalArgumentException("Bad backup value")
            }
            pos += word.length
            return result
        }

        private fun obj(): Map<String, Any?> {
            pos++ // {
            val map = linkedMapOf<String, Any?>()
            skipWs()
            if (!atEnd() && text[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                val key = string()
                skipWs()
                expect(':')
                map[key] = value()
                skipWs()
                if (atEnd()) {
                    throw IllegalArgumentException("Unclosed object")
                }
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Bad object")
                }
            }
        }

        private fun arr(): List<Any?> {
            pos++ // [
            val list = mutableListOf<Any?>()
            skipWs()
            if (!atEnd() && text[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(value())
                skipWs()
                if (atEnd()) {
                    throw IllegalArgumentException("Unclosed array")
                }
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Bad array")
                }
            }
        }

        private fun string(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < text.length) {
                val c = text[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= text.length) break
                        when (val e = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> {
                                val hex = text.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> sb.append(e)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unclosed string")
        }

        private fun number(): Number {
            val start = pos
            while (pos < text.length &&
                text[pos] in "-+0123456789.eE"
            ) {
                pos++
            }
            val raw = text.substring(start, pos)
            return raw.toLongOrNull() ?: raw.toDoubleOrNull()
                ?: throw IllegalArgumentException("Bad number: $raw")
        }

        private fun expect(c: Char) {
            if (atEnd() || text[pos] != c) {
                throw IllegalArgumentException("Expected $c in backup")
            }
            pos++
        }
    }
}
