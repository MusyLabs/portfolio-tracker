package com.pouya.portfolio.feature.portfolio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pouya.portfolio.core.design.RangeChips
import com.pouya.portfolio.core.design.ZenButton
import com.pouya.portfolio.core.design.ZenDown
import com.pouya.portfolio.core.design.ZenFaint
import com.pouya.portfolio.core.design.ZenHairline
import com.pouya.portfolio.core.design.ZenLabel
import com.pouya.portfolio.core.design.ZenSheet
import com.pouya.portfolio.core.design.ZenSurface
import com.pouya.portfolio.core.design.ZenText
import com.pouya.portfolio.core.design.ZenType
import com.pouya.portfolio.core.design.tnum
import com.pouya.portfolio.core.i18n.Lang
import com.pouya.portfolio.core.i18n.Strings
import com.pouya.portfolio.core.ui.AssetIcon
import com.pouya.portfolio.core.ui.Assets
import com.pouya.portfolio.core.ui.TxRecord
import com.pouya.portfolio.core.ui.TxType
import com.pouya.portfolio.core.ui.UiAsset
import com.pouya.portfolio.core.util.CurrencyConverter
import java.util.UUID
import kotlinx.coroutines.launch

/**
 * Zen add-transaction sheet. Same contract + save logic as before:
 * amount (required, > 0), optional price in the base currency converted
 * back to USD on save, then [onDone].
 */
