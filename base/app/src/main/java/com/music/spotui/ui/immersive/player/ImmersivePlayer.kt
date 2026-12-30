/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/NowPlayingScreen.kt at edc1e6f.
 * Modified for Myspoti, 2026-10.
 *
 * Changes: only the portrait layout is taken: the artwork with its step back on pause, the move
 * of the artwork to a small header (title beside it) when the lyrics or the queue open, the
 * title row with its round glyphs, the scrubber, transport, volume and bottom rows, and the
 * sheet's drag to close. The full-bleed banner, Canvas clips, BitChord's track-swipe on the cover,
 * version switching, the lyric strip and the dock are left out. The landscape layout (cover beside
 * the controls), the Canvas behind the player (with the cover opening into it) and the swipe
 * along the cover that changes track (the mini player's) are Myspoti's own.
 */
package com.music.spotui.ui.immersive.player

import com.music.spotui.ui.components.appleBlend
import com.music.spotui.ui.components.artworkLoop

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.ui.graphics.Brush
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.spotui.ui.navigation.PlayerSheet
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.State
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons


import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import app.myspoti.engine.R
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import com.music.spotui.ui.components.DevicesSheet
import com.music.spotui.ui.immersive.sheets.ImmersiveSongOptionsSheet
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.lyrics.ImmersiveLyricsPanel
import com.music.spotui.ui.immersive.lyrics.ImmersiveQueuePanel
import com.music.spotui.ui.look.MeshGradientBackground
import com.music.spotui.ui.look.MeshPalette
import com.music.spotui.ui.look.lerp
import com.music.spotui.ui.components.SongBlend
import com.music.spotui.ui.components.SongBlendCover
import com.music.spotui.ui.components.mixSqueeze
import com.music.spotui.ui.components.mixWave
import com.music.spotui.ui.components.titleMarquee
import com.music.spotui.ui.look.rememberArtworkColors
import com.music.spotui.ui.look.rememberPauseScale
import androidx.compose.foundation.gestures.detectTapGestures
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

// Sizes and gaps of the portrait layout, as the player this follows has them.
private val THUMB_SIZE = 54.dp
private val HEADER_HEIGHT = 64.dp
// Covers.large is 640px: the cover is always decoded at that, whatever size the box has right now.
private const val COVER_DECODE_PX = 640
private const val ALBUM_BLUR_DECODE_PX = 128
private const val PORTRAIT_BLUR_DECODE_PX = 96

private val CoverDecodeTransform: (com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable>) -> com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> = {
    it.dontAnimate()
        .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
        .override(COVER_DECODE_PX)
}
private val AlbumBlurTransform: (com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable>) -> com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> = {
    it.dontAnimate()
        .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
        .override(ALBUM_BLUR_DECODE_PX)
        .transform(AlbumBackdropBlurTransformation)
}
private val PortraitBlurTransform: (com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable>) -> com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> = {
    it.dontAnimate()
        .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
        .override(PORTRAIT_BLUR_DECODE_PX)
        .transform(BackdropBlurTransformation)
}

/**
 * Small bounded RAM cache of pre-decoded 640px cover bitmaps so the handoff when a Next/Previous
 * slide finishes (unmounting the peek slot and landing on the settled card) renders on Frame 0
 * with zero async Glide bind delay and zero flash of the outgoing cover or placeholder.
 */
internal object PlayerCoverBitmapCache {
    private val bitmaps = android.util.LruCache<String, ImageBitmap>(16)
    private val inFlight = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    var version by mutableIntStateOf(0)
        private set

    fun get(url: String?): ImageBitmap? =
        url?.takeIf { it.isNotBlank() }?.let { bitmaps.get(it) }

    fun preloadAdjacent(
        appCtx: android.content.Context,
        rawUrls: List<String>,
        scope: CoroutineScope,
    ) {
        val ctx = appCtx.applicationContext
        val targets = rawUrls.asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(5)
            .toList()
        if (targets.isEmpty()) return
        val glide = com.bumptech.glide.Glide.with(ctx)
        for (raw in targets) {
            val large = app.myspoti.host.android.Covers.large(raw)
            runCatching {
                glide.load(large)
                    .dontAnimate()
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
                    .preload(COVER_DECODE_PX, COVER_DECODE_PX)
                glide.load(raw)
                    .dontAnimate()
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
                    .preload(128, 128)
            }
            if (get(large) == null) {
                scope.launch { prewarm(ctx, large) }
            }
        }
    }

    suspend fun prewarm(appCtx: android.content.Context, url: String) {
        if (url.isBlank() || bitmaps.get(url) != null || !inFlight.add(url)) return
        val glide = com.bumptech.glide.Glide.with(appCtx)
        val future = glide.asBitmap()
            .load(url)
            .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
            .override(COVER_DECODE_PX)
            .submit()
        try {
            val copy = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val bmp = future.get()
                val cfg = if (bmp.config == android.graphics.Bitmap.Config.RGB_565) {
                    android.graphics.Bitmap.Config.RGB_565
                } else {
                    android.graphics.Bitmap.Config.ARGB_8888
                }
                bmp.copy(cfg, false)
            }
            if (copy != null) {
                val imageBitmap = copy.asImageBitmap()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    bitmaps.put(url, imageBitmap)
                    version++
                }
            }
        } catch (_: Throwable) {
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                runCatching { glide.clear(future) }
            }
            inFlight.remove(url)
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun CoverArtworkImage(
    coverUrl: String?,
    modifier: Modifier = Modifier,
    crossfade: Boolean = true,
) {
    val cleanUrl = coverUrl?.takeIf { it.isNotBlank() }
    val reduceMotion = com.music.spotui.ui.look.rememberReduceMotion()
    val appCtx = LocalContext.current.applicationContext
    // Hold the previous decoded cover while the incoming track's bitmap prewarms so track changes
    // crossfade directly art-to-art without flashing the placeholder.
    var displayedUrl by remember { mutableStateOf(cleanUrl) }
    LaunchedEffect(cleanUrl) {
        if (cleanUrl == null || cleanUrl == displayedUrl) {
            displayedUrl = cleanUrl
            return@LaunchedEffect
        }
        if (PlayerCoverBitmapCache.get(cleanUrl) != null) {
            displayedUrl = cleanUrl
            return@LaunchedEffect
        }
        kotlinx.coroutines.withTimeoutOrNull(300L) {
            PlayerCoverBitmapCache.prewarm(appCtx, cleanUrl)
        }
        displayedUrl = cleanUrl
    }
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.foundation.LocalOverscrollFactory provides null,
    ) {
        if (crossfade) {
            Crossfade(
                targetState = displayedUrl,
                animationSpec = if (reduceMotion) snap() else tween(durationMillis = 240, easing = FastOutSlowInEasing),
                label = "coverArtworkCrossfade",
            ) { url ->
                CoverArtworkSlot(coverUrl = url, modifier = modifier)
            }
        } else {
            CoverArtworkSlot(coverUrl = cleanUrl, modifier = modifier)
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun CoverArtworkSlot(
    coverUrl: String?,
    modifier: Modifier = Modifier,
) {
    val cleanUrl = coverUrl?.takeIf { it.isNotBlank() }
    val cacheVersion = PlayerCoverBitmapCache.version
    val cached = remember(cleanUrl, cacheVersion) { PlayerCoverBitmapCache.get(cleanUrl) }
    val appCtx = LocalContext.current.applicationContext
    LaunchedEffect(cleanUrl) {
        if (cleanUrl != null && PlayerCoverBitmapCache.get(cleanUrl) == null) {
            PlayerCoverBitmapCache.prewarm(appCtx, cleanUrl)
        }
    }
    if (cached != null) {
        Image(
            bitmap = cached,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        // Key by URL so a newly appearing track never displays the previous track's retained drawable.
        androidx.compose.runtime.key(cleanUrl) {
            GlideImage(
                model = cleanUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                loading = placeholder(R.drawable.placeholder),
                failure = placeholder(R.drawable.placeholder),
                modifier = modifier,
                requestBuilderTransform = CoverDecodeTransform,
            )
        }
    }
}
private val ART_TITLE_GAP = 24.dp
private val ART_BOX_TOP_PAD = 8.dp
private val DISMISS_STRIP_HEIGHT = 44.dp

/** The player's side margin. Scrollable panels reach back across it. */
internal val PLAYER_GUTTER = 24.dp

/**
 * How wide the player's content is ever allowed to get: a sleeve and a volume slider stretched
 * across a tablet aren't a bigger player, just a coarser one.
 */
internal val PLAYER_MAX_WIDTH = 560.dp

/** How long the sleeve takes to travel between the full player and the header. */
private const val PANEL_TRAVEL_MS = com.music.spotui.ui.immersive.motion.ImmersiveMotion.LONG_MS

private val ArtCorner = RoundedCornerShape(14.dp)
private const val HERO_FADE_FRACTION = 0.42f
private const val MIX_BEAT_GROW = 0.025f

/** What the middle of the player shows. */
private object Panel {
    const val NONE = 0
    const val LYRICS = 1
    const val QUEUE = 2
}

/**
 * The sheet the player sits in, as the player sees it: dragged down from the top of the player
 * (the handle, the artwork, the credits) it follows the finger, and lets go with its speed.
 */
internal interface PlayerSheetDrag {
    fun drag(delta: Float)
    fun release(velocity: Float)
}

internal val LocalPlayerSheetDrag = staticCompositionLocalOf<PlayerSheetDrag?> { null }

/**
 * The downward half of a vertical drag on this element, handed to the sheet. Upward is not ours:
 * the crossing of the touch slop is left alone and nothing is consumed, so a tap, a scroll or a
 * child's own gesture keeps working.
 */
@Composable
internal fun Modifier.dragToClose(): Modifier {
    val sheet = LocalPlayerSheetDrag.current ?: return this
    val current by rememberUpdatedState(sheet)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var pulled = 0f
            val drag = awaitVerticalTouchSlopOrCancellation(down.id) { change, overSlop ->
                if (overSlop > 0f) {
                    pulled = overSlop
                    change.consume()
                }
            }
            if (drag == null || pulled <= 0f) return@awaitEachGesture
            val velocity = VelocityTracker()
            velocity.addPointerInputChange(drag)
            current.drag(pulled)
            val finished = verticalDrag(drag.id) { change ->
                velocity.addPointerInputChange(change)
                current.drag(change.positionChange().y)
                change.consume()
            }
            current.release(if (finished) velocity.calculateVelocity().y else 0f)
        }
    }
}

/** The grab handle over the full player with the playing album or playlist context directly beneath it. */
@Composable
internal fun PlayerDismissStrip(
    tint: Color,
    contextName: String = "",
    onOpenContext: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .height(DISMISS_STRIP_HEIGHT)
            .dragToClose()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (com.music.spotui.data.preferences.ImmersiveChromePref.handle) {
            Box(
                Modifier
                    .width(36.dp)
                    .height(5.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.36f)),
            )
        }
        AnimatedContent(
            targetState = contextName.trim(),
            transitionSpec = {
                fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith
                    fadeOut(tween(160, easing = FastOutSlowInEasing))
            },
            label = "nowPlayingContextLabel",
        ) { label ->
            if (label.isNotEmpty()) {
                val displayText = if (label.startsWith("Playing from ", ignoreCase = true)) label else "Playing from $label"
                Text(
                    text = displayText,
                    color = tint.copy(alpha = if (onOpenContext != null) 0.72f else 0.56f),
                    fontSize = 12.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(top = 5.dp, start = 28.dp, end = 28.dp)
                        .then(
                            if (onOpenContext != null) {
                                Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onOpenContext,
                                )
                            } else Modifier,
                        ),
                )
            } else {
                Spacer(Modifier.height(2.dp))
            }
        }
    }
}

private val TRACK_SWIPE_MIN_THRESHOLD = 96.dp
private val TRACK_SWIPE_CARD_GAP = 20.dp
private val TRACK_SWIPE_FLING_VELOCITY = 900.dp
private val TRACK_SWIPE_FLING_MIN_DRAG = 36.dp

private class CoverSwipeController(private val scope: CoroutineScope) {
    val offsetX = Animatable(0f)
    val creditsOffsetX = Animatable(0f)
    val creditsAlpha = Animatable(1f)
    var outgoingCoverUrl by mutableStateOf<String?>(null)
    var incomingCoverUrl by mutableStateOf<String?>(null)
    var overrideCoverUrl by mutableStateOf<String?>(null)
    var suppressNextCrossfade by mutableStateOf(false)
    var spanPx: Float = 0f
    private var latestActualCoverUrl: String = ""
    private var lastRewindAtMs: Long = 0L
    private var settleJob: Job? = null

    fun resolveShownCoverUrl(actualCoverUrl: String): String {
        outgoingCoverUrl?.let { return it }
        overrideCoverUrl?.let { return it }
        return actualCoverUrl
    }

    fun onActualCoverChanged(actualUrl: String) {
        if (actualUrl == latestActualCoverUrl && overrideCoverUrl == null) {
            return
        }
        latestActualCoverUrl = actualUrl
        if (actualUrl.isBlank()) return
        if (outgoingCoverUrl != null && incomingCoverUrl.isNullOrBlank() && actualUrl != outgoingCoverUrl) {
            incomingCoverUrl = actualUrl
        }
        if (overrideCoverUrl != null && actualUrl != outgoingCoverUrl) {
            overrideCoverUrl = null
        }
    }

