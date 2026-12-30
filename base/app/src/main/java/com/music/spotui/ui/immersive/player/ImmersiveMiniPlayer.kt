/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/ui/components/MiniPlayer.kt at edc1e6f.
 * Modified for Myspoti, 2026-10.
 *
 * Changes: the 56dp capsule (radius 28) with cover, credits, play/pause and next, a swipe along
 * it to change track and a pull up to open the player. The dock and the
 * loading/locked states of a shared session are left out; the capsule is the Immersive glass
 * (immersiveGlassSurface: Liquid Glass or frost).
 */
package com.music.spotui.ui.immersive.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.myspoti.engine.R
import com.bumptech.glide.Glide
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import com.music.spotui.di.Graph
import com.music.spotui.di.Haptics
import com.music.spotui.di.Palette
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.titleMarquee
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.shell.immersiveGlassSurface
import com.music.spotui.ui.look.prewarmArtworkColors
import com.music.spotui.ui.navigation.PlayerSheet
import com.music.spotui.ui.viewmodel.PlayerViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

private val GLYPH_SLOT = 40.dp
private val GLYPH_SIZE = 32.dp
private val MiniArtDecodeTransform: (com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable>) -> com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> = {
    it.dontAnimate()
        .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
        .override(128)
}
private val ART_CORNER = 8.dp
private val MINI_HEIGHT = 56.dp

/** How far the capsule is swiped along to change track. */
private val TRACK_SWIPE_THRESHOLD = 72.dp
private val TRACK_SWIPE_FLING_VELOCITY = 520.dp
private val TRACK_SWIPE_FLING_MIN_DRAG = 22.dp

