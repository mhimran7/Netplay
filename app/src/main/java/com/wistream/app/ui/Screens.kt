package com.wistream.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.activity.compose.BackHandler
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wistream.app.data.DownloadItem
import com.wistream.app.data.ThemeColour
import com.wistream.app.data.DownloadLiveState
import com.wistream.app.data.DownloadStatus
import com.wistream.app.data.CollectionLogic
import com.wistream.app.data.CollectionSection
import com.wistream.app.data.LibraryFilter
import com.wistream.app.data.MediaCategory
import com.wistream.app.data.QualityMode
import com.wistream.app.data.SubtitleSize
import com.wistream.app.data.WatchedFilter
import com.wistream.app.data.LibraryFilters
import com.wistream.app.data.LibraryLogic
import com.wistream.app.data.LibrarySort
import com.wistream.app.data.MediaEntry
import com.wistream.app.data.MediaType
import com.wistream.app.data.AspectMode
import com.wistream.app.data.NetworkStream
import com.wistream.app.data.ParsedStream
import com.wistream.app.data.HistoryEntry
import com.wistream.app.data.HomeContinueStreams
import com.wistream.app.data.PageWindow
import com.wistream.app.data.Repository
import com.wistream.app.data.SearchEngine
import com.wistream.app.data.Server
import com.wistream.app.data.ServerListParser
import com.wistream.app.data.ServerPaths
import com.wistream.app.data.ServerProtocol
import com.wistream.app.data.ServerStatus
import com.wistream.app.data.Source
import com.wistream.app.data.SourceOrdering
import com.wistream.app.data.formatBytes
import com.wistream.app.data.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------------
// Shared bits
// ---------------------------------------------------------------------

/**
 * Thumbnail image for one title: folder poster image from the
 * server only (no video frame), loaded lazily while composed.
 * Until it arrives (or if it never can), the deterministic
 * gradient with the title initial shows instead. Never blocks
 * scrolling; honours the Thumbnails setting.
 */
@Composable
fun PosterImage(
    repository: Repository,
    entry: MediaEntry,
    modifier: Modifier = Modifier,
    showInitial: Boolean = true,
    // v0.7.18: Continue Watching landscape card only.
    // Poster starts at the top and shows as much downward
    // as the card height allows (top-aligned crop).
    topAlignedCrop: Boolean = false
) {
    // v0.7.107: do NOT collect the whole servers list in
    // every card — scan/status updates republish it and
    // recomposed every visible poster. Only the id set
    // matters here (retry once servers arrive); the load
    // reads the current list snapshot.
    val serverIds by remember(repository) {
        repository.servers
            .map { list -> list.map { it.id } }
            .distinctUntilChanged()
    }.collectAsState(
        initial = repository.servers.value.map { it.id }
    )
    val thumbnailsEnabled by repository.thumbnailsEnabled.collectAsState()
    // v0.7.13: seed from the memory cache synchronously.
    // Tab switches dispose this composition; starting from
    // null flashed the dark placeholder for ~1s on return
    // even though the poster was already decoded. A cached
    // poster now shows on the very first frame, no fade.
    // v0.7.110 skeleton: while a real poster is still
    // loading, a static skeleton in the exact card geometry
    // shows (no per-card shimmer animator — that cost scroll
    // smoothness in v0.7.107). No poster / load finished /
    // thumbnails off keeps the generated frame poster.
    var loadFinished by remember(
        entry.mediaKey, entry.poster?.path
    ) { mutableStateOf(false) }
    var bitmap by remember(entry.mediaKey, entry.poster?.path) {
        mutableStateOf<Bitmap?>(
            if (thumbnailsEnabled == false) null
            else repository.thumbnailLoader.peek(entry)
        )
    }
    // Keyed on servers too: a load attempted before the server
    // list arrived must retry once it does. Null results retry
    // a few times while on screen (transient scan/server busy),
    // instead of placeholder-forever for this composition.
    LaunchedEffect(
        entry.mediaKey, entry.poster?.path, thumbnailsEnabled,
        serverIds
    ) {
        if (thumbnailsEnabled == false || entry.poster == null) {
            // No folder poster: generated poster, no fetch.
            bitmap = null
            loadFinished = true
            return@LaunchedEffect
        }
        // Already decoded (memory-cache seed): never re-fetch
        // or re-decode on recompose/tab return.
        if (bitmap != null) return@LaunchedEffect
        var attempt = 0
        while (true) {
            val loaded =
                repository.thumbnailLoader.load(
                    entry, repository.servers.value
                )
            if (loaded != null) {
                bitmap = loaded
                break
            }
            val wait = com.wistream.app.data.ThumbnailLogic
                .uiRetryDelayMs(attempt)
            if (wait == null) {
                loadFinished = true
                break
            }
            attempt++
            delay(wait)
        }
    }
    // v0.7.107: no fade animation per card (an animator +
    // alpha layer per poster during scroll), and the brush /
    // ImageBitmap are remembered instead of reallocated on
    // every recomposition. A loaded poster shows at once.
    val brush = remember(entry.title) { posterBrush(entry.title) }
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
    Box(
        modifier = modifier.background(brush),
        contentAlignment = Alignment.Center
    ) {
        val image = bitmap
        if (image != null && topAlignedCrop) {
            Image(
                bitmap = imageBitmap!!,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                // v0.7.59: Continue Watching landscape crop
                // starts ~18% down the poster (average for
                // all posters, user direction) instead of
                // the very top, so faces sit in the card.
                // Bias -0.42 ~= 18% for a 2:3 poster in the
                // 148x84 card; card size unchanged.
                alignment = BiasAlignment(0f, -0.42f),
                modifier = Modifier.fillMaxSize()
            )
        } else if (image != null) {
            // v0.7.9: full poster, never cropped. A darkened
            // cropped copy fills any leftover space (landscape
            // continue cards, wide detail backdrop); the sharp
            // poster itself is Fit, so the whole artwork shows
            // in grid, featured, detail, search and collection.
            Image(
                bitmap = imageBitmap!!,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().alpha(0.65f)
            )
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.18f))
            )
            Image(
                bitmap = imageBitmap!!,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else if (!loadFinished && entry.poster != null &&
            thumbnailsEnabled != false
        ) {
            PosterSkeleton()
        } else {
            // v0.7.51: no folder poster -> beautiful generated
            // frame poster (theme gradient, decorative frame,
            // wrapped title, year/quality, play + Wi-Fi motif)
            // instead of a plain letter. Same in Featured,
            // grid, detail, search and Continue Watching.
            GeneratedPoster(entry)
        }
    }
}


/** Static poster skeleton, same geometry as the card. */
@Composable
fun PosterSkeleton() {
    Box(
        Modifier.fillMaxSize()
            .background(SurfaceRaised)
    ) {
        Box(
            Modifier.fillMaxWidth(0.72f)
                .fillMaxHeight(0.55f)
                .align(Alignment.Center)
                .clip(RoundedCornerShape(10.dp))
                .background(SurfaceBrightStep)
        )
        Column(
            Modifier.align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                Modifier.fillMaxWidth(0.85f).height(9.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(SurfaceBrightStep)
            )
            Box(
                Modifier.fillMaxWidth(0.55f).height(9.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(SurfaceBrightStep)
            )
        }
    }
}

/** Home loading skeleton: poster grid geometry, no fake data. */
@Composable
fun HomeLoadingSkeleton(columns: Int) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            "Loading your library...",
            color = TextMuted, fontSize = 13.sp,
            modifier = Modifier.padding(top = 8.dp, bottom = 12.dp)
        )
        repeat(3) {
            Row(
                horizontalArrangement =
                    Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(bottom = 14.dp)
            ) {
                repeat(columns) {
                    Column(Modifier.weight(1f)) {
                        Box(
                            Modifier.fillMaxWidth()
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(12.dp))
                        ) { PosterSkeleton() }
                        Spacer(Modifier.height(6.dp))
                        Box(
                            Modifier.fillMaxWidth(0.85f)
                                .height(11.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(SurfaceRaised)
                        )
                        Spacer(Modifier.height(5.dp))
                        Box(
                            Modifier.fillMaxWidth(0.55f)
                                .height(11.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(SurfaceRaised)
                        )
                    }
                }
            }
        }
    }
}

/** Generated frame poster for titles without a folder poster. */
@Composable
fun GeneratedPoster(entry: MediaEntry) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth
        val h = maxHeight
        val compact = h < 110.dp
        val tiny = w < 70.dp
        val accent = Accent
        // Theme glow over the deterministic gradient.
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.38f),
                        Color.Transparent
                    ),
                    radius = 900f
                )
            )
        )
        // Decorative double frame + corner ornaments.
        Canvas(Modifier.fillMaxSize()) {
            val inset = size.minDimension * 0.055f
            val gold = Color.White.copy(alpha = 0.55f)
            drawRoundRect(
                color = gold,
                topLeft = Offset(inset, inset),
                size = Size(
                    size.width - inset * 2,
                    size.height - inset * 2
                ),
                cornerRadius = androidx.compose.ui.geometry
                    .CornerRadius(inset * 0.7f),
                style = Stroke(width = size.minDimension * 0.008f + 1f)
            )
            val inset2 = inset * 1.55f
            drawRoundRect(
                color = accent.copy(alpha = 0.65f),
                topLeft = Offset(inset2, inset2),
                size = Size(
                    size.width - inset2 * 2,
                    size.height - inset2 * 2
                ),
                cornerRadius = androidx.compose.ui.geometry
                    .CornerRadius(inset2 * 0.6f),
                style = Stroke(width = size.minDimension * 0.005f + 0.7f)
            )
            // Corner ticks.
            val tick = size.minDimension * 0.09f
            val tw = size.minDimension * 0.014f + 1.2f
            listOf(
                Offset(inset, inset) to Offset(1f, 1f),
                Offset(size.width - inset, inset) to Offset(-1f, 1f),
                Offset(inset, size.height - inset) to Offset(1f, -1f),
                Offset(size.width - inset, size.height - inset) to
                    Offset(-1f, -1f)
            ).forEach { (corner, dir) ->
                drawLine(
                    accent, corner,
                    Offset(corner.x + tick * dir.x, corner.y),
                    tw, StrokeCap.Round
                )
                drawLine(
                    accent, corner,
                    Offset(corner.x, corner.y + tick * dir.y),
                    tw, StrokeCap.Round
                )
            }
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(
                horizontal = if (tiny) 7.dp else 14.dp,
                vertical = if (compact) 8.dp else 16.dp
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Play + Wi-Fi motif.
            Canvas(
                Modifier.size(
                    when {
                        tiny -> 20.dp
                        compact -> 30.dp
                        w >= 200.dp -> 64.dp
                        else -> 44.dp
                    }
                )
            ) {
                val u = size.minDimension / 100f
                // Wi-Fi arcs above.
                listOf(34f, 24f).forEach { r ->
                    drawArc(
                        color = accent,
                        startAngle = -135f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = Offset(
                            50f * u - r * u, 34f * u - r * u
                        ),
                        size = Size(r * 2 * u, r * 2 * u),
                        style = Stroke(
                            width = 6f * u, cap = StrokeCap.Round
                        )
                    )
                }
                drawCircle(accent, 4.5f * u, Offset(50f * u, 36f * u))
                // Play triangle in a ring.
                drawCircle(
                    Color.White.copy(alpha = 0.85f),
                    27f * u, Offset(50f * u, 68f * u),
                    style = Stroke(width = 4f * u)
                )
                val tri = Path().apply {
                    moveTo(42f * u, 55f * u)
                    lineTo(42f * u, 81f * u)
                    lineTo(64f * u, 68f * u)
                    close()
                }
                drawPath(tri, Color.White)
            }
            Spacer(Modifier.height(if (compact) 4.dp else 10.dp))
            Text(
                entry.displayTitle,
                color = Color.White,
                fontSize = when {
                    tiny -> 9.sp
                    compact -> 12.sp
                    w >= 200.dp -> 25.sp
                    w >= 110.dp -> 16.sp
                    else -> 12.sp
                },
                lineHeight = when {
                    tiny -> 11.sp
                    compact -> 15.sp
                    w >= 200.dp -> 30.sp
                    w >= 110.dp -> 20.sp
                    else -> 15.sp
                },
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                maxLines = if (compact) 2 else 4,
                overflow = TextOverflow.Ellipsis
            )
            if (!tiny) {
                Spacer(Modifier.height(if (compact) 3.dp else 8.dp))
                Box(
                    Modifier.width(if (compact) 26.dp else 44.dp)
                        .height(2.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(accent)
                )
                Spacer(Modifier.height(if (compact) 3.dp else 8.dp))
                Text(
                    entry.subtitleLine,
                    color = Color.White.copy(alpha = 0.82f),
                    fontSize = when {
                        compact -> 9.sp
                        w >= 200.dp -> 14.sp
                        else -> 11.sp
                    },
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** Bottom scrim so white text stays readable over any thumbnail. */
fun bottomScrim(): Brush = Brush.verticalGradient(
    colors = listOf(
        Color.Transparent,
        Color.Black.copy(alpha = 0.45f),
        Color.Black.copy(alpha = 0.82f)
    )
)

/**
 * Featured-card scrim (v0.7.48): clear poster, dark only in
 * the bottom title area. The upper ~62% stays fully clear
 * so the centre poster looks bright, not dimmed.
 */
fun featuredBottomScrim(): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0f to Color.Transparent,
        0.62f to Color.Transparent,
        0.82f to Color.Black.copy(alpha = 0.35f),
        1f to Color.Black.copy(alpha = 0.78f)
    )
)

/** 40dp white header icon button (HisabNest icon-button token). */
@Composable
fun HeaderIconButton(
    icon: AppIcon,
    description: String,
    color: Color = Color.White,
    buttonSize: androidx.compose.ui.unit.Dp = Sizes.IconButtonSize,
    iconSize: androidx.compose.ui.unit.Dp = 24.dp,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(buttonSize)
            .clip(CircleShape)
            .background(Color(0xFF101A1C).copy(alpha = 0.88f))
            .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
            .pressScale(onClick),
        contentAlignment = Alignment.Center
    ) {
        AppIconView(icon, color, size = iconSize)
    }
}

/** Back arrow + 24sp title header for sub-pages. */
@Composable
fun BackHeader(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        HeaderIconButton(AppIcon.BACK, "Back", Color.White, onClick = onBack)
        Spacer(Modifier.width(10.dp))
        Text(
            title,
            color = TextPrimary,
            fontSize = 24.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

/** Deep-emerald pill button, white text (Resume/Play). */
@Composable
fun EmeraldPillButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = Sizes.ButtonHeight)
            .clip(RoundedCornerShape(99.dp))
            .background(Emerald)
            .border(
                1.dp, EmeraldBright.copy(alpha = 0.45f),
                RoundedCornerShape(99.dp)
            )
            .pressScale(onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = Color.White,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
    }
}

/** Small progress bar: bright emerald on translucent track. */
@Composable
fun DesignProgressBar(progress: Float, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(Color.White.copy(alpha = 0.25f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Accent)
        )
    }
}

/**
 * Watched treatment (v0.7.68 episodes, v0.7.77 movies too):
 * card content dimmed to [WATCHED_ALPHA], title struck
 * through, and this bright top-left corner pill on top so the state
 * is unmistakable at a glance. One shared badge everywhere:
 * episode rows, movie/series poster cards, Featured,
 * Continue Watching, Search and Watch later. Detail header
 * and the Featured poster title stay clean (v0.7.81/v0.7.86):
 * no strikethrough there, the
 * Watched chip below the header shows the state.
 */
internal const val WATCHED_ALPHA = 0.55f

internal fun watchedAlpha(watched: Boolean): Float =
    if (watched) WATCHED_ALPHA else 1f

@Composable
fun WatchedCornerBadge(
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    Text(
        "✓ Watched",
        color = Color.White,
        fontSize = if (compact) 10.sp else 11.sp,
        lineHeight = if (compact) 13.sp else 14.sp,
        fontWeight = FontWeight.ExtraBold,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(99.dp))
            .background(blend(Emerald, Color.Black, 0.22f))
            .border(
                1.dp,
                Color.White.copy(alpha = 0.5f),
                RoundedCornerShape(99.dp)
            )
            .padding(
                horizontal = if (compact) 7.dp else 8.dp,
                vertical = 3.dp
            )
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PosterCard(
    repository: Repository,
    entry: MediaEntry,
    modifier: Modifier = Modifier,
    line: String = entry.subtitleLine,
    favorite: Boolean = entry.favorite,
    watched: Boolean = entry.watched,
    onLongPress: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressScale = rememberPressScale(interaction)
    Column(
        modifier = modifier
            .scale(pressScale)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = onLongPress
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(12.dp))
        ) {
            PosterImage(
                repository = repository,
                entry = entry,
                modifier = Modifier.fillMaxSize()
                    .alpha(watchedAlpha(watched))
            )
            if (watched) {
                WatchedCornerBadge(
                    Modifier.align(Alignment.TopStart)
                        .padding(7.dp),
                    compact = true
                )
            }
            if (favorite) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (favorite) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f))
                                .padding(4.dp)
                        ) {
                            AppIconView(
                                AppIcon.CLOCK, Accent, size = 14.dp
                            )
                        }
                    }
                }
            }
        }
        Text(
            entry.title,
            color = TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 15.sp,
            textDecoration = if (watched) {
                TextDecoration.LineThrough
            } else {
                TextDecoration.None
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            // v0.7.45: reserve both title lines always so
            // every card is the same height (1-line titles
            // used to make rows uneven / look cut).
            modifier = Modifier.padding(top = 6.dp)
                .heightIn(min = 30.dp)
                .alpha(watchedAlpha(watched))
        )
        Text(
            line,
            color = TextMuted,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)
                .heightIn(min = 15.dp)
                .alpha(watchedAlpha(watched))
        )
    }
}



