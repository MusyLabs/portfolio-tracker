package com.pouya.portfolio.core.i18n

import java.text.NumberFormat
import java.util.Locale

enum class Lang { FA, EN }

fun langOf(code: String): Lang = if (code == "en") Lang.EN else Lang.FA

/** All UI strings. fa default, en switchable at runtime without restart. */
object Strings {
    const val APP_NAME = "appName"
    const val MARKET = "market"
    const val PORTFOLIO = "portfolio"
    const val SETTINGS = "settings"
    const val BUY = "buy"
    const val SELL = "sell"
    const val AMOUNT = "amount"
    const val PRICE_OPTIONAL = "priceOptional"
    const val PNL = "pnl"
    const val BASE_CURRENCY = "baseCurrency"
    const val LANGUAGE = "language"
    const val OFFLINE = "offline"
    const val OFFLINE_DESC = "offlineDesc"
    const val RETRY = "retry"
    const val REFRESH = "refresh"
    const val UPDATED_AT = "updatedAt"
    const val JUST_NOW = "justNow"
    const val MIN_AGO = "minAgo"
    const val TOTAL_VALUE = "totalValue"
    const val TOTAL_PNL = "totalPnl"
    const val PROFIT = "profit"
    const val LOSS = "loss"
    const val ALLOCATION = "allocation"
    const val TX_HISTORY = "txHistory"
    const val ADD_TX = "addTx"
    const val SELECT_ASSET = "selectAsset"
    const val SAVE = "save"
    const val CANCEL = "cancel"
    const val DELETE = "delete"
    const val EMPTY_MARKET = "emptyMarket"
    const val EMPTY_PORTFOLIO = "emptyPortfolio"
    const val EMPTY_PORTFOLIO_HINT = "emptyPortfolioHint"
    const val ADD_FIRST_ASSET = "addFirstAsset"
    const val EMPTY_HISTORY = "emptyHistory"
    const val NO_INTRADAY = "noIntraday"
    const val USD = "usd"
    const val EUR = "eur"
    const val IRT = "irt"
    const val RATE_USD_IRT = "rateUsdIrt"
    const val RATE_EUR_USD = "rateEurUsd"
    const val RATE_UNKNOWN = "rateUnknown"
    const val ERR_AMOUNT = "errAmount"
    const val ERR_PRICE = "errPrice"
    const val CHANGE_24H = "change24h"
    const val ASSET_NAME = "assetName"
    const val VALUE = "value"
    const val NO_PRICE = "noPrice"
    const val ABOUT = "about"
    const val ABOUT_DESC = "aboutDesc"
    const val VERSION = "version"
    const val OK = "ok"
    const val MANUAL_RATES = "manualRates"
    const val AUTO_SAVE = "autoSave"
    const val PRICE_ENGINE = "priceEngine"
    const val NOT_SET = "notSet"
    const val SRC_CRYPTO = "srcCrypto"
    const val SRC_FIAT = "srcFiat"
    const val SRC_TSE = "srcTse"
    const val SRC_YAHOO = "srcYahoo"
    const val HISTORY = "history"
    const val HISTORY_ERROR = "historyError"
    const val RANGE_HIGH = "rangeHigh"
    const val RANGE_LOW = "rangeLow"
    const val QUICK_CONVERT = "quickConvert"
    const val ADD_TO_PORTFOLIO = "addToPortfolio"
    const val BACK = "back"
    const val PRICE_OPTIONAL_UNIT = "priceOptionalUnit"
    const val CHANGE_24H_A11Y = "change24hA11y"
    const val PORTFOLIO_VALUE_CHART = "portfolioValueChart"
    const val SCRUB_HINT = "scrubHint"
    const val LIVE = "live"
    const val DATA = "data"
    const val TODAY = "today"

