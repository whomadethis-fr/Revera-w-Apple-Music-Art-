// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.ui.immersive.player

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.OptIn
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.myspoti.engine.R
import com.music.spotui.di.Haptics
import com.music.spotui.di.SongPlayer
import com.music.spotui.video.ReveraMusicVideoController
import kotlinx.coroutines.delay

private const val YOUTUBE_STREAM_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

/**
 * Compact segmented glass pill ("Song | Video") shown inside the fullscreen video dialog
 * so listeners can toggle back to Song mode at any time without leaving the video experience.
 */
@Composable
fun MusicVideoModeToggle(
    isVideo: Boolean,
    onSelectAudio: () -> Unit,
    onSelectVideo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.36f))
            .border(0.75.dp, Color.White.copy(alpha = 0.22f), CircleShape)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        ModeSegmentChip(
            label = stringResource(R.string.music_video_song),
            icon = Icons.Rounded.MusicNote,
            selected = !isVideo,
            onClick = {
                if (isVideo) {
                    Haptics.tick()
                    onSelectAudio()
                }
            },
        )
        ModeSegmentChip(
            label = stringResource(R.string.music_video_video),
            icon = Icons.Rounded.PlayCircleOutline,
            selected = isVideo,
            onClick = {
                if (!isVideo) {
                    Haptics.tick()
                    onSelectVideo()
                }
            },
        )
    }
}

@Composable
private fun ModeSegmentChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) Color.White.copy(alpha = 0.24f) else Color.Transparent,
        animationSpec = tween(180),
        label = "mvSegBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) Color.White else Color.White.copy(alpha = 0.68f),
        animationSpec = tween(180),
        label = "mvSegFg",
    )
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/**
 * Hardware-accelerated native Media3 ExoPlayer YouTube music video surface (ad-free and immune
 * to YouTube IFrame error 152-4), with a clean mobile watch fallback only when direct streams
 * are unavailable.
 */
