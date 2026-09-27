package com.pouya.portfolio.core.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// ---------------------------------------------------------------------------
// Zen motion tokens — springy, subtle. All spatial motion collapses when
// rememberReduceMotion() is true.
// ---------------------------------------------------------------------------

/** Standard ease-out cubic (tween 600–1300ms on numbers). */
val ZenEaseOutCubic: Easing = CubicBezierEasing(0.215f, 0.61f, 0.355f, 1f)

/** Symmetric ease for range morphs. */
val ZenEaseInOut: Easing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)

/** Chart draw-in duration (dash reveal). */
const val ZenDrawInMs = 950

/** Chart range-morph duration (point interpolation). */
const val ZenMorphMs = 450

/** Tab content crossfade duration. */
const val ZenCrossfadeMs = 380

/** Skeleton shimmer sweep duration. */
const val ZenShimmerMs = 1200

/** List stagger step between rows. */
const val ZenStaggerMs = 90

/** Finger-chase spring for the chart scrub crosshair (stiffness 400). */
val ZenSpringScrub: FiniteAnimationSpec<Float> = spring(stiffness = 400f, dampingRatio = 0.85f)

/** Bottom-sheet entrance spring (stiffness 300). */
val ZenSpringSheet: FiniteAnimationSpec<Float> = spring(stiffness = 300f)

/** Gliding nav-dot spring (~450ms settle). */
val ZenSpringDot: FiniteAnimationSpec<Float> = spring(stiffness = 700f, dampingRatio = 0.75f)

/** Shared-element price flight spring (~480ms). */
val ZenSpringShared: FiniteAnimationSpec<Float> = spring(stiffness = 350f, dampingRatio = 0.9f)

// ---------------------------------------------------------------------------
// AnimatedNumber — tweened numeric text. Counts 0 → value on first load,
// tweens on every subsequent value change. Reduce motion → snaps.
// ---------------------------------------------------------------------------

@Composable
fun AnimatedNumber(
    value: Double,
    format: (Double) -> String,
    modifier: Modifier = Modifier,
    style: TextStyle = ZenType.Num,
    durationMs: Int = 900,
    startFromZeroOnFirstLoad: Boolean = true,
) {
    val reduceMotion = rememberReduceMotion()
    var displayed by remember {
        mutableStateOf(if (startFromZeroOnFirstLoad && !reduceMotion) 0.0 else value)
    }
    var primed by remember { mutableStateOf(false) }
    LaunchedEffect(value) {
        if (reduceMotion) {
            displayed = value
            primed = true
            return@LaunchedEffect
        }
        val from = if (!primed && startFromZeroOnFirstLoad) 0.0 else displayed
        primed = true
        // Animatable has no Double overload — animate in Float and convert at
        // the boundaries (plenty of precision for a display ticker).
        val anim = Animatable(from.toFloat())
        anim.animateTo(
            targetValue = value.toFloat(),
            animationSpec = tween(durationMs.coerceIn(600, 1300), easing = ZenEaseOutCubic),
        ) {
            displayed = this.value.toDouble()
        }
    }
    Text(
        text = format(displayed),
        modifier = modifier,
        style = style.tnum(),
        maxLines = 1,
    )
}

// ---------------------------------------------------------------------------
// pricePulse — 22% up/down alpha flash (~1s fade) behind content when
// [changeKey] changes. Skips the very first composition; reduce motion → none.
// ---------------------------------------------------------------------------

fun Modifier.pricePulse(changeKey: Any?, up: Boolean): Modifier = composed {
    val reduceMotion = rememberReduceMotion()
    val pulse = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(changeKey) {
        if (!armed) {
            armed = true
            return@LaunchedEffect
        }
        if (reduceMotion) return@LaunchedEffect
        pulse.snapTo(0.22f)
        pulse.animateTo(0f, tween(1000, easing = LinearEasing))
    }
    drawBehind {
        val a = pulse.value
        if (a > 0.003f) {
            drawRect((if (up) ZenUp else ZenDown).copy(alpha = a))
        }
    }
}

// ---------------------------------------------------------------------------
// StaggeredEntrance — fadeIn + slideUp 16dp per row, ~90ms stagger.
// Reduce motion → visible immediately.
// ---------------------------------------------------------------------------

@Composable
fun StaggeredEntrance(
    index: Int,
    modifier: Modifier = Modifier,
    staggerMs: Int = ZenStaggerMs,
    content: @Composable () -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    val density = LocalDensity.current
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (reduceMotion) {
            visible = true
        } else {
            delay((index.coerceAtLeast(0) * staggerMs).toLong())
            visible = true
        }
    }
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(550, easing = Dimens.MotionEase),
        label = "zenStaggerAlpha",
    )
    val risePx = with(density) { 16.dp.toPx() }
    val rise by animateFloatAsState(
        targetValue = if (visible) 0f else risePx,
        animationSpec = tween(550, easing = Dimens.MotionEase),
        label = "zenStaggerRise",
    )
    Box(
        modifier = modifier.graphicsLayer {
            this.alpha = alpha
            translationY = rise
        },
    ) {
        content()
    }
}

// ---------------------------------------------------------------------------
// zenShimmer — 1.2s diagonal white sweep over a skeleton placeholder.
// Paints only the sweep; the caller provides the placeholder shape/color.
// Reduce motion or enabled=false → no-op.
// ---------------------------------------------------------------------------

fun Modifier.zenShimmer(enabled: Boolean = true): Modifier = composed {
    val reduceMotion = rememberReduceMotion()
    if (!enabled || reduceMotion) return@composed this
    val transition = rememberInfiniteTransition(label = "zenShimmer")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(ZenShimmerMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "zenShimmerProgress",
    )
    drawBehind {
        val bandW = size.width * 0.4f
        val x = -bandW + progress * (size.width + 2f * bandW)
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(Color.Transparent, Color(0x1AFFFFFF), Color.Transparent),
                start = Offset(x, 0f),
                end = Offset(x + bandW, size.height),
            ),
        )
    }
}
