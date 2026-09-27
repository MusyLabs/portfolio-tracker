package com.pouya.portfolio.data.model

/** Asset class covering crypto, fiat, gold, coins, TSE, commodities and stocks. */
enum class AssetType {
    CRYPTO,
    FIAT,
    GOLD,
    COIN,
    BOURSE,
    COMMODITY,
    STOCK,
    /** Legacy alias kept for the bundled tse_cache.json ids. */
    TSE,
}

data class Asset(
    val id: String,
    val symbolFa: String,
    val symbolEn: String,
    val type: AssetType,
)

/**
 * Per-crypto identifiers used by the fallback chain:
 * Binance symbol / Kraken pair / CoinGecko id / CoinPaprika id.
 */
data class CryptoRef(
    val assetId: String,
    val binanceSymbol: String,
    val krakenPair: String,
    val geckoId: String,
    val paprikaId: String,
)

object DefaultAssets {

    /** Mirror ids of the v2 asset list (see core.ui.Assets.all; wti is widget-only). */
    val all: List<Asset> = listOf(
        Asset("btc", "بیت‌کوین", "Bitcoin", AssetType.CRYPTO),
        Asset("eth", "اتریوم", "Ethereum", AssetType.CRYPTO),
        Asset("usd", "دلار آمریکا", "US Dollar", AssetType.FIAT),
        Asset("eur", "یورو", "Euro", AssetType.FIAT),
        Asset("gbp", "پوند انگلیس", "British Pound", AssetType.FIAT),
        Asset("gold18", "طلای ۱۸ عیار", "Gold 18K", AssetType.GOLD),
        Asset("coin", "سکه امامی", "Emami Coin", AssetType.COIN),
        Asset("ayar", "صندوق طلای عیار", "Ayar Gold ETF", AssetType.BOURSE),
        Asset("kahroba", "صندوق طلای کهربا", "Kahroba Gold ETF", AssetType.BOURSE),
        Asset("brent", "نفت برنت", "Brent Crude", AssetType.COMMODITY),
        Asset("wti", "نفت وست تگزاس", "WTI Crude", AssetType.COMMODITY),
        Asset("aapl", "اپل", "Apple", AssetType.STOCK),
        Asset("msft", "مایکروسافت", "Microsoft", AssetType.STOCK),
        Asset("nvda", "انویدیا", "NVIDIA", AssetType.STOCK),
        Asset("tsla", "تسلا", "Tesla", AssetType.STOCK),
        Asset("amzn", "آمازون", "Amazon", AssetType.STOCK),
    )

    val byId: Map<String, Asset> = all.associateBy { it.id }

    /** BrsApi-backed ids (fiat + gold + coin) refreshed with one call. */
    val iranIds: List<String> = listOf("usd", "eur", "gbp", "gold18", "coin")

    val cryptoRefs: List<CryptoRef> = listOf(
        CryptoRef("btc", "BTCUSDT", "XBTUSD", "bitcoin", "btc-bitcoin"),
        CryptoRef("eth", "ETHUSDT", "ETHUSD", "ethereum", "eth-ethereum"),
    )

    val cryptoRefById: Map<String, CryptoRef> = cryptoRefs.associateBy { it.assetId }

    /** TSE insCodes (funds are the live ones; legacy bundled ids keep theirs). */
    val tseInsCode: Map<String, String> = mapOf(
        "ayar" to "34144395039913458",
        "kahroba" to "25559236668122210",
        "FOOLAD" to "35558997086503430",
        "FAMELI" to "35425587644337450",
        "SHASTA" to "49579002138234774",
        "KHODRO" to "35760371028581470",
        "VBMLT" to "778253364357513",
    )
}
