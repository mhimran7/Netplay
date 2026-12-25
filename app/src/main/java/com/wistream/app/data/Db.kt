package com.wistream.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Plain SQLite storage (no Room/KSP in the MVP, to keep the build
 * simple). All calls are made from IO dispatchers by Repository.
 */
class WiStreamDb(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "wistream.db", null, 12) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE servers (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                protocol TEXT NOT NULL DEFAULT 'FTP',
                name TEXT NOT NULL,
                host TEXT NOT NULL,
                port INTEGER NOT NULL DEFAULT 21,
                username TEXT NOT NULL DEFAULT '',
                password_enc TEXT NOT NULL DEFAULT '',
                base_path TEXT NOT NULL DEFAULT '/',
                auto_discovered INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'UNKNOWN',
                last_scan_at INTEGER NOT NULL DEFAULT 0,
                movie_count INTEGER NOT NULL DEFAULT 0,
                series_count INTEGER NOT NULL DEFAULT 0,
                success_count INTEGER NOT NULL DEFAULT 0,
                failure_count INTEGER NOT NULL DEFAULT 0,
                last_error TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE media (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                media_key TEXT NOT NULL UNIQUE,
                series_key TEXT,
                title TEXT NOT NULL,
                year INTEGER,
                year_end INTEGER,
                year_ongoing INTEGER NOT NULL DEFAULT 0,
                type TEXT NOT NULL,
                season INTEGER,
                episode INTEGER,
                added_at INTEGER NOT NULL,
                favorite INTEGER NOT NULL DEFAULT 0,
                watched INTEGER NOT NULL DEFAULT 0,
                category TEXT NOT NULL DEFAULT '',
                episode_title TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE sources (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                media_id INTEGER NOT NULL REFERENCES media(id) ON DELETE CASCADE,
                server_id INTEGER NOT NULL REFERENCES servers(id) ON DELETE CASCADE,
                path TEXT NOT NULL,
                file_name TEXT NOT NULL,
                size_bytes INTEGER NOT NULL DEFAULT 0,
                quality TEXT NOT NULL DEFAULT 'SD',
                quality_rank INTEGER NOT NULL DEFAULT 0,
                UNIQUE(server_id, path)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE subtitles (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                server_id INTEGER NOT NULL REFERENCES servers(id) ON DELETE CASCADE,
                path TEXT NOT NULL,
                dir_path TEXT NOT NULL,
                stem TEXT NOT NULL,
                ext TEXT NOT NULL,
                UNIQUE(server_id, path)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE history (
                media_id INTEGER PRIMARY KEY REFERENCES media(id) ON DELETE CASCADE,
                position_ms INTEGER NOT NULL DEFAULT 0,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                last_played_at INTEGER NOT NULL DEFAULT 0,
                source_id INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE downloads (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                media_id INTEGER NOT NULL DEFAULT 0,
                source_id INTEGER NOT NULL DEFAULT 0,
                title TEXT NOT NULL,
                file_name TEXT NOT NULL,
                local_path TEXT NOT NULL,
                total_bytes INTEGER NOT NULL DEFAULT 0,
                downloaded_bytes INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'QUEUED',
                note TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL DEFAULT 0,
                segments TEXT NOT NULL DEFAULT '',
                stream_id INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE posters (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                server_id INTEGER NOT NULL REFERENCES servers(id) ON DELETE CASCADE,
                path TEXT NOT NULL,
                dir_path TEXT NOT NULL,
                rank INTEGER NOT NULL DEFAULT 0,
                size_bytes INTEGER NOT NULL DEFAULT 0,
                UNIQUE(server_id, path)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE TABLE settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)"
        )
        db.execSQL(STREAMS_TABLE_SQL)
        db.execSQL("CREATE INDEX idx_sources_media ON sources(media_id)")
        db.execSQL("CREATE INDEX idx_sources_server ON sources(server_id)")
        db.execSQL("CREATE INDEX idx_subtitles_match ON subtitles(server_id, dir_path, stem)")
        db.execSQL("CREATE INDEX idx_posters_dir ON posters(server_id, dir_path)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 11) {
            // v0.6.3: any image in a single-title folder is a
            // poster candidate; size breaks ties (largest wins).
            // Existing rows keep size 0; a rescan discovers the
            // newly-recognized images (paths were never stored).
            runCatching {
                db.execSQL(
                    "ALTER TABLE posters ADD COLUMN size_bytes " +
                        "INTEGER NOT NULL DEFAULT 0"
                )
            }
        }
        if (oldVersion < 7) {
            // v0.4.7: category/series identification fixed (title
            // folders like "Kids In Love (2016)" no longer count
            // as Cartoon; episode numbering under series/category
            // shelves counts as series). Reparse every stored
            // source path in place: categories recomputed (wrong
            // ones cleared), mis-grouped rows split/merged to the
            // right title, history/downloads/favorites preserved.
            // No rescan, nothing wiped. Runs after the older
            // additive steps below on very old databases, because
            // it needs the category/favorite/watched columns.
        }
        if (oldVersion < 6) {
            // v0.4.0: folder-inferred category (Anime/K-Drama/
            // Cartoon) for the design category chips. Additive
            // column, backfilled from stored source paths so no
            // rescan is needed and nothing is wiped.
            runCatching {
                db.execSQL(
                    "ALTER TABLE media ADD COLUMN category " +
                        "TEXT NOT NULL DEFAULT ''"
                )
            }
            backfillCategories(db)
        }
        if (oldVersion < 5) {
            // Network streams (the + button beside search) plus a
            // stream reference on downloads. Additive only; the
            // library, history and existing downloads are untouched.
            runCatching { db.execSQL(STREAMS_TABLE_SQL) }
            runCatching {
                db.execSQL(
                    "ALTER TABLE downloads ADD COLUMN stream_id " +
                        "INTEGER NOT NULL DEFAULT 0"
                )
            }
        }
        if (oldVersion < 4) {
            // v0.3.0: poster images found in title/series folders,
            // plus favorites/watched flags. Additive only; existing
            // index, history and downloads are untouched. Posters
            // fill in on the next rescan; frame thumbnails work
            // without one.
            runCatching {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS posters (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        server_id INTEGER NOT NULL REFERENCES servers(id) ON DELETE CASCADE,
                        path TEXT NOT NULL,
                        dir_path TEXT NOT NULL,
                        rank INTEGER NOT NULL DEFAULT 0,
                        UNIQUE(server_id, path)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_posters_dir " +
                        "ON posters(server_id, dir_path)"
                )
            }
            runCatching {
                db.execSQL(
                    "ALTER TABLE media ADD COLUMN favorite " +
                        "INTEGER NOT NULL DEFAULT 0"
                )
            }
            runCatching {
                db.execSQL(
                    "ALTER TABLE media ADD COLUMN watched " +
                        "INTEGER NOT NULL DEFAULT 0"
                )
            }
            runCatching {
                db.execSQL(
                    "ALTER TABLE downloads ADD COLUMN segments " +
                        "TEXT NOT NULL DEFAULT ''"
                )
            }
        }
        if (oldVersion < 3) {
            // v0.2.3: series year range "(TV Series 2018–2024)".
            // Columns added in place; years backfilled below from
            // the stored source paths, so no rescan is needed and
            // history/downloads are untouched.
            runCatching {
                db.execSQL("ALTER TABLE media ADD COLUMN year_end INTEGER")
            }
            runCatching {
                db.execSQL(
                    "ALTER TABLE media ADD COLUMN year_ongoing " +
                        "INTEGER NOT NULL DEFAULT 0"
                )
            }
            backfillYears(db)
        }
        if (oldVersion < 2) {
            // Batch 2: HTTP/HTTPS servers join FTP. Existing rows
            // are FTP by definition; history/downloads untouched.
            db.execSQL(
                "ALTER TABLE servers ADD COLUMN protocol " +
                    "TEXT NOT NULL DEFAULT 'FTP'"
            )
        }
        if (oldVersion < 9) {
            // episode_title column for v0.5.9 leading-number
            // episodes; added before reclassification below.
            runCatching {
                db.execSQL(
                    "ALTER TABLE media ADD COLUMN episode_title TEXT"
                )
            }
        }
        if (oldVersion in 10..11) {
            // v1.0.1: year-led filmography files ("1928 -
            // Champagne") were grouped with episode = year
            // (S01E1928). Reclassify in place from stored
            // paths: year + title label, sequential slots,
            // history/downloads/favorites follow their
            // source. No rescan, nothing wiped.
            reclassifyLibrary(db)
        }
        if (oldVersion < 10) {
            // v0.6.1 folder-first verification: grouping is
            // verified against the server folder tree (shelf
            // -> letter range -> show folder -> Season
            // subfolder -> files) before filename patterns.
            // One in-place reclassification from stored paths,
            // no rescan; history/downloads/favorites follow
            // their source as in v7. Also covers the v0.5.6
            // fansub and v0.5.9 leading-number grouping for
            // databases upgrading from before v9.
            reclassifyLibrary(db)
        }
    }

    /**
     * v7 reclassification from stored source paths (no rescan).
     * Every source is reparsed with the fixed parser/classifier
     * and moved to the media row its path actually proves:
     * wrong categories are cleared, movies that are really
     * episodes regroup as series (and the reverse), and bogus
     * merges (every show's "E01" in one row) split apart.
     * History follows its source file, downloads follow their
     * source, favorite/watched carry over to the target title.
     * Media rows with no sources (history-only) are untouched.
     */
    private fun reclassifyLibrary(db: SQLiteDatabase) {
        data class OldMedia(
            val id: Long, val key: String, val addedAt: Long,
            val favorite: Boolean, val watched: Boolean
        )
        data class OldSource(
            val id: Long, val mediaId: Long, val serverId: Long,
            val path: String, val fileName: String
        )

        val oldMedia = mutableMapOf<Long, OldMedia>()
        db.query(
            "media",
            arrayOf("id", "media_key", "added_at", "favorite", "watched"),
            null, null, null, null, null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val row = OldMedia(
                    id = cursor.getLong(0),
                    key = cursor.getString(1) ?: "",
                    addedAt = cursor.getLong(2),
                    favorite = cursor.getInt(3) != 0,
                    watched = cursor.getInt(4) != 0
                )
                oldMedia[row.id] = row
            }
        }
        val sources = mutableListOf<OldSource>()
        db.query(
            "sources",
            arrayOf("id", "media_id", "server_id", "path", "file_name"),
            null, null, null, null, null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                sources.add(
                    OldSource(
                        id = cursor.getLong(0),
                        mediaId = cursor.getLong(1),
                        serverId = cursor.getLong(2),
                        path = cursor.getString(3) ?: "",
                        fileName = cursor.getString(4) ?: ""
                    )
                )
            }
        }
        if (sources.isEmpty()) return

        // Folder-first verification (v0.6.1): the server
        // folder tree decides grouping, filename patterns are
        // the fallback for flat files. Same logic on rescan,
        // so grouping never flips back.
        val grouped = FolderGrouping.group(
            sources.map {
                GroupItem(it.serverId, it.path, it.fileName)
            }
        )
        val parsedBySource = mutableMapOf<Long, ParsedName>()
        val sourcesByKey =
            mutableMapOf<String, MutableList<OldSource>>()
        for (source in sources) {
            parsedBySource[source.id] =
                grouped["${source.serverId}|${source.path}"]
                    ?: FilenameParser.parse(
                        source.fileName,
                        CrawlNames.folderNamesOf(
                            source.path.substringBeforeLast('/', "")
                        )
                    )
        }
        for (source in sources) {
            val parsed = parsedBySource[source.id]!!
            sourcesByKey.getOrPut(parsed.mediaKey) { mutableListOf() }
                .add(source)
        }
        val existingByKey = oldMedia.values.associateBy { it.key }

        // Resolve/create the target row for each identity and
        // refresh its parsed fields + category from all paths.
        val targetByKey = mutableMapOf<String, Long>()
        val targetBySource = mutableMapOf<Long, Long>()
        for ((key, group) in sourcesByKey) {
            val parsed = parsedBySource[group.first().id]!!
            val contributors = group.mapNotNull { oldMedia[it.mediaId] }
            val category = CategoryLogic.detectFromPaths(
                group.map { it.path }
            )
            val values = ContentValues().apply {
                put("media_key", parsed.mediaKey)
                if (parsed.seriesKey != null) {
                    put("series_key", parsed.seriesKey)
                } else {
                    putNull("series_key")
                }
                put("title", parsed.title)
                if (parsed.year != null) put("year", parsed.year)
                else putNull("year")
                if (parsed.yearEnd != null) {
                    put("year_end", parsed.yearEnd)
                } else {
                    putNull("year_end")
                }
                put("year_ongoing", if (parsed.yearOngoing) 1 else 0)
                put("type", parsed.type.name)
                if (parsed.season != null) put("season", parsed.season)
                else putNull("season")
                if (parsed.episode != null) {
                    put("episode", parsed.episode)
                } else {
                    putNull("episode")
                }
                put(
                    "category",
                    if (category == MediaCategory.NONE) ""
                    else category.name
                )
                if (parsed.episodeTitle != null) {
                    put("episode_title", parsed.episodeTitle)
                } else {
                    putNull("episode_title")
                }
                put(
                    "favorite",
                    if (contributors.any { it.favorite }) 1 else 0
                )
                put(
                    "watched",
                    if (contributors.any { it.watched }) 1 else 0
                )
            }
            val existing = existingByKey[key]
            val targetId: Long
            if (existing != null) {
                db.update(
                    "media", values, "id = ?",
                    arrayOf(existing.id.toString())
                )
                targetId = existing.id
            } else {
                values.put(
                    "added_at",
                    contributors.minOfOrNull { it.addedAt }
                        ?: System.currentTimeMillis()
                )
                targetId = db.insertOrThrow("media", null, values)
            }
            targetByKey[key] = targetId
            for (source in group) {
                targetBySource[source.id] = targetId
                val sourceValues = ContentValues().apply {
                    put("media_id", targetId)
                    put("quality", parsedBySource[source.id]!!.quality)
                    put(
                        "quality_rank",
                        parsedBySource[source.id]!!.qualityRank
                    )
                }
                db.update(
                    "sources", sourceValues, "id = ?",
                    arrayOf(source.id.toString())
                )
            }
        }

        // Old row -> its target rows (usually one; several when
        // a bogus merge split apart).
        val targetsByOld = mutableMapOf<Long, MutableSet<Long>>()
        for (source in sources) {
            val target = targetBySource[source.id] ?: continue
            targetsByOld.getOrPut(source.mediaId) { mutableSetOf() }
                .add(target)
        }
        fun resolveTarget(oldMediaId: Long, sourceId: Long): Long? =
            targetBySource[sourceId]
                ?: targetsByOld[oldMediaId]?.singleOrNull()

        // Downloads follow their source file.
        val downloadRows = mutableListOf<Triple<Long, Long, Long>>()
        runCatching {
            db.query(
                "downloads", arrayOf("id", "media_id", "source_id"),
                "media_id != 0", null, null, null, null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    downloadRows.add(
                        Triple(
                            cursor.getLong(0), cursor.getLong(1),
                            cursor.getLong(2)
                        )
                    )
                }
            }
        }
        for ((downloadId, oldMediaId, sourceId) in downloadRows) {
            val target = resolveTarget(oldMediaId, sourceId)
                ?: continue
            if (target != oldMediaId) {
                val values = ContentValues().apply {
                    put("media_id", target)
                }
                db.update(
                    "downloads", values, "id = ?",
                    arrayOf(downloadId.toString())
                )
            }
        }

        // History follows its source file; on merge conflicts the
        // most recently played entry wins.
        data class HistoryRow(
            val mediaId: Long, val positionMs: Long,
            val durationMs: Long, val lastPlayedAt: Long,
            val sourceId: Long
        )
        val historyRows = mutableListOf<HistoryRow>()
        runCatching {
            db.query(
                "history",
                arrayOf(
                    "media_id", "position_ms", "duration_ms",
                    "last_played_at", "source_id"
                ),
                null, null, null, null, null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    historyRows.add(
                        HistoryRow(
                            mediaId = cursor.getLong(0),
                            positionMs = cursor.getLong(1),
                            durationMs = cursor.getLong(2),
                            lastPlayedAt = cursor.getLong(3),
                            sourceId = cursor.getLong(4)
                        )
                    )
                }
            }
        }
        val movedHistory = mutableMapOf<Long, HistoryRow>()
        for (row in historyRows) {
            val target = resolveTarget(row.mediaId, row.sourceId)
                ?: continue
            val current = movedHistory[target]
            if (current == null ||
                row.lastPlayedAt > current.lastPlayedAt
            ) {
                movedHistory[target] = row
            }
        }
        for ((target, row) in movedHistory) {
            if (target == row.mediaId) continue
            db.delete(
                "history", "media_id = ?",
                arrayOf(row.mediaId.toString())
            )
            val values = ContentValues().apply {
                put("media_id", target)
                put("position_ms", row.positionMs)
                put("duration_ms", row.durationMs)
                put("last_played_at", row.lastPlayedAt)
                put("source_id", row.sourceId)
            }
            db.insertWithOnConflict(
                "history", null, values,
                SQLiteDatabase.CONFLICT_REPLACE
            )
        }

        // Drop old rows that lost every source (their identity
        // moved/split). Rows that never had sources keep their
        // history and are left alone.
        val surviving = targetByKey.values.toSet()
        for ((oldId, targets) in targetsByOld) {
            if (oldId in surviving) continue
            if (targets.isEmpty()) continue
            db.delete("history", "media_id = ?", arrayOf(oldId.toString()))
            db.delete("media", "id = ?", arrayOf(oldId.toString()))
        }

        // Server movie/series counts follow the new grouping.
        val serverIds = mutableListOf<Long>()
        runCatching {
            db.query(
                "servers", arrayOf("id"), null, null, null, null, null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    serverIds.add(cursor.getLong(0))
                }
            }
        }
        for (serverId in serverIds) {
            var movies = 0
            var series = 0
            db.rawQuery(
                """
                SELECT
                  COUNT(DISTINCT CASE WHEN m.type = 'MOVIE'
                    THEN m.id END),
                  COUNT(DISTINCT m.series_key)
                FROM sources s JOIN media m ON m.id = s.media_id
                WHERE s.server_id = ?
                """.trimIndent(),
                arrayOf(serverId.toString())
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    movies = cursor.getInt(0)
                    series = cursor.getInt(1)
                }
            }
            val values = ContentValues().apply {
                put("movie_count", movies)
                put("series_count", series)
            }
            db.update(
                "servers", values, "id = ?",
                arrayOf(serverId.toString())
            )
        }
    }

    /**
     * Fill year / year_end / year_ongoing from stored source paths
     * for rows scanned before the range was stored. Parses one
     * source per media row; only writes when the path proves a year.
     */
    private fun backfillYears(db: SQLiteDatabase) {
        val firstSource = mutableMapOf<Long, Pair<String, String>>()
        runCatching {
            db.query(
                "sources", arrayOf("media_id", "path", "file_name"),
                null, null, null, null, null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val mediaId = cursor.getLong(0)
                    if (mediaId !in firstSource) {
                        firstSource[mediaId] =
                            cursor.getString(1) to cursor.getString(2)
                    }
                }
            }
        }
        for ((mediaId, pathAndName) in firstSource) {
            val (path, fileName) = pathAndName
            val parsed = FilenameParser.parse(
                fileName,
                CrawlNames.folderNamesOf(path.substringBeforeLast('/', ""))
            )
            if (parsed.year == null) continue
            val values = ContentValues().apply {
                put("year", parsed.year)
                if (parsed.yearEnd != null) put("year_end", parsed.yearEnd)
                put("year_ongoing", if (parsed.yearOngoing) 1 else 0)
            }
            runCatching {
                db.update("media", values, "id = ?", arrayOf(mediaId.toString()))
            }
        }
    }

    /** Fill category from stored source folder paths (v6). */
    private fun backfillCategories(db: SQLiteDatabase) {
        val best = mutableMapOf<Long, MediaCategory>()
        runCatching {
            db.query(
                "sources", arrayOf("media_id", "path"),
                null, null, null, null, null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val mediaId = cursor.getLong(0)
                    if (best[mediaId] != null &&
                        best[mediaId] != MediaCategory.NONE
                    ) {
                        continue
                    }
                    val detected = CategoryLogic.detect(
                        cursor.getString(1) ?: ""
                    )
                    if (detected != MediaCategory.NONE) {
                        best[mediaId] = detected
                    }
                }
            }
        }
        for ((mediaId, category) in best) {
            val values = ContentValues().apply {
                put("category", category.name)
            }
            runCatching {
                db.update(
                    "media", values, "id = ?",
                    arrayOf(mediaId.toString())
                )
            }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    // ---- settings ---------------------------------------------------

    fun getSetting(key: String, default: String): String {
        readableDatabase.query(
            "settings", arrayOf("value"), "key = ?", arrayOf(key),
            null, null, null
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else default
        }
    }

    fun putSetting(key: String, value: String) {
        val values = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        writableDatabase.insertWithOnConflict(
            "settings", null, values, SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    // ---- servers ----------------------------------------------------

    private fun Cursor.toServer(): Server = Server(
        id = getLong(getColumnIndexOrThrow("id")),
        protocol = runCatching {
            ServerProtocol.valueOf(getString(getColumnIndexOrThrow("protocol")))
        }.getOrDefault(ServerProtocol.FTP),
        name = getString(getColumnIndexOrThrow("name")),
        host = getString(getColumnIndexOrThrow("host")),
        port = getInt(getColumnIndexOrThrow("port")),
        username = getString(getColumnIndexOrThrow("username")),
        password = PasswordCrypto.decrypt(
            getString(getColumnIndexOrThrow("password_enc")) ?: ""
        ),
        // Normalize on read so a stored "/." from an older build
        // heals itself without a schema migration.
        basePath = ServerPaths.normalizeBasePath(
            getString(getColumnIndexOrThrow("base_path"))
        ),
        autoDiscovered = getInt(getColumnIndexOrThrow("auto_discovered")) == 1,
        status = runCatching {
            ServerStatus.valueOf(getString(getColumnIndexOrThrow("status")))
        }.getOrDefault(ServerStatus.UNKNOWN),
        lastScanAt = getLong(getColumnIndexOrThrow("last_scan_at")),
        movieCount = getInt(getColumnIndexOrThrow("movie_count")),
        seriesCount = getInt(getColumnIndexOrThrow("series_count")),
        successCount = getInt(getColumnIndexOrThrow("success_count")),
        failureCount = getInt(getColumnIndexOrThrow("failure_count")),
        lastError = getString(getColumnIndexOrThrow("last_error")) ?: ""
    )

    fun allServers(): List<Server> {
        val result = mutableListOf<Server>()
        readableDatabase.query(
            "servers", null, null, null, null, null, "auto_discovered ASC, name ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) result.add(cursor.toServer())
        }
        return result
    }

    fun serverById(id: Long): Server? {
        readableDatabase.query(
            "servers", null, "id = ?", arrayOf(id.toString()),
            null, null, null
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toServer() else null
        }
    }

    fun serverByHostPort(host: String, port: Int): Server? {
        readableDatabase.query(
            "servers", null, "protocol = 'FTP' AND host = ? AND port = ?",
            arrayOf(host, port.toString()), null, null, null
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toServer() else null
        }
    }

    fun serverByAddress(
        protocol: ServerProtocol,
        host: String,
        port: Int,
        basePath: String
    ): Server? {
        readableDatabase.query(
            "servers", null,
            "protocol = ? AND host = ? AND port = ? AND base_path = ?",
            arrayOf(
                protocol.name, host, port.toString(),
                ServerPaths.normalizeBasePath(basePath)
            ),
            null, null, null
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toServer() else null
        }
    }

    fun upsertServer(server: Server): Long {
        val values = ContentValues().apply {
            put("protocol", server.protocol.name)
            put("name", server.name)
            put("host", server.host)
            put("port", server.port)
            put("username", server.username)
            put("password_enc", PasswordCrypto.encrypt(server.password))
            put("base_path", ServerPaths.normalizeBasePath(server.basePath))
            put("auto_discovered", if (server.autoDiscovered) 1 else 0)
        }
        return if (server.id == 0L) {
            writableDatabase.insertOrThrow("servers", null, values)
        } else {
            writableDatabase.update(
                "servers", values, "id = ?", arrayOf(server.id.toString())
            )
            server.id
        }
    }

    fun deleteServer(id: Long) {
        writableDatabase.delete("servers", "id = ?", arrayOf(id.toString()))
        pruneOrphanMedia()
    }

    fun updateServerState(
        id: Long,
        status: ServerStatus,
        lastError: String = "",
        lastScanAt: Long? = null,
        movieCount: Int? = null,
        seriesCount: Int? = null
    ) {
        val values = ContentValues().apply {
            put("status", status.name)
            put("last_error", lastError)
            lastScanAt?.let { put("last_scan_at", it) }
            movieCount?.let { put("movie_count", it) }
            seriesCount?.let { put("series_count", it) }
        }
        writableDatabase.update("servers", values, "id = ?", arrayOf(id.toString()))
    }

    fun recordServerOutcome(id: Long, success: Boolean) {
        val column = if (success) "success_count" else "failure_count"
        writableDatabase.execSQL(
            "UPDATE servers SET $column = $column + 1 WHERE id = ?",
            arrayOf(id)
        )
    }

    // ---- media / sources ---------------------------------------------

    /**
     * Insert one batch of crawled files for [serverId]. Existing
     * sources are updated in place so history keeps pointing at them.
     */
    fun upsertCrawled(serverId: Long, files: List<CrawledFile>) {
        // Folder-first verification within this scan batch
        // (v0.6.1): files sharing a show folder group by that
        // folder, flat files by filename + sibling evidence.
        // A folder split across batches (or partly verified)
        // is made whole by reclassifyAll() after the scan.
        val videos = files.filter { !it.isPoster && !it.isSubtitle }
        val grouped = FolderGrouping.group(
            videos.map { GroupItem(serverId, it.path, it.fileName) }
        )
        val batchParsed = videos.associate { file ->
            file.path to (grouped["$serverId|${file.path}"]
                ?: FilenameParser.parse(
                    file.fileName,
                    CrawlNames.folderNamesOf(
                        file.path.substringBeforeLast('/', "")
                    )
                ))
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (file in files) {
                if (file.isPoster) {
                    val values = ContentValues().apply {
                        put("server_id", serverId)
                        put("path", file.path)
                        put(
                            "dir_path",
                            file.path.substringBeforeLast('/', "")
                        )
                        put("rank", PosterNames.rankOf(file.fileName) ?: 9)
                        put("size_bytes", file.sizeBytes)
                    }
                    db.insertWithOnConflict(
                        "posters", null, values,
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                } else if (file.isSubtitle) {
                    val dir = file.path.substringBeforeLast('/', "")
                    val values = ContentValues().apply {
                        put("server_id", serverId)
                        put("path", file.path)
                        put("dir_path", dir)
                        put("stem", FilenameParser.stemOf(file.fileName).lowercase())
                        put("ext", FilenameParser.extensionOf(file.fileName))
                    }
                    db.insertWithOnConflict(
                        "subtitles", null, values, SQLiteDatabase.CONFLICT_IGNORE
                    )
                } else {
                    val parsed = batchParsed[file.path]
                        ?: FilenameParser.parse(
                            file.fileName,
                            CrawlNames.folderNamesOf(
                                file.path.substringBeforeLast('/', "")
                            )
                        )
                    val mediaId = upsertMedia(
                        db, parsed,
                        CategoryLogic.detect(file.path)
                    )
                    val values = ContentValues().apply {
                        put("media_id", mediaId)
                        put("server_id", serverId)
                        put("path", file.path)
                        put("file_name", file.fileName)
                        put("size_bytes", file.sizeBytes)
                        put("quality", parsed.quality)
                        put("quality_rank", parsed.qualityRank)
                    }
                    db.insertWithOnConflict(
                        "sources", null, values, SQLiteDatabase.CONFLICT_REPLACE
                    )
                    // Category is a title-level vote across every
                    // server's path for this title, recomputed so
                    // a rescan can also clear a wrong category.
                    val paths = mutableListOf<String>()
                    db.query(
                        "sources", arrayOf("path"), "media_id = ?",
                        arrayOf(mediaId.toString()),
                        null, null, null
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            cursor.getString(0)?.let { paths.add(it) }
                        }
                    }
                    val category = CategoryLogic.detectFromPaths(paths)
                    val categoryValues = ContentValues().apply {
                        put(
                            "category",
                            if (category == MediaCategory.NONE) ""
                            else category.name
                        )
                    }
                    db.update(
                        "media", categoryValues, "id = ?",
                        arrayOf(mediaId.toString())
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun upsertMedia(
        db: SQLiteDatabase,
        parsed: ParsedName,
        category: MediaCategory = MediaCategory.NONE
    ): Long {
        db.query(
            "media", arrayOf("id"), "media_key = ?",
            arrayOf(parsed.mediaKey), null, null, null
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                val existingId = cursor.getLong(0)
                // Rescan refreshes the episode name too (rows
                // scanned before v0.5.9 have none stored).
                runCatching {
                    val epValues = ContentValues().apply {
                        if (parsed.episodeTitle != null) {
                            put("episode_title", parsed.episodeTitle)
                        } else {
                            putNull("episode_title")
                        }
                    }
                    db.update(
                        "media", epValues, "id = ?",
                        arrayOf(existingId.toString())
                    )
                }
                // Rescan refreshes the year range from the path, so
                // rows scanned before it was stored fill in.
                if (parsed.year != null) {
                    val yearValues = ContentValues().apply {
                        put("year", parsed.year)
                        if (parsed.yearEnd != null) {
                            put("year_end", parsed.yearEnd)
                        }
                        put(
                            "year_ongoing",
                            if (parsed.yearOngoing) 1 else 0
                        )
                    }
                    db.update(
                        "media", yearValues, "id = ?",
                        arrayOf(existingId.toString())
                    )
                }
                if (category != MediaCategory.NONE) {
                    val categoryValues = ContentValues().apply {
                        put("category", category.name)
                    }
                    runCatching {
                        db.update(
                            "media", categoryValues, "id = ?",
                            arrayOf(existingId.toString())
                        )
                    }
                }
                return existingId
            }
        }
        val values = ContentValues().apply {
            put("media_key", parsed.mediaKey)
            if (parsed.seriesKey != null) put("series_key", parsed.seriesKey)
            else putNull("series_key")
            put("title", parsed.title)
            if (parsed.year != null) put("year", parsed.year) else putNull("year")
            if (parsed.yearEnd != null) put("year_end", parsed.yearEnd)
            else putNull("year_end")
            put("year_ongoing", if (parsed.yearOngoing) 1 else 0)
            put("type", parsed.type.name)
            if (parsed.season != null) put("season", parsed.season) else putNull("season")
            if (parsed.episode != null) put("episode", parsed.episode)
            else putNull("episode")
            put("added_at", System.currentTimeMillis())
            put(
                "category",
                if (category == MediaCategory.NONE) ""
                else category.name
            )
            if (parsed.episodeTitle != null) {
                put("episode_title", parsed.episodeTitle)
            } else {
                putNull("episode_title")
            }
        }
        return db.insertOrThrow("media", null, values)
    }

    /**
     * Everything already indexed for one server, for incremental
     * rescans: unchanged path+size files verify without parsing
     * or database writes.
     */
    /**
     * Re-verify the whole library against stored folder paths
     * (v0.6.1 folder-first grouping). Called after every scan
     * so folders split across batches, verified files and
     * cross-server copies group exactly as the migration does;
     * history/downloads/favorites follow their source.
     */
    fun reclassifyAll() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            reclassifyLibrary(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun knownFiles(serverId: Long): KnownFiles {
        val videos = mutableMapOf<String, KnownVideo>()
        readableDatabase.rawQuery(
            """
            SELECT s.path, s.size_bytes, m.media_key, m.series_key, m.type
            FROM sources s JOIN media m ON m.id = s.media_id
            WHERE s.server_id = ?
            """.trimIndent(),
            arrayOf(serverId.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                videos[cursor.getString(0)] = KnownVideo(
                    sizeBytes = cursor.getLong(1),
                    mediaKey = cursor.getString(2),
                    seriesKey = if (cursor.isNull(3)) {
                        null
                    } else {
                        cursor.getString(3)
                    },
                    isEpisode = cursor.getString(4) == MediaType.EPISODE.name
                )
            }
        }
        fun paths(table: String): Set<String> {
            val result = mutableSetOf<String>()
            runCatching {
                readableDatabase.query(
                    table, arrayOf("path"), "server_id = ?",
                    arrayOf(serverId.toString()), null, null, null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        result.add(cursor.getString(0))
                    }
                }
            }
            return result
        }
        return KnownFiles(
            videos = videos,
            subtitles = paths("subtitles"),
            posters = paths("posters")
        )
    }

    /** After a full crawl, drop this server's vanished files.
     *  Returns how many indexed files were removed. */
    fun removeStaleSources(
        serverId: Long,
        seenVideoPaths: Set<String>,
        seenSubtitlePaths: Set<String>,
        seenPosterPaths: Set<String> = emptySet()
    ): Int {
        val db = writableDatabase
        var removedCount = 0
        db.beginTransaction()
        try {
            val staleSources = mutableListOf<Long>()
            db.query(
                "sources", arrayOf("id", "path"), "server_id = ?",
                arrayOf(serverId.toString()), null, null, null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) !in seenVideoPaths) {
                        staleSources.add(cursor.getLong(0))
                    }
                }
            }
            for (id in staleSources) {
                db.delete("sources", "id = ?", arrayOf(id.toString()))
            }
            val staleSubs = mutableListOf<Long>()
            db.query(
                "subtitles", arrayOf("id", "path"), "server_id = ?",
                arrayOf(serverId.toString()), null, null, null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) !in seenSubtitlePaths) {
                        staleSubs.add(cursor.getLong(0))
                    }
                }
            }
            for (id in staleSubs) {
                db.delete("subtitles", "id = ?", arrayOf(id.toString()))
            }
            val stalePosters = mutableListOf<Long>()
            runCatching {
                db.query(
                    "posters", arrayOf("id", "path"), "server_id = ?",
                    arrayOf(serverId.toString()), null, null, null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        if (cursor.getString(1) !in seenPosterPaths) {
                            stalePosters.add(cursor.getLong(0))
                        }
                    }
                }
            }
            for (id in stalePosters) {
                db.delete("posters", "id = ?", arrayOf(id.toString()))
            }
            db.setTransactionSuccessful()
            removedCount = staleSources.size + staleSubs.size +
                stalePosters.size
        } finally {
            db.endTransaction()
        }
        pruneOrphanMedia()
        return removedCount
    }

    private fun pruneOrphanMedia() {
        // Keep media that still has a source or a history entry, so
        // Continue Watching survives a server being offline/removed.
        writableDatabase.execSQL(
            """
            DELETE FROM media
            WHERE id NOT IN (SELECT media_id FROM sources)
              AND id NOT IN (SELECT media_id FROM history)
              AND favorite = 0 AND watched = 0
            """.trimIndent()
        )
    }

    fun serverCounts(serverId: Long): Pair<Int, Int> {
        var movies = 0
        var series = 0
        readableDatabase.rawQuery(
            """
            SELECT
              COUNT(DISTINCT CASE WHEN m.type = 'MOVIE' THEN m.id END),
              COUNT(DISTINCT m.series_key)
            FROM sources s JOIN media m ON m.id = s.media_id
            WHERE s.server_id = ?
            """.trimIndent(),
            arrayOf(serverId.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                movies = cursor.getInt(0)
                series = cursor.getInt(1)
            }
        }
        return movies to series
    }

    fun library(): List<MediaEntry> {
        val sourcesByMedia = mutableMapOf<Long, MutableList<Source>>()
        readableDatabase.rawQuery(
            """
            SELECT s.id, s.media_id, s.server_id, sv.name, s.path,
                   s.file_name, s.size_bytes, s.quality, s.quality_rank,
                   sv.success_count, sv.failure_count, sv.protocol
            FROM sources s JOIN servers sv ON sv.id = s.server_id
            """.trimIndent(), null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val source = Source(
                    id = cursor.getLong(0),
                    mediaId = cursor.getLong(1),
                    serverId = cursor.getLong(2),
                    serverName = cursor.getString(3),
                    path = cursor.getString(4),
                    fileName = cursor.getString(5),
                    sizeBytes = cursor.getLong(6),
                    quality = cursor.getString(7),
                    qualityRank = cursor.getInt(8),
                    serverSuccess = cursor.getInt(9),
                    serverFailure = cursor.getInt(10),
                    serverProtocol = runCatching {
                        ServerProtocol.valueOf(cursor.getString(11))
                    }.getOrDefault(ServerProtocol.FTP)
                )
                sourcesByMedia.getOrPut(source.mediaId) { mutableListOf() }
                    .add(source)
            }
        }

        val subtitleStems = mutableSetOf<String>()
        readableDatabase.query(
            "subtitles", arrayOf("server_id", "dir_path", "stem"),
            null, null, null, null, null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                subtitleStems.add(
                    "${cursor.getLong(0)}|${cursor.getString(1)}|${cursor.getString(2)}"
                )
            }
        }

        val entries = mutableListOf<MediaEntry>()
        readableDatabase.query(
            "media", null, null, null, null, null, "added_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(cursor.getColumnIndexOrThrow("id"))
                val sources = sourcesByMedia[id].orEmpty()
                if (sources.isEmpty()) continue
                val hasSubtitle = sources.any { source ->
                    val dir = source.path.substringBeforeLast('/', "")
                    val stem = FilenameParser.stemOf(source.fileName).lowercase()
                    "${source.serverId}|$dir|$stem" in subtitleStems
                }
                val yearIndex = cursor.getColumnIndexOrThrow("year")
                val yearEndIndex = cursor.getColumnIndex("year_end")
                val yearOngoingIndex = cursor.getColumnIndex("year_ongoing")
                val favoriteIndex = cursor.getColumnIndex("favorite")
                val categoryIndex = cursor.getColumnIndex("category")
                val watchedIndex = cursor.getColumnIndex("watched")
                val seasonIndex = cursor.getColumnIndexOrThrow("season")
                val episodeIndex = cursor.getColumnIndexOrThrow("episode")
                val seriesIndex = cursor.getColumnIndexOrThrow("series_key")
                // Rows that still lack a year (e.g. scanned before
                // the range existed and missed by migration) get it
                // from the stored source path on read, no rescan.
                var year = if (cursor.isNull(yearIndex)) null
                    else cursor.getInt(yearIndex)
                var yearEnd = if (yearEndIndex < 0 ||
                    cursor.isNull(yearEndIndex)
                ) null else cursor.getInt(yearEndIndex)
                var yearOngoing = yearOngoingIndex >= 0 &&
                    !cursor.isNull(yearOngoingIndex) &&
                    cursor.getInt(yearOngoingIndex) != 0
                if (year == null) {
                    val first = sources.first()
                    val parsed = FilenameParser.parse(
                        first.fileName,
                        CrawlNames.folderNamesOf(
                            first.path.substringBeforeLast('/', "")
                        )
                    )
                    year = parsed.year
                    yearEnd = parsed.yearEnd
                    yearOngoing = parsed.yearOngoing
                }
                entries.add(
                    MediaEntry(
                        id = id,
                        mediaKey = cursor.getString(
                            cursor.getColumnIndexOrThrow("media_key")
                        ),
                        seriesKey = if (cursor.isNull(seriesIndex)) null
                        else cursor.getString(seriesIndex),
                        title = cursor.getString(
                            cursor.getColumnIndexOrThrow("title")
                        ),
                        year = year,
                        yearEnd = yearEnd,
                        yearOngoing = yearOngoing,
                        type = runCatching {
                            MediaType.valueOf(
                                cursor.getString(
                                    cursor.getColumnIndexOrThrow("type")
                                )
                            )
                        }.getOrDefault(MediaType.MOVIE),
                        season = if (cursor.isNull(seasonIndex)) null
                        else cursor.getInt(seasonIndex),
                        episode = if (cursor.isNull(episodeIndex)) null
                        else cursor.getInt(episodeIndex),
                        addedAt = cursor.getLong(
                            cursor.getColumnIndexOrThrow("added_at")
                        ),
                        sources = sources,
                        hasSubtitle = hasSubtitle,
                        favorite = favoriteIndex >= 0 &&
                            !cursor.isNull(favoriteIndex) &&
                            cursor.getInt(favoriteIndex) != 0,
                        watched = watchedIndex >= 0 &&
                            !cursor.isNull(watchedIndex) &&
                            cursor.getInt(watchedIndex) != 0,
                        episodeTitle = run {
                            val i = cursor.getColumnIndex(
                                "episode_title"
                            )
                            if (i >= 0 && !cursor.isNull(i)) {
                                cursor.getString(i)
                                    ?.takeIf { it.isNotBlank() }
                            } else {
                                null
                            }
                        },
                        category = run {
                            val stored = if (categoryIndex >= 0 &&
                                !cursor.isNull(categoryIndex)
                            ) {
                                CategoryLogic.fromStored(
                                    cursor.getString(categoryIndex)
                                )
                            } else {
                                MediaCategory.NONE
                            }
                            // Heal rows scanned before v6 (or a
                            // missed backfill) from source paths.
                            if (stored != MediaCategory.NONE) {
                                stored
                            } else {
                                sources.firstNotNullOfOrNull { source ->
                                    CategoryLogic.detect(source.path)
                                        .takeIf {
                                            it != MediaCategory.NONE
                                        }
                                } ?: MediaCategory.NONE
                            }
                        }
                    )
                )
            }
        }
        // Attach folder posters: a poster in the title folder (or
        // the series root above a Season folder) belongs to that
        // title only; PosterMatching refuses shared category
        // posters. Missing table (pre-v4 read) means no posters.
        val posters = mutableListOf<PosterRef>()
        runCatching {
            readableDatabase.query(
                "posters", arrayOf("server_id", "path", "dir_path", "rank", "size_bytes"),
                null, null, null, null, null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    posters.add(
                        PosterRef(
                            serverId = cursor.getLong(0),
                            path = cursor.getString(1),
                            dirPath = cursor.getString(2),
                            rank = cursor.getInt(3),
                            sizeBytes = cursor.getLong(4)
                        )
                    )
                }
            }
        }
        if (posters.isEmpty()) return entries
        val candidates = entries.flatMap { entry ->
            entry.sources.map { source ->
                PosterMatching.Candidate(
                    entryId = entry.id,
                    titleKey = entry.seriesKey ?: entry.mediaKey,
                    serverId = source.serverId,
                    dirs = PosterMatching.candidateDirsOf(source.path),
                    title = entry.title
                )
            }
        }
        val assigned = PosterMatching.assign(candidates, posters)
        if (assigned.isEmpty()) return entries
        return entries.map { entry ->
            assigned[entry.id]?.let { entry.copy(poster = it) } ?: entry
        }
    }

    /** External subtitle paths matched to one source file. */
    fun subtitlesFor(source: Source): List<Pair<String, String>> {
        val dir = source.path.substringBeforeLast('/', "")
        val stem = FilenameParser.stemOf(source.fileName).lowercase()
        val result = mutableListOf<Pair<String, String>>()
        readableDatabase.query(
            "subtitles", arrayOf("path", "ext"),
            "server_id = ? AND dir_path = ? AND stem = ?",
            arrayOf(source.serverId.toString(), dir, stem),
            null, null, null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.getString(0) to cursor.getString(1))
            }
        }
        return result
    }

    /** Favorite is per title: a series toggles all its episodes. */
    fun setFavorite(mediaId: Long, seriesKey: String?, favorite: Boolean) {
        val values = ContentValues().apply {
            put("favorite", if (favorite) 1 else 0)
        }
        if (seriesKey != null) {
            writableDatabase.update(
                "media", values, "series_key = ?", arrayOf(seriesKey)
            )
        } else {
            writableDatabase.update(
                "media", values, "id = ?", arrayOf(mediaId.toString())
            )
        }
    }

    fun setWatched(mediaId: Long, watched: Boolean) {
        val values = ContentValues().apply {
            put("watched", if (watched) 1 else 0)
        }
        writableDatabase.update(
            "media", values, "id = ?", arrayOf(mediaId.toString())
        )
    }

    /** Mark a whole series watched/unwatched (all episodes). */
    fun setSeriesWatched(seriesKey: String, watched: Boolean) {
        val values = ContentValues().apply {
            put("watched", if (watched) 1 else 0)
        }
        writableDatabase.update(
            "media", values, "series_key = ?", arrayOf(seriesKey)
        )
    }

    fun clearIndex() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("sources", null, null)
            db.delete("subtitles", null, null)
            runCatching { db.delete("posters", null, null) }
            db.delete("history", null, null)
            db.delete("media", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---- history -----------------------------------------------------

    fun saveHistory(
        mediaId: Long,
        positionMs: Long,
        durationMs: Long,
        sourceId: Long
    ) {
        val values = ContentValues().apply {
            put("media_id", mediaId)
            put("position_ms", positionMs)
            put("duration_ms", durationMs)
            put("last_played_at", System.currentTimeMillis())
            put("source_id", sourceId)
        }
        writableDatabase.insertWithOnConflict(
            "history", null, values, SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun history(): Map<Long, HistoryEntry> {
        val result = mutableMapOf<Long, HistoryEntry>()
        readableDatabase.query(
            "history", null, null, null, null, null, "last_played_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val entry = HistoryEntry(
                    mediaId = cursor.getLong(
                        cursor.getColumnIndexOrThrow("media_id")
                    ),
                    positionMs = cursor.getLong(
                        cursor.getColumnIndexOrThrow("position_ms")
                    ),
                    durationMs = cursor.getLong(
                        cursor.getColumnIndexOrThrow("duration_ms")
                    ),
                    lastPlayedAt = cursor.getLong(
                        cursor.getColumnIndexOrThrow("last_played_at")
                    ),
                    sourceId = cursor.getLong(
                        cursor.getColumnIndexOrThrow("source_id")
                    )
                )
                result[entry.mediaId] = entry
            }
        }
        return result
    }

    fun clearHistory() {
        writableDatabase.delete("history", null, null)
        // Stream resume positions are history too; saved streams
        // themselves stay.
        runCatching {
            writableDatabase.execSQL(
                "UPDATE streams SET position_ms = 0, duration_ms = 0"
            )
        }
    }


    // ---- network streams ----------------------------------------------

    private fun Cursor.toStream(): NetworkStream {
        val displayUrl = getString(getColumnIndexOrThrow("url"))
        val username = getString(getColumnIndexOrThrow("username")) ?: ""
        val password = PasswordCrypto.decrypt(
            getString(getColumnIndexOrThrow("password_enc")) ?: ""
        )
        return NetworkStream(
            id = getLong(getColumnIndexOrThrow("id")),
            title = getString(getColumnIndexOrThrow("title")),
            url = StreamUrls.joinCredentials(displayUrl, username, password),
            displayUrl = displayUrl,
            kind = runCatching {
                StreamKind.valueOf(getString(getColumnIndexOrThrow("kind")))
            }.getOrDefault(StreamKind.FILE),
            saved = getInt(getColumnIndexOrThrow("saved")) != 0,
            positionMs = getLong(getColumnIndexOrThrow("position_ms")),
            durationMs = getLong(getColumnIndexOrThrow("duration_ms")),
            lastPlayedAt = getLong(getColumnIndexOrThrow("last_played_at")),
            createdAt = getLong(getColumnIndexOrThrow("created_at"))
        )
    }

    /** Saved streams (Home section) or recent unsaved ones. */
    fun streams(saved: Boolean): List<NetworkStream> {
        val result = mutableListOf<NetworkStream>()
        runCatching {
            readableDatabase.query(
                "streams", null, "saved = ?",
                arrayOf(if (saved) "1" else "0"), null, null,
                if (saved) "title COLLATE NOCASE ASC"
                else "last_played_at DESC"
            ).use { cursor ->
                while (cursor.moveToNext()) result.add(cursor.toStream())
            }
        }
        return if (saved) result else result.take(RecentStreams.MAX_RECENT)
    }

    fun streamById(id: Long): NetworkStream? {
        runCatching {
            readableDatabase.query(
                "streams", null, "id = ?", arrayOf(id.toString()),
                null, null, null
            ).use { cursor ->
                return if (cursor.moveToFirst()) cursor.toStream() else null
            }
        }
        return null
    }

    /**
     * Insert or touch one stream. An existing row (same display
     * URL + username) keeps its position; [saved] only ever turns
     * on here, never off, so replaying a saved stream from the
     * sheet does not unsave it. Returns the row id.
     */
    fun upsertStream(
        parsed: ParsedStream,
        title: String,
        saved: Boolean,
        playedNow: Boolean
    ): Long {
        val now = System.currentTimeMillis()
        val existing = runCatching {
            readableDatabase.query(
                "streams", arrayOf("id", "saved"),
                "url = ? AND username = ?",
                arrayOf(parsed.displayUrl, parsed.username),
                null, null, null
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getLong(0) to (cursor.getInt(1) != 0)
                } else {
                    null
                }
            }
        }.getOrNull()
        val values = ContentValues().apply {
            put("title", title.ifBlank { parsed.suggestedTitle })
            put("url", parsed.displayUrl)
            put("username", parsed.username)
            put("password_enc", PasswordCrypto.encrypt(parsed.password))
            put("kind", parsed.kind.name)
            put("saved", if (saved || existing?.second == true) 1 else 0)
            if (playedNow) put("last_played_at", now)
        }
        return if (existing != null) {
            writableDatabase.update(
                "streams", values, "id = ?",
                arrayOf(existing.first.toString())
            )
            existing.first
        } else {
            values.put("created_at", now)
            if (!playedNow) values.put("last_played_at", 0)
            writableDatabase.insertOrThrow("streams", null, values)
        }
    }

    fun renameStream(id: Long, title: String) {
        if (title.isBlank()) return
        val values = ContentValues().apply { put("title", title.trim()) }
        writableDatabase.update(
            "streams", values, "id = ?", arrayOf(id.toString())
        )
    }

    fun deleteStream(id: Long) {
        runCatching {
            writableDatabase.delete(
                "streams", "id = ?", arrayOf(id.toString())
            )
        }
    }

    fun saveStreamPosition(id: Long, positionMs: Long, durationMs: Long) {
        val values = ContentValues().apply {
            put("position_ms", positionMs)
            put("duration_ms", durationMs)
            put("last_played_at", System.currentTimeMillis())
        }
        runCatching {
            writableDatabase.update(
                "streams", values, "id = ?", arrayOf(id.toString())
            )
        }
    }

    /** Clear recent (unsaved) streams, keeping any a download
     *  still references so its credentials survive. */
    fun clearRecentStreams() {
        runCatching {
            writableDatabase.execSQL(
                "DELETE FROM streams WHERE saved = 0 AND id NOT IN " +
                    "(SELECT stream_id FROM downloads)"
            )
        }
    }

    // ---- downloads ---------------------------------------------------

    private fun Cursor.toDownload(): DownloadItem = DownloadItem(
        id = getLong(getColumnIndexOrThrow("id")),
        mediaId = getLong(getColumnIndexOrThrow("media_id")),
        sourceId = getLong(getColumnIndexOrThrow("source_id")),
        title = getString(getColumnIndexOrThrow("title")),
        fileName = getString(getColumnIndexOrThrow("file_name")),
        localPath = getString(getColumnIndexOrThrow("local_path")),
        totalBytes = getLong(getColumnIndexOrThrow("total_bytes")),
        downloadedBytes = getLong(getColumnIndexOrThrow("downloaded_bytes")),
        status = runCatching {
            DownloadStatus.valueOf(getString(getColumnIndexOrThrow("status")))
        }.getOrDefault(DownloadStatus.FAILED),
        note = getString(getColumnIndexOrThrow("note")) ?: "",
        createdAt = getLong(getColumnIndexOrThrow("created_at")),
        segments = getColumnIndex("segments").let { index ->
            if (index >= 0 && !isNull(index)) getString(index) ?: ""
            else ""
        },
        streamId = getColumnIndex("stream_id").let { index ->
            if (index >= 0 && !isNull(index)) getLong(index) else 0L
        }
    )

    fun insertDownload(item: DownloadItem): Long {
        val values = ContentValues().apply {
            put("media_id", item.mediaId)
            put("source_id", item.sourceId)
            put("title", item.title)
            put("file_name", item.fileName)
            put("local_path", item.localPath)
            put("total_bytes", item.totalBytes)
            put("downloaded_bytes", item.downloadedBytes)
            put("status", item.status.name)
            put("note", item.note)
            put("created_at", System.currentTimeMillis())
            put("segments", item.segments)
            put("stream_id", item.streamId)
        }
        return writableDatabase.insertOrThrow("downloads", null, values)
    }

    fun updateDownload(
        id: Long,
        status: DownloadStatus? = null,
        downloadedBytes: Long? = null,
        totalBytes: Long? = null,
        sourceId: Long? = null,
        note: String? = null,
        segments: String? = null
    ) {
        val values = ContentValues().apply {
            status?.let { put("status", it.name) }
            downloadedBytes?.let { put("downloaded_bytes", it) }
            totalBytes?.let { put("total_bytes", it) }
            sourceId?.let { put("source_id", it) }
            note?.let { put("note", it) }
            segments?.let { put("segments", it) }
        }
        if (values.size() > 0) {
            writableDatabase.update(
                "downloads", values, "id = ?", arrayOf(id.toString())
            )
        }
    }

    fun downloadById(id: Long): DownloadItem? {
        readableDatabase.query(
            "downloads", null, "id = ?", arrayOf(id.toString()),
            null, null, null
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toDownload() else null
        }
    }

    fun allDownloads(): List<DownloadItem> {
        val result = mutableListOf<DownloadItem>()
        readableDatabase.query(
            "downloads", null, null, null, null, null, "created_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) result.add(cursor.toDownload())
        }
        return result
    }


    fun deleteDownload(id: Long) {
        writableDatabase.delete("downloads", "id = ?", arrayOf(id.toString()))
    }

    companion object {
        // url never contains credentials; username is plain and
        // the password is Keystore-encrypted, like server passwords.
        private const val STREAMS_TABLE_SQL = """
            CREATE TABLE IF NOT EXISTS streams (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                url TEXT NOT NULL,
                username TEXT NOT NULL DEFAULT '',
                password_enc TEXT NOT NULL DEFAULT '',
                kind TEXT NOT NULL DEFAULT 'FILE',
                saved INTEGER NOT NULL DEFAULT 0,
                position_ms INTEGER NOT NULL DEFAULT 0,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                last_played_at INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL DEFAULT 0,
                UNIQUE(url, username)
            )
            """
    }
}
