package com.music.spotui.ui.screens

import com.music.spotui.ui.components.appleBlend
import com.music.spotui.ui.components.artworkLoop

import com.music.spotui.ui.components.mixBeat
import com.music.spotui.ui.immersive.player.CurrentLyricLine
import com.music.spotui.ui.immersive.player.PlayerTimeLabels
import com.music.spotui.ui.components.mixSqueeze
import com.music.spotui.ui.components.mixWave
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.positionChange
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.components.titleMarquee
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.myspoti.power.EnergySettings
import androidx.navigation.NavController
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import app.myspoti.engine.R
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.Palette
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.navigation.Routes
import com.music.spotui.ui.navigation.albumRoute
import com.music.spotui.ui.navigation.artistRoute
import com.music.spotui.ui.theme.AppBackground
import com.music.spotui.ui.viewmodel.PlayerViewModel
import com.music.spotui.ui.viewmodel.confirmedTrackIdForDisplay
import com.music.spotui.ui.viewmodel.confirmedTrackIdFromUri
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Spotify's uri of the user's Liked Songs: spotify:collection:tracks, or the older spotify:user:<name>:collection (by one artist: ...:artist:<id>). */
private val LIKED_CONTEXT = Regex("spotify:(collection(:tracks)?|user:[^:]+:collection(:artist:[^:]+)?)")

/** Small grey "E" badge for explicit tracks. */
@Composable
fun ExplicitBadge(modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(16.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(Color.White.copy(alpha = 0.65f)),
    ) {
        // No font padding + trimmed line height so the "E" sits dead centre.
        Text(
            stringResource(R.string.explicit_badge),
            color = Color.Black,
            fontWeight = FontWeight.Bold,
            style = androidx.compose.ui.text.TextStyle(
                fontSize = 10.sp,
                lineHeight = 10.sp,
                platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                    alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                    trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both,
                ),
            ),
        )
    }
}

/**
 * Liked = green disc with a check; not liked = outlined plus (official app). [touch]: the square
 * that answers the finger, the glyph centred in it at [size] (a 28 dp target was hard to hit).
 */
@Composable
fun LikeButton(liked: Boolean, size: androidx.compose.ui.unit.Dp = 28.dp, touch: androidx.compose.ui.unit.Dp = size, onClick: () -> Unit) {
    // Pop on change (tap or sync), as the official heart/check: shrink, then spring back.
    // Nothing runs on first display, so long lists do not animate while scrolling.
    val scale = remember { androidx.compose.animation.core.Animatable(1f) }
    val firstShown = remember { booleanArrayOf(true) }
    val reduce = com.music.spotui.ui.look.rememberReduceMotion()
    LaunchedEffect(liked) {
        if (firstShown[0]) { firstShown[0] = false; return@LaunchedEffect }
        if (reduce) return@LaunchedEffect
        scale.snapTo(0.6f)
        scale.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.4f, stiffness = 600f))
    }
    val mod = Modifier
        .size(maxOf(size, touch))
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
        ) { onClick() }
        .wrapContentSize()
        .size(size)
    // The disc fills and the glyphs cross-fade, instead of one swapping for the other.
    val disc by androidx.compose.animation.animateColorAsState(
        if (liked) com.music.spotui.ui.theme.AppAccent else Color.Transparent,
        if (reduce) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween(180),
        label = "likeDisc",
    )
    Box(contentAlignment = Alignment.Center, modifier = mod.background(disc, CircleShape)) {
        androidx.compose.animation.Crossfade(
            liked,
            animationSpec = if (reduce) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween(180),
            label = "likeGlyph",
        ) { on ->
            if (on) {
                // The official check is bolder, with round ends.
                Icon(PlayerIcons.check, contentDescription = stringResource(R.string.remove_from_liked), tint = Color.Black, modifier = Modifier.size(size * 0.7f))
            } else {
                Icon(painterResource(id = R.drawable.ic_add), contentDescription = stringResource(R.string.aligned_curation_context_menu_item_add_to_liked_songs), tint = Color.White, modifier = Modifier.size(size))
            }
        }
    }
}

