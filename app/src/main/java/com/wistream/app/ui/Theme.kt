package com.wistream.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.compose.runtime.SideEffect
import com.wistream.app.data.ThemeColour

/**
 * HisabNest "Emerald Glass" theme (user picked mockup 1,
 * 2026-12-23): eye-comfort black #12181A (not AMOLED pure
 * black), emerald/teal aura, tinted glass cards, compact equal
 * sizing, press-scale with no ripple. Dark only, as before.
 * In-app logo recolours with the chosen theme colour
 * (see LogoMark); launcher/splash icons use the blue default.
 */
val Bg = Color(0xFF12181A)
val SurfaceCard = Color(0xFF1A2428)
val SurfaceRaised = Color(0xFF222F33)
val SurfaceBrightStep = Color(0xFF2E3D42)
val OutlineSoft = Color(0xFF3A4D52)
val OutlineVariantSoft = Color(0xFF2A3A3F)

/** One accent palette per ThemeColour (Settings > Appearance,
 * MHUSIQ-style). Blue is the default for new installs. */
data class ThemePalette(
    val accent: Color,
    val deep: Color,
    val bright: Color,
    val glow: Color,
    val soft: Color,
    val container: Color,
    val onAccent: Color
)

fun themePalette(colour: ThemeColour): ThemePalette =
    when (colour) {
        ThemeColour.EMERALD -> ThemePalette(
            Color(0xFF4FD1A5), Color(0xFF0B7A63),
            Color(0xFF14A37E), Color(0xFF0E7490),
            Color(0xFFC9F2E3), Color(0xFF0F4A3E),
            Color(0xFF052620)
        )
        ThemeColour.ORANGE -> ThemePalette(
            Color(0xFFFFB03A), Color(0xFFC2510A),
            Color(0xFFF97316), Color(0xFFB45309),
            Color(0xFFFFE3C2), Color(0xFF4A2A0F),
            Color(0xFF2E1A05)
        )
        ThemeColour.BLUE -> ThemePalette(
            Color(0xFF6CB8FF), Color(0xFF1D5FBF),
            Color(0xFF2E7DE0), Color(0xFF0E7490),
            Color(0xFFD3E8FF), Color(0xFF12355C),
            Color(0xFF061E38)
        )
        ThemeColour.PURPLE -> ThemePalette(
            Color(0xFFC4A6FF), Color(0xFF6D3FC4),
            Color(0xFF8B5CF6), Color(0xFF5B3FD1),
            Color(0xFFE7DBFF), Color(0xFF33205C),
            Color(0xFF1D0F38)
        )
        ThemeColour.PINK -> ThemePalette(
            Color(0xFFFF9EC4), Color(0xFFBE3A74),
            Color(0xFFEC5E9B), Color(0xFF9D2C5F),
            Color(0xFFFFDCEB), Color(0xFF4A1E33),
            Color(0xFF2E0F1F)
        )
        ThemeColour.RED -> ThemePalette(
            Color(0xFFFF9D8A), Color(0xFFB3382A),
            Color(0xFFE0523D), Color(0xFF8C2B1F),
            Color(0xFFFFDCD4), Color(0xFF4A2018),
            Color(0xFF2E120C)
        )
        ThemeColour.TEAL -> ThemePalette(
            Color(0xFF4FD8D0), Color(0xFF0E7A80),
            Color(0xFF14A3A8), Color(0xFF0E7490),
            Color(0xFFC9F2F0), Color(0xFF0F4045),
            Color(0xFF05262A)
        )
    }

/** Live accent colours. Snapshot state, so every composable
 * reading them recomposes the moment the user picks a colour;
 * non-composable readers see the current value. Names kept from
 * the emerald-only theme so no call site changes. */
