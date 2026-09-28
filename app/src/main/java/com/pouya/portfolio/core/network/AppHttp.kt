package com.pouya.portfolio.core.network

import android.util.Log
import com.pouya.portfolio.BuildConfig
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit

/**
 * One shared OkHttp stack for the entire app (v7.6 perf batch).
 *
 * Replaces the per-module clients (history, live-market, tgju bulk, …) that
 * each opened their own connection pool: a single [Dispatcher] (64 total /
 * 16 per host) and a single [ConnectionPool] means TLS sessions and
 * keep-alive connections are reused across history, live-market, tgju,
 * talagram and TSE fetches instead of being re-negotiated per module (the
 * old per-module clients paid ~0.7–1.6s of TLS+TTFB per fresh host).
 *
 * Source-specific headers are preserved through per-module interceptors via
 * `client.newBuilder()` (which shares the pool + dispatcher) or per-request
 * headers — never by building a second standalone client.
 */
object AppHttp {

    /** Lazily built singleton; safe to call from any thread. */
    val client: OkHttpClient by lazy { buildClient() }

    private fun buildClient(): OkHttpClient {
        val dispatcher = Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        }
        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .eventListenerFactory { call ->
                if (BuildConfig.DEBUG) TimingListener(call) else EventListener.NONE
            }
            .build()
    }

    /**
     * Bounded in-memory ring of recent per-host network timings (debug
     * builds only). Never holds URLs, query params, headers or bodies —
     * just host + millisecond timings.
     */
    object NetTiming {
        private const val MAX = 256
        private val ring = ArrayDeque<String>(MAX)

        @Synchronized
        fun record(line: String) {
            if (ring.size >= MAX) ring.removeFirst()
            ring.addLast(line)
        }

        @Synchronized
        fun snapshot(): List<String> = ring.toList()
    }

    /**
     * Per-call DNS / connect / TLS / TTFB timing. Debug-only; release builds
     * get [EventListener.NONE] so there is zero overhead.
     */
    private class TimingListener(call: Call) : EventListener() {
        private val host: String = call.request().url.host
        private var dnsStart = 0L
        private var dnsMs = -1L
        private var connectStart = 0L
        private var connectMs = -1L
        private var tlsStart = 0L
        private var tlsMs = -1L
        private var requestStart = 0L
        private var emitted = false

        private fun ms(since: Long): Long = (System.nanoTime() - since) / 1_000_000L

        override fun dnsStart(call: Call, domainName: String) {
            dnsStart = System.nanoTime()
        }

        override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
            if (dnsStart != 0L) dnsMs = ms(dnsStart)
        }

        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
            connectStart = System.nanoTime()
        }

        override fun secureConnectStart(call: Call) {
            tlsStart = System.nanoTime()
        }

        override fun secureConnectEnd(call: Call, handshake: Handshake?) {
            if (tlsStart != 0L) tlsMs = ms(tlsStart)
        }

        override fun connectEnd(
            call: Call,
            inetSocketAddress: InetSocketAddress,
            proxy: Proxy,
            protocol: Protocol?,
        ) {
            if (connectStart != 0L) connectMs = ms(connectStart)
        }

        override fun requestHeadersStart(call: Call) {
            requestStart = System.nanoTime()
        }

        override fun responseHeadersEnd(call: Call, response: Response) {
            emit("ok")
        }

        override fun callFailed(call: Call, ioe: IOException) {
            emit("failed")
        }

        private fun emit(outcome: String) {
            if (emitted) return
            emitted = true
            val ttfb = if (requestStart != 0L) ms(requestStart) else -1L
            val line = "net host=$host dns=${dnsMs}ms conn=${connectMs}ms " +
                "tls=${tlsMs}ms ttfb=${ttfb}ms $outcome"
            NetTiming.record(line)
            Log.d("AppHttp", line)
        }
    }
}