/** Thin Spotify-style seek bar: 2dp track, small white thumb, drag to scrub. */
@Composable
fun SpotifySeekBar(
    fraction: () -> Float,
    onDrag: (Float) -> Unit,
    onRelease: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableStateOf(1f) }
    val seekDescription = stringResource(R.string.playback_seek_description)
    // Read only in semantics: playback ticks do not recompose the player.
    // Whole percent updates also avoid publishing a new semantic value every frame.
    val semanticProgress = remember(fraction) {
        derivedStateOf {
            val value = fraction()
            if (value.isFinite()) (value.coerceIn(0f, 1f) * 100f).roundToInt() / 100f else 0f
        }
    }
    androidx.compose.foundation.Canvas(
        modifier = modifier
            .height(24.dp)
            // Its own layer: each tick of the clock re-records only the bar. Without it the
            // tick invalidated the player's whole layer (cover included): ~5 ms of UI thread
            // per tick at 15 ticks a second, measured with Perfetto.
            .graphicsLayer()
            .semantics {
                contentDescription = seekDescription
                progressBarRangeInfo = ProgressBarRangeInfo(semanticProgress.value, 0f..1f)
                setProgress { requested ->
                    if (!requested.isFinite()) return@setProgress false
                    onDrag(requested.coerceIn(0f, 1f))
                    onRelease()
                    true
                }
            }
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectTapGestures { o -> onDrag((o.x / widthPx).coerceIn(0f, 1f)); onRelease() }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> onDrag((o.x / widthPx).coerceIn(0f, 1f)) },
                    onDragEnd = { onRelease() },
                    onDragCancel = { onRelease() },
                ) { change, _ ->
                    change.consume()
                    onDrag((change.position.x / widthPx).coerceIn(0f, 1f))
                }
            }
    ) {
        val y = size.height / 2
        // Official: a hairline track and a small knob (the old one was thicker and bigger).
        val track = 2.dp.toPx()
        val f = fraction().coerceIn(0f, 1f)
        drawLine(Color.White.copy(alpha = 0.3f), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), track, androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(Color.White, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width * f, y), track, androidx.compose.ui.graphics.StrokeCap.Round)
        drawCircle(Color.White, radius = 5.dp.toPx(), center = androidx.compose.ui.geometry.Offset(size.width * f, y))
    }
}

/**
 * Opens the album of the track that plays, for both looks. An extension's or a download's song
 * has no album in Spotify's state: the song's own, as the options' "Go to album". A radio's
 * tracks may come without one: asked from the track, else by the album's name (the album page
 * resolves it).
 */
fun openNowPlayingAlbum(playerViewModel: PlayerViewModel, singer: String, scope: kotlinx.coroutines.CoroutineScope, navigate: (String) -> Unit) {
    val song = nowPlayingSong(playerViewModel)
    val albumId = song.albumId
    val albumName = playerViewModel.currentSongAlbum.value.ifBlank { song.album }
    @Suppress("NAME_SHADOWING") val singer = singer.ifBlank { song.singer }
    if (albumId.isNotBlank()) { navigate(albumRoute(albumName, singer, albumId)); return }
    val trackId = SongPlayer.currentTrackId
    scope.launch {
        val resolved = if (trackId.isBlank()) "" else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { app.myspoti.host.android.MyspotiRuntime.api.catalog.track("spotify:track:$trackId").album?.uri }
                .getOrNull()?.substringAfterLast(":").orEmpty()
        }
        if (resolved.isNotBlank() || albumName.isNotBlank()) navigate(albumRoute(albumName, singer, resolved))
    }
}