var Accent by mutableStateOf(themePalette(ThemeColour.DEFAULT).accent)
var Emerald by mutableStateOf(themePalette(ThemeColour.DEFAULT).deep)
var EmeraldBright by mutableStateOf(
    themePalette(ThemeColour.DEFAULT).bright
)
var TealGlow by mutableStateOf(themePalette(ThemeColour.DEFAULT).glow)
var AccentSoft by mutableStateOf(themePalette(ThemeColour.DEFAULT).soft)
var PrimaryContainer by mutableStateOf(
    themePalette(ThemeColour.DEFAULT).container
)
var OnAccent by mutableStateOf(
    themePalette(ThemeColour.DEFAULT).onAccent
)

fun applyThemeColour(colour: ThemeColour) {
    val p = themePalette(colour)
    Accent = p.accent
    Emerald = p.deep
    EmeraldBright = p.bright
    TealGlow = p.glow
    AccentSoft = p.soft
    PrimaryContainer = p.container
    OnAccent = p.onAccent
}

val TextPrimary = Color(0xFFE9F2ED)
val TextMuted = Color(0xFF9FB4AC)
val GreenOk = Color(0xFF6FC79B)
val AmberWarn = Color(0xFFFDBA74)
val RedError = Color(0xFFE58A7C)

/** Mix [color] toward [target] by [fraction] (0..1). */
fun blend(color: Color, target: Color, fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    return Color(
        red = color.red + (target.red - color.red) * f,
        green = color.green + (target.green - color.green) * f,
        blue = color.blue + (target.blue - color.blue) * f,
        alpha = 1f
    )
}

/**
 * Glass edge for resting cards: outline tinted toward primary,
 * lifted toward white so the edge catches light like a glass
 * rim (HisabNest Depth.cardBorder, dark values).
 */
val GlassEdge: Color
    get() = blend(blend(OutlineSoft, Accent, 0.28f), Color.White, 0.10f)

/** Stronger glass edge for sheets/dialogs/selected states. */
val RaisedEdge: Color
    get() = blend(blend(OutlineSoft, Accent, 0.40f), Color.White, 0.12f)

/** HisabNest compact sizing tokens (minimums, never enlarged). */
object Sizes {
    val ButtonHeight = 40.dp
    val ChipHeight = 34.dp
    val RowHeight = 54.dp
    val ListRowHeight = 46.dp
    val IconButtonSize = 40.dp
    val ContentMaxWidth = 680.dp
}

private fun wiStreamColors(p: ThemePalette) = darkColorScheme(
    primary = p.accent,
    onPrimary = p.onAccent,
    primaryContainer = p.container,
    onPrimaryContainer = p.soft,
    secondary = GreenOk,
    onSecondary = Color(0xFF052E1B),
    secondaryContainer = Color(0xFF123F31),
    onSecondaryContainer = p.soft,
    tertiary = Color(0xFFD9A45B),
    onTertiary = Color(0xFF3A2503),
    tertiaryContainer = Color(0xFF5C3D05),
    onTertiaryContainer = Color(0xFFFFEFC9),
    background = Bg,
    onBackground = TextPrimary,
    surface = SurfaceCard,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceRaised,
    onSurfaceVariant = TextMuted,
    surfaceDim = Color(0xFF0E1416),
    surfaceBright = SurfaceBrightStep,
    surfaceContainerLowest = Color(0xFF0E1416),
    surfaceContainerLow = SurfaceCard,
    surfaceContainer = Color(0xFF1E2A2E),
    surfaceContainerHigh = Color(0xFF243237),
    surfaceContainerHighest = Color(0xFF2C3B40),
    scrim = Color(0xFF0A0F10),
    outline = OutlineSoft,
    outlineVariant = OutlineVariantSoft,
    error = RedError,
    onError = Color(0xFF3A0A06),
    errorContainer = Color(0xFF5C1A12),
    onErrorContainer = Color(0xFFFDE1DE)
)

/** HisabNest typography: ExtraBold headlines, tight tracking on
 * display/headline only. */
private val WiStreamTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 34.sp,
        lineHeight = 41.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.25).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.1).sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 23.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 15.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 15.sp
    )
)

private val WiStreamShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

