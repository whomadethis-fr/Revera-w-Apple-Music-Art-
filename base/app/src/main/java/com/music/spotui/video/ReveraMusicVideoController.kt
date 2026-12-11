// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.video

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.media3.common.Player
import app.myspoti.engine.R
import com.music.spotui.data.DataSaver
import com.music.spotui.data.preferences.MusicVideoPref
import com.music.spotui.data.preferences.VideoQueuePref
import com.music.spotui.di.Graph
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
) {
    fun isFresh(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        VideoQueuePolicy.areStreamsFresh(videoUrl, audioUrl, hlsUrl, nowEpochSec)
}

/**
 * Mode A & Music-Video-Only Queue Mode controller for Revera's Immersive Player and background
 * Media3 ExoPlayer playback.
 *
 *  - Mode A (VideoQueuePref off): true Switch to Video at exact audio timestamp, returning to audio
 *    when switched back or when leaving the player sheet.
 *  - Queue-Only Mode (VideoQueuePref on): automatically resolves verified official music videos for
 *    each track in the active playlist/queue, pre-fetches the next 1–2 tracks, gaplessly queues
 *    the next MV onto [ReveraVideoExo], keeps playing smoothly with screen off/in background via
 *    [app.myspoti.host.android.PlaybackService], and honors [VideoQueuePref.fallbackMode] +
 *    [VideoQueuePref.wifiOnly] / [DataSaver].
 */
object ReveraMusicVideoController {
    interface PlayerCommandSink {
        fun play()
        fun pause()
        fun seekTo(ms: Long)
    }

    private data class VideoTrackRecord(
        val key: String,
        val candidate: VideoCandidateTrack,
        val match: ReveraMusicVideoMatch?,
        val streams: ResolvedVideoStreams? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var resolveJob: Job? = null
    private var streamJob: Job? = null
    private var prefetchJob: Job? = null
    @Volatile private var commandSink: PlayerCommandSink? = null
    private val streamCache = ConcurrentHashMap<String, ResolvedVideoStreams>()
    private val trackRecords = ConcurrentHashMap<String, VideoTrackRecord>()

    /** True while YouTube Music Video owns playback (Mode A or Queue-Only Mode). */
    val active = mutableStateOf(false)
    /** True while the fullscreen landscape video dialog is shown. */
    val fullscreen = mutableStateOf(false)
    /** Resolved official YouTube music video for the current track, or null if none found. */
    val currentMatch = mutableStateOf<ReveraMusicVideoMatch?>(null)
    /** Current queue track owned by Music-Video-Only Queue Mode (null in plain audio or Mode A). */
    val activeQueueTrack = mutableStateOf<VideoCandidateTrack?>(null)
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

    val queueOnlyActive: Boolean get() = VideoQueuePref.enabled && active.value

    @Volatile private var currentTrackKey: String = ""
    @Volatile private var upcomingQueueSnapshot: List<VideoCandidateTrack> = emptyList()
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
     * scrubbed UI reads while Music Video playback is active.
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

    fun attachCommandSink(sink: PlayerCommandSink) {
        commandSink = sink
    }

    fun detachCommandSink(sink: PlayerCommandSink) {
        if (commandSink === sink) commandSink = null
    }

    private fun freshCachedStreams(videoId: String): ResolvedVideoStreams? {
        val cached = streamCache[videoId] ?: return null
        if (cached.isFresh()) return cached
        streamCache.remove(videoId, cached)
        return null
    }

    private fun checkNetworkPolicy(showToast: Boolean): Boolean {
        val allowed = VideoQueuePolicy.isStreamingAllowed(
            dataSaverActive = DataSaver.active,
            metered = DataSaver.metered,
            wifiOnly = VideoQueuePref.wifiOnly,
        )
        if (!allowed && showToast) {
            val msgRes = if (DataSaver.active) R.string.data_saver_blocked else R.string.music_video_wifi_only_blocked
            Toast.makeText(Graph.app, msgRes, Toast.LENGTH_SHORT).show()
        }
        return allowed
    }

    fun onQueueModeDisabled() {
        prefetchJob?.cancel()
        activeQueueTrack.value = null
        upcomingQueueSnapshot = emptyList()
        if (active.value) {
            switchToAudio(resumePlayback = true)
        }
    }

    fun clearForDisabledSetting() {
        resolveJob?.cancel()
        streamJob?.cancel()
        prefetchJob?.cancel()
        if (active.value) switchToAudio(resumePlayback = true)
        currentTrackKey = ""
        activeQueueTrack.value = null
        upcomingQueueSnapshot = emptyList()
        currentMatch.value = null
        resolvedStreams.value = null
        resolving.value = false
        streamResolving.value = false
        useMobileWebFallback.value = false
    }

    /**
     * Mode A metadata lookup whenever the playing audio track changes.
     * In Queue-Only Mode, [playQueueTrack] owns the lifecycle so background/UI resolution never races.
     */
    fun resolveForTrack(
        trackUri: String,
        title: String,
        artist: String,
        durationMs: Long,
        isPodcastOrAd: Boolean = false,
    ) {
        if (VideoQueuePref.enabled && active.value && activeQueueTrack.value != null) {
            return
        }
        if (!MusicVideoPref.on ||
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
        resolvedStreams.value = null
        resolving.value = true
        resolveJob?.cancel()
        streamJob?.cancel()
        resolveJob = scope.launch {
            if (wasInVideoMode) {
                SongPlayer.pauseForMusicVideo()
                videoReady.value = false
                videoPositionMs.longValue = 0L
                startPositionMs.longValue = 0L
            }
            delay(120L)
            if (!checkNetworkPolicy(showToast = wasInVideoMode)) {
                resolving.value = false
                if (wasInVideoMode) switchToAudio(resumePlayback = true)
                return@launch
            }
            val match = ReveraMusicVideoResolver.resolve(trackUri, title, artist, durationMs)
            if (currentTrackKey != key) return@launch
            resolving.value = false
            currentMatch.value = match
            if (wasInVideoMode) {
                if (match != null) {
                    prepareVideoForTrackChange(durationMs)
                } else {
                    active.value = false
                    fullscreen.value = false
                    videoReady.value = false
                    resolvedStreams.value = null
                    ReveraVideoExo.stopAndClear()
                    SongPlayer.resumeFromMusicVideo(0L, resume = true)
                }
            }
        }
    }

    /**
     * Music-Video-Only Queue Mode entry point driven by [SongPlayer].
     * Resolves verified official Music Video streams for [track], switches [ReveraVideoExo]
     * seamlessly (or jumps to already-prefetched playlist index 1), syncs [SongPlayer]'s
     * notification/queue state, and prefetches the next 1–2 upcoming queue items.
     */
    fun playQueueTrack(
        track: VideoCandidateTrack,
        upcoming: List<VideoCandidateTrack>,
        startMs: Long = 0L,
        consecutiveSkips: Int = 0,
    ) {
        if (!VideoQueuePref.enabled || !MusicVideoPref.on) return
        if (!checkNetworkPolicy(showToast = true)) {
            if (VideoQueuePref.fallbackMode == MusicVideoFallbackMode.AUDIO_FALLBACK) {
                active.value = false
                fullscreen.value = false
                activeQueueTrack.value = null
                ReveraVideoExo.stopAndClear()
                SongPlayer.resumeTrackAudioFromVideoQueue(track, startMs)
            } else {
                ReveraVideoExo.pause()
                videoPlaying.value = false
                active.value = false
                SongPlayer.onVideoQueueStopped()
            }
            return
        }

        val key = ReveraMusicVideoResolver.trackKey(track.uri, track.title, track.artist)
        resolveJob?.cancel()
        streamJob?.cancel()
        prefetchJob?.cancel()

        SongPlayer.pauseForMusicVideo()

        currentTrackKey = key
        upcomingQueueSnapshot = upcoming.take(2)
        activeQueueTrack.value = track
        active.value = true
        activeVideoIndex.intValue = 0
        useMobileWebFallback.value = false
        resolvedStreams.value = null
        videoReady.value = false
        startPositionMs.longValue = startMs.coerceAtLeast(0L)
        videoDurationMs.longValue = track.durationMs.coerceAtLeast(0L)
        videoPlaying.value = true
        synchronized(clockLock) { reanchorLocked(startMs.coerceAtLeast(0L), false) }
        SongPlayer.syncVideoNotification()

        val cachedMatch = ReveraMusicVideoResolver.peekCache(key)
        if (cachedMatch != null) {
            val cachedStreams = cachedMatch.allVideoIds.firstNotNullOfOrNull(::freshCachedStreams)
            currentMatch.value = cachedMatch
            resolving.value = false
            if (cachedStreams != null && startMs == 0L && ReveraVideoExo.stepToNextPrefetched(key)) {
                resolvedStreams.value = cachedStreams
                videoReady.value = true
                recordTrack(key, track, cachedMatch, cachedStreams)
                SongPlayer.syncVideoNotification()
                prefetchUpcomingQueue(upcomingQueueSnapshot, currentTrackKey = key)
                return
            }
            recordTrack(key, track, cachedMatch, cachedStreams)
            if (cachedStreams != null) {
                startExoForResolved(key, track, cachedMatch, cachedStreams, startMs)
            } else {
                extractAndPlayQueueTrack(key, track, cachedMatch, upcoming, startMs, consecutiveSkips)
            }
            return
        }

        currentMatch.value = null
        resolving.value = true
        resolveJob = scope.launch {
            val match = ReveraMusicVideoResolver.resolve(track.uri, track.title, track.artist, track.durationMs)
            if (currentTrackKey != key || !active.value || !VideoQueuePref.enabled) return@launch
            resolving.value = false
            currentMatch.value = match
            if (match == null) {
                handleNoMusicVideoForQueueTrack(track, upcoming, startMs, consecutiveSkips)
                return@launch
            }
            recordTrack(key, track, match, null)
            extractAndPlayQueueTrack(key, track, match, upcoming, startMs, consecutiveSkips)
        }
    }

    private fun extractAndPlayQueueTrack(
        key: String,
        track: VideoCandidateTrack,
        match: ReveraMusicVideoMatch,
        upcoming: List<VideoCandidateTrack>,
        startMs: Long,
        consecutiveSkips: Int,
    ) {
        val ids = match.allVideoIds
        if (ids.isEmpty()) {
            handleNoMusicVideoForQueueTrack(track, upcoming, startMs, consecutiveSkips)
            return
        }
        streamResolving.value = true
        streamJob?.cancel()
        streamJob = scope.launch {
            var found: ResolvedVideoStreams? = null
            var foundIdx = 0
            for (idx in ids.indices) {
                val vid = ids[idx]
                val extracted = freshCachedStreams(vid) ?: withContext(Dispatchers.IO) {
                    extractStreamsForVideoId(vid)
                }?.also { streamCache[vid] = it }
                if (currentTrackKey != key || !active.value) return@launch
                if (extracted != null) {
                    found = extracted
                    foundIdx = idx
                    break
                }
            }
            streamResolving.value = false
            if (found != null) {
                activeVideoIndex.intValue = foundIdx
                startExoForResolved(key, track, match, found, startMs)
            } else {
                activeVideoIndex.intValue = 0
                useMobileWebFallback.value = true
                prefetchUpcomingQueue(upcomingQueueSnapshot, currentTrackKey = key)
            }
        }
    }

    private fun startExoForResolved(
        key: String,
        track: VideoCandidateTrack,
        match: ReveraMusicVideoMatch,
        streams: ResolvedVideoStreams,
        startMs: Long,
    ) {
        resolvedStreams.value = streams
        useMobileWebFallback.value = false
        streamResolving.value = false
        recordTrack(key, track, match, streams)
        val nextEntry = upcomingQueueSnapshot.firstOrNull()?.let { peekPrefetchedEntry(it) }
        ReveraVideoExo.playQueue(
            current = ReveraVideoExo.VideoPlaylistEntry(key, track.uri, streams),
            upcoming = nextEntry,
            startMs = startMs,
            playWhenReady = videoPlaying.value,
        )
        SongPlayer.syncVideoNotification()
        prefetchUpcomingQueue(upcomingQueueSnapshot, currentTrackKey = key)
    }

    private fun handleNoMusicVideoForQueueTrack(
        track: VideoCandidateTrack,
        upcoming: List<VideoCandidateTrack>,
        startMs: Long,
        consecutiveSkips: Int,
    ) {
        val action = VideoQueuePolicy.decideNoMvAction(
            queueOnlyMode = true,
            fallbackMode = VideoQueuePref.fallbackMode,
            consecutiveSkips = consecutiveSkips,
            hasUpcoming = upcoming.isNotEmpty(),
        )
        when (action) {
            NoMvAction.SKIP_NEXT -> {
                if (consecutiveSkips == 0) {
                    Toast.makeText(
                        Graph.app,
                        Graph.app.getString(R.string.music_video_skipping_no_mv, track.title),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                SongPlayer.advanceVideoQueueOnNoMv(track.uri, consecutiveSkips + 1)
            }
            NoMvAction.FALLBACK_TO_AUDIO -> {
                ReveraVideoExo.stopAndClear()
                active.value = false
                fullscreen.value = false
                videoReady.value = false
                resolvedStreams.value = null
                activeQueueTrack.value = null
                SongPlayer.resumeTrackAudioFromVideoQueue(track, startMs)
            }
            NoMvAction.STOP_QUEUE -> {
                ReveraVideoExo.stopAndClear()
                active.value = false
                fullscreen.value = false
                videoPlaying.value = false
                videoReady.value = false
                resolvedStreams.value = null
                activeQueueTrack.value = null
                Toast.makeText(Graph.app, R.string.music_video_no_mv_stopped, Toast.LENGTH_LONG).show()
                SongPlayer.onVideoQueueStopped()
            }
        }
    }

    /**
     * Prefetches official Music Video resolution + fresh CDN streams for the next 1–2 upcoming
     * queue items in [upcoming], and arms index 1 onto [ReveraVideoExo] for gapless auto-advance.
     */
    fun prefetchUpcomingQueue(
        upcoming: List<VideoCandidateTrack>,
        currentTrackKey: String = this.currentTrackKey,
    ) {
        val bounded = upcoming.take(2)
        upcomingQueueSnapshot = bounded
        if (!VideoQueuePref.enabled || !MusicVideoPref.on || bounded.isEmpty()) return
        if (!checkNetworkPolicy(showToast = false)) return

        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            for ((index, candidate) in bounded.withIndex()) {
                if (!VideoQueuePref.enabled || !active.value || this@ReveraMusicVideoController.currentTrackKey != currentTrackKey) {
                    return@launch
                }
                if (candidate.title.isBlank()) continue
                val key = ReveraMusicVideoResolver.trackKey(candidate.uri, candidate.title, candidate.artist)
                val match = ReveraMusicVideoResolver.peekCache(key)
                    ?: ReveraMusicVideoResolver.resolve(candidate.uri, candidate.title, candidate.artist, candidate.durationMs)
                if (match == null) {
                    recordTrack(key, candidate, null, null)
                    continue
                }
                val streams = match.allVideoIds.firstNotNullOfOrNull(::freshCachedStreams)
                    ?: match.allVideoIds.firstNotNullOfOrNull { vid ->
                        withContext(Dispatchers.IO) { extractStreamsForVideoId(vid) }?.also { streamCache[vid] = it }
                    }
                recordTrack(key, candidate, match, streams)
                if (index == 0 && streams != null &&
                    VideoQueuePref.enabled &&
                    active.value &&
                    this@ReveraMusicVideoController.currentTrackKey == currentTrackKey
                ) {
                    ReveraVideoExo.setNextEntry(
                        expectedCurrentKey = currentTrackKey,
                        upcoming = ReveraVideoExo.VideoPlaylistEntry(key, candidate.uri, streams),
                    )
                }
            }
        }
    }

    private fun peekPrefetchedEntry(candidate: VideoCandidateTrack): ReveraVideoExo.VideoPlaylistEntry? {
        val key = ReveraMusicVideoResolver.trackKey(candidate.uri, candidate.title, candidate.artist)
        val rec = trackRecords[key]
        val match = rec?.match ?: ReveraMusicVideoResolver.peekCache(key) ?: return null
        val streams = rec?.streams?.takeIf { it.isFresh() }
            ?: match.allVideoIds.firstNotNullOfOrNull(::freshCachedStreams)
            ?: return null
        return ReveraVideoExo.VideoPlaylistEntry(key, candidate.uri, streams)
    }

    private fun recordTrack(
        key: String,
        candidate: VideoCandidateTrack,
        match: ReveraMusicVideoMatch?,
        streams: ResolvedVideoStreams?,
    ) {
        if (trackRecords.size > 200) trackRecords.clear()
        trackRecords[key] = VideoTrackRecord(key, candidate, match, streams)
    }

    private fun prepareVideoForTrackChange(fallbackDurationMs: Long) {
        SongPlayer.pauseForMusicVideo()
        activeVideoIndex.intValue = 0
        useMobileWebFallback.value = false
        resolvedStreams.value = null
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
        if (!checkNetworkPolicy(showToast = true)) return
        val posMs = SongPlayer.getCurrentPosition().coerceAtLeast(0L)
        val durMs = SongPlayer.getDuration().coerceAtLeast(match.durationSec * 1000L)
        SongPlayer.pauseForMusicVideo()
        activeQueueTrack.value = null
        activeVideoIndex.intValue = 0
        useMobileWebFallback.value = false
        resolvedStreams.value = null
        videoReady.value = false
        startPositionMs.longValue = posMs
        videoDurationMs.longValue = durMs
        videoPlaying.value = true
        synchronized(clockLock) { reanchorLocked(posMs, false) }
        active.value = true
        SongPlayer.syncVideoNotification()
        startStreamExtraction()
    }

    /** Mode A / Video Exit: True switch from YouTube Music Video -> Audio at current timestamp. */
    fun switchToAudio(resumePlayback: Boolean = true) {
        streamJob?.cancel()
        prefetchJob?.cancel()
        streamResolving.value = false
        if (!active.value) return
        val posMs = currentPositionMs().coerceAtLeast(0L)
        val shouldResume = resumePlayback && videoPlaying.value
        val track = activeQueueTrack.value
        if (useMobileWebFallback.value) {
            commandSink?.pause()
        } else {
            ReveraVideoExo.stopAndClear()
        }
        synchronized(clockLock) {
            anchorPlaying = false
            anchorPosMs = posMs
        }
        active.value = false
        fullscreen.value = false
        videoReady.value = false
        videoPlaying.value = false
        resolvedStreams.value = null
        useMobileWebFallback.value = false
        activeQueueTrack.value = null
        if (track != null && VideoQueuePref.enabled) {
            SongPlayer.resumeTrackAudioFromVideoQueue(track, if (shouldResume) posMs else 0L)
        } else {
            SongPlayer.resumeFromMusicVideo(posMs, resume = shouldResume)
        }
    }

    fun setFullscreen(enabled: Boolean) {
        if (!active.value) {
            fullscreen.value = false
            return
        }
        fullscreen.value = enabled
    }

    fun play() {
        if (!active.value) return
        videoPlaying.value = true
        synchronized(clockLock) { reanchorLocked(predictedPositionLocked(), videoReady.value) }
        if (useMobileWebFallback.value) commandSink?.play() else ReveraVideoExo.play()
        SongPlayer.syncVideoNotification()
    }

    fun pause() {
        if (!active.value) return
        videoPlaying.value = false
        synchronized(clockLock) { reanchorLocked(predictedPositionLocked(), false) }
        if (useMobileWebFallback.value) commandSink?.pause() else ReveraVideoExo.pause()
        SongPlayer.syncVideoNotification()
    }

    fun togglePlayPause() {
        if (videoPlaying.value) pause() else play()
    }

    fun seekTo(ms: Long) {
        if (!active.value) return
        val clamped = ms.coerceAtLeast(0L)
        startPositionMs.longValue = clamped
        synchronized(clockLock) { reanchorLocked(clamped, videoPlaying.value && videoReady.value) }
        if (useMobileWebFallback.value) commandSink?.seekTo(clamped) else ReveraVideoExo.seekTo(clamped)
        SongPlayer.syncVideoNotification()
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
        freshCachedStreams(firstId)?.let { cached ->
            resolvedStreams.value = cached
            useMobileWebFallback.value = false
            streamResolving.value = false
            ReveraVideoExo.playQueue(
                current = ReveraVideoExo.VideoPlaylistEntry(currentTrackKey, match.trackKey, cached),
                upcoming = null,
                startMs = startPositionMs.longValue,
                playWhenReady = videoPlaying.value,
            )
            return
        }
        resolvedStreams.value = null
        useMobileWebFallback.value = false
        streamResolving.value = true
        val targetKey = currentTrackKey
        streamJob?.cancel()
        streamJob = scope.launch {
            var found: ResolvedVideoStreams? = null
            var foundIdx = startIdx
            for (idx in startIdx until ids.size) {
                val vid = ids[idx]
                val extracted = freshCachedStreams(vid) ?: withContext(Dispatchers.IO) {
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
                resolvedStreams.value = found
                ReveraVideoExo.playQueue(
                    current = ReveraVideoExo.VideoPlaylistEntry(targetKey, match.trackKey, found),
                    upcoming = null,
                    startMs = startPositionMs.longValue,
                    playWhenReady = videoPlaying.value,
                )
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

    internal fun onExoMediaItemTransition(entry: ReveraVideoExo.VideoPlaylistEntry, reason: Int) {
        if (!active.value || !VideoQueuePref.enabled) return
        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) return
        if (entry.trackKey == currentTrackKey) return
        val record = trackRecords[entry.trackKey]
        currentTrackKey = entry.trackKey
        activeQueueTrack.value = record?.candidate
        currentMatch.value = record?.match
        resolvedStreams.value = entry.streams
        activeVideoIndex.intValue = 0
        useMobileWebFallback.value = false
        videoReady.value = true
        videoPlaying.value = true
        startPositionMs.longValue = 0L
        videoDurationMs.longValue = record?.candidate?.durationMs ?: 0L
        synchronized(clockLock) { reanchorLocked(0L, true) }
        SongPlayer.onVideoQueueAutoAdvanced(entry.trackUri)
    }

    internal fun onPlayerReady(durationSec: Double) {
        videoReady.value = true
        if (durationSec > 1.0) {
            videoDurationMs.longValue = (durationSec * 1000.0).toLong()
        }
        SongPlayer.syncVideoNotification()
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
                SongPlayer.syncVideoNotification()
            }
            2 -> { // PAUSED
                videoPlaying.value = false
                synchronized(clockLock) { reanchorLocked(actualPosMs ?: predictedPositionLocked(), false) }
                SongPlayer.syncVideoNotification()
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
            resolvedStreams.value = null
            activeVideoIndex.intValue = nextIndex
            startStreamExtraction()
        } else if (!useMobileWebFallback.value) {
            startPositionMs.longValue = videoPositionMs.longValue
            activeVideoIndex.intValue = 0
            resolvedStreams.value = null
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