    fun dragTo(rawDelta: Float, currentSpanPx: Float) {
        settleJob?.cancel()
        outgoingCoverUrl = null
        incomingCoverUrl = null
        overrideCoverUrl = null
        suppressNextCrossfade = true
        val limit = currentSpanPx.coerceAtLeast(1f)
        spanPx = limit
        val free = limit * 0.55f
        val damped = if (abs(rawDelta) <= free) {
            rawDelta
        } else {
            val extra = abs(rawDelta) - free
            sign(rawDelta) * (free + extra / (1f + extra / (limit * 0.65f)))
        }
        val frac = (abs(damped) / limit).coerceIn(0f, 1f)
        scope.launch {
            offsetX.snapTo(damped)
            creditsOffsetX.snapTo(damped * 0.14f)
            creditsAlpha.snapTo(1f - 0.35f * frac)
        }
    }

    fun springBack() {
        settleJob?.cancel()
        outgoingCoverUrl = null
        incomingCoverUrl = null
        overrideCoverUrl = null
        settleJob = scope.launch {
            launch {
                creditsAlpha.animateTo(1f, tween(durationMillis = 180, easing = FastOutSlowInEasing))
            }
            launch {
                creditsOffsetX.animateTo(0f, spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow))
            }
            offsetX.animateTo(
                0f,
                spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
            )
            suppressNextCrossfade = false
        }
    }

    fun stepByButton(
        direction: Int,
        fallbackSpanPx: Float,
        currentCover: String,
        neighborCover: String?,
        positionMs: Long,
        trigger: () -> Unit,
    ) {
        val effectiveSpan = spanPx.takeIf { it > 1f } ?: fallbackSpanPx.coerceAtLeast(1f)
        val now = android.os.SystemClock.elapsedRealtime()
        if (direction > 0 && positionMs > 3_000L && now - lastRewindAtMs > 3_000L) {
            lastRewindAtMs = now
            settleJob?.cancel()
            outgoingCoverUrl = null
            incomingCoverUrl = null
            overrideCoverUrl = null
            suppressNextCrossfade = false
            trigger()
            settleJob = scope.launch {
                launch {
                    creditsOffsetX.snapTo(0f)
                    creditsOffsetX.animateTo(effectiveSpan * 0.04f, tween(85, easing = FastOutSlowInEasing))
                    creditsOffsetX.animateTo(0f, spring(dampingRatio = 0.65f, stiffness = 520f))
                }
                offsetX.snapTo(0f)
                offsetX.animateTo(effectiveSpan * 0.12f, tween(90, easing = FastOutSlowInEasing))
                offsetX.animateTo(0f, spring(dampingRatio = 0.64f, stiffness = 500f))
            }
            return
        }
        lastRewindAtMs = 0L
        val baseCover = if (outgoingCoverUrl != null) {
            incomingCoverUrl ?: overrideCoverUrl ?: latestActualCoverUrl.ifBlank { currentCover }
        } else {
            currentCover
        }
        commit(
            direction = direction,
            currentSpanPx = effectiveSpan,
            currentCover = baseCover,
            neighborCover = neighborCover,
            fromButton = true,
            trigger = trigger,
        )
    }

    fun commit(
        direction: Int,
        currentSpanPx: Float,
        currentCover: String,
        neighborCover: String?,
        fromButton: Boolean = false,
        trigger: () -> Unit,
    ) {
        settleJob?.cancel()
        val effectiveSpan = currentSpanPx.coerceAtLeast(1f)
        spanPx = effectiveSpan
        val targetCover = neighborCover?.takeIf { it.isNotBlank() }
        outgoingCoverUrl = currentCover
        incomingCoverUrl = targetCover
        overrideCoverUrl = null
        suppressNextCrossfade = true
        val targetX = direction * effectiveSpan
        val slideMs = if (fromButton) 180 else 145
        val snapEasing = androidx.compose.animation.core.CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
        trigger()
        settleJob = scope.launch {
            if (fromButton) {
                offsetX.snapTo(0f)
            }
            launch {
                creditsAlpha.animateTo(0.20f, tween(durationMillis = slideMs / 2, easing = snapEasing))
            }
            launch {
                creditsOffsetX.animateTo(direction * effectiveSpan * 0.08f, tween(durationMillis = slideMs / 2, easing = snapEasing))
                creditsOffsetX.snapTo(-direction * effectiveSpan * 0.07f)
                launch {
                    creditsAlpha.animateTo(1f, tween(durationMillis = 150, easing = snapEasing))
                }
                creditsOffsetX.animateTo(0f, spring(dampingRatio = 0.84f, stiffness = 560f))
            }
            offsetX.animateTo(
                targetX,
                tween(durationMillis = slideMs, easing = snapEasing),
            )
            val landedCover = incomingCoverUrl
                ?: latestActualCoverUrl.takeIf { it.isNotBlank() && it != currentCover }
            outgoingCoverUrl = null
            incomingCoverUrl = null
            val actualUpdated = latestActualCoverUrl.isNotBlank() && latestActualCoverUrl != currentCover
            if (actualUpdated) {
                overrideCoverUrl = null
            } else if (!landedCover.isNullOrBlank()) {
                overrideCoverUrl = landedCover
            }
            offsetX.snapTo(0f)
            if (overrideCoverUrl != null) {
                val held = overrideCoverUrl
                delay(750)
                if (overrideCoverUrl == held) {
                    overrideCoverUrl = null
                }
            }
            delay(16)
            suppressNextCrossfade = false
        }
    }
}

@Composable
private fun rememberCoverSwipeController(actualCoverUrl: String): CoverSwipeController {
    val scope = rememberCoroutineScope()
    val controller = remember(scope) { CoverSwipeController(scope) }
    androidx.compose.runtime.SideEffect {
        controller.onActualCoverChanged(actualCoverUrl)
    }
    return controller
}

@Composable
private fun rememberNeighborCovers(adPlaying: Boolean): Triple<String?, String?, String?> {
    if (adPlaying) return Triple(null, null, null)
    val np by com.music.spotui.di.SongPlayer.nowPlaying
    val queue by com.music.spotui.di.SongPlayer.engineQueue
    val upcoming = queue.queued + queue.nextUp
    val prevRaw = np.prev?.coverUri?.takeIf { it.isNotBlank() }
    val nextRaw = (upcoming.firstOrNull()?.song?.coverUri?.takeIf { it.isNotBlank() }
        ?: np.next?.coverUri?.takeIf { it.isNotBlank() })
    val next2Raw = upcoming.getOrNull(1)?.song?.coverUri?.takeIf { it.isNotBlank() }
    val prev = prevRaw?.let(app.myspoti.host.android.Covers::large)
    val next = nextRaw?.let(app.myspoti.host.android.Covers::large)
    val next2 = next2Raw?.let(app.myspoti.host.android.Covers::large)
    val appCtx = LocalContext.current.applicationContext
    LaunchedEffect(prev, next, next2) {
        for (url in listOfNotNull(prev, next, next2).distinct()) {
            launch { PlayerCoverBitmapCache.prewarm(appCtx, url) }
        }
    }
    return Triple(prev, next, next2)
}

@Composable
private fun Modifier.swipeToChangeTrack(
    enabled: Boolean,
    actions: ImmersivePlayerActions,
    swipe: CoverSwipeController,
    currentCoverUrl: String,
    prevCoverUrl: String?,
    nextCoverUrl: String?,
): Modifier {
    val on by rememberUpdatedState(enabled)
    val current by rememberUpdatedState(actions)
    val curCover by rememberUpdatedState(currentCoverUrl)
    val prevCover by rememberUpdatedState(prevCoverUrl)
    val nextCover by rememberUpdatedState(nextCoverUrl)
    return pointerInput(swipe) {
        val minThreshold = TRACK_SWIPE_MIN_THRESHOLD.toPx()
        val gapPx = TRACK_SWIPE_CARD_GAP.toPx()
        val flingVel = TRACK_SWIPE_FLING_VELOCITY.toPx()
        val flingMinDrag = TRACK_SWIPE_FLING_MIN_DRAG.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!on) return@awaitEachGesture
            val slopped = awaitTouchSlopOrCancellation(down.id) { change, _ ->
                val moved = change.position - down.position
                if (abs(moved.x) > abs(moved.y)) change.consume()
            } ?: return@awaitEachGesture
            val sidePx = size.width.toFloat().coerceAtLeast(1f)
            val spanPx = sidePx + gapPx
            val threshold = maxOf(minThreshold, sidePx * 0.22f)
            val velocity = VelocityTracker()
            velocity.addPointerInputChange(down)
            velocity.addPointerInputChange(slopped)
            var dragged = (slopped.position - down.position).x
            var armedDir = 0
            swipe.dragTo(dragged, spanPx)
            val finished = drag(slopped.id) { change ->
                velocity.addPointerInputChange(change)
                dragged += change.positionChange().x
                change.consume()
                swipe.dragTo(dragged, spanPx)
                val nowDir = when {
                    dragged <= -threshold -> -1
                    dragged >= threshold -> 1
                    else -> 0
                }
                if (nowDir != armedDir) {
                    armedDir = nowDir
                    com.music.spotui.di.Haptics.tick()
                }
            }
            if (!finished) {
                swipe.springBack()
                return@awaitEachGesture
            }
            val vx = velocity.calculateVelocity().x
            val commitDir = when {
                dragged <= -threshold || (vx <= -flingVel && dragged <= -flingMinDrag) -> -1
                dragged >= threshold || (vx >= flingVel && dragged >= flingMinDrag) -> 1
                else -> 0
            }
            if (commitDir != 0 && armedDir != commitDir) {
                com.music.spotui.di.Haptics.tick()
            }
            when (commitDir) {
                -1 -> swipe.commit(-1, spanPx, curCover, nextCover) { current.next() }
                1 -> swipe.commit(1, spanPx, curCover, prevCover) { current.swipePrevious() }
                else -> swipe.springBack()
            }
        }
    }
}

/**
 * The Immersive look's player: the cover's colours drifting behind a large cover, the credits,
 * a scrubber, the transport, the volume and a row of lyrics, devices and queue.
 *
 * Opening the lyrics or the queue moves the cover up into a small header with the credits beside
 * it; [ImmersiveLyricsPanel] or [ImmersiveQueuePanel] takes the middle and the controls below
 * stay where they are. [navController] is for the "more" sheet (artist, album, playlists…):
 * without it the button is not shown.
 */
