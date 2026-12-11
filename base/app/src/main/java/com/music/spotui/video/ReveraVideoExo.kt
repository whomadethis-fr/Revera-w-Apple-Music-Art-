// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.video

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer

/**
 * Single reusable Media3 [ExoPlayer] owner for Revera's Music Video playback (Mode A and
 * Music-Video-Only Queue Mode).
 *
 * Keeping one [ExoPlayer] outside Compose guarantees:
 *  - Rotating between portrait, fullscreen landscape, Lyrics panel, and closed player sheet never
 *    tears down or rebuffers the active video stream — only the [PlayerView] surface rebinds.
 *  - Pre-arming the next verified Music Video at playlist index 1 enables gapless transitions
 *    even when the screen is off or the app is backgrounded.
 *  - Proper media [AudioAttributes], audio focus, becoming-noisy (headset unplug) pause, and
 *    [C.WAKE_MODE_NETWORK] wake/Wi-Fi lock handling work continuously in foreground and background.
 */
@OptIn(UnstableApi::class)
object ReveraVideoExo {
    private const val YOUTUBE_STREAM_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"
    private const val POSITION_TICK_MS = 250L

    data class VideoPlaylistEntry(
        val trackKey: String,
        val trackUri: String,
        val streams: ResolvedVideoStreams,
    )

    private val main = Handler(Looper.getMainLooper())
    private val httpFactory by lazy {
        DefaultHttpDataSource.Factory()
            .setUserAgent(YOUTUBE_STREAM_UA)
            .setAllowCrossProtocolRedirects(true)
    }
    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    private var player: ExoPlayer? = null
    private var attachedView: PlayerView? = null
    private var activeCurrentKey: String = ""
    private var tickerRunning = false

    private val positionTicker = object : Runnable {
        override fun run() {
            val p = player
            if (p == null || !tickerRunning) return
            val posMs = p.currentPosition.coerceAtLeast(0L)
            val durMs = p.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
            ReveraMusicVideoController.onPlayerTimeUpdate(posMs / 1000.0, durMs / 1000.0)
            if (ReveraMusicVideoController.active.value) {
                main.postDelayed(this, POSITION_TICK_MS)
            } else {
                tickerRunning = false
            }
        }
    }

    private fun startTickerLocked() {
        if (tickerRunning) return
        tickerRunning = true
        main.removeCallbacks(positionTicker)
        main.post(positionTicker)
    }

