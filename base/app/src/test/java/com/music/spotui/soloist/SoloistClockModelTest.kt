// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoloistClockModelTest {

    @Test
    fun trackSwitchResetsPreviousSongDurationAndPausedPosition() {
        val clock = SoloistClockModel()
        val trackA = "spotify:track:songA"
        val trackB = "spotify:track:songB"

        // Track A (4:01 = 241_000 ms) plays up to 138_000 ms (2:18)
        clock.anchorFromDecoder(
            decoderPosMs = 139_200L,
            durationMs = 241_000L,
            trackUri = trackA,
            forceSnap = true,
            subtractBufferLag = true,
            nowWallMs = 10_000L,
            headFrames = 48_000L,
            sampleRateHz = 48_000,
            playingNow = true,
            autoBufferLagMs = 1_200L,
            speed = 1f,
        )
        assertEquals(138_000L, clock.audiblePositionMs(139_200L, trackA, 241_000L, 10_000L, 48_000L, 48_000, true, 1_200L, 1f))
        assertEquals(241_000L, clock.currentDurationMs())

        // Switch immediately to Track B with initially unknown duration (0L) and 0ms position:
        // must NOT retain Track A's 241s duration or 138s timestamp.
        val posB = clock.audiblePositionMs(
            fallbackRawMs = 0L,
            currentUri = trackB,
            stateDurationMs = 0L,
            nowWallMs = 10_500L,
            headFrames = 0L,
            sampleRateHz = 48_000,
            playingNow = true,
            autoBufferLagMs = 1_000L,
            speed = 1f,
        )
        assertEquals(0L, posB)
        assertEquals(trackB, clock.currentAnchorTrackUri())
        assertEquals(0L, clock.currentDurationMs())

        // Catalog metadata resolves Track B length = 185_000 ms cleanly
        clock.syncKnownDuration(trackB, 185_000L)
        assertEquals(185_000L, clock.currentDurationMs())
    }

    @Test
    fun resolveUiDurationMsNeverSticksToOldTrackOrIgnoresCatalogMeta() {
        // Track changed while engine has not reported duration yet -> resets to 0L cleanly
        assertEquals(
            0L,
            SoloistClockModel.resolveUiDurationMs(
                trackChanged = true,
                reportedDurationMs = 0L,
                metaDurationMs = null,
                currentDurationMs = 241_000L,
            ),
        )
        // Same track keeps current known duration if report is momentarily 0
        assertEquals(
            241_000L,
            SoloistClockModel.resolveUiDurationMs(
                trackChanged = false,
                reportedDurationMs = 0L,
                metaDurationMs = null,
                currentDurationMs = 241_000L,
            ),
        )
        // Authoritative catalog metadata overrides stale engine duration differing by > 3s
        assertEquals(
            180_000L,
            SoloistClockModel.resolveUiDurationMs(
                trackChanged = true,
                reportedDurationMs = 241_000L,
                metaDurationMs = 180_000L,
                currentDurationMs = 241_000L,
            ),
        )
        // Small <= 3s delta respects engine reported decoded stream length
        assertEquals(
            181_500L,
            SoloistClockModel.resolveUiDurationMs(
                trackChanged = false,
                reportedDurationMs = 181_500L,
                metaDurationMs = 180_000L,
                currentDurationMs = 241_000L,
            ),
        )
    }

    @Test
    fun pauseLocksHeardTimestampAndIgnoresDecoderLookaheadHeartbeats() {
        val clock = SoloistClockModel()
        val uri = "spotify:track:pauseTest"
        clock.anchorFromDecoder(
            decoderPosMs = 61_000L,
            durationMs = 200_000L,
            trackUri = uri,
            forceSnap = true,
            subtractBufferLag = true,
            nowWallMs = 1_000L,
            headFrames = 100_000L,
            sampleRateHz = 48_000,
            playingNow = true,
            autoBufferLagMs = 1_000L,
            speed = 1f,
        )

        // Advance 2 seconds of consumed DAC frames (96_000 frames @ 48kHz)
        val heardPause = clock.onPauseCaptured(
            fallbackDecoderPosMs = 63_200L,
            aheadMs = 1_200,
            nowWallMs = 3_000L,
            headFrames = 196_000L,
            sampleRateHz = 48_000,
            playingNow = true,
            speed = 1f,
        )
        assertEquals(62_000L, heardPause)

        // While paused, decoder heartbeat reports 64_500 ms ahead + wall time passes 5s:
        // seekbar must stay frozen at 62_000 ms.
        clock.anchorFromDecoder(
            decoderPosMs = 64_500L,
            durationMs = 200_000L,
            trackUri = uri,
            forceSnap = false,
            subtractBufferLag = true,
            nowWallMs = 8_000L,
            headFrames = 196_000L,
            sampleRateHz = 48_000,
            playingNow = false,
            autoBufferLagMs = 1_000L,
            speed = 1f,
        )
        val audibleWhilePaused = clock.audiblePositionMs(
            fallbackRawMs = 64_500L,
            currentUri = uri,
            stateDurationMs = 200_000L,
            nowWallMs = 8_000L,
            headFrames = 196_000L,
            sampleRateHz = 48_000,
            playingNow = false,
            autoBufferLagMs = 1_000L,
            speed = 1f,
        )
        assertEquals(62_000L, audibleWhilePaused)
    }

    @Test
    fun seekSnapsTargetAndPreservesThroughFlushAndLagSuppressionWindow() {
        val clock = SoloistClockModel()
        val uri = "spotify:track:seekTest"

        val snapped = clock.onSeek(
            targetMs = 95_000L,
            trackUri = uri,
            stateDurationMs = 180_000L,
            nowWallMs = 20_000L,
            headFrames = 500_000L,
            sampleRateHz = 48_000,
        )
        assertEquals(95_000L, snapped)

        // AudioTrack flush immediately after seek keeps exact seek target
        clock.onAudioFlushed(
            nowWallMs = 20_080L,
            sampleRateHz = 48_000,
            playingNow = true,
            speed = 1f,
        )
        assertEquals(
            95_000L,
            clock.audiblePositionMs(95_000L, uri, 180_000L, 20_080L, 0L, 48_000, true, 1_100L, 1f),
        )

        // Decoder report 200ms after seek still within 900ms lag-suppression window must NOT subtract 1.1s lag
        clock.anchorFromDecoder(
            decoderPosMs = 95_600L,
            durationMs = 180_000L,
            trackUri = uri,
            forceSnap = false,
            subtractBufferLag = true,
            nowWallMs = 20_200L,
            headFrames = 9_600L, // 200ms @ 48kHz -> predicted ~95_200 -> drift +400ms (smoothed)
            sampleRateHz = 48_000,
            playingNow = true,
            autoBufferLagMs = 1_100L,
            speed = 1f,
        )
        val afterSmooth = clock.audiblePositionMs(95_600L, uri, 180_000L, 20_200L, 9_600L, 48_000, true, 1_100L, 1f)
        assertTrue("Expected smoothed position >= 95_200 without lag subtraction, got $afterSmooth", afterSmooth >= 95_200L)

        // Seeking beyond duration clamps safely to durationMs
        assertEquals(
            180_000L,
            clock.onSeek(250_000L, uri, 180_000L, nowWallMs = 25_000L, headFrames = 10_000L, sampleRateHz = 48_000),
        )
    }

    @Test
    fun hardwareFramesDriftBandsAndSpeedScaledFallbackWorkAccurately() {
        val clock = SoloistClockModel()
        val uri = "spotify:track:clockDrift"
        clock.anchorFromDecoder(
            decoderPosMs = 10_000L,
            durationMs = 300_000L,
            trackUri = uri,
            forceSnap = true,
            subtractBufferLag = false,
            nowWallMs = 1_000L,
            headFrames = 0L,
            sampleRateHz = 48_000,
            playingNow = true,
            autoBufferLagMs = 0L,
            speed = 1.5f,
        )

        // Small drift (< 55ms) holds predicted DAC frame position (12_000ms)
        clock.anchorFromDecoder(
            decoderPosMs = 12_040L,
            durationMs = 300_000L,
            trackUri = uri,
            forceSnap = false,
            subtractBufferLag = false,
            nowWallMs = 3_000L,
            headFrames = 96_000L,
            sampleRateHz = 48_000,
            playingNow = true,
            autoBufferLagMs = 0L,
            speed = 1.5f,
        )
        assertEquals(
            12_000L,
            clock.audiblePositionMs(12_040L, uri, 300_000L, 3_000L, 96_000L, 48_000, true, 0L, 1.5f),
        )

        // If sample rate changes temporarily (route change -> head mismatch), wall fallback scales by 1.5x
        val fallbackScaled = clock.audiblePositionMs(
            fallbackRawMs = 12_000L,
            currentUri = uri,
            stateDurationMs = 300_000L,
            nowWallMs = 5_000L, // +2_000ms * 1.5x = +3_000ms
            headFrames = 0L,
            sampleRateHz = 44_100,
            playingNow = true,
            autoBufferLagMs = 0L,
            speed = 1.5f,
        )
        assertEquals(15_000L, fallbackScaled)

        // Lyrics timestamp applies user offset directly on top of Soloist audible clock
        assertEquals(
            14_850L,
            SoloistClockModel.adjustLyricsPositionMs(
                soloistActive = true,
                audibleMs = fallbackScaled,
                rawMs = 16_000L,
                outputLagMs = 250L,
                userOffsetMs = -150L,
            ),
        )
    }

    @Test
    fun singleTrackRepeatWrapsSeekbarSmoothlyAcrossPinnedOrUnwrappedDecoderReports() {
        val clock = SoloistClockModel()
        val uri = "spotify:track:repeatTrack"
        val dur = 111_000L

        // Anchor near end of pass 1: 110_000 ms audible (48kHz DAC frames = 0)
        clock.anchorFromDecoder(
            decoderPosMs = 110_000L,
            durationMs = dur,
            trackUri = uri,
            forceSnap = true,
            subtractBufferLag = false,
            nowWallMs = 10_000L,
            headFrames = 0L,
            sampleRateHz = 48_000,
            playingNow = true,
            autoBufferLagMs = 1_200L,
            speed = 1f,
            repeatActive = true,
        )

        // 4 seconds of audio elapse cleanly across the crossfade (110s + 4s = 114s -> 3_000ms of pass 2)
        val headAfter4s = 4L * 48_000L
        assertEquals(
            3_000L,
            clock.audiblePositionMs(111_000L, uri, dur, 14_000L, headAfter4s, 48_000, true, 1_200L, 1f, repeatActive = true),
        )

        // Decoder report pinned at end of pass 1 (111_000 ms) must NOT yank the wrapped 0:03 seekbar back to 1:51
        clock.anchorFromDecoder(
            decoderPosMs = 111_000L,
            durationMs = dur,
            trackUri = uri,
            forceSnap = false,
            subtractBufferLag = true,
            nowWallMs = 14_000L,
            headFrames = headAfter4s,
            sampleRateHz = 48_000,
            playingNow = true,
            autoBufferLagMs = 1_200L,
            speed = 1f,
            repeatActive = true,
        )
        assertEquals(
            3_000L,
            clock.audiblePositionMs(111_000L, uri, dur, 14_000L, headAfter4s, 48_000, true, 1_200L, 1f, repeatActive = true),
        )

        // Unwrapped decoder report past track end (e.g. 117_200 ms with 1_200 ms lag -> 116_000 % 111_000 = 5_000 ms)
        clock.anchorFromDecoder(
            decoderPosMs = 117_200L,
            durationMs = dur,
            trackUri = uri,
            forceSnap = false,
            subtractBufferLag = true,
            nowWallMs = 16_000L,
            headFrames = 6L * 48_000L,
            sampleRateHz = 48_000,
            playingNow = true,
            autoBufferLagMs = 1_200L,
            speed = 1f,
            repeatActive = true,
        )
        assertEquals(
            5_000L,
            clock.audiblePositionMs(117_200L, uri, dur, 16_000L, 6L * 48_000L, 48_000, true, 1_200L, 1f, repeatActive = true),
        )
    }
}
