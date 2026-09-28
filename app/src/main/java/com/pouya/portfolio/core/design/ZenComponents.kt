package com.pouya.portfolio.core.design

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// ZenLabel — small-caps section label (10sp, 4sp tracking, ZenFaint).
// ---------------------------------------------------------------------------

@Composable
fun ZenLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = ZenFaint,
) {
    Text(
        text = text.uppercase(Locale.ENGLISH),
        modifier = modifier,
        style = ZenType.Label.copy(color = color),
        maxLines = 1,
    )
}

// ---------------------------------------------------------------------------
// ZenHeroNumber — 52sp Thin animated hero with a muted currency symbol.
// Number formatting mirrors PriceFormatter rules (IRT = 0 decimals,
// EUR/USD = up to 2); the symbol is rendered separately in ZenHeroUnit.
// ---------------------------------------------------------------------------

@Composable
fun ZenHeroNumber(
    value: Double,
    currency: String,
    modifier: Modifier = Modifier,
    persianDigits: Boolean = false,
    startFromZero: Boolean = true,
    sharedKey: String? = null,
    /** When true, renders the value as plain text with no count-up tween (scrub fast path). */
    instant: Boolean = false,
) {
    val symbol = when (currency.uppercase(Locale.ENGLISH)) {
        "IRT" -> if (persianDigits) "تومان" else "IRT"
        "EUR" -> "€"
        "USD" -> "$"
        else -> currency
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (instant) {
            Text(
                text = heroNumberText(value, currency, persianDigits),
                style = ZenType.Hero,
                maxLines = 1,
                modifier = Modifier.zenSharedPrice(sharedKey),
            )
        } else {
            AnimatedNumber(
                value = value,
                format = { v -> heroNumberText(v, currency, persianDigits) },
                modifier = Modifier.zenSharedPrice(sharedKey),
                style = ZenType.Hero,
                durationMs = 1300,
                startFromZeroOnFirstLoad = startFromZero,
            )
        }
        Text(
            text = symbol,
            style = ZenType.HeroUnit,
            maxLines = 1,
            modifier = Modifier.padding(bottom = 6.dp),
        )
    }
}

/** Number-only formatting with the same rules as PriceFormatter (no unit). */
private fun heroNumberText(amount: Double, currency: String, persian: Boolean): String {
    val locale = if (persian) Locale("fa", "IR") else Locale.US
    val nf = NumberFormat.getNumberInstance(locale).apply {
        if (currency.uppercase(Locale.ENGLISH) == "IRT") {
            maximumFractionDigits = 0
            roundingMode = RoundingMode.HALF_UP
        } else {
            maximumFractionDigits = 2
            minimumFractionDigits = 0
        }
    }
    return nf.format(amount)
}

// ---------------------------------------------------------------------------
// RangeChips — text-only 1D 1W 1M 1Y. Selected = ZenText + 1dp underline,
// otherwise ZenFaint. 11sp, 2sp tracking.
// ---------------------------------------------------------------------------

