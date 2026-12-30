package com.music.spotui.ui.immersive.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.music.spotui.di.Haptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pull-to-refresh wrapper requiring the user to pull past the threshold and hold for ~450 ms
 * before refreshing. Releasing early cancels cleanly without triggering a reload.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HoldPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    holdMs: Long = 450L,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    val scope = rememberCoroutineScope()
    var heldReady by remember { mutableStateOf(false) }
    val atThreshold = state.distanceFraction >= 1f

    LaunchedEffect(atThreshold, isRefreshing) {
        if (atThreshold && !isRefreshing) {
            delay(holdMs)
            heldReady = true
            Haptics.toggle(true)
            onRefresh()
        } else {
            heldReady = false
        }
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            if (heldReady) {
                heldReady = false
                onRefresh()
            } else {
                scope.launch { runCatching { state.animateToHidden() } }
            }
        },
        state = state,
        modifier = modifier,
        content = content,
    )
}
