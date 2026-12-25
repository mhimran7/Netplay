package com.wistream.app.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

/**
 * Export/import of everything the cloud backup carries.
 * Server passwords and stream credentials are NEVER exported:
 * servers export without password_enc, streams export only
 * their credential-free display URL.
 */

private fun android.database.Cursor.str(name: String): String =
    getString(getColumnIndexOrThrow(name)) ?: ""

private fun android.database.Cursor.strOrNull(name: String): String? {
    val i = getColumnIndexOrThrow(name)
    return if (isNull(i)) null else getString(i)
}

private fun android.database.Cursor.long(name: String): Long =
    getLong(getColumnIndexOrThrow(name))

private fun android.database.Cursor.intOrNull(name: String): Int? {
    val i = getColumnIndexOrThrow(name)
    return if (isNull(i)) null else getInt(i)
}

fun WiStreamDb.exportBackup(createdAt: Long): BackupData {
    val db = readableDatabase
    val serverKeyById = mutableMapOf<Long, String>()
    val servers = mutableListOf<List<Any?>>()
    db.query("servers", null, null, null, null, null, null).use { c ->
        while (c.moveToNext()) {
            val server = Server(
                id = c.long("id"),
                protocol = runCatching {
                    ServerProtocol.valueOf(c.str("protocol"))
                }.getOrDefault(ServerProtocol.FTP),
                name = c.str("name"),
                host = c.str("host"),
                port = c.intOrNull("port") ?: 21,
                username = c.str("username"),
                // password deliberately never read for backup
                basePath = c.str("base_path")
            )
            serverKeyById[server.id] = server.addressKey
            servers.add(
                listOf(
                    server.protocol.name, server.name, server.host,
                    server.port, server.username,
                    ServerPaths.normalizeBasePath(server.basePath),
                    c.intOrNull("auto_discovered") ?: 0,
                    c.long("last_scan_at"),
                    c.intOrNull("movie_count") ?: 0,
                    c.intOrNull("series_count") ?: 0,
                    c.intOrNull("success_count") ?: 0,
                    c.intOrNull("failure_count") ?: 0
                )
            )
        }
    }

    val mediaKeyById = mutableMapOf<Long, String>()
    val media = mutableListOf<List<Any?>>()
    db.query("media", null, null, null, null, null, null).use { c ->
        while (c.moveToNext()) {
            val key = c.str("media_key")
            mediaKeyById[c.long("id")] = key
            media.add(
                listOf(
                    key, c.strOrNull("series_key"), c.str("title"),
                    c.intOrNull("year"), c.intOrNull("year_end"),
                    c.intOrNull("year_ongoing") ?: 0, c.str("type"),
                    c.intOrNull("season"), c.intOrNull("episode"),
                    c.long("added_at"),
                    c.intOrNull("favorite") ?: 0,
                    c.intOrNull("watched") ?: 0,
                    c.strOrNull("category") ?: "",
                    // Appended in v0.5.9; older backups simply
                    // have no index 13 and restore without it.
                    runCatching { c.strOrNull("episode_title") }
                        .getOrNull()
                )
            )
        }
    }

    fun fileRows(
        table: String,
        columns: List<String>
    ): List<List<Any?>> {
        val rows = mutableListOf<List<Any?>>()
        runCatching {
            db.query(table, null, null, null, null, null, null)
                .use { c ->
                    while (c.moveToNext()) {
                        val serverKey =
                            serverKeyById[c.long("server_id")]
                                ?: continue
                        rows.add(
                            listOf(serverKey) + columns.map { col ->
                                when (col) {
                                    "size_bytes" -> c.long(col)
                                    "quality_rank", "rank" ->
                                        c.intOrNull(col) ?: 0
                                    else -> c.str(col)
                                }
                            }
                        )
                    }
                }
        }
        return rows
    }

    val sources = mutableListOf<List<Any?>>()
    db.query("sources", null, null, null, null, null, null).use { c ->
        while (c.moveToNext()) {
            val serverKey = serverKeyById[c.long("server_id")]
                ?: continue
            val mediaKey = mediaKeyById[c.long("media_id")]
                ?: continue
            sources.add(
                listOf(
                    serverKey, mediaKey, c.str("path"),
                    c.str("file_name"), c.long("size_bytes"),
                    c.str("quality"), c.intOrNull("quality_rank") ?: 0
                )
            )
        }
    }

    // History keyed by mediaKey + source identity so it can be
    // re-pointed after a restore on another install.
    val sourceIdentity = mutableMapOf<Long, Pair<String, String>>()
    db.query(
        "sources", arrayOf("id", "server_id", "path"),
        null, null, null, null, null
    ).use { c ->
        while (c.moveToNext()) {
            val key = serverKeyById[c.long("server_id")] ?: continue
            sourceIdentity[c.long("id")] = key to c.str("path")
        }
    }
    val history = mutableListOf<List<Any?>>()
    db.query("history", null, null, null, null, null, null).use { c ->
        while (c.moveToNext()) {
            val mediaKey = mediaKeyById[c.long("media_id")]
                ?: continue
            val identity = sourceIdentity[c.long("source_id")]
            history.add(
                listOf(
                    mediaKey, identity?.first ?: "",
                    identity?.second ?: "",
                    c.long("position_ms"), c.long("duration_ms"),
                    c.long("last_played_at")
                )
            )
        }
    }

    val streams = mutableListOf<List<Any?>>()
    runCatching {
        db.query(
            "streams", null, "saved = 1", null, null, null, null
        ).use { c ->
            while (c.moveToNext()) {
                streams.add(
                    listOf(
                        c.str("title"),
                        BackupLogic.stripUrlCredentials(c.str("url")),
                        c.str("kind"), 1,
                        c.long("position_ms"), c.long("duration_ms"),
                        c.long("last_played_at"), c.long("created_at")
                    )
                )
            }
        }
    }

    val settings = mutableMapOf<String, String>()
    db.query("settings", null, null, null, null, null, null).use { c ->
        while (c.moveToNext()) {
            settings[c.str("key")] = c.str("value")
        }
    }

    return BackupData(
        createdAt = createdAt,
        servers = servers,
        media = media,
        sources = sources,
        subtitles = fileRows(
            "subtitles", listOf("path", "dir_path", "stem", "ext")
        ),
        posters = fileRows(
            "posters", listOf("path", "dir_path", "rank", "size_bytes")
        ),
        history = history,
        streams = streams,
        settings = BackupLogic.safeSettings(settings)
    )
}

