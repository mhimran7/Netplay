package com.wistream.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Hand-drawn line icons matching the user's HTML design (no icon
 * font dependency). All stroke icons share the 24-unit grid.
 */
enum class AppIcon {
    SEARCH, CLOCK, HOME, COLLECTION, SETTINGS, LINK, DOWNLOAD,
    FILTER, BACK, CHEVRON_RIGHT, CHEVRON_DOWN, CLOSE, PLUS,
    LOCK, LOCK_OPEN, SUBTITLES, AUDIO, ASPECT, PIP, MORE_VERT,
    SKIP_PREVIOUS, SKIP_NEXT, PLAYLIST, CHECK
}

@Composable
fun AppIconView(
    icon: AppIcon,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp
) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 24f
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        val stroke = Stroke(
            width = 2.2f * u,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
        when (icon) {
            AppIcon.SEARCH -> {
                drawCircle(
                    color, radius = 7f * u, center = p(11f, 11f),
                    style = stroke
                )
                drawLine(color, p(16f, 16f), p(21f, 21f), 2.3f * u, StrokeCap.Round)
            }
            AppIcon.CLOCK -> {
                drawCircle(
                    color, radius = 9f * u, center = p(12f, 12f),
                    style = stroke
                )
                val path = Path().apply {
                    moveTo(12f * u, 7f * u)
                    lineTo(12f * u, 12f * u)
                    lineTo(15f * u, 14f * u)
                }
                drawPath(path, color, style = stroke)
            }
            AppIcon.HOME -> {
                val path = Path().apply {
                    moveTo(4f * u, 11f * u)
                    lineTo(12f * u, 4f * u)
                    lineTo(20f * u, 11f * u)
                    lineTo(20f * u, 20f * u)
                    lineTo(15f * u, 20f * u)
                    lineTo(15f * u, 14f * u)
                    lineTo(9f * u, 14f * u)
                    lineTo(9f * u, 20f * u)
                    lineTo(4f * u, 20f * u)
                    close()
                }
                drawPath(path, color, style = stroke)
            }
            AppIcon.COLLECTION -> {
                // Folder outline (Collection tab).
                val path = Path().apply {
                    moveTo(3f * u, 7f * u)
                    quadraticBezierTo(3f * u, 5f * u, 5f * u, 5f * u)
                    lineTo(10f * u, 5f * u)
                    lineTo(12.5f * u, 8f * u)
                    lineTo(19f * u, 8f * u)
                    quadraticBezierTo(21f * u, 8f * u, 21f * u, 10f * u)
                    lineTo(21f * u, 17f * u)
                    quadraticBezierTo(21f * u, 19f * u, 19f * u, 19f * u)
                    lineTo(5f * u, 19f * u)
                    quadraticBezierTo(3f * u, 19f * u, 3f * u, 17f * u)
                    close()
                }
                drawPath(path, color, style = stroke)
            }
            AppIcon.SETTINGS -> {
                // Clean settings gear: six broad rounded teeth
                // and a large centre hole, so it stays clear at
                // the small 20dp header size. Same 24 grid,
                // white colour and 38dp circle as the other
                // header icons; only the glyph is simpler.
                val gearStroke = Stroke(
                    width = 1.9f * u,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
                val teeth = 6
                val outerR = 9.0f
                val valleyR = 6.8f
                val path = Path()
                for (i in 0 until teeth) {
                    val base = i * (360.0 / teeth) - 90.0
                    val points = listOf(
                        base - 22.0 to valleyR,
                        base - 11.0 to outerR,
                        base + 11.0 to outerR,
                        base + 22.0 to valleyR
                    )
                    for ((deg, r) in points) {
                        val rad = Math.toRadians(deg)
                        val x = 12f +
                            r * kotlin.math.cos(rad).toFloat()
                        val y = 12f +
                            r * kotlin.math.sin(rad).toFloat()
                        if (i == 0 && deg == points.first().first) {
                            path.moveTo(x * u, y * u)
                        } else {
                            path.lineTo(x * u, y * u)
                        }
                    }
                }
                path.close()
                drawPath(path, color, style = gearStroke)
                drawCircle(
                    color, radius = 3.4f * u, center = p(12f, 12f),
                    style = gearStroke
                )
            }
            AppIcon.LINK -> {
                val first = Path().apply {
                    moveTo(10f * u, 14f * u)
                    cubicTo(
                        11.5f * u, 15.5f * u, 14f * u, 15.5f * u,
                        16f * u, 14f * u
                    )
                    lineTo(19f * u, 11f * u)
                    cubicTo(
                        20.5f * u, 9.5f * u, 20.5f * u, 7f * u,
                        19f * u, 5.5f * u
                    )
                    cubicTo(
                        17.5f * u, 4f * u, 15f * u, 4f * u,
                        13f * u, 5.5f * u
                    )
                    lineTo(12f * u, 6.5f * u)
                }
                val second = Path().apply {
                    moveTo(14f * u, 10f * u)
                    cubicTo(
                        12.5f * u, 8.5f * u, 10f * u, 8.5f * u,
                        8f * u, 10f * u
                    )
                    lineTo(5f * u, 13f * u)
                    cubicTo(
                        3.5f * u, 14.5f * u, 3.5f * u, 17f * u,
                        5f * u, 18.5f * u
                    )
                    cubicTo(
                        6.5f * u, 20f * u, 9f * u, 20f * u,
                        11f * u, 18.5f * u
                    )
                    lineTo(12f * u, 17.5f * u)
                }
                drawPath(first, color, style = stroke)
                drawPath(second, color, style = stroke)
            }
            AppIcon.DOWNLOAD -> {
                // Reference style (user 2026-12-24): down
                // arrow into an open tray, rounded corners.
                // Shared by every download button app-wide.
                val path = Path().apply {
                    moveTo(12f * u, 3f * u)
                    lineTo(12f * u, 15f * u)
                    moveTo(7f * u, 10f * u)
                    lineTo(12f * u, 15f * u)
                    lineTo(17f * u, 10f * u)
                    moveTo(4f * u, 15f * u)
                    lineTo(4f * u, 19f * u)
                    quadraticBezierTo(
                        4f * u, 21f * u, 6f * u, 21f * u
                    )
                    lineTo(18f * u, 21f * u)
                    quadraticBezierTo(
                        20f * u, 21f * u, 20f * u, 19f * u
                    )
                    lineTo(20f * u, 15f * u)
                }
                drawPath(path, color, style = stroke)
            }
            AppIcon.FILTER -> {
                drawLine(color, p(4f, 6f), p(20f, 6f), 2.2f * u, StrokeCap.Round)
                drawLine(color, p(7f, 12f), p(17f, 12f), 2.2f * u, StrokeCap.Round)
                drawLine(color, p(10f, 18f), p(14f, 18f), 2.2f * u, StrokeCap.Round)
            }
            AppIcon.BACK -> {
                val path = Path().apply {
                    moveTo(19f * u, 12f * u)
                    lineTo(5f * u, 12f * u)
                    moveTo(11f * u, 6f * u)
                    lineTo(5f * u, 12f * u)
                    lineTo(11f * u, 18f * u)
                }
                drawPath(path, color, style = stroke)
            }
            AppIcon.CHEVRON_RIGHT -> {
                val path = Path().apply {
                    moveTo(9f * u, 5f * u)
                    lineTo(16f * u, 12f * u)
                    lineTo(9f * u, 19f * u)
                }
                drawPath(path, color, style = stroke)
            }
            AppIcon.CHEVRON_DOWN -> {
                val path = Path().apply {
                    moveTo(5f * u, 9f * u)
                    lineTo(12f * u, 16f * u)
                    lineTo(19f * u, 9f * u)
                }
                drawPath(path, color, style = stroke)
            }
            AppIcon.CLOSE -> {
                drawLine(color, p(6f, 6f), p(18f, 18f), 2.2f * u, StrokeCap.Round)
                drawLine(color, p(18f, 6f), p(6f, 18f), 2.2f * u, StrokeCap.Round)
            }
            AppIcon.PLUS -> {
                drawLine(color, p(12f, 5f), p(12f, 19f), 2.4f * u, StrokeCap.Round)
                drawLine(color, p(5f, 12f), p(19f, 12f), 2.4f * u, StrokeCap.Round)
            }
            AppIcon.LOCK, AppIcon.LOCK_OPEN -> {
                // Normal padlock vector (MHUSIQ Lucide Lock),
                // never an emoji glyph.
                drawRoundRect(
                    color,
                    topLeft = p(5f, 11f),
                    size = Size(14f * u, 10f * u),
                    cornerRadius = CornerRadius(2f * u, 2f * u),
                    style = stroke
                )
                val shackle = Path().apply {
                    if (icon == AppIcon.LOCK) {
                        moveTo(8f * u, 11f * u)
                        lineTo(8f * u, 7f * u)
                        cubicTo(
                            8f * u, 4.8f * u, 9.8f * u, 3f * u,
                            12f * u, 3f * u
                        )
                        cubicTo(
                            14.2f * u, 3f * u, 16f * u, 4.8f * u,
                            16f * u, 7f * u
                        )
                        lineTo(16f * u, 11f * u)
                    } else {
                        moveTo(8f * u, 11f * u)
                        lineTo(8f * u, 7f * u)
                        cubicTo(
                            8f * u, 4.8f * u, 9.8f * u, 3f * u,
                            12f * u, 3f * u
                        )
                        cubicTo(
                            14.2f * u, 3f * u, 16f * u, 4.8f * u,
                            16f * u, 7f * u
                        )
                    }
                }
                drawPath(shackle, color, style = stroke)
                drawCircle(color, radius = 1.6f * u, center = p(12f, 16f))
            }
            AppIcon.SUBTITLES -> {
                // MHUSIQ Lucide Captions: caption box with
                // subtitle lines inside.
                drawRoundRect(
                    color,
                    topLeft = p(2.5f, 5f),
                    size = Size(19f * u, 14f * u),
                    cornerRadius = CornerRadius(2.5f * u, 2.5f * u),
                    style = stroke
                )
                drawLine(color, p(6.5f, 10.5f), p(10f, 10.5f), 2.2f * u, StrokeCap.Round)
                drawLine(color, p(13f, 10.5f), p(17.5f, 10.5f), 2.2f * u, StrokeCap.Round)
                drawLine(color, p(6.5f, 15f), p(13f, 15f), 2.2f * u, StrokeCap.Round)
                drawLine(color, p(16f, 15f), p(17.5f, 15f), 2.2f * u, StrokeCap.Round)
            }
            AppIcon.AUDIO -> {
                // Speaker with sound waves (audio track).
                val speaker = Path().apply {
                    moveTo(4f * u, 9.5f * u)
                    lineTo(8f * u, 9.5f * u)
                    lineTo(13f * u, 5f * u)
                    lineTo(13f * u, 19f * u)
                    lineTo(8f * u, 14.5f * u)
                    lineTo(4f * u, 14.5f * u)
                    close()
                }
                drawPath(speaker, color, style = stroke)
                val wave1 = Path().apply {
                    moveTo(16f * u, 9f * u)
                    cubicTo(
                        17.6f * u, 10.4f * u, 17.6f * u, 13.6f * u,
                        16f * u, 15f * u
                    )
                }
                drawPath(wave1, color, style = stroke)
                val wave2 = Path().apply {
                    moveTo(18.6f * u, 6.6f * u)
                    cubicTo(
                        21.4f * u, 9.2f * u, 21.4f * u, 14.8f * u,
                        18.6f * u, 17.4f * u
                    )
                }
                drawPath(wave2, color, style = stroke)
            }
            AppIcon.ASPECT -> {
                // MHUSIQ Lucide Proportions: frame split into
                // ratio areas.
                drawRoundRect(
                    color,
                    topLeft = p(3f, 5f),
                    size = Size(18f * u, 14f * u),
                    cornerRadius = CornerRadius(2f * u, 2f * u),
                    style = stroke
                )
                drawLine(color, p(10f, 5f), p(10f, 19f), 2.2f * u, StrokeCap.Round)
                drawLine(color, p(10f, 12f), p(21f, 12f), 2.2f * u, StrokeCap.Round)
            }
            AppIcon.PIP -> {
                // Picture-in-picture: big frame + small window
                // bottom-right (Material pip glyph).
                drawRoundRect(
                    color,
                    topLeft = p(3f, 5f),
                    size = Size(18f * u, 14f * u),
                    cornerRadius = CornerRadius(2f * u, 2f * u),
                    style = stroke
                )
                drawRoundRect(
                    color,
                    topLeft = p(12f, 12f),
                    size = Size(7f * u, 5f * u),
                    cornerRadius = CornerRadius(1f * u, 1f * u)
                )
            }
            AppIcon.MORE_VERT -> {
                drawCircle(color, radius = 1.9f * u, center = p(12f, 5f))
                drawCircle(color, radius = 1.9f * u, center = p(12f, 12f))
                drawCircle(color, radius = 1.9f * u, center = p(12f, 19f))
            }
            AppIcon.PLAYLIST -> {
                // Episode list: three rows + play triangle.
                drawLine(color, p(4f, 6f), p(15f, 6f), 2.3f * u, StrokeCap.Round)
                drawLine(color, p(4f, 11f), p(15f, 11f), 2.3f * u, StrokeCap.Round)
                drawLine(color, p(4f, 16f), p(11f, 16f), 2.3f * u, StrokeCap.Round)
                val tri = Path().apply {
                    moveTo(14.5f * u, 13.5f * u)
                    lineTo(20.5f * u, 17f * u)
                    lineTo(14.5f * u, 20.5f * u)
                    close()
                }
                drawPath(tri, color)
            }
            AppIcon.CHECK -> {
                drawLine(color, p(4f, 12.5f), p(9.5f, 18f), 2.6f * u, StrokeCap.Round)
                drawLine(color, p(9.5f, 18f), p(20f, 6f), 2.6f * u, StrokeCap.Round)
            }
            AppIcon.SKIP_PREVIOUS, AppIcon.SKIP_NEXT -> {
                val prev = icon == AppIcon.SKIP_PREVIOUS
                val barX = if (prev) 5f else 19f
                drawLine(
                    color, p(barX, 5f), p(barX, 19f),
                    2.4f * u, StrokeCap.Round
                )
                val tri = Path().apply {
                    if (prev) {
                        moveTo(19f * u, 5.5f * u)
                        lineTo(9f * u, 12f * u)
                        lineTo(19f * u, 18.5f * u)
                    } else {
                        moveTo(5f * u, 5.5f * u)
                        lineTo(15f * u, 12f * u)
                        lineTo(5f * u, 18.5f * u)
                    }
                    close()
                }
                drawPath(tri, color)
            }
        }
    }
}

