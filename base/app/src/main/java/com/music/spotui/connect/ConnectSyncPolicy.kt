// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.connect

/**
 * Pure policies governing Spotify Connect sync, anti-hijack auto-pull guarding, and leading-edge
 * Connect volume pacing.
 */
object ConnectSyncPolicy {
    const val AUTO_PULL_COOLDOWN_MS = 60_000L
    const val VOLUME_MIN_DISPATCH_GAP_MS = 45L
    const val VOLUME_HOLD_AFTER_SEND_MS = 2_500L

    /**
     * True only when another Spotify Connect device hijacked an active local session on this phone
     * without being picked here. Never returns true when this phone is idle (e.g. just opened while
     * the user's PC or speaker is already playing Spotify), so logged-in Connect devices sync cleanly.
     */
    fun shouldAutoPullFromRefresh(
        hasRemoteActive: Boolean,
        chosenRemoteId: String?,
        hasActiveLocalSession: Boolean,
        hasLocalIntent: Boolean,
        nativeOrSoloistLocal: Boolean,
        msSinceLastAutoPull: Long,
    ): Boolean {
        if (!hasRemoteActive) return false
        if (chosenRemoteId != null) return false
        if (!nativeOrSoloistLocal) return false
        if (!hasActiveLocalSession && !hasLocalIntent) return false
        return msSinceLastAutoPull > AUTO_PULL_COOLDOWN_MS
    }

    /**
     * Delay (ms) before the next Connect volume PUT executes. Returns 0 ms on the leading edge of a
     * drag or hardware volume key press, or the remaining cooldown window within a fast gesture.
     */
    fun nextVolumeDelayMs(elapsedSinceLastSendMs: Long): Long =
        (VOLUME_MIN_DISPATCH_GAP_MS - elapsedSinceLastSendMs).coerceAtLeast(0L)
}
