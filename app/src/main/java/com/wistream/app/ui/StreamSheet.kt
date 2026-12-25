package com.wistream.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wistream.app.data.NetworkStream
import com.wistream.app.data.ParsedStream
import com.wistream.app.data.Repository
import com.wistream.app.data.StreamKind
import com.wistream.app.data.StreamResume
import com.wistream.app.data.StreamUrls
import com.wistream.app.data.formatDuration

/**
 * Network Stream sheet (the + button beside Home search): paste a
 * direct file / HLS / DASH / FTP / RTSP URL, play it, optionally
 * save it into Home's Continue Watching section, or download it when
 * it is a direct file. Saved and recent streams are listed for
 * one-tap replay; credentials in a URL are never shown.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkStreamSheet(
    repository: Repository,
    onDismiss: () -> Unit,
    onPlayStream: (NetworkStream) -> Unit,
    onPlayNewStream: (ParsedStream, String, Boolean) -> Unit,
    onDownloadStream: (NetworkStream) -> Unit,
    onDownloadNewStream: (ParsedStream, String) -> Unit
) {
    val saved by repository.savedStreams.collectAsState()
    val recent by repository.recentStreams.collectAsState()
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var saveToList by remember { mutableStateOf(false) }
    var menuStream by remember { mutableStateOf<NetworkStream?>(null) }

    val parsed = remember(url) {
        if (url.isBlank()) null else StreamUrls.parseOrNull(url)
    }
    val error = remember(url) {
        if (url.isBlank()) null else StreamUrls.errorOf(url)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // Raised glass tone, one step above resting cards.
        containerColor = androidx.compose.ui.graphics.Color(
            0xFF243237
        ),
        contentColor = TextPrimary,
        shape = RoundedCornerShape(
            topStart = 28.dp, topEnd = 28.dp
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 760.dp)
                .imePadding()
                .padding(horizontal = 18.dp)
        ) {
            Text(
                "Network Stream",
                color = TextPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                "Paste a direct video link, HLS (.m3u8), DASH " +
                    "(.mpd), FTP file or RTSP camera stream.",
                color = TextMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    placeholder = {
                        Text(
                            "https://example.com/movie.mp4",
                            color = TextMuted
                        )
                    },
                    singleLine = true,
                    isError = error != null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp)
                )
                if (error != null) {
                    Text(
                        error,
                        color = RedError,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                if (parsed != null) {
                    Text(
                        when (parsed.kind) {
                            StreamKind.FILE ->
                                "Direct file from ${parsed.host}. " +
                                    "Play or download."
                            StreamKind.HLS ->
                                "HLS stream from ${parsed.host}. " +
                                    "Live streams cannot be " +
                                    "downloaded."
                            StreamKind.DASH ->
                                "DASH stream from ${parsed.host}. " +
                                    "Live streams cannot be " +
                                    "downloaded."
                            StreamKind.RTSP ->
                                "RTSP stream from ${parsed.host}. " +
                                    "Live streams cannot be " +
                                    "downloaded."
                        } + if (parsed.hasCredentials) {
                            " Login details in this link are stored " +
                                "encrypted and never shown."
                        } else {
                            ""
                        },
                        color = TextMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = {
                        Text(
                            parsed?.let { "Name (optional): ${it.suggestedTitle}" }
                                ?: "Name (optional)",
                            color = TextMuted
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Save to list",
                            color = TextPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Keep it in Continue Watching on Home.",
                            color = TextMuted,
                            fontSize = 11.5.sp
                        )
                    }
                    Switch(
                        checked = saveToList,
                        onCheckedChange = { saveToList = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = Emerald
                        )
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PrimaryButton(
                        "▶ Play",
                        Modifier.weight(1f)
                    ) {
                        parsed?.let {
                            onPlayNewStream(it, name.trim(), saveToList)
                        }
                    }
                    SecondaryButton(
                        "Download",
                        Modifier.weight(1f),
                        enabled = parsed?.downloadable == true,
                        icon = AppIcon.DOWNLOAD
                    ) {
                        parsed?.let {
                            onDownloadNewStream(it, name.trim())
                        }
                    }
                }
                if (parsed != null && !parsed.downloadable) {
                    Text(
                        "Download is only for direct files; " +
                            "${parsed.kind.label} streams play live.",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }

                if (saved.isNotEmpty()) {
                    SectionTitle(
                        "Saved Streams",
                        Modifier.padding(top = 20.dp, bottom = 8.dp)
                    )
                    saved.forEach { stream ->
                        StreamRow(
                            stream = stream,
                            onPlay = { onPlayStream(stream) },
                            onMenu = { menuStream = stream }
                        )
                    }
                }
                if (recent.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 20.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionTitle(
                            "Recent Streams",
                            Modifier.weight(1f)
                        )
                        Chip("Clear", false) {
                            repository.clearRecentStreams()
                        }
                    }
                    recent.forEach { stream ->
                        StreamRow(
                            stream = stream,
                            onPlay = { onPlayStream(stream) },
                            onMenu = { menuStream = stream }
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    menuStream?.let { stream ->
        StreamMenuDialog(
            repository = repository,
            stream = stream,
            onDismiss = { menuStream = null },
            onDownload = {
                menuStream = null
                onDownloadStream(stream)
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StreamRow(
    stream: NetworkStream,
    onPlay: () -> Unit,
    onMenu: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .glassCard(RoundedCornerShape(14.dp))
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onPlay,
                onLongClick = onMenu
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stream.title,
                color = TextPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${stream.kind.label} · ${stream.displayUrl}",
                color = TextMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp)
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "▶",
            color = Accent,
            fontSize = 15.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier
                .clip(RoundedCornerShape(99.dp))
                .pressScale(onPlay)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        )
        Text(
            "⋯",
            color = TextMuted,
            fontSize = 17.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier
                .clip(RoundedCornerShape(99.dp))
                .pressScale(onMenu)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

/** Rename / Download / Delete for one saved or recent stream. */
@Composable
fun StreamMenuDialog(
    repository: Repository,
    stream: NetworkStream,
    onDismiss: () -> Unit,
    onDownload: () -> Unit
) {
    var renaming by remember { mutableStateOf(false) }
    var newName by remember(stream.id) { mutableStateOf(stream.title) }

    if (renaming) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Rename stream") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    repository.renameStream(stream.id, newName)
                    onDismiss()
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stream.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column {
                Text(
                    "${stream.kind.label} · ${stream.displayUrl}",
                    color = TextMuted,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(10.dp))
                StreamMenuRow("Rename") { renaming = true }
                if (stream.downloadable) {
                    StreamMenuRow("Download") { onDownload() }
                } else {
                    Text(
                        "Live ${stream.kind.label} streams cannot " +
                            "be downloaded.",
                        color = TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(
                            horizontal = 12.dp, vertical = 10.dp
                        )
                    )
                }
                StreamMenuRow(
                    if (stream.saved) "Delete" else "Remove from recent",
                    danger = true
                ) {
                    repository.deleteStream(stream.id)
                    onDismiss()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun StreamMenuRow(
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    Text(
        label,
        color = if (danger) RedError else TextPrimary,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .pressScale(onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp)
    )
}

/**
 * One stream card inside Continue Watching: kind badge
 * (File/HLS/DASH/FTP/RTSP), host, progress when resumable.
 * Tap plays, long-press opens rename/download/delete.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StreamCard(
    stream: NetworkStream,
    onPlay: () -> Unit,
    onLongPress: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(148.dp)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onPlay,
                onLongClick = onLongPress
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(84.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(posterBrush(stream.title))
        ) {
            Text(
                stream.title.trim().firstOrNull()?.uppercase() ?: "?",
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.align(Alignment.Center)
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bottomScrim())
            )
            Box(modifier = Modifier.padding(9.dp)) {
                QualityBadge(stream.kind.label)
            }
            Text(
                stream.title,
                color = Color.White,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(9.dp)
            )
        }
        if (StreamResume.isResumable(stream.positionMs, stream.durationMs)) {
            LinearProgressIndicator(
                progress = {
                    (stream.positionMs.toFloat() /
                        stream.durationMs.toFloat()).coerceIn(0f, 1f)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 7.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(99.dp)),
                color = Accent,
                trackColor = OutlineSoft
            )
            Text(
                "${formatDuration(stream.durationMs - stream.positionMs)} left · ${stream.host}",
                color = TextMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 2.dp)
            )
        } else {
            Text(
                stream.host,
                color = TextMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 2.dp)
            )
        }
    }
}
