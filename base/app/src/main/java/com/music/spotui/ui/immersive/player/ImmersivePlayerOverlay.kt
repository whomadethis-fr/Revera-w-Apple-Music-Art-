/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/ui/player/PlayerSheetMotion.kt and
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/PlayerDock.kt at edc1e6f.
 * Modified for Myspoti, 2026-10.
 *
 * Changes: only the sheet's motion is kept: it opens and closes on one critically damped spring
 * (stiffness 195) and a pull down carries the finger's speed into it. The Material sheet window,
 * the window animations and the cover docking into the mini player are left out.
 */
package com.music.spotui.ui.immersive.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.immersive.shell.LocalImmersiveBackdrop
import com.music.spotui.ui.immersive.shell.LocalImmersiveFrostPage
import com.music.spotui.ui.immersive.shell.backdrop.backdrops.LocalBackdropSourceAlpha
import com.music.spotui.ui.immersive.shell.backdrop.backdrops.layerBackdrop
import com.music.spotui.ui.immersive.shell.backdrop.backdrops.rememberLayerBackdrop
import com.music.spotui.ui.navigation.LocalPageSettled
import com.music.spotui.ui.navigation.PlayerSheet
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A release faster than this (px/s) decides the sheet on its own, either way. */
private const val FLING_VELOCITY = 1_000f

/**
 * Critically damped BitChord spring for fluid artwork-to-mini-player flight. It counts as arrived a
 * few px short of the end: Float's default threshold (0.01 px) held the sheet on screen, and the
 * page under it out of reach, for the spring's whole invisible tail (about a second).
 */
private fun flightSpec(reduce: Boolean) =
    com.music.spotui.ui.immersive.motion.ImmersiveMotion.playerFlightSpring(reduce)

/**
 * Takes the content out of touch testing while keeping it drawn: Compose only reaches a child
 * inside its parent's bounds, so a parent that reports no size passes every touch to what lies
 * beneath. Used while the player sinks into the mini-player (the fade does not stop touches).
 */
private fun Modifier.touchesPassThrough(pass: Boolean): Modifier =
    if (!pass) this else layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(0, 0) { placeable.place(0, 0) }
    }

/**
 * The Immersive look's player over the pages, a drop-in for [com.music.spotui.ui.navigation.PlayerOverlay]:
 * driven by [PlayerSheet] (`open`, `show()`, `close()`), it stays stationary while [ImmersivePlayer]
 * flies the album artwork directly between the mini-player slot and full-screen cover on a
 * critically damped spring, follows a pull down with the finger's velocity, passes touches through
 * once closing, and closes on back or navigation. A podcast episode gets [ImmersivePodcastPlayer].
 */