    private fun stopTickerLocked() {
        tickerRunning = false
        main.removeCallbacks(positionTicker)
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            main.post(block)
        }
    }

    private fun ensurePlayerMain(): ExoPlayer {
        player?.let { return it }
        val built = ExoPlayer.Builder(Graph.app)
            .setAudioAttributes(audioAttributes, !SongPlayer.relaxCallFocus)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                setWakeMode(C.WAKE_MODE_NETWORK)
                repeatMode = Player.REPEAT_MODE_OFF
                addListener(playerListener)
            }
        player = built
        attachedView?.let { pv ->
            if (pv.player !== built) pv.player = built
        }
        return built
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val entry = mediaItem?.localConfiguration?.tag as? VideoPlaylistEntry ?: return
            activeCurrentKey = entry.trackKey
            ReveraMusicVideoController.onExoMediaItemTransition(entry, reason)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val p = player ?: return
            val posMs = p.currentPosition.coerceAtLeast(0L)
            when (playbackState) {
                Player.STATE_READY -> {
                    val durSec = if (p.duration > 0L && p.duration != C.TIME_UNSET) p.duration / 1000.0 else 0.0
                    ReveraMusicVideoController.onPlayerReady(durSec)
                    ReveraMusicVideoController.onPlayerStateChanged(if (p.isPlaying) 1 else 2, posMs)
                    if (ReveraMusicVideoController.active.value) startTickerLocked()
                }
                Player.STATE_ENDED -> {
                    stopTickerLocked()
                    ReveraMusicVideoController.onPlayerStateChanged(0, posMs)
                }
                Player.STATE_BUFFERING -> {
                    ReveraMusicVideoController.onPlayerStateChanged(3, posMs)
                }
                Player.STATE_IDLE -> {
                    stopTickerLocked()
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val p = player ?: return
            if (p.playbackState == Player.STATE_READY) {
                ReveraMusicVideoController.onPlayerStateChanged(
                    if (isPlaying) 1 else 2,
                    p.currentPosition.coerceAtLeast(0L),
                )
            }
            if (isPlaying && ReveraMusicVideoController.active.value) startTickerLocked()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            val p = player ?: return
            val posMs = newPosition.positionMs.coerceAtLeast(0L)
            val durMs = p.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
            ReveraMusicVideoController.onPlayerTimeUpdate(posMs / 1000.0, durMs / 1000.0)
        }

        override fun onPlayerError(error: PlaybackException) {
            stopTickerLocked()
            ReveraMusicVideoController.onNativePlaybackError()
        }
    }

    private fun buildMediaSource(entry: VideoPlaylistEntry): MediaSource {
        val streams = entry.streams
        val primaryItem = MediaItem.Builder()
            .setUri(streams.videoUrl)
            .setMediaId(entry.trackKey)
            .setTag(entry)
            .build()
        return when {
            !streams.audioUrl.isNullOrBlank() -> {
                val prog = ProgressiveMediaSource.Factory(httpFactory)
                val audioItem = MediaItem.Builder()
                    .setUri(streams.audioUrl)
                    .setMediaId("${entry.trackKey}#audio")
                    .build()
                MergingMediaSource(
                    true,
                    prog.createMediaSource(primaryItem),
                    prog.createMediaSource(audioItem),
                )
            }
            streams.videoUrl == streams.hlsUrl || streams.videoUrl.contains(".m3u8", ignoreCase = true) -> {
                DefaultMediaSourceFactory(httpFactory).createMediaSource(primaryItem)
            }
            else -> {
                ProgressiveMediaSource.Factory(httpFactory).createMediaSource(primaryItem)
            }
        }
    }

    fun playQueue(
        current: VideoPlaylistEntry,
        upcoming: VideoPlaylistEntry? = null,
        startMs: Long = 0L,
        playWhenReady: Boolean = true,
    ) = runOnMain {
        val p = ensurePlayerMain()
        activeCurrentKey = current.trackKey
        val sources = ArrayList<MediaSource>(2).apply {
            add(buildMediaSource(current))
            if (upcoming != null && upcoming.trackKey != current.trackKey) {
                add(buildMediaSource(upcoming))
            }
        }
        p.setMediaSources(sources, 0, startMs.coerceAtLeast(0L))
        p.playWhenReady = playWhenReady
        p.prepare()
        startTickerLocked()
    }

    /**
     * Pre-arms [upcoming] at playlist index `current + 1` on the running [ExoPlayer] so the next
     * track starts seamlessly at track end without re-creating the player or waiting on extraction.
     */
    fun setNextEntry(expectedCurrentKey: String, upcoming: VideoPlaylistEntry?) = runOnMain {
        val p = player ?: return@runOnMain
        if (activeCurrentKey != expectedCurrentKey || p.mediaItemCount == 0) return@runOnMain
        val curIdx = p.currentMediaItemIndex.coerceAtLeast(0)
        if (upcoming == null || upcoming.trackKey == expectedCurrentKey) {
            if (p.mediaItemCount > curIdx + 1) {
                p.removeMediaItems(curIdx + 1, p.mediaItemCount)
            }
            return@runOnMain
        }
        val existingNextTag = if (curIdx + 1 < p.mediaItemCount) {
            p.getMediaItemAt(curIdx + 1).localConfiguration?.tag as? VideoPlaylistEntry
        } else null
        if (existingNextTag != null &&
            existingNextTag.trackKey == upcoming.trackKey &&
            existingNextTag.streams.videoUrl == upcoming.streams.videoUrl
        ) {
            return@runOnMain
        }
        if (p.mediaItemCount > curIdx + 1) {
            p.removeMediaItems(curIdx + 1, p.mediaItemCount)
        }
        p.addMediaSource(buildMediaSource(upcoming))
    }

    fun stepToNextPrefetched(expectedTrackKey: String): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) return false
        val p = player ?: return false
        val curIdx = p.currentMediaItemIndex
        val nextIdx = curIdx + 1
        if (nextIdx >= p.mediaItemCount) return false
        val nextTag = p.getMediaItemAt(nextIdx).localConfiguration?.tag as? VideoPlaylistEntry ?: return false
        if (nextTag.trackKey != expectedTrackKey) return false
        activeCurrentKey = nextTag.trackKey
        p.seekTo(nextIdx, 0L)
        p.playWhenReady = true
        startTickerLocked()
        return true
    }

    fun attachPlayerView(view: PlayerView) = runOnMain {
        val prev = attachedView
        if (prev != null && prev !== view) {
            prev.player = null
        }
        attachedView = view
        player?.let { p ->
            if (view.player !== p) view.player = p
        }
    }

    fun detachPlayerView(view: PlayerView) = runOnMain {
        if (attachedView === view) {
            view.player = null
            attachedView = null
        }
    }

    fun play() = runOnMain {
        val p = player ?: return@runOnMain
        p.playWhenReady = true
        p.play()
        startTickerLocked()
    }

    fun pause() = runOnMain {
        val p = player ?: return@runOnMain
        p.playWhenReady = false
        p.pause()
    }

    fun seekTo(ms: Long) = runOnMain {
        player?.seekTo(ms.coerceAtLeast(0L))
    }

    fun refreshAudioFocus() = runOnMain {
        player?.setAudioAttributes(audioAttributes, !SongPlayer.relaxCallFocus)
    }

    fun stopAndClear() = runOnMain {
        stopTickerLocked()
        activeCurrentKey = ""
        player?.let { p ->
            p.playWhenReady = false
            p.stop()
            p.clearMediaItems()
        }
    }
}