@OptIn(ExperimentalGlideComposeApi::class, ExperimentalFoundationApi::class)
@Composable
fun ImmersivePlayer(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    modifier: Modifier = Modifier,
    navController: NavController? = null,
) {
    val context = LocalContext.current
    val palette = rememberArtworkColors(state.coverUrl.takeIf { it.isNotBlank() })
    // A crossfade: the colours of the song going out, as they were when it began (the new cover's
    // own come once it is loaded, and rememberArtworkColors keeps the old ones until then).
    val blend = state.blend
    val outgoingPalette = remember(blend) { palette }
    // The tint is the words' colour: it changes with them, half way.
    val tintPalette = if (blend?.outgoingWords == true) outgoingPalette else palette
    val tint by animateColorAsState(playerTintOf(tintPalette), tween(com.music.spotui.ui.immersive.motion.ImmersiveMotion.TINT_MS), label = "playerTint")

    var panel by rememberSaveable { mutableIntStateOf(Panel.NONE) }
    var lyricsFullscreen by rememberSaveable { mutableStateOf(false) }
    val reduceMotion = com.music.spotui.ui.look.rememberReduceMotion()
    val lyricsMotionMs = if (reduceMotion) 0 else PANEL_TRAVEL_MS
    // Move the same list between layouts: expanding keeps manual scroll, translation, selection
    // and the playhead alive, including when the window switches to the landscape layout.
    val lyricsContent = remember {
        movableContentOf<PaddingValues> { insets ->
            ImmersiveLyricsPanel(
                Modifier.fillMaxSize(), insets,
                onExpand = if (lyricsFullscreen) null else ({ lyricsFullscreen = true }),
            )
        }
    }
    var showMenu by remember { mutableStateOf(false) }
    var showDevices by remember { mutableStateOf(false) }
    var showQuality by remember { mutableStateOf(false) }
    var showNerd by remember { mutableStateOf(false) }
    val lyricsOpen = panel == Panel.LYRICS
    val queueOpen = panel == Panel.QUEUE


    // 0 with the full player, 1 with the cover in the header. Smooth damped spring for fluent transitions.
    val collapse = animateFloatAsState(
        targetValue = if (panel == Panel.NONE) 0f else 1f,
        animationSpec = if (reduceMotion) tween(0) else spring(
            dampingRatio = 0.90f,
            stiffness = 280f,
        ),
        label = "playerCollapse",
    )
    val pauseScale = rememberPauseScale(state.playing)
    val volume = rememberPlayerVolume()
    val density = LocalDensity.current
    val fallbackSpanPx = with(density) { 340.dp.toPx() }
    val gapPx = with(density) { TRACK_SWIPE_CARD_GAP.toPx() }
    val coverSwipe = rememberCoverSwipeController(state.coverUrl)
    val (prevCoverUrl, nextCoverUrl, next2CoverUrl) = rememberNeighborCovers(state.adPlaying)
    val shownCoverUrl = coverSwipe.resolveShownCoverUrl(state.coverUrl)
    val swipeSign by remember(coverSwipe) {
        derivedStateOf {
            when {
                coverSwipe.offsetX.value < -0.5f -> -1
                coverSwipe.offsetX.value > 0.5f -> 1
                else -> 0
            }
        }
    }
    val curShownCover by rememberUpdatedState(shownCoverUrl)
    val curPrevCover by rememberUpdatedState(prevCoverUrl)
    val curNextCover by rememberUpdatedState(nextCoverUrl)
    val curActions by rememberUpdatedState(actions)
    val curPositionMs by rememberUpdatedState(state.positionMs)
    val onNextWithAnim: () -> Unit = remember(coverSwipe, fallbackSpanPx) {
        {
            coverSwipe.stepByButton(
                direction = -1,
                fallbackSpanPx = fallbackSpanPx,
                currentCover = curShownCover,
                neighborCover = curNextCover,
                positionMs = curPositionMs(),
            ) { curActions.next() }
        }
    }
    val onPreviousWithAnim: () -> Unit = remember(coverSwipe, fallbackSpanPx) {
        {
            coverSwipe.stepByButton(
                direction = 1,
                fallbackSpanPx = fallbackSpanPx,
                currentCover = curShownCover,
                neighborCover = curPrevCover,
                positionMs = curPositionMs(),
            ) { curActions.previous() }
        }
    }

    // The song's Canvas, behind the player once its first frame is drawn. The cover opens into it:
    // the clip fades in from a little closer while the sleeve grows and fades away. The lyrics or
    // the queue close it the same way back: the clip (paused under them) fades out to the cover's
    // backdrop and the sleeve returns as the header's thumbnail, rather than a still clip showing
    // around the panel; closing the panel opens the cover into the clip again.
    val albumName = state.album.ifBlank { state.song?.album.orEmpty() }
    val (canvasUrl, resolvedSquareMotion) = rememberImmersiveVisuals(
        state = state,
        albumName = albumName,
        allowSquareWhenFullscreen = panel != Panel.NONE,
    )
    var canvasShown by remember(canvasUrl) {
        mutableStateOf(canvasUrl != null && com.music.spotui.ui.components.CanvasPlayer.isReady(canvasUrl))
    }
    val musicVideoEnabled = com.music.spotui.data.preferences.MusicVideoPref.on
    val musicVideoActive = com.music.spotui.video.ReveraMusicVideoController.active.value
    val musicVideoFullscreen = com.music.spotui.video.ReveraMusicVideoController.fullscreen.value
    LaunchedEffect(musicVideoEnabled, state.trackId, state.title, state.artist, state.isEpisode, state.adPlaying) {
        if (!musicVideoEnabled) {
            com.music.spotui.video.ReveraMusicVideoController.clearForDisabledSetting()
        } else {
            val uri = com.music.spotui.di.SongPlayer.nowPlaying.value.uri.ifBlank { state.trackId }
            com.music.spotui.video.ReveraMusicVideoController.resolveForTrack(
                trackUri = uri,
                title = state.title,
                artist = state.artist,
                durationMs = state.durationMs,
                isPodcastOrAd = state.isEpisode || state.adPlaying,
            )
        }
    }
    LaunchedEffect(panel, PlayerSheet.open.value) {
        if ((!PlayerSheet.open.value || (panel != Panel.NONE && panel != Panel.LYRICS)) &&
            com.music.spotui.video.ReveraMusicVideoController.active.value &&
            com.music.spotui.video.ReveraMusicVideoController.activeQueueTrack.value == null
        ) {
            com.music.spotui.video.ReveraMusicVideoController.switchToAudio(resumePlayback = true)
        }
    }
    val canvasOn = canvasUrl != null && canvasShown && !state.adPlaying && panel == Panel.NONE && !musicVideoActive
    val squareMotionUrl = if (canvasOn || musicVideoActive) null else resolvedSquareMotion
    // Opening on a clip already showing starts at the end; every later change animates from where it is.
    val canvasOpen = remember { androidx.compose.animation.core.Animatable(if (canvasOn) 1f else 0f) }
    // Opening the player: the heart of the song shown is checked again if its state is old.
    LaunchedEffect(Unit) { com.music.spotui.di.SongPlayer.refreshLikedIfStale() }
    LaunchedEffect(canvasOn) {
        val target = if (canvasOn) 1f else 0f
        val left = kotlin.math.abs(target - canvasOpen.value)
        // A panel opening: the clip leaves with the cover's travel to the header, not after it.
        val ms = if (!canvasOn && panel != Panel.NONE) PANEL_TRAVEL_MS else CANVAS_OPEN_MS
        if (left > 0f) canvasOpen.animateTo(target, tween((ms * left).toInt(), easing = FastOutSlowInEasing))
    }

    // Back exits fullscreen video -> fullscreen lyrics -> open panel (lyrics/queue) -> Mode A video -> closes player sheet.
    BackHandler(enabled = musicVideoFullscreen || lyricsFullscreen || panel != Panel.NONE || musicVideoActive) {
        when {
            musicVideoFullscreen -> com.music.spotui.video.ReveraMusicVideoController.setFullscreen(false)
            lyricsFullscreen -> lyricsFullscreen = false
            panel != Panel.NONE -> panel = Panel.NONE
            musicVideoActive -> com.music.spotui.video.ReveraMusicVideoController.switchToAudio(resumePlayback = true)
        }
    }

    // The wave that leaves the cover when a mix is over, over everything.
    // Not over an open panel: the lyrics or the queue drawing in and springing back with the mix
    // moved the lines being read (reported as particularly bad on the lyrics). Nor over a Canvas:
    // the clip stays full screen, so the controls sprang about over it and the wave crossed the
    // video (reported as the end of the mix bugging on a Canvas).
    val mixMotion = state.mixPulse.takeIf { panel == Panel.NONE && !canvasOn }
    BoxWithConstraints(modifier.fillMaxSize().mixWave(mixMotion, Color.White)) {
        // Wider than tall (a phone on its side, a tablet), or a large portrait tablet: the cover
        // beside the controls. Very wide windows (DeX, large tablets): the lyrics and the queue
        // open in a third pane instead of over the cover.
        val window = com.music.spotui.ui.components.windowSize()
        // Never a phone held upright, whatever this box measures for a moment (WindowSize.portraitPhone).
        val landscape = window.playerSideBySide(maxWidth, maxHeight)
        val sidePane = window.large && maxWidth >= SIDE_PANE_MIN_WIDTH
        val playerWidth = maxWidth
        // Interpolate the expanded cover; every size collapses to the same queue/lyrics thumbnail.
        val coverSize = com.music.spotui.data.preferences.PlayerCoverSizing.expansion(
            com.music.spotui.data.preferences.ImmersivePlayerCoverPref.size,
            com.music.spotui.data.preferences.ImmersivePlayerCoverPref.fullScreen, window.large,
        )
        val heroMode = coverSize > 0f
        val albumBlurBackdrop = landscape || !heroMode
        LaunchedEffect(shownCoverUrl, prevCoverUrl, nextCoverUrl, next2CoverUrl, albumBlurBackdrop) {
            val appCtx = context.applicationContext
            val glide = com.bumptech.glide.Glide.with(appCtx)
            for (url in listOfNotNull(shownCoverUrl.takeIf { it.isNotBlank() }, nextCoverUrl, prevCoverUrl, next2CoverUrl).distinct()) {
                if (url.isNotBlank()) {
                    launch { PlayerCoverBitmapCache.prewarm(appCtx, url) }
                    runCatching {
                        glide.load(url)
                            .dontAnimate()
                            .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
                            .preload(COVER_DECODE_PX, COVER_DECODE_PX)
                        if (albumBlurBackdrop) {
                            glide.load(url)
                                .dontAnimate()
                                .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
                                .transform(AlbumBackdropBlurTransformation)
                                .preload(ALBUM_BLUR_DECODE_PX, ALBUM_BLUR_DECODE_PX)
                        } else {
                            glide.load(url)
                                .dontAnimate()
                                .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
                                .transform(BackdropBlurTransformation)
                                .preload(PORTRAIT_BLUR_DECODE_PX, PORTRAIT_BLUR_DECODE_PX)
                        }
                    }
                    com.music.spotui.ui.look.prewarmArtworkColors(context, url)
                    com.music.spotui.di.Palette.prewarm(context, url)
                }
            }
        }
        val isAppleCanvas = canvasUrl != null && !landscape && com.music.spotui.ui.components.isAppleMotion(canvasUrl)
        val isSpotifyCanvas = canvasUrl != null && !landscape && !isAppleCanvas
        val spotifyCanvasActive = canvasOn && isSpotifyCanvas
        // BitChord-style Spotify Canvas presentation:
        // - Lower deck uses progressive frosted blur + blurred artwork blend just like Apple Music full-screen art.
        // - Tapping anywhere above the media controls toggles showing song name, artist name, like song, and three-dot menu (+ controls).
        var canvasControlsOpen by remember(canvasUrl) { mutableStateOf(true) }
        val autoHideCanvas = true
        LaunchedEffect(spotifyCanvasActive, canvasControlsOpen, autoHideCanvas, state.playing, panel, showMenu, showDevices, showQuality, showNerd) {
            if (!spotifyCanvasActive || !canvasControlsOpen || !autoHideCanvas || !state.playing ||
                panel != Panel.NONE || showMenu || showDevices || showQuality || showNerd
            ) return@LaunchedEffect
            delay(SPOTIFY_CANVAS_AUTO_HIDE_MS)
            canvasControlsOpen = false
        }
        LaunchedEffect(spotifyCanvasActive, panel) {
            if (spotifyCanvasActive && panel != Panel.NONE) canvasControlsOpen = true
        }
        val canvasChromeAlpha = animateFloatAsState(
            targetValue = if (!spotifyCanvasActive || canvasControlsOpen) 1f else 0f,
            animationSpec = tween(
                durationMillis = if (reduceMotion) 0 else SPOTIFY_CANVAS_CONTROLS_MS,
                easing = FastOutSlowInEasing,
            ),
            label = "spotifyCanvasChromeAlpha",
        )
        val canvasDimAlpha = animateFloatAsState(
            targetValue = if (spotifyCanvasActive && canvasControlsOpen) 0.44f else 0f,
            animationSpec = tween(
                durationMillis = if (reduceMotion) 0 else SPOTIFY_CANVAS_CONTROLS_MS,
                easing = FastOutSlowInEasing,
            ),
            label = "spotifyCanvasDimAlpha",
        )
        val canvasHaze = remember { HazeState() }
        val dismissProgress = com.music.spotui.ui.navigation.LocalPlayerDismissProgress.current

        val backdropCoverUrl = coverSwipe.incomingCoverUrl ?: shownCoverUrl.ifBlank { state.coverUrl }
        ImmersivePlayerBackdropAndCanvas(
            palette = palette,
            outgoingPalette = outgoingPalette,
            blend = blend,
            trackKey = state.coverUrl,
            shownCoverUrl = backdropCoverUrl,
            landscape = landscape,
            albumBlurBackdrop = albumBlurBackdrop,
            canvasUrl = canvasUrl,
            isSpotifyCanvas = isSpotifyCanvas,
            isAppleCanvas = isAppleCanvas,
            spotifyCanvasActive = spotifyCanvasActive,
            canvasControlsOpen = canvasControlsOpen,
            reduceMotion = reduceMotion,
            canvasHaze = canvasHaze,
            canvasOpen = canvasOpen,
            canvasDimAlpha = canvasDimAlpha,
            collapse = collapse,
            canvasPlaying = PlayerSheet.open.value && state.playing && !state.buffering && panel == Panel.NONE && !musicVideoActive,
            dismissProgress = dismissProgress,
            onCanvasFirstFrame = { canvasShown = true },
        )

        Box(Modifier.fillMaxSize().mixSqueeze(mixMotion)) {
            CompositionLocalProvider(LocalPlayerTint provides tint) {
                if (landscape) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val d = dismissProgress()
                                translationY = d * 140.dp.toPx()
                                alpha = (1f - d * 1.5f).coerceIn(0f, 1f)
                            },
                    ) {
                        LandscapePlayer(
                            state = state,
                            actions = actions,
                            tint = tint,
                            panel = panel,
                            lyricsContent = lyricsContent,
                            lyricsFullscreen = lyricsFullscreen && lyricsOpen,
                            onCollapseLyrics = { lyricsFullscreen = false },
                            lyricsMotionMs = lyricsMotionMs,
                            pauseScale = pauseScale,
                            volume = volume,
                            coverSwipe = coverSwipe,
                            swipeSign = swipeSign,
                            shownCoverUrl = shownCoverUrl,
                            prevCoverUrl = prevCoverUrl,
                            nextCoverUrl = nextCoverUrl,
                            gapPx = gapPx,
                            onPreviousStep = onPreviousWithAnim,
                            onNextStep = onNextWithAnim,
                            onToggleLyrics = { lyricsFullscreen = false; panel = if (lyricsOpen) Panel.NONE else Panel.LYRICS },
                            onToggleQueue = { lyricsFullscreen = false; panel = if (queueOpen) Panel.NONE else Panel.QUEUE },
                            onOpenDevices = { showDevices = true },
                            onMore = if (navController != null && state.song != null) ({ showMenu = true }) else null,
                            onSource = { showQuality = true },
                            onSourceLong = { showNerd = true },
                            sidePane = sidePane,
                        )
                    }
                } else {
                    ImmersivePortraitPlayer(
                        state = state,
                        actions = actions,
                        tint = tint,
                        panel = panel,
                        onPanelChange = { panel = it },
                        lyricsContent = lyricsContent,
                        lyricsFullscreen = lyricsFullscreen,
                        onCollapseLyrics = { lyricsFullscreen = false },
                        lyricsOpen = lyricsOpen,
                        queueOpen = queueOpen,
                        lyricsMotionMs = lyricsMotionMs,
                        reduceMotion = reduceMotion,
                        windowLarge = window.large,
                        playerWidth = playerWidth,
                        coverSize = coverSize,
                        heroMode = heroMode,
                        collapse = collapse,
                        pauseScale = pauseScale,
                        volume = volume,
                        coverSwipe = coverSwipe,
                        swipeSign = swipeSign,
                        shownCoverUrl = shownCoverUrl,
                        prevCoverUrl = prevCoverUrl,
                        nextCoverUrl = nextCoverUrl,
                        squareMotionUrl = squareMotionUrl,
                        canvasOn = canvasOn,
                        canvasOpen = canvasOpen,
                        spotifyCanvasActive = spotifyCanvasActive,
                        canvasControlsOpen = canvasControlsOpen,
                        onToggleCanvasControls = { canvasControlsOpen = !canvasControlsOpen },
                        canvasChromeAlpha = canvasChromeAlpha,
                        gapPx = gapPx,
                        dismissProgress = dismissProgress,
                        onPreviousStep = onPreviousWithAnim,
                        onNextStep = onNextWithAnim,
                        onOpenDevices = { showDevices = true },
                        onMore = if (navController != null && state.song != null) ({ showMenu = true }) else null,
                        onSource = { showQuality = true },
                        onSourceLong = { showNerd = true },
                    )
                }
            }
            if (com.music.spotui.data.preferences.ImmersiveChromePref.stats && panel == Panel.NONE && (!spotifyCanvasActive || canvasControlsOpen)) {
                androidx.compose.material3.IconButton(
                    onClick = { showNerd = true },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 4.dp)
                        .graphicsLayer { alpha = (1f - dismissProgress() * 2.1f).coerceIn(0f, 1f) },
                ) {
                    androidx.compose.material3.Icon(Icons.Rounded.Equalizer, stringResource(R.string.nerd_title), tint = tint)
                }
            }
        }
    }

    if (musicVideoActive && musicVideoFullscreen) {
        MusicVideoFullscreenDialog(
            title = state.title,
            artist = state.artist,
            onDismiss = { com.music.spotui.video.ReveraMusicVideoController.setFullscreen(false) },
        )
    }
    if (showDevices) DevicesSheet { showDevices = false }
    if (showQuality) com.music.spotui.ui.components.QualitySheet { showQuality = false }
    if (showNerd) com.music.spotui.ui.components.StatsForNerdsSheet { showNerd = false }
    val song = state.song
    if (showMenu && song != null && navController != null) {
        ImmersiveSongOptionsSheet(
            song = song,
            navController = navController,
            context = context,
            onDismiss = { showMenu = false },
            nowPlaying = true,
            onOpenQueue = { panel = Panel.QUEUE },
            lyricsOpen = lyricsOpen,
        )
    }
}