    private val fa = mapOf(
        APP_NAME to "ردیاب پرتفوی",
        MARKET to "بازار",
        PORTFOLIO to "پورتفولیو",
        SETTINGS to "تنظیمات",
        BUY to "خرید",
        SELL to "فروش",
        AMOUNT to "مقدار",
        PRICE_OPTIONAL to "قیمت (اختیاری)",
        PNL to "سود/زیان",
        BASE_CURRENCY to "ارز پایه",
        LANGUAGE to "زبان",
        OFFLINE to "آفلاین",
        OFFLINE_DESC to "اتصال برقرار نیست؛ آخرین داده‌های ذخیره‌شده نمایش داده شده است.",
        RETRY to "تلاش مجدد",
        REFRESH to "به‌روزرسانی",
        UPDATED_AT to "آخرین به‌روزرسانی",
        JUST_NOW to "هم‌اکنون",
        MIN_AGO to "{n} دقیقه پیش",
        TOTAL_VALUE to "ارزش کل",
        TOTAL_PNL to "سود/زیان کل",
        PROFIT to "سود",
        LOSS to "زیان",
        ALLOCATION to "سهم دارایی‌ها",
        TX_HISTORY to "تاریخچه تراکنش‌ها",
        ADD_TX to "افزودن تراکنش",
        SELECT_ASSET to "انتخاب دارایی",
        SAVE to "ذخیره",
        CANCEL to "انصراف",
        DELETE to "حذف",
        EMPTY_MARKET to "داده‌ای برای نمایش نیست",
        EMPTY_PORTFOLIO to "هنوز تراکنشی ثبت نشده است",
        EMPTY_PORTFOLIO_HINT to "اولین تراکنش را ثبت کن تا ارزش کل، سود/زیان و سهم دارایی‌ها همین‌جا ساخته شود",
        ADD_FIRST_ASSET to "افزودن اولین دارایی",
        EMPTY_HISTORY to "تاریخچه‌ای وجود ندارد",
        NO_INTRADAY to "دادهٔ درون‌روزی برای این دارایی موجود نیست",
        USD to "دلار",
        EUR to "یورو",
        IRT to "تومان",
        RATE_USD_IRT to "نرخ دلار به تومان",
        RATE_EUR_USD to "نرخ یورو به دلار",
        RATE_UNKNOWN to "نامشخص",
        ERR_AMOUNT to "مقدار باید بیشتر از صفر باشد",
        ERR_PRICE to "قیمت باید خالی یا بیشتر از صفر باشد",
        CHANGE_24H to "تغییر ۲۴ ساعته",
        ASSET_NAME to "دارایی",
        VALUE to "ارزش",
        NO_PRICE to "بدون قیمت",
        ABOUT to "درباره",
        ABOUT_DESC to "ردیاب پرتفوی: قیمت لحظه‌ای بازار، سود و زیان و تخصیص دارایی‌ها در یک اپ تاریک و ساده.",
        VERSION to "نسخه",
        OK to "باشه",
        MANUAL_RATES to "نرخ‌های دستی",
        AUTO_SAVE to "تغییرات به‌صورت خودکار ذخیره می‌شوند",
        PRICE_ENGINE to "موتور قیمت",
        NOT_SET to "هنوز به‌روزرسانی نشده",
        SRC_CRYPTO to "ارزهای دیجیتال (دلار)",
        SRC_FIAT to "دلار/یورو/پوند، طلا و سکه (تومان)",
        SRC_TSE to "صندوق طلای عیار (بورس ایران)",
        SRC_YAHOO to "نفت و سهام آمریکایی (دلار)",
        HISTORY to "تاریخچه قیمت",
        HISTORY_ERROR to "بارگذاری تاریخچه ناموفق بود",
        RANGE_HIGH to "بیشترین بازه",
        RANGE_LOW to "کمترین بازه",
        QUICK_CONVERT to "تبدیل‌گر سریع",
        ADD_TO_PORTFOLIO to "افزودن به پورتفولیو",
        BACK to "بازگشت",
        PRICE_OPTIONAL_UNIT to "قیمت (اختیاری، %1\$s)",
        CHANGE_24H_A11Y to "%1\$s تغییر ۲۴ ساعته",
        PORTFOLIO_VALUE_CHART to "نمودار ارزش پورتفو",
        SCRUB_HINT to "برای دیدن مقدار هر نقطه، نمودار را لمس کنید یا بکشید",
        LIVE to "زنده",
        DATA to "داده‌ها",
        TODAY to "امروز",
    )

