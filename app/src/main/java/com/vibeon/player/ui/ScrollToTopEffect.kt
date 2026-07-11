package com.vibeon.player.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * Runs [scrollUp] whenever [tick] advances past the last value this call site handled. The handled
 * value is saved with the screen, so returning to a tab (which re-composes with the current tick)
 * keeps the restored scroll position instead of jumping back to the top.
 */
@Composable
fun ScrollToTopEffect(tick: Int, scrollUp: suspend () -> Unit) {
    var handled by rememberSaveable { mutableIntStateOf(tick) }
    LaunchedEffect(tick) {
        if (tick != handled) {
            handled = tick
            scrollUp()
        }
    }
}
