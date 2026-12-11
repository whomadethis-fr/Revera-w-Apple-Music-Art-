// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.video

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource

private const val YOUTUBE_STREAM_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

/**
 * The music video's ExoPlayer, owned here and not by a screen.
 *
 * It used to be built and released by the composable that showed the picture, so turning the phone
 * (the inline player and the fullscreen dialog are two different hosts) or opening the lyrics page
 * threw the player away and started a new one: a rebuffer, or the video stopping. Now the player
 * lives as long as the video does and a screen only attaches a view to it. [ReveraMusicVideoController]
 * releases it when the video stops being the thing playing.
 */
@OptIn(UnstableApi::class)
internal object ReveraVideoExo {
    private val main = Handler(Looper.getMainLooper())
    private var exo: ExoPlayer? = null
    private var current: ResolvedVideoStreams? = null
    private var listener: Player.Listener? = null
    private var sink: ReveraMusicVideoController.PlayerCommandSink? = null

    private val ticker = object : Runnable {
        override fun run() {
            val p = exo ?: return
            val posMs = p.currentPosition.coerceAtLeast(0L)
            val durMs = p.duration.takeIf { it > 0L } ?: 0L
            ReveraMusicVideoController.onPlayerTimeUpdate(posMs / 1000.0, durMs / 1000.0)
            main.postDelayed(this, 250L)
        }
    }

    /** The player for [streams]: the one already playing them, or a new one starting at [startMs]. */
    fun obtain(context: Context, streams: ResolvedVideoStreams, startMs: Long): ExoPlayer {
        exo?.let { if (current == streams) return it }
        releaseNow()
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
            streams.videoUrl == streams.hlsUrl || streams.videoUrl.contains(".m3u8", ignoreCase = true) ->
                DefaultMediaSourceFactory(httpFactory).createMediaSource(MediaItem.fromUri(streams.videoUrl))
            else -> ProgressiveMediaSource.Factory(httpFactory)
                .createMediaSource(MediaItem.fromUri(streams.videoUrl))
        }
        val player = ExoPlayer.Builder(context.applicationContext).build().apply {
            setMediaSource(mediaSource)
            if (startMs > 0L) seekTo(startMs)
            playWhenReady = ReveraMusicVideoController.videoPlaying.value
            prepare()
        }

        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val posMs = player.currentPosition.coerceAtLeast(0L)
                when (playbackState) {
                    Player.STATE_READY -> {
                        val durSec = if (player.duration > 0L) player.duration / 1000.0 else 0.0
                        ReveraMusicVideoController.onPlayerReady(durSec)
                        ReveraMusicVideoController.onPlayerStateChanged(if (player.isPlaying) 1 else 2, posMs)
                    }
                    Player.STATE_ENDED -> ReveraMusicVideoController.onPlayerStateChanged(0, posMs)
                    Player.STATE_BUFFERING -> ReveraMusicVideoController.onPlayerStateChanged(3, posMs)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (player.playbackState == Player.STATE_READY) {
                    ReveraMusicVideoController.onPlayerStateChanged(
                        if (isPlaying) 1 else 2,
                        player.currentPosition.coerceAtLeast(0L),
                    )
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                val posMs = newPosition.positionMs.coerceAtLeast(0L)
                val durMs = player.duration.takeIf { it > 0L } ?: 0L
                ReveraMusicVideoController.onPlayerTimeUpdate(posMs / 1000.0, durMs / 1000.0)
            }

            override fun onPlayerError(error: PlaybackException) {
                ReveraMusicVideoController.onNativePlaybackError()
            }
        }
        player.addListener(l)

        val s = object : ReveraMusicVideoController.PlayerCommandSink {
            override fun play() {
                player.playWhenReady = true
                player.play()
            }

            override fun pause() {
                player.playWhenReady = false
                player.pause()
            }

            override fun seekTo(ms: Long) {
                player.seekTo(ms.coerceAtLeast(0L))
            }
        }
        ReveraMusicVideoController.attachCommandSink(s)

        exo = player
        current = streams
        listener = l
        sink = s
        main.removeCallbacks(ticker)
        main.post(ticker)
        return player
    }

    /** Stops and frees the player (the video ended, was switched off or changed). Safe from any thread. */
    fun release() {
        if (Looper.myLooper() == Looper.getMainLooper()) releaseNow() else main.post { releaseNow() }
    }

    private fun releaseNow() {
        main.removeCallbacks(ticker)
        val p = exo ?: return
        sink?.let { ReveraMusicVideoController.detachCommandSink(it) }
        listener?.let { p.removeListener(it) }
        exo = null
        current = null
        listener = null
        sink = null
        runCatching { p.release() }
    }
}
