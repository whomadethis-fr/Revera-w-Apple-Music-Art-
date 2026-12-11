// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.video

import android.os.SystemClock
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import com.music.spotui.di.SongPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Direct Media3 playable stream URLs resolved for a YouTube video via NewPipeExtractor
 * ([YouTubeSource.info]). Avoids YouTube IFrame embedding errors such as 152-4.
 */
data class ResolvedVideoStreams(
    val videoId: String,
    val videoUrl: String,
    val audioUrl: String?,
    val hlsUrl: String?,
)

/**
 * Mode A — True Switch to Video (Spotify / YouTube Music style) for Revera's Immersive Player.
 *
 * Kept separate from upstream [MusicVideoController] so both players coexist cleanly with zero
 * symbol collisions:
 *  - Song -> Video: captures exact audio timestamp, pauses Spotify/Soloist/Local audio without
 *    losing queue or context, and starts the resolved YouTube Music Video natively via ExoPlayer
 *    at that exact timestamp (with m.youtube.com/watch fallback if stream extraction fails).
 *  - Video -> Song: captures the video's current timestamp, unmounts the video player, and
 *    seeks/resumes audio at that exact timestamp.
 */
object ReveraMusicVideoController {
    interface PlayerCommandSink {
        fun play()
        fun pause()
        fun seekTo(ms: Long)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var resolveJob: Job? = null
    private var streamJob: Job? = null
    @Volatile private var commandSink: PlayerCommandSink? = null
    private val streamCache = ConcurrentHashMap<String, ResolvedVideoStreams>()

    /** True while Mode A Video is active on the Immersive Player. */
    val active = mutableStateOf(false)
    /** True while the fullscreen landscape video dialog is shown. */
    val fullscreen = mutableStateOf(false)
    /** Resolved official YouTube music video for the current track, or null if none found. */
    val currentMatch = mutableStateOf<ReveraMusicVideoMatch?>(null)
    /** True while looking up a music video for the current track. */
    val resolving = mutableStateOf(false)
    /** Resolved direct ExoPlayer streams for [activeVideoId], or null while extracting. */
    val resolvedStreams = mutableStateOf<ResolvedVideoStreams?>(null)
    /** True while resolving direct stream URLs via [YouTubeSource.info]. */
    val streamResolving = mutableStateOf(false)
    /** Current video position in ms (drives Revera's player scrubber while in Video mode). */
    val videoPositionMs = mutableLongStateOf(0L)
    /** Video duration in ms reported by the player. */
    val videoDurationMs = mutableLongStateOf(0L)
    /** True while the video is playing. */
    val videoPlaying = mutableStateOf(false)
    /** True once the video player reports ready. */
    val videoReady = mutableStateOf(false)
    /** Index inside [ReveraMusicVideoMatch.allVideoIds]; advances automatically if a candidate fails. */
    val activeVideoIndex = mutableIntStateOf(0)
    /** Falls back to mobile YouTube web watch page inside WebView if stream extraction fails. */
    val useMobileWebFallback = mutableStateOf(false)

    @Volatile private var currentTrackKey: String = ""
    /** Requested initial start timestamp in ms when opening or loading a video. */
    val startPositionMs = mutableLongStateOf(0L)

    private val clockLock = Any()
    @Volatile private var anchorPosMs = 0L
    @Volatile private var anchorWallMs = 0L
    @Volatile private var anchorPlaying = false

    private fun predictedPositionLocked(nowWallMs: Long = SystemClock.elapsedRealtime()): Long {
        if (!active.value) return videoPositionMs.longValue.coerceAtLeast(0L)
        val elapsed = if (anchorPlaying) (nowWallMs - anchorWallMs).coerceAtLeast(0L) else 0L
        val pos = (anchorPosMs + elapsed).coerceAtLeast(0L)
        val dur = videoDurationMs.longValue
        return if (dur > 0L) pos.coerceAtMost(dur) else pos
    }

