@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.pouya.portfolio.core.design

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier

/**
 * Composition locals that carry the shared-transition wiring for the
 * Market → Asset detail price flight ("asset-price/<assetId>" key).
 *
 * - [LocalSharedScope] is provided once by MainActivity around the NavHost
 *   (inside a SharedTransitionLayout).
 * - [LocalNavAVS] is provided by each navigation destination, from the
 *   AnimatedVisibilityScope that navigation-compose gives its composable
 *   content lambda.
 *
 * Everything degrades to a plain Modifier when either local is absent, so
 * screens render identically without the wiring — never crashes.
 */
val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalNavAVS = compositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * Applies a shared-element transition for the given key. No-op when [key]
 * is null or when the shared-transition wiring is absent (both safe).
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.zenSharedPrice(key: String?): Modifier {
    if (key == null) return this
    val scope = LocalSharedScope.current ?: return this
    val avs = LocalNavAVS.current ?: return this
    // sharedElement and rememberSharedContentState are members of
    // SharedTransitionScope — both resolve inside with(scope).
    return with(scope) {
        this@zenSharedPrice.sharedElement(rememberSharedContentState(key), avs)
    }
}
