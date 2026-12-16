// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Pure-Kotlin, framework-free hardware clock anchor and duration resolver for Soloist playback.
 *
 * Isolating clock prediction, DAC-frame delta math, drift smoothing, pause locking, and per-URI
 * duration caching away from Android framework singletons makes all seekbar and lyrics timing
 * deterministic and unit-testable on the JVM.
 */
class SoloistClockModel {
    private val lock = Any()
    private val knownDurationByUri = ConcurrentHashMap<String, Long>()

    private var anchorAudibleMs: Long = 0L
    private var anchorHeadFrames: Long = 0L
    private var anchorWallMs: Long = 0L
    private var anchorRateHz: Int = 0
    private var anchorTrackUri: String? = null
    private var anchorDurationMs: Long = 0L
    private var hasClockAnchor: Boolean = false

    @Volatile var lastSeekWallMs: Long = 0L
        private set
    @Volatile var lastSeekTargetMs: Long = 0L
        private set

    fun knownDuration(trackUri: String?): Long? =
        trackUri?.takeIf { it.isNotBlank() }?.let { knownDurationByUri[it] }

    fun reset() = synchronized(lock) {
        hasClockAnchor = false
        anchorAudibleMs = 0L
        anchorHeadFrames = 0L
        anchorWallMs = 0L
        anchorRateHz = 0
        anchorTrackUri = null
        anchorDurationMs = 0L
    }

    fun clearAll() {
        knownDurationByUri.clear()
        lastSeekWallMs = 0L
        lastSeekTargetMs = 0L
        reset()
    }

    fun syncKnownDuration(trackUri: String, durationMs: Long) {
        if (trackUri.isBlank() || durationMs <= 0L) return
        if (knownDurationByUri.size > MAX_KNOWN_DURATIONS) knownDurationByUri.clear()
        knownDurationByUri[trackUri] = durationMs
        synchronized(lock) {
            if (anchorTrackUri == null || anchorTrackUri == trackUri) {
                anchorDurationMs = durationMs
            }
        }
    }

    fun anchorFromDecoder(
        decoderPosMs: Long,
        durationMs: Long? = null,
        trackUri: String? = null,
        forceSnap: Boolean = false,
        subtractBufferLag: Boolean = true,
        nowWallMs: Long,
        headFrames: Long,
        sampleRateHz: Int,
        playingNow: Boolean,
        autoBufferLagMs: Long,
        speed: Float,
        repeatActive: Boolean = false,
    ) {
        val recentSeek = (nowWallMs - lastSeekWallMs) < RECENT_SEEK_SUPPRESS_LAG_MS
        val lag = if (subtractBufferLag && playingNow && !recentSeek) autoBufferLagMs.coerceAtLeast(0L) else 0L
        val rawTarget = (decoderPosMs - lag).coerceAtLeast(0L)
        synchronized(lock) {
            if (!trackUri.isNullOrBlank() && durationMs != null && durationMs > 0L) {
                if (knownDurationByUri.size > MAX_KNOWN_DURATIONS) knownDurationByUri.clear()
                knownDurationByUri[trackUri] = durationMs
            }
            val knownDur = trackUri?.let { knownDurationByUri[it] } ?: 0L
            val sameTrack = trackUri != null && trackUri == anchorTrackUri
            if (!sameTrack) {
                anchorDurationMs = durationMs?.takeIf { it > 0L } ?: knownDur
            } else {
                val resolved = durationMs?.takeIf { it > 0L } ?: knownDur
                if (resolved > 0L) anchorDurationMs = resolved
            }

            // While paused on the same track with an existing anchor (and not a seek/forced snap),
            // preserve the exact heard pause timestamp so decoder lookahead never jumps the seekbar.
            if (!forceSnap && hasClockAnchor && sameTrack && !playingNow) {
                if (anchorDurationMs > 0L) {
                    anchorAudibleMs = anchorAudibleMs.coerceAtMost(anchorDurationMs)
                }
                return
            }

            val dur = anchorDurationMs
            val canWrapRepeat = repeatActive && sameTrack && dur > 1_000L
            val rawPredicted = if (!forceSnap && hasClockAnchor && sameTrack && playingNow) {
                predictUnclampedMsLocked(nowWallMs, headFrames, sampleRateHz, playingNow = true, speed = speed)
            } else {
                0L
            }
            val predicted = if (canWrapRepeat && rawPredicted > dur) rawPredicted % dur else rawPredicted.coerceAtMost(dur.takeIf { it > 0L } ?: Long.MAX_VALUE)

            val targetAudible = when {
                canWrapRepeat && rawTarget > dur -> rawTarget % dur
                else -> rawTarget
            }

            val nextAudible = if (!forceSnap && hasClockAnchor && sameTrack && playingNow) {
                when {
                    // Hardware frames already carried us across end of repeated song while decoder report
                    // is still pinned near the end of pass 1 (including crossfade overlap or large buffer lag):
                    // keep the wrapped hardware clock advancing smoothly.
                    canWrapRepeat && rawPredicted > dur + 250L && (decoderPosMs >= (dur - 4_000L).coerceAtLeast(0L) || rawTarget >= (dur - 6_000L).coerceAtLeast(0L)) && rawTarget <= dur -> {
                        predicted
                    }
                    // Decoder wrapped cleanly back to pass 2 while our anchor is still near the tail: snap immediately.
                    canWrapRepeat && decoderPosMs < dur / 3L && rawPredicted > (dur * 3L) / 4L -> {
                        targetAudible
                    }
                    else -> {
                        val drift = targetAudible - predicted
                        val absDrift = abs(drift)
                        when {
                            absDrift < DRIFT_HOLD_MS -> predicted
                            absDrift <= DRIFT_SMOOTH_MAX_MS -> (predicted + (drift * DRIFT_SMOOTH_ALPHA).toLong()).coerceAtLeast(0L)
                            else -> targetAudible
                        }
                    }
                }
            } else {
                targetAudible
            }

            anchorAudibleMs = if (dur > 0L) nextAudible.coerceAtMost(dur) else nextAudible
            anchorHeadFrames = headFrames
            anchorWallMs = nowWallMs
            anchorRateHz = sampleRateHz
            anchorTrackUri = trackUri
            hasClockAnchor = true
        }
    }