@Composable
fun RangeChips(
    ranges: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ranges.forEach { label ->
            val isSelected = label == selected
            Text(
                text = label,
                style = TextStyle(
                    fontSize = 11.sp,
                    letterSpacing = 2.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isSelected) ZenText else ZenFaint,
                ).tnum(),
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { onSelect(label) }
                    .padding(horizontal = 4.dp, vertical = 10.dp)
                    .drawBehind {
                        if (isSelected) {
                            // drawBehind here wraps only the text layout (it sits
                            // inside the padding), so size.height - 4.dp landed on
                            // the glyphs themselves. Draw below the text instead.
                            val y = size.height + with(density) { 6.dp.toPx() }
                            drawLine(
                                color = ZenText,
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = with(density) { 1.dp.toPx() },
                            )
                        }
                    },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// ZenChart — hand-drawn Canvas line chart.
// 1.6dp near-white line, ~5% white fill, 3 faint (6%) gridlines.
// Draw-in via dash effect (~950ms, retriggered by [drawKey]);
// range morph interpolates resampled points (~450ms);
// scrub: press/drag → spring-chased crosshair (stiffness 400) + ring dot +
// dark pill tooltip (value + date). [onScrubIndex] receives the index into the
// parent's [points] list (null = released) so parents can mirror the scrubbed
// value. NO hint text.
// ---------------------------------------------------------------------------

@Composable
fun ZenChart(
    points: List<Pair<Long, Double>>,
    modifier: Modifier = Modifier,
    onScrubIndex: ((Int?) -> Unit)? = null,
    drawKey: Any? = null,
    formatValue: (Double) -> String = ::defaultChartValue,
    formatDate: (Long) -> String = ::defaultChartDate,
    chartHeight: Dp = 220.dp,
) {
    val reduceMotion = rememberReduceMotion()
    val density = LocalDensity.current
    val padX = with(density) { 6.dp.toPx() }

    // ---- Range morph: resample old/new to a common count, interpolate ----
    var shown by remember { mutableStateOf(resamplePairs(points, points.size.coerceAtLeast(2))) }
    LaunchedEffect(points) {
        val target = resamplePairs(points, maxOf(shown.size, points.size, 2).coerceAtMost(240))
        val from = resamplePairs(shown, target.size)
        if (reduceMotion || from == target) {
            shown = target
        } else {
            // Top-level animate() was removed in recent animation-core — use Animatable.
            val morphAnim = Animatable(0f)
            morphAnim.animateTo(1f, tween(ZenMorphMs, easing = ZenEaseInOut)) {
                val t = value
                shown = from.mapIndexed { i, p ->
                    val q = target[i]
                    q.first to (p.second + (q.second - p.second) * t)
                }
            }
            shown = target
        }
    }

    // ---- Draw-in: dash reveal, retriggered by drawKey ----
    var drawT by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(drawKey) {
        if (reduceMotion) {
            drawT = 1f
        } else {
            drawT = 0f
            val drawAnim = Animatable(0f)
            drawAnim.animateTo(1f, tween(ZenDrawInMs, easing = ZenEaseOutCubic)) {
                drawT = value
            }
        }
    }

    // ---- Scrub state ----
    var chartW by remember { mutableFloatStateOf(0f) }
    var scrubIdx by remember { mutableStateOf<Int?>(null) }
    var scrubTarget by remember { mutableFloatStateOf(0f) }
    val scrubFrac = remember { Animatable(0f) }
    val scrubCallback = rememberUpdatedState(onScrubIndex)
    // Live count of the parent's points list (the gesture block reads this so the
    // reported index always addresses the parent's list, never the resampled one).
    var pointCount by remember { mutableIntStateOf(points.size) }
    LaunchedEffect(points) { pointCount = points.size }
    LaunchedEffect(scrubTarget) {
        if (reduceMotion) {
            scrubFrac.snapTo(scrubTarget)
        } else {
            scrubFrac.animateTo(scrubTarget, ZenSpringScrub)
        }
    }

    Box(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .onSizeChanged { chartW = it.width.toFloat() }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val n = shown.size
                        if (n < 2 || chartW <= 0f) return@awaitEachGesture
                        val idx = xToIndex(down.position.x, chartW, n, padX)
                        scrubIdx = idx
                        val target = idx / (n - 1f)
                        scrubTarget = target
                        // NOTE: scrubFrac is driven by LaunchedEffect(scrubTarget)
                        // below — snapTo can't be called from this restricted
                        // gesture scope.
                        scrubCallback.value?.invoke(indexToParent(idx, n, pointCount))
                        var released = false
                        while (!released) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull()
                            if (change == null || !change.pressed) {
                                released = true
                            } else {
                                val i2 = xToIndex(change.position.x, chartW, n, padX)
                                if (i2 != scrubIdx) {
                                    scrubIdx = i2
                                    scrubTarget = i2 / (n - 1f)
                                    scrubCallback.value?.invoke(indexToParent(i2, n, pointCount))
                                }
                                change.consume()
                            }
                        }
                        scrubIdx = null
                        scrubCallback.value?.invoke(null)
                    }
                },
        ) {
            val n = shown.size
            if (n == 0) return@Canvas
            val topPad = 14.dp.toPx()
            val botPad = 6.dp.toPx()
            val plotW = size.width - 2f * padX
            val plotH = size.height - topPad - botPad
            if (plotW <= 0f || plotH <= 0f) return@Canvas
            val min = shown.minOf { it.second }
            val max = shown.maxOf { it.second }
            val span = (max - min).takeIf { it > 1e-9 } ?: 1.0
            fun px(i: Int): Float = padX + if (n == 1) plotW / 2f else (i / (n - 1f)) * plotW
            fun py(v: Double): Float = topPad + (1f - ((v - min) / span).toFloat()) * plotH

            // 3 faint horizontal gridlines (6% white)
            val grid = Color.White.copy(alpha = 0.06f)
            val gridStroke = 1.dp.toPx()
            listOf(0.25f, 0.5f, 0.75f).forEach { f ->
                val gy = topPad + f * plotH
                drawLine(grid, Offset(padX, gy), Offset(size.width - padX, gy), gridStroke)
            }

            val linePath = Path().apply {
                shown.forEachIndexed { i, p ->
                    if (i == 0) moveTo(px(i), py(p.second)) else lineTo(px(i), py(p.second))
                }
            }
            // Area fill (~5% white), fades in with the draw-in
            val fillPath = Path().apply {
                addPath(linePath)
                lineTo(px(n - 1), topPad + plotH)
                lineTo(px(0), topPad + plotH)
                close()
            }
            drawPath(fillPath, ZenChartFill.copy(alpha = ZenChartFill.alpha * drawT))

            // Line with dash draw-in
            val measure = PathMeasure()
            measure.setPath(linePath, false)
            val len = measure.length
            val effect =
                if (drawT < 1f && len > 0f) {
                    PathEffect.dashPathEffect(floatArrayOf(len, len), len * (1f - drawT))
                } else {
                    null
                }
            drawPath(
                path = linePath,
                color = ZenChartLine,
                style = Stroke(
                    width = 1.6.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = effect,
                ),
            )

            // Scrub crosshair + ring dot
            val idx = scrubIdx
            if (idx != null && idx in shown.indices) {
                val cx = padX + scrubFrac.value * plotW
                val cy = py(shown[idx].second)
                drawLine(
                    color = Color.White.copy(alpha = 0.35f),
                    start = Offset(cx, topPad - 6.dp.toPx()),
                    end = Offset(cx, topPad + plotH),
                    strokeWidth = 1.dp.toPx(),
                )
                val dotR = 7.dp.toPx()
                drawCircle(ZenBg, dotR, Offset(cx, cy))
                drawCircle(ZenText, dotR, Offset(cx, cy), style = Stroke(2.dp.toPx()))
            }
        }

        // Tooltip pill follows the spring-chased crosshair
        val idx = scrubIdx
        if (idx != null && idx in shown.indices && chartW > 0f) {
            val dotX = padX + scrubFrac.value * (chartW - 2f * padX)
            var pillW by remember { mutableIntStateOf(0) }
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .onSizeChanged { pillW = it.width }
                    .offset {
                        val half = pillW / 2f
                        val x = (dotX - half).coerceIn(0f, max(0f, chartW - pillW))
                        IntOffset(x.roundToInt(), with(density) { 4.dp.toPx() }.roundToInt())
                    }
                    .background(Color(0xFF17171A), RoundedCornerShape(10.dp))
                    .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = formatValue(shown[idx].second),
                        style = ZenType.Num.copy(fontWeight = FontWeight.Bold, color = ZenText).tnum(),
                        maxLines = 1,
                    )
                    Text(
                        text = formatDate(shown[idx].first),
                        style = TextStyle(
                            fontSize = 10.sp,
                            letterSpacing = 1.5.sp,
                            color = ZenMuted,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Linear resample of (time, value) pairs to [n] points; timestamps snap to nearest. */
private fun resamplePairs(points: List<Pair<Long, Double>>, n: Int): List<Pair<Long, Double>> {
    val count = n.coerceAtLeast(0)
    if (points.isEmpty() || count <= 0) return emptyList()
    if (points.size == count) return points.toList()
    if (points.size == 1 || count == 1) return List(count) { points[0] }
    return List(count) { i ->
        val pos = i.toDouble() * (points.size - 1) / (count - 1)
        val lo = pos.toInt().coerceAtMost(points.size - 2)
        val t = pos - lo
        val a = points[lo]
        val b = points[lo + 1]
        (if (t < 0.5) a.first else b.first) to (a.second + (b.second - a.second) * t)
    }
}

private fun xToIndex(x: Float, w: Float, n: Int, padX: Float): Int {
    if (n < 2 || w <= 0f) return 0
    val frac = ((x - padX) / (w - 2f * padX)).coerceIn(0f, 1f)
    return (frac * (n - 1)).roundToInt()
}

/**
 * Maps an index in the internally resampled display list back onto the parent's
 * [points] list. Identity in steady state; nearest-point during the 450ms morph.
 */
private fun indexToParent(i: Int, shownN: Int, parentN: Int): Int {
    if (parentN < 2 || shownN < 2) return 0
    if (shownN == parentN) return i.coerceIn(0, parentN - 1)
    return ((i.toFloat() / (shownN - 1)) * (parentN - 1)).roundToInt()
        .coerceIn(0, parentN - 1)
}

private fun defaultChartValue(v: Double): String {
    val s = "%.2f".format(Locale.US, v)
    return s.trimEnd('0').trimEnd('.')
}

private val ChartDateFmt = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)

private fun defaultChartDate(ts: Long): String =
    Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).format(ChartDateFmt)

