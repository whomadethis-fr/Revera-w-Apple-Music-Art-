// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.video

import java.util.Locale

enum class MusicVideoFallbackMode(val key: String) {
    SKIP_TO_NEXT("skip"),
    AUDIO_FALLBACK("audio");

    companion object {
        fun fromKey(raw: String?): MusicVideoFallbackMode =
            entries.firstOrNull { it.key == raw } ?: SKIP_TO_NEXT
    }
}

enum class NoMvAction {
    SKIP_NEXT,
    FALLBACK_TO_AUDIO,
    STOP_QUEUE,
}

data class VideoCandidateTrack(
    val uri: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val coverUri: String = "",
    val durationMs: Long = 0L,
)

/**
 * Pure policy and CDN stream TTL helpers for Music-Video-Only Queue Mode.
 *
 * Kept Android-free so every guard, URL expiry check, and fallback decision can be tested
 * deterministically under plain JVM unit tests.
 */
object VideoQueuePolicy {
    const val DEFAULT_MIN_REMAINING_SEC = 300L
    const val MAX_CONSECUTIVE_SKIPS = 15

    private val queryExpireRegex = Regex("""(?:^|[?&])expire=([0-9]{6,15})(?:&|$)""", RegexOption.IGNORE_CASE)
    private val encodedExpireRegex = Regex("""(?:%3F|%26|&)expire(?:%3D|=)([0-9]{6,15})(?:%26|&|$)""", RegexOption.IGNORE_CASE)
    private val pathExpireRegex = Regex("""/expire/([0-9]{6,15})(?:/|$)""", RegexOption.IGNORE_CASE)

    /**
     * Parses YouTube CDN `expire=<epochSeconds>` from a resolved stream URL, or returns null
     * when no expiry parameter is present.
     */
    fun extractExpireEpochSec(url: String?): Long? {
        if (url.isNullOrBlank()) return null
        val qMatch = queryExpireRegex.find(url)
            ?: encodedExpireRegex.find(url)
            ?: pathExpireRegex.find(url)
            ?: return null
        return qMatch.groupValues[1].toLongOrNull()
    }

    /**
     * Returns true when [url] is non-blank and either carries no `expire` timestamp or still has
     * at least [minRemainingSec] remaining before expiration.
     */
    fun isStreamUrlFresh(
        url: String?,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        minRemainingSec: Long = DEFAULT_MIN_REMAINING_SEC,
    ): Boolean {
        if (url.isNullOrBlank()) return false
        val expireSec = extractExpireEpochSec(url) ?: return true
        return (expireSec - nowEpochSec) >= minRemainingSec
    }

    /**
     * Returns true when all populated URLs in a stream bundle remain fresh enough to start
     * or gaplessly queue playback without hitting a mid-playback 403/410 CDN expiration.
     */
    fun areStreamsFresh(
        videoUrl: String?,
        audioUrl: String?,
        hlsUrl: String?,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        minRemainingSec: Long = DEFAULT_MIN_REMAINING_SEC,
    ): Boolean {
        if (!isStreamUrlFresh(videoUrl, nowEpochSec, minRemainingSec)) return false
        if (!audioUrl.isNullOrBlank() && !isStreamUrlFresh(audioUrl, nowEpochSec, minRemainingSec)) return false
        if (!hlsUrl.isNullOrBlank() && !isStreamUrlFresh(hlsUrl, nowEpochSec, minRemainingSec)) return false
        return true
    }

    /**
     * Honors global Data Saver and the Music Video Wi-Fi-only preference before resolving or
     * streaming high-bandwidth video over the network.
     */
    fun isStreamingAllowed(
        dataSaverActive: Boolean,
        metered: Boolean,
        wifiOnly: Boolean,
    ): Boolean {
        if (dataSaverActive) return false
        if (wifiOnly && metered) return false
        return true
    }

    /**
     * Decides how playback should behave when no verified official Music Video exists for the track.
     */
    fun decideNoMvAction(
        queueOnlyMode: Boolean,
        fallbackMode: MusicVideoFallbackMode,
        consecutiveSkips: Int,
        hasUpcoming: Boolean,
        maxConsecutiveSkips: Int = MAX_CONSECUTIVE_SKIPS,
    ): NoMvAction {
        if (!queueOnlyMode) return NoMvAction.FALLBACK_TO_AUDIO
        if (fallbackMode == MusicVideoFallbackMode.AUDIO_FALLBACK) return NoMvAction.FALLBACK_TO_AUDIO
        if (!hasUpcoming || consecutiveSkips >= maxConsecutiveSkips) return NoMvAction.STOP_QUEUE
        return NoMvAction.SKIP_NEXT
    }

    fun fallbackDisplayKey(mode: MusicVideoFallbackMode): String = mode.key.lowercase(Locale.US)
}