@OptIn(UnstableApi::class)
@Composable
fun MusicVideoPlayerSurface(
    modifier: Modifier = Modifier,
    isFullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
) {
    val activeHost = isFullscreen == ReveraMusicVideoController.fullscreen.value
    val streams = if (activeHost) ReveraMusicVideoController.resolvedStreams.value else null
    val videoId = if (activeHost) ReveraMusicVideoController.activeVideoId else null
    val useMobileWeb = activeHost && ReveraMusicVideoController.useMobileWebFallback.value
    val startMs = ReveraMusicVideoController.startPositionMs.longValue
    val ready = ReveraMusicVideoController.videoReady.value

    val shape = if (isFullscreen) RoundedCornerShape(0.dp) else RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .then(if (isFullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            .clip(shape)
            .background(Color.Black)
            .then(
                if (isFullscreen) Modifier
                else Modifier.border(0.75.dp, Color.White.copy(alpha = 0.16f), shape),
            ),
    ) {
        if (activeHost) {
            when {
                !useMobileWeb && streams != null -> {
                    NativeExoVideoSurface(
                        streams = streams,
                        startMs = startMs,
                    )
                }
                useMobileWeb && videoId != null -> {
                    MobileWebVideoSurface(
                        videoId = videoId,
                        startMs = startMs,
                    )
                }
            }
        }

        // Loading indicator while extracting stream URLs or buffering first video frame.
        if (!ready || !activeHost) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(28.dp),
                )
            }
        }

        // Subtle fullscreen expand button in portrait inline mode.
        if (!isFullscreen) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.52f))
                    .border(0.75.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                    .clickable {
                        Haptics.tick()
                        onToggleFullscreen()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.OpenInFull,
                    contentDescription = stringResource(R.string.music_video_fullscreen),
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun NativeExoVideoSurface(
    streams: com.music.spotui.video.ResolvedVideoStreams,
    startMs: Long,
) {
    val context = LocalContext.current
    val exo = remember(streams) {
        val appCtx = context.applicationContext
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(YOUTUBE_STREAM_UA)
            .setAllowCrossProtocolRedirects(true)
        val mediaSource = when {
            !streams.audioUrl.isNullOrBlank() -> {
                val prog = ProgressiveMediaSource.Factory(httpFactory)
                MergingMediaSource(
                    true,
                    prog.createMediaSource(MediaItem.fromUri(streams.videoUrl)),
                    prog.createMediaSource(MediaItem.fromUri(streams.audioUrl)),
                )
            }
            streams.videoUrl == streams.hlsUrl || streams.videoUrl.contains(".m3u8", ignoreCase = true) -> {
                DefaultMediaSourceFactory(httpFactory)
                    .createMediaSource(MediaItem.fromUri(streams.videoUrl))
            }
            else -> {
                ProgressiveMediaSource.Factory(httpFactory)
                    .createMediaSource(MediaItem.fromUri(streams.videoUrl))
            }
        }
        ExoPlayer.Builder(appCtx)
            .build()
            .apply {
                setMediaSource(mediaSource)
                if (startMs > 0L) seekTo(startMs)
                playWhenReady = ReveraMusicVideoController.videoPlaying.value
                prepare()
            }
    }

    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val posMs = exo.currentPosition.coerceAtLeast(0L)
                when (playbackState) {
                    Player.STATE_READY -> {
                        val durSec = if (exo.duration > 0L) exo.duration / 1000.0 else 0.0
                        ReveraMusicVideoController.onPlayerReady(durSec)
                        ReveraMusicVideoController.onPlayerStateChanged(if (exo.isPlaying) 1 else 2, posMs)
                    }
                    Player.STATE_ENDED -> {
                        ReveraMusicVideoController.onPlayerStateChanged(0, posMs)
                    }
                    Player.STATE_BUFFERING -> {
                        ReveraMusicVideoController.onPlayerStateChanged(3, posMs)
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (exo.playbackState == Player.STATE_READY) {
                    ReveraMusicVideoController.onPlayerStateChanged(
                        if (isPlaying) 1 else 2,
                        exo.currentPosition.coerceAtLeast(0L),
                    )
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                val posMs = newPosition.positionMs.coerceAtLeast(0L)
                val durMs = exo.duration.takeIf { it > 0L } ?: 0L
                ReveraMusicVideoController.onPlayerTimeUpdate(posMs / 1000.0, durMs / 1000.0)
            }

            override fun onPlayerError(error: PlaybackException) {
                ReveraMusicVideoController.onNativePlaybackError()
            }
        }
        exo.addListener(listener)

        val sink = object : ReveraMusicVideoController.PlayerCommandSink {
            override fun play() {
                exo.playWhenReady = true
                exo.play()
            }

            override fun pause() {
                exo.playWhenReady = false
                exo.pause()
            }

            override fun seekTo(ms: Long) {
                exo.seekTo(ms.coerceAtLeast(0L))
            }
        }
        ReveraMusicVideoController.attachCommandSink(sink)

        onDispose {
            ReveraMusicVideoController.detachCommandSink(sink)
            exo.removeListener(listener)
            exo.release()
        }
    }

    LaunchedEffect(exo) {
        while (true) {
            val posMs = exo.currentPosition.coerceAtLeast(0L)
            val durMs = exo.duration.takeIf { it > 0L } ?: 0L
            ReveraMusicVideoController.onPlayerTimeUpdate(posMs / 1000.0, durMs / 1000.0)
            delay(250L)
        }
    }

    key(exo) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.canvas_player_view, null) as PlayerView).apply {
                    setBackgroundColor(AndroidColor.BLACK)
                    setShutterBackgroundColor(AndroidColor.BLACK)
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    player = exo
                }
            },
            update = { pv ->
                if (pv.player !== exo) pv.player = exo
            },
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MobileWebVideoSurface(
    videoId: String,
    startMs: Long,
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var loadedKey by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        val sink = object : ReveraMusicVideoController.PlayerCommandSink {
            override fun play() {
                mainHandler.post {
                    val wv = webViewRef ?: return@post
                    wv.evaluateJavascript(
                        "if(window.__reveraPlay){window.__reveraPlay();}else{var v=document.querySelector('video');if(v)v.play();}",
                        null,
                    )
                }
            }

            override fun pause() {
                mainHandler.post {
                    val wv = webViewRef ?: return@post
                    wv.evaluateJavascript(
                        "if(window.__reveraPause){window.__reveraPause();}else{var v=document.querySelector('video');if(v)v.pause();}",
                        null,
                    )
                }
            }

            override fun seekTo(ms: Long) {
                val sec = ms / 1000.0
                mainHandler.post {
                    val wv = webViewRef ?: return@post
                    wv.evaluateJavascript(
                        "if(window.__reveraSeek){window.__reveraSeek($sec);}else{var v=document.querySelector('video');if(v)v.currentTime=$sec;}",
                        null,
                    )
                }
            }
        }
        ReveraMusicVideoController.attachCommandSink(sink)
        onDispose {
            ReveraMusicVideoController.detachCommandSink(sink)
            webViewRef?.let { wv ->
                runCatching {
                    wv.onPause()
                    wv.loadUrl("about:blank")
                    wv.removeJavascriptInterface("ReveraVideo")
                    wv.destroy()
                }
            }
            webViewRef = null
        }
    }

    val targetKey = "mweb|$videoId"
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setBackgroundColor(AndroidColor.BLACK)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                settings.userAgentString =
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val host = request?.url?.host.orEmpty()
                        return !(host.endsWith("youtube.com") || host.endsWith("youtu.be"))
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (url != null && url.contains("m.youtube.com/watch")) {
                            view?.evaluateJavascript(MOBILE_WEB_BRIDGE_JS, null)
                        }
                    }
                }
                addJavascriptInterface(ReveraVideoBridge(mainHandler), "ReveraVideo")
                webViewRef = this
                loadedKey = targetKey
                val startSec = (startMs / 1000L).coerceAtLeast(0L)
                loadUrl("https://m.youtube.com/watch?v=$videoId&t=${startSec}s")
            }
        },
        update = { wv ->
            webViewRef = wv
            if (loadedKey != targetKey) {
                loadedKey = targetKey
                val startSec = (startMs / 1000L).coerceAtLeast(0L)
                wv.loadUrl("https://m.youtube.com/watch?v=$videoId&t=${startSec}s")
            }
        },
    )
}