// ---------------------------------------------------------------------------
// AssetRow — name (ZenBody) + sym small-caps under; right: price (ZenNum) +
// change (ZenSmallNum, colored). Hairline divider. Whole row clickable.
// ---------------------------------------------------------------------------

@Composable
fun AssetRow(
    name: String,
    symbol: String,
    price: String,
    changeText: String,
    changeUp: Boolean?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (() -> Unit)? = null,
    sharedKey: String? = null,
) {
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(Modifier.padding(end = 12.dp)) { icon() }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = ZenType.Body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = symbol.uppercase(Locale.ENGLISH),
                    style = ZenType.Label,
                    maxLines = 1,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = price,
                    style = ZenType.Num.tnum(),
                    maxLines = 1,
                    modifier = Modifier.zenSharedPrice(sharedKey),
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = changeText,
                    style = ZenType.SmallNum.copy(color = when (changeUp) { true -> ZenUp; false -> ZenDown; null -> ZenMuted }).tnum(),
                    maxLines = 1,
                )
            }
        }
        HorizontalDivider(color = ZenHairline, thickness = 1.dp)
    }
}

// ---------------------------------------------------------------------------
// MarketRow — strict grid: sym 40dp / name weight ellipsis / spark 52dp /
// price (min 78dp, grows — never truncated) / change 54dp, 8dp gaps.
// Sparkline is monochrome ZenFaint — NEVER green/red. Color only on the
// change %. The NAME is the sacrificial flexible column (ellipsized); the
// price always renders its full number (2026-09-29: long IRT strings like
// IRT24,401,200 were being clipped by the old fixed 78dp width).
// ---------------------------------------------------------------------------