/** Filled folder glyph for Collection rows (design colors). */
@Composable
fun FolderGlyph(
    color: Color,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    Canvas(
        modifier = modifier.size(
            width = if (compact) 34.dp else 44.dp,
            height = if (compact) 29.dp else 38.dp
        )
    ) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.05f, h * 0.16f)
            quadraticBezierTo(w * 0.05f, h * 0.05f, w * 0.14f, h * 0.05f)
            lineTo(w * 0.36f, h * 0.05f)
            lineTo(w * 0.47f, h * 0.18f)
            lineTo(w * 0.86f, h * 0.18f)
            quadraticBezierTo(w * 0.95f, h * 0.18f, w * 0.95f, h * 0.29f)
            lineTo(w * 0.95f, h * 0.84f)
            quadraticBezierTo(w * 0.95f, h * 0.95f, w * 0.86f, h * 0.95f)
            lineTo(w * 0.14f, h * 0.95f)
            quadraticBezierTo(w * 0.05f, h * 0.95f, w * 0.05f, h * 0.84f)
            close()
        }
        drawPath(path, color)
        // Tab highlight so the folder reads at small size.
        drawRoundRect(
            color = Color.White.copy(alpha = 0.16f),
            topLeft = Offset(w * 0.05f, h * 0.30f),
            size = Size(w * 0.90f, h * 0.10f),
            cornerRadius = CornerRadius(w * 0.04f, w * 0.04f)
        )
    }
}
