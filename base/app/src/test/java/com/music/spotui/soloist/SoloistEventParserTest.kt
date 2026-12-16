// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoloistEventParserTest {

    @Test
    fun parseStatePayloadHandlesRichNestedFieldsAndFallbacks() {
        val payload = JSONObject()
            .put("status", "playing")
            .put("is_active", true)
            .put("progress_ms", 42_500L)
            .put("context", JSONObject().put("uri", "spotify:playlist:abc"))
            .put(
                "options",
                JSONObject()
                    .put("shuffle", true)
                    .put("repeat", "context"),
            )
            .put(
                "item",
                JSONObject()
                    .put("uri", "spotify:track:t1")
                    .put("title", "Backup Title")
                    .put("metadata", JSONObject().put("durationMs", 198_400L))
                    .put(
                        "album",
                        JSONObject()
                            .put("name", "Midnight")
                            .put("images", JSONArray().put(JSONObject().put("url", "https://img/1.jpg"))),
                    )
                    .put(
                        "artists",
                        JSONArray()
                            .put(JSONObject().put("name", "Artist One"))
                            .put("Artist Two"),
                    ),
            )
            .put(
                "queue",
                JSONArray()
                    .put(JSONObject().put("uri", "spotify:track:t2"))
                    .put("spotify:track:t3")
                    .put("ignored-non-spotify"),
            )

        val parsed = SoloistEventParser.parseStatePayload(payload)
        assertEquals("spotify:track:t1", parsed.item.uri)
        assertEquals("Backup Title", parsed.item.title)
        assertEquals("Midnight", parsed.item.albumName)
        assertEquals("https://img/1.jpg", parsed.item.coverUrl)
        assertEquals("Artist One, Artist Two", parsed.item.artists)
        assertEquals(198_400L, parsed.item.durationMs)
        assertEquals("playing", parsed.rawStatus)
        assertTrue(parsed.hasIsActive)
        assertTrue(parsed.isActive)
        assertEquals("spotify:playlist:abc", parsed.contextUri)
        assertEquals(listOf("spotify:track:t2", "spotify:track:t3"), parsed.nextUris)
        assertEquals(42_500L, parsed.positionMs)
        assertEquals(true, parsed.shuffle)
        assertEquals("context", parsed.repeat)
    }

    @Test
    fun parseDurationAndQueueHandleMissingOptionalFieldsGracefully() {
        val empty = JSONObject().put("type", "queue_changed")
        assertNull(SoloistEventParser.parseNextUris(empty))
        assertNull(SoloistEventParser.parseContextUri(empty))
        assertNull(SoloistEventParser.parsePositionMs(empty))
        assertNull(SoloistEventParser.parseDurationMs(empty))

        val zeroDuration = JSONObject()
            .put("duration", 0L)
            .put("item", JSONObject().put("duration_ms", -10L))
        assertNull(SoloistEventParser.parseDurationMs(zeroDuration))
    }

    @Test
    fun trackChangedRejectsStaleTargetInsidePendingWindowOnly() {
        val target = "spotify:track:newTarget"
        val stale = "spotify:track:oldTrack"
        val until = 10_000L

        assertFalse(SoloistEventParser.shouldAcceptTrackChanged(stale, target, until, nowWallMs = 9_500L))
        assertTrue(SoloistEventParser.shouldAcceptTrackChanged(target, target, until, nowWallMs = 9_500L))
        // After expiry window, any incoming track_changed must be accepted
        assertTrue(SoloistEventParser.shouldAcceptTrackChanged(stale, target, until, nowWallMs = 10_000L))
        assertTrue(SoloistEventParser.shouldAcceptTrackChanged(stale, expectedTargetUri = null, until, nowWallMs = 9_500L))
    }

    @Test
    fun doubleStepPreviousDetectsBufferedDecoderRestartNearZero() {
        val track = "spotify:track:cur"
        assertTrue(
            SoloistEventParser.shouldDoubleStepPrevious(
                forcePreviousTrack = true,
                trackBefore = track,
                decoderPosBeforeMs = 3_200L, // pulse.c buffered ahead even though audible <= 3s
                currentTrackUri = track,
                currentDecoderPosMs = 120L,
                playGenBefore = 4,
                currentPlayGen = 4,
            ),
        )
        // Already switched to previous track -> do not double-skip
        assertFalse(
            SoloistEventParser.shouldDoubleStepPrevious(
                forcePreviousTrack = true,
                trackBefore = track,
                decoderPosBeforeMs = 3_200L,
                currentTrackUri = "spotify:track:prev",
                currentDecoderPosMs = 120L,
                playGenBefore = 4,
                currentPlayGen = 4,
            ),
        )
        // User did not ask to go back a track (>3s audible restart) -> never double-skip
        assertFalse(
            SoloistEventParser.shouldDoubleStepPrevious(
                forcePreviousTrack = false,
                trackBefore = track,
                decoderPosBeforeMs = 5_000L,
                currentTrackUri = track,
                currentDecoderPosMs = 50L,
                playGenBefore = 4,
                currentPlayGen = 4,
            ),
        )
        // New play request happened concurrently -> abort stale double-skip
        assertFalse(
            SoloistEventParser.shouldDoubleStepPrevious(
                forcePreviousTrack = true,
                trackBefore = track,
                decoderPosBeforeMs = 3_200L,
                currentTrackUri = track,
                currentDecoderPosMs = 120L,
                playGenBefore = 4,
                currentPlayGen = 5,
            ),
        )
    }

    @Test
    fun healthPolicyCircuitBreakerEnforcesExactThresholds() {
        assertFalse(SoloistHealthPolicy.shouldTripOnFailures(0))
        assertFalse(SoloistHealthPolicy.shouldTripOnFailures(1))
        assertTrue(SoloistHealthPolicy.shouldTripOnFailures(SoloistHealthPolicy.MAX_CONSECUTIVE_FAILURES))

        assertFalse(SoloistHealthPolicy.shouldTripOnCrashExhaustion(crashes = 3, wasPlayingOrActive = true))
        assertFalse(SoloistHealthPolicy.shouldTripOnCrashExhaustion(crashes = 4, wasPlayingOrActive = false))
        assertTrue(SoloistHealthPolicy.shouldTripOnCrashExhaustion(crashes = 4, wasPlayingOrActive = true))
        assertEquals(90_000L, SoloistHealthPolicy.COOLDOWN_MS)
    }
}