    private fun reanchorLocked(
        posMs: Long,
        playingNow: Boolean,
        nowWallMs: Long = SystemClock.elapsedRealtime(),
    ) {
        val clamped = posMs.coerceAtLeast(0L)
        anchorPosMs = clamped
        anchorWallMs = nowWallMs
        anchorPlaying = playingNow
        videoPositionMs.longValue = clamped
    }

    /**
     * Smooth monotonic playback position in milliseconds for 60fps lyrics rendering and
     * scrubbed UI reads while Mode A Music Video is active.
     */
    fun currentPositionMs(): Long {
        if (!active.value) return SongPlayer.getCurrentPosition()
        synchronized(clockLock) {
            return predictedPositionLocked()
        }
    }

    /** Currently selected YouTube video ID for playback. */
    val activeVideoId: String?
        get() {
            val m = currentMatch.value ?: return null
            val ids = m.allVideoIds
            if (ids.isEmpty()) return null
            return ids[activeVideoIndex.intValue.coerceIn(0, ids.lastIndex)]
        }

    /** Forgets the resolved streams and frees the video player that was playing them. */
    private fun clearStreams() {
        resolvedStreams.value = null
        ReveraVideoExo.release()
    }

    /**
     * Publishes resolved streams and starts the shared player right away. It used to start only once
     * a screen showing the picture was composed, so a video resolved while the lyrics or the queue
     * was open, or the player was closed, never began. The picture views just attach to it.
     */
    private fun publishStreams(streams: ResolvedVideoStreams) {
        resolvedStreams.value = streams
        runCatching {
            ReveraVideoExo.obtain(com.music.spotui.di.Graph.app, streams, startPositionMs.longValue)
        }
    }

    init {
        // Another Spotify Connect device took playback: the picture here must go, not play over it.
        scope.launch {
            androidx.compose.runtime.snapshotFlow { SongPlayer.activeDevice.value != null }.collect { remote ->
                if (remote) stopForRemoteDevice()
            }
        }
    }

    /**
     * Ends video mode when a Connect device plays: the video and its player stop and the picture
     * is removed. The device carries on from the video's position, playing if the video was.
     */
    private fun stopForRemoteDevice() {
        resolveJob?.cancel()
        streamJob?.cancel()
        streamResolving.value = false
        if (!active.value) return
        val posMs = currentPositionMs().coerceAtLeast(0L)
        val wasPlaying = videoPlaying.value
        commandSink?.pause()
        synchronized(clockLock) {
            anchorPlaying = false
            anchorPosMs = posMs
        }
        active.value = false
        fullscreen.value = false
        videoReady.value = false
        videoPlaying.value = false
        clearStreams()
        useMobileWebFallback.value = false
        SongPlayer.resumeFromMusicVideo(posMs, resume = wasPlaying)
    }

    fun attachCommandSink(sink: PlayerCommandSink) {
        commandSink = sink
    }

    fun detachCommandSink(sink: PlayerCommandSink) {
        if (commandSink === sink) commandSink = null
    }

    fun clearForDisabledSetting() {
        resolveJob?.cancel()
        streamJob?.cancel()
        if (active.value) switchToAudio(resumePlayback = true)
        currentTrackKey = ""
        currentMatch.value = null
        clearStreams()
        resolving.value = false
        streamResolving.value = false
        useMobileWebFallback.value = false
    }

