/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/components/Common.kt (SignInBanner's press spring) at edc1e6f.
 * Modified for Myspoti, 2026-10.
 */
package com.music.spotui.ui.immersive.components

import com.music.spotui.ui.components.secondaryClick
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.launch

/**
 * Tap and long-press for cards, buttons and rows of the Immersive look: no ripple, the element
 * shrinks to [pressedScale] under the finger and springs back. The long press gives a haptic tick.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.immersiveClickable(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    pressedScale: Float = 0.96f,
    enabled: Boolean = true,
    role: Role? = Role.Button,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduceMotion = com.music.spotui.ui.look.rememberReduceMotion()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = if (reduceMotion) androidx.compose.animation.core.snap() else com.music.spotui.ui.immersive.motion.ImmersiveMotion.pressSpring(),
        label = "immersiveClickableScale",
    )
    val haptics = LocalHapticFeedback.current
    val bounds = remember { androidx.compose.runtime.mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    this
        .then(
            if (onLongClick != null) {
                Modifier.onGloballyPositioned {
                    bounds.value = it.boundsInWindow()
                }
            } else Modifier
        )
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        // A mouse's right click opens the same menu as the long press (DeX, tablets).
        .secondaryClick(if (enabled) onLongClick else null)
        .combinedClickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = role,
            onClick = onClick,
            onLongClick = onLongClick?.let { long ->
                {
                    com.music.spotui.ui.immersive.sheets.PopoverOriginTracker.record(bounds.value)
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    long()
                }
            },
        )
}

/**
 * Tactile press-down scale for custom clickables that manage their own [MutableInteractionSource].
 */
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.92f,
    enabled: Boolean = true,
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val reduceMotion = com.music.spotui.ui.look.rememberReduceMotion()
    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed) pressedScale else 1f,
        animationSpec = if (reduceMotion) androidx.compose.animation.core.snap()
        else com.music.spotui.ui.immersive.motion.ImmersiveMotion.pressSpring(),
        label = "pressScale",
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * BitChord-style toggle squash: when [state] changes after first composition, briefly squashes
 * horizontally/vertically and rebounds to `1f` with [ImmersiveMotion.bouncySpring]. No-op on first
 * display and under Reduce Motion.
 */
fun Modifier.toggleSquash(
    state: Any?,
    squashX: Float = 1.07f,
    squashY: Float = 0.89f,
): Modifier = composed {
    val reduceMotion = com.music.spotui.ui.look.rememberReduceMotion()
    val scaleXAnim = remember { androidx.compose.animation.core.Animatable(1f) }
    val scaleYAnim = remember { androidx.compose.animation.core.Animatable(1f) }
    val lastState = remember { androidx.compose.runtime.mutableStateOf(state) }

    androidx.compose.runtime.LaunchedEffect(state, reduceMotion) {
        if (lastState.value == state) return@LaunchedEffect
        lastState.value = state
        if (reduceMotion) {
            scaleXAnim.snapTo(1f)
            scaleYAnim.snapTo(1f)
            return@LaunchedEffect
        }
        scaleXAnim.snapTo(squashX)
        scaleYAnim.snapTo(squashY)
        kotlinx.coroutines.coroutineScope {
            this.launch {
                scaleXAnim.animateTo(1f, com.music.spotui.ui.immersive.motion.ImmersiveMotion.bouncySpring())
            }
            this.launch {
                scaleYAnim.animateTo(1f, com.music.spotui.ui.immersive.motion.ImmersiveMotion.bouncySpring())
            }
        }
    }

    this.graphicsLayer {
        scaleX = scaleXAnim.value
        scaleY = scaleYAnim.value
    }
}