@Composable
fun ImmersivePlayerOverlay(navController: NavController) {
    // Any navigation from the player (album, artist, playlist…) lands on that page.
    LaunchedEffect(navController) {
        navController.currentBackStackEntryFlow.drop(1).collect { PlayerSheet.close() }
    }
    val open = PlayerSheet.open.value
    val scope = rememberCoroutineScope()
    val reduce = com.music.spotui.ui.look.rememberReduceMotion()
    var heightPx by remember { mutableIntStateOf(0) }
    // How far toward the mini-player the transition is (px): 0 open, span docked.
    val offset = remember { Animatable(0f) }
    var shown by remember { mutableStateOf(false) }
    // Hidden until laid out and snapped to the starting offset: zero frame jump before flight.
    var primed by remember { mutableStateOf(false) }
    // The finger's hold on the sheet, or NaN when it has none.
    var held by remember { mutableFloatStateOf(Float.NaN) }
    var openVelocity by remember { mutableFloatStateOf(0f) }
    var closeVelocity by remember { mutableFloatStateOf(0f) }
    val settled = remember { mutableStateOf(false) }

    fun travelSpan(): Float = (PlayerSheet.miniTop.takeIf { it > 0f } ?: heightPx.toFloat()).coerceAtLeast(1f)

    // The page under the player gives up the keyboard's focus: a search field kept it, and its
    // cursor handle, drawn by the system in a window of its own, stayed over the player.
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current

    androidx.compose.runtime.DisposableEffect(focusManager) {
        val handler = object : com.music.spotui.ui.navigation.PlayerOpenDrag {
            override fun start(initialDeltaY: Float) {
                focusManager.clearFocus(force = true)
                settled.value = false
                shown = true
                primed = true
                val span = travelSpan()
                held = (span + initialDeltaY).coerceIn(0f, span)
                PlayerSheet.dismissProgress = (held / span).coerceIn(0f, 1f)
            }

            override fun drag(deltaY: Float) {
                if (held.isNaN()) return
                val span = travelSpan()
                held = (held + deltaY).coerceIn(0f, span)
                PlayerSheet.dismissProgress = (held / span).coerceIn(0f, 1f)
            }

            override fun release(velocityY: Float) {
                if (held.isNaN()) return
                val from = held
                val span = travelSpan()
                val shouldOpen = velocityY <= -FLING_VELOCITY || (velocityY < FLING_VELOCITY && from < span * 0.80f)
                scope.launch {
                    offset.snapTo(from)
                    held = Float.NaN
                    if (shouldOpen) {
                        com.music.spotui.di.Haptics.light()
                        openVelocity = velocityY.coerceAtMost(0f)
                        PlayerSheet.show()
                    } else {
                        offset.animateTo(span, flightSpec(reduce), initialVelocity = velocityY)
                        PlayerSheet.dismissProgress = 1f
                        shown = false
                        primed = false
                    }
                }
            }
        }
        PlayerSheet.openDrag = handler
        onDispose { if (PlayerSheet.openDrag === handler) PlayerSheet.openDrag = null }
    }

    LaunchedEffect(open) {
        if (open) {
            focusManager.clearFocus(force = true)
            val wasShown = shown
            shown = true
            if (!wasShown) {
                settled.value = false
                snapshotFlow { heightPx }.first { it > 0 }
                val startY = travelSpan()
                offset.snapTo(startY)
                PlayerSheet.dismissProgress = 1f
                // One layout frame so ImmersivePlayer measures fullArtBounds before revealing.
                withFrameNanos { }
                primed = true
            }
            val v = openVelocity
            openVelocity = 0f
            offset.animateTo(0f, flightSpec(reduce), initialVelocity = v)
            PlayerSheet.dismissProgress = 0f
            settled.value = true
        } else if (shown) {
            settled.value = false
            val velocity = closeVelocity.coerceAtLeast(0f)
            closeVelocity = 0f
            val endY = travelSpan()
            offset.animateTo(endY, flightSpec(reduce), initialVelocity = velocity)
            PlayerSheet.dismissProgress = 1f
            shown = false
            primed = false
        }
    }

    val dismissProgressProvider = remember {
        {
            val span = (PlayerSheet.miniTop.takeIf { it > 0f } ?: heightPx.toFloat()).coerceAtLeast(1f)
            val y = if (held.isNaN()) offset.value else held
            (y / span).coerceIn(0f, 1f)
        }
    }

    // Expose draw-phase progress directly to ImmersiveMiniPlayer without per-frame state writes.
    androidx.compose.runtime.DisposableEffect(shown, primed) {
        if (shown && primed) {
            PlayerSheet.dismissProgressProvider = dismissProgressProvider
        } else {
            PlayerSheet.dismissProgressProvider = { 1f }
            PlayerSheet.dismissProgress = 1f
        }
        onDispose {
            PlayerSheet.dismissProgressProvider = { 1f }
            PlayerSheet.dismissProgress = 1f
        }
    }

    if (!shown) return
    BackHandler(enabled = open) { PlayerSheet.close() }
    // Compose's clickable asks the view for the system "click" sound on every tap; the Classic player
    // is silent, so the window's sound effects are off while this player is up (haptics are separate).
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(view) {
        val was = view.isSoundEffectsEnabled
        view.isSoundEffectsEnabled = false
        onDispose { view.isSoundEffectsEnabled = was }
    }

    val sheetDrag = remember {
        object : PlayerSheetDrag {
            private var dismissArmed = false

            override fun drag(delta: Float) {
                if (!shown) return
                val span = travelSpan()
                if (held.isNaN()) {
                    held = offset.value
                    dismissArmed = held > span * 0.24f
                }
                held = (held + delta).coerceIn(0f, span)
                val nowArmed = held > span * 0.24f
                if (nowArmed != dismissArmed) {
                    dismissArmed = nowArmed
                    com.music.spotui.di.Haptics.detent()
                }
                PlayerSheet.dismissProgress = (held / span).coerceIn(0f, 1f)
            }

            override fun release(velocity: Float) {
                if (held.isNaN()) return
                val from = held
                val span = travelSpan()
                dismissArmed = false
                val close = when {
                    velocity >= FLING_VELOCITY -> true
                    velocity <= -FLING_VELOCITY -> false
                    else -> from > span * 0.24f
                }
                scope.launch {
                    offset.snapTo(from)
                    held = Float.NaN
                    if (close) {
                        com.music.spotui.di.Haptics.light()
                        // The finger's own speed goes into the spring: the artwork carries smoothly into the mini-player.
                        closeVelocity = velocity
                        if (PlayerSheet.open.value) {
                            PlayerSheet.close()
                        } else {
                            offset.animateTo(span, flightSpec(reduce), initialVelocity = velocity.coerceAtLeast(0f))
                            PlayerSheet.dismissProgress = 1f
                            shown = false
                            primed = false
                        }
                    } else {
                        if (!PlayerSheet.open.value) {
                            openVelocity = velocity.coerceAtMost(0f)
                            PlayerSheet.show()
                        } else {
                            offset.animateTo(0f, flightSpec(reduce), initialVelocity = velocity)
                            PlayerSheet.dismissProgress = 0f
                        }
                    }
                }
            }
        }
    }

    val touchBlocker = if (open) {
        Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
    } else {
        // While dismissing, touches go straight to the page (see touchesPassThrough).
        Modifier
    }

    Box(
        Modifier
            // Closing: the page, the tabs and the mini-player answer at once, under the fading player.
            .touchesPassThrough(!open)
            .fillMaxSize()
            .onSizeChanged { heightPx = it.height }
            .graphicsLayer {
                alpha = if (primed) 1f else 0f
            }
            .then(touchBlocker),
    ) {
        // Do not live-record the Now Playing player or Canvas video into a backdrop layer:
        // hardware video surfaces and bright transport buttons produce smearing and white blotches
        // behind modal sheets opened over the player. Sheets over the player use a clean, stable
        // frosted dark surface instead.
        CompositionLocalProvider(
            LocalPageSettled provides settled,
            LocalPlayerSheetDrag provides sheetDrag,
            com.music.spotui.ui.navigation.LocalPlayerDismissProgress provides dismissProgressProvider,
            LocalImmersiveBackdrop provides null,
            LocalImmersiveFrostPage provides null,
            com.music.spotui.ui.immersive.shell.LocalImmersiveHaze provides null,
            // Hidden until primed and fades with the backdrop during dismiss.
            LocalBackdropSourceAlpha provides { if (primed) (1f - dismissProgressProvider() * 1.45f).coerceIn(0f, 1f) else 0f },
        ) {
            Box(Modifier.fillMaxSize()) {
                // A podcast episode gets the podcast player (15 s skips, speed); everything else the music one.
                if (SongPlayer.isEpisode) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val d = dismissProgressProvider()
                                translationY = d * travelSpan() * 0.9f
                                alpha = (1f - d * 1.35f).coerceIn(0f, 1f)
                            },
                    ) {
                        ImmersivePodcastPlayer(navController)
                    }
                } else {
                    val bridge = rememberImmersivePlayer(navController)
                    ImmersivePlayer(bridge.state, bridge.actions, navController = navController)
                }
            }
        }
    }
}