private fun lerpF(start: Float, end: Float, fraction: Float): Float = start + (end - start) * fraction

@androidx.compose.runtime.Immutable
private data class PortraitPlayerMetrics(
    val maxWidth: Dp,
    val contentWidth: Dp,
    val left: Dp,
    val fullArt: Dp,
    val coverSize: Float,
    val heroBleedTop: Dp,
    val heroBottomInBox: Dp,
    val spare: Dp,
    val groupTop: Dp,
    val titleGap: Dp,
    val stripHeight: Dp,
) {
    fun artWidth(p: Float): Dp = lerp(lerp(fullArt, maxWidth, coverSize), THUMB_SIZE, p)
    fun artHeight(p: Float): Dp = lerp(lerp(fullArt, heroBleedTop + heroBottomInBox, coverSize), THUMB_SIZE, p)
    fun artTop(p: Float): Dp = lerp(lerp(ART_BOX_TOP_PAD + groupTop, -heroBleedTop, coverSize), ART_BOX_TOP_PAD, p)
    fun artStart(p: Float): Dp = lerp(lerp(left + (contentWidth - fullArt) / 2, 0.dp, coverSize), left, p)
    fun titleTop(p: Float): Dp = ART_BOX_TOP_PAD + lerp(spare + fullArt + titleGap, 0.dp, p)
    fun titleStart(p: Float): Dp = lerp(0.dp, THUMB_SIZE + 12.dp, p)
}

@Composable
private fun ImmersivePlayerBackdropAndCanvas(
    palette: MeshPalette,
    outgoingPalette: MeshPalette,
    blend: SongBlend?,
    trackKey: String,
    shownCoverUrl: String,
    landscape: Boolean,
    albumBlurBackdrop: Boolean,
    canvasUrl: String?,
    isSpotifyCanvas: Boolean,
    isAppleCanvas: Boolean,
    spotifyCanvasActive: Boolean,
    canvasControlsOpen: Boolean,
    reduceMotion: Boolean,
    canvasHaze: HazeState,
    canvasOpen: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    canvasDimAlpha: State<Float>,
    collapse: State<Float>,
    canvasPlaying: Boolean,
    dismissProgress: () -> Float,
    onCanvasFirstFrame: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val d = dismissProgress()
                // Fade backdrop & black base quickly on swipe-down so the page underneath is revealed behind the flying artwork.
                alpha = (1f - d * 1.45f).coerceIn(0f, 1f)
            }
            .background(Color.Black),
    ) {
        PlayerBackdrop(
            palette = palette,
            outgoing = outgoingPalette,
            blend = blend,
            trackKey = trackKey,
            coverUrl = shownCoverUrl,
            portrait = !landscape,
            albumBlurBackdrop = albumBlurBackdrop,
            active = PlayerSheet.open.value && !spotifyCanvasActive,
        )
    }
    if (canvasUrl != null) {
        // Draw-phase frosted deck reveal avoids mounting/destroying HazeEffectNode mid-animation
        // and completely suspends live video haze capture while the deck is collapsed.
        val targetDeckOpen = spotifyCanvasActive && canvasControlsOpen
        val canvasDeckReveal = remember { Animatable(if (targetDeckOpen) 1f else 0f) }
        LaunchedEffect(targetDeckOpen, reduceMotion) {
            val target = if (targetDeckOpen) 1f else 0f
            if (reduceMotion) {
                canvasDeckReveal.snapTo(target)
            } else {
                canvasDeckReveal.animateTo(
                    targetValue = target,
                    animationSpec = tween(SPOTIFY_CANVAS_CONTROLS_MS, easing = FastOutSlowInEasing),
                )
            }
        }
        val showCanvasDeck by remember(isSpotifyCanvas, canvasDeckReveal) {
            derivedStateOf { isSpotifyCanvas && canvasDeckReveal.value > 0.002f }
        }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = (1f - dismissProgress() * 1.55f).coerceIn(0f, 1f)
                }
                .then(if (showCanvasDeck) Modifier.hazeSource(canvasHaze) else Modifier),
        ) {
            com.music.spotui.ui.screens.CanvasVideo(
                url = canvasUrl,
                onFirstFrame = onCanvasFirstFrame,
                playing = canvasPlaying,
                modifier = (if (isAppleCanvas) Modifier.appleBlend() else Modifier.fillMaxSize()).graphicsLayer {
                    val o = canvasOpen.value
                    alpha = o
                    val s = 1f + CANVAS_OPEN_ZOOM * (1f - o)
                    scaleX = s
                    scaleY = s
                },
            )
        }
        if (isSpotifyCanvas) {
            // Apple Music full-screen art blur + BitChord frosted glass deck on Spotify Canvas.
            // Progressive vertical feather from transparent top into live Haze blur + soft cover blur
            // behind the lower credits & controls, animated purely in draw phase at 120Hz.
            if (showCanvasDeck) {
                Box(Modifier.fillMaxSize()) {
                    SpotifyCanvasBlurDeck(
                        hazeState = canvasHaze,
                        coverUrl = shownCoverUrl,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(0.58f)
                            .graphicsLayer {
                                val r = canvasDeckReveal.value
                                alpha = r * (1f - dismissProgress() * 1.9f).coerceIn(0f, 1f)
                                translationY = size.height * 0.22f * (1f - r)
                            },
                    )
                }
            }
            // Subtle whole-canvas dim while controls are open; read in draw phase (zero recompositions).
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = canvasOpen.value * canvasDimAlpha.value * (1f - dismissProgress() * 1.55f).coerceIn(0f, 1f)
                    }
                    .background(Color.Black),
            )
        } else if (!isAppleCanvas) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = canvasOpen.value * (0.55f + 0.45f * collapse.value) * (1f - dismissProgress() * 1.55f).coerceIn(0f, 1f)
                    }
                    .background(CanvasShade),
            )
        }
    }
}

@Composable
private fun ImmersivePortraitPlayer(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    tint: Color,
    panel: Int,
    onPanelChange: (Int) -> Unit,
    lyricsContent: @Composable (PaddingValues) -> Unit,
    lyricsFullscreen: Boolean,
    onCollapseLyrics: () -> Unit,
    lyricsOpen: Boolean,
    queueOpen: Boolean,
    lyricsMotionMs: Int,
    reduceMotion: Boolean,
    windowLarge: Boolean,
    playerWidth: Dp,
    coverSize: Float,
    heroMode: Boolean,
    collapse: State<Float>,
    pauseScale: State<Float>,
    volume: PlayerVolume,
    coverSwipe: CoverSwipeController,
    swipeSign: Int,
    shownCoverUrl: String,
    prevCoverUrl: String?,
    nextCoverUrl: String?,
    squareMotionUrl: String?,
    canvasOn: Boolean,
    canvasOpen: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    spotifyCanvasActive: Boolean,
    canvasControlsOpen: Boolean,
    onToggleCanvasControls: () -> Unit,
    canvasChromeAlpha: State<Float>,
    gapPx: Float,
    dismissProgress: () -> Float,
    onPreviousStep: () -> Unit,
    onNextStep: () -> Unit,
    onOpenDevices: () -> Unit,
    onMore: (() -> Unit)?,
    onSource: () -> Unit,
    onSourceLong: () -> Unit,
) {
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .zIndex(2f)
                    .graphicsLayer {
                        val d = dismissProgress()
                        alpha = (1f - d * 2.1f).coerceIn(0f, 1f)
                        translationY = d * 20.dp.toPx()
                    },
            ) {
                PlayerDismissStrip(
                    tint = tint,
                    contextName = if (state.adPlaying) "" else state.contextName.ifBlank { state.album },
                    onOpenContext = if (state.adPlaying) null else actions.openContext,
                ) { actions.close() }
            }

            val lyricPreview = com.music.spotui.data.preferences.PlayerLyricsCardPref.shown && !state.adPlaying
            val stripHeight = lyricPreviewHeight()
            val titleGap = ART_TITLE_GAP + if (lyricPreview) stripHeight else 0.dp
            val blockMax = if (windowLarge) minOf(playerWidth - PLAYER_GUTTER * 2, PLAYER_MAX_WIDTH) +
                ART_BOX_TOP_PAD + titleGap + HEADER_HEIGHT + 16.dp else Dp.Infinity
            Column(Modifier.weight(1f).fillMaxWidth().zIndex(1f), verticalArrangement = Arrangement.Center) {
                BoxWithConstraints(Modifier.weight(1f, fill = !windowLarge).heightIn(max = blockMax).fillMaxWidth()) {
                    val contentWidth = minOf(maxWidth - PLAYER_GUTTER * 2, PLAYER_MAX_WIDTH)
                    val left = (maxWidth - contentWidth) / 2
                    val maxSquareArt = minOf(contentWidth, maxHeight - ART_BOX_TOP_PAD - titleGap - HEADER_HEIGHT - 16.dp)
                        .coerceAtLeast(THUMB_SIZE)
                    val coverScale = com.music.spotui.data.preferences.PlayerCoverSizing.squareScale(
                        com.music.spotui.data.preferences.ImmersivePlayerCoverPref.size,
                    )
                    val fullArt = if (heroMode) maxSquareArt else (maxSquareArt * coverScale).coerceAtLeast(THUMB_SIZE)
                    val spare = (maxHeight - ART_BOX_TOP_PAD - fullArt - titleGap - HEADER_HEIGHT - 16.dp)
                        .coerceAtLeast(0.dp)
                    val metrics = PortraitPlayerMetrics(
                        maxWidth = maxWidth,
                        contentWidth = contentWidth,
                        left = left,
                        fullArt = fullArt,
                        coverSize = coverSize,
                        heroBleedTop = statusTop + DISMISS_STRIP_HEIGHT,
                        heroBottomInBox = ART_BOX_TOP_PAD + spare + fullArt + ART_TITLE_GAP * 0.65f,
                        spare = spare,
                        groupTop = spare / 2,
                        titleGap = titleGap,
                        stripHeight = stripHeight,
                    )
                    ImmersivePortraitStage(
                        metrics = metrics,
                        state = state,
                        actions = actions,
                        tint = tint,
                        panel = panel,
                        onPanelChange = onPanelChange,
                        lyricsContent = lyricsContent,
                        lyricsFullscreen = lyricsFullscreen,
                        lyricsOpen = lyricsOpen,
                        onCollapseLyrics = onCollapseLyrics,
                        heroMode = heroMode,
                        lyricPreview = lyricPreview,
                        collapse = collapse,
                        pauseScale = pauseScale,
                        coverSwipe = coverSwipe,
                        swipeSign = swipeSign,
                        shownCoverUrl = shownCoverUrl,
                        prevCoverUrl = prevCoverUrl,
                        nextCoverUrl = nextCoverUrl,
                        squareMotionUrl = squareMotionUrl,
                        canvasOn = canvasOn,
                        canvasOpen = canvasOpen,
                        spotifyCanvasActive = spotifyCanvasActive,
                        canvasControlsOpen = canvasControlsOpen,
                        onToggleCanvasControls = onToggleCanvasControls,
                        canvasChromeAlpha = canvasChromeAlpha,
                        gapPx = gapPx,
                        dismissProgress = dismissProgress,
                        onMore = onMore,
                    )
                }

                val deckVisible = (!lyricsFullscreen || !lyricsOpen) && (!spotifyCanvasActive || canvasControlsOpen)
                val deckReveal = remember { Animatable(if (deckVisible) 1f else 0f) }
                SlidingPlayerDeck(
                    visible = deckVisible,
                    reveal = deckReveal,
                    durationMs = if (reduceMotion) 0 else if (spotifyCanvasActive) SPOTIFY_CANVAS_CONTROLS_MS else lyricsMotionMs,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .zIndex(2f)
                        .graphicsLayer {
                            val d = dismissProgress()
                            alpha = (1f - d * 2.1f).coerceIn(0f, 1f)
                            translationY = d * 48.dp.toPx()
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                        },
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = PLAYER_MAX_WIDTH + PLAYER_GUTTER * 2)
                            .fillMaxWidth()
                            .padding(horizontal = PLAYER_GUTTER)
                            .zIndex(2f),
                    ) {
                        val showVolume = com.music.spotui.data.preferences.PlayerVolumePref.on
                        PlayerControlsBlock(
                            state = state, actions = actions, volume = volume, lyricsOpen = lyricsOpen, queueOpen = queueOpen,
                            showVolume = showVolume,
                            onPreviousStep = onPreviousStep,
                            onNextStep = onNextStep,
                            onToggleLyrics = { onCollapseLyrics(); onPanelChange(if (lyricsOpen) Panel.NONE else Panel.LYRICS) },
                            onToggleQueue = { onCollapseLyrics(); onPanelChange(if (queueOpen) Panel.NONE else Panel.QUEUE) },
                            onOpenDevices = onOpenDevices,
                            onSource = onSource,
                            onSourceLong = onSourceLong,
                        )
                    }
                }
            }
        }
        if (heroMode) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(statusTop + DISMISS_STRIP_HEIGHT + 28.dp)
                    .align(Alignment.TopCenter)
                    .graphicsLayer {
                        alpha = coverSize * (1f - collapse.value).coerceIn(0f, 1f) * (1f - dismissProgress() * 2.1f).coerceIn(0f, 1f)
                    }
                    .background(TopHeroScrim),
            )
        }
    }
}