    /**
     * Resolves an official YouTube music video whenever the playing track changes.
     * If Video mode is already active (e.g. user pressed Next while watching a video), automatically
     * loads the new track's video from 0:00 (or switches back smoothly to Audio if unavailable).
     */
    fun resolveForTrack(
        trackUri: String,
        title: String,
        artist: String,
        durationMs: Long,
        isPodcastOrAd: Boolean = false,
    ) {
        if (!com.music.spotui.data.preferences.MusicVideoPref.on ||
            isPodcastOrAd ||
            title.isBlank() ||
            trackUri.startsWith("spotify:episode:") ||
            trackUri.startsWith("spotify:chapter:")
        ) {
            clearForDisabledSetting()
            return
        }

        val key = ReveraMusicVideoResolver.trackKey(trackUri, title, artist)
        if (key == currentTrackKey && (currentMatch.value != null || resolving.value)) return
        currentTrackKey = key

        val wasInVideoMode = active.value
        val cached = ReveraMusicVideoResolver.peekCache(key)
        if (cached != null) {
            currentMatch.value = cached
            resolving.value = false
            if (wasInVideoMode) {
                prepareVideoForTrackChange(durationMs)
            }
            return
        }

        currentMatch.value = null
        clearStreams()
        resolving.value = true
        resolveJob?.cancel()
        streamJob?.cancel()
        resolveJob = scope.launch {
            if (wasInVideoMode) {
                // Keep audio quiet while we look up the next song's music video.
                SongPlayer.pauseForMusicVideo()
                videoReady.value = false
                videoPositionMs.longValue = 0L
                startPositionMs.longValue = 0L
            }
            delay(120L)
            val match = ReveraMusicVideoResolver.resolve(trackUri, title, artist, durationMs)
            if (currentTrackKey != key) return@launch
            resolving.value = false
            currentMatch.value = match
            if (wasInVideoMode) {
                if (match != null) {
                    prepareVideoForTrackChange(durationMs)
                } else {
                    // No video available for this track — smoothly return to audio playback.
                    active.value = false
                    fullscreen.value = false
                    videoReady.value = false
                    clearStreams()
                    SongPlayer.resumeFromMusicVideo(0L, resume = true)
                }
            }
        }
    }

    private fun prepareVideoForTrackChange(fallbackDurationMs: Long) {
        SongPlayer.pauseForMusicVideo()
        activeVideoIndex.intValue = 0
        useMobileWebFallback.value = false
        clearStreams()
        videoReady.value = false
        startPositionMs.longValue = 0L
        videoDurationMs.longValue = fallbackDurationMs.coerceAtLeast(0L)
        videoPlaying.value = true
        synchronized(clockLock) { reanchorLocked(0L, false) }
        startStreamExtraction()
    }

    /** Mode A: True switch from Audio -> YouTube Music Video at exact playback timestamp. */
    fun switchToVideo() {
        val match = currentMatch.value ?: return
        if (active.value) return
        // The video plays on this phone only: never while a Connect device has playback.
        if (SongPlayer.activeDevice.value != null) return
        val posMs = SongPlayer.getCurrentPosition().coerceAtLeast(0L)
        val durMs = SongPlayer.getDuration().coerceAtLeast(match.durationSec * 1000L)
        SongPlayer.pauseForMusicVideo()
        activeVideoIndex.intValue = 0
        useMobileWebFallback.value = false
        clearStreams()
        videoReady.value = false
        startPositionMs.longValue = posMs
        videoDurationMs.longValue = durMs
        videoPlaying.value = true
        synchronized(clockLock) { reanchorLocked(posMs, false) }
        active.value = true
        startStreamExtraction()
    }

    /** Mode A: True switch from YouTube Music Video -> Audio at the video's current timestamp. */
    fun switchToAudio(resumePlayback: Boolean = true) {
        streamJob?.cancel()
        streamResolving.value = false
        if (!active.value) return
        val posMs = currentPositionMs().coerceAtLeast(0L)
        val shouldResume = resumePlayback && videoPlaying.value
        commandSink?.pause()
        synchronized(clockLock) {
            anchorPlaying = false
            anchorPosMs = posMs
        }
        active.value = false
        fullscreen.value = false
        videoReady.value = false
        videoPlaying.value = false
        clearStreams()
        useMobileWebFallback.value = false
        SongPlayer.resumeFromMusicVideo(posMs, resume = shouldResume)
    }

    fun setFullscreen(enabled: Boolean) {
        if (!active.value) {
            fullscreen.value = false
            return
        }
        if (useMobileWebFallback.value) {
            // The web page cannot be carried between hosts: the new one reopens it where we were.
            val nowMs = currentPositionMs()
            synchronized(clockLock) { reanchorLocked(nowMs, false) }
            startPositionMs.longValue = nowMs
            videoReady.value = false
        }
        // The native player lives in [ReveraVideoExo]: changing host only moves the picture, so
        // playback carries on with no rebuffering.
        fullscreen.value = enabled
    }

