// Adapted from Square (https://github.com/Lelonio/Square), GPL-3.0.
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

/**
 * Pure circuit-breaker thresholds deciding when Soloist failures or crashes should trip temporary
 * automatic fallback to the standard Web Player / native playback engine.
 */
object SoloistHealthPolicy {
    const val COOLDOWN_MS = 90_000L
    const val MAX_CONSECUTIVE_FAILURES = 2

    fun shouldTripOnFailures(failures: Int): Boolean = failures >= MAX_CONSECUTIVE_FAILURES

    fun shouldTripOnCrashExhaustion(crashes: Int, wasPlayingOrActive: Boolean): Boolean =
        crashes > 3 && wasPlayingOrActive
}