@Composable
private fun ImmersivePortraitStage(
    metrics: PortraitPlayerMetrics,
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    tint: Color,
    panel: Int,
    onPanelChange: (Int) -> Unit,
    lyricsContent: @Composable (PaddingValues) -> Unit,
    lyricsFullscreen: Boolean,
    lyricsOpen: Boolean,
    onCollapseLyrics: () -> Unit,
    heroMode: Boolean,
    lyricPreview: Boolean,
    collapse: State<Float>,
    pauseScale: State<Float>,
    coverSwipe: CoverSwipeController,
    swipeSign: Int,
    shownCoverUrl: String,
    prevCoverUrl: String?,
    nextCoverUrl: String?,
    squareMotionUrl: String?,
    canvasOn: Boolean,
    canvasOpen: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    spotifyCanvasActive: Boolean,
    canvasControlsOpen: Boolean,
    onToggleCanvasControls: () -> Unit,
    canvasChromeAlpha: State<Float>,
    gapPx: Float,
    dismissProgress: () -> Float,
    onMore: (() -> Unit)?,
) {
    val scrolls by remember { derivedStateOf { collapse.value < 0.01f } }
    Crossfade(
        targetState = panel,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        modifier = Modifier
            .fillMaxSize()
            .padding(top = ART_BOX_TOP_PAD + HEADER_HEIGHT)
            .graphicsLayer {
                val p = collapse.value
                val d = dismissProgress()
                val panelAlpha = ((p - 0.6f) / 0.4f).coerceIn(0f, 1f)
                alpha = panelAlpha * (1f - d * 1.9f).coerceIn(0f, 1f)
                translationY = d * 48.dp.toPx()
            },
        label = "playerPanel",
    ) { shown ->
        // The queue list adds Immersive.Gutter itself, so only the remainder goes here;
        // otherwise its rows sit a gutter further in than the title and the seek bar.
        val queueSide = (metrics.left - Immersive.Gutter).coerceAtLeast(0.dp)
        val inset = PaddingValues(start = queueSide, end = queueSide, top = 12.dp, bottom = 12.dp)
        when (shown) {
            Panel.LYRICS -> {
                val side = (metrics.left - Immersive.Gutter).coerceAtLeast(0.dp)
                lyricsContent(PaddingValues(start = side, end = side, top = 12.dp, bottom = 12.dp))
            }
            Panel.QUEUE -> ImmersiveQueuePanel(Modifier.fillMaxSize(), inset)
            else -> Box(Modifier.fillMaxSize())
        }
    }

    // Invisible un-transformed anchor measuring the resting cover bounds for BitChord-style flight.
    var fullArtBounds by remember { mutableStateOf(Rect.Zero) }
    Box(
        Modifier
            .offset {
                val p = collapse.value
                IntOffset(metrics.artStart(p).roundToPx(), metrics.artTop(p).roundToPx())
            }
            .layout { measurable, _ ->
                val p = collapse.value
                val w = metrics.artWidth(p).roundToPx().coerceAtLeast(1)
                val h = metrics.artHeight(p).roundToPx().coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(w, h))
                layout(w, h) { placeable.place(0, 0) }
            }
            .onGloballyPositioned {
                val b = it.boundsInWindow()
                if (b != fullArtBounds) fullArtBounds = b
            },
    )

    val stageVideoActive = com.music.spotui.video.ReveraMusicVideoController.active.value
    val stageVideoFullscreen = com.music.spotui.video.ReveraMusicVideoController.fullscreen.value
    val showStageVideo = stageVideoActive && !stageVideoFullscreen && panel == Panel.NONE
    val keepStageVideoMounted = stageVideoActive && !stageVideoFullscreen && (panel == Panel.NONE || panel == Panel.LYRICS)
    if (!showStageVideo) {
        ImmersivePortraitCoverBox(
            metrics = metrics,
            fullArtBounds = fullArtBounds,
            state = state,
            actions = actions,
            panel = panel,
            onPanelChange = onPanelChange,
            heroMode = heroMode,
            collapse = collapse,
            pauseScale = pauseScale,
            coverSwipe = coverSwipe,
            swipeSign = swipeSign,
            shownCoverUrl = shownCoverUrl,
            prevCoverUrl = prevCoverUrl,
            nextCoverUrl = nextCoverUrl,
            squareMotionUrl = squareMotionUrl,
            canvasOn = canvasOn,
            canvasOpen = canvasOpen,
            spotifyCanvasActive = spotifyCanvasActive,
            onToggleCanvasControls = onToggleCanvasControls,
            gapPx = gapPx,
            dismissProgress = dismissProgress,
        )
    }
    if (keepStageVideoMounted) {
        Box(
            modifier = if (panel == Panel.NONE) {
                Modifier
                    .zIndex(2.2f)
                    .offset {
                        IntOffset(
                            metrics.left.roundToPx(),
                            (ART_BOX_TOP_PAD + metrics.groupTop).roundToPx(),
                        )
                    }
                    .width(metrics.contentWidth)
                    .height(metrics.fullArt)
                    .graphicsLayer {
                        val d = dismissProgress()
                        alpha = (1f - d * 1.9f).coerceIn(0f, 1f)
                        translationY = d * 48.dp.toPx()
                    }
            } else {
                Modifier
                    .size(1.dp)
                    .graphicsLayer { alpha = 0f }
            },
            contentAlignment = Alignment.Center,
        ) {
            MusicVideoPlayerSurface(
                isFullscreen = false,
                onToggleFullscreen = { com.music.spotui.video.ReveraMusicVideoController.setFullscreen(true) },
            )
        }
    }

    // Tap target above the media controls on full-screen Spotify Canvas:
    // tapping reveals/hides song name, artist name, like song, three-dot menu & controls.
    if (spotifyCanvasActive && panel == Panel.NONE) {
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(1.5f)
                .dragToClose()
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { onToggleCanvasControls() })
                },
        )
    }

    val lyricsVm: com.music.spotui.ui.viewmodel.LyricsViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val lyricsHold = state.blend?.outgoingWords == true
    val lyricsState = com.music.spotui.ui.screens.rememberLyricsState(lyricsVm, state.title, state.artist, lyricsHold)
    val hasSyncedLyrics = (lyricsState as? com.music.spotui.ui.viewmodel.LyricsViewModel.State.Loaded)?.lyrics?.let {
        it.synced && it.lines.isNotEmpty()
    } == true
    val soloistModifiedSpeed = com.music.spotui.di.SongPlayer.isUsingSoloistNow() &&
        abs(com.music.spotui.data.preferences.EqualizerPref.speed - 1f) > 0.005f
    val lowerControlsLayout = panel == Panel.NONE && (!hasSyncedLyrics || soloistModifiedSpeed)
    val reduceMotion = com.music.spotui.ui.look.rememberReduceMotion()
    val lowerFracState = animateFloatAsState(
        targetValue = if (lowerControlsLayout) 1f else 0f,
        animationSpec = if (reduceMotion) snap() else spring(dampingRatio = 0.88f, stiffness = 460f),
        label = "lowerControlsLayoutFrac",
    )
    val stripLayoutVisible by remember(hasSyncedLyrics) {
        derivedStateOf { hasSyncedLyrics || lowerFracState.value < 0.99f }
    }

    CurrentLyricStrip(
        state = state,
        visible = lyricPreview && stripLayoutVisible && !soloistModifiedSpeed && panel == Panel.NONE && scrolls && (!spotifyCanvasActive || canvasControlsOpen),
        onOpenLyrics = { onPanelChange(Panel.LYRICS) },
        modifier = Modifier
            .zIndex(2f)
            // Lowered slightly under the title and artist, balanced above the seek bar.
            .offset {
                val p = collapse.value
                IntOffset(
                    metrics.left.roundToPx(),
                    (metrics.titleTop(p) - metrics.stripHeight + HEADER_HEIGHT + 8.dp).roundToPx(),
                )
            }
            .width(metrics.contentWidth)
            .graphicsLayer {
                val d = dismissProgress()
                val chromeDismiss = (1f - d * 2.1f).coerceIn(0f, 1f)
                val reveal = (1f - lowerFracState.value).coerceIn(0f, 1f)
                val fade = (reveal * 1.25f).coerceIn(0f, 1f)
                alpha = canvasChromeAlpha.value * chromeDismiss * fade
                translationY = d * 36.dp.toPx() + (1f - reveal) * 20.dp.toPx()
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
    )
    Row(
        modifier = Modifier
            .zIndex(2.5f)
            .offset {
                val p = collapse.value
                val extraLower = if (lyricPreview) metrics.stripHeight + 2.dp else 10.dp
                val lowerShift = extraLower * lowerFracState.value * (1f - p)
                IntOffset(
                    metrics.left.roundToPx(),
                    // Raised by the lyric line's height when synced lyrics are shown; smoothly lowered when no synced lyrics or Soloist speed != 1x.
                    (metrics.titleTop(p) - lerp(if (lyricPreview) metrics.stripHeight else 0.dp, (HEADER_HEIGHT - THUMB_SIZE) / 2, p) + lowerShift).roundToPx(),
                )
            }
            .width(metrics.contentWidth)
            .layout { measurable, constraints ->
                val start = metrics.titleStart(collapse.value).roundToPx()
                val placeable = measurable.measure(constraints.offset(horizontal = -start))
                layout(
                    constraints.constrainWidth(placeable.width + start),
                    constraints.constrainHeight(placeable.height),
                ) { placeable.placeRelative(start, 0) }
            }
            .height(HEADER_HEIGHT)
            .graphicsLayer {
                val d = dismissProgress()
                val chromeDismiss = (1f - d * 2.1f).coerceIn(0f, 1f)
                val creditsAlpha = if (spotifyCanvasActive) {
                    0.78f + 0.22f * canvasChromeAlpha.value
                } else {
                    canvasChromeAlpha.value
                }
                alpha = creditsAlpha * chromeDismiss
                translationY = d * 36.dp.toPx()
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .dragToClose(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerCredits(
            state = state,
            actions = actions,
            tint = tint,
            scrolls = scrolls,
            collapse = { collapse.value },
            coverSwipe = coverSwipe,
            onMore = onMore,
            onCollapseLyrics = if (lyricsFullscreen && lyricsOpen) onCollapseLyrics else null,
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun ImmersivePortraitCoverBox(
    metrics: PortraitPlayerMetrics,
    fullArtBounds: Rect,
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    panel: Int,
    onPanelChange: (Int) -> Unit,
    heroMode: Boolean,
    collapse: State<Float>,
    pauseScale: State<Float>,
    coverSwipe: CoverSwipeController,
    swipeSign: Int,
    shownCoverUrl: String,
    prevCoverUrl: String?,
    nextCoverUrl: String?,
    squareMotionUrl: String?,
    canvasOn: Boolean,
    canvasOpen: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    spotifyCanvasActive: Boolean,
    onToggleCanvasControls: () -> Unit,
    gapPx: Float,
    dismissProgress: () -> Float,
) {
    val activeGapPx = if (heroMode) 0f else gapPx
    val blend = state.blend
    Box(
        modifier = Modifier
            .offset {
                val p = collapse.value
                IntOffset(metrics.artStart(p).roundToPx(), metrics.artTop(p).roundToPx())
            }
            .layout { measurable, _ ->
                val p = collapse.value
                val w = metrics.artWidth(p).roundToPx().coerceAtLeast(1)
                val h = metrics.artHeight(p).roundToPx().coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(w, h))
                layout(w, h) { placeable.place(0, 0) }
            }
            .onSizeChanged { if (panel == Panel.NONE && it.width > 0) coverSwipe.spanPx = it.width + activeGapPx }
            .graphicsLayer {
                val p = collapse.value
                val d = dismissProgress()
                val t = 1f - d
                val restCorner = 8.dp * (1f - metrics.coverSize * (1f - p))
                val mini = PlayerSheet.miniArtBounds
                val full = fullArtBounds
                if (d > 0.001f && mini != Rect.Zero && full != Rect.Zero && full.width > 1f && full.height > 1f) {
                    val sx = lerpF(mini.width / full.width, 1f, t)
                    val sy = lerpF(mini.height / full.height, 1f, t)
                    translationX = lerpF(mini.center.x, full.center.x, t) - full.center.x
                    translationY = lerpF(mini.center.y, full.center.y, t) - full.center.y
                    scaleX = sx
                    scaleY = sy
                    val targetCornerPx = lerpF(8.dp.toPx(), restCorner.toPx(), t)
                    val preScaleCornerPx = (targetCornerPx / minOf(sx, sy).coerceAtLeast(0.08f))
                        .coerceAtMost(minOf(size.width, size.height) * 0.5f)
                    shape = RoundedCornerShape(preScaleCornerPx.toDp())
                    clip = true
                } else {
                    if (d > 0.001f) {
                        translationY = d * 240.dp.toPx()
                        val s = 1f - 0.14f * d
                        scaleX = s
                        scaleY = s
                        alpha = (1f - d * 1.3f).coerceIn(0f, 1f)
                    }
                    shape = RoundedCornerShape(restCorner)
                    // Keep standard card swipes unclipped so the outgoing and peeking cards show their rounded gutter cleanly.
                    clip = heroMode || p >= 0.01f || d >= 0.01f
                }
                compositingStrategy = if (heroMode && p < 0.995f && d < 0.98f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
            .drawWithContent {
                drawContent()
                if (heroMode) {
                    val p = collapse.value
                    val fadeShare = (metrics.coverSize * (1f - p) * (1f - dismissProgress())).coerceIn(0f, 1f)
                    if (fadeShare > 0.005f) {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(Color.Black, Color.Black.copy(alpha = 1f - fadeShare)),
                                startY = size.height * (1f - HERO_FADE_FRACTION),
                                endY = size.height,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    }
                }
            }
            .dragToClose()
            .swipeToChangeTrack(
                enabled = panel == Panel.NONE && !state.adPlaying,
                actions = actions,
                swipe = coverSwipe,
                currentCoverUrl = shownCoverUrl,
                prevCoverUrl = prevCoverUrl,
                nextCoverUrl = nextCoverUrl,
            )
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                when {
                    panel != Panel.NONE -> onPanelChange(Panel.NONE)
                    spotifyCanvasActive -> onToggleCanvasControls()
                }
            },
    ) {
        val peekUrl = coverSwipe.incomingCoverUrl
            ?: (if (swipeSign < 0) nextCoverUrl else if (swipeSign > 0) prevCoverUrl else null)?.takeIf { it != shownCoverUrl }
        if (!peekUrl.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = collapse.value
                        val dx = coverSwipe.offsetX.value * (1f - p)
                        val span = (size.width + activeGapPx).coerceAtLeast(1f)
                        val progress = (abs(dx) / span).coerceIn(0f, 1f)
                        val opened = canvasOpen.value * (1f - p)
                        val baseScale = if (heroMode) {
                            1f + 0.03f * (1f - progress)
                        } else {
                            (pauseScale.value + (1f - pauseScale.value) * p) * (0.90f + 0.10f * progress)
                        }
                        translationX = if (dx < 0f) span + dx else -span + dx
                        scaleX = baseScale
                        scaleY = baseScale
                        alpha = (if (heroMode) 0.55f + 0.45f * progress else 0.35f + 0.65f * progress) * (1f - opened) * (1f - p)
                        if (!heroMode) {
                            shadowElevation = 8.dp.toPx() * progress * (1f - p) * (1f - opened)
                            shape = ArtCorner
                            clip = true
                        }
                    }
                    .background(Color.Black.copy(alpha = 0.18f)),
            ) {
                CoverArtworkImage(
                    coverUrl = peekUrl,
                    modifier = Modifier.fillMaxSize(),
                    crossfade = false,
                )
            }
        }
        val squareMotionStyle = !heroMode && com.music.spotui.data.preferences.ArtworkDisplayPref.squareMotionEnabled
        val reduceMotionCover = com.music.spotui.ui.look.rememberReduceMotion()
        val squareBreathState: State<Float> = if (squareMotionStyle && !reduceMotionCover && state.playing && !state.buffering && !canvasOn && panel == Panel.NONE) {
            rememberInfiniteTransition(label = "squareMotionBreath").animateFloat(
                initialValue = 1.000f,
                targetValue = 1.016f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 4800, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "squareBreathScale",
            )
        } else {
            remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = collapse.value
                    val opened = canvasOpen.value * (1f - p)
                    val beat = 1f + MIX_BEAT_GROW * (state.mixPulse?.level() ?: 0f) * (1f - p)
                    val dx = coverSwipe.offsetX.value * (1f - p)
                    val span = (size.width + activeGapPx).coerceAtLeast(1f)
                    val dragFrac = (abs(dx) / span).coerceIn(0f, 1f)
                    val d = dismissProgress()
                    val restPause = lerpF(pauseScale.value, 1f, d)
                    val breathScale = lerpF(1f, squareBreathState.value, (1f - p) * (1f - d) * (1f - dragFrac))
                    val scale = if (heroMode) {
                        (1f + CANVAS_COVER_GROW * opened * (1f - d)) * beat * (1f + 0.02f * dragFrac)
                    } else {
                        (restPause + (1f - restPause) * p) *
                            breathScale *
                            (1f + CANVAS_COVER_GROW * opened * (1f - d)) *
                            beat *
                            (1f - 0.06f * dragFrac)
                    }
                    translationX = dx * (1f - d)
                    scaleX = scale
                    scaleY = scale
                    // Materialize cover cleanly when dismissing from a full-screen Canvas video.
                    val canvasMask = opened * (1f - d * 2.5f).coerceIn(0f, 1f)
                    alpha = (1f - canvasMask) * (1f - 0.14f * dragFrac)
                    if (!heroMode) {
                        val elev = if (squareMotionStyle) 16.dp else 10.dp
                        shadowElevation = elev.toPx() * (1f - p) * (1f - opened) * (1f - d)
                        shape = ArtCorner
                        clip = true
                    }
                }
                .background(Color.Black.copy(alpha = 0.18f)),
        ) {
            CoverArtworkImage(
                coverUrl = shownCoverUrl,
                modifier = Modifier.fillMaxSize().artworkLoop(
                    PlayerSheet.open.value && state.playing && !state.buffering && !state.adPlaying && !canvasOn && squareMotionUrl == null && panel == Panel.NONE,
                ),
                crossfade = !coverSwipe.suppressNextCrossfade,
            )
            if (squareMotionUrl != null && !canvasOn && coverSwipe.overrideCoverUrl == null && coverSwipe.outgoingCoverUrl == null) {
                com.music.spotui.ui.components.MotionVideo(
                    url = squareMotionUrl,
                    modifier = Modifier.fillMaxSize(),
                    active = PlayerSheet.open.value && state.playing && !state.buffering && !state.adPlaying && !canvasOn,
                )
            }
            if (coverSwipe.overrideCoverUrl == null && coverSwipe.outgoingCoverUrl == null) {
                SongBlendCover(blend, Modifier.fillMaxSize()) { it.override(COVER_DECODE_PX) }
            }
            if (!heroMode) {
                val rimAlpha = if (squareMotionStyle) 0.20f else 0.14f
                Box(Modifier.fillMaxSize().border(0.6.dp, Color.White.copy(alpha = rimAlpha), ArtCorner))
            }
        }
    }
}

/** The cover opening into the Canvas, and the clip's fade in. */
private const val CANVAS_OPEN_MS = 720
/** BitChord's smooth controls reveal/collapse duration on full-screen Spotify Canvas. */
private const val SPOTIFY_CANVAS_CONTROLS_MS = 420
private const val SPOTIFY_CANVAS_AUTO_HIDE_MS = 4_500L
/** How much closer the clip starts as it opens. */
private const val CANVAS_OPEN_ZOOM = 0.08f
/** How much the sleeve grows as it opens into the clip. */
private const val CANVAS_COVER_GROW = 0.12f
private val CanvasShade = Brush.verticalGradient(
    listOf(Color.Black.copy(alpha = 0.45f), Color.Black.copy(alpha = 0.05f), Color.Black.copy(alpha = 0.35f), Color.Black.copy(alpha = 0.8f)),
)

private val SpotifyCanvasDeckMask = Brush.verticalGradient(
    0.00f to Color.Transparent,
    0.34f to Color.Black,
    1.00f to Color.Black,
)

private val SpotifyCanvasDeckScrim = Brush.verticalGradient(
    0.00f to Color.Transparent,
    0.36f to Color.Black.copy(alpha = 0.34f),
    1.00f to Color.Black.copy(alpha = 0.62f),
)

/**
 * Progressive lower-deck blur over full-screen Spotify Canvas, matching Apple Music full-screen
 * art and BitChord's frosted Canvas deck: combines live Haze frosted blur with a softly blurred
 * artwork tone masked smoothly from transparent top to solid bottom.
 */
@OptIn(ExperimentalHazeApi::class, ExperimentalGlideComposeApi::class)
@Composable
private fun SpotifyCanvasBlurDeck(
    hazeState: HazeState,
    coverUrl: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(brush = SpotifyCanvasDeckMask, blendMode = BlendMode.DstIn)
            },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .hazeEffect(hazeState) {
                    inputScale = HazeInputScale.Fixed(0.20f)
                    backgroundColor = Color.Transparent
                    tints = emptyList()
                    blurRadius = 32.dp
                    noiseFactor = 0f
                },
        )
        if (coverUrl.isNotBlank()) {
            GlideImage(
                model = coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.35f
                        scaleY = -1.35f
                        alpha = 0.56f
                    },
                requestBuilderTransform = PortraitBlurTransform,
            )
        }
        Box(Modifier.fillMaxSize().background(SpotifyCanvasDeckScrim))
    }
}

