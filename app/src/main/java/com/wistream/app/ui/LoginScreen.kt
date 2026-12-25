package com.wistream.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wistream.app.cloud.CloudManager
import com.wistream.app.cloud.GoogleSignIn
import com.wistream.app.cloud.GoogleTokenResult
import com.wistream.app.data.RestoreMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Login gate (user direction): app opens here, sign in with
 * Google or email+password, then everything auto-restores
 * before Home. When cloud is not set up yet (no
 * google-services.json in the build) the same screen explains
 * that and offers Continue offline so the app is never bricked
 * during setup; once configured there is no bypass.
 */
@Composable
fun LoginScreen(
    cloud: CloudManager,
    onContinueOffline: () -> Unit
) {
    val status by cloud.status.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var createMode by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }

    fun runAuth(block: suspend () -> String?) {
        if (busy) return
        busy = true
        error = ""
        info = ""
        scope.launch {
            val problem = block()
            busy = false
            if (problem != null) error = problem
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .emeraldAura()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(64.dp))
        LogoMark(84)
        Spacer(Modifier.height(16.dp))
        WiStreamName(28.sp)
        Text(
            "Sign in to restore your servers and library",
            color = TextMuted,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp, bottom = 28.dp)
        )

        if (!status.configured) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .glassCard(RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Text(
                    "Cloud not set up yet",
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Login and cloud backup turn on after the " +
                        "one-time cloud setup. " +
                        "Until then the app works offline as before.",
                    color = TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            Spacer(Modifier.height(16.dp))
            PrimaryButton(
                "Continue offline",
                Modifier.fillMaxWidth()
            ) { onContinueOffline() }
            Spacer(Modifier.height(40.dp))
        } else {

        SecondaryButton(
            text = "Continue with Google",
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
            onClick = {
                runAuth {
                    when (val result =
                        GoogleSignIn.requestIdToken(context)) {
                        is GoogleTokenResult.Success ->
                            cloud.signInGoogle(result.idToken)
                        GoogleTokenResult.Cancelled -> null
                        GoogleTokenResult.NoAccount ->
                            "No Google account found on this phone. " +
                                "Use email and password below."
                        GoogleTokenResult.NotReady ->
                            "Google sign-in is not ready yet. " +
                                "Check the cloud setup " +
                                "(Google provider + SHA-1), " +
                                "or use email below."
                        GoogleTokenResult.Failure ->
                            "Google sign-in failed. Try again " +
                                "or use email below."
                    }
                }
            }
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(vertical = 18.dp)
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .height(1.dp)
                    .background(OutlineSoft)
            )
            Text(
                "  or  ",
                color = TextMuted,
                fontSize = 12.sp
            )
            Box(
                Modifier
                    .weight(1f)
                    .height(1.dp)
                    .background(OutlineSoft)
            )
        }

        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Email") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = if (showPassword) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password
            ),
            trailingIcon = {
                TextButton(
                    onClick = { showPassword = !showPassword }
                ) {
                    Text(
                        if (showPassword) "Hide" else "Show",
                        color = Accent,
                        fontSize = 12.sp
                    )
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        if (error.isNotEmpty()) {
            Text(
                error,
                color = RedError,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
            )
        }
        if (info.isNotEmpty()) {
            Text(
                info,
                color = GreenOk,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
            )
        }

        Spacer(Modifier.height(16.dp))
        if (busy) {
            CircularProgressIndicator(color = Accent)
            Spacer(Modifier.height(8.dp))
        }
        PrimaryButton(
            if (createMode) "Create account" else "Sign in",
            Modifier.fillMaxWidth()
        ) {
            when {
                email.isBlank() -> error = "Enter your email."
                password.length < 6 ->
                    error = "Password must be at least 6 characters."
                createMode -> runAuth {
                    cloud.createAccount(email, password)
                }
                else -> runAuth {
                    cloud.signInEmail(email, password)
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            TextButton(
                onClick = { createMode = !createMode },
                enabled = !busy
            ) {
                Text(
                    if (createMode) {
                        "Already have an account? Sign in"
                    } else {
                        "New here? Create account"
                    },
                    color = Accent,
                    fontSize = 12.5.sp
                )
            }
            if (!createMode) {
                TextButton(
                    onClick = {
                        if (email.isBlank()) {
                            error = "Enter your email first, " +
                                "then tap Forgot password."
                        } else {
                            runAuth {
                                val problem =
                                    cloud.resetPassword(email)
                                if (problem == null) {
                                    info = "Password reset email " +
                                        "sent. Check your inbox."
                                }
                                problem
                            }
                        }
                    },
                    enabled = !busy
                ) {
                    Text(
                        "Forgot password",
                        color = Accent,
                        fontSize = 12.5.sp
                    )
                }
            }
        }
        Spacer(Modifier.height(40.dp))
        }
    }
}


/**
 * Email verification gate: a new (or still unverified)
 * email account cannot enter until the link in the
 * verification email is opened. Google accounts skip this.
 */
@Composable
fun VerifyEmailScreen(
    cloud: CloudManager,
    onContinueOffline: () -> Unit = {}
) {
    val status by cloud.status.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }
    val email = status.user?.email ?: ""

    fun run(block: suspend () -> String?, successInfo: String) {
        if (busy) return
        busy = true
        error = ""
        info = ""
        scope.launch {
            val problem = block()
            busy = false
            if (problem != null) error = problem
            else info = successInfo
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .emeraldAura()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(64.dp))
        LogoMark(84)
        Spacer(Modifier.height(16.dp))
        WiStreamName(28.sp)
        Text(
            "Verify your email",
            color = TextPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 18.dp)
        )
        Text(
            "We sent a verification link to" +
                if (email.isNotBlank()) " $email." else " your email." +
                " Open the link in that email, then come back " +
                "and tap I verified. Check Spam if you do not " +
                "see it.",
            color = TextMuted,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp, bottom = 24.dp)
        )
        if (error.isNotEmpty()) {
            Text(
                error,
                color = RedError,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            )
        }
        if (info.isNotEmpty()) {
            Text(
                info,
                color = GreenOk,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            )
        }
        if (busy) {
            CircularProgressIndicator(color = Accent)
            Spacer(Modifier.height(12.dp))
        }
        PrimaryButton("I verified", Modifier.fillMaxWidth()) {
            run({ cloud.refreshVerification() }, "Verified.")
        }
        Spacer(Modifier.height(12.dp))
        SecondaryButton(
            text = "Resend email",
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
            onClick = {
                run(
                    { cloud.resendVerification() },
                    "Verification email sent again. " +
                        "Check your inbox and Spam."
                )
            }
        )
        Spacer(Modifier.height(12.dp))
        // v0.7.108 UI addition: local entry while unverified
        // (e.g. offline). Cloud backup/restore stay blocked
        // until the email is verified and net is back.
        SecondaryButton(
            text = "Continue with local library",
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
            onClick = onContinueOffline
        )
        Text(
            "Downloaded videos and your local library work " +
                "now. Cloud backup starts after verification.",
            color = TextMuted,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp)
        )
        TextButton(
            onClick = { cloud.signOut() },
            enabled = !busy
        ) {
            Text("Sign out", color = Accent, fontSize = 13.sp)
        }
        Spacer(Modifier.height(40.dp))
    }
}

