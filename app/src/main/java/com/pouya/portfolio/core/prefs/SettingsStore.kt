package com.pouya.portfolio.core.prefs

import android.content.Context
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pouya.portfolio.core.ui.Quote
import com.pouya.portfolio.core.ui.Snapshot
import com.pouya.portfolio.core.ui.TxRecord
import com.pouya.portfolio.core.ui.TxType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.dataStore by preferencesDataStore("portfolio_settings")

/**
 * Single source of truth for settings, market cache and transactions.
 * Market + Portfolio + Widget all observe these flows, so a currency or
 * language change applies everywhere at once.
 *
 * v2: BrsApi/Navasan key entries were removed — the BrsApi key is embedded
 * in the data layer (private repo), nothing user-configurable remains.
 */
class SettingsStore private constructor(private val app: Context) {

    companion object {
        private val K_BASE = stringPreferencesKey("base_currency")
        private val K_LANG = stringPreferencesKey("language")
        private val K_USD_IRT = doublePreferencesKey("usd_to_irt")
        private val K_EUR_USD = doublePreferencesKey("eur_to_usd")
        private val K_CACHE = stringPreferencesKey("market_cache")
        private val K_TX = stringPreferencesKey("tx_list")

        @Volatile
        private var instance: SettingsStore? = null

        fun get(context: Context): SettingsStore =
            instance ?: synchronized(this) {
                instance ?: SettingsStore(context.applicationContext).also { instance = it }
            }
    }

    val baseCurrency: Flow<String> = app.dataStore.data.map { it[K_BASE] ?: "EUR" }
    val lang: Flow<String> = app.dataStore.data.map { it[K_LANG] ?: "fa" }
    val usdToIrt: Flow<Double> = app.dataStore.data.map { it[K_USD_IRT] ?: 0.0 }
    val eurToUsd: Flow<Double> = app.dataStore.data.map { it[K_EUR_USD] ?: 0.0 }

    val snapshot: Flow<Snapshot?> = app.dataStore.data.map { prefs ->
        prefs[K_CACHE]?.let { parseSnapshot(it) }
    }

    val txs: Flow<List<TxRecord>> = app.dataStore.data.map { prefs ->
        prefs[K_TX]?.let { parseTxs(it) } ?: emptyList()
    }

    suspend fun setBaseCurrency(v: String) = app.dataStore.edit { it[K_BASE] = v }

    suspend fun setLang(v: String) = app.dataStore.edit { it[K_LANG] = v }

    suspend fun setRates(usdToIrt: Double, eurToUsd: Double) = app.dataStore.edit {
        // Zero-guard: callers may pass 0.0 when an IRT source failed — never
        // wipe the last good stored rate in that case.
        if (usdToIrt > 0.0) it[K_USD_IRT] = usdToIrt
        if (eurToUsd > 0.0) it[K_EUR_USD] = eurToUsd
    }

    /**
     * Saves a fresh snapshot, MERGING with the previous one: any asset the
     * new fetch dropped (source hiccup, rate-limit, timeout) keeps its last
     * good quote instead of disappearing from every screen. Fresh values
     * always win; only genuinely missing assets are backfilled. The FX rates
     * are merged the same way — a fetch that failed to produce a rate (0)
     * never zeroes out the last good one (matters for scoped/partial
     * snapshots that may not refresh every leg).
     */
    suspend fun saveSnapshot(s: Snapshot) {
        // Read + merge INSIDE edit{} so a concurrent writer (pull-to-refresh
        // racing the background worker) can't overwrite a fresher snapshot
        // between our read and our write — DataStore edit{} is atomic per
        // transformation.
        app.dataStore.edit { prefs ->
            val prev = prefs[K_CACHE]?.let { parseSnapshot(it) }
            val merged = if (prev == null) s else {
                val have = s.quotes.map { it.id }.toHashSet()
                val backfilled = prev.quotes.filter { q ->
                    q.id !in have && (q.priceUsd > 0.0 || (q.irtPrice ?: 0.0) > 0.0)
                }
                val withRates = s.copy(
                    usdToIrt = if (s.usdToIrt > 0.0) s.usdToIrt else prev.usdToIrt,
                    eurToUsd = if (s.eurToUsd > 0.0) s.eurToUsd else prev.eurToUsd,
                )
                if (backfilled.isEmpty()) withRates else withRates.copy(quotes = withRates.quotes + backfilled)
            }
            prefs[K_CACHE] = snapshotToJson(merged)
        }
    }

    suspend fun addTx(tx: TxRecord) = app.dataStore.edit { prefs ->
        val cur = prefs[K_TX]?.let { parseTxs(it) } ?: emptyList()
        prefs[K_TX] = txsToJson(cur + tx)
    }

