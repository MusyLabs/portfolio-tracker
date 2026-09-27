package com.pouya.portfolio.core.design

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// ---------------------------------------------------------------------------
// Zen design tokens — dark-only. Approved 2026-09-27 (ZEN_DESIGN.md).
// ---------------------------------------------------------------------------

val ZenBg = Color(0xFF08080A)
val ZenSurface = Color(0xFF101013)
val ZenText = Color(0xFFF0F0F2)
val ZenMuted = Color(0xFF8E8E93)
val ZenFaint = Color(0xFF52525A)
val ZenHairline = Color(0x12FFFFFF)
val ZenUp = Color(0xFF4ADE80)
val ZenDown = Color(0xFFF87171)
val ZenChartLine = Color(0xFFE5E5E5)
val ZenChartFill = Color(0x0DFFFFFF)

/** Zen typography scale. Apply `.tnum()` wherever numerals appear. */
object ZenType {
    /** 10sp, 4sp letter-spacing, uppercase. Section headers. */
    val Label = TextStyle(
        fontSize = 10.sp,
        letterSpacing = 4.sp,
        color = ZenFaint,
    )

    /** 52sp Thin, -2sp tracking. THE number. */
    val Hero = TextStyle(
        fontSize = 52.sp,
        fontWeight = FontWeight.Thin,
        letterSpacing = (-2).sp,
        color = ZenText,
    )

    /** 24sp ExtraLight muted. Currency symbol inside the hero. */
    val HeroUnit = TextStyle(
        fontSize = 24.sp,
        fontWeight = FontWeight.ExtraLight,
        color = ZenMuted,
    )

    /** 20sp Bold. Screen titles. */
    val Title = TextStyle(
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
        color = ZenText,
    )

    /** 13.5sp SemiBold. Row names. */
    val Body = TextStyle(
        fontSize = 13.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = ZenText,
    )

    /** 13sp SemiBold, tabular. Prices. */
    val Num = TextStyle(
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = ZenText,
    )

    /** 11sp, tabular. Change %. */
    val SmallNum = TextStyle(
        fontSize = 11.sp,
        color = ZenMuted,
    )
}

private val ZenScheme = darkColorScheme(
    background = ZenBg,
    surface = ZenSurface,
    surfaceVariant = ZenSurface,
    primary = ZenText,
    error = ZenDown,
    onBackground = ZenText,
    onSurface = ZenText,
    onSurfaceVariant = ZenMuted,
    outline = ZenHairline,
)

@Composable
fun PortfolioTheme(content: @Composable () -> Unit) {
    // Dark-only: the Zen system has no light variant by design.
    MaterialTheme(
        colorScheme = ZenScheme,
        content = content,
    )
}

// ---------------------------------------------------------------------------
// ---------------------------------------------------------------------------
// NOTE: the legacy pre-Zen palette aliases were removed once the rewrite
// finished — no file references them anymore. New code uses Zen* tokens.
// ---------------------------------------------------------------------------
