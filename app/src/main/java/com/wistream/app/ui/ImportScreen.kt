package com.wistream.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wistream.app.data.ImportCheck
import com.wistream.app.data.ImportCheckState
import com.wistream.app.data.Repository
import com.wistream.app.data.ServerListParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Import a server list the user collected. The paste can be messy:
 * a copied checker page, a message, a plain list. The app extracts
 * addresses, checks which ones work from this connection, and adds
 * only the working ones. No list is built into the app.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImportScreen(
    repository: Repository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var checks by remember { mutableStateOf<List<ImportCheck>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var addedSummary by remember { mutableStateOf<String?>(null) }

    fun extract() {
        val result = ServerListParser.extract(text)
        checks = result.servers.map { ImportCheck(it) }
        addedSummary = null
        message = when {
            result.servers.isEmpty() ->
                "No server address found in that text. Paste addresses " +
                    "like ftp://host, http://host or a plain IP/domain."
            result.truncated ->
                "Found ${result.totalFound} addresses; only the first " +
                    "${ServerListParser.MAX_SERVERS} are shown. " +
                    "Tap Check Servers."
            else ->
                "Found ${result.servers.size} server address(es). " +
                    "Tap Check Servers."
        }
    }

    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val content = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val bytes = input.readBytes()
                        if (bytes.size > 1_000_000) {
                            throw IllegalStateException("File is too large.")
                        }
                        String(bytes, Charsets.UTF_8)
                    }
                }.getOrNull()
            }
            if (content == null) {
                message = "That file could not be read as text."
            } else {
                text = content
                extract()
            }
        }
    }

    val working = checks.count { it.state == ImportCheckState.WORKING }
    val notWorking = checks.count { it.state == ImportCheckState.NOT_WORKING }
    val checkedCount = working + notWorking

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "‹",
                color = TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(SurfaceRaised)
                    .border(1.dp, GlassEdge, RoundedCornerShape(99.dp))
                    .pressScale(onBack)
                    .padding(horizontal = 13.dp, vertical = 5.dp)
            )
            Spacer(Modifier.width(12.dp))
            Text(
                "Import Server List",
                color = TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            "Paste anything that contains server addresses: a copied " +
                "list, a message, a checker page. The app finds the " +
                "addresses, checks which ones work on this Wi-Fi, and " +
                "adds only the working ones.",
            color = TextMuted,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(top = 12.dp)
        )

        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = {
                Text(
                    "Paste server addresses here...",
                    color = TextMuted
                )
            },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp)
                .heightIn(min = 110.dp, max = 170.dp)
        )

        Row(
            modifier = Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            PrimaryButton("Find Servers", Modifier.weight(1f)) { extract() }
            SecondaryButton(
                "Pick .txt File", Modifier.weight(1f)
            ) {
                fileLauncher.launch(
                    arrayOf("text/plain", "text/*", "*/*")
                )
            }
        }

        message?.let { text2 ->
            Text(
                text2,
                color = AmberWarn,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(top = 12.dp)
            )
        }

        if (checks.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CountPill("Working ($working)", GreenOk)
                CountPill("Not Working ($notWorking)", RedError)
                CountPill("Found (${checks.size})", TextMuted)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(
                    if (checking) {
                        "Checking $checkedCount of ${checks.size}..."
                    } else {
                        "Check Servers"
                    },
                    Modifier.weight(1f)
                ) {
                    if (!checking && !adding) {
                        checking = true
                        addedSummary = null
                        scope.launch {
                            val candidates = checks.map { it.candidate }
                            val result = repository.checkImported(candidates) {
                                checks = it
                            }
                            checks = result
                            checking = false
                            val ok = result.count {
                                it.state == ImportCheckState.WORKING
                            }
                            message = "Check complete: $ok of " +
                                "${result.size} servers reachable."
                        }
                    }
                }
                SecondaryButton(
                    text = if (adding) "Adding..."
                    else "Add Working & Scan",
                    modifier = Modifier.weight(1f),
                    enabled = working > 0 && !checking && !adding,
                    onClick = {
                        if (!adding && working > 0) {
                            adding = true
                            scope.launch {
                                val (added, skipped) =
                                    repository.addImportedWorking(checks)
                                adding = false
                                addedSummary = "Added $added server(s)" +
                                    (if (skipped > 0) {
                                        ", skipped $skipped already saved"
                                    } else {
                                        ""
                                    }) +
                                    ". Scanning started; movies will " +
                                    "appear in the library."
                            }
                        }
                    }
                )
            }
            addedSummary?.let { summary ->
                Text(
                    summary,
                    color = GreenOk,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }
            Spacer(Modifier.height(12.dp))
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(checks, key = { it.candidate.dedupeKey }) { check ->
                    ImportCheckRow(check)
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun ImportCheckRow(check: ImportCheck) {
    val (dotColor, statusText) = when (check.state) {
        ImportCheckState.PENDING -> TextMuted to "Not checked"
        ImportCheckState.CHECKING -> AmberWarn to "Checking..."
        ImportCheckState.WORKING -> GreenOk to "Working"
        ImportCheckState.NOT_WORKING -> RedError to "Not working"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 9.dp)
            .clip(RoundedCornerShape(16.dp))
            .glassCard(RoundedCornerShape(16.dp))
            .padding(horizontal = 13.dp, vertical = 11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(dotColor)
                    .padding(4.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                check.resolved?.name ?: check.candidate.name,
                color = TextPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(Accent.copy(alpha = 0.16f))
                    .border(
                        1.dp,
                        Accent.copy(alpha = 0.4f),
                        RoundedCornerShape(99.dp)
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    (check.resolved?.protocol ?: check.candidate.protocol).label,
                    color = AccentSoft,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                statusText,
                color = dotColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
        Text(
            check.resolved?.displayAddress ?: check.candidate.displayAddress,
            color = TextMuted,
            fontSize = 11.5.sp,
            modifier = Modifier.padding(top = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (check.message.isNotBlank() &&
            check.state != ImportCheckState.PENDING
        ) {
            Text(
                check.message,
                color = if (check.state == ImportCheckState.WORKING) {
                    TextMuted
                } else {
                    RedError
                },
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 3.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Read-only count pill; information, not a button. */
@Composable
private fun CountPill(label: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(color.copy(alpha = 0.13f))
            .border(1.dp, color.copy(alpha = 0.4f), RoundedCornerShape(99.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            label,
            color = color,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold
        )
    }
}
