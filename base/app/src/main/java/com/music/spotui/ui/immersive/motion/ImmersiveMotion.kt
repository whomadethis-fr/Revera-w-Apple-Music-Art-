package com.music.spotui.ui.immersive.motion

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavBackStackEntry
import com.music.spotui.ui.look.rememberReduceMotion
import com.music.spotui.ui.navigation.Routes
import kotlinx.coroutines.CancellationException
import kotlin.math.abs

/**
 * The motion constants of the Immersive look in one place, so screens share one feel instead of
 * each picking numbers. The springs are BitChord's (medium-low stiffness for moving things,
 * high for press feedback); pages push like a navigation stack, the old page sliding a third of
 * the way as the new one covers it.
 */
object ImmersiveMotion {
    /**
     * Revera's signature bouncy spring (BitChord feel): dampingRatio 0.75, MediumLow stiffness.
     * Snaps under "reduce motion".
     */
    fun <T> bouncySpring(reduce: Boolean = false): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        if (reduce) androidx.compose.animation.core.snap()
        else spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow)

    /** Fast, critically damped spring for opacity/color/state fades (replaces fixed-duration tweens). */
    fun <T> fadeSpring(reduce: Boolean = false): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        if (reduce) androidx.compose.animation.core.snap()
        else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)

    /** Placement of rows in a list (reorder, insert, filter). */
    fun <T> placementSpring(reduce: Boolean = false): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        bouncySpring(reduce)

    /** Placement of rows in a lazy list with pixel-accurate visibility threshold. */
    fun intOffsetPlacementSpring(reduce: Boolean = false): androidx.compose.animation.core.FiniteAnimationSpec<IntOffset> =
        if (reduce) androidx.compose.animation.core.snap()
        else spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset(1, 1))

    /**
     * The floating chrome folding and unfolding (the tab bar minimizing to a pill, the top bar's
     * controls shrinking): a crisp 120Hz spring with a hint of overshoot. Snaps under "reduce motion".
     */
    fun <T> chromeSpring(reduce: Boolean = false): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        if (reduce) androidx.compose.animation.core.snap() else spring(dampingRatio = 0.78f, stiffness = 360f)

    /**
     * The one set of durations and springs of the Immersive look (iOS 26 feel): everything that
     * moves on a finger uses a spring, everything that fades uses [fadeSpring] or these fallbacks.
     */
    const val FADE_MS = 140
    const val MEDIUM_MS = 280
    const val LONG_MS = 380
    const val TINT_MS = 520

    /** A sheet warming into its cover's colours the first time it is seen: quicker than the player's [TINT_MS], as a sheet is brief. */
    const val SHEET_TINT_MS = 360

    /** Press feedback (scale under the finger): bouncy settle back to 1f. */
    fun <T> pressSpring(reduce: Boolean = false): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        if (reduce) androidx.compose.animation.core.snap()
        else spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium)

    /**
     * Glass objects that travel (the tab selection pill, a lens): one soft pass beyond the mark,
     * then settled. Damping 0.72, stiffness 340.
     */
    fun <T> glassSpring(reduce: Boolean = false): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        if (reduce) androidx.compose.animation.core.snap()
        else spring(dampingRatio = 0.72f, stiffness = 340f)

    /** Release of a glass surface after a press: a touch of overshoot. */
    fun <T> releaseSpring(reduce: Boolean = false): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        if (reduce) androidx.compose.animation.core.snap()
        else spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium)

    /** Content that resizes inside a floating container (controls opening in a pill). */
    fun <T> sizeSpring(reduce: Boolean = false): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        bouncySpring(reduce)

    /**
     * The full player rising from the mini player and going back: critically damped with a smooth
     * 120Hz landing. Snaps under "reduce motion".
     */
    fun slideSpring(reduce: Boolean = false): androidx.compose.animation.core.AnimationSpec<Float> =
        if (reduce) androidx.compose.animation.core.snap()
        else spring(dampingRatio = 0.88f, stiffness = 280f, visibilityThreshold = 0.5f)

    /**
     * Critically damped BitChord spring for fluid artwork-to-mini-player flight. Counts as arrived
     * a few px short of the end so the page beneath becomes interactive without waiting for the
     * invisible tail.
     */
    fun playerFlightSpring(reduce: Boolean = false): androidx.compose.animation.core.FiniteAnimationSpec<Float> =
        if (reduce) androidx.compose.animation.core.snap()
        else spring(dampingRatio = 0.90f, stiffness = 240f, visibilityThreshold = 1.5f)

    /** A page pushed or popped by the nav host. */
    private const val PAGE_MS = 320

    fun pageSlideSpring(reduce: Boolean = false): androidx.compose.animation.core.FiniteAnimationSpec<IntOffset> =
        if (reduce) androidx.compose.animation.core.snap()
        else spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = 380f,
            visibilityThreshold = IntOffset(1, 1),
        )

    private fun albumScaleSpring() = spring<Float>(
        dampingRatio = 0.75f,
        stiffness = Spring.StiffnessMediumLow,
        visibilityThreshold = 0.001f,
    )

    /**
     * Enter/exit specs for `NavHost` in the Immersive look. Switching between the three tabs is
     * a short spring fade, as in Classic (tabs are siblings, not a stack); with "reduce motion" every
     * page change is that short fade.
     *
     * Page transitions: spring-driven slides and fades here, with [PageFade] keeping Liquid Glass
     * sampling synchronized frame by frame at 120Hz.
     */
    object Pages {
        private val tabRoutes = setOf(Routes.Home.route, Routes.Search.route, Routes.Library.route)

        private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch() =
            initialState.destination.route in tabRoutes && targetState.destination.route in tabRoutes

        private fun isAlbumRoute(route: String?): Boolean =
            route != null && (route.startsWith("album") || route.startsWith(Routes.Album.route))

        fun enter(reduce: Boolean): AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
            val still = reduce || isTabSwitch()
            val toAlbum = !reduce && isAlbumRoute(targetState.destination.route)
            PageFade.enterMs = if (still) FADE_MS else if (toAlbum) 200 else 160
            when {
                still -> fadeIn(fadeSpring(reduce))
                toAlbum -> androidx.compose.animation.scaleIn(
                    initialScale = 0.93f,
                    animationSpec = albumScaleSpring(),
                ) + fadeIn(fadeSpring(reduce))
                else -> slideInHorizontally(pageSlideSpring()) { it }
            }
        }

        fun exit(reduce: Boolean): AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
            val still = reduce || isTabSwitch()
            val toAlbum = !reduce && isAlbumRoute(targetState.destination.route)
            PageFade.exitMs = if (still) FADE_MS else PAGE_MS
            when {
                still -> ExitTransition.None
                toAlbum -> androidx.compose.animation.scaleOut(
                    targetScale = 0.97f,
                    animationSpec = albumScaleSpring(),
                )
                else -> slideOutHorizontally(pageSlideSpring()) { -it / 3 }
            }
        }

        fun popEnter(reduce: Boolean): AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
            val still = reduce || isTabSwitch()
            val fromAlbum = !reduce && isAlbumRoute(initialState.destination.route)
            PageFade.enterMs = if (still) FADE_MS else PAGE_MS
            when {
                still -> fadeIn(fadeSpring(reduce))
                fromAlbum -> androidx.compose.animation.scaleIn(
                    initialScale = 0.97f,
                    animationSpec = albumScaleSpring(),
                ) + fadeIn(fadeSpring(reduce))
                else -> slideInHorizontally(pageSlideSpring()) { -it / 3 }
            }
        }

        fun popExit(reduce: Boolean): AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
            val still = reduce || isTabSwitch()
            val fromAlbum = !reduce && isAlbumRoute(initialState.destination.route)
            PageFade.exitMs = if (still) FADE_MS else 180
            when {
                still -> ExitTransition.None
                fromAlbum -> androidx.compose.animation.scaleOut(
                    targetScale = 0.93f,
                    animationSpec = albumScaleSpring(),
                ) + androidx.compose.animation.fadeOut(fadeSpring(reduce))
                else -> slideOutHorizontally(pageSlideSpring()) { it }
            }
        }
    }

    /**
     * How long the page coming in fades in, and the one leaving fades out, in the transition
     * starting: set by [Pages] when the navigation picks its transition, read by the pages.
     */
    object PageFade {
        @Volatile var enterMs: Int = PAGE_MS / 2
        @Volatile var exitMs: Int = PAGE_MS
    }
}