/** No ripple / press highlight anywhere (HisabNest
 * NoIndication; same Compose BOM, Modifier.Node API). Press
 * feedback is press-scale only. */
private object NoIndication : IndicationNodeFactory {
    override fun create(
        interactionSource: InteractionSource
    ): DelegatableNode = NoIndicationNode()

    override fun equals(other: Any?): Boolean = this === other

    override fun hashCode(): Int = System.identityHashCode(this)

    private class NoIndicationNode : Modifier.Node(), DrawModifierNode {
        override fun ContentDrawScope.draw() {
            drawContent()
        }
    }
}

@Composable
fun WiStreamTheme(
    colour: ThemeColour = ThemeColour.DEFAULT,
    content: @Composable () -> Unit
) {
    // Publish the palette to the live accent vars; readers
    // recompose with the new colour everywhere.
    SideEffect { applyThemeColour(colour) }
    MaterialTheme(
        colorScheme = remember(colour) {
            wiStreamColors(themePalette(colour))
        },
        typography = WiStreamTypography,
        shapes = WiStreamShapes
    ) {
        CompositionLocalProvider(
            LocalIndication provides NoIndication
        ) {
            content()
        }
    }
}

/**
 * Emerald Glass aura: ONE cached radial-gradient layer over the
 * opaque #12181A background (shader built once per size in
 * drawWithCache, single draw). Emerald core top-right, teal
 * shoulder top-left, like the approved mockup. Paint on the
 * root only — never stacked, never in the player.
 */
fun Modifier.emeraldAura(): Modifier {
    val deep = Emerald
    val bright = EmeraldBright
    val glow = TealGlow
    return this.drawWithCache {
    val core = blend(deep, bright, 0.35f)
    val radius = minOf(size.width, size.height * 1.6f) * 0.95f
    val emeraldCenter = Offset(size.width * 0.88f, 0f)
    val emeraldBrush = Brush.radialGradient(
        0f to core.copy(alpha = 0.26f),
        0.45f to blend(deep, glow, 0.30f)
            .copy(alpha = 0.12f),
        0.75f to deep.copy(alpha = 0.04f),
        1f to Color.Transparent,
        center = emeraldCenter,
        radius = radius
    )
    val tealCenter = Offset(size.width * 0.05f, size.height * 0.28f)
    val tealRadius = radius * 0.72f
    val tealBrush = Brush.radialGradient(
        0f to glow.copy(alpha = 0.14f),
        0.6f to glow.copy(alpha = 0.05f),
        1f to Color.Transparent,
        center = tealCenter,
        radius = tealRadius
    )
    onDrawBehind {
        drawCircle(
            brush = emeraldBrush,
            center = emeraldCenter,
            radius = radius
        )
        drawCircle(
            brush = tealBrush,
            center = tealCenter,
            radius = tealRadius
        )
    }
}
}

/**
 * Emerald Glass top highlight: 1dp stroke around [shape], bright
 * at the top edge fading to a faint tinted rim (HisabNest
 * Depth.glassTopHighlight, dark values). Brush/outline built
 * once per size in drawWithCache.
 */
fun Modifier.glassTopHighlight(shape: Shape): Modifier {
    val accent = Accent
    return this.drawWithCache {
        val rim = blend(OutlineSoft, accent, 0.25f)
            .copy(alpha = 0.55f)
        val brush = Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.28f),
            0.35f to rim.copy(alpha = rim.alpha * 0.45f),
            1f to rim
        )
        val outlinePath = shape.createOutline(
            size, layoutDirection, this
        )
        val stroke = Stroke(width = 1.dp.toPx())
        onDrawWithContent {
            drawContent()
            when (val o = outlinePath) {
                is Outline.Rectangle -> drawRect(
                    brush = brush,
                    topLeft = o.rect.topLeft,
                    size = o.rect.size,
                    style = stroke
                )
                is Outline.Rounded -> drawRoundRect(
                    brush = brush,
                    topLeft = Offset(
                        o.roundRect.left, o.roundRect.top
                    ),
                    size = Size(
                        o.roundRect.width, o.roundRect.height
                    ),
                    cornerRadius = o.roundRect.topLeftCornerRadius,
                    style = stroke
                )
                is Outline.Generic -> drawPath(
                    path = o.path, brush = brush, style = stroke
                )
            }
        }
    }
}

