package com.pouya.portfolio.baselineprofile

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Startup + first-scroll journey for the portfolio app (skydoves/generating-
 * baseline-profiles: MUST profile startup AND at least one scroll —
 * startup-only profiles leave the grid's first scroll uncompiled).
 *
 * Targets resolve via testTags: "market_grid" (MarketScreen TileGrid) and
 * "history_chart" (HistoryChart canvas). Gesture margins keep flings off the
 * system gesture area.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun startupAndScroll() = rule.collect(
        packageName = "com.pouya.portfolio",
    ) {
        // Cold start → market grid first paint.
        pressHome()
        startActivityAndWait()

        // Scroll the 7-row market grid down and back (precompiles tile
        // composition + sparkline draw paths).
        device.findObject(androidx.test.uiautomator.By.res("market_grid"))?.let { grid ->
            grid.setGestureMargin(device.displayWidth / 5)
            grid.fling(androidx.test.uiautomator.Direction.DOWN)
            grid.fling(androidx.test.uiautomator.Direction.UP)
        }

        // Open the first tile (detail screen compiles chart entry paths),
        // scrub the chart briefly, then back to the grid. Click the visible
        // center of the grid = first tile (top-left cell on a 2-column grid).
        val grid = device.findObject(androidx.test.uiautomator.By.res("market_grid"))
        grid?.click(grid.visibleCenter)
        device.waitForIdle()
        device.findObject(androidx.test.uiautomator.By.res("history_chart"))?.let { chart ->
            chart.setGestureMargin(device.displayWidth / 5)
            chart.swipe(
                androidx.test.uiautomator.Direction.RIGHT,
                0.4f,
            )
        }
        device.pressBack()
    }
}

/**
 * A/B measurement harness (run manually or in CI on a managed device):
 * startup median with the profile (Require) vs without (None). Fails loudly
 * when the profile is missing — UseIfAvailable would silently measure an
 * unprofiled build.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class StartupBenchmarks {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun startupWithProfile() = startup(CompilationMode.Partial())

    @Test
    fun startupWithoutProfile() = startup(CompilationMode.None())

    private fun startup(compilationMode: CompilationMode) = rule.measureRepeated(
        packageName = "com.pouya.portfolio",
        metrics = listOf(StartupTimingMetric()),
        iterations = 10,
        startupMode = StartupMode.COLD,
        compilationMode = compilationMode,
    ) {
        pressHome()
        startActivityAndWait()
    }

    @Test
    fun gridScrollFrameTiming() = rule.measureRepeated(
        packageName = "com.pouya.portfolio",
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.Partial(),
    ) {
        pressHome()
        startActivityAndWait()
        device.findObject(androidx.test.uiautomator.By.res("market_grid"))?.let { grid ->
            grid.setGestureMargin(device.displayWidth / 5)
            grid.fling(androidx.test.uiautomator.Direction.DOWN)
            grid.fling(androidx.test.uiautomator.Direction.UP)
        }
    }
}
