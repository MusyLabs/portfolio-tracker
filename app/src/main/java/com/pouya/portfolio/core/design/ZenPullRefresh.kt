package com.pouya.portfolio.core.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

// ---------------------------------------------------------------------------
// Zen pull-to-refresh: a single monochrome hairline at the top edge.
// No spinner, no text, no helper labels.
//
// Three honest states, all driven by the REAL refresh job:
//  - Pull: the line DRAWS outward from the centre as the finger pulls
//    (width follows pull distance, alpha ramps with it) — visible pull
//    progress, no fake motion.
//  - Refreshing: the full-width line breathes (alpha 0.25 → 1, 1200ms).
//  - Done: a crisp 320ms fade to invisible the moment the job
//    completes/fails — never a timed spinner.
// Reduce motion: static full-alpha line while pulling/refreshing, instant
// hide on completion.
// ---------------------------------------------------------------------------

/**
 * Drop-in Zen pull-to-refresh container. [isRefreshing] must be the real
 * refresh-job state (true from job start until it completes or fails).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZenPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = state,
        modifier = modifier,
        indicator = {
            ZenRefreshLine(
                isRefreshing = isRefreshing,
                pullFraction = state.distanceFraction,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        },
        content = content,
    )
}

/**
 * The breathing hairline itself. Purely presentational — all timing comes
 * from [isRefreshing] transitions and [pullFraction]; nothing here invents
 * progress.
 */
@Composable
private fun ZenRefreshLine(
    isRefreshing: Boolean,
    pullFraction: Float,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReduceMotion()

    // Completion fade: 1 → 0 over 320ms when a real refresh ends.
    val fade = remember { Animatable(0f) }
    var wasRefreshing by remember { mutableStateOf(false) }
    LaunchedEffect(isRefreshing) {
        if (isRefreshing) {
            wasRefreshing = true
            fade.snapTo(0f)
        } else if (wasRefreshing) {
            wasRefreshing = false
            if (reduceMotion) {
                fade.snapTo(0f)
            } else {
                fade.snapTo(1f)
                fade.animateTo(0f, tween(320, easing = ZenEaseOutCubic))
            }
        }
    }

    val breathe by rememberInfiniteTransition(label = "zenRefreshLine").animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "zenRefreshLineBreathe",
    )

    val pull = pullFraction.coerceIn(0f, 1f)
    // (alpha, widthFraction)
    val visual = when {
        isRefreshing ->
            (if (reduceMotion) 1f else breathe) to 1f
        fade.value > 0.001f ->
            fade.value to 1f
        pull > 0.01f && !reduceMotion ->
            (0.15f + 0.75f * pull) to pull.coerceAtLeast(0.12f)
        pull > 0.01f ->
            0.9f to 1f
        else ->
            0f to 1f
    }
    val (alpha, widthFraction) = visual

    Box(
        modifier = modifier
            .fillMaxWidth(widthFraction)
            .height(1.dp)
            .graphicsLayer { this.alpha = alpha }
            .background(ZenChartLine),
    )
}