/**
 * Glass card surface: tinted surface tone + 1dp glass edge +
 * top highlight. Apply after clip(shape); [raised] for
 * hero/sheet-level cards (stronger edge, brighter tone).
 * Soft low elevation comes from tone/edge, not shadow.
 */
fun Modifier.glassCard(
    shape: Shape,
    raised: Boolean = false
): Modifier = this
    .background(
        if (raised) Color(0xFF243237) else SurfaceCard
    )
    .border(
        if (raised) 1.5.dp else 1.dp,
        if (raised) RaisedEdge else GlassEdge,
        shape
    )
    .glassTopHighlight(shape)

/**
 * Press-scale with no ripple, the interaction feel used across
 * the user's apps. Returns the modifier to chain onto any
 * tappable.
 */
/**
 * Delayed press scale shared by every tappable: 1f until the
 * press has stayed stationary past the scroll touch-slop
 * window, then eases to 0.97f. Scroll drags never show it.
 */
@Composable
fun rememberPressScale(interaction: MutableInteractionSource): Float {
    val pressed by interaction.collectIsPressedAsState()
    var showScale by remember { mutableStateOf(false) }
    LaunchedEffect(pressed) {
        if (pressed) {
            delay(90)
            showScale = true
        } else {
            showScale = false
        }
    }
    val scale by animateFloatAsState(
        targetValue = if (showScale) 0.97f else 1f,
        animationSpec = tween(90),
        label = "pressScale"
    )
    return scale
}

@Composable
fun Modifier.pressScale(onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    // Press feedback only for a stationary press. A light touch
    // that slides into a scroll cancels the press within the
    // touch-slop window; showing scale instantly made every row
    // passed over flash its border and ghost its text while
    // scrolling (Search suggestions, Settings). Wait out that
    // window first: a scroll never reaches the scale, a real
    // press still feels responsive.
    val scale = rememberPressScale(interaction)
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interaction,
            indication = null,
            onClick = onClick
        )
}

/** App name: "Wi" white, "Stream" highlighted in a brightened
 * theme accent (follows Settings > Appearance). No border or
 * backdrop box around the name anywhere (Home, Login, About).
 * Separation from the background comes only from layered outer
 * text shadow: a wide dark halo, a soft theme-colour glow and
 * a close dark shadow under the letters themselves. */
@Composable
fun WiStreamName(
    fontSize: TextUnit = 24.sp,
    modifier: Modifier = Modifier
) {
    val streamColour = blend(Accent, Color.White, 0.32f)
    val name = buildAnnotatedString {
        withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Black)) { append("Wi") }
        withStyle(SpanStyle(color = streamColour, fontWeight = FontWeight.Black)) { append("Stream") }
    }
    // Shadow sizes follow the text size so the header (22sp),
    // About (24sp) and Login (28sp) all separate equally.
    val scale = fontSize.value / 24f
    fun nameStyle(shadow: Shadow) = TextStyle(
        fontSize = fontSize,
        // 1.30x: 1.12x clipped glyph tops/bottoms on device
        // (header name looked cut, v0.7.46 screenshot).
        lineHeight = (fontSize.value * 1.30f).sp,
        fontWeight = FontWeight.Black,
        letterSpacing = 0.2.sp,
        shadow = shadow
    )
    Box(modifier) {
        // Wide dark halo: lifts the whole name off aura/poster.
        Text(
            name,
            modifier = Modifier.clearAndSetSemantics { },
            style = nameStyle(
                Shadow(
                    color = Color.Black.copy(alpha = 0.95f),
                    offset = Offset(0f, 3f * scale),
                    blurRadius = 16f * scale
                )
            ),
            maxLines = 1
        )
        // Soft theme glow around the letters, no box, no border.
        Text(
            name,
            modifier = Modifier.clearAndSetSemantics { },
            style = nameStyle(
                Shadow(
                    color = Accent.copy(alpha = 0.55f),
                    offset = Offset.Zero,
                    blurRadius = 20f * scale
                )
            ),
            maxLines = 1
        )
        // The name itself with a close, strong dark shadow.
        Text(
            name,
            style = nameStyle(
                Shadow(
                    color = Color.Black.copy(alpha = 0.92f),
                    offset = Offset(0f, 2f * scale),
                    blurRadius = 7f * scale
                )
            ),
            maxLines = 1
        )
    }
}

