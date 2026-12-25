package com.wistream.app.cloud

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.wistream.app.data.BackupData
import com.wistream.app.data.BackupLogic
import com.wistream.app.data.Repository
import com.wistream.app.data.RestoreMode
import com.wistream.app.data.exportBackup
import com.wistream.app.data.importBackup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.withContext

data class CloudUser(
    val uid: String,
    val email: String,
    val name: String,
    val photoUrl: String?,
    val emailVerified: Boolean = true,
    val isGoogle: Boolean = false
) {
    /** Google accounts are already verified by Google. */
    val canEnter: Boolean get() = emailVerified || isGoogle
}

data class CloudStatus(
    val configured: Boolean = false,
    val user: CloudUser? = null,
    /** True while the login-time auto restore/backup runs. */
    val initialSyncRunning: Boolean = false,
    /** 0..100 while transferring, -1 when idle/unknown. */
    val progress: Int = -1,
    val progressText: String = "",
    val lastBackupAt: Long = 0,
    val lastBackupTitles: Int = 0,
    val lastBackupServers: Int = 0,
    val message: String = "",
    val error: String = ""
)

/**
 * Login + cloud backup. Firebase is optional at build time:
 * without google-services.json nothing here initializes and
 * the login screen offers Continue offline instead of
 * bricking the app. Once configured, sign-in is required
 * (user direction) and EVERYTHING auto-restores right after
 * login: cloud backup downloads and merges (union, never
 * deletes local-only items), then the merged result uploads
 * back if it differs. No cloud backup yet = local uploads
 * as the first backup. Failures never lock the user out:
 * the app opens with local data and sync retries later.
 *
 * Layout (own subtree only, see firestore.rules):
 *   users/{uid}/backupMeta/current   version/updatedAt/counts
 *   users/{uid}/backupChunks/{gen}_{i}  base64 gzip chunks
 */