    fun onSeek(
        targetMs: Long,
        trackUri: String?,
        stateDurationMs: Long,
        nowWallMs: Long,
        headFrames: Long,
        sampleRateHz: Int,
    ): Long {
        val target = targetMs.coerceAtLeast(0L)
        lastSeekWallMs = nowWallMs
        lastSeekTargetMs = target
        synchronized(lock) {
            anchorTrackUri = trackUri
            anchorDurationMs = trackUri?.let { knownDurationByUri[it] } ?: stateDurationMs.coerceAtLeast(0L)
            anchorAudibleMs = if (anchorDurationMs > 0L) target.coerceAtMost(anchorDurationMs) else target
            anchorHeadFrames = headFrames
            anchorWallMs = nowWallMs
            anchorRateHz = sampleRateHz
            hasClockAnchor = true
            return anchorAudibleMs
        }
    }

    fun onPauseCaptured(
        fallbackDecoderPosMs: Long,
        aheadMs: Int,
        nowWallMs: Long,
        headFrames: Long,
        sampleRateHz: Int,
        playingNow: Boolean,
        speed: Float,
    ): Long {
        val heardMs = synchronized(lock) {
            if (hasClockAnchor) {
                anchorAudibleMs = predictAudibleMsLocked(nowWallMs, headFrames, sampleRateHz, playingNow = playingNow, speed = speed)
                anchorHeadFrames = headFrames
                anchorWallMs = nowWallMs
                anchorAudibleMs
            } else {
                -1L
            }
        }
        return heardMs.takeIf { it >= 0L }
            ?: fallbackDecoderPosMs.takeIf { it > 0L }?.let { (it - aheadMs).coerceAtLeast(0L) }
            ?: -1L
    }

    fun onAudioFlushed(
        nowWallMs: Long,
        sampleRateHz: Int,
        playingNow: Boolean,
        speed: Float,
        repeatActive: Boolean = false,
    ) = synchronized(lock) {
        if (hasClockAnchor) {
            val recentSeek = (nowWallMs - lastSeekWallMs) < RECENT_SEEK_FLUSH_WINDOW_MS
            anchorAudibleMs = if (recentSeek) {
                if (anchorDurationMs > 0L) lastSeekTargetMs.coerceAtMost(anchorDurationMs) else lastSeekTargetMs
            } else {
                predictAudibleMsLocked(nowWallMs, headFrames = 0L, sampleRateHz = sampleRateHz, playingNow = playingNow, speed = speed, repeatActive = repeatActive)
            }
            anchorHeadFrames = 0L
            anchorWallMs = nowWallMs
            anchorRateHz = sampleRateHz
        }
    }

    fun rebase(
        nowWallMs: Long,
        headFrames: Long,
        sampleRateHz: Int,
        playingNow: Boolean,
        speed: Float,
        repeatActive: Boolean = false,
    ) = synchronized(lock) {
        if (hasClockAnchor) {
            anchorAudibleMs = predictAudibleMsLocked(nowWallMs, headFrames, sampleRateHz, playingNow, speed, repeatActive = repeatActive)
            anchorHeadFrames = headFrames
            anchorWallMs = nowWallMs
            anchorRateHz = sampleRateHz
        }
    }