@Composable
fun AddTxSheet(
    preselectedAssetId: String?,
    onDone: () -> Unit,
    onDismiss: () -> Unit,
    factory: PortfolioViewModelFactory? = null,
) {
    val ctx = LocalContext.current.applicationContext
    val vm: PortfolioViewModel = viewModel(
        factory = factory ?: PortfolioViewModelFactory(ctx),
    )
    val ui by vm.state.collectAsStateWithLifecycle()
    val fa = ui.lang == Lang.FA
    val scope = rememberCoroutineScope()

    var assetId by remember { mutableStateOf(preselectedAssetId?.takeIf { it in Assets.byId } ?: Assets.all.first().id) }
    var isBuy by remember { mutableStateOf(true) }
    var amountText by remember { mutableStateOf("") }
    var priceText by remember { mutableStateOf("") }
    var assetExpanded by remember { mutableStateOf(false) }
    var errorKey by remember { mutableStateOf<String?>(null) }

    val asset: UiAsset = Assets.byId[assetId] ?: Assets.all.first()

    val buyLabel = Strings.s(Strings.BUY, ui.lang)
    val sellLabel = Strings.s(Strings.SELL, ui.lang)

    // Cap sheet height so the scrollable content can't push the sheet
    // past the top of the screen.
    val maxSheetH = (LocalConfiguration.current.screenHeightDp * 0.92f).dp

    ZenSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetH)
                .padding(horizontal = 26.dp)
                .imePadding()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Column {
                ZenLabel(text = Strings.s(Strings.ADD_TX, ui.lang))
                Spacer(Modifier.height(6.dp))
                // Localized asset name as the sheet title.
                Text(
                    text = Assets.name(asset, fa),
                    style = ZenType.Title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Asset picker: full Assets.all dropdown, Zen rows.
            Column {
                ZenLabel(text = Strings.s(Strings.SELECT_ASSET, ui.lang))
                Spacer(Modifier.height(4.dp))
                Box {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { assetExpanded = true }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AssetIcon(asset = asset)
                        Text(
                            text = Assets.name(asset, fa) + " (${asset.symbol})",
                            style = ZenType.Body,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "▾",
                            style = TextStyle(color = ZenFaint, fontSize = 14.sp),
                            maxLines = 1,
                        )
                    }
                    DropdownMenu(
                        expanded = assetExpanded,
                        onDismissRequest = { assetExpanded = false },
                        containerColor = ZenSurface,
                    ) {
                        Assets.all.forEach { a ->
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        AssetIcon(asset = a)
                                        Text(
                                            text = Assets.name(a, fa) + " (${a.symbol})",
                                            style = ZenType.Body,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                },
                                onClick = {
                                    assetId = a.id
                                    assetExpanded = false
                                },
                                colors = MenuDefaults.itemColors(textColor = ZenText),
                            )
                        }
                    }
                }
                HorizontalDivider(color = ZenHairline, thickness = 1.dp)
            }

            // BUY/SELL text toggle — active option underlined.
            RangeChips(
                ranges = listOf(buyLabel, sellLabel),
                selected = if (isBuy) buyLabel else sellLabel,
                onSelect = { isBuy = it == buyLabel },
            )

            // Amount — huge thin numerals, transparent, no underline.
            Column {
                ZenLabel(text = Strings.s(Strings.AMOUNT, ui.lang))
                Spacer(Modifier.height(4.dp))
                BasicTextField(
                    value = amountText,
                    onValueChange = { amountText = it.trim() },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = 52.sp,
                        fontWeight = FontWeight.Thin,
                        letterSpacing = (-2).sp,
                        color = ZenText,
                        textAlign = TextAlign.Center,
                    ).tnum(),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (amountText.isEmpty()) {
                                Text(
                                    text = "0",
                                    style = TextStyle(
                                        fontSize = 52.sp,
                                        fontWeight = FontWeight.Thin,
                                        letterSpacing = (-2).sp,
                                        color = ZenFaint,
                                        textAlign = TextAlign.Center,
                                    ).tnum(),
                                    maxLines = 1,
                                )
                            }
                            inner()
                        }
                    },
                )
                HorizontalDivider(color = ZenHairline, thickness = 1.dp)
            }

            // Optional price in the base currency — smaller field.
            Column {
                ZenLabel(
                    text = Strings.sArg(Strings.PRICE_OPTIONAL_UNIT, ui.base, ui.lang),
                )
                Spacer(Modifier.height(6.dp))
                BasicTextField(
                    value = priceText,
                    onValueChange = { priceText = it.trim() },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ZenText,
                        textAlign = TextAlign.Center,
                    ).tnum(),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (priceText.isEmpty()) {
                                Text(
                                    text = "—",
                                    style = TextStyle(
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ZenFaint,
                                        textAlign = TextAlign.Center,
                                    ),
                                    maxLines = 1,
                                )
                            }
                            inner()
                        }
                    },
                )
            }

            if (errorKey != null) {
                Text(
                    text = Strings.s(errorKey!!, ui.lang),
                    style = TextStyle(
                        fontSize = 12.sp,
                        color = ZenDown,
                    ),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            ZenButton(
                text = Strings.s(Strings.SAVE, ui.lang),
                onClick = {
                    val amount = amountText.replace(',', '.').toDoubleOrNull()
                    if (amount == null || amount <= 0) {
                        errorKey = Strings.ERR_AMOUNT
                        return@ZenButton
                    }
                    val priceBase = if (priceText.isBlank()) {
                        null
                    } else {
                        val p = priceText.replace(',', '.').toDoubleOrNull()
                        if (p == null || p <= 0) {
                            errorKey = Strings.ERR_PRICE
                            return@ZenButton
                        }
                        p
                    }
                    errorKey = null
                    scope.launch {
                        val priceUsd = priceBase?.let { pb ->
                            CurrencyConverter.convert(pb, ui.base, "USD", ui.usdToIrt, ui.eurToUsd)
                        }
                        val tx = TxRecord(
                            id = UUID.randomUUID().toString(),
                            assetId = assetId,
                            type = if (isBuy) TxType.BUY else TxType.SELL,
                            amount = amount,
                            priceUsd = priceUsd,
                            ts = System.currentTimeMillis(),
                        )
                        vm.store.addTx(tx)
                        // Fresh portfolio data — re-render the Balance widgets.
                        com.pouya.portfolio.widget.BalanceWidgetProvider.updateAll(ctx)
                        onDone()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                primary = true,
            )

            // Balance out ZenSheet's 20dp bottom padding so the button
            // doesn't sit tight against the handle area on tall sheets.
            Spacer(Modifier.height(2.dp))
        }
    }
}