/**
 * BitChord-style layout-phase sliding control deck: animates height via [reveal] in `.layout`
 * and alpha via `CompositingStrategy.ModulateAlpha` so toggling controls never recomposes children.
 */
@Composable
private fun SlidingPlayerDeck(
    visible: Boolean,
    reveal: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    durationMs: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var mounted by remember { mutableStateOf(visible) }
    LaunchedEffect(visible, durationMs) {
        if (visible) {
            mounted = true
            reveal.animateTo(1f, tween(durationMs, easing = FastOutSlowInEasing))
        } else {
            reveal.animateTo(0f, tween(durationMs, easing = FastOutSlowInEasing))
            mounted = false
        }
    }
    if (mounted) {
        Box(
            modifier = modifier
                .graphicsLayer {
                    alpha = reveal.value.coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minHeight = 0))
                    val animatedHeight = (placeable.height * reveal.value)
                        .roundToInt()
                        .coerceIn(constraints.minHeight, constraints.maxHeight)
                    layout(placeable.width, animatedHeight) {
                        placeable.placeRelative(0, 0)
                    }
                },
        ) {
            content()
        }
    }
}

private val TopHeroScrim = Brush.verticalGradient(
    0.00f to Color.Black.copy(alpha = 0.38f),
    0.55f to Color.Black.copy(alpha = 0.14f),
    1.00f to Color.Transparent,
)

private val PortraitBackdropShade = Brush.verticalGradient(
    0.00f to Color.Black.copy(alpha = 0.04f),
    0.26f to Color.Transparent,
    0.52f to Color.Black.copy(alpha = 0.10f),
    0.76f to Color.Black.copy(alpha = 0.22f),
    1.00f to Color.Black.copy(alpha = 0.28f),
)

private val AlbumBlurBackdropShade = Brush.verticalGradient(
    0.00f to Color.Black.copy(alpha = 0.20f),
    0.24f to Color.Black.copy(alpha = 0.10f),
    0.52f to Color.Black.copy(alpha = 0.18f),
    0.76f to Color.Black.copy(alpha = 0.34f),
    1.00f to Color.Black.copy(alpha = 0.46f),
)

/**
 * Resolves full-screen Canvas/Apple Motion and square (1:1) Apple Music motion cover together:
 * - Full-screen motion mode: tall Apple Music motion wins over Spotify Canvas.
 * - Non-full-screen cover mode: when [SquareMotionBeforeCanvasPref.on] is enabled, square Apple
 *   Music motion takes priority before Spotify Canvas so the blurred album backdrop stays visible;
 *   when unavailable (or option off), Spotify Canvas is used as fallback.
 */
