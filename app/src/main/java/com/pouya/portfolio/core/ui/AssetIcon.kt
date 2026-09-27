package com.pouya.portfolio.core.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pouya.portfolio.R
import com.pouya.portfolio.core.design.ZenMuted

/**
 * Zen asset glyph: 16dp monochrome symbol (vector tinted ZenMuted, no chip).
 * Fully offline. Unknown ids fall back to the first letter of the symbol.
 * The iconRes() mapping is shared with the home-screen widget — keep in sync.
 */
@DrawableRes
fun iconRes(assetId: String): Int? = when (assetId) {
    "btc" -> R.drawable.ic_btc
    "eth" -> R.drawable.ic_eth
    "usd" -> R.drawable.ic_usd
    "eur" -> R.drawable.ic_eur
    "gbp" -> R.drawable.ic_gbp
    "gold18" -> R.drawable.ic_gold18
    "coin" -> R.drawable.ic_coin
    "ayar" -> R.drawable.ic_ayar
    "kahroba" -> R.drawable.ic_kahroba
    "brent" -> R.drawable.ic_brent
    "aapl" -> R.drawable.ic_aapl
    "msft" -> R.drawable.ic_msft
    "nvda" -> R.drawable.ic_nvda
    "tsla" -> R.drawable.ic_tsla
    "amzn" -> R.drawable.ic_amzn
    else -> null
}

@Composable
fun AssetIcon(asset: UiAsset, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        val res = iconRes(asset.id)
        if (res != null) {
            Image(
                painter = painterResource(id = res),
                // Decorative: the symbol text next to it already says who this
                // is — repeating it makes TalkBack read the asset twice.
                contentDescription = null,
                colorFilter = ColorFilter.tint(ZenMuted),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = asset.symbol.take(1).uppercase(),
                color = ZenMuted,
                fontSize = 11.sp,
            )
        }
    }
}