/**
 * Full-screen landscape music video modal overlay with auto-hiding translucent transport controls,
 * Song | Video toggle, and clean orientation restoration on dismiss.
 */
@Composable
fun MusicVideoFullscreenDialog(
    title: String,
    artist: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var chromeVisible by remember { mutableStateOf(true) }
    val playing = ReveraMusicVideoController.videoPlaying.value

    DisposableEffect(activity) {
        val prev = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
        onDispose {
            runCatching { activity?.requestedOrientation = prev }
        }
    }

    LaunchedEffect(chromeVisible, playing) {
        if (chromeVisible && playing) {
            delay(3_200L)
            chromeVisible = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { chromeVisible = !chromeVisible },
                ),
        ) {
            MusicVideoPlayerSurface(
                modifier = Modifier.fillMaxSize(),
                isFullscreen = true,
                onToggleFullscreen = onDismiss,
            )

            if (chromeVisible) {
                // Top gradient bar: Track title + Song/Video switch + Exit fullscreen
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent),
                            ),
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.foundation.layout.Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = artist,
                            color = Color.White.copy(alpha = 0.76f),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    MusicVideoModeToggle(
                        isVideo = true,
                        onSelectAudio = {
                            ReveraMusicVideoController.switchToAudio(resumePlayback = true)
                            onDismiss()
                        },
                        onSelectVideo = {},
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f))
                            .border(0.75.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                            .clickable {
                                Haptics.tick()
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloseFullscreen,
                            contentDescription = stringResource(R.string.music_video_exit_fullscreen),
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                // Center transport controls
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FullscreenTransportButton(Icons.Rounded.SkipPrevious, 44.dp) {
                        Haptics.tick()
                        SongPlayer.previous(by = "music video")
                    }
                    FullscreenTransportButton(
                        icon = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        size = 58.dp,
                    ) {
                        Haptics.tick()
                        ReveraMusicVideoController.togglePlayPause()
                    }
                    FullscreenTransportButton(Icons.Rounded.SkipNext, 44.dp) {
                        Haptics.tick()
                        SongPlayer.next(by = "music video")
                    }
                }
            }
        }
    }
}

@Composable
private fun FullscreenTransportButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    size: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.48f))
            .border(0.75.dp, Color.White.copy(alpha = 0.22f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(size * 0.56f),
        )
    }
}

private class ReveraVideoBridge(private val mainHandler: Handler) {
    @JavascriptInterface
    fun onReady(durationSec: Double) {
        mainHandler.post { ReveraMusicVideoController.onPlayerReady(durationSec) }
    }

    @JavascriptInterface
    fun onStateChange(state: Int) {
        mainHandler.post { ReveraMusicVideoController.onPlayerStateChanged(state) }
    }

    @JavascriptInterface
    fun onTimeUpdate(currentSec: Double, durationSec: Double) {
        mainHandler.post { ReveraMusicVideoController.onPlayerTimeUpdate(currentSec, durationSec) }
    }

    @JavascriptInterface
    fun onError(code: Int) {
        mainHandler.post { ReveraMusicVideoController.onPlayerEmbedError(code) }
    }
}

private const val MOBILE_WEB_BRIDGE_JS = """
(function() {
  if (window.__reveraMobileHooked) return;
  window.__reveraMobileHooked = true;
  var style = document.createElement('style');
  style.textContent = 'header, ytm-mobile-topbar-renderer, .related-chips-slot-wrapper, ytm-item-section-renderer, ytm-single-column-watch-next-results-renderer > :not(.player-container) { display: none !important; } body, html { background:#000 !important; overflow:hidden !important; } .player-container, #player-container-id { position:fixed !important; inset:0 !important; width:100vw !important; height:100vh !important; z-index:9999 !important; } video { width:100% !important; height:100% !important; object-fit:contain !important; }';
  document.head.appendChild(style);
  function hook() {
    var v = document.querySelector('video');
    if (!v) { setTimeout(hook, 300); return; }
    window.__reveraPlay = function() { try { v.play(); } catch (e) {} };
    window.__reveraPause = function() { try { v.pause(); } catch (e) {} };
    window.__reveraSeek = function(sec) { try { v.currentTime = sec; } catch (e) {} };
    try { ReveraVideo.onReady(v.duration || 0); v.play(); } catch (e) {}
    v.addEventListener('play', function() { try { ReveraVideo.onStateChange(1); } catch (e) {} });
    v.addEventListener('pause', function() { try { ReveraVideo.onStateChange(2); } catch (e) {} });
    v.addEventListener('ended', function() { try { ReveraVideo.onStateChange(0); } catch (e) {} });
    setInterval(function() {
      if (!v) return;
      try { ReveraVideo.onTimeUpdate(v.currentTime || 0, v.duration || 0); } catch (e) {}
    }, 300);
  }
  hook();
})();
"""

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