/**
 * The floating capsule over the pages: cover, title and artist, play/pause and next. A tap (or a
 * pull up) opens the player ([PlayerSheet.show]); a swipe along it changes track with peeking next
 * / previous artwork and fling physics. Nothing is drawn while nothing is playing.
 */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun ImmersiveMiniPlayer(modifier: Modifier = Modifier) {
    val vm: PlayerViewModel = viewModel()
    val context = LocalContext.current
    // A crossfade: the words stay the outgoing song's until half way (see SongBlend).
    val blend = com.music.spotui.ui.components.rememberSongBlend()
    val outgoing = blend?.takeIf { it.outgoingWords }?.song
    val title = outgoing?.title ?: vm.currentSongTitle.value
    if (title.isBlank()) return
    val singer = outgoing?.artist ?: vm.currentSongSinger.value
    val cover = vm.currentSongCoverUri.value
    val playing = vm.currentSongPlayingState.value
    val adPlaying = SongPlayer.adPlaying
    val buffering = SongPlayer.isBuffering
    val np by SongPlayer.nowPlaying
    val eq by SongPlayer.engineQueue
    val prevSong = np.prev
    val upcoming = eq.queued + eq.nextUp
    val nextSong = upcoming.firstOrNull()?.song ?: np.next
    val next2Song = upcoming.getOrNull(1)?.song
    val miniPreloadScope = rememberCoroutineScope()

    LaunchedEffect(prevSong?.coverUri, nextSong?.coverUri, next2Song?.coverUri) {
        val rawUrls = listOfNotNull(nextSong?.coverUri, prevSong?.coverUri, next2Song?.coverUri)
            .filter { it.isNotBlank() }
        PlayerCoverBitmapCache.preloadAdjacent(context.applicationContext, rawUrls, miniPreloadScope)
        for (rawUrl in rawUrls) {
            prewarmArtworkColors(context, rawUrl)
            Palette.prewarm(context, rawUrl)
        }
    }

    val shape = RoundedCornerShape(MINI_HEIGHT / 2)
    val capsuleSource = remember { MutableInteractionSource() }
    val swipeScope = rememberCoroutineScope()
    val dragX = remember { Animatable(0f) }
    val nextKickX = remember { Animatable(0f) }
    val nextKickPop = remember { Animatable(1f) }
    val density = LocalDensity.current
    var trackAreaWidthPx by remember { mutableFloatStateOf(with(density) { 220.dp.toPx() }) }
    val isLight = Immersive.isLight
    val miniPalette = com.music.spotui.ui.look.rememberArtworkColors(cover.takeIf { it.isNotBlank() })
    val reduceMotion = com.music.spotui.ui.look.rememberReduceMotion()
    val glowSpec: androidx.compose.animation.core.AnimationSpec<Color> =
        if (reduceMotion) androidx.compose.animation.core.snap() else tween(700)
    val primaryGlowState = animateColorAsState(
        targetValue = (miniPalette.colors.firstOrNull() ?: Color.Transparent).copy(
            alpha = if (cover.isNotBlank()) (if (isLight) 0.14f else 0.34f) else 0f,
        ),
        animationSpec = glowSpec,
        label = "miniPrimaryGlow",
    )
    val secondaryGlowState = animateColorAsState(
        targetValue = (miniPalette.colors.getOrNull(1) ?: miniPalette.colors.firstOrNull() ?: Color.Transparent).copy(
            alpha = if (cover.isNotBlank()) (if (isLight) 0.06f else 0.20f) else 0f,
        ),
        animationSpec = glowSpec,
        label = "miniSecondaryGlow",
    )
    val miniTint by animateColorAsState(
        targetValue = if (isLight) Immersive.TextSecondary else playerTintOf(miniPalette),
        animationSpec = glowSpec,
        label = "miniTint",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(MINI_HEIGHT)
            .onGloballyPositioned { PlayerSheet.miniTop = it.boundsInWindow().top }
            .miniPlayerGestures(
                dragX = dragX,
                scope = swipeScope,
                hasPrevNeighbor = !adPlaying && prevSong != null,
                hasNextNeighbor = !adPlaying && nextSong != null,
                slideSpanProvider = { trackAreaWidthPx },
            )
            .immersiveGlassSurface(shape, interactionSource = capsuleSource)
            .clip(shape)
            .drawBehind {
                drawRect(Brush.horizontalGradient(listOf(primaryGlowState.value, secondaryGlowState.value)))
            }
            .clickable(interactionSource = capsuleSource, indication = null) {
                Haptics.light()
                PlayerSheet.show()
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .clipToBounds()
                .onSizeChanged { trackAreaWidthPx = it.width.toFloat().coerceAtLeast(1f) },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val dx = dragX.value
                        translationX = dx
                        val fadeSpan = (trackAreaWidthPx * 0.85f).coerceAtLeast(1f)
                        alpha = (1f - (abs(dx) / fadeSpan).coerceIn(0f, 0.72f))
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .onGloballyPositioned { PlayerSheet.miniArtBounds = it.boundsInWindow() }
                        .graphicsLayer {
                            // Hide while the expanded player's artwork is airborne so it docks cleanly into this slot.
                            alpha = if (PlayerSheet.dismissProgressProvider() < 0.985f) 0f else 1f
                        }
                        .clip(RoundedCornerShape(ART_CORNER))
                        .background(Color.Black.copy(alpha = if (isLight) 0.08f else 0.18f)),
                ) {
                    val cleanMiniCover = cover.takeIf { it.isNotBlank() }
                    var displayedMiniCover by remember { androidx.compose.runtime.mutableStateOf(cleanMiniCover) }
                    LaunchedEffect(cleanMiniCover) {
                        if (cleanMiniCover == null || cleanMiniCover == displayedMiniCover) {
                            displayedMiniCover = cleanMiniCover
                            return@LaunchedEffect
                        }
                        if (PlayerCoverBitmapCache.get(cleanMiniCover) == null) {
                            kotlinx.coroutines.withTimeoutOrNull(300L) {
                                PlayerCoverBitmapCache.prewarm(context.applicationContext, cleanMiniCover)
                            }
                        }
                        displayedMiniCover = cleanMiniCover
                    }
                    androidx.compose.animation.Crossfade(
                        targetState = displayedMiniCover,
                        animationSpec = if (reduceMotion) androidx.compose.animation.core.snap() else tween(200, easing = FastOutSlowInEasing),
                        label = "miniCoverCrossfade",
                    ) { shownUrl ->
                        val cacheVersion = PlayerCoverBitmapCache.version
                        val cached = remember(shownUrl, cacheVersion) { PlayerCoverBitmapCache.get(shownUrl) }
                        if (cached != null) {
                            androidx.compose.foundation.Image(
                                bitmap = cached,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(40.dp),
                            )
                        } else {
                            GlideImage(
                                model = shownUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                loading = placeholder(R.drawable.placeholder),
                                failure = placeholder(R.drawable.placeholder),
                                modifier = Modifier.size(40.dp),
                                requestBuilderTransform = MiniArtDecodeTransform,
                            )
                        }
                    }
                    com.music.spotui.ui.components.SongBlendCover(blend, Modifier.size(40.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).graphicsLayer { alpha = blend?.wordsAlpha() ?: 1f }) {
                    Text(
                        text = if (adPlaying) stringResource(R.string.immersive_player_ad) else title,
                        style = Immersive.BodyStrong.copy(fontSize = 15.sp, lineHeight = 19.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.titleMarquee(iterations = 1),
                    )
                    if (!adPlaying) {
                        Text(
                            text = singer,
                            style = Immersive.Subhead.copy(lineHeight = 16.sp),
                            color = if (isLight) miniTint else miniTint.copy(alpha = 0.80f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.titleMarquee(iterations = 1),
                        )
                    }
                }
            }

            // Peeking next/previous track preview following the user's horizontal drag.
            val currentDrag = dragX.value
            val peekSong = if (adPlaying) null else when {
                currentDrag < -3f -> nextSong
                currentDrag > 3f -> prevSong
                else -> null
            }
            if (peekSong != null) {
                val peekDir = if (currentDrag < 0f) -1 else 1
                MiniPeekTrackRow(
                    coverUrl = peekSong.coverUri,
                    title = peekSong.title,
                    artist = peekSong.singer,
                    tint = miniTint,
                    isLight = isLight,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val span = trackAreaWidthPx
                            val dx = dragX.value
                            translationX = if (peekDir < 0) span + dx else dx - span
                            alpha = (abs(dx) / (span * 0.45f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                        },
                )
            }
        }
        // The spinner and the button hand over in a short fade, not in one frame.
        com.music.spotui.ui.components.LoadedFade(buffering) { loading ->
        if (loading) {
            Box(Modifier.size(GLYPH_SLOT), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Immersive.Text, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            }
        } else {
            val playSource = remember { MutableInteractionSource() }
            val playPressed by playSource.collectIsPressedAsState()
            val playScale by animateFloatAsState(
                targetValue = if (playPressed) 0.85f else 1f,
                animationSpec = if (reduceMotion) androidx.compose.animation.core.snap() else spring(dampingRatio = 0.60f, stiffness = 700f),
                label = "miniPlayScale",
            )
            Box(
                Modifier.size(GLYPH_SLOT).clickable(interactionSource = playSource, indication = null) {
                    Haptics.medium()
                    if (playing) SongPlayer.pause() else SongPlayer.play()
                    Graph.currentSongState.updatePlayingState(!playing)
                },
                contentAlignment = Alignment.Center,
            ) {
                com.music.spotui.ui.components.GlyphSwap(playing) { on ->
                    Icon(
                        imageVector = if (on) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(if (on) R.string.immersive_player_pause else R.string.immersive_player_play),
                        tint = Immersive.Text,
                        modifier = Modifier.size(GLYPH_SIZE).graphicsLayer {
                            scaleX = playScale
                            scaleY = playScale
                        },
                    )
                }
            }
        }
        }
        val nextSource = remember { MutableInteractionSource() }
        val nextPressed by nextSource.collectIsPressedAsState()
        val nextPressScale by animateFloatAsState(
            targetValue = if (nextPressed) 0.85f else 1f,
            animationSpec = if (reduceMotion) androidx.compose.animation.core.snap() else spring(dampingRatio = 0.60f, stiffness = 700f),
            label = "miniNextScale",
        )
        Box(
            Modifier.size(GLYPH_SLOT).clickable(interactionSource = nextSource, indication = null) {
                Haptics.medium()
                swipeScope.launch {
                    launch {
                        nextKickPop.snapTo(1f)
                        nextKickPop.animateTo(1.10f, tween(80, easing = FastOutSlowInEasing))
                        nextKickPop.animateTo(1f, spring(dampingRatio = 0.56f, stiffness = 520f))
                    }
                    nextKickX.snapTo(0f)
                    nextKickX.animateTo(6.5f, tween(85, easing = FastOutSlowInEasing))
                    nextKickX.animateTo(0f, spring(dampingRatio = 0.52f, stiffness = 540f))
                }
                animateMiniTrackStep(
                    dir = -1,
                    dragX = dragX,
                    slideOut = trackAreaWidthPx,
                    hasPeekNeighbor = nextSong != null,
                    scope = swipeScope,
                )
            },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.SkipNext,
                contentDescription = stringResource(R.string.immersive_player_next),
                tint = Immersive.Text,
                modifier = Modifier.size(GLYPH_SIZE).graphicsLayer {
                    val s = nextPressScale * nextKickPop.value
                    translationX = nextKickX.value.dp.toPx()
                    scaleX = s
                    scaleY = s
                },
            )
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun MiniPeekTrackRow(
    coverUrl: String,
    title: String,
    artist: String,
    tint: Color,
    isLight: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(ART_CORNER))
                .background(Color.Black.copy(alpha = if (isLight) 0.08f else 0.18f)),
        ) {
            GlideImage(
                model = coverUrl.takeIf { it.isNotBlank() },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                loading = placeholder(R.drawable.placeholder),
                failure = placeholder(R.drawable.placeholder),
                modifier = Modifier.size(40.dp),
                requestBuilderTransform = MiniArtDecodeTransform,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = Immersive.BodyStrong.copy(fontSize = 15.sp, lineHeight = 19.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = artist,
                style = Immersive.Subhead.copy(lineHeight = 16.sp),
                color = if (isLight) tint else tint.copy(alpha = 0.80f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun animateMiniTrackStep(
    dir: Int,
    dragX: Animatable<Float, *>,
    slideOut: Float,
    hasPeekNeighbor: Boolean,
    scope: CoroutineScope,
) {
    if (dir < 0) SongPlayer.swipeNext() else SongPlayer.swipePrevious()
    scope.launch {
        if (hasPeekNeighbor) {
            dragX.animateTo(dir * slideOut, tween(durationMillis = 155, easing = FastOutSlowInEasing))
            dragX.snapTo(0f)
        } else {
            dragX.animateTo(dir * slideOut * 0.55f, tween(durationMillis = 140, easing = FastOutSlowInEasing))
            dragX.snapTo(-dir * slideOut * 0.55f)
            dragX.animateTo(0f, spring(dampingRatio = 0.80f, stiffness = 480f))
        }
    }
}


/**
 * A swipe along the capsule changes track (by distance or fling velocity), peeking adjacent
 * track artwork along the finger; a pull up opens the player. A tap opens via the capsule click.
 */
private fun Modifier.miniPlayerGestures(
    dragX: Animatable<Float, *>,
    scope: CoroutineScope,
    hasPrevNeighbor: Boolean,
    hasNextNeighbor: Boolean,
    slideSpanProvider: () -> Float,
): Modifier = pointerInput(dragX, hasPrevNeighbor, hasNextNeighbor) {
    val threshold = TRACK_SWIPE_THRESHOLD.toPx()
    val flingVel = TRACK_SWIPE_FLING_VELOCITY.toPx()
    val flingMinDrag = TRACK_SWIPE_FLING_MIN_DRAG.toPx()
    val maxFree = 110.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val slopped = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
        val moved = slopped.position - down.position
        if (abs(moved.y) > abs(moved.x)) {
            if (moved.y < 0f) {
                val openDrag = PlayerSheet.openDrag
                if (openDrag != null) {
                    val vTracker = VelocityTracker()
                    vTracker.addPointerInputChange(down)
                    vTracker.addPointerInputChange(slopped)
                    openDrag.start(moved.y)
                    val finished = drag(slopped.id) { change ->
                        vTracker.addPointerInputChange(change)
                        val dy = change.positionChange().y
                        change.consume()
                        openDrag.drag(dy)
                    }
                    val vy = if (finished) vTracker.calculateVelocity().y else 0f
                    openDrag.release(vy)
                } else {
                    Haptics.light()
                    PlayerSheet.show()
                    drag(slopped.id) { it.consume() }
                }
            } else {
                drag(slopped.id) { it.consume() }
            }
            return@awaitEachGesture
        }
        val velocity = VelocityTracker()
        velocity.addPointerInputChange(down)
        velocity.addPointerInputChange(slopped)
        var dragged = moved.x
        var armedDir = 0
        fun applyDrag(raw: Float) {
            val damped = if (abs(raw) <= maxFree) raw else sign(raw) * (maxFree + (abs(raw) - maxFree) * 0.35f)
            scope.launch { dragX.snapTo(damped) }
        }
        applyDrag(dragged)
        val finished = drag(slopped.id) { change ->
            velocity.addPointerInputChange(change)
            dragged += change.positionChange().x
            change.consume()
            applyDrag(dragged)
            val nowDir = when {
                dragged <= -threshold -> -1
                dragged >= threshold -> 1
                else -> 0
            }
            if (nowDir != armedDir) {
                armedDir = nowDir
                Haptics.tick()
            }
        }
        if (!finished) {
            scope.launch { dragX.animateTo(0f, spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)) }
            return@awaitEachGesture
        }
        val vx = velocity.calculateVelocity().x
        val dir = when {
            dragged <= -threshold || (vx <= -flingVel && dragged <= -flingMinDrag) -> -1
            dragged >= threshold || (vx >= flingVel && dragged >= flingMinDrag) -> 1
            else -> 0
        }
        if (dir == 0) {
            scope.launch { dragX.animateTo(0f, spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)) }
        } else {
            val hasNeighbor = if (dir < 0) hasNextNeighbor else hasPrevNeighbor
            animateMiniTrackStep(
                dir = dir,
                dragX = dragX,
                slideOut = slideSpanProvider(),
                hasPeekNeighbor = hasNeighbor,
                scope = scope,
            )
        }
    }
}