/**
 * Items of a lazy list glide to their new place (no cross-fade, the list stays readable), and
 * stay put under "reduce motion". Use on every row of an Immersive list.
 */
@Composable
fun LazyItemScope.immersiveItemPlacement(): Modifier {
    if (rememberReduceMotion()) return Modifier
    return Modifier.animateItem(
        fadeInSpec = null,
        fadeOutSpec = null,
        placementSpec = ImmersiveMotion.placementSpring(),
    )
}

/**
 * Momentum-based kinetic fling behavior modeled after iOS UIScrollView: uses a tunable
 * exponential deceleration curve with a gentle carry boost on brisk flicks so lists coast
 * smoothly and settle crisply without a long slow crawl at the end.
 */
private class KineticFlingBehavior(
    private val decay: DecayAnimationSpec<Float>,
) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        if (abs(initialVelocity) <= 1f) return initialVelocity
        val speed = abs(initialVelocity)
        val boost = if (speed > 650f) {
            1f + ((speed - 650f) / 3600f).coerceIn(0f, 0.22f)
        } else {
            1f
        }
        var velocityLeft = initialVelocity * boost
        var lastValue = 0f
        val state = AnimationState(initialValue = 0f, initialVelocity = velocityLeft)
        try {
            state.animateDecay(decay) {
                val delta = value - lastValue
                val consumed = scrollBy(delta)
                lastValue = value
                velocityLeft = velocity
                if (abs(delta - consumed) > 0.5f) cancelAnimation()
            }
        } catch (_: CancellationException) {
            velocityLeft = state.velocity
        }
        return velocityLeft
    }
}

/** Smooth kinetic momentum fling for Immersive list views and queue; falls back cleanly under Reduce Motion. */
@Composable
fun rememberKineticFlingBehavior(
    frictionMultiplier: Float = 0.82f,
    absVelocityThreshold: Float = 18f,
): FlingBehavior {
    if (rememberReduceMotion()) return ScrollableDefaults.flingBehavior()
    val decay = remember(frictionMultiplier, absVelocityThreshold) {
        exponentialDecay<Float>(
            frictionMultiplier = frictionMultiplier,
            absVelocityThreshold = absVelocityThreshold,
        )
    }
    return remember(decay) { KineticFlingBehavior(decay) }
}