@Composable
private fun rememberImmersiveVisuals(
    state: ImmersivePlayerState,
    albumName: String,
    allowSquareWhenFullscreen: Boolean,
): Pair<String?, String?> {
    val context = LocalContext.current
    val vm: com.music.spotui.ui.viewmodel.PlayerViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val energy by app.myspoti.power.EnergySettings.state.collectAsStateWithLifecycle()
    val trackId = state.trackId
    val offlineCanvas = remember(trackId) {
        com.music.spotui.data.offline.OfflineVisuals.localCanvasUri(trackId)
    }
    val offlineTall = remember(albumName, state.artist) {
        com.music.spotui.data.offline.OfflineVisuals.localTallMotionUri(albumName, state.artist)
    }
    val offlineSquare = remember(albumName, state.artist) {
        com.music.spotui.data.offline.OfflineVisuals.localSquareMotionUri(albumName, state.artist)
    }
    val hasOfflineVisual = offlineCanvas != null || offlineTall != null || offlineSquare != null
    val networkAllowed = energy.policy.allowCanvas && !com.music.spotui.data.DataSaver.active &&
        !(com.music.spotui.data.DataSaver.metered && com.music.spotui.data.preferences.isCanvasWifiOnly(context))
    val allowed = networkAllowed || (energy.policy.allowCanvas && hasOfflineVisual)
    LaunchedEffect(trackId, networkAllowed, offlineCanvas, state.buffering) {
        if (offlineCanvas == null) {
            vm.loadCanvas(if (networkAllowed) trackId else "", allowFetch = !state.buffering)
        }
    }
    val canvas = vm.canvasState.value
    // Known already (looked up when the song started): this very frame, not one later.
    val known = remember(trackId) { com.music.spotui.di.Graph.api.knownCanvas(trackId)?.getOrNull() }
    val show = allowed && trackId.isNotBlank() && !state.adPlaying
    val appleEnabled = com.music.spotui.data.preferences.AppleArtworkPref.on && albumName.isNotBlank()
    val artworkMode = com.music.spotui.data.preferences.ArtworkDisplayPref.mode
    val tallAllowed = show && appleEnabled && com.music.spotui.data.preferences.ArtworkDisplayPref.tallMotionLookup
    val tallApple = if (tallAllowed && offlineTall != null) {
        com.music.spotui.ui.components.AppleLookup(true, offlineTall)
    } else {
        com.music.spotui.ui.components.rememberMotionCover(albumName, state.artist, tallAllowed && networkAllowed)
    }
    val squareAllowed = show && appleEnabled && artworkMode.squareMotionEnabled && (!tallAllowed || allowSquareWhenFullscreen)
    val squareApple = if (squareAllowed && offlineSquare != null) {
        com.music.spotui.ui.components.AppleLookup(true, offlineSquare)
    } else {
        com.music.spotui.ui.components.rememberSquareMotionCover(albumName, state.artist, squareAllowed && networkAllowed)
    }
    val preferSquareBeforeCanvas = !tallAllowed && artworkMode.squareMotionEnabled && appleEnabled
    val spotifyCanvas = offlineCanvas ?: (if (canvas.trackId == trackId) canvas.url else known)
    val resolvedCanvas = com.music.spotui.ui.components.resolvePlayerCanvasUrl(
        show = show,
        tallAllowed = tallAllowed,
        tallDone = tallApple.done,
        tallUrl = tallApple.url,
        preferSquareBeforeCanvas = preferSquareBeforeCanvas,
        squareDone = squareApple.done,
        squareUrl = squareApple.url,
        spotifyCanvas = spotifyCanvas,
    )
    return resolvedCanvas to (if (squareAllowed) squareApple.url else null)
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun PlayerBackdrop(
    palette: MeshPalette,
    outgoing: MeshPalette,
    blend: SongBlend?,
    trackKey: String,
    coverUrl: String = "",
    portrait: Boolean = false,
    albumBlurBackdrop: Boolean = false,
    active: Boolean = true,
) {
    MeshGradientBackground(
        palette = if (blend == null) palette else lerp(outgoing, palette, blend.progress()),
        trackKey = trackKey,
        continuous = active && !albumBlurBackdrop,
        animated = active && !albumBlurBackdrop,
        colorFadeMillis = if (blend == null) 1100 else 250,
    )
    if (coverUrl.isNotBlank() && (albumBlurBackdrop || portrait)) {
        // Crossfade smoothly between blurred playing album artwork so transitions feel seamless at 120Hz.
        Crossfade(
            targetState = coverUrl,
            animationSpec = tween(durationMillis = if (albumBlurBackdrop) 650 else 850, easing = FastOutSlowInEasing),
            label = "playerBlurredBackdrop",
        ) { url ->
            GlideImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (albumBlurBackdrop) {
                            scaleX = 1.18f
                            scaleY = 1.18f
                            alpha = 0.90f
                        } else {
                            scaleX = 1.38f
                            scaleY = -1.38f
                            alpha = 0.42f
                        }
                    },
                requestBuilderTransform = if (albumBlurBackdrop) AlbumBlurTransform else PortraitBlurTransform,
            )
        }
    }
    if (albumBlurBackdrop) {
        Box(Modifier.fillMaxSize().background(AlbumBlurBackdropShade))
    } else if (portrait) {
        Box(Modifier.fillMaxSize().background(PortraitBackdropShade))
    }
}

private object AlbumBackdropBlurTransformation : com.bumptech.glide.load.resource.bitmap.BitmapTransformation() {
    private val ID_BYTES = "revera.backdrop.album.blur.v2".toByteArray(Charsets.UTF_8)

    override fun updateDiskCacheKey(messageDigest: java.security.MessageDigest) {
        messageDigest.update(ID_BYTES)
    }

    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = ID_BYTES.contentHashCode()

    override fun transform(
        pool: com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool,
        toTransform: android.graphics.Bitmap,
        outWidth: Int,
        outHeight: Int,
    ): android.graphics.Bitmap {
        val w = toTransform.width.coerceAtLeast(1)
        val h = toTransform.height.coerceAtLeast(1)
        val out = pool.get(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val src = if (toTransform.config == android.graphics.Bitmap.Config.ARGB_8888) toTransform
        else toTransform.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        val size = w * h
        val a = IntArray(size)
        val b = IntArray(size)
        val scratch = IntArray(size)
        src.getPixels(a, 0, w, 0, 0, w, h)
        if (src !== toTransform) src.recycle()
        boxBlurPixels(a, b, scratch, w, h, radius = 10)
        boxBlurPixels(b, a, scratch, w, h, radius = 10)
        boxBlurPixels(a, b, scratch, w, h, radius = 10)
        out.setPixels(b, 0, w, 0, 0, w, h)
        return out
    }
}

private object BackdropBlurTransformation : com.bumptech.glide.load.resource.bitmap.BitmapTransformation() {
    private val ID_BYTES = "revera.backdrop.blur.v1".toByteArray(Charsets.UTF_8)

    override fun updateDiskCacheKey(messageDigest: java.security.MessageDigest) {
        messageDigest.update(ID_BYTES)
    }

    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = ID_BYTES.contentHashCode()