/** The track that plays, as Spotify reports it (the local queue may not have it). */
fun nowPlayingSong(playerViewModel: PlayerViewModel): SongsModel {
    val np = SongPlayer.nowPlaying.value
    val songId = playerViewModel.currentSongId.value
    val known = playerViewModel.queue.value.firstOrNull { it.id == songId }
        ?: SongPlayer.engineQueue.value.current?.takeIf { it.url.removePrefix("catalog:") == np.uri }
    return SongsModel(
        id = songId,
        title = playerViewModel.currentSongTitle.value,
        album = known?.album?.ifBlank { null } ?: playerViewModel.currentSongAlbum.value,
        singer = playerViewModel.currentSongSinger.value,
        coverUri = playerViewModel.currentSongCoverUri.value,
        url = known?.url?.ifBlank { null } ?: np.uri.let { if (it.startsWith("ytmusic:")) "catalog:$it" else it.removePrefix("spotify:") },
        spotifyTrackId = SongPlayer.currentTrackId,
        explicit = np.explicit,
        albumId = if (np.albumUri.startsWith("ytmusic:")) np.albumUri else np.albumUri.substringAfterLast(":", "").ifBlank { known?.albumId.orEmpty() },
        artistIds = known?.artistIds.orEmpty(),
    )
}

/**
 * The + of a track, as in the official app: a first tap saves it in Liked Songs; once
 * saved (green check), a tap opens "Saved in" to add it to playlists or remove it.
 */
