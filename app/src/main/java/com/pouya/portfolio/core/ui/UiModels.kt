package com.pouya.portfolio.core.ui

enum class AssetKind { CRYPTO, FIAT, GOLD, COIN, BOURSE, COMMODITY, STOCK }

data class UiAsset(
    val id: String,
    val symbol: String,
    val fa: String,
    val en: String,
    val kind: AssetKind,
    val slug: String? = null,
)

object Assets {
    /** The v2 asset list — exactly these 15 ids. */
    val all: List<UiAsset> = listOf(
        UiAsset("btc", "BTC", "بیت‌کوین", "Bitcoin", AssetKind.CRYPTO, "btc"),
        UiAsset("eth", "ETH", "اتریوم", "Ethereum", AssetKind.CRYPTO, "eth"),
        UiAsset("usd", "USD", "دلار آمریکا", "US Dollar", AssetKind.FIAT),
        UiAsset("eur", "EUR", "یورو", "Euro", AssetKind.FIAT),
        UiAsset("gbp", "GBP", "پوند انگلیس", "British Pound", AssetKind.FIAT),
        UiAsset("gold18", "G18", "طلای ۱۸ عیار", "Gold 18K", AssetKind.GOLD),
        UiAsset("coin", "COIN", "سکه امامی", "Emami Coin", AssetKind.COIN),
        UiAsset("ayar", "AYAR", "عیار", "Ayar Gold ETF", AssetKind.BOURSE),
        UiAsset("kahroba", "KAHROBA", "کهربا", "Kahroba Gold ETF", AssetKind.BOURSE),
        UiAsset("brent", "BRENT", "نفت برنت", "Brent Crude", AssetKind.COMMODITY),
        UiAsset("aapl", "AAPL", "اپل", "Apple", AssetKind.STOCK),
        UiAsset("msft", "MSFT", "مایکروسافت", "Microsoft", AssetKind.STOCK),
        UiAsset("nvda", "NVDA", "انویدیا", "NVIDIA", AssetKind.STOCK),
        UiAsset("tsla", "TSLA", "تسلا", "Tesla", AssetKind.STOCK),
        UiAsset("amzn", "AMZN", "آمازون", "Amazon", AssetKind.STOCK),
    )

    val byId: Map<String, UiAsset> = all.associateBy { it.id }

    fun name(asset: UiAsset, fa: Boolean): String = if (fa) asset.fa else asset.en
}

/** Single market quote, always normalized to USD. */
data class Quote(
    val id: String,
    val priceUsd: Double,
    val change24h: Double,
    /** Direct IRT price when the asset is Iran-priced and no USD rate was available. */
    val irtPrice: Double? = null,
) {
    /**
     * Best usable USD price for valuation: the live USD rate, or — for
     * Iran-priced assets published with priceUsd = 0 (no usable USD rate at
     * fetch time) — the direct IRT quote divided by the current USD/IRT rate.
     * Null = genuinely unpriced this snapshot.
     */
    fun effectiveUsd(usdToIrt: Double): Double? {
        if (priceUsd > 0.0) return priceUsd
        val irt = irtPrice?.takeIf { it > 0.0 } ?: return null
        return if (usdToIrt > 0.0) irt / usdToIrt else null
    }
}

/** Result of one market fetch. Null = offline, keep cache. */
data class Snapshot(
    val quotes: List<Quote>,
    val usdToIrt: Double,
    val eurToUsd: Double,
    val ts: Long,
)

enum class TxType { BUY, SELL }

data class TxRecord(
    val id: String,
    val assetId: String,
    val type: TxType,
    val amount: Double,
    /** Unit price normalized to USD. Null = entered without price. */
    val priceUsd: Double?,
    val ts: Long,
)

/**
 * Wiring point for the real market fetcher (built by the data layer step).
 * Leave null in UI-only builds: screens then render the cached/offline state.
 */
object MarketRegistry {
    @Volatile
    var fetcher: (suspend () -> Snapshot?)? = null

    /** Daily history provider; set by [com.pouya.portfolio.PortfolioApp]. */
    @Volatile
    var history: HistoryProvider? = null
}

/** Function-typed indirection so unit tests can stub history without Android. */
interface HistoryProvider {
    suspend fun getDaily(assetId: String, days: Int): List<Pair<Long, Double>>

    /**
     * Cache-first read (no network): the UI paints this instantly, then
     * revalidates via [refreshDaily]. Default delegates to [getDaily].
     */
    suspend fun getDailyCached(assetId: String, days: Int): List<Pair<Long, Double>> =
        getDaily(assetId, days)

    /** Background network revalidation of the cached series. */
    suspend fun refreshDaily(assetId: String, days: Int): List<Pair<Long, Double>> =
        getDaily(assetId, days)

    /**
     * Intraday points for the last 24 hours, native units, ascending by
     * time (v7.7 — feeds the true-24h % overlay). Default empty.
     */
    suspend fun getIntraday24h(assetId: String): List<Pair<Long, Double>> =
        emptyList()
}