/** Shown while login-time auto restore/backup runs. */
@Composable
fun RestoringScreen(
    cloud: CloudManager,
    onContinueOffline: () -> Unit = {}
) {
    val status by cloud.status.collectAsState()
    // v0.7.108 UI addition: Continue offline appears after
    // a short delay so this screen is never a trap; the
    // gate also auto-enters on no-network / ~10s timeout.
    var showContinue by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(3_000L)
        showContinue = true
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .emeraldAura()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        LogoMark(72)
        Spacer(Modifier.height(20.dp))
        Text(
            status.progressText.ifBlank {
                "Restoring your library…"
            },
            color = TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))
        if (status.progress in 0..100) {
            LinearProgressIndicator(
                progress = { status.progress / 100f },
                color = Accent,
                trackColor = SurfaceRaised,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "${status.progress}%",
                color = TextMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
        } else {
            CircularProgressIndicator(color = Accent)
        }
        Text(
            "Servers, library, history and watch later " +
                "come back automatically.",
            color = TextMuted,
            fontSize = 12.5.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 14.dp)
        )
        if (showContinue) {
            Spacer(Modifier.height(20.dp))
            SecondaryButton(
                text = "Continue offline",
                modifier = Modifier.fillMaxWidth(),
                onClick = onContinueOffline
            )
            Text(
                "Downloaded videos and your local library " +
                    "work without internet. Sync finishes " +
                    "in the background.",
                color = TextMuted,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

/**
 * Settings account + cloud backup section: who is signed in,
 * last backup, manual Back up now / Restore, sign out.
 * Auto restore/backup already happen without these buttons.
 */
@Composable
fun AccountSection(cloud: CloudManager) {
    val status by cloud.status.collectAsState()
    var confirmRestore by remember { mutableStateOf(false) }
    var confirmReplace by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deletePassword by remember { mutableStateOf("") }
    var deleteError by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    val deleteScope = rememberCoroutineScope()
    val privacyContext = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .glassCard(RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
        Text(
            "Account & cloud backup",
            color = TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
        val user = status.user
        if (!status.configured) {
            Text(
                "Cloud is not available in this build.",
                color = TextMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
        } else if (user == null) {
            Text(
                "Not signed in.",
                color = TextMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
        } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 10.dp)
        ) {
            // Gmail profile photo when available (Google
            // sign-in); email accounts fall back to initial.
            val photo by produceState<android.graphics.Bitmap?>(
                null, user.photoUrl
            ) {
                val url = user.photoUrl
                value = if (url.isNullOrBlank()) null else
                    withContext(Dispatchers.IO) {
                        runCatching {
                            java.net.URL(url).openStream().use {
                                android.graphics.BitmapFactory
                                    .decodeStream(it)
                            }
                        }.getOrNull()
                    }
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(PrimaryContainer),
                contentAlignment = Alignment.Center
            ) {
                val bmp = photo
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Profile photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        (user.name.ifBlank { user.email })
                            .take(1).uppercase(),
                        color = AccentSoft,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 10.dp)
            ) {
                Text(
                    user.name.ifBlank {
                        user.email.substringBefore("@")
                    },
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Text(
                    user.email,
                    color = TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }
        }
        Text(
            when {
                status.initialSyncRunning ->
                    status.progressText.ifBlank { "Syncing…" }
                status.lastBackupAt > 0 ->
                    "Last backup " +
                        SimpleDateFormat(
                            "d MMM, h:mm a", Locale.US
                        ).format(Date(status.lastBackupAt)) +
                        " · ${status.lastBackupTitles} titles · " +
                        "${status.lastBackupServers} servers"
                else -> "No cloud backup yet."
            },
            color = TextMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 10.dp)
        )
        if (status.initialSyncRunning && status.progress in 0..100) {
            LinearProgressIndicator(
                progress = { status.progress / 100f },
                color = Accent,
                trackColor = SurfaceRaised,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            )
        }
        if (status.message.isNotEmpty()) {
            Text(
                status.message,
                color = GreenOk,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        if (status.error.isNotEmpty()) {
            Text(
                status.error,
                color = RedError,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 12.dp)
        ) {
            Chip("Back up now", false) { cloud.backUpNow() }
            Chip("Restore", false) { confirmRestore = true }
            Chip("Sign out", false) { cloud.signOut() }
        }
        Text(
            "Server passwords are never backed up.",
            color = TextMuted,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 10.dp)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(top = 12.dp)
        ) {
            Text(
                "Privacy policy",
                color = Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.pressScale {
                    runCatching {
                        privacyContext.startActivity(
                            android.content.Intent(
                                android.content.Intent
                                    .ACTION_VIEW,
                                android.net.Uri.parse(
                                    "https://mhimran7.github.io" +
                                        "/wistream-privacy/"
                                )
                            )
                        )
                    }
                }
            )
            Text(
                "Delete account",
                color = RedError,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.pressScale {
                    deleteError = ""
                    confirmDelete = true
                }
            )
        }
        }
    }

    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text("Restore from cloud?") },
            text = {
                Text(
                    "Merge adds cloud servers and titles to " +
                        "what is already here and never deletes " +
                        "anything. Replace clears the current " +
                        "library first."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = false
                    cloud.restoreNow(RestoreMode.MERGE)
                }) { Text("Merge", color = Accent) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        confirmRestore = false
                        confirmReplace = true
                    }) { Text("Replace…", color = RedError) }
                    TextButton(
                        onClick = { confirmRestore = false }
                    ) { Text("Cancel") }
                }
            }
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = {
                if (!deleting) confirmDelete = false
            },
            title = { Text("Delete account?") },
            text = {
                Column {
                    Text(
                        "Your account and cloud backup will " +
                            "be deleted permanently. Servers, " +
                            "library and downloads on this " +
                            "phone stay — clear them in " +
                            "Servers or uninstall the app."
                    )
                    if (status.user?.isGoogle == false) {
                        OutlinedTextField(
                            value = deletePassword,
                            onValueChange = {
                                deletePassword = it
                            },
                            label = { Text("Password") },
                            singleLine = true,
                            visualTransformation =
                                PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType =
                                    KeyboardType.Password
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp)
                        )
                    }
                    if (deleteError.isNotEmpty()) {
                        Text(
                            deleteError,
                            color = RedError,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !deleting,
                    onClick = {
                        deleting = true
                        deleteScope.launch {
                            val error = cloud.deleteAccount(
                                deletePassword.ifEmpty { null }
                            )
                            deleting = false
                            if (error == null) {
                                confirmDelete = false
                                deletePassword = ""
                            } else {
                                deleteError = error
                            }
                        }
                    }
                ) {
                    Text(
                        if (deleting) "Deleting…"
                        else "Delete permanently",
                        color = RedError
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !deleting,
                    onClick = { confirmDelete = false }
                ) { Text("Cancel") }
            }
        )
    }
    if (confirmReplace) {
        AlertDialog(
            onDismissRequest = { confirmReplace = false },
            title = { Text("Replace everything?") },
            text = {
                Text(
                    "Current servers, library, history and " +
                        "download list will be cleared and " +
                        "replaced by the cloud backup. " +
                        "Downloaded files on the phone stay, " +
                        "but their list entries go."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmReplace = false
                    cloud.restoreNow(RestoreMode.REPLACE)
                }) { Text("Replace", color = RedError) }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmReplace = false }
                ) { Text("Cancel") }
            }
        )
    }
}