@Composable
fun PlayTriangle(modifier: Modifier = Modifier, color: Color = Color.White) {
    Canvas(modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.22f, size.height * 0.14f)
            lineTo(size.width * 0.86f, size.height * 0.5f)
            lineTo(size.width * 0.22f, size.height * 0.86f)
            close()
        }
        drawPath(path, color)
    }
}

/**
 * Bold W logo (user-picked option 1, 2025-12-25): dark
 * rounded tile, geometric W in a light-to-deep gradient of
 * the live theme accent, so the in-app logo changes with
 * Settings > Appearance for all 7 colours. Launcher and
 * splash icons are static resources in the blue default.
 */
fun logoGradientColors(colour: ThemeColour): Pair<Color, Color> {
    val palette = themePalette(colour)
    return palette.accent to palette.bright
}

@Composable
fun LogoMark(sizeDp: Int = 34) {
    // Header, Login, restore and About all share this, so the
    // W follows the theme colour the moment it changes.
    val light = Accent
    val deep = EmeraldBright
    Canvas(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape((sizeDp * 0.28f).dp))
            .border(1.dp, OutlineSoft, RoundedCornerShape((sizeDp * 0.28f).dp))
    ) {
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF16242E), Color(0xFF0D151B)),
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            )
        )
        // Picked W polygon (100-unit viewBox), inset into tile.
        val points = listOf(
            12f to 28f, 30f to 74f, 46f to 42f, 58f to 66f,
            72f to 30f, 88f to 28f, 66f to 82f, 52f to 58f,
            40f to 82f
        )
        val path = Path()
        points.forEachIndexed { index, (x, y) ->
            val px = size.width * (0.12f + 0.76f * x / 100f)
            val py = size.height * (0.12f + 0.76f * y / 100f)
            if (index == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        drawPath(
            path = path,
            brush = Brush.linearGradient(
                colors = listOf(light, deep),
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            )
        )
    }
}

/** Deterministic poster gradient from the title; no fake artwork.
 * Soft emerald/teal/blue/purple tints (Emerald Glass), never
 * harsh. */
fun posterBrush(title: String): Brush {
    val palettes = listOf(
        listOf(Color(0xFF123F36), Color(0xFF0B7A63)),
        listOf(Color(0xFF1C3A4A), Color(0xFF0E7490)),
        listOf(Color(0xFF274B73), Color(0xFF0D1C2E)),
        listOf(Color(0xFF2C2A4A), Color(0xFF5B3FD1)),
        listOf(Color(0xFF14524A), Color(0xFF08231F)),
        listOf(Color(0xFF1E3A34), Color(0xFF2E8B6E))
    )
    val index = (title.hashCode() and Int.MAX_VALUE) % palettes.size
    return Brush.linearGradient(
        colors = palettes[index],
        start = Offset.Zero,
        end = Offset(300f, 420f)
    )
}

@Composable
fun QualityBadge(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(text, color = Color.White, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        color = TextPrimary,
        fontSize = 15.5.sp,
        fontWeight = FontWeight.ExtraBold
    )
}

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.padding(28.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                title,
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                body,
                color = TextMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 8.dp),
                lineHeight = 19.sp
            )
        }
    }
}