@Composable
fun MarketRow(
    symbol: String,
    name: String,
    spark: List<Double>,
    price: String,
    changeText: String,
    changeUp: Boolean?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    sharedKey: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = symbol.uppercase(Locale.ENGLISH),
            style = TextStyle(
                fontSize = 11.sp,
                letterSpacing = 2.sp,
                fontWeight = FontWeight.SemiBold,
                color = ZenMuted,
            ),
            maxLines = 1,
            modifier = Modifier.width(40.dp),
        )
        Text(
            text = name,
            style = ZenType.Body,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        ZenSparkline(
            values = spark,
            modifier = Modifier
                .width(52.dp)
                .height(28.dp),
        )
        Text(
            text = price,
            style = ZenType.Num.tnum(),
            maxLines = 1,
            textAlign = TextAlign.End,
            modifier = Modifier
                .widthIn(min = 78.dp)
                .zenSharedPrice(sharedKey),
        )
        Text(
            text = changeText,
            style = ZenType.SmallNum.copy(color = when (changeUp) { true -> ZenUp; false -> ZenDown; null -> ZenMuted }).tnum(),
            maxLines = 1,
            textAlign = TextAlign.End,
            modifier = Modifier.width(54.dp),
        )
    }
}

/** Monochrome 1.5dp ZenFaint polyline. Never colored. */
@Composable
fun ZenSparkline(
    values: List<Double>,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        if (values.size < 2) return@Canvas
        val min = values.minOrNull() ?: return@Canvas
        val max = values.maxOrNull() ?: return@Canvas
        val span = (max - min).takeIf { it > 1e-9 } ?: 1.0
        val stepX = size.width / (values.size - 1)
        val path = Path().apply {
            values.forEachIndexed { i, v ->
                val x = i * stepX
                val y = (size.height - ((v - min) / span) * size.height).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
        drawPath(
            path = path,
            color = ZenFaint,
            style = Stroke(
                width = 1.5.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}

// ---------------------------------------------------------------------------
// ZenSheet — bottom sheet: ZenSurface, 24dp top radius, grab handle,
// 55% black scrim, spring entrance (stiffness 300). Scrim tap, back press,
// and drag-down dismiss. Wrap in AnimatedVisibility for an exit animation.
// ---------------------------------------------------------------------------

@Composable
fun ZenSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }

    val slideSpec: AnimationSpec<Dp> =
        if (reduceMotion) tween(0) else spring(stiffness = 300f)
    val slide by animateDpAsState(
        targetValue = if (entered) 0.dp else 480.dp,
        animationSpec = slideSpec,
        label = "zenSheetSlide",
    )
    val scrim by animateFloatAsState(
        targetValue = if (entered) 0.55f else 0f,
        animationSpec = if (reduceMotion) tween(0) else tween(350),
        label = "zenSheetScrim",
    )
    val dragPx = remember { Animatable(0f) }
    val dismissThresholdPx = with(density) { 96.dp.toPx() }

    BackHandler(onBack = onDismiss)
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrim))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        Column(
            modifier = modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .offset {
                    val base = with(density) { slide.toPx() }
                    IntOffset(0, (base + dragPx.value).roundToInt())
                }
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta ->
                        scope.launch {
                            dragPx.snapTo((dragPx.value + delta).coerceAtLeast(0f))
                        }
                    },
                    onDragStopped = { velocity ->
                        scope.launch {
                            if (dragPx.value > dismissThresholdPx || velocity > 900f) {
                                onDismiss()
                            } else {
                                dragPx.animateTo(0f, spring(stiffness = 400f))
                            }
                        }
                    },
                )
                .background(ZenSurface, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .padding(bottom = 20.dp),
        ) {
            ZenGrabHandle()
            content()
        }
    }
}