class CloudManager(
    private val context: Context,
    private val repository: Repository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var syncJob: Job? = null
    private var retryJob: Job? = null
    private var autoBackupJob: Job? = null
    @Volatile private var initialSyncDoneForUid: String? = null
    @Volatile private var autoBackupPending = false
    @Volatile private var networkCallbackRegistered = false

    private val _status = MutableStateFlow(
        CloudStatus(configured = isConfigured())
    )
    val status: StateFlow<CloudStatus> = _status.asStateFlow()

    /**
     * True when some network (Wi-Fi/mobile) is up. Uses the
     * INTERNET capability, not VALIDATED, so a local Wi-Fi
     * without upstream still counts for LAN servers; cloud
     * calls then fail fast / retry instead of hanging.
     * Airplane mode / no network = false.
     */
    fun hasNetwork(): Boolean = runCatching {
        val cm = context.getSystemService(
            ConnectivityManager::class.java
        ) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network)
            ?: return false
        caps.hasCapability(
            NetworkCapabilities.NET_CAPABILITY_INTERNET
        )
    }.getOrDefault(false)

    fun isConfigured(): Boolean =
        runCatching { FirebaseApp.getApps(context).isNotEmpty() }
            .getOrDefault(false)

    private fun auth(): FirebaseAuth = FirebaseAuth.getInstance()
    private fun firestore(): FirebaseFirestore =
        FirebaseFirestore.getInstance()

    /** Call once from the UI; wires auth state + auto restore. */
    @Volatile private var started = false

    fun start() {
        if (started) return
        started = true
        if (!isConfigured()) {
            _status.value = CloudStatus(configured = false)
            return
        }
        registerNetworkCallback()
        runCatching {
            auth().addAuthStateListener { firebaseAuth ->
                publishUser(firebaseAuth.currentUser)
            }
        }.onFailure {
            _status.value = _status.value.copy(
                error = "Cloud could not start: ${it.message}"
            )
        }
    }

    /**
     * When connectivity returns, finish whatever offline
     * entry deferred: initial restore/merge and any queued
     * auto-backup. Merge is a union, so re-running it can
     * never delete or duplicate local items.
     */
    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        networkCallbackRegistered = true
        runCatching {
            val cm = context.getSystemService(
                ConnectivityManager::class.java
            ) ?: return
            val request = NetworkRequest.Builder()
                .addCapability(
                    NetworkCapabilities.NET_CAPABILITY_INTERNET
                )
                .build()
            cm.registerNetworkCallback(
                request,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        val user = _status.value.user
                            ?.takeIf { it.canEnter } ?: return
                        if (initialSyncDoneForUid != user.uid &&
                            syncJob?.isActive != true
                        ) {
                            runInitialSync(user)
                        } else if (autoBackupPending) {
                            autoBackupPending = false
                            scheduleAutoBackup()
                        }
                    }
                }
            )
        }
    }

    private fun publishUser(
        firebaseUser: com.google.firebase.auth.FirebaseUser?
    ) {
        val user = firebaseUser?.let {
            CloudUser(
                uid = it.uid,
                email = it.email ?: "",
                name = it.displayName ?: "",
                photoUrl = it.photoUrl?.toString(),
                emailVerified = it.isEmailVerified,
                isGoogle = it.providerData.any { provider ->
                    provider.providerId == "google.com"
                }
            )
        }
        _status.value = _status.value.copy(
            configured = true,
            user = user,
            error = if (user?.canEnter == true) {
                ""
            } else {
                _status.value.error
            }
        )
        if (user != null && user.canEnter &&
            initialSyncDoneForUid != user.uid &&
            syncJob?.isActive != true
        ) {
            runInitialSync(user)
        }
    }

    // ---- auth ------------------------------------------------------

    suspend fun signInEmail(
        email: String,
        password: String
    ): String? = authCall {
        auth().signInWithEmailAndPassword(email.trim(), password)
            .awaitTask()
    }

    suspend fun createAccount(
        email: String,
        password: String
    ): String? = authCall {
        auth().createUserWithEmailAndPassword(email.trim(), password)
            .awaitTask()
        // New email accounts must verify before entering.
        // The gate screen offers Resend if this send fails,
        // so a send failure must not hide the account.
        runCatching {
            auth().currentUser?.sendEmailVerification()?.awaitTask()
        }.onFailure {
            _status.value = _status.value.copy(
                error = "Verification email could not be sent " +
                    "yet. Tap Resend email below."
            )
        }
        publishUser(auth().currentUser)
    }

    /** Resend the verification email to the signed-in user. */
    suspend fun resendVerification(): String? = authCall {
        val user = auth().currentUser
            ?: throw IllegalStateException("Not signed in.")
        user.sendEmailVerification().awaitTask()
    }

    /**
     * "I verified" refresh: reload the account from the
     * server and re-publish it. Returns null when verified
     * (the gate then opens / sync starts), otherwise a
     * friendly message to stay on the verify screen.
     */
    suspend fun refreshVerification(): String? {
        if (!isConfigured()) return "Cloud is not set up yet."
        return try {
            withContext(Dispatchers.IO) {
                val user = auth().currentUser
                    ?: throw IllegalStateException("Not signed in.")
                user.reload().awaitTask()
                publishUser(auth().currentUser)
            }
            if (_status.value.user?.canEnter == true) {
                null
            } else {
                "Not verified yet. Open the link in your " +
                    "email, then tap I verified again."
            }
        } catch (e: Exception) {
            friendlyAuthError(e)
        }
    }

    suspend fun resetPassword(email: String): String? = authCall {
        auth().sendPasswordResetEmail(email.trim()).awaitTask()
    }

    suspend fun signInGoogle(idToken: String): String? = authCall {
        val credential =
            GoogleAuthProvider.getCredential(idToken, null)
        auth().signInWithCredential(credential).awaitTask()
    }

    /**
     * Play-required account deletion: removes the cloud
     * backup (all chunks + meta) and then the account
     * itself. Local library/downloads on this phone stay;
     * the user can clear them in Servers or uninstall.
     * Email accounts re-authenticate with [password];
     * Google accounts may be asked to sign in again first
     * (Firebase recent-login rule). Null = deleted.
     */
    suspend fun deleteAccount(password: String?): String? {
        if (!isConfigured()) return "Cloud is not set up yet."
        if (!hasNetwork()) {
            return "No internet connection. Account " +
                "deletion needs the connection back."
        }
        return try {
            withContext(Dispatchers.IO) {
                val user = auth().currentUser
                    ?: throw IllegalStateException(
                        "Not signed in."
                    )
                if (!password.isNullOrEmpty() &&
                    !user.email.isNullOrBlank()
                ) {
                    val credential =
                        EmailAuthProvider.getCredential(
                            user.email!!, password
                        )
                    user.reauthenticate(credential).awaitTask()
                }
                val uid = user.uid
                syncJob?.cancel()
                retryJob?.cancel()
                autoBackupJob?.cancel()
                val chunks = chunksCol(uid).get()
                    .awaitTask().documents
                for (batchStart in chunks.indices step 400) {
                    val batch = firestore().batch()
                    chunks.subList(
                        batchStart,
                        minOf(batchStart + 400, chunks.size)
                    ).forEach { batch.delete(it.reference) }
                    batch.commit().awaitTask()
                }
                runCatching {
                    metaDoc(uid).delete().awaitTask()
                }
                user.delete().awaitTask()
            }
            initialSyncDoneForUid = null
            _status.value = CloudStatus(
                configured = true,
                message = "Account and cloud backup deleted."
            )
            null
        } catch (e: Exception) {
            val code = (e as? FirebaseAuthException)
                ?.errorCode ?: ""
            if (code == "ERROR_REQUIRES_RECENT_LOGIN") {
                "For safety, sign out, sign in again, " +
                    "then delete the account."
            } else {
                friendlyAuthError(e)
            }
        }
    }

    fun signOut() {
        syncJob?.cancel()
        retryJob?.cancel()
        autoBackupJob?.cancel()
        initialSyncDoneForUid = null
        // Never touch FirebaseAuth when cloud is not set up:
        // getInstance() throws without an initialized app.
        if (isConfigured()) runCatching { auth().signOut() }
        _status.value = _status.value.copy(
            user = null,
            initialSyncRunning = false,
            progress = -1,
            progressText = "",
            message = ""
        )
    }

    /** Returns null on success, friendly error otherwise. */
    private suspend fun authCall(
        block: suspend () -> Unit
    ): String? {
        if (!isConfigured()) return "Cloud is not set up yet."
        return try {
            withContext(Dispatchers.IO) { block() }
            null
        } catch (e: Exception) {
            friendlyAuthError(e)
        }
    }

    private fun friendlyAuthError(e: Exception): String {
        val code = (e as? FirebaseAuthException)?.errorCode ?: ""
        return when (code) {
            "ERROR_INVALID_EMAIL" ->
                "That email address does not look right."
            "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL" ->
                "Wrong email or password."
            "ERROR_USER_NOT_FOUND" ->
                "No account with this email. Create one below."
            "ERROR_EMAIL_ALREADY_IN_USE" ->
                "This email already has an account. Sign in instead."
            "ERROR_WEAK_PASSWORD" ->
                "Password is too weak. Use at least 6 characters."
            "ERROR_NETWORK_REQUEST_FAILED" ->
                "No internet connection. Check Wi-Fi and try again."
            "ERROR_TOO_MANY_REQUESTS" ->
                "Too many tries. Wait a little and try again."
            else -> e.message?.takeIf { it.isNotBlank() }
                ?: "Sign-in failed. Try again."
        }
    }

    // ---- auto sync ---------------------------------------------------

    /**
     * After login (and on app open when already signed in):
     * download + merge the cloud backup automatically, then
     * upload the merged result if it differs. No backup yet =
     * upload local as the first backup. Progress is published
     * for the "Restoring your library…" screen; any failure
     * still lets the user into the app with local data.
     */
    private fun runInitialSync(user: CloudUser) {
        if (!hasNetwork()) {
            // Offline entry: never sit on the restore screen
            // (Firestore writes queue forever offline, which
            // is how it stuck at 96%). Local library and
            // downloads work now; the network callback (or
            // the 60s retry) finishes sync when net returns.
            _status.value = _status.value.copy(
                initialSyncRunning = false,
                progress = -1,
                progressText = "",
                message = "Offline — your local library and " +
                    "downloads are ready. Cloud sync will " +
                    "finish when the connection returns."
            )
            scheduleRetry(user)
            return
        }
        syncJob?.cancel()
        syncJob = scope.launch {
            setSyncing(true, 0, "Checking cloud backup…")
            try {
                val meta = fetchMeta(user.uid)
                if (meta == null) {
                    setSyncing(true, 10, "Saving your library to cloud…")
                    upload(user, force = true)
                    _status.value = _status.value.copy(
                        message = "Library backed up to your account."
                    )
                } else {
                    val lastSynced = repository.db.getSetting(
                        KEY_LAST_SYNCED_AT + user.uid, "0"
                    ).toLongOrNull() ?: 0
                    val cloudNewer = meta.updatedAt > lastSynced
                    if (cloudNewer) {
                        val data = download(user, meta) { pct ->
                            setSyncing(
                                true, pct,
                                "Restoring your library… $pct%"
                            )
                        }
                        setSyncing(true, 95, "Merging your library…")
                        repository.db.importBackup(
                            data, RestoreMode.MERGE,
                            settingsCloudWins = true
                        )
                        repository.reloadSettingsAndData()
                    }
                    // Union upload: local-only items (or a merge
                    // result) go back up so nothing is ever lost.
                    val local = repository.db.exportBackup(
                        System.currentTimeMillis()
                    )
                    if (BackupLogic.contentHash(local) != meta.checksum) {
                        setSyncing(
                            true, 96, "Saving merged library…"
                        )
                        upload(user, force = false, prebuilt = local)
                    } else {
                        rememberSynced(user, meta)
                    }
                    _status.value = _status.value.copy(
                        message = "Library restored from your account."
                    )
                }
                initialSyncDoneForUid = user.uid
            } catch (e: Exception) {
                // Never lock the user out after a good login.
                _status.value = _status.value.copy(
                    error = "Cloud restore could not finish " +
                        "(${e.message ?: "network error"}). " +
                        "Your local library is safe; " +
                        "it will retry automatically."
                )
                scheduleRetry(user)
            } finally {
                setSyncing(false, -1, "")
            }
        }
    }

    private fun scheduleRetry(user: CloudUser) {
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(60_000)
            if (_status.value.user?.uid == user.uid &&
                initialSyncDoneForUid != user.uid
            ) {
                runInitialSync(user)
            }
        }
    }

    /** Debounced auto-backup, e.g. after a scan completes. */
    fun scheduleAutoBackup() {
        val user = _status.value.user?.takeIf { it.canEnter }
            ?: return
        if (!isConfigured()) return
        if (!hasNetwork()) {
            // Queue it; the network callback runs it when
            // connectivity returns instead of a Firestore
            // write hanging offline.
            autoBackupPending = true
            return
        }
        autoBackupJob?.cancel()
        autoBackupJob = scope.launch {
            delay(5_000)
            if (_status.value.user?.uid != user.uid) return@launch
            if (syncJob?.isActive == true) return@launch
            runCatching { upload(user, force = false) }
                .onFailure {
                    _status.value = _status.value.copy(
                        error = "Auto backup failed: " +
                            (it.message ?: "network error")
                    )
                }
        }
    }

    // ---- manual backup / restore (Settings) -------------------------

    fun backUpNow() {
        if (!isConfigured()) return
        if (!hasNetwork()) {
            autoBackupPending = true
            _status.value = _status.value.copy(
                error = "No internet connection. Backup will " +
                    "run when the connection returns."
            )
            return
        }
        val user = _status.value.user?.takeIf { it.canEnter }
            ?: return
        if (syncJob?.isActive == true) return
        syncJob = scope.launch {
            setSyncing(true, 0, "Backing up…")
            try {
                val uploaded = upload(user, force = false) { pct ->
                    setSyncing(true, pct, "Backing up… $pct%")
                }
                _status.value = _status.value.copy(
                    message = if (uploaded) {
                        "Backup saved to your account."
                    } else {
                        "Already up to date — nothing changed."
                    },
                    error = ""
                )
            } catch (e: Exception) {
                _status.value = _status.value.copy(
                    error = "Backup failed: " +
                        (e.message ?: "network error")
                )
            } finally {
                setSyncing(false, -1, "")
            }
        }
    }

    fun restoreNow(mode: RestoreMode) {
        if (!isConfigured()) return
        if (!hasNetwork()) {
            _status.value = _status.value.copy(
                error = "No internet connection. Your local " +
                    "library and downloads still work; " +
                    "restore needs the connection back."
            )
            return
        }
        val user = _status.value.user?.takeIf { it.canEnter }
            ?: return
        if (syncJob?.isActive == true) return
        syncJob = scope.launch {
            setSyncing(true, 0, "Checking cloud backup…")
            try {
                val meta = fetchMeta(user.uid)
                    ?: throw IllegalStateException(
                        "No cloud backup found for this account yet."
                    )
                val data = download(user, meta) { pct ->
                    setSyncing(true, pct, "Restoring… $pct%")
                }
                repository.db.importBackup(
                    data, mode, settingsCloudWins = true
                )
                repository.reloadSettingsAndData()
                rememberSynced(user, meta)
                _status.value = _status.value.copy(
                    message = "Restored ${data.media.size} titles " +
                        "and ${data.servers.size} servers.",
                    error = ""
                )
            } catch (e: Exception) {
                _status.value = _status.value.copy(
                    error = "Restore failed, nothing was changed: " +
                        (e.message ?: "network error")
                )
            } finally {
                setSyncing(false, -1, "")
            }
        }
    }

    // ---- Firestore transfer ------------------------------------------

    private data class Meta(
        val version: Int,
        val updatedAt: Long,
        val generation: String,
        val chunkCount: Int,
        val checksum: String,
        val titles: Int,
        val servers: Int
    )

    private fun metaDoc(uid: String) = firestore()
        .collection("users").document(uid)
        .collection("backupMeta").document("current")

    private fun chunksCol(uid: String) = firestore()
        .collection("users").document(uid)
        .collection("backupChunks")

    private suspend fun fetchMeta(uid: String): Meta? {
        val snap = metaDoc(uid).get().awaitTask()
        if (!snap.exists()) return null
        val meta = Meta(
            version = snap.getLong("version")?.toInt() ?: 0,
            updatedAt = snap.getLong("updatedAt") ?: 0,
            generation = snap.getString("generation") ?: "",
            chunkCount = snap.getLong("chunkCount")?.toInt() ?: 0,
            checksum = snap.getString("checksum") ?: "",
            titles = snap.getLong("titles")?.toInt() ?: 0,
            servers = snap.getLong("servers")?.toInt() ?: 0
        )
        _status.value = _status.value.copy(
            lastBackupAt = meta.updatedAt,
            lastBackupTitles = meta.titles,
            lastBackupServers = meta.servers
        )
        return meta
    }

    /**
     * Upload local backup. Chunks go to a new generation first
     * and the meta doc flips last, so an interrupted upload
     * never corrupts the previous backup. Returns false when
     * the cloud copy is already identical (hash check).
     */
    private suspend fun upload(
        user: CloudUser,
        force: Boolean,
        prebuilt: BackupData? = null,
        onProgress: (Int) -> Unit = {}
    ): Boolean {
        val now = System.currentTimeMillis()
        val data = prebuilt ?: repository.db.exportBackup(now)
        val hash = BackupLogic.contentHash(data)
        if (!force) {
            val existing = fetchMeta(user.uid)
            if (existing != null && existing.checksum == hash) {
                rememberSynced(user, existing)
                return false
            }
        }
        val packed = BackupLogic.pack(data.copy(createdAt = now))
        val chunks = BackupLogic.chunk(packed)
        val generation = now.toString()
        val col = chunksCol(user.uid)
        var done = 0
        for (batchStart in chunks.indices step 400) {
            val batch = firestore().batch()
            val end = minOf(batchStart + 400, chunks.size)
            for (i in batchStart until end) {
                batch.set(
                    col.document("${generation}_$i"),
                    mapOf(
                        "generation" to generation,
                        "index" to i,
                        "data" to chunks[i]
                    )
                )
            }
            batch.commit().awaitTask()
            done = end
            onProgress(
                if (chunks.isEmpty()) 100
                else done * 100 / chunks.size
            )
        }
        val meta = Meta(
            version = BackupData.CURRENT_VERSION,
            updatedAt = now,
            generation = generation,
            chunkCount = chunks.size,
            checksum = hash,
            titles = data.media.size,
            servers = data.servers.size
        )
        metaDoc(user.uid).set(
            mapOf(
                "version" to meta.version,
                "updatedAt" to meta.updatedAt,
                "generation" to meta.generation,
                "chunkCount" to meta.chunkCount,
                "checksum" to meta.checksum,
                "titles" to meta.titles,
                "servers" to meta.servers
            ),
            SetOptions.merge()
        ).awaitTask()
        rememberSynced(user, meta)
        // Best-effort cleanup of older generations.
        runCatching {
            val old = col.get().awaitTask().documents
                .filter {
                    it.getString("generation") != generation
                }
            for (batchStart in old.indices step 400) {
                val batch = firestore().batch()
                old.subList(
                    batchStart,
                    minOf(batchStart + 400, old.size)
                ).forEach { batch.delete(it.reference) }
                batch.commit().awaitTask()
            }
        }
        return true
    }

    /**
     * Download + verify. Checksum and version are checked
     * before anything touches local data, so a corrupt or
     * newer backup can never wipe the library.
     */
    private suspend fun download(
        user: CloudUser,
        meta: Meta,
        onProgress: (Int) -> Unit
    ): BackupData {
        if (meta.version > BackupData.CURRENT_VERSION) {
            throw IllegalStateException(
                "Cloud backup was made by a newer app version."
            )
        }
        val snap = chunksCol(user.uid)
            .whereEqualTo("generation", meta.generation)
            .get().awaitTask()
        val byIndex = snap.documents.associate {
            (it.getLong("index")?.toInt() ?: -1) to
                (it.getString("data") ?: "")
        }
        if (byIndex.size != meta.chunkCount) {
            throw IllegalStateException(
                "Cloud backup is incomplete " +
                    "(${byIndex.size}/${meta.chunkCount} parts)."
            )
        }
        val chunks = (0 until meta.chunkCount).map { i ->
            onProgress((i + 1) * 90 / maxOf(1, meta.chunkCount))
            byIndex[i] ?: throw IllegalStateException(
                "Cloud backup part $i is missing."
            )
        }
        val packed = BackupLogic.unchunk(chunks)
        val data = BackupLogic.unpack(packed)
        if (BackupLogic.contentHash(data) != meta.checksum) {
            throw IllegalStateException(
                "Cloud backup checksum does not match; " +
                    "nothing was restored."
            )
        }
        onProgress(92)
        return data
    }

    private fun rememberSynced(user: CloudUser, meta: Meta) {
        repository.db.putSetting(
            KEY_LAST_SYNCED_AT + user.uid, meta.updatedAt.toString()
        )
        _status.value = _status.value.copy(
            lastBackupAt = meta.updatedAt,
            lastBackupTitles = meta.titles,
            lastBackupServers = meta.servers
        )
    }

    private fun setSyncing(
        running: Boolean,
        progress: Int,
        text: String
    ) {
        _status.value = _status.value.copy(
            initialSyncRunning = running,
            progress = progress,
            progressText = text
        )
    }

    companion object {
        private const val KEY_LAST_SYNCED_AT = "cloud_last_synced_at_"
    }
}

/** Awaits a Play Services Task without coroutines-play-services. */
suspend fun <T> Task<T>.awaitTask(): T =
    suspendCancellableCoroutine { continuation ->
        addOnCompleteListener { task ->
            if (task.isSuccessful) {
                continuation.resume(task.result)
            } else {
                continuation.resumeWithException(
                    task.exception
                        ?: IllegalStateException("Task failed")
                )
            }
        }
    }