/**
 * Soft edge fade for a horizontal row (v0.7.5): content dissolves
 * into the background at an edge instead of being cut sharp, but
 * only on a side that still has more content to scroll to. The
 * fade is an alpha mask (DstIn), so the aura behind shows through
 * exactly; rest position and chip sizes are untouched.
 */
internal fun edgeFadeStops(
    canScrollBackward: Boolean,
    canScrollForward: Boolean,
    fadeFraction: Float
): List<Pair<Float, Float>> {
    val f = fadeFraction.coerceIn(0f, 0.5f)
    return listOf(
        0f to if (canScrollBackward) 0f else 1f,
        f to 1f,
        (1f - f) to 1f,
        1f to if (canScrollForward) 0f else 1f
    )
}

/** Full-bleed width for a row inside 16dp page padding. */
internal fun fullBleedWidth(contentWidth: Int, sidePadding: Int): Int =
    contentWidth + sidePadding * 2

/**
 * Expands a row to the true screen edges (v0.7.14) so its
 * edge fade starts at the screen edge like HisabNest, not
 * 16dp inside it where cards were clipped sharp at the page
 * padding. Pair with contentPadding = the page padding so
 * the first card's rest position is unchanged.
 */
private fun Modifier.fullBleedRow(
    sidePadding: androidx.compose.ui.unit.Dp = 16.dp
): Modifier = this.layout { measurable, constraints ->
    val padPx = sidePadding.roundToPx()
    val width = fullBleedWidth(constraints.maxWidth, padPx)
    val placeable = measurable.measure(
        constraints.copy(minWidth = width, maxWidth = width)
    )
    layout(constraints.maxWidth, placeable.height) {
        placeable.place(-padPx, 0)
    }
}

/**
 * Which sides of the Featured pager fade (v0.7.15): the
 * carousel loops endlessly, so with more than one card
 * there is always more content on BOTH sides; a single
 * card has nothing either side and stays solid.
 */
internal fun featuredEdgeFade(cardCount: Int): Pair<Boolean, Boolean> =
    (cardCount > 1) to (cardCount > 1)

/**
 * v0.7.46: narrow fade hugging the screen edge only
 * (was 24dp, ate too much content). Rows are full-bleed,
 * so this starts exactly at the screen edge.
 */
private val EdgeFadeWidth = 11.dp

private fun Modifier.horizontalEdgeFade(
    state: androidx.compose.foundation.lazy.LazyListState,
    fadeWidth: androidx.compose.ui.unit.Dp =
        EdgeFadeWidth
): Modifier = this.horizontalEdgeFadeSides(
    canScrollBackward = { state.canScrollBackward },
    canScrollForward = { state.canScrollForward },
    fadeWidth = fadeWidth
)

/**
 * Shared screen-edge soft fade (v0.7.15): every horizontal
 * scroller in the app (Home category + Continue Watching
 * rows, Featured pager) dissolves at an edge that still
 * has more content, never a sharp cut. Sides are lambdas
 * so scroll state is read at draw time.
 */
private fun Modifier.horizontalEdgeFadeSides(
    canScrollBackward: () -> Boolean,
    canScrollForward: () -> Boolean,
    fadeWidth: androidx.compose.ui.unit.Dp =
        EdgeFadeWidth
): Modifier = this
    .graphicsLayer { alpha = 0.99f }
    .drawWithContent {
        drawContent()
        val fadePx = fadeWidth.toPx()
        if (size.width <= fadePx * 2) return@drawWithContent
        val stops = edgeFadeStops(
            canScrollBackward(),
            canScrollForward(),
            fadePx / size.width
        ).map { (pos, a) -> pos to Color.Black.copy(alpha = a) }
            .toTypedArray()
        drawRect(
            brush = Brush.horizontalGradient(
                colorStops = stops,
                startX = 0f,
                endX = size.width
            ),
            blendMode = BlendMode.DstIn
        )
    }

/**
 * Top fade stops (v0.7.80): when Home content has scrolled
 * under the category row, posters dissolve softly at the
 * top edge instead of being cut sharp (user screenshot:
 * poster tops clipped under the chips). At rest the top
 * stays solid so Featured is untouched.
 */
internal fun topFadeStops(
    canScrollBackward: Boolean,
    fadeFraction: Float
): List<Pair<Float, Float>> {
    val f = fadeFraction.coerceIn(0f, 0.5f)
    return listOf(
        0f to if (canScrollBackward) 0f else 1f,
        f to 1f,
        1f to 1f
    )
}

private fun Modifier.verticalTopFade(
    state: androidx.compose.foundation.lazy.LazyListState,
    fadeHeight: androidx.compose.ui.unit.Dp = 18.dp
): Modifier = this
    // v0.7.107: was graphicsLayer(alpha=0.99) + DstIn mask
    // over the WHOLE Home list — a full-screen offscreen
    // layer re-rendered every scroll frame, a main scroll-lag
    // cost. Same visual: an 18dp background-colour gradient
    // strip at the top only, drawn after content, no layer.
    .drawWithContent {
        drawContent()
        if (!state.canScrollBackward) return@drawWithContent
        val fadePx = fadeHeight.toPx()
        if (size.height <= fadePx * 2) return@drawWithContent
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Bg, Color.Transparent),
                startY = 0f,
                endY = fadePx
            ),
            size = Size(size.width, fadePx)
        )
    }

@Composable
fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = Sizes.ChipHeight)
            .clip(RoundedCornerShape(99.dp))
            // Selected chip (e.g. detail "✓ Watched"): darker
            // fill + larger extra-bold white text so the label
            // stays clearly readable on every theme colour
            // (user 2026-12-24: Watched text was unclear).
            .background(
                if (selected) {
                    blend(Emerald, Color.Black, 0.22f)
                } else {
                    SurfaceRaised
                }
            )
            .border(
                1.dp,
                if (selected) {
                    EmeraldBright.copy(alpha = 0.65f)
                } else {
                    GlassEdge
                },
                RoundedCornerShape(99.dp)
            )
            .pressScale(onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) Color.White else TextPrimary,
            fontSize = if (selected) 14.sp else 13.sp,
            lineHeight = if (selected) 18.sp else 17.sp,
            fontWeight = if (selected) {
                FontWeight.ExtraBold
            } else {
                FontWeight.SemiBold
            },
            maxLines = 1
        )
    }
}

/** Home category chip: no board/panel behind the row, the
 * chip floats on the page with a very soft shadow/fade
 * halo around its pill shape (v0.7.52). */
