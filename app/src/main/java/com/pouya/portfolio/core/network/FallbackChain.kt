package com.pouya.portfolio.core.network

object FallbackChain {

    suspend fun <T> firstSuccess(blocks: List<suspend () -> T>): T? {
        for (block in blocks) {
            try {
                return block()
            } catch (_: Exception) {
                // try next source
            }
        }
        return null
    }

    suspend fun <T> firstSuccess(vararg blocks: suspend () -> T): T? =
        firstSuccess(blocks.toList())
}