@Composable
private fun ZenGrabHandle(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 36.dp, height = 4.dp)
                .background(Color(0x3DFFFFFF), RoundedCornerShape(2.dp)),
        )
    }
}

// ---------------------------------------------------------------------------
// ZenButton — primary = ZenText fill + ZenBg text; secondary = 1dp
// 22%-white outline + ZenText. 14dp radius, 11sp / 3sp tracking labels.
// Press = scale 0.96 + haptic.
// ---------------------------------------------------------------------------

@Composable
fun ZenButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = tween(120),
        label = "zenButtonPress",
    )
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .alpha(if (enabled) 1f else 0.4f)
            .clip(shape)
            .background(if (primary) ZenText else Color.Transparent, shape)
            .then(
                if (primary) Modifier
                else Modifier.border(1.dp, Color(0x38FFFFFF), shape),
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            )
            .padding(horizontal = 24.dp, vertical = 15.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text.uppercase(Locale.ENGLISH),
            style = TextStyle(
                fontSize = 11.sp,
                letterSpacing = 3.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (primary) ZenBg else ZenText,
            ),
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------------------
// ZenBottomNav — text tabs (10sp, 3sp tracking). Active = ZenText + 4dp
// gliding dot (spring ~450ms); inactive = ZenFaint. 24dp bottom margin.
// ---------------------------------------------------------------------------

@Composable
fun ZenBottomNav(
    tabs: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReduceMotion()
    var navW by remember { mutableFloatStateOf(0f) }
    var centers by remember { mutableStateOf(emptyMap<String, Float>()) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { navW = it.width.toFloat() }
            .padding(bottom = 24.dp),
    ) {
        Row(Modifier.fillMaxWidth()) {
            tabs.forEach { tab ->
                val isSelected = tab == selected
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSelect(tab) }
                        .onGloballyPositioned { coords ->
                            centers = centers + (tab to (coords.positionInParent().x + coords.size.width / 2f))
                        }
                        .padding(top = 14.dp, bottom = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = tab.uppercase(Locale.ENGLISH),
                        style = TextStyle(
                            fontSize = 10.sp,
                            letterSpacing = 3.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isSelected) ZenText else ZenFaint,
                        ),
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(8.dp))
                    Spacer(Modifier.height(4.dp)) // reserved slot for the gliding dot
                }
            }
        }
        val targetX = centers[selected]
        if (targetX != null && navW > 0f) {
            val dotX by animateFloatAsState(
                targetValue = targetX,
                animationSpec = if (reduceMotion) tween(0) else spring(stiffness = 700f, dampingRatio = 0.75f),
                label = "zenNavDot",
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
                    .offset { IntOffset((dotX - navW / 2f).roundToInt(), 0) }
                    .size(4.dp)
                    .background(ZenText, CircleShape),
            )
        }
    }
}