    suspend fun deleteTx(id: String) = app.dataStore.edit { prefs ->
        val cur = prefs[K_TX]?.let { parseTxs(it) } ?: emptyList()
        prefs[K_TX] = txsToJson(cur.filterNot { it.id == id })
    }

    private fun snapshotToJson(s: Snapshot): String {
        val arr = JSONArray()
        s.quotes.forEach { q ->
            arr.put(JSONObject().put("id", q.id).put("usd", q.priceUsd).put("chg", q.change24h))
            q.irtPrice?.let { arr.put(JSONObject().put("id", q.id + "_irt").put("usd", it).put("chg", q.change24h)) }
        }
        return JSONObject()
            .put("ts", s.ts)
            .put("u2i", s.usdToIrt)
            .put("e2u", s.eurToUsd)
            .put("q", arr)
            .toString()
    }

    private fun parseSnapshot(raw: String): Snapshot? {
        return try {
            val o = JSONObject(raw)
            val arr = o.getJSONArray("q")
            val quotes = ArrayList<Quote>(arr.length())
            val irtExtras = HashMap<String, Double>()
            for (i in 0 until arr.length()) {
                val q = arr.getJSONObject(i)
                val id = q.getString("id")
                if (id.endsWith("_irt")) {
                    irtExtras[id.removeSuffix("_irt")] = q.getDouble("usd")
                } else {
                    quotes.add(Quote(id, q.getDouble("usd"), q.getDouble("chg")))
                }
            }
            val merged = quotes.map { q -> irtExtras[q.id]?.let { q.copy(irtPrice = it) } ?: q }
            Snapshot(merged, o.optDouble("u2i", 0.0), o.optDouble("e2u", 0.0), o.optLong("ts", 0L))
        } catch (_: Exception) {
            null
        }
    }

    /**
     * One-time data correction (2026-12-25, Pouya's verified holdings):
     * Ayar was 37,800 units in-app vs 38,164 real (the Dec-2026 buy was
     * 2,557 units at avg 67,671 toman, entered as 2,193 at 67,736), and
     * gold 18K was 114 g vs 112.182 g real. Matches only that exact tx
     * pattern, so it is idempotent and never touches other data; the
     * corrected list persists on the next add/delete.
     */
    private fun correctKnownHoldings(txs: List<TxRecord>): List<TxRecord> {
        val ayarNet = txs.filter { it.assetId == "ayar" }
            .sumOf { if (it.type == TxType.BUY) it.amount else -it.amount }
        val goldNet = txs.filter { it.assetId == "gold18" }
            .sumOf { if (it.type == TxType.BUY) it.amount else -it.amount }
        if (kotlin.math.abs(ayarNet - 37_800.0) > 1e-9 ||
            kotlin.math.abs(goldNet - 114.0) > 1e-9
        ) return txs
        return txs.map { t ->
            when {
                t.assetId == "ayar" && t.type == TxType.BUY &&
                    kotlin.math.abs(t.amount - 2_193.0) < 1e-9 ->
                    t.copy(
                        amount = 2_557.0,
                        priceUsd = t.priceUsd?.let { it * 67_671.0 / 67_736.0 },
                    )
                t.assetId == "gold18" && t.type == TxType.BUY &&
                    kotlin.math.abs(t.amount - 114.0) < 1e-9 ->
                    t.copy(amount = 112.182)
                else -> t
            }
        }
    }

    private fun txsToJson(list: List<TxRecord>): String {
        val arr = JSONArray()
        list.forEach { t ->
            val o = JSONObject()
                .put("id", t.id)
                .put("a", t.assetId)
                .put("t", t.type.name)
                .put("amt", t.amount)
                .put("ts", t.ts)
            if (t.priceUsd != null) o.put("p", t.priceUsd) else o.put("p", JSONObject.NULL)
            arr.put(o)
        }
        return arr.toString()
    }

    private fun parseTxs(raw: String): List<TxRecord> {
        return try {
            val arr = JSONArray(raw)
            ArrayList<TxRecord>(arr.length()).also { out ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    out.add(
                        TxRecord(
                            id = o.getString("id"),
                            assetId = o.getString("a"),
                            type = if (o.optString("t") == "SELL") TxType.SELL else TxType.BUY,
                            amount = o.getDouble("amt"),
                            priceUsd = if (o.isNull("p")) null else o.getDouble("p"),
                            ts = o.optLong("ts", 0L),
                        ),
                    )
                }
            }.sortedByDescending { it.ts }.let { correctKnownHoldings(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
