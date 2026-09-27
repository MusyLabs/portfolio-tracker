package com.pouya.portfolio.core.design

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Dimens {
    val PadXS = 4.dp
    val PadS = 8.dp
    val PadM = 16.dp
    val PadL = 24.dp
    val CardRadius = 16.dp
    val CardElevation = 0.dp
    val TopBarHeight = 56.dp
    val BottomBarHeight = 56.dp
    val ChipSize = 40.dp
    val IconSize = 24.dp
    val ChartSize = 180.dp
    val ChartStroke = 28.dp
    val BtnHeight = 48.dp
    val BadgeHPad = 8.dp
    val BadgeVPad = 4.dp
    val BadgeRadius = 8.dp
    val SheetMaxWidth = 412.dp
    val IconFallbackText = 9.sp
    val DonutSize = 200.dp
    val DonutStroke = 26.dp
    val DonutPad = 12.dp
    val LegendDot = 10.dp
    val HistoryChartHeight = 220.dp
    val TooltipRadius = 10.dp

    // ---- Micro-motion tokens (appllama scale): durations/curves only, no colors ----

    /** Press feedback: scale-down on press-in for buttons/FAB (fast tier, <150 ms). */
    const val PressScale = 0.97f

    /** Entrance-once reveal of the chart on first data; never re-runs on refetch. */
    const val EntranceMs = 240

    /** Crosshair dot spring (finger-involved → spring, settles well under 300 ms). */
    const val CrosshairSpringDamping = 0.6f
    const val CrosshairSpringStiffness = 500f

    /** Strong ease-out for entrances — never ease-in on an entrance. */
    val MotionEase: Easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    // ---- Market tile grid (iOS-style 2-column square widgets) ----

    /** Corner radius of each market tile (matches card scale, iOS widget feel). */
    val MarketTileRadius = 16.dp

    /** Gap between the two tiles of a grid row (appllama spacing rhythm = 8). */
    val MarketTileSpacing = 8.dp

    /** Press feedback tier for tiles: scale-down on press-in, <150 ms. */
    val MarketTilePressMs = 120

    /** Icon size inside a market tile (top row of the iOS-style widget). */
    val MarketTileIcon = 36.dp
}

private val TabularNumerals = TextStyle(fontFeatureSettings = "tnum")

/** Tabular (fixed-width) numerals for anything that counts, times, or prices. */
fun TextStyle.tnum(): TextStyle = this.merge(TabularNumerals)

/**
 * System reduce-motion: when the user disables system animations
 * (TRANSITION_ANIMATION_SCALE == 0) spatial motion collapses to fades/none.
 * Read once per composition lifetime; the system recreates activities on change.
 */
@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.TRANSITION_ANIMATION_SCALE,
                1f,
            ) == 0f
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Entrance-once reveal: fade + scale(0.97→1) on first composition per session
 * (rememberSaveable → never re-runs on scroll-away, refetch or config change).
 * Reduce motion → visible immediately. Apply to section cards only — never to
 * recycled list rows.
 */
@Composable
fun EntranceReveal(
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val entered = rememberSaveable { mutableStateOf(false) }
    val progress = remember { Animatable(if (entered.value) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!entered.value) {
            entered.value = true
            if (reduceMotion) {
                progress.snapTo(1f)
            } else {
                progress.animateTo(1f, tween(Dimens.EntranceMs, easing = Dimens.MotionEase))
            }
        } else {
            progress.snapTo(1f)
        }
    }
    Box(
        modifier = modifier.graphicsLayer {
            alpha = progress.value
            val s = 0.97f + 0.03f * progress.value
            scaleX = s
            scaleY = s
        },
    ) {
        content()
    }
}
