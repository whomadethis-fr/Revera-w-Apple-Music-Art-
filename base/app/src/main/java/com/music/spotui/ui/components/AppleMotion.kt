package com.music.spotui.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.myspoti.engine.R
import com.music.spotui.data.AppleCatalog
import com.music.spotui.di.SongPlayer
import kotlinx.coroutines.withTimeoutOrNull

/** The same switches as the Canvas: energy saver, data saver, Canvas on Wi-Fi only. */
@Composable
private fun motionAllowed(): Boolean {
    val context = LocalContext.current
    val energy by app.myspoti.power.EnergySettings.state.collectAsStateWithLifecycle()
    return energy.policy.allowCanvas && !com.music.spotui.data.DataSaver.active &&
        !(com.music.spotui.data.DataSaver.metered && com.music.spotui.data.preferences.isCanvasWifiOnly(context))
}

@Composable
fun rememberArtistMotion(name: String): String? {
    val context = LocalContext.current.applicationContext
    val allowed = motionAllowed()
    return key(name, allowed, com.music.spotui.data.preferences.AppleArtworkPref.on) {
        val url by produceState<String?>(null) {
            if (allowed) value = withTimeoutOrNull(8000) { AppleCatalog.artistMotion(context, name) }
        }
        url
    }
}

@Composable
fun rememberAlbumMotion(album: String, artist: String): String? {
    val energy by app.myspoti.power.EnergySettings.state.collectAsStateWithLifecycle()
    val local = remember(album, artist) {
        com.music.spotui.data.offline.OfflineVisuals.localTallMotionUri(album, artist)
    }
    val fullscreenOn = com.music.spotui.data.preferences.FullscreenMotionCoverPref.effectiveFullscreen &&
        com.music.spotui.data.preferences.AppleArtworkPref.on
    if (local != null && energy.policy.allowCanvas && fullscreenOn) return local
    val allowed = motionAllowed() && com.music.spotui.data.preferences.FullscreenMotionCoverPref.effectiveFullscreen
    return rememberMotionCover(album, artist, allowed).url.takeIf {
        allowed && com.music.spotui.data.preferences.AppleArtworkPref.on
    }
}

/** Square 1:1 animated cover URL used inside framed sleeves and Now Playing mini header. */
@Composable
fun rememberSquareAlbumMotion(
    album: String,
    artist: String,
    allowedExtra: Boolean = true,
    allowWhenFullscreen: Boolean = false,
): String? {
    val energy by app.myspoti.power.EnergySettings.state.collectAsStateWithLifecycle()
    val local = remember(album, artist) {
        com.music.spotui.data.offline.OfflineVisuals.localSquareMotionUri(album, artist)
    }
    val squarePref = allowedExtra &&
        com.music.spotui.data.preferences.AppleArtworkPref.on &&
        com.music.spotui.data.preferences.ArtworkDisplayPref.squareMotionEnabled &&
        (allowWhenFullscreen || !com.music.spotui.data.preferences.ArtworkDisplayPref.tallMotionEnabled)
    if (local != null && energy.policy.allowCanvas && squarePref) return local
    val allowed = motionAllowed() && squarePref
    return rememberSquareMotionCover(album, artist, allowed).url.takeIf { allowed }
}

/**
 * Pure resolution helper ensuring Apple Music motion always takes precedence over Spotify Canvas:
 * - Full-Screen Motion ([tallAllowed]): returns [tallUrl] when available; while Apple Music is
 *   still resolving (`!tallDone`), returns `null` so Spotify Canvas never starts or flashes first.
 *   Only falls back to [spotifyCanvas] once Apple Music finishes with no motion cover.
 * - Square Motion ([preferSquareBeforeCanvas]): suppresses [spotifyCanvas] (`null`) whenever
 *   [squareUrl] is available or Apple Music is still resolving (`!squareDone`), letting the 1:1
 *   Apple Music animated cover play inside the framed sleeve; falls back to [spotifyCanvas] only
 *   when Apple Music has no motion cover (`squareDone && squareUrl == null`).
 */
fun resolvePlayerCanvasUrl(
    show: Boolean,
    tallAllowed: Boolean,
    tallDone: Boolean,
    tallUrl: String?,
    preferSquareBeforeCanvas: Boolean,
    squareDone: Boolean,
    squareUrl: String?,
    spotifyCanvas: String?,
): String? {
    if (!show) return null
    if (tallAllowed) {
        return when {
            tallUrl != null -> tallUrl
            !tallDone -> null
            else -> spotifyCanvas
        }
    }
    if (preferSquareBeforeCanvas) {
        return when {
            squareUrl != null || !squareDone -> null
            else -> spotifyCanvas
        }
    }
    return spotifyCanvas
}

/**
 * A muted loop that fades in over the still picture under it once its first frame is drawn.
 * Its own player, so the full-screen player's Canvas is not disturbed.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun MotionVideo(
    url: String,
    modifier: Modifier = Modifier,
    active: Boolean = !com.music.spotui.ui.navigation.PlayerSheet.open.value,
) {
    val context = LocalContext.current
    var shown by remember(url) { mutableStateOf(false) }
    val exo = remember(url) {
        val appCtx = context.applicationContext
        val dataSourceFactory = if (url.startsWith("file:")) {
            androidx.media3.datasource.DefaultDataSource.Factory(appCtx)
        } else {
            androidx.media3.datasource.cache.CacheDataSource.Factory()
                .setCache(SongPlayer.mediaCache(appCtx))
                .setUpstreamDataSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(appCtx))
        }
        androidx.media3.exoplayer.ExoPlayer.Builder(appCtx)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSourceFactory))
            .build().apply {
                repeatMode = androidx.media3.common.Player.REPEAT_MODE_ALL
                volume = 0f
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setMaxVideoSize(1080, 1440)
                    .setForceHighestSupportedBitrate(true)
                    .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_AUDIO, true)
                    .build()
                setMediaItem(androidx.media3.common.MediaItem.fromUri(url))
                prepare()
            }
    }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(exo, active, lifecycle) {
        lifecycle.currentStateFlow.collect {
            exo.playWhenReady = active && it.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        }
    }
    DisposableEffect(exo) {
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onRenderedFirstFrame() { shown = true }
        }
        exo.addListener(listener)
        onDispose { exo.removeListener(listener); exo.release() }
    }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(500), label = "motion")
    key(exo) {
        AndroidView(
            modifier = modifier.graphicsLayer { this.alpha = alpha },
            factory = { ctx ->
                (android.view.LayoutInflater.from(ctx).inflate(R.layout.canvas_player_view, null) as androidx.media3.ui.PlayerView)
                    .apply { player = exo }
            },
        )
    }
}