@Composable
private fun FloatingCategoryChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier.shadow(
            elevation = 5.dp,
            shape = RoundedCornerShape(99.dp),
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.35f),
            spotColor = Color.Black.copy(alpha = 0.35f)
        )
    ) {
        Chip(label, selected, onClick)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterSection(
    title: String,
    content: @Composable () -> Unit
) {
    Text(
        title,
        color = TextPrimary,
        fontSize = 13.5.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 18.dp, bottom = 8.dp)
    )
    content()
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(
    titles: List<com.wistream.app.data.LibraryTitle>,
    filters: LibraryFilters,
    sort: LibrarySort,
    query: String,
    onDismiss: () -> Unit,
    onApply: (LibraryFilters, LibrarySort) -> Unit
) {
    var draft by remember { mutableStateOf(filters) }
    var draftSort by remember { mutableStateOf(sort) }
    var manualYear by remember { mutableStateOf("") }
    var fromText by remember {
        mutableStateOf(filters.yearFrom?.toString() ?: "")
    }
    var toText by remember {
        mutableStateOf(filters.yearTo?.toString() ?: "")
    }
    fun validYear(text: String): Int? =
        text.trim().toIntOrNull()?.takeIf { it in 1900..2100 }
    val rangeInvalid =
        (fromText.isNotBlank() && validYear(fromText) == null) ||
            (toText.isNotBlank() && validYear(toText) == null)
    val effective = draft.copy(
        yearFrom = validYear(fromText),
        yearTo = validYear(toText)
    )
    val resultCount = remember(titles, effective, draftSort, query) {
        LibraryLogic.apply(titles, effective, draftSort, query).size
    }
    val currentYear = remember {
        Calendar.getInstance().get(Calendar.YEAR)
    }
    val years = remember(titles) {
        LibraryLogic.availableYears(titles, currentYear)
    }
    val qualities = remember(titles) {
        LibraryLogic.availableQualities(titles)
    }
    val servers = remember(titles) {
        LibraryLogic.availableServers(titles)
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
                .heightIn(max = 720.dp)
                .imePadding()
                .padding(horizontal = 18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Filters",
                    color = TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.weight(1f)
                )
                Chip("Clear all", false) {
                    draft = LibraryFilters()
                    draftSort = LibrarySort.RECENT
                    manualYear = ""
                    fromText = ""
                    toText = ""
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                FilterSection("Type") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Chip("All", draft.type == LibraryFilter.ALL) {
                            draft = draft.copy(type = LibraryFilter.ALL)
                        }
                        Chip("Movies", draft.type == LibraryFilter.MOVIES) {
                            draft = draft.copy(type = LibraryFilter.MOVIES)
                        }
                        Chip("Series", draft.type == LibraryFilter.SERIES) {
                            draft = draft.copy(type = LibraryFilter.SERIES)
                        }
                    }
                }
                FilterSection("Watch later & Watched") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Chip("◷ Watch later only", draft.favoritesOnly) {
                            draft = draft.copy(
                                favoritesOnly = !draft.favoritesOnly
                            )
                        }
                        Chip(
                            "Any",
                            draft.watched == WatchedFilter.ANY
                        ) {
                            draft = draft.copy(watched = WatchedFilter.ANY)
                        }
                        Chip(
                            "Watched",
                            draft.watched == WatchedFilter.WATCHED
                        ) {
                            draft = draft.copy(
                                watched = WatchedFilter.WATCHED
                            )
                        }
                        Chip(
                            "Unwatched",
                            draft.watched == WatchedFilter.UNWATCHED
                        ) {
                            draft = draft.copy(
                                watched = WatchedFilter.UNWATCHED
                            )
                        }
                    }
                }
                FilterSection("Year") {
                    if (years.isEmpty()) {
                        Text(
                            "No release years found in the library yet.",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement =
                                Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            years.forEach { (year, count) ->
                                Chip(
                                    "$year ($count)",
                                    year in draft.years
                                ) {
                                    draft = draft.copy(
                                        years = if (year in draft.years) {
                                            draft.years - year
                                        } else {
                                            draft.years + year
                                        }
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.padding(top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = manualYear,
                            onValueChange = {
                                manualYear = it.filter { c -> c.isDigit() }
                                    .take(4)
                            },
                            label = { Text("Specific year", color = TextMuted) },
                            placeholder = {
                                Text("e.g. 2020", color = TextMuted)
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Chip("Add year", validYear(manualYear) != null) {
                            validYear(manualYear)?.let { year ->
                                draft = draft.copy(
                                    years = draft.years + year
                                )
                                manualYear = ""
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = fromText,
                            onValueChange = {
                                fromText = it.filter { c -> c.isDigit() }
                                    .take(4)
                            },
                            label = { Text("From year", color = TextMuted) },
                            placeholder = {
                                Text("Any", color = TextMuted)
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = toText,
                            onValueChange = {
                                toText = it.filter { c -> c.isDigit() }
                                    .take(4)
                            },
                            label = { Text("To year", color = TextMuted) },
                            placeholder = {
                                Text("Any", color = TextMuted)
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        when {
                            rangeInvalid ->
                                "Enter a year between 1900 and 2100."
                            effective.hasYearFilter ->
                                "A series matches if its years include " +
                                    "the selected year. Titles with no " +
                                    "known year are hidden while a year " +
                                    "filter is on."
                            else ->
                                "Pick one or more years, add a specific " +
                                    "year, or set a From–To range."
                        },
                        color = if (rangeInvalid) RedError else TextMuted,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                FilterSection("Quality") {
                    if (qualities.isEmpty()) {
                        Text(
                            "No qualities found yet.",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement =
                                Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Chip("Any", draft.qualities.isEmpty()) {
                                draft = draft.copy(qualities = emptySet())
                            }
                            qualities.forEach { (quality, count) ->
                                Chip(
                                    "$quality ($count)",
                                    quality in draft.qualities
                                ) {
                                    draft = draft.copy(
                                        qualities =
                                            if (quality in draft.qualities) {
                                                draft.qualities - quality
                                            } else {
                                                draft.qualities + quality
                                            }
                                    )
                                }
                            }
                        }
                    }
                }
                FilterSection("Server") {
                    if (servers.isEmpty()) {
                        Text(
                            "No servers in the library yet.",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement =
                                Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Chip("Any", draft.serverIds.isEmpty()) {
                                draft = draft.copy(serverIds = emptySet())
                            }
                            servers.forEach { (id, name, count) ->
                                Chip(
                                    "$name ($count)",
                                    id in draft.serverIds
                                ) {
                                    draft = draft.copy(
                                        serverIds =
                                            if (id in draft.serverIds) {
                                                draft.serverIds - id
                                            } else {
                                                draft.serverIds + id
                                            }
                                    )
                                }
                            }
                        }
                    }
                }
                FilterSection("Sort") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Chip(
                            "Recently Added",
                            draftSort == LibrarySort.RECENT
                        ) { draftSort = LibrarySort.RECENT }
                        Chip("A–Z", draftSort == LibrarySort.AZ) {
                            draftSort = LibrarySort.AZ
                        }
                        Chip("Z–A", draftSort == LibrarySort.ZA) {
                            draftSort = LibrarySort.ZA
                        }
                        Chip("Newest Year", draftSort == LibrarySort.YEAR) {
                            draftSort = LibrarySort.YEAR
                        }
                        Chip(
                            "Oldest Year",
                            draftSort == LibrarySort.YEAR_OLD
                        ) { draftSort = LibrarySort.YEAR_OLD }
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
            PrimaryButton(
                "Show $resultCount title(s)",
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 20.dp)
            ) {
                if (!rangeInvalid) onApply(effective, draftSort)
            }
        }
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressScale = rememberPressScale(interaction)
    Button(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier
            .heightIn(min = Sizes.ButtonHeight)
            .scale(pressScale),
        shape = RoundedCornerShape(99.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Emerald,
            contentColor = Color.White
        )
    ) {
        Text(
            text,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            maxLines = 1
        )
    }
}

/**
 * Secondary/outlined button, clearly visible in every state
 * (user 2026-12-23: Network Stream Download was almost
 * invisible — default Material outline on a dark sheet, and
 * the disabled state faded it further). Emerald 1.5dp outline,
 * raised tinted fill, mint bold text; disabled stays readable
 * (dimmer outline/fill, never near-invisible). Used for every
 * outlined button app-wide so the class cannot recur.
 */
@Composable
fun SecondaryButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: AppIcon? = null,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressScale = rememberPressScale(interaction)
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = modifier
            .heightIn(min = 48.dp)
            .scale(pressScale),
        shape = RoundedCornerShape(99.dp),
        border = BorderStroke(
            1.5.dp,
            if (enabled) Accent.copy(alpha = 0.9f)
            else Accent.copy(alpha = 0.45f)
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = blend(SurfaceRaised, Emerald, 0.18f)
                .copy(alpha = 0.85f),
            contentColor = AccentSoft,
            disabledContainerColor = SurfaceRaised
                .copy(alpha = 0.45f),
            disabledContentColor = blend(
                TextMuted, TextPrimary, 0.35f
            )
        )
    ) {
        if (icon != null) {
            AppIconView(
                icon,
                if (enabled) AccentSoft
                else blend(TextMuted, TextPrimary, 0.35f),
                size = 18.dp
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            maxLines = 1
        )
    }
}

// ---------------------------------------------------------------------
// Home (user design v0.4.0): title + search/watch-later icons,
// Continue Watching hero, category chips, Recently added grid.
// Search and advanced filters live on the Search page; the filter
// sheet is also reachable from there. Saved/resumable network
// streams live inside Continue Watching (v0.6.5, one section);
// adding a stream is on Collection.
// ---------------------------------------------------------------------

private enum class HomeCategory(val label: String) {
    // User order (v0.6.6): Series, Movies, Anime, K-Drama,
    // Cartoon; All first only as the clear-filter reset.
    ALL("All"), SERIES("Series"), MOVIES("Movies"),
    ANIME("Anime"), KDRAMA("K-Drama"), CARTOON("Cartoon")
}

@Composable
private fun SectionHeaderSeeAll(
    title: String,
    onSeeAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth()
    ) {
        SectionTitle(title, Modifier.weight(1f))
        Text(
            "See all ›",
            color = Accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            modifier = Modifier
                .pressScale(onSeeAll)
                .padding(start = 12.dp, top = 4.dp, bottom = 4.dp)
        )
    }
}

/**
 * Home's ONE Continue Watching section (v0.6.5): library watch
 * history and saved/resumable network streams together, no
 * separate stream section. One row of history cards (most recent
 * first) followed by stream cards (resumable first, most
 * recently played first, then other saved streams). A stream
 * that is both saved and resumable appears once. Hidden when
 * there is neither history nor a stream to show.
 */
@Composable
private fun ContinueWatchingSection(
    repository: Repository,
    continueWatching: List<Pair<MediaEntry, HistoryEntry>>,
    streams: List<NetworkStream>,
    onResume: (MediaEntry) -> Unit,
    onPlayStream: (NetworkStream) -> Unit,
    onDownloadStream: (NetworkStream) -> Unit,
    onSeeAll: () -> Unit = {}
) {
    var menuStream by remember { mutableStateOf<NetworkStream?>(null) }
    if (continueWatching.isEmpty() && streams.isEmpty()) return
    SectionHeaderSeeAll(
        "Continue Watching",
        onSeeAll,
        Modifier.padding(top = 18.dp, bottom = 10.dp)
    )
    // v0.7.12: big hero card removed at user direction; every
    // item (incl. most recent) is a small card in this row.
    if (continueWatching.isNotEmpty() || streams.isNotEmpty()) {
        val continueRowState = rememberLazyListState()
        LazyRow(
            state = continueRowState,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, bottom = 4.dp
            ),
            modifier = Modifier
                .fullBleedRow()
                .horizontalEdgeFade(continueRowState)
        ) {
            items(continueWatching, key = { "cw-" + it.first.id }) {
                (restEntry, restItem) ->
                // v0.7.18: user correction - card size NOT
                // enlarged; original landscape 148x84 kept.
                // Poster crop starts ~18% down (v0.7.59),
                // shows downward as far as card height allows.
                Column(
                    modifier = Modifier
                        .width(148.dp)
                        .pressScale { onResume(restEntry) }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(84.dp)
                            .clip(RoundedCornerShape(14.dp))
                    ) {
                        PosterImage(
                            repository = repository,
                            entry = restEntry,
                            modifier = Modifier.fillMaxSize()
                                .alpha(
                                    watchedAlpha(restEntry.watched)
                                ),
                            topAlignedCrop = true
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(bottomScrim())
                        )
                        Text(
                            restEntry.displayTitle,
                            color = Color.White,
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                            // v0.7.88: Continue Watching title
                            // stays clean/bright when watched;
                            // badge alone marks watched here.
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(start = 9.dp, end = 9.dp, bottom = 8.dp)
                        )
                        if (restEntry.watched) {
                            WatchedCornerBadge(
                                Modifier.align(Alignment.TopStart)
                                    .padding(7.dp),
                                compact = true
                            )
                        }
                    }
                    DesignProgressBar(
                        restItem.progress,
                        Modifier.padding(top = 7.dp)
                            .alpha(watchedAlpha(restEntry.watched))
                    )
                    Text(
                        if (restItem.durationMs > 0) {
                            formatDuration(
                                restItem.durationMs -
                                    restItem.positionMs
                            ) + " left · " + restEntry.bestQuality
                        } else {
                            "Resume · " + restEntry.bestQuality
                        },
                        color = TextMuted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(watchedAlpha(restEntry.watched))
                            .padding(top = 5.dp, bottom = 2.dp)
                    )
                }
            }
            items(streams, key = { "cw-stream-" + it.id }) { stream ->
                StreamCard(
                    stream = stream,
                    onPlay = { onPlayStream(stream) },
                    onLongPress = { menuStream = stream }
                )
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

/**
 * Featured carousel (v0.6.6, Netflix-style Home): the 10 newest
 * added titles, swipeable with side-peek and dots. Folder
 * poster only (letter placeholder otherwise); real meta only —
 * no rating/overview/info. Auto-advances every 4 seconds
 * (v0.7.6), pausing while touched. Pager composes only
 * the visible page plus one neighbour each side, so poster
 * loading stays lazy. Infinite loop (v0.7.4): virtual pages
 * wrap last to first and first to last via [CarouselLogic];
 * dots show the real card. Category change restarts at the
 * newest card (keyed by the caller).
 */
@Composable
private fun FeaturedCarousel(
    repository: Repository,
    featured: List<com.wistream.app.data.LibraryTitle>,
    onOpen: (com.wistream.app.data.LibraryTitle) -> Unit
) {
    if (featured.isEmpty()) return
    val pagerState = rememberPagerState(
        initialPage = CarouselLogic.startPage(featured.size),
        pageCount = { CarouselLogic.virtualPageCount(featured.size) }
    )
    // Auto-advance (v0.7.6): next card every 4 seconds,
    // looping via the virtual pages. Pauses while a finger
    // drags/presses the carousel or the app is not resumed;
    // the timer restarts after any manual swipe (currentPage
    // change) and on category change (caller keys this
    // composable by category). Home-only: leaving Home
    // disposes this effect.
    val dragged by pagerState.interactionSource
        .collectIsDraggedAsState()
    val pressed by pagerState.interactionSource
        .collectIsPressedAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember {
        mutableStateOf(
            lifecycleOwner.lifecycle.currentState
                .isAtLeast(Lifecycle.State.RESUMED)
        )
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resumed = true
                Lifecycle.Event.ON_PAUSE -> resumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    // v0.7.44 centring fix: the old effect was keyed on
    // pagerState.currentPage, so the moment an auto-slide
    // crossed halfway and currentPage flipped, the effect
    // restarted and CANCELLED its own animateScrollToPage
    // mid-flight — the card stranded between two pages,
    // off-centre with uneven peeks, until the next tick.
    // Now the timer only watches the clock: page changes
    // and touch push the deadline out, and the slide runs
    // in the composition scope where a page change cannot
    // cancel it, so it always lands exactly on the page.
    val carouselScope = rememberCoroutineScope()
    var lastChangeMs by remember {
        mutableLongStateOf(System.currentTimeMillis())
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect {
            lastChangeMs = System.currentTimeMillis()
        }
    }
    LaunchedEffect(featured.size, dragged, pressed, resumed) {
        while (true) {
            delay(200L)
            val now = System.currentTimeMillis()
            if (!resumed || dragged || pressed) {
                // 4s counts from release / return to Home.
                lastChangeMs = now
            } else if (
                CarouselLogic.shouldAutoAdvance(
                    featured.size, false
                ) &&
                !pagerState.isScrollInProgress &&
                CarouselLogic.autoAdvanceDue(now, lastChangeMs)
            ) {
                lastChangeMs = now
                carouselScope.launch {
                    pagerState.animateScrollToPage(
                        CarouselLogic.nextPage(
                            pagerState.currentPage
                        )
                    )
                }
            }
        }
    }
    // Settle guard (v0.7.44): if anything ever leaves the
    // pager resting between pages (a slide interrupted by
    // a touch, a lifecycle pause), glide the last fraction
    // onto the current page so the active card is always
    // exactly screen-centre with equal peeks both sides.
    // Never fights a finger: it only acts while no scroll
    // is in progress, and re-checks after a short pause.
    LaunchedEffect(pagerState, featured.size) {
        snapshotFlow {
            pagerState.isScrollInProgress to
                pagerState.currentPageOffsetFraction
        }.collect { (scrolling, fraction) ->
            if (CarouselLogic.needsSettle(fraction, scrolling)) {
                delay(80L)
                if (CarouselLogic.needsSettle(
                        pagerState.currentPageOffsetFraction,
                        pagerState.isScrollInProgress
                    )
                ) {
                    pagerState.animateScrollToPage(
                        pagerState.currentPage
                    )
                }
            }
        }
    }
    // If the card count grew after the pager started (library
    // still loading), recentre onto the same real card so both
    // swipe directions keep looping. Same card, no visible jump.
    LaunchedEffect(featured.size) {
        if (CarouselLogic.needsRecenter(
                pagerState.currentPage, featured.size
            ) && !pagerState.isScrollInProgress
        ) {
            pagerState.scrollToPage(
                CarouselLogic.recenteredPage(
                    pagerState.currentPage, featured.size
                )
            )
        }
    }
    Spacer(Modifier.height(14.dp))
    // Reference-style poster carousel (v0.7.7): centre card
    // ~62% of the width, portrait; neighbours peek in from
    // both sides, scaled down and dimmed by distance from
    // the centre. Loop + 4s auto-slide unchanged above.
    // v0.7.15: full-bleed to the true screen edges with
    // the shared soft edge fade, so the peek cards dissolve
    // at the screen edge instead of being cut sharp at the
    // 16dp page padding. Card width still derives from the
    // padded content width, so the centre card's size and
    // rest position are unchanged.
    BoxWithConstraints(
        Modifier.fillMaxWidth().fullBleedRow()
    ) {
        val contentWidth = maxWidth - 32.dp
        val cardWidth = (contentWidth *
            CarouselLogic.CENTER_WIDTH_FRACTION)
            .coerceAtMost(320.dp)
        val sidePadding = CarouselLogic.sidePadding(
                maxWidth.value, cardWidth.value
            ).dp
        val (fadeStart, fadeEnd) =
            featuredEdgeFade(featured.size)
        HorizontalPager(
            state = pagerState,
            pageSize = PageSize.Fixed(cardWidth),
            contentPadding = PaddingValues(
                horizontal = sidePadding
            ),
            pageSpacing =
                CarouselLogic.PAGE_SPACING_DP.dp,
            beyondViewportPageCount = 1,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalEdgeFadeSides(
                    canScrollBackward = { fadeStart },
                    canScrollForward = { fadeEnd }
                )
        ) { page ->
            val title = featured[
                CarouselLogic.realIndex(page, featured.size)
            ]
            val offset = pagerState
                .getOffsetDistanceInPages(page)
            Box(
                modifier = Modifier
                    .width(cardWidth)
                    .height(
                        cardWidth *
                            CarouselLogic.CARD_HEIGHT_RATIO
                    )
                    .graphicsLayer {
                        val scale =
                            CarouselLogic.cardScale(offset)
                        scaleX = scale
                        scaleY = scale
                        alpha =
                            CarouselLogic.cardAlpha(offset)
                    }
                    .clip(RoundedCornerShape(20.dp))
                    .border(
                        1.dp, GlassEdge,
                        RoundedCornerShape(20.dp)
                    )
                    .pressScale { onOpen(title) }
            ) {
            PosterImage(
                repository = repository,
                entry = title.entry,
                modifier = Modifier.fillMaxSize()
                    .alpha(watchedAlpha(title.watched)),
                showInitial = false
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(featuredBottomScrim())
            )
            // v0.7.12: no FEATURED badge; kind badge alone
            // at the top-right corner.
            val kind = when {
                title.category != MediaCategory.NONE ->
                    title.category.label
                title.isSeries -> "Series"
                else -> "Movie"
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(14.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Text(
                    kind,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1
                )
            }
            if (title.watched) {
                WatchedCornerBadge(
                    Modifier.align(Alignment.TopStart)
                        .padding(14.dp)
                )
            }
            // v0.7.86: Featured title stays clean when watched
            // (no strikethrough/dim on the poster title); the
            // corner Watched badge above shows the state.
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Text(
                    title.title,
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 24.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    listOfNotNull(
                        title.yearLabel,
                        title.entry.bestQuality.ifBlank { null },
                        if (title.isSeries) {
                            if (title.seasonCount == 1) "1 season"
                            else "${title.seasonCount} seasons"
                        } else {
                            null
                        },
                        if (title.isSeries) {
                            "${title.episodeCount} episodes"
                        } else {
                            null
                        }
                    ).joinToString(" · "),
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            }
        }
    }
    if (featured.size > 1) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            featured.indices.forEach { index ->
                val current = index == CarouselLogic.realIndex(
                    pagerState.currentPage, featured.size
                )
                Box(
                    modifier = Modifier
                        .padding(horizontal = 3.dp)
                        .height(6.dp)
                        .width(if (current) 18.dp else 6.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(
                            if (current) Accent
                            else TextMuted.copy(alpha = 0.4f)
                        )
                )
            }
        }
    }
}

@Composable
fun HomeScreen(
    repository: Repository,
    listState: LazyListState = rememberLazyListState(),
    onOpenEntry: (MediaEntry) -> Unit,
    onOpenSeries: (String) -> Unit,
    onResume: (MediaEntry) -> Unit,
    onGoServers: () -> Unit,
    onAddServer: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenWatchLater: () -> Unit,
    onOpenCollection: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onPlayStream: (NetworkStream) -> Unit = {},
    onDownloadStream: (NetworkStream) -> Unit = {},
    onSeeAllContinue: () -> Unit = {},
    onSeeAllRecent: () -> Unit = {},
    onGoHome: () -> Unit = {}
) {
    val library by repository.library.collectAsState()
    val history by repository.history.collectAsState()
    val servers by repository.servers.collectAsState()
    val loaded by repository.loaded.collectAsState()
    val savedStreams by repository.savedStreams.collectAsState()
    val recentStreams by repository.recentStreams.collectAsState()

    var category by remember { mutableStateOf(HomeCategory.ALL) }
    val homeScope = rememberCoroutineScope()

    val mergedStreams = remember(savedStreams, recentStreams) {
        HomeContinueStreams.merged(savedStreams, recentStreams)
    }
    val continueWatching = remember(library, history) {
        library.mapNotNull { entry ->
            val item = history[entry.id] ?: return@mapNotNull null
            val resumable = item.positionMs > 10_000 &&
                (item.durationMs == 0L ||
                    item.positionMs < item.durationMs - 30_000)
            if (resumable) entry to item else null
        }.sortedByDescending { it.second.lastPlayedAt }
    }
    val titles = remember(library) { LibraryLogic.titles(library) }
    val totals = remember(titles) {
        titles.count { !it.isSeries } to titles.count { it.isSeries }
    }
    val categoryFilters = when (category) {
        HomeCategory.ALL -> LibraryFilters()
        HomeCategory.MOVIES ->
            LibraryFilters(type = LibraryFilter.MOVIES)
        HomeCategory.SERIES ->
            LibraryFilters(type = LibraryFilter.SERIES)
        HomeCategory.ANIME ->
            LibraryFilters(category = MediaCategory.ANIME)
        HomeCategory.KDRAMA ->
            LibraryFilters(category = MediaCategory.KDRAMA)
        HomeCategory.CARTOON ->
            LibraryFilters(category = MediaCategory.CARTOON)
    }
    val shown = remember(titles, category) {
        LibraryLogic.apply(
            titles, categoryFilters, LibrarySort.RECENT
        )
    }
    // Featured follows the selected category: All = newest 10
    // overall, a category = newest 10 of that category.
    val featured = remember(titles, category) {
        LibraryLogic.featured(titles, categoryFilters, limit = 10)
    }
    // v0.7.13: warm poster memory cache for featured + the
    // first grid rows so returning Home / auto-slide shows
    // posters instantly instead of blank-then-load.
    LaunchedEffect(featured, shown, servers.map { it.id }) {
        if (servers.isNotEmpty()) {
            repository.thumbnailLoader.preload(
                featured.map { it.entry } +
                    shown.take(12).map { it.entry } +
                    continueWatching.take(4).map { it.first },
                servers
            )
        }
    }

    fun openTitle(title: com.wistream.app.data.LibraryTitle) {
        if (title.isSeries && title.seriesKey != null) {
            onOpenSeries(title.seriesKey)
        } else {
            onOpenEntry(title.entry)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                // No opaque background: a solid Bg rectangle
                // showed as a black box against the aura.
                // The header is fixed above the scrolling
                // content, so transparent stays readable.
                .padding(bottom = 8.dp)
        ) {
            // Reference header proportions: 40dp logo,
            // name+subtitle and 38dp circled icons share
            // one centre line, compact professional spacing.
            // The whole logo + name + counts block is the
            // Home button (v1.0.4): deep in the list, one
            // tap resets to All and returns to the very
            // top instead of scrolling all the way back.
            // Press-scale, no ripple, no size/design change.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = "Home"
                        role = Role.Button
                    }
                    .pressScale {
                        category = HomeCategory.ALL
                        onGoHome()
                        homeScope.launch {
                            // Far down: jump near the top
                            // first so the smooth arrival
                            // does not compose thousands of
                            // rows on the way up.
                            if (listState.firstVisibleItemIndex > 40) {
                                listState.scrollToItem(12)
                            }
                            listState.animateScrollToItem(0)
                        }
                    }
            ) {
            LogoMark(40)
            Spacer(Modifier.width(8.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    // Min height only, never fixed: name (22sp)
                    // + subtitle need more than 40dp with real
                    // font metrics, and a fixed height clipped
                    // both lines (v0.7.46 screenshot).
                    .heightIn(min = 44.dp),
                verticalArrangement = Arrangement.Center
            ) {
                WiStreamName(22.sp)
                Text(
                    if (loaded) {
                        "${totals.first} movies · " +
                            "${totals.second} series"
                    } else {
                        "Movies · Series · Anime"
                    },
                    color = TextMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            }
            Spacer(Modifier.width(4.dp))
            HeaderIconButton(AppIcon.SEARCH, "Search", buttonSize = 38.dp, iconSize = 20.dp, onClick = onOpenSearch)
            Spacer(Modifier.width(6.dp))
            HeaderIconButton(
                AppIcon.CLOCK, "Watch later",
                buttonSize = 38.dp, iconSize = 20.dp,
                onClick = onOpenWatchLater
            )
            Spacer(Modifier.width(6.dp))
            HeaderIconButton(
                AppIcon.DOWNLOAD, "Downloads",
                buttonSize = 38.dp, iconSize = 20.dp,
                onClick = onOpenCollection
            )
            Spacer(Modifier.width(6.dp))
            HeaderIconButton(
                AppIcon.SETTINGS, "Settings",
                buttonSize = 38.dp, iconSize = 20.dp,
                onClick = onOpenSettings
            )
        }
        if (!loaded) {
            HomeLoadingSkeleton(
                ResponsiveLogic.posterColumns(
                    androidx.compose.ui.platform
                        .LocalConfiguration.current.screenWidthDp
                )
            )
            return@Column
        }

        if (servers.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 8.dp)
            ) {
                ContinueWatchingSection(
                    repository = repository,
                    continueWatching = continueWatching,
                    streams = mergedStreams,
                    onResume = onResume,
                    onPlayStream = onPlayStream,
                    onDownloadStream = onDownloadStream,
                    onSeeAll = onSeeAllContinue
                )
                EmptyState(
                    title = "No server connected yet",
                    body = "Add your ISP FTP or HTTP file server " +
                        "once, import a server list, or let the " +
                        "app scan this Wi-Fi. After that, movies " +
                        "and series from every server appear here " +
                        "in one list.",
                    modifier = Modifier.fillMaxWidth()
                )
                PrimaryButton(
                    "Add Server", Modifier.fillMaxWidth(), onAddServer
                )
                Spacer(Modifier.height(10.dp))
                SecondaryButton(
                    "Scan This Wi-Fi", Modifier.fillMaxWidth()
                ) { repository.discoverLan() }
                Spacer(Modifier.height(16.dp))
            }
            return@Column
        }

        if (library.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 8.dp)
            ) {
                ContinueWatchingSection(
                    repository = repository,
                    continueWatching = continueWatching,
                    streams = mergedStreams,
                    onResume = onResume,
                    onPlayStream = onPlayStream,
                    onDownloadStream = onDownloadStream,
                    onSeeAll = onSeeAllContinue
                )
                EmptyState(
                    title = "Scanning your servers...",
                    body = "Movies and series will appear here as " +
                        "soon as the first scan finds them. If a " +
                        "server shows an error, check it in " +
                        "Settings → Servers.",
                    modifier = Modifier.fillMaxWidth()
                )
                SecondaryButton(
                    "Open Servers", Modifier.fillMaxWidth(),
                    onClick = onGoServers
                )
                Spacer(Modifier.height(16.dp))
            }
            return@Column
        }

        // Category row under the top row, slightly lower
        // (v0.7.52): no background board/panel behind it,
        // chips float with a soft shadow halo. Vertical
        // content padding keeps the halo unclipped.
        Spacer(Modifier.height(6.dp))
        val categoryRowState = rememberLazyListState()
        LazyRow(
            state = categoryRowState,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(
                horizontal = 16.dp, vertical = 6.dp
            ),
            modifier = Modifier
                .fullBleedRow()
                .horizontalEdgeFade(categoryRowState)
        ) {
            items(HomeCategory.entries) { option ->
                FloatingCategoryChip(
                    option.label, category == option
                ) {
                    category = option
                }
            }
        }
        // v0.7.110 pagination: compose a growing window of
        // the grid instead of a fixed first-90. The window
        // only grows (never keyed on category/shown), so a
        // scan refresh cannot shrink the list under the
        // scroll position; counts/search/filters above still
        // use the full library.
        var gridWindow by remember {
            mutableStateOf(PageWindow.PAGE_SIZE)
        }
        val gridItems = remember(shown, gridWindow) {
            shown.take(gridWindow)
        }
        // Hoisted: LazyListScope items() arguments are not
        // a @Composable context, so LocalConfiguration must
        // be read here in the composable body.
        val posterColumns = ResponsiveLogic.posterColumns(
            androidx.compose.ui.platform
                .LocalConfiguration.current.screenWidthDp
        )
        val gridRows = remember(gridItems, posterColumns) {
            gridItems.chunked(posterColumns)
        }
        // v0.7.107: prefetch posters ~8 rows ahead of the
        // last visible row, so scrolling into them finds
        // them already decoded instead of placeholder-first.
        // LazyColumn items 0-2 are Featured/Continue/header,
        // grid rows start at index 3.
        LaunchedEffect(listState, gridItems, servers.map { it.id }) {
            if (servers.isEmpty()) return@LaunchedEffect
            var lastSeenIndex = 0
            snapshotFlow {
                listState.layoutInfo.visibleItemsInfo
                    .lastOrNull()?.index ?: 0
            }.distinctUntilChanged().collect { lastIndex ->
                // Grow the render window before the user
                // reaches its end (grid rows start at item 3).
                val lastGridItem =
                    (lastIndex - 3 + 1).coerceAtLeast(0) *
                        posterColumns
                val grown = PageWindow.next(
                    gridWindow, shown.size, lastGridItem
                )
                if (grown != gridWindow) gridWindow = grown
                // Fast fling: index jumps many rows between
                // emissions — skip prefetch this pass instead
                // of queueing posters already flying past;
                // visible posters keep their priority lane.
                val flinging = lastIndex - lastSeenIndex > 12
                lastSeenIndex = lastIndex
                if (!flinging) {
                    val nextRow =
                        (lastIndex - 3 + 1).coerceAtLeast(0)
                    val ahead = gridItems.drop(
                        nextRow * posterColumns
                    ).take(24)
                    if (ahead.isNotEmpty()) {
                        repository.thumbnailLoader.preload(
                            ahead.map { it.entry }, servers
                        )
                    }
                }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth()
                // v0.7.80: soft fade where posters pass
                // under the category row, like the side
                // edge fade; top padding keeps the first
                // row clear of the chips at rest.
                .verticalTopFade(listState),
            // No bottom bar: small end padding only.
            contentPadding = PaddingValues(
                top = 8.dp, bottom = 24.dp
            )
        ) {
            item {
                // Keyed on category so the pager restarts at the
                // newest card when the category changes.
                key(category) {
                    FeaturedCarousel(
                        repository = repository,
                        featured = featured,
                        onOpen = { openTitle(it) }
                    )
                }
            }
            item {
                ContinueWatchingSection(
                    repository = repository,
                    continueWatching = continueWatching,
                    streams = mergedStreams,
                    onResume = onResume,
                    onPlayStream = onPlayStream,
                    onDownloadStream = onDownloadStream,
                    onSeeAll = onSeeAllContinue
                )
            }
            item {
                SectionHeaderSeeAll(
                    "Recently added",
                    onSeeAllRecent,
                    Modifier.padding(top = 16.dp, bottom = 10.dp)
                )
                if (shown.isEmpty()) {
                    Text(
                        when (category) {
                            HomeCategory.ANIME ->
                                "No anime found yet. Titles in " +
                                    "server folders named Anime " +
                                    "appear here."
                            HomeCategory.KDRAMA ->
                                "No K-Drama found yet. Titles in " +
                                    "server folders named K-Drama " +
                                    "or Korean Drama appear here."
                            HomeCategory.CARTOON ->
                                "No cartoon found yet. Titles in " +
                                    "server folders named Cartoon, " +
                                    "Animation appear here."
                            else ->
                                "Nothing here for this category yet."
                        },
                        color = TextMuted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
            }
            // v0.7.45: grid rows are real LazyColumn rows.
            // The old nested LazyVerticalGrid had a fixed
            // height (rows * 196dp) smaller than a real card
            // (poster 2:3 + title + meta), so top/bottom
            // posters were cut. Rows now size naturally:
            // poster fixed 2:3, title always 2 lines, meta
            // 1 line -- every card equal, nothing clipped.
            items(
                gridRows,
                // Whole-row identity: keying only on the first
                // title made rows reshuffle/recompose wrongly
                // when the order shifted by one.
                key = { row -> row.joinToString("|") { it.key } },
                contentType = { "posterRow" }
            ) { rowTitles ->
                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(bottom = 14.dp)
                ) {
                    rowTitles.forEach { title ->
                        key(title.key) {
                        PosterCard(
                            repository = repository,
                            entry = title.entry,
                            line = listOfNotNull(
                                title.yearLabel,
                                title.entry.bestQuality
                            ).joinToString(" · "),
                            favorite = title.favorite,
                            watched = title.watched,
                            onLongPress = {
                                repository.setFavorite(
                                    title.entry, !title.favorite
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) { openTitle(title) }
                        }
                    }
                    repeat(posterColumns - rowTitles.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
            item {
                if (shown.size > gridItems.size) {
                    Text(
                        "Showing ${gridItems.size} of " +
                            "${shown.size}. Keep scrolling " +
                            "for more, or search.",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

// ---------------------------------------------------------------------
// Detail (movie / episode) and series
// ---------------------------------------------------------------------

@Composable
fun DetailScreen(
    repository: Repository,
    entry: MediaEntry,
    onBack: () -> Unit,
    onPlay: (MediaEntry, Source?) -> Unit,
    onDownload: (MediaEntry, Source) -> Unit
) {
    val qualityMode by repository.qualityMode.collectAsState()
    val downloads by repository.downloads.collectAsState()
    val orderedSources = remember(entry, qualityMode) {
        val order = SourceOrdering.ordered(
            entry.sources.map { it.candidate() }, qualityMode
        ).map { it.sourceId }
        order.mapNotNull { id -> entry.sources.firstOrNull { it.id == id } }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 300.dp)
        ) {
            PosterImage(
                repository = repository,
                entry = entry,
                modifier = Modifier.matchParentSize(),
                showInitial = false
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.18f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.82f)
                            )
                        )
                    )
            )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 300.dp)
                .padding(18.dp)
        ) {
            Text(
                "‹",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color.Black.copy(alpha = 0.4f))
                    .pressScale(onBack)
                    .padding(horizontal = 13.dp, vertical = 5.dp)
            )
            Spacer(Modifier.height(148.dp))
            Column {
                Text(
                    entry.displayTitle,
                    color = Color.White,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 30.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    entry.subtitleLine +
                        " · ${entry.sources.size} source(s)" +
                        if (entry.hasSubtitle) " · Subtitle available" else "",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 7.dp)
                )
            }
        }
        }
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PrimaryButton("▶  Play", Modifier.weight(1f).height(46.dp)) {
                onPlay(entry, orderedSources.firstOrNull())
            }
            val downloadState = orderedSources.firstOrNull()?.let { src ->
                downloads.firstOrNull { it.sourceId == src.id }
            }
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(
                        if (downloadState == null) SurfaceRaised
                        else Emerald.copy(alpha = 0.22f)
                    )
                    .border(
                        1.dp,
                        if (downloadState == null) GlassEdge else Emerald,
                        CircleShape
                    )
                    .pressScale {
                        orderedSources.firstOrNull()?.let { onDownload(entry, it) }
                    },
                contentAlignment = Alignment.Center
            ) {
                AppIconView(
                    if (downloadState?.status ==
                        DownloadStatus.COMPLETED
                    ) {
                        AppIcon.CHECK
                    } else {
                        AppIcon.DOWNLOAD
                    },
                    if (downloadState == null) TextPrimary else Emerald,
                    size = 22.dp
                )
            }
        }
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Chip(
                if (entry.favorite) "✓ Watch later"
                else "+ Watch later",
                entry.favorite
            ) {
                repository.setFavorite(entry, !entry.favorite)
            }
            Chip(
                if (entry.watched) "✓ Watched" else "Mark watched",
                entry.watched
            ) {
                repository.setWatched(entry, !entry.watched)
            }
        }
        // Quality & Source (restored v0.7.105 at user
        // direction, as before v0.7.87 removed it): every
        // source best-first, tap a row to play that source,
        // circular-outline download per source. The first
        // row is the Play button's default source. Player
        // More -> Quality keeps the same list in playback.
        if (orderedSources.isNotEmpty()) {
            Text(
                "Quality & Source",
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(
                    start = 16.dp, end = 16.dp, top = 22.dp, bottom = 10.dp
                )
            )
            orderedSources.forEachIndexed { index, source ->
                val sourceDownload = downloads.firstOrNull {
                    it.sourceId == source.id
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 9.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .glassCard(RoundedCornerShape(16.dp))
                        .pressScale { onPlay(entry, source) }
                        .padding(horizontal = 13.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement =
                                Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                source.quality,
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (index == 0) {
                                Text(
                                    "Default",
                                    color = EmeraldBright,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(
                                            Emerald.copy(alpha = 0.22f)
                                        )
                                        .border(
                                            1.dp, Emerald,
                                            RoundedCornerShape(99.dp)
                                        )
                                        .padding(
                                            horizontal = 8.dp,
                                            vertical = 2.dp
                                        )
                                )
                            }
                        }
                        Text(
                            "${source.serverName} · " +
                                formatBytes(source.sizeBytes),
                            color = TextMuted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                if (sourceDownload == null) {
                                    SurfaceRaised
                                } else {
                                    Emerald.copy(alpha = 0.22f)
                                }
                            )
                            .border(
                                1.dp,
                                if (sourceDownload == null) {
                                    GlassEdge
                                } else {
                                    Emerald
                                },
                                CircleShape
                            )
                            .pressScale { onDownload(entry, source) },
                        contentAlignment = Alignment.Center
                    ) {
                        AppIconView(
                            if (sourceDownload?.status ==
                                DownloadStatus.COMPLETED
                            ) {
                                AppIcon.CHECK
                            } else {
                                AppIcon.DOWNLOAD
                            },
                            if (sourceDownload == null) {
                                TextPrimary
                            } else {
                                Emerald
                            },
                            size = 18.dp
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun SeriesScreen(
    repository: Repository,
    title: String,
    episodes: List<MediaEntry>,
    onBack: () -> Unit,
    onOpenEpisode: (MediaEntry) -> Unit,
    onPlay: (MediaEntry, Source?) -> Unit,
    onDownload: (MediaEntry, Source) -> Unit = { _, _ -> }
) {
    // Header counts and season chips come from this one list, so
    // they can never disagree; seasons with no playable episode
    // are neither counted nor chipped.
    val seasons = remember(episodes) { LibraryLogic.seasonsOf(episodes) }
    val seasonNumbers = seasons.map { it.first }
    var selectedSeason by remember(seasonNumbers) {
        mutableStateOf(seasonNumbers.firstOrNull() ?: 1)
    }
    val effectiveSeason = if (selectedSeason in seasonNumbers) {
        selectedSeason
    } else {
        seasonNumbers.firstOrNull() ?: 1
    }
    val shown = seasons.firstOrNull { it.first == effectiveSeason }
        ?.second.orEmpty()
    val downloads by repository.downloads.collectAsState()
    val episodeCount = seasons.sumOf { it.second.size }
    val allSources = seasons.flatMap { (_, list) ->
        list.flatMap { it.sources }
    }
    val qualitySummary = allSources.groupBy { it.quality }
        .entries
        .sortedByDescending { (_, list) -> list.maxOf { it.qualityRank } }
        .joinToString(" / ") { it.key }
    val yearLabel = com.wistream.app.data.formatYearLabel(
        episodes.mapNotNull { it.year }.minOrNull(),
        episodes.mapNotNull { it.yearEnd }.maxOrNull(),
        episodes.any { it.yearOngoing }
    )
    val headerLine = listOfNotNull(
        yearLabel,
        "Series",
        if (seasons.size == 1) "1 season" else "${seasons.size} seasons",
        if (episodeCount == 1) "1 episode" else "$episodeCount episodes",
        qualitySummary.ifBlank { null },
        "${allSources.size} source(s)"
    ).joinToString(" · ")

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 270.dp)
        ) {
            episodes.firstOrNull()?.let { representative ->
                PosterImage(
                    repository = repository,
                    entry = representative,
                    modifier = Modifier.matchParentSize(),
                    showInitial = false
                )
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.18f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.82f)
                            )
                        )
                    )
            )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 270.dp)
                .padding(18.dp)
        ) {
            Text(
                "‹",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color.Black.copy(alpha = 0.4f))
                    .pressScale(onBack)
                    .padding(horizontal = 13.dp, vertical = 5.dp)
            )
            Spacer(Modifier.height(128.dp))
            Column {
                Text(
                    title,
                    color = Color.White,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    headerLine,
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
        }
        Row(
            modifier = Modifier.padding(
                start = 16.dp, end = 16.dp, top = 14.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val seriesFavorite = episodes.any { it.favorite }
            val seriesWatched = episodes.isNotEmpty() &&
                episodes.all { it.watched }
            Chip(
                if (seriesFavorite) "✓ Watch later"
                else "+ Watch later",
                seriesFavorite
            ) {
                episodes.firstOrNull()?.let {
                    repository.setFavorite(it, !seriesFavorite)
                }
            }
            Chip(
                if (seriesWatched) "✓ Watched" else "Mark all watched",
                seriesWatched
            ) {
                episodes.firstOrNull()?.seriesKey?.let { key ->
                    repository.setSeriesWatched(key, !seriesWatched)
                }
            }
        }
        // All season chips wrap onto as many rows as needed, so
        // every season is visible without sideways scrolling.
        FlowRow(
            modifier = Modifier.padding(
                start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            seasons.forEach { (season, seasonEpisodes) ->
                Chip(
                    "Season $season \u00b7 ${seasonEpisodes.size}",
                    season == effectiveSeason
                ) {
                    selectedSeason = season
                }
            }
        }
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            item { Spacer(Modifier.height(9.dp)) }
            items(shown, key = { it.id }) { episode ->
                val bestSize = episode.sources.maxOfOrNull { it.sizeBytes }
                    ?: 0L
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 9.dp)
                ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(watchedAlpha(episode.watched))
                        .clip(RoundedCornerShape(16.dp))
                        .glassCard(RoundedCornerShape(16.dp))
                        .combinedClickable(
                            interactionSource = remember {
                                MutableInteractionSource()
                            },
                            indication = null,
                            onClick = { onOpenEpisode(episode) },
                            onLongClick = {
                                repository.setWatched(
                                    episode, !episode.watched
                                )
                            }
                        )
                        .padding(horizontal = 13.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Episode ${episode.episode ?: "?"}" +
                                (episode.episodeTitle?.let {
                                    " · $it"
                                } ?: ""),
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            textDecoration = if (episode.watched) {
                                TextDecoration.LineThrough
                            } else {
                                TextDecoration.None
                            },
                            maxLines = 2,
                            overflow = androidx.compose.ui.text
                                .style.TextOverflow.Ellipsis
                        )
                        Text(
                            "${episode.qualitySummary} · " +
                                "${episode.sources.size} source(s)" +
                                if (bestSize > 0) {
                                    " · ${formatBytes(bestSize)}"
                                } else {
                                    ""
                                } +
                                if (episode.hasSubtitle) " · Subtitle" else "",
                            color = TextMuted,
                            fontSize = 11.5.sp,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    val episodeDownload = episode.sources
                        .maxByOrNull { it.qualityRank }
                        ?.let { src ->
                            downloads.firstOrNull {
                                it.sourceId == src.id
                            }
                        }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                if (episodeDownload == null) {
                                    SurfaceRaised
                                } else {
                                    Emerald.copy(alpha = 0.22f)
                                }
                            )
                            .border(
                                1.dp,
                                if (episodeDownload == null) {
                                    GlassEdge
                                } else {
                                    Emerald
                                },
                                CircleShape
                            )
                            .pressScale {
                                episode.sources
                                    .maxByOrNull { it.qualityRank }
                                    ?.let { onDownload(episode, it) }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        AppIconView(
                            if (episodeDownload?.status ==
                                DownloadStatus.COMPLETED
                            ) {
                                AppIcon.CHECK
                            } else {
                                AppIcon.DOWNLOAD
                            },
                            if (episodeDownload == null) {
                                TextPrimary
                            } else {
                                Emerald
                            },
                            size = 18.dp
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(Emerald)
                            .pressScale { onPlay(episode, null) },
                        contentAlignment = Alignment.Center
                    ) {
                        PlayTriangle(Modifier.size(18.dp))
                    }
                }
                // Watched sits on the card's top-left corner as
                // a small pill, clear of the title and buttons.
                if (episode.watched) {
                    WatchedCornerBadge(
                        Modifier
                            .align(Alignment.TopStart)
                            .offset(x = 10.dp, y = (-8).dp)
                    )
                }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

// ---------------------------------------------------------------------
// More (Servers + Settings)
// ---------------------------------------------------------------------

/**
 * sections in one scroll. Header always shows the summary, so a
 * collapsed Servers section still says how many servers/titles
 * there are. Expanded state is persisted in the repository.
 */
// ---------------------------------------------------------------------
// Settings (user design v0.4.0): hub page with Servers / Video
// settings / About, each its own page.
// Every pre-existing setting maps to one of these pages:
//   Servers page  - server list/actions, auto-scan, thumbnails
//                   (+ cache clear), rescan, clear history,
//                   clear library index
//   Video page    - autoplay, resume, quality, speed, subtitle
//                   size, PiP, gestures, background play, aspect
//   About page    - logo, name, version, notes
// ---------------------------------------------------------------------

enum class SettingsPage { ACCOUNT, APPEARANCE, SERVERS, VIDEO, ABOUT }

@Composable
private fun SettingsHubRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .glassCard(RoundedCornerShape(14.dp))
            .pressScale(onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                subtitle,
                color = TextMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Text(
            "›",
            color = Accent,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceCard(repository: Repository) {
    val selected by repository.themeColour.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .glassCard(RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            "Appearance",
            color = TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Theme colour · ${selected.label}",
            color = TextMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ThemeColour.entries.forEach { colour ->
                val palette = themePalette(colour)
                val isSelected = colour == selected
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(palette.deep)
                        .border(
                            if (isSelected) 2.5.dp else 1.dp,
                            if (isSelected) Color.White
                            else palette.bright.copy(alpha = 0.5f),
                            CircleShape
                        )
                        .pressScale {
                            repository.setThemeColour(colour)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Text(
                            "✓",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsHubScreen(
    repository: Repository,
    onOpenPage: (SettingsPage) -> Unit,
    onBack: () -> Unit = {}
) {
    val servers by repository.servers.collectAsState()
    val cloudStatus by repository.cloud.status.collectAsState()
    val themeColour by repository.themeColour.collectAsState()
    val connected = servers.count {
        it.status == ServerStatus.CONNECTED ||
            it.status == ServerStatus.SCANNING
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Spacer(Modifier.height(20.dp))
        BackHeader("Settings", onBack)
        Spacer(Modifier.height(14.dp))
        SettingsHubRow(
            title = "Account & cloud backup",
            subtitle = when {
                !cloudStatus.configured -> "Cloud backup"
                cloudStatus.user == null -> "Not signed in"
                else -> cloudStatus.user!!.email
            }
        ) { onOpenPage(SettingsPage.ACCOUNT) }
        SettingsHubRow(
            title = "Appearance",
            subtitle = "Theme colour · ${themeColour.label}"
        ) { onOpenPage(SettingsPage.APPEARANCE) }
        SettingsHubRow(
            title = "Servers",
            subtitle = when {
                servers.isEmpty() -> "No server yet · add, scan, import"
                connected > 0 ->
                    "$connected connected · add, scan, import"
                else -> "${servers.size} saved · add, scan, import"
            }
        ) { onOpenPage(SettingsPage.SERVERS) }
        SettingsHubRow(
            title = "Video settings",
            subtitle = "Playback, quality, subtitle, gestures"
        ) { onOpenPage(SettingsPage.VIDEO) }
        SettingsHubRow(
            title = "About",
            subtitle = "App info"
        ) { onOpenPage(SettingsPage.ABOUT) }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun AccountSettingsScreen(
    repository: Repository,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Spacer(Modifier.height(20.dp))
        BackHeader("Account & cloud backup", onBack)
        Spacer(Modifier.height(14.dp))
        AccountSection(repository.cloud)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun AppearanceSettingsScreen(
    repository: Repository,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Spacer(Modifier.height(20.dp))
        BackHeader("Appearance", onBack)
        Spacer(Modifier.height(14.dp))
        AppearanceCard(repository)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun ServersScreen(
    repository: Repository,
    onBack: () -> Unit,
    onAddServer: () -> Unit,
    onEditServer: (Server) -> Unit,
    onImport: () -> Unit
) {
    val servers by repository.servers.collectAsState()
    val library by repository.library.collectAsState()
    val progress by repository.scanProgress.collectAsState()
    val scanQueue by repository.scanQueueIds.collectAsState()
    val pausedScans by repository.pausedScanIds.collectAsState()
    val runningScans by repository.runningScanIds.collectAsState()
    val discovery by repository.discoveryProgress.collectAsState()
    val autoScan by repository.autoScan.collectAsState()
    val thumbnailsEnabled by repository.thumbnailsEnabled.collectAsState()
    var removeTarget by remember { mutableStateOf<Server?>(null) }
    var confirmClearIndex by remember { mutableStateOf(false) }
    var confirmClearHistory by remember { mutableStateOf(false) }
    var thumbnailCacheBytes by remember { mutableStateOf<Long?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        thumbnailCacheBytes = repository.thumbnailCacheSize()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(20.dp))
        BackHeader("Servers", onBack)
        // Top content padding: the first card used to sit flush
        // against (and clip under) the header when scrolled.
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp)
        ) {
            item {
                discovery?.let { text ->
                    Text(
                        text,
                        color = AmberWarn,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 12.dp)
                ) {
                    Chip("Scan Wi-Fi", false) {
                        repository.discoverLan()
                    }
                    Chip("Rescan all", false) {
                        // Full job: rescan saved servers and
                        // search this Wi-Fi again.
                        repository.autoScanAll()
                    }
                    Chip("Import list", false, onImport)
                }
                Spacer(Modifier.height(14.dp))
                if (servers.isEmpty()) {
                    EmptyState(
                        title = "No servers yet",
                        body = "Add your ISP FTP or HTTP file " +
                            "server once, or import a list of " +
                            "servers you collected and the app " +
                            "will check which ones work. After " +
                            "that it reconnects and rescans " +
                            "automatically.",
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            items(servers, key = { it.id }) { server ->
                ServerCard(
                    server = server,
                    progressText = progress[server.id],
                    queuePosition = scanQueue.indexOf(server.id) + 1,
                    onRescan = { repository.scanServer(server.id) },
                    scanPaused = server.id in pausedScans,
                    scanRunning = server.id in runningScans,
                    onPauseScan = { repository.pauseScan(server.id) },
                    onResumeScan = { repository.resumeScan(server.id) },
                    onCancelScan = { repository.cancelScan(server.id) },
                    onEdit = { onEditServer(server) },
                    onRemove = { removeTarget = server }
                )
            }
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = Sizes.ButtonHeight)
                        .clip(RoundedCornerShape(99.dp))
                        .background(Emerald)
                        .border(
                            1.dp,
                            EmeraldBright.copy(alpha = 0.45f),
                            RoundedCornerShape(99.dp)
                        )
                        .pressScale(onAddServer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "+ Add server manually",
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.5.sp
                    )
                }
                Text(
                    "Server settings",
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 20.dp, bottom = 8.dp)
                )
                // Single rows, no expand/collapse: each setting
                // is one card with everything inside it.
                SettingsToggleRow(
                    title = "Auto-scan",
                    body = "Auto-rescan servers on app open. " +
                        "Reconnect saved servers, verify " +
                        "unchanged files fast and add only " +
                        "what is new; also looks for FTP " +
                        "servers on this Wi-Fi.",
                    checked = autoScan ?: false,
                    onCheckedChange = {
                        repository.setAutoScan(it)
                    }
                )
                SettingsCombinedCard(
                    title = "Thumbnails",
                    body = "Poster image from the title " +
                        "folder on the server only. Titles " +
                        "without a poster keep the letter " +
                        "placeholder. Loaded only for titles " +
                        "on screen and cached on the phone.",
                    checked = thumbnailsEnabled ?: true,
                    onCheckedChange = {
                        repository.setThumbnailsEnabled(it)
                    }
                ) {
                    SettingsInnerRow(
                        title = "Thumbnail cache",
                        body = thumbnailCacheBytes?.let {
                            "${formatBytes(it)} stored on " +
                                "this phone."
                        } ?: "Checking cache size..."
                    ) {
                        Chip("Clear cache", false) {
                            scope.launch {
                                repository.clearThumbnailCache()
                                thumbnailCacheBytes =
                                    repository.thumbnailCacheSize()
                            }
                        }
                    }
                }
                SettingsCombinedCard(
                    title = "Library",
                    body = null,
                    checked = null,
                    onCheckedChange = null
                ) {
                    SettingsInnerRow(
                        title = "Clear watch history",
                        body = "Remove Continue Watching " +
                            "positions. Downloads and watch " +
                            "later stay."
                    ) {
                        Chip("Clear", false) {
                            confirmClearHistory = true
                        }
                    }
                    SettingsInnerRow(
                        title = "Clear library index",
                        body = "Forget scanned movies, series, " +
                            "watch later and watch history. " +
                            "Servers and downloads stay."
                    ) {
                        Chip("Clear", false) {
                            confirmClearIndex = true
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    removeTarget?.let { server ->
        // Warning first, never immediate delete: real counts
        // of what leaves the app with this server (v0.6.4).
        val summary = remember(library, server.id) {
            LibraryLogic.serverRemovalSummary(library, server.id)
        }
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("Remove server?") },
            text = { Text(summary.message()) },
            confirmButton = {
                TextButton(onClick = {
                    repository.deleteServer(server.id)
                    removeTarget = null
                }) { Text("Remove", color = RedError) }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }
    if (confirmClearIndex) {
        AlertDialog(
            onDismissRequest = { confirmClearIndex = false },
            title = { Text("Clear library index?") },
            text = {
                Text(
                    "Scanned movies, series and watch history " +
                        "will be removed. Servers stay saved " +
                        "and can rescan."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    repository.clearIndex()
                    confirmClearIndex = false
                }) { Text("Clear", color = RedError) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearIndex = false }) {
                    Text("Cancel")
                }
            }
        )
    }
    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            title = { Text("Clear watch history?") },
            text = { Text("Continue Watching will be emptied.") },
            confirmButton = {
                TextButton(onClick = {
                    repository.clearHistory()
                    confirmClearHistory = false
                }) { Text("Clear", color = RedError) }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmClearHistory = false
                }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun VideoSettingsScreen(
    repository: Repository,
    onBack: () -> Unit
) {
    val autoplayNext by repository.autoplayNext.collectAsState()
    val resumePlayback by repository.resumePlayback.collectAsState()
    val qualityMode by repository.qualityMode.collectAsState()
    val defaultSpeed by repository.defaultSpeed.collectAsState()
    val subtitleSize by repository.subtitleSize.collectAsState()
    val pipEnabled by repository.pipEnabled.collectAsState()
    val gesturesEnabled by repository.gesturesEnabled.collectAsState()
    val aspectMode by repository.aspectMode.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Spacer(Modifier.height(20.dp))
        BackHeader("Video settings", onBack)
        Spacer(Modifier.height(14.dp))
        SettingsToggleRow(
            title = "Autoplay next episode",
            body = "Start next when one ends",
            checked = autoplayNext,
            onCheckedChange = { repository.setAutoplayNext(it) }
        )
        SettingsToggleRow(
            title = "Resume playback",
            body = "Continue where you stopped",
            checked = resumePlayback,
            onCheckedChange = { repository.setResumePlayback(it) }
        )
        SettingsChoiceRow(
            title = "Default quality",
            body = "Source picked first",
            value = when (qualityMode) {
                QualityMode.AUTO -> "Auto"
                QualityMode.HIGHEST -> "Highest"
                QualityMode.LOWEST -> "Lowest"
            }
        ) {
            Chip("Auto", qualityMode == QualityMode.AUTO) {
                repository.setQualityMode(QualityMode.AUTO)
            }
            Chip("Highest", qualityMode == QualityMode.HIGHEST) {
                repository.setQualityMode(QualityMode.HIGHEST)
            }
            Chip("Lowest", qualityMode == QualityMode.LOWEST) {
                repository.setQualityMode(QualityMode.LOWEST)
            }
        }
        SettingsChoiceRow(
            title = "Playback speed",
            body = "Starting speed",
            value = "${defaultSpeed}x"
        ) {
            Repository.SPEEDS.forEach { speed ->
                Chip("${speed}x", defaultSpeed == speed) {
                    repository.setDefaultSpeed(speed)
                }
            }
        }
        SettingsChoiceRow(
            title = "Subtitle size",
            body = "Text size in player",
            value = when (subtitleSize) {
                SubtitleSize.SMALL -> "Small"
                SubtitleSize.MEDIUM -> "Medium"
                SubtitleSize.LARGE -> "Large"
            }
        ) {
            Chip("Small", subtitleSize == SubtitleSize.SMALL) {
                repository.setSubtitleSize(SubtitleSize.SMALL)
            }
            Chip("Medium", subtitleSize == SubtitleSize.MEDIUM) {
                repository.setSubtitleSize(SubtitleSize.MEDIUM)
            }
            Chip("Large", subtitleSize == SubtitleSize.LARGE) {
                repository.setSubtitleSize(SubtitleSize.LARGE)
            }
        }
        SettingsToggleRow(
            title = "Picture-in-picture",
            body = "Floating window on Home",
            checked = pipEnabled,
            onCheckedChange = { repository.setPipEnabled(it) }
        )
        SettingsToggleRow(
            title = "Player gestures",
            body = "Seek, brightness, volume, 2x",
            checked = gesturesEnabled,
            onCheckedChange = { repository.setGesturesEnabled(it) }
        )
        SettingsChoiceRow(
            title = "Default aspect",
            body = "Fit, Fill or Zoom",
            value = aspectMode.label
        ) {
            Chip("Fit", aspectMode == AspectMode.FIT) {
                repository.setAspectMode(AspectMode.FIT)
            }
            Chip("Fill", aspectMode == AspectMode.FILL) {
                repository.setAspectMode(AspectMode.FILL)
            }
            Chip("Zoom", aspectMode == AspectMode.ZOOM) {
                repository.setAspectMode(AspectMode.ZOOM)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val crashContext =
        androidx.compose.ui.platform.LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Spacer(Modifier.height(20.dp))
        BackHeader("About", onBack)
        Spacer(Modifier.height(18.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            LogoMark(84)
            WiStreamName(24.sp, Modifier.padding(top = 12.dp))
            Text(
                "Version 1.0.7",
                color = TextMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Spacer(Modifier.height(18.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .glassCard(RoundedCornerShape(14.dp))
                .padding(14.dp)
        ) {
            Text(
                "Network movie player for your own servers. " +
                    "This version speaks FTP and HTTP/HTTPS " +
                    "directory servers, and can import a server " +
                    "list you paste. Quality choices appear only " +
                    "when the server holds separate files. " +
                    "Rescans verify unchanged files by path and " +
                    "size and only add what is new. Playback " +
                    "uses the phone's hardware decoder first. " +
                    "Containers or normal codecs/profiles the " +
                    "phone cannot decode (RM/RMVB, WMV/ASF, " +
                    "AVI, FLV, VOB, OGV, Hi10P, ProRes, " +
                    "TrueHD...) use a small bundled FFmpeg " +
                    "demuxer/decoder as fallback. Dolby " +
                    "Vision and very heavy files may still " +
                    "not play smoothly. FFmpeg is licensed " +
                    "under the " +
                    "LGPL; its source is at ffmpeg.org. " +
                    "Formats no decoder can handle will say " +
                    "so instead of playing. Network Stream " +
                    "(the link icon " +
                    "in Downloads) plays direct links, HLS, " +
                    "DASH, FTP files and RTSP.",
                color = TextMuted,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "Privacy policy",
            color = Accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .padding(horizontal = 14.dp)
                .pressScale {
                    runCatching {
                        crashContext.startActivity(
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
        // Last-crash trace (only present after a force
        // close) so it can be screenshotted and sent.
        val crashText = androidx.compose.runtime.remember {
            runCatching {
                val file = java.io.File(
                    crashContext.filesDir, "last_crash.txt"
                )
                if (file.exists()) {
                    file.readText().take(3000)
                } else {
                    null
                }
            }.getOrNull()
        }
        if (crashText != null) {
            Spacer(Modifier.height(18.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .glassCard(RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Text(
                    "Last crash (screenshot this and send it)",
                    color = TextMuted,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    crashText,
                    color = TextMuted,
                    fontSize = 10.sp,
                    lineHeight = 13.sp
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerCard(
    server: Server,
    progressText: String?,
    /** 1-based place in the scan queue; 0 = not queued. */
    queuePosition: Int = 0,
    onRescan: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    scanPaused: Boolean = false,
    scanRunning: Boolean = false,
    onPauseScan: () -> Unit = {},
    onResumeScan: () -> Unit = {},
    onCancelScan: () -> Unit = {}
) {
    val queued = queuePosition > 0
    val dotColor = when {
        queued -> AmberWarn
        else -> when (server.status) {
            ServerStatus.CONNECTED -> GreenOk
            ServerStatus.SCANNING -> AmberWarn
            ServerStatus.ERROR -> RedError
            ServerStatus.UNKNOWN -> TextMuted
        }
    }
    val lastScan = if (server.lastScanAt > 0) {
        SimpleDateFormat("d MMM, h:mm a", Locale.US).format(Date(server.lastScanAt))
    } else "never"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 11.dp)
            .clip(RoundedCornerShape(18.dp))
            .glassCard(RoundedCornerShape(18.dp))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                server.name,
                color = TextPrimary,
                fontSize = 14.sp,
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
                    server.protocol.label,
                    color = AccentSoft,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    scanPaused -> "Paused"
                    queued -> "Queued · #$queuePosition"
                    else -> when (server.status) {
                        ServerStatus.CONNECTED -> "Connected"
                        ServerStatus.SCANNING -> "Scanning"
                        ServerStatus.ERROR -> "Error"
                        ServerStatus.UNKNOWN -> "Not scanned"
                    }
                },
                color = dotColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
        Text(
            server.displayAddress +
                if (server.autoDiscovered) " · found on Wi-Fi" else "",
            color = TextMuted,
            fontSize = 11.5.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 5.dp)
        )
        // While scanning, the live progress line below replaces
        // these counts; showing the old "0 movies · last scan
        // never" beside it made a running scan look stuck at zero.
        if (queued || server.status != ServerStatus.SCANNING) {
            Text(
                "${server.movieCount} movies · " +
                    "${server.seriesCount} series · " +
                    "last scan $lastScan",
                color = TextMuted,
                fontSize = 11.5.sp,
                modifier = Modifier.padding(top = 3.dp)
            )
        }
        if ((queued || scanPaused ||
                server.status == ServerStatus.SCANNING) &&
            progressText != null
        ) {
            Text(
                progressText,
                color = if (queued) AmberWarn else AccentSoft,
                fontSize = 11.5.sp,
                modifier = Modifier.padding(top = 5.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        // Errors in red; an incomplete-scan note on a connected
        // server in amber, so a partial index is never silent.
        if (!queued && server.status != ServerStatus.SCANNING &&
            server.lastError.isNotBlank()
        ) {
            Text(
                server.lastError,
                color = if (server.status == ServerStatus.ERROR) {
                    RedError
                } else {
                    AmberWarn
                },
                fontSize = 11.5.sp,
                modifier = Modifier.padding(top = 5.dp)
            )
        }
        FlowRow(
            modifier = Modifier.padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when {
                scanRunning -> {
                    Chip("Pause", false, onPauseScan)
                    Chip("Cancel", false, onCancelScan)
                }
                scanPaused -> {
                    Chip("Resume", true, onResumeScan)
                    Chip("Cancel", false, onCancelScan)
                }
                queued -> Chip("Cancel", false, onCancelScan)
                else -> Chip("Rescan", false, onRescan)
            }
            Chip("Edit", false, onEdit)
            Chip("Remove", false, onRemove)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServerFormScreen(
    repository: Repository,
    existing: Server?,
    onBack: () -> Unit,
    onSaved: () -> Unit
) {
    var protocol by remember {
        mutableStateOf(existing?.protocol ?: ServerProtocol.FTP)
    }
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var host by remember { mutableStateOf(existing?.host ?: "") }
    var port by remember {
        mutableStateOf(
            (existing?.port ?: ServerProtocol.FTP.defaultPort).toString()
        )
    }
    var username by remember { mutableStateOf(existing?.username ?: "") }
    var password by remember { mutableStateOf(existing?.password ?: "") }
    var basePath by remember {
        mutableStateOf(
            ServerPaths.normalizeBasePath(existing?.basePath ?: "/")
        )
    }
    var showPassword by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun selectProtocol(next: ServerProtocol) {
        // Keep a custom port the user typed; only swap a port that
        // is still some protocol's untouched default.
        port = ServerProtocol.portAfterChipSwitch(
            port.toIntOrNull(), next
        ).toString()
        protocol = next
    }

    /**
     * Host field edits. Pasting (or typing) a full URL such as
     * http://host/movies immediately selects the matching protocol
     * chip and default port and strips the scheme into the fields,
     * instead of leaving FTP/21 selected for an HTTP address. A
     * custom port already typed is kept when the URL has no port.
     */
    fun onHostChange(value: String) {
        val trimmed = value.trim()
        val schemeMatch = Regex("(?i)^(ftp|https?)://").find(trimmed)
        if (schemeMatch == null) {
            host = value
            return
        }
        ServerProtocol.fromScheme(schemeMatch.groupValues[1])?.let { pasted ->
            port = ServerProtocol.portAfterChipSwitch(
                port.toIntOrNull(), pasted
            ).toString()
            protocol = pasted
        }
        val parsed = ServerListParser.parseAddress(trimmed, null)
        if (parsed == null) {
            // URL still incomplete; keep the text, chip already set.
            host = value
            return
        }
        protocol = parsed.protocol
        host = parsed.host
        port = if (parsed.explicitPort) {
            parsed.port.toString()
        } else {
            ServerProtocol.portAfterChipSwitch(
                port.toIntOrNull(), parsed.protocol
            ).toString()
        }
        basePath = if (parsed.basePath != "/") {
            parsed.basePath
        } else {
            ServerPaths.normalizeBasePath(basePath)
        }
        if (username.isBlank() && parsed.username.isNotBlank()) {
            username = parsed.username
        }
        if (password.isBlank() && parsed.password.isNotBlank()) {
            password = parsed.password
        }
    }

    fun buildServer(): Server? {
        // Folder is normalized here too, so "/." can never be
        // tested or saved; the field shows the clean value.
        basePath = ServerPaths.normalizeBasePath(basePath)
        val rawHost = host.trim()
        // A pasted full URL fills every field from the address.
        // A bare host with port/path (files.example.com:8080/media)
        // is parsed the same way under the selected protocol.
        val looksLikeAddress = rawHost.contains("://") ||
            rawHost.startsWith("[") ||
            rawHost.contains('/') ||
            (rawHost.contains(':') && rawHost.count { it == ':' } == 1)
        if (looksLikeAddress) {
            val token = if (rawHost.contains("://")) {
                rawHost
            } else {
                "${protocol.scheme}://$rawHost"
            }
            val parsed = ServerListParser.parseAddress(token, null)
                ?: ServerListParser.extract(rawHost).servers.firstOrNull()
                ?: return null
            return Server(
                id = existing?.id ?: 0,
                protocol = parsed.protocol,
                name = name.trim().ifBlank { parsed.name },
                host = parsed.host,
                port = if (parsed.explicitPort) {
                    parsed.port
                } else {
                    ServerProtocol.portAfterChipSwitch(
                        port.toIntOrNull(), parsed.protocol
                    )
                },
                username = username.trim().ifBlank { parsed.username },
                password = password.ifBlank { parsed.password },
                basePath = if (basePath == "/") {
                    parsed.basePath
                } else {
                    basePath
                },
                autoDiscovered = existing?.autoDiscovered ?: false
            )
        }
        val cleanHost = rawHost.lowercase()
        val cleanPort = port.trim().toIntOrNull() ?: return null
        if (cleanHost.isBlank() || cleanHost.contains(' ') ||
            cleanPort !in 1..65535
        ) {
            return null
        }
        return Server(
            id = existing?.id ?: 0,
            protocol = protocol,
            name = name.trim().ifBlank { cleanHost },
            host = cleanHost,
            port = cleanPort,
            username = username.trim(),
            password = password,
            basePath = basePath,
            autoDiscovered = existing?.autoDiscovered ?: false
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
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
                if (existing == null) "Add Server" else "Edit Server",
                color = TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(16.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ServerProtocol.entries.forEach { candidate ->
                Chip(candidate.label, protocol == candidate) {
                    selectProtocol(candidate)
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        FormField("Name", name, { name = it }, "e.g. ISP Server")
        FormField(
            "Host, IP or full URL",
            host, { onHostChange(it) },
            "e.g. http://files.example.com"
        )
        FormField(
            "Port", port, { port = it.filter { c -> c.isDigit() } },
            protocol.defaultPort.toString(),
            KeyboardType.Number
        )
        FormField(
            if (protocol == ServerProtocol.FTP) {
                "Username (blank = anonymous)"
            } else {
                "Username (blank = none)"
            },
            username, { username = it },
            if (protocol == ServerProtocol.FTP) {
                "Leave blank for anonymous"
            } else {
                "Leave blank if not needed"
            }
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password", color = TextMuted) },
            singleLine = true,
            visualTransformation = if (showPassword) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                TextButton(onClick = { showPassword = !showPassword }) {
                    Text(if (showPassword) "Hide" else "Show", color = AccentSoft)
                }
            },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
        )
        FormField("Folder to scan", basePath, { basePath = it }, "/")

        if (protocol.isCleartext) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(AmberWarn.copy(alpha = 0.10f))
                    .border(
                        1.dp,
                        AmberWarn.copy(alpha = 0.35f),
                        RoundedCornerShape(14.dp)
                    )
                    .padding(12.dp)
            ) {
                Text(
                    "Plain ${protocol.label} is not encrypted: the " +
                        "username and password travel as readable text " +
                        "on the network. The password is stored " +
                        "encrypted on this phone and never shown in " +
                        "links. Leave credentials blank when the server " +
                        "allows it.",
                    color = AmberWarn,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }

        testResult?.let { result ->
            Text(
                result,
                color = if (result.startsWith("Connected")) GreenOk else RedError,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 14.dp)
            )
        }

        Spacer(Modifier.height(18.dp))
        SecondaryButton(
            text = if (testing) "Testing..." else "Test Connection",
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val server = buildServer()
                if (server == null) {
                    testResult = "Enter a valid host and port first."
                } else if (!testing) {
                    testing = true
                    testResult = "Testing connection..."
                    scope.launch {
                        val result = repository.testServer(server)
                        testing = false
                        testResult = result.fold(
                            onSuccess = { outcome ->
                                // Adopt the redirect target into the
                                // form, so Save & Scan saves the
                                // address that actually answered.
                                protocol = outcome.server.protocol
                                host = outcome.server.host
                                port = outcome.server.port.toString()
                                basePath = outcome.server.basePath
                                username = outcome.server.username
                                password = outcome.server.password
                                outcome.message
                            },
                            onFailure = { it.message ?: "Connection failed." }
                        )
                    }
                }
            }
        )
        Spacer(Modifier.height(10.dp))
        PrimaryButton("Save & Scan", Modifier.fillMaxWidth()) {
            val server = buildServer()
            if (server == null) {
                testResult = "Enter a valid host and port first."
            } else {
                repository.saveServer(server)
                onSaved()
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun FormField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, color = TextMuted) },
        placeholder = { Text(placeholder, color = TextMuted) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
    )
}

// ---------------------------------------------------------------------
// Downloads
// ---------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
// ---------------------------------------------------------------------
// Collection (user design v0.4.0, was Downloads): folder-grouped
// downloads by Series / Movies / Anime, active download card on
// top, search + network stream (link) icons. Every
// existing download action stays on the file rows.
// ---------------------------------------------------------------------

@Composable
fun CollectionScreen(
    repository: Repository,
    storagePath: String,
    onPlayLocal: (DownloadItem) -> Unit,
    onPause: (DownloadItem) -> Unit,
    onResume: (DownloadItem) -> Unit,
    onCancel: (DownloadItem) -> Unit,
    onDelete: (DownloadItem) -> Unit,
    onOpenSearchDownloads: () -> Unit,
    onPlayStream: (NetworkStream) -> Unit = {},
    onPlayNewStream: (ParsedStream, String, Boolean) -> Unit =
        { _, _, _ -> },
    onDownloadStream: (NetworkStream) -> Unit = {},
    onDownloadNewStream: (ParsedStream, String) -> Unit = { _, _ -> },
    onBack: () -> Unit = {}
) {
    val downloads by repository.downloads.collectAsState()
    val library by repository.library.collectAsState()
    val history by repository.history.collectAsState()
    val liveStates by repository.downloadLive.collectAsState()
    var showStreamSheet by remember { mutableStateOf(false) }
    var deleteTarget by remember {
        mutableStateOf<DownloadItem?>(null)
    }
    var expanded by remember { mutableStateOf<Set<String>>(emptySet()) }
    // Multi-select delete: long-press a folder or file to start.
    var selectMode by remember { mutableStateOf(false) }
    var selectedIds by remember {
        mutableStateOf<Set<Long>>(emptySet())
    }
    var confirmDeleteSelected by remember { mutableStateOf(false) }
    fun exitSelect() {
        selectMode = false
        selectedIds = emptySet()
    }
    fun toggleSelect(id: Long) {
        selectedIds = if (id in selectedIds) {
            selectedIds - id
        } else {
            selectedIds + id
        }
    }
    BackHandler(enabled = selectMode) { exitSelect() }

    val groups = remember(downloads, library) {
        CollectionLogic.group(downloads, library)
    }
    val active = downloads.filter {
        it.status == DownloadStatus.DOWNLOADING
    }
    val folderGroups = remember(groups, active) {
        // Active files show in the top card; their folders still
        // list every file so nothing is hidden.
        groups
    }
    val totalBytes = remember(groups) {
        groups.sumOf { it.totalBytes }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(20.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            HeaderIconButton(
                AppIcon.BACK, "Back", Color.White,
                buttonSize = 38.dp, iconSize = 20.dp,
                onClick = onBack
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Downloads",
                    color = TextPrimary,
                    fontSize = 24.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${groups.size} folder" +
                        (if (groups.size == 1) "" else "s") +
                        " · " +
                        (if (totalBytes > 0) {
                            formatBytes(totalBytes)
                        } else {
                            "0 B"
                        }) + " used",
                    color = TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            HeaderIconButton(
                AppIcon.SEARCH, "Search downloads",
                buttonSize = 38.dp, iconSize = 20.dp,
                onClick = onOpenSearchDownloads
            )
            Spacer(Modifier.width(6.dp))
            HeaderIconButton(
                AppIcon.LINK, "Network stream",
                buttonSize = 38.dp, iconSize = 20.dp
            ) { showStreamSheet = true }
        }
        if (selectMode) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceRaised)
                    .border(1.dp, GlassEdge, RoundedCornerShape(14.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    "${selectedIds.size} selected",
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    selectedIds = if (
                        selectedIds.size == downloads.size
                    ) {
                        emptySet()
                    } else {
                        downloads.map { it.id }.toSet()
                    }
                }) {
                    Text(
                        if (selectedIds.size == downloads.size) {
                            "Clear"
                        } else {
                            "Select all"
                        }
                    )
                }
                TextButton(
                    onClick = { confirmDeleteSelected = true },
                    enabled = selectedIds.isNotEmpty()
                ) {
                    Text(
                        "Delete",
                        color = if (selectedIds.isNotEmpty()) {
                            RedError
                        } else {
                            TextMuted
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
                TextButton(onClick = { exitSelect() }) {
                    Text("Cancel")
                }
            }
            Text(
                "Tap files to select. Long-press a folder " +
                    "to select all its files.",
                color = TextMuted,
                fontSize = 11.5.sp,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        if (showStreamSheet) {
            NetworkStreamSheet(
                repository = repository,
                onDismiss = { showStreamSheet = false },
                onPlayStream = { stream ->
                    showStreamSheet = false
                    onPlayStream(stream)
                },
                onPlayNewStream = { parsed, title, save ->
                    showStreamSheet = false
                    onPlayNewStream(parsed, title, save)
                },
                onDownloadStream = { stream ->
                    showStreamSheet = false
                    onDownloadStream(stream)
                },
                onDownloadNewStream = { parsed, title ->
                    showStreamSheet = false
                    onDownloadNewStream(parsed, title)
                }
            )
        }
        if (downloads.isEmpty()) {
            EmptyState(
                title = "No downloads yet",
                body = "Open any movie and tap the download " +
                    "button, or add a direct link with the " +
                    "link icon above. Downloads keep running " +
                    "in the background and can be paused and " +
                    "resumed.",
                modifier = Modifier.fillMaxWidth()
            )
            return@Column
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            items(active, key = { "active-" + it.id }) { item ->
                val live = liveStates[item.id]
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(SurfaceRaised)
                        .border(1.dp, GlassEdge, RoundedCornerShape(14.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        "Downloading · ${item.title}",
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val percent = (item.progress * 100).toInt()
                    val speedText = if (live != null &&
                        live.bytesPerSec > 0
                    ) {
                        " · ${formatBytes(live.bytesPerSec)}/s"
                    } else {
                        ""
                    }
                    val etaText = live?.etaSeconds?.let {
                        " · ETA " + DownloadLiveState.formatEta(it)
                    } ?: ""
                    val connectionsText =
                        if (live != null && live.connections > 1) {
                            " · ${live.connections} connections"
                        } else {
                            ""
                        }
                    Text(
                        (live?.statusText ?: "$percent%") +
                            speedText + etaText + connectionsText,
                        color = TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    DesignProgressBar(
                        item.progress,
                        Modifier.padding(top = 8.dp)
                    )
                    Row(
                        modifier = Modifier.padding(top = 10.dp),
                        horizontalArrangement =
                            Arrangement.spacedBy(8.dp)
                    ) {
                        Chip("Pause", false) { onPause(item) }
                        Chip("Cancel", false) { onCancel(item) }
                    }
                }
            }
            for ((section, sectionGroups) in
                CollectionLogic.sections(folderGroups)
            ) {
                item(key = "section-" + section.name) {
                    Text(
                        section.label,
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(
                            top = 16.dp, bottom = 8.dp
                        )
                    )
                }
                items(
                    sectionGroups,
                    key = { "group-" + it.key }
                ) { group ->
                    CollectionFolderRow(
                        group = group,
                        expanded = group.key in expanded,
                        library = library,
                        history = history,
                        liveStates = liveStates,
                        onToggle = {
                            expanded = if (group.key in expanded) {
                                expanded - group.key
                            } else {
                                expanded + group.key
                            }
                        },
                        onPlayLocal = onPlayLocal,
                        onPause = onPause,
                        onResume = onResume,
                        onCancel = onCancel,
                        onDelete = { deleteTarget = it },
                        selectMode = selectMode,
                        selectedIds = selectedIds,
                        onToggleSelect = { toggleSelect(it) },
                        onStartSelect = { ids ->
                            selectMode = true
                            selectedIds = selectedIds + ids
                        }
                    )
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
    if (confirmDeleteSelected) {
        val count = selectedIds.size
        val bytes = downloads
            .filter { it.id in selectedIds }
            .sumOf { maxOf(it.totalBytes, it.downloadedBytes) }
        AlertDialog(
            onDismissRequest = { confirmDeleteSelected = false },
            title = { Text("Delete $count download" +
                if (count == 1) "?" else "s?") },
            text = {
                Text(
                    "$count file" + (if (count == 1) "" else "s") +
                        " (" + formatBytes(bytes) + ") will be " +
                        "deleted from this phone. The titles " +
                        "stay in the library and can be " +
                        "downloaded again."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    downloads.filter { it.id in selectedIds }
                        .forEach { item ->
                            if (item.status ==
                                DownloadStatus.DOWNLOADING ||
                                item.status ==
                                DownloadStatus.QUEUED ||
                                item.status == DownloadStatus.PAUSED
                            ) {
                                onCancel(item)
                            }
                            onDelete(item)
                        }
                    confirmDeleteSelected = false
                    exitSelect()
                }) { Text("Delete", color = RedError) }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmDeleteSelected = false }
                ) { Text("Cancel") }
            }
        )
    }
    deleteTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete download?") },
            text = {
                Text(
                    "\"${item.title}\" will be deleted from " +
                        "this phone. The title stays in the " +
                        "library and can be downloaded again."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(item)
                    deleteTarget = null
                }) { Text("Delete", color = RedError) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun CollectionFolderRow(
    group: com.wistream.app.data.CollectionGroup,
    expanded: Boolean,
    library: List<MediaEntry>,
    history: Map<Long, com.wistream.app.data.HistoryEntry>,
    liveStates: Map<Long, DownloadLiveState>,
    onToggle: () -> Unit,
    onPlayLocal: (DownloadItem) -> Unit,
    onPause: (DownloadItem) -> Unit,
    onResume: (DownloadItem) -> Unit,
    onCancel: (DownloadItem) -> Unit,
    onDelete: (DownloadItem) -> Unit,
    selectMode: Boolean = false,
    selectedIds: Set<Long> = emptySet(),
    onToggleSelect: (Long) -> Unit = {},
    onStartSelect: (Set<Long>) -> Unit = {}
) {
    val folderColor = when (group.section) {
        CollectionSection.SERIES -> EmeraldBright
        CollectionSection.MOVIES -> Color(0xFF4A6FA5)
        CollectionSection.ANIME -> Color(0xFF8B7FD0)
    }
    // Compact folder card: header + its files live inside one
    // bordered card, so expanded files clearly belong to it.
    Column(
        modifier = Modifier
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (expanded) {
                    folderColor.copy(alpha = 0.07f)
                } else {
                    Color.Transparent
                }
            )
            .border(
                1.dp,
                if (expanded) {
                    folderColor.copy(alpha = 0.55f)
                } else {
                    Color.Transparent
                },
                RoundedCornerShape(12.dp)
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(RoundedCornerShape(12.dp))
                .glassCard(RoundedCornerShape(12.dp))
                .background(
                    if (expanded) {
                        folderColor.copy(alpha = 0.16f)
                    } else {
                        Color.Transparent
                    }
                )
                .combinedClickable(
                    onClick = {
                        if (selectMode) {
                            val ids = group.items.map { it.id }.toSet()
                            if (ids.all { it in selectedIds }) {
                                ids.forEach { onToggleSelect(it) }
                            } else {
                                onStartSelect(ids)
                            }
                        } else {
                            onToggle()
                        }
                    },
                    onLongClick = {
                        onStartSelect(
                            group.items.map { it.id }.toSet()
                        )
                    }
                )
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FolderGlyph(folderColor, compact = true)
            Spacer(Modifier.width(9.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    group.title,
                    color = TextPrimary,
                    fontSize = 13.5.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    group.detailLine + " · " +
                        formatBytes(group.totalBytes),
                    color = TextMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            if (selectMode) {
                Checkbox(
                    checked = group.items.isNotEmpty() &&
                        group.items.all { it.id in selectedIds },
                    onCheckedChange = {
                        val ids = group.items.map { it.id }.toSet()
                        if (ids.all { id -> id in selectedIds }) {
                            ids.forEach { id -> onToggleSelect(id) }
                        } else {
                            onStartSelect(ids)
                        }
                    },
                    colors = CheckboxDefaults.colors(
                        checkedColor = Emerald,
                        checkmarkColor = Color.White,
                        uncheckedColor = TextMuted
                    )
                )
            }
            AppIconView(
                if (expanded) {
                    AppIcon.CHEVRON_DOWN
                } else {
                    AppIcon.CHEVRON_RIGHT
                },
                if (expanded) folderColor else TextMuted,
                size = 20.dp
            )
        }
        if (expanded) {
            group.items.forEach { item ->
                val entry = library.firstOrNull {
                    it.id == item.mediaId
                }
                val live = liveStates[item.id]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .combinedClickable(
                            onClick = {
                                if (selectMode) {
                                    onToggleSelect(item.id)
                                }
                            },
                            onLongClick = {
                                onStartSelect(setOf(item.id))
                            }
                        )
                        .padding(
                            start = 18.dp, end = 10.dp,
                            top = 5.dp, bottom = 5.dp
                        )
                ) {
                    if (selectMode) {
                        Checkbox(
                            checked = item.id in selectedIds,
                            onCheckedChange = {
                                onToggleSelect(item.id)
                            },
                            colors = CheckboxDefaults.colors(
                                checkedColor = Emerald,
                                checkmarkColor = Color.White,
                                uncheckedColor = TextMuted
                            )
                        )
                    }
                    // Connector line from folder down to file.
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(1.dp))
                            .background(
                                folderColor.copy(alpha = 0.55f)
                            )
                    )
                    Box(
                        modifier = Modifier
                            .padding(top = 9.dp)
                            .width(8.dp)
                            .height(2.dp)
                            .background(
                                folderColor.copy(alpha = 0.55f)
                            )
                    )
                    Spacer(Modifier.width(7.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                CollectionLogic.itemLabel(item, entry),
                                color = TextPrimary,
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            val statusText = when {
                                item.status ==
                                    DownloadStatus.COMPLETED ->
                                    formatBytes(
                                        maxOf(
                                            item.totalBytes,
                                            item.downloadedBytes
                                        )
                                    ) + " · " +
                                        CollectionLogic.watchedLabel(
                                            entry,
                                            history[item.mediaId]
                                        )
                                else ->
                                    (live?.statusText ?: when (
                                        item.status
                                    ) {
                                        DownloadStatus.QUEUED ->
                                            "Queued"
                                        DownloadStatus.DOWNLOADING ->
                                            "Downloading"
                                        DownloadStatus.PAUSED -> "Paused"
                                        DownloadStatus.FAILED -> "Failed"
                                        DownloadStatus.CANCELLED ->
                                            "Cancelled"
                                        DownloadStatus.COMPLETED ->
                                            "Completed"
                                    }) + " · " +
                                        formatBytes(
                                            item.downloadedBytes
                                        ) + " of " +
                                        formatBytes(item.totalBytes)
                            }
                            Text(
                                statusText,
                                color = TextMuted,
                                fontSize = 11.5.sp,
                                lineHeight = 14.sp,
                                modifier = Modifier.padding(top = 1.dp)
                            )
                            if (item.note.isNotBlank()) {
                                Text(
                                    item.note,
                                    color = if (
                                        item.status ==
                                        DownloadStatus.FAILED
                                    ) {
                                        RedError
                                    } else {
                                        TextMuted
                                    },
                                    fontSize = 11.5.sp,
                                    modifier =
                                        Modifier.padding(top = 2.dp)
                                )
                            }
                        }
                        if (item.status == DownloadStatus.COMPLETED) {
                            Chip("Play", false) { onPlayLocal(item) }
                        }
                    }
                    if (item.status == DownloadStatus.DOWNLOADING ||
                        item.status == DownloadStatus.PAUSED ||
                        item.status == DownloadStatus.QUEUED
                    ) {
                        DesignProgressBar(
                            item.progress,
                            Modifier.padding(top = 5.dp)
                        )
                    }
                    FlowRow(
                        modifier = Modifier.padding(top = 6.dp),
                        horizontalArrangement =
                            Arrangement.spacedBy(8.dp),
                        verticalArrangement =
                            Arrangement.spacedBy(8.dp)
                    ) {
                        when (item.status) {
                            DownloadStatus.DOWNLOADING,
                            DownloadStatus.QUEUED -> {
                                Chip("Pause", false) { onPause(item) }
                                Chip("Cancel", false) {
                                    onCancel(item)
                                }
                            }
                            DownloadStatus.PAUSED -> {
                                Chip("Resume", true) {
                                    onResume(item)
                                }
                                Chip("Cancel", false) {
                                    onCancel(item)
                                }
                            }
                            DownloadStatus.COMPLETED -> {
                                Chip("Delete", false) {
                                    onDelete(item)
                                }
                            }
                            DownloadStatus.FAILED,
                            DownloadStatus.CANCELLED -> {
                                Chip("Retry", true) { onResume(item) }
                                Chip("Delete", false) {
                                    onDelete(item)
                                }
                            }
                        }
                    }
                }
                }
            }
        }
    }
}

/** Search within downloaded files only (design screen). */
@Composable
fun SearchDownloadsScreen(
    repository: Repository,
    onBack: () -> Unit,
    onPlayLocal: (DownloadItem) -> Unit
) {
    val downloads by repository.downloads.collectAsState()
    val library by repository.library.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val groups = remember(downloads, library) {
        CollectionLogic.group(downloads, library)
    }
    // Same fuzzy engine as library search, debounced off the
    // main thread.
    val results by produceState(
        initialValue = groups, groups, query
    ) {
        if (query.isNotBlank()) delay(120)
        value = withContext(Dispatchers.Default) {
            CollectionLogic.search(groups, query)
        }
    }
    val fileCount = results.sumOf { it.items.size }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        SearchFieldRow(
            query = query,
            placeholder = "Search downloads",
            onQueryChange = { query = it },
            onBack = onBack,
            onFilter = null,
            onSubmit = {}
        )
        Text(
            "Downloaded files only · $fileCount result" +
                if (fileCount == 1) "" else "s",
            color = TextMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 10.dp, bottom = 10.dp)
        )
        if (results.isEmpty()) {
            Text(
                if (downloads.isEmpty()) {
                    "No downloads yet."
                } else {
                    "No downloaded file matches \"$query\"."
                },
                color = TextMuted,
                fontSize = 13.sp
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            for (group in results) {
                item(key = "sd-group-" + group.key) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .glassCard(RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FolderGlyph(
                            when (group.section) {
                                CollectionSection.SERIES -> EmeraldBright
                                CollectionSection.MOVIES ->
                                    Color(0xFF4A6FA5)
                                CollectionSection.ANIME ->
                                    Color(0xFF8B7FD0)
                            },
                            compact = true
                        )
                        Spacer(Modifier.width(9.dp))
                        Column {
                            Text(
                                group.title,
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "Folder · " + group.detailLine +
                                    " · " +
                                    formatBytes(group.totalBytes),
                                color = TextMuted,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                }
                items(
                    group.items,
                    key = { "sd-item-" + it.id }
                ) { item ->
                    val entry = library.firstOrNull {
                        it.id == item.mediaId
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, bottom = 6.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .glassCard(RoundedCornerShape(12.dp))
                            .pressScale {
                                if (item.status ==
                                    DownloadStatus.COMPLETED
                                ) {
                                    onPlayLocal(item)
                                }
                            }
                            .padding(horizontal = 9.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 36.dp, height = 28.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Emerald),
                            contentAlignment = Alignment.Center
                        ) {
                            PlayTriangle(
                                modifier = Modifier.size(14.dp),
                                color = Color.White
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (entry != null &&
                                    entry.type == MediaType.EPISODE
                                ) {
                                    group.title + " " +
                                        CollectionLogic.itemLabel(
                                            item, entry
                                        )
                                } else {
                                    item.title
                                },
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                formatBytes(
                                    maxOf(
                                        item.totalBytes,
                                        item.downloadedBytes
                                    )
                                ) + " · " + when (item.status) {
                                    DownloadStatus.COMPLETED ->
                                        "downloaded"
                                    DownloadStatus.DOWNLOADING ->
                                        "downloading"
                                    DownloadStatus.PAUSED -> "paused"
                                    DownloadStatus.QUEUED -> "queued"
                                    DownloadStatus.FAILED -> "failed"
                                    DownloadStatus.CANCELLED ->
                                        "cancelled"
                                },
                                color = TextMuted,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                        if (item.status == DownloadStatus.COMPLETED) {
                            Chip("Play", true) { onPlayLocal(item) }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    body: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    SettingsRow(title = title, body = body) {
        Text(
            if (checked) "On" else "Off",
            color = Accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(end = 8.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Emerald
            )
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsChoiceRow(
    title: String,
    body: String,
    value: String = "",
    chips: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .glassCard(RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (value.isNotBlank()) {
                Text(
                    value,
                    color = Accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Text(
            body,
            color = TextMuted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp)
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            chips()
        }
    }
}

@Composable
private fun SettingsRow(
    title: String,
    body: String,
    trailing: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .glassCard(RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                body,
                color = TextMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}

/**
 * One settings card combining a title (with optional On/Off
 * toggle) and inner action rows — no expand/collapse, no
 * chevron. Used by Server settings Thumbnails/Library.
 */
@Composable
private fun SettingsCombinedCard(
    title: String,
    body: String?,
    checked: Boolean?,
    onCheckedChange: ((Boolean) -> Unit)?,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .glassCard(RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                if (body != null) {
                    Text(
                        body,
                        color = TextMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
            if (checked != null && onCheckedChange != null) {
                Spacer(Modifier.width(12.dp))
                Text(
                    if (checked) "On" else "Off",
                    color = Accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Switch(
                    checked = checked,
                    onCheckedChange = onCheckedChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = Emerald
                    )
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 2.dp)
                .height(1.dp)
                .background(OutlineVariantSoft)
        )
        content()
    }
}

/** Action row inside a [SettingsCombinedCard] (no own card). */
@Composable
private fun SettingsInnerRow(
    title: String,
    body: String,
    trailing: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = TextPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                body,
                color = TextMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}

// ---------------------------------------------------------------------
// Search (user design v0.4.0): pill field with filter icon;
// empty state has numbered Recent / Category / Year / Quality /
// Sort sections (no rating — user chose no rating data). The
// advanced filter sheet stays reachable from the filter icon.
// ---------------------------------------------------------------------

/** Back arrow + pill search field (+ optional filter icon). */
@Composable
fun SearchFieldRow(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onFilter: (() -> Unit)?,
    onSubmit: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        HeaderIconButton(AppIcon.BACK, "Back", Color.White, onClick = onBack)
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 52.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(SurfaceRaised)
                .border(1.dp, GlassEdge, RoundedCornerShape(24.dp))
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.foundation.text.BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    color = TextPrimary,
                    fontSize = 14.sp
                ),
                keyboardOptions = KeyboardOptions(
                    imeAction =
                        androidx.compose.ui.text.input.ImeAction.Search
                ),
                keyboardActions =
                    androidx.compose.foundation.text.KeyboardActions(
                        onSearch = { onSubmit() }
                    ),
                cursorBrush = androidx.compose.ui.graphics
                    .SolidColor(Accent),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                placeholder,
                                color = TextMuted,
                                fontSize = 14.sp,
                                maxLines = 1
                            )
                        }
                        inner()
                    }
                }
            )
            if (query.isNotEmpty()) {
                HeaderIconButton(
                    AppIcon.CLOSE, "Clear search", TextMuted
                ) { onQueryChange("") }
            }
            if (onFilter != null) {
                HeaderIconButton(
                    AppIcon.FILTER, "Filters", onClick = onFilter
                )
            }
        }
    }
}

/**

 * Title text with the words the query matched highlighted in
 * accent (exact/prefix/close-typo words only, whole-word spans
 * so nothing can overlap or clip).
 */
@Composable
private fun HighlightedTitle(
    title: String,
    query: String,
    watched: Boolean = false
) {
    val parsed = remember(query) {
        if (query.isBlank()) null else SearchEngine.parseQuery(query)
    }
    val text = remember(title, parsed) {
        if (parsed == null || parsed.tokens.isEmpty()) {
            buildAnnotatedString { append(title) }
        } else {
            buildAnnotatedString {
                val parts = title.split(Regex("(?<=\\s)|(?=\\s)"))
                for (part in parts) {
                    val word = SearchEngine.normalize(part)
                    val matched = word.isNotBlank() &&
                        parsed.stems.indices.any { qi ->
                            val stem = SearchEngine.stem(word)
                            SearchEngine.tokenScore(
                                parsed.stems[qi],
                                parsed.foldedStems[qi],
                                stem,
                                SearchEngine.fold(stem)
                            ) >= 70
                        }
                    if (matched) {
                        withStyle(
                            SpanStyle(
                                color = Accent,
                                fontWeight = FontWeight.ExtraBold
                            )
                        ) { append(part) }
                    } else {
                        append(part)
                    }
                }
            }
        }
    }
    Text(
        text,
        color = TextPrimary,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        textDecoration = if (watched) {
            TextDecoration.LineThrough
        } else {
            TextDecoration.None
        },
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}

/** Poster row used by Search results and Watch later. */
@Composable
fun TitleRow(
    repository: Repository,
    title: com.wistream.app.data.LibraryTitle,
    onClick: () -> Unit,
    highlightQuery: String = "",
    trailing: @Composable () -> Unit = {}
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
    ) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(watchedAlpha(title.watched))
            .clip(RoundedCornerShape(14.dp))
            .glassCard(RoundedCornerShape(14.dp))
            .pressScale(onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(width = 48.dp, height = 72.dp)
                .clip(RoundedCornerShape(8.dp))
        ) {
            PosterImage(
                repository = repository,
                entry = title.entry,
                modifier = Modifier.fillMaxSize()
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            HighlightedTitle(
                title.title, highlightQuery, title.watched
            )
            Text(
                title.detailLine,
                color = TextMuted,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        trailing()
    }
    if (title.watched) {
        WatchedCornerBadge(
            Modifier
                .align(Alignment.TopStart)
                .offset(x = 10.dp, y = (-8).dp),
            compact = true
        )
    }
    }
}

/** Results rendered at once; the count text stays honest. */
private const val SEARCH_DISPLAY_CAP = 200

/** Async search output: ranked results + real-title suggestions. */
private data class SearchUiState(
    val results: List<com.wistream.app.data.LibraryTitle>,
    val suggestions: List<com.wistream.app.data.LibraryTitle>,
    val didYouMean: com.wistream.app.data.LibraryTitle?
)

/**
 * One suggestion row: search icon + the actual library title
 * (matched words highlighted) + year/type. Tap opens the title.
 */
@Composable
private fun SuggestionRow(
    title: com.wistream.app.data.LibraryTitle,
    query: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(watchedAlpha(title.watched))
            .clip(RoundedCornerShape(14.dp))
            .glassCard(RoundedCornerShape(14.dp))
            .pressScale(onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIconView(AppIcon.SEARCH, Accent, size = 20.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            HighlightedTitle(title.title, query, title.watched)
            Text(
                title.detailLine,
                color = TextMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
    if (title.watched) {
        WatchedCornerBadge(
            Modifier
                .align(Alignment.TopStart)
                .offset(x = 10.dp, y = (-8).dp),
            compact = true
        )
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    repository: Repository,
    onBack: () -> Unit,
    onOpenEntry: (MediaEntry) -> Unit,
    onOpenSeries: (String) -> Unit
) {
    val library by repository.library.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var filters by remember { mutableStateOf(LibraryFilters()) }
    var sort by remember { mutableStateOf(LibrarySort.RECENT) }
    var showFilterSheet by remember { mutableStateOf(false) }
    // Sort chips browse the whole library in that order.
    var browseAll by remember { mutableStateOf(false) }

    val titles = remember(library) { LibraryLogic.titles(library) }
    // Fuzzy search runs debounced off the main thread; prepared
    // titles are cached in SearchEngine, so a keystroke over a
    // huge library never re-normalizes or touches the database.
    // The previous result stays visible while the next computes.
    val searchState by produceState(
        initialValue = SearchUiState(
            results = emptyList(),
            suggestions = emptyList(),
            didYouMean = null
        ),
        titles, filters, sort, query
    ) {
        if (query.isNotBlank()) delay(120)
        value = withContext(Dispatchers.Default) {
            if (query.isBlank()) {
                SearchUiState(
                    LibraryLogic.apply(titles, filters, sort, ""),
                    emptyList(), null
                )
            } else {
                // One ranking pass feeds results, suggestions
                // and did-you-mean (no triple scan per keystroke).
                val pool = titles.filter {
                    LibraryLogic.matches(it, filters, "")
                }
                val ranked = SearchEngine.rank(
                    pool, query,
                    titleOf = { it.title },
                    yearOf = { it.year },
                    yearEndOf = { it.yearEnd },
                    addedAtOf = { it.addedAt }
                )
                val found = if (sort == LibrarySort.RECENT) {
                    ranked.map { it.item }
                } else {
                    LibraryLogic.sortTitles(
                        ranked.map { it.item }, sort
                    )
                }
                val sugg = SearchEngine.suggestionsFrom(
                    ranked, titleOf = { it.title }
                ).map { it.item }
                val mean = SearchEngine.didYouMeanFrom(
                    ranked, query, titleOf = { it.title }
                )?.item
                SearchUiState(found, sugg, mean)
            }
        }
    }
    val results = searchState.results
    val suggestions = searchState.suggestions
    val didYouMean = searchState.didYouMean
    val showingResults = query.isNotBlank() ||
        filters.isActive || browseAll

    fun openTitle(title: com.wistream.app.data.LibraryTitle) {
        if (query.isNotBlank()) repository.addRecentSearch(query)
        if (title.isSeries && title.seriesKey != null) {
            onOpenSeries(title.seriesKey)
        } else {
            onOpenEntry(title.entry)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        SearchFieldRow(
            query = query,
            placeholder = "Search movie or series",
            onQueryChange = { query = it },
            onBack = onBack,
            onFilter = { showFilterSheet = true },
            onSubmit = { repository.addRecentSearch(query) }
        )
        if (showFilterSheet) {
            FilterSheet(
                titles = titles,
                filters = filters,
                sort = sort,
                query = query,
                onDismiss = { showFilterSheet = false },
                onApply = { newFilters, newSort ->
                    filters = newFilters
                    sort = newSort
                    showFilterSheet = false
                }
            )
        }
        if (!showingResults) {
            // Clean empty state: search bar + filter icon only.
            // Category/year/quality/sort live in the filter sheet.
            Text(
                "Type a movie or series name to search " +
                    "across all your servers.",
                color = TextMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 18.dp)
            )
        } else {
            // Did-you-mean: typed spelling matched nothing
            // exactly, but a real title is close.
            if (query.isNotBlank() && didYouMean != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .glassCard(RoundedCornerShape(14.dp))
                        .pressScale { query = didYouMean.title }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Did you mean: ",
                        color = TextMuted,
                        fontSize = 13.5.sp,
                        maxLines = 1
                    )
                    Text(
                        didYouMean.title,
                        color = Accent,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Text(
                        "?",
                        color = TextMuted,
                        fontSize = 13.5.sp,
                        maxLines = 1
                    )
                }
            }
            Text(
                if (results.size > SEARCH_DISPLAY_CAP) {
                    "Showing top $SEARCH_DISPLAY_CAP of " +
                        "${results.size} results from all servers"
                } else {
                    "${results.size} result" +
                        (if (results.size == 1) "" else "s") +
                        " from all servers"
                },
                color = TextMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp, bottom = 10.dp)
            )
            if (filters.isActive || browseAll) {
                FlowRow(
                    modifier = Modifier.padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Chip("Clear filters ×", true) {
                        filters = LibraryFilters()
                        browseAll = false
                    }
                }
            }
            if (results.isEmpty()) {
                Text(
                    if (query.isNotBlank()) {
                        "No match for \"$query\". Try a shorter " +
                            "name or another filter. Only titles " +
                            "already scanned from your servers " +
                            "can be found."
                    } else {
                        "Nothing here for this filter yet."
                    },
                    color = TextMuted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                // Real-title suggestions while typing (tap opens
                // the title). Hidden when the typed text already
                // is exactly the only suggestion.
                val showSuggestions = query.isNotBlank() &&
                    suggestions.isNotEmpty() &&
                    !(suggestions.size == 1 &&
                        suggestions.first().title.equals(
                            query.trim(), ignoreCase = true
                        ))
                if (showSuggestions) {
                    item(key = "suggestions-header") {
                        Text(
                            "Suggestions",
                            color = TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(
                                top = 2.dp, bottom = 10.dp
                            )
                        )
                    }
                    items(
                        suggestions,
                        key = { "suggestion-" + it.key }
                    ) { title ->
                        SuggestionRow(title, query) {
                            openTitle(title)
                        }
                    }
                    item(key = "results-header") {
                        Text(
                            "Results",
                            color = TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(
                                top = 8.dp, bottom = 10.dp
                            )
                        )
                    }
                }
                items(
                    results.take(SEARCH_DISPLAY_CAP),
                    key = { it.key }
                ) { title ->
                    TitleRow(
                        repository, title,
                        { openTitle(title) },
                        highlightQuery = query
                    )
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

// ---------------------------------------------------------------------
// Watch later (user design v0.4.0): backed by the existing
// favorites data; detail/series toggle relabelled Watch later.
// ---------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WatchLaterScreen(
    repository: Repository,
    onBack: () -> Unit,
    onOpenEntry: (MediaEntry) -> Unit,
    onOpenSeries: (String) -> Unit,
    onPlay: (MediaEntry) -> Unit
) {
    val library by repository.library.collectAsState()
    var filter by remember { mutableStateOf("All") }
    val saved = remember(library) {
        LibraryLogic.titles(library).filter { it.favorite }
    }
    val shown = saved.filter { title ->
        when (filter) {
            "Movies" -> !title.isSeries
            "Series" -> title.isSeries
            "Anime" -> title.category == MediaCategory.ANIME
            else -> true
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        BackHeader("Watch later", onBack)
        Spacer(Modifier.height(12.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("All", "Movies", "Series", "Anime").forEach {
                option ->
                Chip(option, filter == option) { filter = option }
            }
        }
        Text(
            "${shown.size} saved",
            color = TextMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 12.dp, bottom = 10.dp)
        )
        if (shown.isEmpty()) {
            Text(
                if (saved.isEmpty()) {
                    "Nothing saved yet. Open a movie or series " +
                        "and tap Watch later, or long-press a " +
                        "poster on Home."
                } else {
                    "Nothing saved in this category yet."
                },
                color = TextMuted,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(
                shown, key = { it.key },
                contentType = { "titleRow" }
            ) { title ->
                TitleRow(
                    repository = repository,
                    title = title,
                    onClick = {
                        if (title.isSeries &&
                            title.seriesKey != null
                        ) {
                            onOpenSeries(title.seriesKey)
                        } else {
                            onOpenEntry(title.entry)
                        }
                    }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EmeraldPillButton("Play") {
                            val target = if (title.isSeries) {
                                library
                                    .filter {
                                        it.seriesKey ==
                                            title.seriesKey
                                    }
                                    .sortedWith(
                                        compareBy<MediaEntry> {
                                            it.season ?: 0
                                        }.thenBy { it.episode ?: 0 }
                                    )
                                    .firstOrNull { !it.watched }
                                    ?: title.entry
                            } else {
                                title.entry
                            }
                            onPlay(target)
                        }
                        HeaderIconButton(
                            AppIcon.CLOSE,
                            "Remove ${title.title}",
                            TextMuted
                        ) {
                                if (title.isSeries) {
                                    library
                                        .filter {
                                            it.seriesKey ==
                                                title.seriesKey
                                        }
                                        .forEach {
                                            repository.setFavorite(
                                                it, false
                                            )
                                        }
                                } else {
                                    repository.setFavorite(
                                        title.entry, false
                                    )
                                }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}


// ---------------------------------------------------------------------
// See all pages (v0.7.24): full Continue Watching / Recently added
// ---------------------------------------------------------------------

@Composable
fun ContinueWatchingAllScreen(
    repository: Repository,
    onBack: () -> Unit,
    onResume: (MediaEntry) -> Unit,
    onPlayStream: (NetworkStream) -> Unit,
    onDownloadStream: (NetworkStream) -> Unit
) {
    val library by repository.library.collectAsState()
    val history by repository.history.collectAsState()
    val savedStreams by repository.savedStreams.collectAsState()
    val recentStreams by repository.recentStreams.collectAsState()
    val streams = remember(savedStreams, recentStreams) {
        HomeContinueStreams.merged(savedStreams, recentStreams)
    }
    val items = remember(library, history) {
        library.mapNotNull { entry ->
            val item = history[entry.id] ?: return@mapNotNull null
            val resumable = item.positionMs > 10_000 &&
                (item.durationMs == 0L ||
                    item.positionMs < item.durationMs - 30_000)
            if (resumable) entry to item else null
        }.sortedByDescending { it.second.lastPlayedAt }
    }
    var menuStream by remember { mutableStateOf<NetworkStream?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        BackHeader(
            "Continue Watching", onBack,
            trailing = if (items.isEmpty() && streams.isEmpty()) {
                null
            } else {
                {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(
                                Color(0xFF101A1C).copy(alpha = 0.88f)
                            )
                            .border(
                                1.dp, RedError.copy(alpha = 0.55f),
                                RoundedCornerShape(99.dp)
                            )
                            .pressScale { confirmClear = true }
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "Clear",
                            color = RedError,
                            fontSize = 13.5.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1
                        )
                    }
                }
            }
        )
        Text(
            "${items.size + streams.size} to continue",
            color = TextMuted, fontSize = 12.sp,
            modifier = Modifier.padding(top = 8.dp, bottom = 12.dp)
        )
        if (items.isEmpty() && streams.isEmpty()) {
            Text(
                "Nothing to continue yet. Play a movie or series " +
                    "and it will appear here.",
                color = TextMuted, fontSize = 13.sp, lineHeight = 19.sp
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(
                ResponsiveLogic.continueColumns(
                    androidx.compose.ui.platform.LocalConfiguration
                        .current.screenWidthDp
                )
            ),
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            items(
                items, key = { "cwall-" + it.first.id },
                contentType = { "continueCard" }
            ) {
                (entry, item) ->
                Column(
                    modifier = Modifier.pressScale { onResume(entry) }
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth()
                            .aspectRatio(148f / 84f)
                            .clip(RoundedCornerShape(14.dp))
                    ) {
                        PosterImage(
                            repository = repository, entry = entry,
                            modifier = Modifier.fillMaxSize()
                                .alpha(watchedAlpha(entry.watched)),
                            topAlignedCrop = true
                        )
                        Box(
                            modifier = Modifier.fillMaxSize()
                                .background(bottomScrim())
                        )
                        Text(
                            entry.displayTitle, color = Color.White,
                            fontSize = 13.sp, lineHeight = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                            // v0.7.88: See-all title clean/bright
                            // when watched; badge marks watched.
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(start = 9.dp, end = 9.dp, bottom = 8.dp)
                        )
                        if (entry.watched) {
                            WatchedCornerBadge(
                                Modifier.align(Alignment.TopStart)
                                    .padding(7.dp),
                                compact = true
                            )
                        }
                    }
                    DesignProgressBar(
                        item.progress,
                        Modifier.padding(top = 7.dp)
                            .alpha(watchedAlpha(entry.watched))
                    )
                    Text(
                        if (item.durationMs > 0) {
                            formatDuration(
                                item.durationMs - item.positionMs
                            ) + " left · " + entry.bestQuality
                        } else {
                            "Resume · " + entry.bestQuality
                        },
                        color = TextMuted, fontSize = 11.sp,
                        lineHeight = 16.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                            .padding(top = 5.dp, bottom = 2.dp)
                    )
                }
            }
            items(streams, key = { "cwall-stream-" + it.id }) { stream ->
                StreamCard(
                    stream = stream,
                    onPlay = { onPlayStream(stream) },
                    onLongPress = { menuStream = stream }
                )
            }
        }
    }
    menuStream?.let { stream ->
        StreamMenuDialog(
            repository = repository, stream = stream,
            onDismiss = { menuStream = null },
            onDownload = {
                menuStream = null
                onDownloadStream(stream)
            }
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear watch history?") },
            text = {
                Text(
                    "Continue Watching history and resume " +
                        "positions will be removed. Your library, " +
                        "Watch later and downloads stay."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    repository.clearHistory()
                    confirmClear = false
                }) { Text("Clear", color = RedError) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecentlyAddedAllScreen(
    repository: Repository,
    onBack: () -> Unit,
    onOpenEntry: (MediaEntry) -> Unit,
    onOpenSeries: (String) -> Unit
) {
    val library by repository.library.collectAsState()
    var category by remember { mutableStateOf(HomeCategory.ALL) }
    val titles = remember(library) { LibraryLogic.titles(library) }
    val filters = when (category) {
        HomeCategory.ALL -> LibraryFilters()
        HomeCategory.MOVIES ->
            LibraryFilters(type = LibraryFilter.MOVIES)
        HomeCategory.SERIES ->
            LibraryFilters(type = LibraryFilter.SERIES)
        HomeCategory.ANIME ->
            LibraryFilters(category = MediaCategory.ANIME)
        HomeCategory.KDRAMA ->
            LibraryFilters(category = MediaCategory.KDRAMA)
        HomeCategory.CARTOON ->
            LibraryFilters(category = MediaCategory.CARTOON)
    }
    val shown = remember(titles, category) {
        LibraryLogic.apply(titles, filters, LibrarySort.RECENT)
    }
    // v0.7.110: growing render window (see Home). Only
    // grows, so refresh/category data cannot jump scroll;
    // the count above still shows the full total.
    var gridWindow by remember {
        mutableStateOf(PageWindow.PAGE_SIZE)
    }
    val gridState = rememberLazyGridState()
    LaunchedEffect(gridState, shown.size) {
        snapshotFlow {
            gridState.layoutInfo.visibleItemsInfo
                .lastOrNull()?.index ?: 0
        }.distinctUntilChanged().collect { lastIndex ->
            val grown = PageWindow.next(
                gridWindow, shown.size, lastIndex
            )
            if (grown != gridWindow) gridWindow = grown
        }
    }
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        BackHeader("Recently added", onBack)
        Spacer(Modifier.height(12.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HomeCategory.entries.forEach { option ->
                Chip(option.label, category == option) {
                    category = option
                }
            }
        }
        Text(
            "${shown.size} titles · newest first",
            color = TextMuted, fontSize = 12.sp,
            modifier = Modifier.padding(top = 12.dp, bottom = 10.dp)
        )
        if (shown.isEmpty()) {
            Text(
                "Nothing here for this category yet.",
                color = TextMuted, fontSize = 13.sp, lineHeight = 19.sp
            )
        }
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(
                ResponsiveLogic.posterColumns(
                    androidx.compose.ui.platform.LocalConfiguration
                        .current.screenWidthDp
                )
            ),
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            items(
                shown.take(gridWindow), key = { it.key },
                contentType = { "posterCard" }
            ) { title ->
                PosterCard(
                    repository = repository,
                    entry = title.entry,
                    line = listOfNotNull(
                        title.yearLabel, title.entry.bestQuality
                    ).joinToString(" · "),
                    favorite = title.favorite,
                    watched = title.watched,
                    onLongPress = {
                        repository.setFavorite(
                            title.entry, !title.favorite
                        )
                    }
                ) {
                    if (title.isSeries && title.seriesKey != null) {
                        onOpenSeries(title.seriesKey)
                    } else {
                        onOpenEntry(title.entry)
                    }
                }
            }
        }
    }
}
