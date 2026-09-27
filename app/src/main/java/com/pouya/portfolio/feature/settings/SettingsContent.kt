package com.pouya.portfolio.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pouya.portfolio.core.design.ZenBg
import com.pouya.portfolio.core.design.ZenFaint
import com.pouya.portfolio.core.design.ZenHairline
import com.pouya.portfolio.core.design.ZenLabel
import com.pouya.portfolio.core.design.ZenMuted
import com.pouya.portfolio.core.design.ZenText
import com.pouya.portfolio.core.design.ZenType
import com.pouya.portfolio.core.design.tnum
import com.pouya.portfolio.core.i18n.Lang
import com.pouya.portfolio.core.i18n.Strings
import java.text.NumberFormat
import java.util.Locale

/**
 * Zen settings: currency selector, language selector, read-only FX rates,
 * and about/version. Selectors live here only — never on Market.
 *
 * [factory] override kept for tests/previews; signature is byte-compatible
 * with the previous version.
 */
@Composable
fun SettingsSections(
    modifier: Modifier = Modifier,
    factory: SettingsViewModelFactory? = null,
) {
    val ctx = LocalContext.current.applicationContext
    val vm: SettingsViewModel = viewModel(
        factory = factory ?: SettingsViewModelFactory(ctx),
    )
    val ui by vm.state.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ZenBg)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 26.dp)
            .padding(top = 24.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(30.dp),
    ) {
        SettingsBlock(title = Strings.s(Strings.BASE_CURRENCY, ui.lang)) {
            listOf("USD", "EUR", "IRT").forEach { code ->
                val label = when (code) {
                    "USD" -> Strings.s(Strings.USD, ui.lang)
                    "EUR" -> Strings.s(Strings.EUR, ui.lang)
                    else -> Strings.s(Strings.IRT, ui.lang)
                }
                // setBase also re-renders both widget families — keep calling it.
                ZenOptionRow(
                    label = "$label ($code)",
                    active = ui.base == code,
                    onClick = { vm.setBase(code) },
                )
            }
        }

        SettingsBlock(title = Strings.s(Strings.LANGUAGE, ui.lang)) {
            ZenOptionRow(
                label = "English",
                active = ui.lang == Lang.EN,
                onClick = { vm.setLang("en") },
            )
            ZenOptionRow(
                label = "فارسی",
                active = ui.lang == Lang.FA,
                onClick = { vm.setLang("fa") },
            )
        }

        SettingsBlock(title = Strings.s(Strings.DATA, ui.lang).uppercase(Locale.ENGLISH)) {
            ZenInfoRow(
                label = Strings.s(Strings.RATE_USD_IRT, ui.lang),
                value = formatRate(ui.usdToIrt),
            )
            ZenInfoRow(
                label = Strings.s(Strings.RATE_EUR_USD, ui.lang),
                value = formatRate(ui.eurToUsd),
            )
        }

        SettingsBlock(title = Strings.s(Strings.ABOUT, ui.lang)) {
            // AGP does not generate BuildConfig here — read the version from
            // the package manager at runtime instead (pure UI layer).
            val versionName = remember {
                try {
                    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "—"
                } catch (_: Exception) {
                    "—"
                }
            }
            ZenInfoRow(
                label = Strings.s(Strings.VERSION, ui.lang),
                value = versionName,
            )
        }
    }
}

/** Section header + hairline-separated rows, no cards, no elevation. */
@Composable
private fun SettingsBlock(
    title: String,
    content: @Composable () -> Unit,
) {
    Column {
        ZenLabel(text = title)
        Spacer(Modifier.height(6.dp))
        content()
    }
}

/** Full-width selector row: active = ZenText + dot, inactive = ZenFaint. */
@Composable
private fun ZenOptionRow(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onClick)
                .padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = ZenType.Body.copy(color = if (active) ZenText else ZenFaint),
                modifier = Modifier.weight(1f),
            )
            if (active) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(ZenText, CircleShape),
                )
            }
        }
        HorizontalDivider(color = ZenHairline, thickness = 1.dp)
    }
}

/** Muted read-only row: label left, value right. */
@Composable
private fun ZenInfoRow(
    label: String,
    value: String,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = ZenType.Body.copy(color = ZenMuted),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = value,
                style = TextStyle(
                    fontSize = 13.sp,
                    color = ZenFaint,
                ).tnum(),
                textAlign = TextAlign.End,
            )
        }
        HorizontalDivider(color = ZenHairline, thickness = 1.dp)
    }
}

/** Sensible rate formatting: grouping on, decimals shrink for big values. */
private fun formatRate(v: Double): String =
    if (v <= 0.0) {
        "—"
    } else {
        NumberFormat.getNumberInstance(Locale.US).apply {
            isGroupingUsed = true
            maximumFractionDigits = when {
                v >= 1000 -> 0
                v >= 10 -> 2
                else -> 4
            }
        }.format(v)
    }