    fun audiblePositionMs(
        fallbackRawMs: Long,
        currentUri: String?,
        stateDurationMs: Long,
        nowWallMs: Long,
        headFrames: Long,
        sampleRateHz: Int,
        playingNow: Boolean,
        autoBufferLagMs: Long,
        speed: Float,
        repeatActive: Boolean = false,
    ): Long = synchronized(lock) {
        if (!hasClockAnchor || (currentUri != null && anchorTrackUri != null && currentUri != anchorTrackUri)) {
            val lag = if (playingNow) autoBufferLagMs.coerceAtLeast(0L) else 0L
            val knownDur = currentUri?.let { knownDurationByUri[it] } ?: 0L
            anchorDurationMs = stateDurationMs.takeIf { it > 0L } ?: knownDur
            val base = (fallbackRawMs - lag).coerceAtLeast(0L)
            anchorAudibleMs = when {
                anchorDurationMs <= 0L -> base
                repeatActive && base > anchorDurationMs -> base % anchorDurationMs
                else -> base.coerceAtMost(anchorDurationMs)
            }
            anchorHeadFrames = headFrames
            anchorWallMs = nowWallMs
            anchorRateHz = sampleRateHz
            anchorTrackUri = currentUri
            hasClockAnchor = true
        }
        return predictAudibleMsLocked(nowWallMs, headFrames, sampleRateHz, playingNow, speed, repeatActive)
    }

    fun currentDurationMs(): Long = synchronized(lock) { anchorDurationMs }

    fun currentAnchorTrackUri(): String? = synchronized(lock) { anchorTrackUri }

    private fun predictUnclampedMsLocked(
        nowWallMs: Long,
        headFrames: Long,
        sampleRateHz: Int,
        playingNow: Boolean,
        speed: Float,
    ): Long {
        if (!hasClockAnchor) return 0L
        return if (!playingNow) {
            anchorAudibleMs
        } else {
            val rate = anchorRateHz
            val deltaMs = if (rate > 0 && sampleRateHz == rate) {
                val deltaFrames = headFrames - anchorHeadFrames
                if (deltaFrames >= 0L) {
                    (deltaFrames * 1000L) / rate
                } else {
                    val spd = speed.coerceIn(0.5f, 2f)
                    ((nowWallMs - anchorWallMs).coerceAtLeast(0L) * spd).toLong()
                }
            } else {
                val spd = speed.coerceIn(0.5f, 2f)
                ((nowWallMs - anchorWallMs).coerceAtLeast(0L) * spd).toLong()
            }
            (anchorAudibleMs + deltaMs).coerceAtLeast(0L)
        }
    }

    private fun predictAudibleMsLocked(
        nowWallMs: Long,
        headFrames: Long,
        sampleRateHz: Int,
        playingNow: Boolean,
        speed: Float,
        repeatActive: Boolean = false,
    ): Long {
        val raw = predictUnclampedMsLocked(nowWallMs, headFrames, sampleRateHz, playingNow, speed)
        val dur = anchorDurationMs
        return when {
            dur <= 0L -> raw
            repeatActive && playingNow && raw > dur -> raw % dur
            else -> raw.coerceAtMost(dur)
        }
    }

    companion object {
        const val MAX_KNOWN_DURATIONS = 256
        const val RECENT_SEEK_SUPPRESS_LAG_MS = 900L
        const val RECENT_SEEK_FLUSH_WINDOW_MS = 1_500L
        const val DRIFT_HOLD_MS = 55L
        const val DRIFT_SMOOTH_MAX_MS = 420L
        const val DRIFT_SMOOTH_ALPHA = 0.35

        /**
         * Resolves authoritative track duration for UI seekbar rendering so a prior song's duration
         * is never retained after switching tracks and catalog metadata wins over stale deltas > 3s.
         */
        fun resolveUiDurationMs(
            trackChanged: Boolean,
            reportedDurationMs: Long,
            metaDurationMs: Long?,
            currentDurationMs: Long,
        ): Long = when {
            metaDurationMs != null && (reportedDurationMs <= 0L || abs(reportedDurationMs - metaDurationMs) > 3_000L) -> metaDurationMs
            reportedDurationMs > 0L -> reportedDurationMs
            metaDurationMs != null -> metaDurationMs
            trackChanged -> 0L
            else -> currentDurationMs
        }

        fun adjustLyricsPositionMs(
            soloistActive: Boolean,
            audibleMs: Long,
            rawMs: Long,
            outputLagMs: Long,
            userOffsetMs: Long,
        ): Long = if (soloistActive) {
            (audibleMs + userOffsetMs).coerceAtLeast(0L)
        } else {
            (rawMs - outputLagMs + userOffsetMs).coerceAtLeast(0L)
        }
    }
}