    override fun transform(
        pool: com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool,
        toTransform: android.graphics.Bitmap,
        outWidth: Int,
        outHeight: Int,
    ): android.graphics.Bitmap {
        val w = toTransform.width.coerceAtLeast(1)
        val h = toTransform.height.coerceAtLeast(1)
        val out = pool.get(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val src = if (toTransform.config == android.graphics.Bitmap.Config.ARGB_8888) toTransform
        else toTransform.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        val size = w * h
        val a = IntArray(size)
        val b = IntArray(size)
        val scratch = IntArray(size)
        src.getPixels(a, 0, w, 0, 0, w, h)
        if (src !== toTransform) src.recycle()
        boxBlurPixels(a, b, scratch, w, h, radius = 10)
        boxBlurPixels(b, a, scratch, w, h, radius = 10)
        out.setPixels(a, 0, w, 0, 0, w, h)
        return out
    }
}

private fun boxBlurPixels(src: IntArray, dst: IntArray, tmp: IntArray, w: Int, h: Int, radius: Int) {
    val div = radius * 2 + 1
    for (y in 0 until h) {
        val row = y * w
        var sa = 0; var sr = 0; var sg = 0; var sb = 0
        for (k in -radius..radius) {
            val c = src[row + k.coerceIn(0, w - 1)]
            sa += (c ushr 24) and 0xff; sr += (c ushr 16) and 0xff; sg += (c ushr 8) and 0xff; sb += c and 0xff
        }
        for (x in 0 until w) {
            tmp[row + x] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
            val outC = src[row + (x - radius).coerceIn(0, w - 1)]
            val inC = src[row + (x + radius + 1).coerceIn(0, w - 1)]
            sa += ((inC ushr 24) and 0xff) - ((outC ushr 24) and 0xff)
            sr += ((inC ushr 16) and 0xff) - ((outC ushr 16) and 0xff)
            sg += ((inC ushr 8) and 0xff) - ((outC ushr 8) and 0xff)
            sb += (inC and 0xff) - (outC and 0xff)
        }
    }
    for (x in 0 until w) {
        var sa = 0; var sr = 0; var sg = 0; var sb = 0
        for (k in -radius..radius) {
            val c = tmp[k.coerceIn(0, h - 1) * w + x]
            sa += (c ushr 24) and 0xff; sr += (c ushr 16) and 0xff; sg += (c ushr 8) and 0xff; sb += c and 0xff
        }
        for (y in 0 until h) {
            dst[y * w + x] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
            val outC = tmp[(y - radius).coerceIn(0, h - 1) * w + x]
            val inC = tmp[(y + radius + 1).coerceIn(0, h - 1) * w + x]
            sa += ((inC ushr 24) and 0xff) - ((outC ushr 24) and 0xff)
            sr += ((inC ushr 16) and 0xff) - ((outC ushr 16) and 0xff)
            sg += ((inC ushr 8) and 0xff) - ((outC ushr 8) and 0xff)
            sb += (inC and 0xff) - (outC and 0xff)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.PlayerCredits(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    tint: Color,
    scrolls: Boolean,
    collapse: () -> Float,
    coverSwipe: CoverSwipeController,
    onMore: (() -> Unit)?,
    onCollapseLyrics: (() -> Unit)? = null,
) {
    val lineH = if (state.adPlaying) 24.sp else 23.sp
    Column(
        Modifier
            .weight(1f)
            .wrapContentHeight(unbounded = true)
            .graphicsLayer {
                val scale = 1f - 0.2f * collapse()
                translationX = coverSwipe.creditsOffsetX.value
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0.5f)
                alpha = (state.blend?.wordsAlpha() ?: 1f) * coverSwipe.creditsAlpha.value
            },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.explicit && !state.adPlaying) {
                Box(
                    Modifier
                        .size(16.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(tint.copy(alpha = 0.52f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.explicit_badge),
                        style = Immersive.Caption.copy(fontSize = 10.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold),
                        color = Color.Black,
                    )
                }
                Spacer(Modifier.width(7.dp))
            }
            Text(
                text = if (state.adPlaying) stringResource(R.string.immersive_player_ad) else state.title,
                style = Immersive.Title.copy(fontSize = 20.sp, lineHeight = lineH, fontWeight = FontWeight.Bold),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { actions.openAlbum() }
                    .titleMarquee(enabled = scrolls, iterations = Int.MAX_VALUE),
            )
        }
        if (!state.adPlaying) {
            val credit = com.music.spotui.ui.components.rememberArtistCredit(state.trackId, state.artist, tint.copy(alpha = 0.78f)) { a -> actions.openArtistRef(a) }
            val lineScrolls = com.music.spotui.ui.components.rememberArtistLineScrolls(state.artist)
            Text(
                text = credit?.takeIf { !lineScrolls.value } ?: androidx.compose.ui.text.AnnotatedString(state.artist),
                style = Immersive.Title.copy(fontSize = 20.sp, lineHeight = lineH, fontWeight = FontWeight.W500),
                color = tint.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (it.hasVisualOverflow) lineScrolls.value = true },
                modifier = Modifier
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { actions.openArtist() }
                    .titleMarquee(enabled = scrolls && lineScrolls.value, iterations = Int.MAX_VALUE),
            )
        }
    }
    Spacer(Modifier.width(10.dp))
    val actionsWidth by animateDpAsState(
        if (onMore != null || onCollapseLyrics != null) 76.dp else 34.dp,
        tween(if (com.music.spotui.ui.look.rememberReduceMotion()) 0 else PANEL_TRAVEL_MS),
        label = "lyricsHeaderActionsWidth",
    )
    // Keep the cover and credits in the same layout while the actions dissolve in place.
    Crossfade(targetState = onCollapseLyrics != null, modifier = Modifier.width(actionsWidth), label = "lyricsHeaderActions") { expanded ->
    Row(verticalAlignment = Alignment.CenterVertically) {
    if (expanded) {
        LyricsFullscreenActions(onCollapse = { onCollapseLyrics?.invoke() })
    } else {
    CircleGlyph(
        icon = if (state.liked) Icons.Rounded.Star else Icons.Rounded.StarBorder,
        contentDescription = stringResource(if (state.liked) R.string.immersive_player_unlike else R.string.immersive_player_like),
        onClick = actions.toggleLike,
        active = state.liked,
        haptic = false,
    )
    if (onMore != null) {
        Spacer(Modifier.width(8.dp))
        CircleGlyph(
            icon = Icons.Rounded.MoreHoriz,
            contentDescription = stringResource(R.string.immersive_player_more),
            onClick = onMore,
        )
    }
    }
    }
    }
}

@Composable
private fun PlayerControlsBlock(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    volume: PlayerVolume,
    lyricsOpen: Boolean,
    queueOpen: Boolean,
    showVolume: Boolean,
    onPreviousStep: () -> Unit,
    onNextStep: () -> Unit,
    onToggleLyrics: () -> Unit,
    onToggleQueue: () -> Unit,
    onOpenDevices: () -> Unit,
    onSource: (() -> Unit)? = null,
    onSourceLong: (() -> Unit)? = null,
    compact: Boolean = false,
) {
    PlayerScrubber(
        state = state,
        onSeek = actions.seekTo,
        onCycleRepeat = actions.cycleRepeat,
        onSource = onSource,
        onSourceLong = onSourceLong,
    )
    Spacer(Modifier.height(14.dp))
    TransportRow(
        isPlaying = state.playing,
        isLoading = state.buffering,
        onPrevious = onPreviousStep,
        onPlayPause = actions.playPause,
        onNext = onNextStep,
        compact = compact,
    )
    Spacer(Modifier.height(if (showVolume) 16.dp else 10.dp))
    if (showVolume) {
        VolumeRow(volume)
        Spacer(Modifier.height(10.dp))
    }
    PlayerActionRow(
        lyricsOpen = lyricsOpen,
        queueOpen = queueOpen,
        shuffleEnabled = state.shuffle || state.smart,
        smartEnabled = state.smart,
        repeatMode = state.repeatMode,
        deviceActive = state.deviceName != null,
        onToggleLyrics = onToggleLyrics,
        onToggleQueue = onToggleQueue,
        onToggleShuffle = actions.toggleShuffle,
        onCycleRepeat = actions.cycleRepeat,
        onOpenDevices = onOpenDevices,
    )
    // BitChord-style quiet centered output label (active Connect device / speaker / headphones, tappable).
    val outputLabel = com.music.spotui.ui.components.activeDeviceLabel()
    val isRemoteDevice = state.deviceName != null
    val outputTint = if (isRemoteDevice) com.music.spotui.ui.theme.AppAccent.copy(alpha = 0.92f) else LocalPlayerTint.current.copy(alpha = 0.56f)
    if (outputLabel.isNotBlank()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpenDevices)
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            ) {
                if (!com.music.spotui.data.preferences.PlayerCapsulePref.shown) {
                    Icon(
                        imageVector = com.music.spotui.ui.components.activeDeviceIcon(),
                        contentDescription = null,
                        tint = outputTint,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    text = outputLabel,
                    color = outputTint,
                    fontSize = 12.sp,
                    fontWeight = if (isRemoteDevice) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    // Buttons from extensions (player.buttons), under the player's own controls.
    val extTrack = remember(state.title, state.artist) { com.music.spotui.extensions.Extensions.currentTrack() }
    com.music.spotui.extensions.MirrorIndicator()
    com.music.spotui.extensions.ExtensionPlayerButtons(extTrack)
    Spacer(Modifier.height(14.dp))
}

/**
 * The landscape layout: the cover on the left (the lyrics or the queue take its place when they
 * are up), on the right the credits, the scrubber, every transport control and the bottom row.
 * The right side scrolls if a small window cannot hold it, so no control is out of reach.
 */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun LandscapePlayer(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    tint: Color,
    panel: Int,
    lyricsContent: @Composable (PaddingValues) -> Unit,
    lyricsFullscreen: Boolean,
    onCollapseLyrics: () -> Unit,
    lyricsMotionMs: Int,
    pauseScale: State<Float>,
    volume: PlayerVolume,
    coverSwipe: CoverSwipeController,
    swipeSign: Int,
    shownCoverUrl: String,
    prevCoverUrl: String?,
    nextCoverUrl: String?,
    gapPx: Float,
    onPreviousStep: () -> Unit,
    onNextStep: () -> Unit,
    onToggleLyrics: () -> Unit,
    onToggleQueue: () -> Unit,
    onOpenDevices: () -> Unit,
    onMore: (() -> Unit)?,
    onSource: () -> Unit,
    onSourceLong: () -> Unit = {},
    sidePane: Boolean = false,
) {
    val expansion = animateFloatAsState(
        if (lyricsFullscreen) 1f else 0f,
        tween(lyricsMotionMs, easing = FastOutSlowInEasing), label = "landscapeLyricsExpansion",
    )
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        PlayerDismissStrip(tint) { actions.close() }
        AnimatedVisibility(
            visible = lyricsFullscreen,
            enter = fadeIn(tween(lyricsMotionMs)) + expandVertically(tween(lyricsMotionMs, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(lyricsMotionMs / 2)) + shrinkVertically(tween(lyricsMotionMs, easing = FastOutSlowInEasing)),
        ) {
            FullscreenLyricsHeader(state, onCollapseLyrics)
        }
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().padding(start = PLAYER_GUTTER, end = PLAYER_GUTTER, bottom = 8.dp),
        ) {
        val progress = expansion.value
        val panes = if (sidePane && panel != Panel.NONE) 3.1f else 2f
        val normalPane = (maxWidth - PLAYER_GUTTER * if (panes > 2f) 2 else 1) / panes
        val fullWidth = maxWidth
        Row(
            Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(PLAYER_GUTTER * (1f - progress)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!sidePane || progress < 1f) BoxWithConstraints(
                Modifier.width(lerp(normalPane, if (sidePane) 0.dp else fullWidth, progress))
                    .fillMaxHeight().clipToBounds()
                    .graphicsLayer { if (sidePane) alpha = (1f - progress * 2f).coerceAtLeast(0f) },
                contentAlignment = Alignment.Center,
            ) {
                val side = minOf(maxWidth, maxHeight)
                val landscapeVideoActive = com.music.spotui.video.ReveraMusicVideoController.active.value
                val landscapeVideoFullscreen = com.music.spotui.video.ReveraMusicVideoController.fullscreen.value
                val showLandscapeVideo = landscapeVideoActive && !landscapeVideoFullscreen && (panel == Panel.NONE || (sidePane && panel == Panel.LYRICS))
                val keepLandscapeVideoMounted = landscapeVideoActive && !landscapeVideoFullscreen && (panel == Panel.NONE || panel == Panel.LYRICS)
                Crossfade(targetState = if (sidePane) Panel.NONE else panel, animationSpec = tween(250), modifier = Modifier.fillMaxSize(), label = "playerLandscapePanel") { shown ->
                    when (shown) {
                        Panel.LYRICS -> lyricsContent(PaddingValues(vertical = 4.dp))
                        Panel.QUEUE -> ImmersiveQueuePanel(Modifier.fillMaxSize(), PaddingValues(vertical = 4.dp))
                        else -> if (!showLandscapeVideo) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Box(
                                Modifier
                                    .size(side)
                                    .onSizeChanged { if (it.width > 0) coverSwipe.spanPx = it.width + gapPx }
                                    .dragToClose()
                                    .swipeToChangeTrack(
                                        enabled = !state.adPlaying,
                                        actions = actions,
                                        swipe = coverSwipe,
                                        currentCoverUrl = shownCoverUrl,
                                        prevCoverUrl = prevCoverUrl,
                                        nextCoverUrl = nextCoverUrl,
                                    ),
                            ) {
                                val peekUrl = coverSwipe.incomingCoverUrl
                                    ?: (if (swipeSign < 0) nextCoverUrl else if (swipeSign > 0) prevCoverUrl else null)?.takeIf { it != shownCoverUrl }
                                if (!peekUrl.isNullOrBlank()) {
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                val dx = coverSwipe.offsetX.value
                                                val span = size.width + TRACK_SWIPE_CARD_GAP.toPx()
                                                val progress = (abs(dx) / span.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                                val s = pauseScale.value * (0.90f + 0.10f * progress)
                                                translationX = if (dx < 0f) span + dx else -span + dx
                                                scaleX = s
                                                scaleY = s
                                                alpha = 0.35f + 0.65f * progress
                                                shadowElevation = 8.dp.toPx() * progress
                                                shape = ArtCorner
                                                clip = true
                                            }
                                            .background(Color.Black.copy(alpha = 0.18f)),
                                    ) {
                                        CoverArtworkImage(
                                            coverUrl = peekUrl,
                                            modifier = Modifier.fillMaxSize(),
                                            crossfade = false,
                                        )
                                    }
                                }
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            val beat = 1f + MIX_BEAT_GROW * (state.mixPulse?.level() ?: 0f)
                                            val dx = coverSwipe.offsetX.value
                                            val span = (size.width + TRACK_SWIPE_CARD_GAP.toPx()).coerceAtLeast(1f)
                                            val dragFrac = (abs(dx) / span).coerceIn(0f, 1f)
                                            val s = pauseScale.value * beat * (1f - 0.06f * dragFrac)
                                            translationX = dx
                                            scaleX = s
                                            scaleY = s
                                            alpha = 1f - 0.14f * dragFrac
                                            shadowElevation = 10.dp.toPx()
                                            shape = ArtCorner
                                            clip = true
                                        }
                                        .background(Color.Black.copy(alpha = 0.18f)),
                                ) {
                                    CoverArtworkImage(
                                        coverUrl = shownCoverUrl,
                                        modifier = Modifier.fillMaxSize(),
                                        crossfade = !coverSwipe.suppressNextCrossfade,
                                    )
                                    val landscapeAlbumName = state.album.ifBlank { state.song?.album.orEmpty() }
                                    val landscapeSquareMotion = com.music.spotui.ui.components.rememberSquareAlbumMotion(
                                        album = landscapeAlbumName,
                                        artist = state.artist,
                                        allowedExtra = !state.adPlaying && landscapeAlbumName.isNotBlank(),
                                        allowWhenFullscreen = true,
                                    )
                                    if (landscapeSquareMotion != null && coverSwipe.overrideCoverUrl == null && coverSwipe.outgoingCoverUrl == null) {
                                        com.music.spotui.ui.components.MotionVideo(
                                            url = landscapeSquareMotion,
                                            modifier = Modifier.fillMaxSize(),
                                            active = PlayerSheet.open.value && state.playing && !state.buffering && !state.adPlaying,
                                        )
                                    }
                                    if (coverSwipe.overrideCoverUrl == null && coverSwipe.outgoingCoverUrl == null) {
                                        SongBlendCover(state.blend, Modifier.fillMaxSize()) { it.override(COVER_DECODE_PX) }
                                    }
                                    Box(Modifier.fillMaxSize().border(0.5.dp, Color.White.copy(alpha = 0.14f), ArtCorner))
                                }
                            }
                        }
                    }
                }
                if (keepLandscapeVideoMounted) {
                    Box(
                        modifier = if (showLandscapeVideo) {
                            Modifier.size(side).zIndex(2.2f)
                        } else {
                            Modifier.size(1.dp).graphicsLayer { alpha = 0f }
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        MusicVideoPlayerSurface(
                            isFullscreen = false,
                            onToggleFullscreen = { com.music.spotui.video.ReveraMusicVideoController.setFullscreen(true) },
                        )
                    }
                }
            }
            if (progress < 1f) BoxWithConstraints(
                Modifier.width(normalPane * (1f - progress)).fillMaxHeight().clipToBounds()
                    .graphicsLayer { alpha = (1f - progress * 2f).coerceAtLeast(0f) },
                contentAlignment = Alignment.Center,
            ) {
                val showVolume = com.music.spotui.data.preferences.PlayerVolumePref.on && maxHeight >= LANDSCAPE_VOLUME_MIN_HEIGHT
                Column(Modifier.widthIn(max = PLAYER_MAX_WIDTH).verticalScroll(rememberScrollState())) {
                    CurrentLyricStrip(
                        state = state,
                        visible = panel == Panel.NONE && !state.adPlaying && com.music.spotui.data.preferences.PlayerLyricsCardPref.shown,
                        onOpenLyrics = onToggleLyrics,
                    )
                    Row(Modifier.fillMaxWidth().height(HEADER_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
                        PlayerCredits(state, actions, tint, scrolls = true, collapse = { 0f }, coverSwipe = coverSwipe, onMore = onMore)
                    }
                    Spacer(Modifier.height(4.dp))
                    PlayerControlsBlock(
                        state = state, actions = actions, volume = volume,
                        lyricsOpen = panel == Panel.LYRICS, queueOpen = panel == Panel.QUEUE, showVolume = showVolume,
                        onPreviousStep = onPreviousStep, onNextStep = onNextStep,
                        onToggleLyrics = onToggleLyrics, onToggleQueue = onToggleQueue, onOpenDevices = onOpenDevices,
                        onSource = onSource, onSourceLong = onSourceLong, compact = true,
                    )
                }
            }
            if (sidePane && panel != Panel.NONE) Box(Modifier.width(lerp(normalPane * 1.1f, fullWidth, progress)).fillMaxHeight()) {
                Crossfade(targetState = panel, animationSpec = tween(250), modifier = Modifier.fillMaxSize(), label = "playerSidePane") { shown ->
                    when (shown) {
                        Panel.LYRICS -> lyricsContent(PaddingValues(vertical = 4.dp))
                        Panel.QUEUE -> ImmersiveQueuePanel(Modifier.fillMaxSize(), PaddingValues(vertical = 4.dp))
                        else -> Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        }
    }
}

/** A window at least this wide shows the lyrics and the queue beside the cover and the controls. */
private val SIDE_PANE_MIN_WIDTH = 1100.dp

/** The right-hand column needs about this much height to show the volume bar as well. */
private val LANDSCAPE_VOLUME_MIN_HEIGHT = 400.dp
