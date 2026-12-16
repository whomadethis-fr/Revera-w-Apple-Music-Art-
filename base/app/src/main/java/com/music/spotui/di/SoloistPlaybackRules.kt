// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.di

/**
 * Pure playback, album-order crossfade, and skip-confirmation policy rules shared between
 * [SongPlayer] and Soloist JVM unit tests.
 */
object SoloistPlaybackRules {
    const val ALBUM_PREFIX = "spotify:album:"
    const val PREVIOUS_STEP_BACK_THRESHOLD_MS = 3_000L

    fun isInOrderAlbumPlaying(contextUri: String, shuffleOn: Boolean): Boolean =
        contextUri.startsWith(ALBUM_PREFIX) && !shuffleOn

    fun effectiveCrossfadeSeconds(baseSeconds: Int, contextUri: String, shuffleOn: Boolean): Int =
        if (isInOrderAlbumPlaying(contextUri, shuffleOn)) 0 else baseSeconds

    fun effectiveAutoMixEnabled(autoMixOn: Boolean, contextUri: String, shuffleOn: Boolean): Boolean =
        autoMixOn && !isInOrderAlbumPlaying(contextUri, shuffleOn)

    fun shouldStepBackTrack(allowRestart: Boolean, currentPositionMs: Long): Boolean =
        !allowRestart || currentPositionMs <= PREVIOUS_STEP_BACK_THRESHOLD_MS

    fun shouldClearPendingSkip(
        incomingTrackId: String,
        incomingUri: String,
        confirmedTrackUri: String?,
        confirmedAtMs: Long,
        pendingTrackId: String,
        pendingItemUri: String?,
        userSelectedAtMs: Long,
        skipSentAtMs: Long,
        nowMs: Long,
        pendingUntilMs: Long,
    ): Boolean {
        val freshSoloistConfirm = confirmedTrackUri == incomingUri &&
            confirmedAtMs >= maxOf(userSelectedAtMs, skipSentAtMs)
        return incomingTrackId == pendingTrackId ||
            pendingItemUri == incomingUri ||
            freshSoloistConfirm ||
            nowMs > pendingUntilMs
    }

    fun isStaleRemoteContext(
        reportedContextUri: String?,
        userSelectedContextUri: String,
        currentTrackUri: String,
        userSelectedTrackUri: String,
        preservedContainsUri: Boolean,
        withinSelectionWindow: Boolean,
        hasQueueSession: Boolean,
        usedSingleTrackFallback: Boolean,
    ): Boolean = !reportedContextUri.isNullOrBlank() &&
        userSelectedContextUri.isNotBlank() &&
        reportedContextUri != userSelectedContextUri &&
        (currentTrackUri == userSelectedTrackUri || preservedContainsUri) &&
        (withinSelectionWindow || hasQueueSession || usedSingleTrackFallback)
}