    private val en = mapOf(
        APP_NAME to "Portfolio Tracker",
        MARKET to "Market",
        PORTFOLIO to "Portfolio",
        SETTINGS to "Settings",
        BUY to "Buy",
        SELL to "Sell",
        AMOUNT to "Amount",
        PRICE_OPTIONAL to "Price (optional)",
        PNL to "P&L",
        BASE_CURRENCY to "Base currency",
        LANGUAGE to "Language",
        OFFLINE to "Offline",
        OFFLINE_DESC to "No connection; showing last cached data.",
        RETRY to "Retry",
        REFRESH to "Refresh",
        UPDATED_AT to "Last updated",
        JUST_NOW to "Just now",
        MIN_AGO to "{n} min ago",
        TOTAL_VALUE to "Total value",
        TOTAL_PNL to "Total P&L",
        PROFIT to "Profit",
        LOSS to "Loss",
        ALLOCATION to "Allocation",
        TX_HISTORY to "Transaction history",
        ADD_TX to "Add transaction",
        SELECT_ASSET to "Select asset",
        SAVE to "Save",
        CANCEL to "Cancel",
        DELETE to "Delete",
        EMPTY_MARKET to "No data to show",
        EMPTY_PORTFOLIO to "No transactions yet",
        EMPTY_PORTFOLIO_HINT to "Add your first transaction to build total value, P&L and asset allocation here",
        ADD_FIRST_ASSET to "Add first asset",
        EMPTY_HISTORY to "No history yet",
        NO_INTRADAY to "No intraday data for this asset",
        USD to "Dollar",
        EUR to "Euro",
        IRT to "Toman",
        RATE_USD_IRT to "USD to IRT rate",
        RATE_EUR_USD to "EUR to USD rate",
        RATE_UNKNOWN to "Unknown",
        ERR_AMOUNT to "Amount must be greater than zero",
        ERR_PRICE to "Price must be empty or greater than zero",
        CHANGE_24H to "24h change",
        ASSET_NAME to "Asset",
        VALUE to "Value",
        NO_PRICE to "No price",
        ABOUT to "About",
        ABOUT_DESC to "Portfolio Tracker: live market prices, P&L and asset allocation in a simple dark app.",
        VERSION to "Version",
        OK to "OK",
        MANUAL_RATES to "Manual rates",
        AUTO_SAVE to "Changes are saved automatically",
        PRICE_ENGINE to "Price engine",
        NOT_SET to "Not updated yet",
        SRC_CRYPTO to "Cryptocurrencies (USD)",
        SRC_FIAT to "USD/EUR/GBP, gold & coin (IRT)",
        SRC_TSE to "Ayar gold ETF (Iran bourse)",
        SRC_YAHOO to "Oil & US stocks (USD)",
        HISTORY to "Price history",
        HISTORY_ERROR to "Failed to load history",
        RANGE_HIGH to "High",
        RANGE_LOW to "Low",
        QUICK_CONVERT to "Quick converter",
        ADD_TO_PORTFOLIO to "Add to portfolio",
        BACK to "Back",
        PRICE_OPTIONAL_UNIT to "Price (optional, %1\$s)",
        CHANGE_24H_A11Y to "%1\$s 24h change",
        PORTFOLIO_VALUE_CHART to "Portfolio value",
        SCRUB_HINT to "Touch or drag the chart to see each point's value",
        LIVE to "Live",
        DATA to "Data",
        TODAY to "today",
    )

    fun s(key: String, lang: Lang): String {
        val map = if (lang == Lang.FA) fa else en
        return map[key] ?: en[key] ?: key
    }

    fun s(key: String, code: String): String = s(key, langOf(code))

    /** Localized "x min ago" with locale-correct digits. */
    fun minAgo(minutes: Long, lang: Lang): String {
        if (minutes < 1) return s(JUST_NOW, lang)
        val locale = if (lang == Lang.FA) Locale("fa", "IR") else Locale.US
        val n = NumberFormat.getIntegerInstance(locale).format(minutes)
        return s(MIN_AGO, lang).replace("{n}", n)
    }

    /** Formats a %1$s placeholder key with [arg]. */
    fun sArg(key: String, arg: String, lang: Lang): String =
        s(key, lang).replace("%1\$s", arg)
}
