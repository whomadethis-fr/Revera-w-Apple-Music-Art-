package com.music.spotui.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.navigation.NavController
import kotlinx.coroutines.flow.drop

/**
 * The full player, shown over the pages instead of being one of them, like the official
 * app: pulled down, it uncovers the page it was opened from, with the mini player and the
 * tabs already in place, and closing it leaves them there.
 */
/** Callback for interactive finger-tracked opening from the mini-player. */
interface PlayerOpenDrag {
    fun start(initialDeltaY: Float)
    fun drag(deltaY: Float)
    fun release(velocityY: Float)
}

object PlayerSheet {
    val open = mutableStateOf(false)

    fun show() { open.value = true }
    fun close() { open.value = false }

    /** The mini player's top edge in the window (px), where the player rises from and goes back to. */
    var miniTop by mutableFloatStateOf(0f)

    /** Window bounds of the mini-player's artwork thumbnail for coordinated expand/shrink transitions. */
    var miniArtBounds by mutableStateOf(androidx.compose.ui.geometry.Rect.Zero)

    /** 0f when expanded, 1f when fully collapsed into the mini-player (updated during swipe-down). */
    var dismissProgress by mutableFloatStateOf(1f)

    /** Registered by ImmersivePlayerOverlay so pulling up on the mini-player tracks the finger 1:1. */
    var openDrag: PlayerOpenDrag? = null
}

/**
 * How far the expanded player is being swiped down toward the mini-player (0f open .. 1f dismissed).
 * Read in draw lambdas to smoothly fade background & controls ahead of the shrinking artwork.
 */
val LocalPlayerDismissProgress = androidx.compose.runtime.staticCompositionLocalOf<() -> Float> { { 0f } }