    fun play() {
        if (!active.value) return
        videoPlaying.value = true
        synchronized(clockLock) { reanchorLocked(predictedPositionLocked(), videoReady.value) }
        commandSink?.play()
    }

    fun pause() {
        if (!active.value) return
        videoPlaying.value = false
        synchronized(clockLock) { reanchorLocked(predictedPositionLocked(), false) }
        commandSink?.pause()
    }

    fun togglePlayPause() {
        if (videoPlaying.value) pause() else play()
    }

    fun seekTo(ms: Long) {
        if (!active.value) return
        val clamped = ms.coerceAtLeast(0L)
        startPositionMs.longValue = clamped
        synchronized(clockLock) { reanchorLocked(clamped, videoPlaying.value && videoReady.value) }
        commandSink?.seekTo(clamped)
    }

    private fun startStreamExtraction() {
        val match = currentMatch.value ?: return
        val ids = match.allVideoIds
        if (ids.isEmpty()) {
            switchToAudio(resumePlayback = true)
            return
        }
        val startIdx = activeVideoIndex.intValue.coerceIn(0, ids.lastIndex)
        val firstId = ids[startIdx]
        streamCache[firstId]?.let { cached ->
            publishStreams(cached)
            useMobileWebFallback.value = false
            streamResolving.value = false
            return
        }
        clearStreams()
        useMobileWebFallback.value = false
        streamResolving.value = true
        val targetKey = currentTrackKey
        streamJob?.cancel()
        streamJob = scope.launch {
            var found: ResolvedVideoStreams? = null
            var foundIdx = startIdx
            for (idx in startIdx until ids.size) {
                val vid = ids[idx]
                val extracted = streamCache[vid] ?: withContext(Dispatchers.IO) {
                    extractStreamsForVideoId(vid)
                }?.also { streamCache[vid] = it }
                if (currentTrackKey != targetKey || !active.value) return@launch
                if (extracted != null) {
                    found = extracted
                    foundIdx = idx
                    break
                }
            }
            streamResolving.value = false
            if (found != null) {
                activeVideoIndex.intValue = foundIdx
                publishStreams(found)
            } else {
                // Fall back to direct YouTube mobile watch page (avoids IFrame error 152-4).
                activeVideoIndex.intValue = 0
                useMobileWebFallback.value = true
            }
        }
    }

    private fun extractStreamsForVideoId(videoId: String): ResolvedVideoStreams? = runCatching {
        val info = YouTubeSource.info("https://www.youtube.com/watch?v=$videoId")
        val hls = info.hlsUrl?.takeIf { it.isNotBlank() }

        val bestAudio = info.audioStreams
            .filter { it.isUrl && it.content.isNotBlank() }
            .maxByOrNull { it.averageBitrate }
            ?.content

        val adaptiveVideo = info.videoOnlyStreams
            .filter { it.isUrl && it.content.isNotBlank() && it.height in 1..1080 }
            .maxWithOrNull(
                compareBy<org.schabi.newpipe.extractor.stream.VideoStream>(
                    {
                        val c = it.codec.orEmpty().lowercase(Locale.US)
                        when {
                            c.startsWith("avc") || c.contains("h264") -> 2
                            c.startsWith("vp9") || c.startsWith("vp09") -> 1
                            else -> 0
                        }
                    },
                    { if (it.height <= 720) it.height else 720 - (it.height - 720) / 8 },
                    { it.height },
                ),
            )
            ?.content

        if (adaptiveVideo != null && bestAudio != null) {
            return@runCatching ResolvedVideoStreams(
                videoId = videoId,
                videoUrl = adaptiveVideo,
                audioUrl = bestAudio,
                hlsUrl = hls,
            )
        }

        val muxedVideo = info.videoStreams
            .filter { !it.isVideoOnly && it.isUrl && it.content.isNotBlank() && it.height in 1..1080 }
            .maxByOrNull { it.height }
            ?.content

        if (muxedVideo != null) {
            return@runCatching ResolvedVideoStreams(
                videoId = videoId,
                videoUrl = muxedVideo,
                audioUrl = null,
                hlsUrl = hls,
            )
        }

        if (hls != null) {
            return@runCatching ResolvedVideoStreams(
                videoId = videoId,
                videoUrl = hls,
                audioUrl = null,
                hlsUrl = hls,
            )
        }
        null
    }.getOrNull()

