package com.wistream.app.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/** Eye-comfort page motion: one page at a time (the old page
 *  is gone before the new one fades/slides in), so text never
 *  overlaps or ghosts. ~320 ms, gentle ease, small travel. */
object PageMotion {
    const val DURATION_MS = 320
    const val SLIDE_DP = 28f
    const val START_SCALE = 0.985f
    fun slideDp(forward: Boolean): Float =
        if (forward) SLIDE_DP else -SLIDE_DP
}

private val EyeEase = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f)

@Composable
fun SmoothPage(
    pageKey: Any,
    forward: Boolean = true,
    animate: Boolean = true,
    content: @Composable () -> Unit
) {
    key(pageKey) {
        // Respect the system animator scale (reduce motion):
        // animations off in system settings = instant page.
        val motionOn = animate &&
            runCatching { ValueAnimator.areAnimatorsEnabled() }
                .getOrDefault(true)
        val progress = remember { Animatable(if (motionOn) 0f else 1f) }
        LaunchedEffect(Unit) {
            if (motionOn) {
                progress.animateTo(
                    1f,
                    tween(PageMotion.DURATION_MS, easing = EyeEase)
                )
            }
        }
        val slidePx = with(LocalDensity.current) {
            PageMotion.slideDp(forward).dp.toPx()
        }
        val t = progress.value
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = t
                    translationX = slidePx * (1f - t)
                    val s = PageMotion.START_SCALE +
                        (1f - PageMotion.START_SCALE) * t
                    scaleX = s
                    scaleY = s
                }
        ) { content() }
    }
}