private fun List<Any?>.s(index: Int): String =
    getOrNull(index)?.toString() ?: ""

private fun List<Any?>.sOrNull(index: Int): String? =
    getOrNull(index)?.toString()?.takeIf { it.isNotEmpty() }

private fun List<Any?>.l(index: Int): Long =
    (getOrNull(index) as? Number)?.toLong() ?: 0

private fun List<Any?>.i(index: Int): Int =
    (getOrNull(index) as? Number)?.toInt() ?: 0

private fun List<Any?>.iOrNull(index: Int): Int? =
    (getOrNull(index) as? Number)?.toInt()

/**
 * Apply a downloaded backup. MERGE never deletes local-only
 * items and never duplicates: servers match by address,
 * media by media_key, sources/subtitles/posters by
 * (server,path), history keeps the latest play per title,
 * favorite/watched are OR-ed. REPLACE clears the covered
 * tables first (download metadata too; downloaded files on
 * disk are not touched). Settings apply only when
 * [settingsCloudWins] or the key is absent locally.
 * Returns (servers, titles) now present from the backup.
 */
fun WiStreamDb.importBackup(
    data: BackupData,
    mode: RestoreMode,
    settingsCloudWins: Boolean
): Pair<Int, Int> {
    val db = writableDatabase
    db.beginTransaction()
    try {
        if (mode == RestoreMode.REPLACE) {
            listOf(
                "history", "sources", "subtitles", "posters",
                "media", "servers", "streams", "downloads",
                "settings"
            ).forEach { table ->
                runCatching { db.delete(table, null, null) }
            }
        }

        // Servers by addressKey; existing password is kept.
        val serverIdByKey = mutableMapOf<String, Long>()
        db.query("servers", null, null, null, null, null, null)
            .use { c ->
                while (c.moveToNext()) {
                    val existing = Server(
                        protocol = runCatching {
                            ServerProtocol.valueOf(c.str("protocol"))
                        }.getOrDefault(ServerProtocol.FTP),
                        name = c.str("name"),
                        host = c.str("host"),
                        port = c.intOrNull("port") ?: 21,
                        basePath = c.str("base_path")
                    )
                    serverIdByKey[existing.addressKey] = c.long("id")
                }
            }
        for (row in data.servers) {
            val server = Server(
                protocol = runCatching {
                    ServerProtocol.valueOf(row.s(0))
                }.getOrDefault(ServerProtocol.FTP),
                name = row.s(1),
                host = row.s(2),
                port = if (row.i(3) == 0) 21 else row.i(3),
                username = row.s(4),
                password = "",
                basePath = ServerPaths.normalizeBasePath(row.s(5))
            )
            if (server.host.isBlank()) continue
            val existingId = serverIdByKey[server.addressKey]
            if (existingId == null) {
                val values = ContentValues().apply {
                    put("protocol", server.protocol.name)
                    put("name", server.name)
                    put("host", server.host)
                    put("port", server.port)
                    put("username", server.username)
                    put("password_enc", "")
                    put("base_path", server.basePath)
                    put("auto_discovered", row.i(6))
                    put("status", ServerStatus.UNKNOWN.name)
                    put("last_scan_at", row.l(7))
                    put("movie_count", row.i(8))
                    put("series_count", row.i(9))
                    put("success_count", row.i(10))
                    put("failure_count", row.i(11))
                }
                serverIdByKey[server.addressKey] =
                    db.insertOrThrow("servers", null, values)
            }
        }

        // Media by media_key; favorite/watched OR, earliest added.
        val mediaIdByKey = mutableMapOf<String, Long>()
        val localFlags = mutableMapOf<String, Triple<Int, Int, Long>>()
        db.query("media", null, null, null, null, null, null).use { c ->
            while (c.moveToNext()) {
                val key = c.str("media_key")
                mediaIdByKey[key] = c.long("id")
                localFlags[key] = Triple(
                    c.intOrNull("favorite") ?: 0,
                    c.intOrNull("watched") ?: 0,
                    c.long("added_at")
                )
            }
        }
        for (row in data.media) {
            val key = row.s(0)
            if (key.isBlank()) continue
            val existingId = mediaIdByKey[key]
            if (existingId == null) {
                val values = ContentValues().apply {
                    put("media_key", key)
                    row.sOrNull(1)?.let { put("series_key", it) }
                    put("title", row.s(2))
                    row.iOrNull(3)?.let { put("year", it) }
                    row.iOrNull(4)?.let { put("year_end", it) }
                    put("year_ongoing", row.i(5))
                    put("type", row.s(6).ifBlank { "MOVIE" })
                    row.iOrNull(7)?.let { put("season", it) }
                    row.iOrNull(8)?.let { put("episode", it) }
                    put(
                        "added_at",
                        if (row.l(9) == 0L) {
                            System.currentTimeMillis()
                        } else {
                            row.l(9)
                        }
                    )
                    put("favorite", row.i(10))
                    put("watched", row.i(11))
                    put("category", row.s(12))
                    row.sOrNull(13)?.let {
                        put("episode_title", it)
                    }
                }
                mediaIdByKey[key] =
                    db.insertOrThrow("media", null, values)
            } else {
                val (fav, watched, addedAt) =
                    localFlags[key] ?: Triple(0, 0, 0L)
                val values = ContentValues().apply {
                    put(
                        "favorite",
                        if (fav == 1 || row.i(10) == 1) 1 else 0
                    )
                    put(
                        "watched",
                        if (watched == 1 || row.i(11) == 1) 1 else 0
                    )
                    val cloudAdded = row.l(9)
                    if (cloudAdded in 1 until addedAt) {
                        put("added_at", cloudAdded)
                    }
                    if (row.s(12).isNotEmpty()) {
                        put("category", row.s(12))
                    }
                }
                db.update(
                    "media", values, "id = ?",
                    arrayOf(existingId.toString())
                )
            }
        }

        // Sources: UNIQUE(server_id,path) makes merge idempotent.
        for (row in data.sources) {
            val serverId = serverIdByKey[row.s(0)] ?: continue
            val mediaId = mediaIdByKey[row.s(1)] ?: continue
            val values = ContentValues().apply {
                put("media_id", mediaId)
                put("server_id", serverId)
                put("path", row.s(2))
                put("file_name", row.s(3))
                put("size_bytes", row.l(4))
                put("quality", row.s(5).ifBlank { "SD" })
                put("quality_rank", row.i(6))
            }
            val inserted = db.insertWithOnConflict(
                "sources", null, values,
                SQLiteDatabase.CONFLICT_IGNORE
            )
            if (inserted == -1L) {
                db.update(
                    "sources", values,
                    "server_id = ? AND path = ?",
                    arrayOf(serverId.toString(), row.s(2))
                )
            }
        }

        for (row in data.subtitles) {
            val serverId = serverIdByKey[row.s(0)] ?: continue
            val values = ContentValues().apply {
                put("server_id", serverId)
                put("path", row.s(1))
                put("dir_path", row.s(2))
                put("stem", row.s(3))
                put("ext", row.s(4))
            }
            db.insertWithOnConflict(
                "subtitles", null, values,
                SQLiteDatabase.CONFLICT_IGNORE
            )
        }
        for (row in data.posters) {
            val serverId = serverIdByKey[row.s(0)] ?: continue
            val values = ContentValues().apply {
                put("server_id", serverId)
                put("path", row.s(1))
                put("dir_path", row.s(2))
                put("rank", row.i(3))
                put("size_bytes", row.l(4))
            }
            db.insertWithOnConflict(
                "posters", null, values,
                SQLiteDatabase.CONFLICT_IGNORE
            )
        }

        // History: latest play per title wins.
        val sourceIdByIdentity = mutableMapOf<String, Long>()
        db.query(
            "sources", arrayOf("id", "server_id", "path"),
            null, null, null, null, null
        ).use { c ->
            val keyById = serverIdByKey.entries
                .associate { it.value to it.key }
            while (c.moveToNext()) {
                val key = keyById[c.long("server_id")] ?: continue
                sourceIdByIdentity["$key|${c.str("path")}"] =
                    c.long("id")
            }
        }
        val localHistory = mutableMapOf<Long, Long>()
        db.query("history", null, null, null, null, null, null)
            .use { c ->
                while (c.moveToNext()) {
                    localHistory[c.long("media_id")] =
                        c.long("last_played_at")
                }
            }
        for (row in data.history) {
            val mediaId = mediaIdByKey[row.s(0)] ?: continue
            val cloudLast = row.l(5)
            if (mode == RestoreMode.MERGE &&
                (localHistory[mediaId] ?: -1) > cloudLast
            ) {
                continue
            }
            val values = ContentValues().apply {
                put("media_id", mediaId)
                put("position_ms", row.l(3))
                put("duration_ms", row.l(4))
                put("last_played_at", cloudLast)
                put(
                    "source_id",
                    sourceIdByIdentity["${row.s(1)}|${row.s(2)}"]
                        ?: 0L
                )
            }
            db.insertWithOnConflict(
                "history", null, values,
                SQLiteDatabase.CONFLICT_REPLACE
            )
        }

        // Saved streams by credential-free URL; latest wins.
        val localStreams = mutableMapOf<String, Pair<Long, Long>>()
        runCatching {
            db.query("streams", null, null, null, null, null, null)
                .use { c ->
                    while (c.moveToNext()) {
                        localStreams[c.str("url")] =
                            c.long("id") to c.long("last_played_at")
                    }
                }
        }
        for (row in data.streams) {
            val url = BackupLogic.stripUrlCredentials(row.s(1))
            if (url.isBlank()) continue
            val existing = localStreams[url]
            val values = ContentValues().apply {
                put("title", row.s(0))
                put("url", url)
                put("kind", row.s(2).ifBlank { "FILE" })
                put("saved", 1)
                put("position_ms", row.l(4))
                put("duration_ms", row.l(5))
                put("last_played_at", row.l(6))
                put("created_at", row.l(7))
            }
            if (existing == null) {
                values.put("username", "")
                values.put("password_enc", "")
                db.insertWithOnConflict(
                    "streams", null, values,
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            } else if (row.l(6) >= existing.second) {
                db.update(
                    "streams", values, "id = ?",
                    arrayOf(existing.first.toString())
                )
            }
        }

        // Settings.
        val localSettings = mutableSetOf<String>()
        db.query("settings", arrayOf("key"), null, null, null, null, null)
            .use { c ->
                while (c.moveToNext()) localSettings.add(c.str("key"))
            }
        for ((key, value) in BackupLogic.safeSettings(data.settings)) {
            if (!settingsCloudWins && key in localSettings &&
                mode == RestoreMode.MERGE
            ) {
                continue
            }
            val values = ContentValues().apply {
                put("key", key)
                put("value", value)
            }
            db.insertWithOnConflict(
                "settings", null, values,
                SQLiteDatabase.CONFLICT_REPLACE
            )
        }

        db.setTransactionSuccessful()
        return data.servers.size to data.media.size
    } finally {
        db.endTransaction()
    }
}