    internal fun onPlayerReady(durationSec: Double) {
        videoReady.value = true
        if (durationSec > 1.0) {
            videoDurationMs.longValue = (durationSec * 1000.0).toLong()
        }
    }

    internal fun onPlayerStateChanged(ytState: Int, actualPosMs: Long? = null) {
        when (ytState) {
            0 -> { // ENDED
                videoPlaying.value = false
                synchronized(clockLock) { reanchorLocked(actualPosMs ?: predictedPositionLocked(), false) }
                onVideoEnded()
            }
            1 -> { // PLAYING
                videoReady.value = true
                videoPlaying.value = true
                synchronized(clockLock) { reanchorLocked(actualPosMs ?: predictedPositionLocked(), true) }
            }
            2 -> { // PAUSED
                videoPlaying.value = false
                synchronized(clockLock) { reanchorLocked(actualPosMs ?: predictedPositionLocked(), false) }
            }
            3 -> { // BUFFERING
                // Hold the monotonic lyrics clock while video buffers so words never run ahead.
                synchronized(clockLock) { reanchorLocked(actualPosMs ?: predictedPositionLocked(), false) }
            }
        }
    }

    internal fun onPlayerTimeUpdate(currentSec: Double, durationSec: Double) {
        if (durationSec > 1.0) {
            videoDurationMs.longValue = (durationSec * 1000.0).toLong()
        }
        if (currentSec >= 0.0) {
            val actualMs = (currentSec * 1000.0).toLong().coerceAtLeast(0L)
            synchronized(clockLock) {
                val predicted = predictedPositionLocked()
                if (!anchorPlaying || !videoReady.value || abs(actualMs - predicted) > 65L) {
                    reanchorLocked(actualMs, videoPlaying.value && videoReady.value)
                } else {
                    videoPositionMs.longValue = actualMs
                }
            }
        }
    }

    internal fun onNativePlaybackError() {
        val match = currentMatch.value ?: run {
            switchToAudio(resumePlayback = true)
            return
        }
        activeVideoId?.let { streamCache.remove(it) }
        val nextIndex = activeVideoIndex.intValue + 1
        if (nextIndex < match.allVideoIds.size) {
            startPositionMs.longValue = videoPositionMs.longValue
            videoReady.value = false
            clearStreams()
            activeVideoIndex.intValue = nextIndex
            startStreamExtraction()
        } else if (!useMobileWebFallback.value) {
            startPositionMs.longValue = videoPositionMs.longValue
            activeVideoIndex.intValue = 0
            clearStreams()
            videoReady.value = false
            useMobileWebFallback.value = true
        } else {
            switchToAudio(resumePlayback = true)
        }
    }

    internal fun onPlayerEmbedError(errorCode: Int) {
        val match = currentMatch.value ?: return
        // 152 / 153 / 101 / 150 / 100 / 2 / 5 = embed restricted or unavailable.
        if (errorCode == 152 || errorCode == 153 || errorCode == 101 || errorCode == 150 ||
            errorCode == 100 || errorCode == 2 || errorCode == 5
        ) {
            val nextIndex = activeVideoIndex.intValue + 1
            if (nextIndex < match.allVideoIds.size) {
                startPositionMs.longValue = videoPositionMs.longValue
                videoReady.value = false
                activeVideoIndex.intValue = nextIndex
            } else {
                // Mobile web watch fallback failed too — switch cleanly back to audio.
                switchToAudio(resumePlayback = true)
            }
        }
    }

    private fun onVideoEnded() {
        if (!active.value) return
        SongPlayer.next(by = "music video")
    }
}