@Composable
fun AddButton(song: () -> SongsModel, liked: Boolean, size: androidx.compose.ui.unit.Dp = 28.dp, touch: androidx.compose.ui.unit.Dp = size, onLike: () -> Unit) {
    // A Live Radio station: the same button saves it as a radio favorite (no Spotify "Saved in" sheet).
    if (com.music.spotui.radio.RadioPlayer.isActive()) {
        LikeButton(liked = com.music.spotui.radio.RadioPlayer.likedOr(liked), size = size, touch = touch) { onLike() }
        return
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    var savedIn by remember { mutableStateOf<SongsModel?>(null) }
    savedIn?.let { s ->
        com.music.spotui.ui.components.SavedInSheet(song = s, context = context, onDismiss = { savedIn = null })
    }
    // A song smart shuffle mixed in is not in the playlist: its + adds it there (Spotify's sparkle +).
    val current = song()
    // Saved somewhere, as in the official app: liked, or playing from one of the user's own
    // playlists (reported: songs of one's playlists showed a bare +, as if saved nowhere).
    val contextUri = SongPlayer.nowPlaying.value.contextUri
    val inOwnList by androidx.compose.runtime.produceState(false, contextUri) {
        value = contextUri.startsWith("spotify:playlist:") &&
            contextUri.substringAfterLast(':') in com.music.spotui.data.api.EditablePlaylists.ids()
    }
    // A queued song plays with the list still as its context: only the list's own rows count.
    val fromList = SongPlayer.nowPlaying.value.provider.let { it.isBlank() || it == "context" }
    val saved = com.music.spotui.ui.components.savedSomewhere(
        liked = liked,
        isRecommendation = SmartShuffle.isRecommendation(current.spotifyTrackId),
        // The list is the player's: it says nothing of a row of a search result or an album.
        isPlayingTrack = current.spotifyTrackId.isNotBlank() && current.spotifyTrackId == SongPlayer.currentTrackId,
        playingFromOwnList = inOwnList,
        fromList = fromList,
    )
    if (SmartShuffle.isRecommendation(current.spotifyTrackId)) {
        Icon(
            Icons.Outlined.AddCircleOutline,
            contentDescription = stringResource(R.string.smart_shuffle_add),
            tint = Color.White,
            modifier = Modifier.size(maxOf(size, touch)).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
            ) { SmartShuffle.keep(context, current) }.wrapContentSize().size(size).clip(CircleShape),
        )
        return
    }
    LikeButton(liked = saved, size = size, touch = touch) {
        if (saved) savedIn = song() else {
            onLike()
            android.widget.Toast.makeText(context, context.getString(R.string.snackbar_added_to_liked_songs), android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * Plays a Spotify Canvas clip: a short, muted, looping video filling the
 * now-playing background, on the shared [CanvasPlayer] (separate from the audio engine),
 * paused when the composable leaves. [onFirstFrame]: the clip is visible.
 *
 * Loops are served from the media cache: without it every loop re-downloaded the
 * clip, and since ExoPlayer ignores the activity lifecycle it kept doing so in the
 * background (#87, gigabytes per hour). It also pauses while the app is not visible, and
 * its decoder is given back then (CanvasPlayer.onBackground).
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun CanvasVideo(url: String, playing: Boolean, onFirstFrame: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val exo = remember(url) { com.music.spotui.ui.components.CanvasPlayer.get(context, url) }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    val requested by androidx.compose.runtime.rememberUpdatedState(playing)
    val shown by androidx.compose.runtime.rememberUpdatedState(onFirstFrame)
    LaunchedEffect(exo, playing, lifecycle) {
        exo.playWhenReady = playing && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    }
    androidx.compose.runtime.DisposableEffect(exo, lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            // Back on screen: the clip given back in the background (CanvasPlayer.onBackground) is loaded again.
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START) com.music.spotui.ui.components.CanvasPlayer.get(context, url)
            exo.playWhenReady = requested && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        val removeFrame = com.music.spotui.ui.components.CanvasPlayer.onFirstFrame { shown() }
        onDispose {
            lifecycle.removeObserver(observer)
            removeFrame()
            exo.playWhenReady = false
        }
    }
    androidx.compose.ui.viewinterop.AndroidView(
        modifier = modifier,
        // factory runs once; a new track's clip gets a new player, so rebind it here.
        update = { it.player = exo },
        factory = { ctx ->
            // Inflated: the surface type (texture view) can only be set from XML.
            (android.view.LayoutInflater.from(ctx).inflate(R.layout.canvas_player_view, null) as androidx.media3.ui.PlayerView).apply {
                setArtworkDisplayMode(androidx.media3.ui.PlayerView.ARTWORK_DISPLAY_MODE_OFF)
                setDefaultArtwork(null)
                player = exo
            }
        },
    )
}

/**
 * Glyphs drawn to look like the official player's (outlined, round-capped strokes). Material's
 * own repeat / queue / check differ in shape, and the app may not ship Spotify's artwork.
 */
private object PlayerIcons {
    private fun stroked(name: String, w: Float = 2f, build: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = androidx.compose.ui.graphics.SolidColor(Color.Black),
                strokeLineWidth = w,
                strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
                strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
                pathBuilder = build,
            )
        }.build()

    val chevronDown: ImageVector = stroked("chevronDown", 1.8f) {
        moveTo(4f, 8.5f); lineTo(12f, 16.5f); lineTo(20f, 8.5f)
    }
    val check: ImageVector = stroked("check", 3f) {
        moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f)
    }
    private fun androidx.compose.ui.graphics.vector.PathBuilder.loop() {
        // Rounded frame open at the lower left, where the arrow head sits.
        moveTo(3f, 12f); verticalLineTo(9f); arcTo(4f, 4f, 0f, false, true, 7f, 5f)
        horizontalLineTo(17f); arcTo(4f, 4f, 0f, false, true, 21f, 9f)
        verticalLineTo(12f); arcTo(4f, 4f, 0f, false, true, 17f, 16f)
        horizontalLineTo(8f)
        moveTo(11f, 12.5f); lineTo(7.5f, 16f); lineTo(11f, 19.5f)
    }
    val repeat: ImageVector = stroked("repeat") { loop() }
    val repeatOne: ImageVector = stroked("repeatOne") {
        loop()
        moveTo(10.5f, 8.8f); lineTo(12.5f, 7.8f); verticalLineTo(13f)
    }
    val device: ImageVector = stroked("device") {
        moveTo(6f, 5f); horizontalLineTo(18f); arcTo(1.5f, 1.5f, 0f, false, true, 19.5f, 6.5f)
        verticalLineTo(14f); arcTo(1.5f, 1.5f, 0f, false, true, 18f, 15.5f)
        horizontalLineTo(6f); arcTo(1.5f, 1.5f, 0f, false, true, 4.5f, 14f)
        verticalLineTo(6.5f); arcTo(1.5f, 1.5f, 0f, false, true, 6f, 5f)
        moveTo(3f, 19.5f); horizontalLineTo(21f)
    }
    val queue: ImageVector = stroked("queue", 1.8f) {
        moveTo(8.5f, 5f); horizontalLineTo(15.5f)
        moveTo(4.5f, 10f); horizontalLineTo(19.5f)
        moveTo(4.5f, 14.5f); horizontalLineTo(19.5f)
        moveTo(4.5f, 19f); horizontalLineTo(19.5f)
    }
}
