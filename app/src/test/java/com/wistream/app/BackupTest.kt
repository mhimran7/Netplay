package com.wistream.app

import com.wistream.app.data.BackupData
import com.wistream.app.data.BackupLogic
import com.wistream.app.data.GateLogic
import com.wistream.app.data.GateState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupTest {

    private fun sample(): BackupData = BackupData(
        createdAt = 123456789L,
        servers = listOf(
            listOf(
                "HTTP", "dhaka flix", "example.local", 80, "",
                "/Hindi Movies", 0, 111L, 10, 2, 3, 0
            )
        ),
        media = listOf(
            listOf(
                "movie|kids in love|2016", null, "Kids In Love",
                2016, null, 0, "MOVIE", null, null, 1000L, 1, 0, ""
            ),
            listOf(
                "ep|show|1|3", "series|show", "Show \"quoted\" \\ test",
                2020, 2024, 0, "EPISODE", 1, 3, 2000L, 0, 1,
                "ANIME"
            )
        ),
        sources = listOf(
            listOf(
                "HTTP|example.local|80|/Hindi Movies",
                "movie|kids in love|2016",
                "/Hindi Movies/Kids In Love (2016)/film.mkv",
                "film.mkv", 700_000_000L, "720p", 3
            )
        ),
        history = listOf(
            listOf(
                "movie|kids in love|2016",
                "HTTP|example.local|80|/Hindi Movies",
                "/Hindi Movies/Kids In Love (2016)/film.mkv",
                60_000L, 3_600_000L, 9999L
            )
        ),
        streams = listOf(
            listOf(
                "Live", "https://example.com/live.m3u8",
                "HLS", 1, 0L, 0L, 5L, 4L
            )
        ),
        settings = mapOf(
            "auto_scan" to "1",
            "player_aspect" to "FIT"
        )
    )

    @Test
    fun serializeRoundTrip() {
        val data = sample()
        val restored = BackupLogic.unpack(BackupLogic.pack(data))
        assertEquals(data.servers.size, restored.servers.size)
        assertEquals(data.media.size, restored.media.size)
        assertEquals(
            "Kids In Love",
            restored.media[0][2]
        )
        assertEquals(
            "Show \"quoted\" \\ test",
            restored.media[1][2]
        )
        assertEquals(700_000_000L, restored.sources[0][4])
        assertEquals("1", restored.settings["auto_scan"])
        assertEquals(123456789L, restored.createdAt)
    }

    @Test
    fun chunkRoundTripAndChecksum() {
        val packed = BackupLogic.pack(sample())
        val chunks = BackupLogic.chunk(packed)
        assertTrue(chunks.all { it.length <= BackupLogic.CHUNK_CHARS })
        val joined = BackupLogic.unchunk(chunks)
        assertTrue(packed.contentEquals(joined))
        assertEquals(
            BackupLogic.sha256Hex(packed),
            BackupLogic.sha256Hex(joined)
        )
        // Big payload splits into multiple bounded chunks.
        val big = ByteArray(2_000_000) { (it % 251).toByte() }
        val bigChunks = BackupLogic.chunk(big)
        assertTrue(bigChunks.size > 1)
        assertTrue(
            bigChunks.all { it.length <= BackupLogic.CHUNK_CHARS }
        )
        assertTrue(big.contentEquals(BackupLogic.unchunk(bigChunks)))
    }

    @Test
    fun contentHashIgnoresCreatedAt() {
        val a = sample()
        val b = a.copy(createdAt = a.createdAt + 999_999)
        assertEquals(
            BackupLogic.contentHash(a),
            BackupLogic.contentHash(b)
        )
        val changed = a.copy(
            settings = a.settings + ("auto_scan" to "0")
        )
        assertFalse(
            BackupLogic.contentHash(a) ==
                BackupLogic.contentHash(changed)
        )
    }

    @Test
    fun passwordsNeverSerialized() {
        val data = sample().copy(
            settings = mapOf(
                "auto_scan" to "1",
                "server_password" to "hunter2secret",
                "api_token" to "tok-secret-value",
                "cloud_last_synced_at_uid" to "42"
            ),
            streams = listOf(
                listOf(
                    "Secret stream",
                    BackupLogic.stripUrlCredentials(
                        "https://user:hunter2secret@example.com" +
                            "/v.mp4?token=tok-secret-value&x=1"
                    ),
                    "FILE", 1, 0L, 0L, 0L, 0L
                )
            )
        )
        val json = BackupLogic.toJson(data)
        assertFalse(json.contains("hunter2secret"))
        assertFalse(json.contains("tok-secret-value"))
        assertFalse(json.contains("password"))
        assertTrue(json.contains("https://example.com/v.mp4?x=1"))
        val restored = BackupLogic.fromJson(json)
        assertEquals(setOf("auto_scan"), restored.settings.keys)
    }

    @Test
    fun stripUrlCredentials() {
        assertEquals(
            "ftp://host.local/movies/a.mkv",
            BackupLogic.stripUrlCredentials(
                "ftp://user:pass@host.local/movies/a.mkv"
            )
        )
        assertEquals(
            "https://host.local/a.m3u8",
            BackupLogic.stripUrlCredentials(
                "https://host.local/a.m3u8?auth=abc&sig=def"
            )
        )
        assertEquals(
            "https://host.local/a.mp4?quality=720",
            BackupLogic.stripUrlCredentials(
                "https://host.local/a.mp4?quality=720"
            )
        )
    }

    @Test
    fun corruptBackupRejected() {
        try {
            BackupLogic.fromJson("{not json")
            fail("corrupt backup must throw")
        } catch (expected: IllegalArgumentException) {
            // expected: restore validates before touching data
        }
        try {
            BackupLogic.fromJson("""{"v":99}""")
            fail("newer backup version must throw")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun mergeHistoryKeepsLatest() {
        val local = listOf(
            listOf<Any?>("m1", "s", "/a.mkv", 100L, 1000L, 500L),
            listOf<Any?>("m2", "s", "/b.mkv", 200L, 1000L, 900L)
        )
        val cloud = listOf(
            listOf<Any?>("m1", "s", "/a.mkv", 800L, 1000L, 950L),
            listOf<Any?>("m2", "s", "/b.mkv", 50L, 1000L, 100L),
            listOf<Any?>("m3", "s", "/c.mkv", 10L, 1000L, 700L)
        )
        val merged = BackupLogic.mergeHistory(local, cloud)
        assertEquals(3, merged.size)
        val byKey = merged.associateBy { it[0] }
        assertEquals(800L, byKey["m1"]?.get(3))
        assertEquals(200L, byKey["m2"]?.get(3))
        assertEquals(10L, byKey["m3"]?.get(3))
    }

    @Test
    fun mergeSettingsCloudWinsOnlyWhenNewer() {
        val local = mapOf("a" to "local", "b" to "local")
        val cloud = mapOf("a" to "cloud", "c" to "cloud")
        assertEquals(
            mapOf("a" to "cloud", "b" to "local", "c" to "cloud"),
            BackupLogic.mergeSettings(local, cloud, cloudNewer = true)
        )
        assertEquals(
            mapOf("a" to "local", "b" to "local", "c" to "cloud"),
            BackupLogic.mergeSettings(local, cloud, cloudNewer = false)
        )
    }

    @Test
    fun gateLogic() {
        // Not configured: setup screen, offline continue enters.
        assertEquals(
            GateState.NOT_CONFIGURED,
            GateLogic.state(
                configured = false, signedIn = false,
                initialSyncRunning = false, offlineContinued = false
            )
        )
        assertEquals(
            GateState.APP,
            GateLogic.state(
                configured = false, signedIn = false,
                initialSyncRunning = false, offlineContinued = true
            )
        )
        // Not configured: a stray sync flag never blocks the
        // offline entry (Continue offline always reaches Home).
        assertEquals(
            GateState.APP,
            GateLogic.state(
                configured = false, signedIn = false,
                initialSyncRunning = true, offlineContinued = true
            )
        )
        // Configured + signed out: login, no bypass even if the
        // offline flag is somehow set.
        assertEquals(
            GateState.LOGIN,
            GateLogic.state(
                configured = true, signedIn = false,
                initialSyncRunning = false, offlineContinued = true
            )
        )
        // Signed in + auto restore running: progress screen.
        assertEquals(
            GateState.SYNCING,
            GateLogic.state(
                configured = true, signedIn = true,
                initialSyncRunning = true, offlineContinued = false
            )
        )
        assertEquals(
            GateState.APP,
            GateLogic.state(
                configured = true, signedIn = true,
                initialSyncRunning = false, offlineContinued = false
            )
        )
        // Signed in but email not verified: verify gate,
        // even while a sync flag is somehow set.
        assertEquals(
            GateState.VERIFY_EMAIL,
            GateLogic.state(
                configured = true, signedIn = true,
                initialSyncRunning = true, offlineContinued = false,
                emailVerified = false
            )
        )
        assertEquals(
            GateState.APP,
            GateLogic.state(
                configured = true, signedIn = true,
                initialSyncRunning = false, offlineContinued = false,
                emailVerified = true
            )
        )
        // v0.7.108 offline entry: a signed-in user who
        // continued offline (button / no network / restore
        // timeout) enters even while sync is still running
        // in the background...
        assertEquals(
            GateState.APP,
            GateLogic.state(
                configured = true, signedIn = true,
                initialSyncRunning = true, offlineContinued = true
            )
        )
        // ...and even before email verification (local
        // library/downloads only; cloud stays blocked).
        assertEquals(
            GateState.APP,
            GateLogic.state(
                configured = true, signedIn = true,
                initialSyncRunning = false, offlineContinued = true,
                emailVerified = false
            )
        )
    }
}
