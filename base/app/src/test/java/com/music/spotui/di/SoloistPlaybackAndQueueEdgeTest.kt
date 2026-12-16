// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.di

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoloistPlaybackAndQueueEdgeTest {

    private fun albumTracks(prefix: String, count: Int): List<String> =
        (1..count).map { "spotify:track:${prefix}_$it" }

    @Test
    fun albumPlayedInOrderAlwaysDisablesCrossfadeAndAutoMix() {
        val albumCtx = "spotify:album:4sS4u"
        val playlistCtx = "spotify:playlist:myMix"
        val likedCtx = "spotify:collection:tracks"

        // Album in natural order forces 0s crossfade and suppresses AutoMix
        assertTrue(SoloistPlaybackRules.isInOrderAlbumPlaying(albumCtx, shuffleOn = false))
        assertEquals(0, SoloistPlaybackRules.effectiveCrossfadeSeconds(baseSeconds = 8, contextUri = albumCtx, shuffleOn = false))
        assertFalse(SoloistPlaybackRules.effectiveAutoMixEnabled(autoMixOn = true, contextUri = albumCtx, shuffleOn = false))

        // Shuffling the album restores user's configured crossfade and AutoMix
        assertFalse(SoloistPlaybackRules.isInOrderAlbumPlaying(albumCtx, shuffleOn = true))
        assertEquals(8, SoloistPlaybackRules.effectiveCrossfadeSeconds(baseSeconds = 8, contextUri = albumCtx, shuffleOn = true))
        assertTrue(SoloistPlaybackRules.effectiveAutoMixEnabled(autoMixOn = true, contextUri = albumCtx, shuffleOn = true))

        // Playlists and Liked Songs preserve crossfade/AutoMix even when not shuffled
        assertFalse(SoloistPlaybackRules.isInOrderAlbumPlaying(playlistCtx, shuffleOn = false))
        assertEquals(8, SoloistPlaybackRules.effectiveCrossfadeSeconds(baseSeconds = 8, contextUri = playlistCtx, shuffleOn = false))
        assertTrue(SoloistPlaybackRules.effectiveAutoMixEnabled(autoMixOn = true, contextUri = playlistCtx, shuffleOn = false))
        assertEquals(6, SoloistPlaybackRules.effectiveCrossfadeSeconds(baseSeconds = 6, contextUri = likedCtx, shuffleOn = false))
    }

    @Test
    fun switchingFromAlbumToPlaylistKeepsNextInsidePlaylistWithoutAlbumBounceBack() {
        val album = albumTracks("alb", 10)
        val playlist = albumTracks("pl", 8)
        val controller = SoloistQueueController()

        val albSnap = controller.start("spotify:album:alb1", album[0], album, shuffle = false)
        assertEquals(album[1], albSnap.upcomingUris.first())

        // User navigates to a playlist and taps track 3 -> playlist owns queue; Next must stay in playlist
        val plSnap = controller.selectOrSwitch("spotify:playlist:pl1", playlist[2], playlist, shuffle = false)
        assertEquals("spotify:playlist:pl1", plSnap.contextUri)
        assertEquals(playlist[2], plSnap.currentUri)
        assertEquals(playlist[3], plSnap.upcomingUris.first())
        assertEquals(playlist[3], controller.skipForward())
        assertFalse(controller.containsUri(album[1]))

        // If backend briefly emits stale album context while playlist track is settling, rule marks it stale
        assertTrue(
            SoloistPlaybackRules.isStaleRemoteContext(
                reportedContextUri = "spotify:album:alb1",
                userSelectedContextUri = "spotify:playlist:pl1",
                currentTrackUri = playlist[2],
                userSelectedTrackUri = playlist[2],
                preservedContainsUri = true,
                withinSelectionWindow = true,
                hasQueueSession = controller.hasSession(),
                usedSingleTrackFallback = false,
            ),
        )
    }

    @Test
    fun repeatModesAndPreviousThresholdsBehaveConsistentlyAcrossNaturalEndAndManualSkips() {
        val list = albumTracks("rep", 3)
        val controller = SoloistQueueController()
        controller.start("spotify:album:rep1", list[0], list, shuffle = false)

        // Repeat track holds on naturalEnd = true, advances on manual Next (naturalEnd = false)
        assertEquals(list[0], controller.skipForward(repeatMode = SoloistQueueController.REPEAT_TRACK, naturalEnd = true))
        assertEquals(list[1], controller.skipForward(repeatMode = SoloistQueueController.REPEAT_TRACK, naturalEnd = false))
        assertEquals(list[1], controller.skipForward(repeatMode = SoloistQueueController.REPEAT_ONCE, naturalEnd = true))
        assertEquals(list[2], controller.skipForward(repeatMode = SoloistQueueController.REPEAT_ONCE, naturalEnd = false))

        // At last track: REPEAT_OFF finishes (null); REPEAT_CONTEXT wraps cleanly back to list[0]
        assertNull(controller.skipForward(repeatMode = SoloistQueueController.REPEAT_OFF, naturalEnd = true))
        assertEquals(list[0], controller.skipForward(repeatMode = SoloistQueueController.REPEAT_CONTEXT, naturalEnd = true))

        // Previous threshold boundaries
        assertTrue(SoloistPlaybackRules.shouldStepBackTrack(allowRestart = true, currentPositionMs = 0L))
        assertTrue(SoloistPlaybackRules.shouldStepBackTrack(allowRestart = true, currentPositionMs = 3_000L))
        assertFalse(SoloistPlaybackRules.shouldStepBackTrack(allowRestart = true, currentPositionMs = 3_001L))
        assertTrue(SoloistPlaybackRules.shouldStepBackTrack(allowRestart = false, currentPositionMs = 45_000L))
    }

    @Test
    fun pendingSkipLockClearsOnConfirmationOrExpiryAndBlocksStaleEvents() {
        // Stale event from previous song before expiry stays blocked
        assertFalse(
            SoloistPlaybackRules.shouldClearPendingSkip(
                incomingTrackId = "old1",
                incomingUri = "spotify:track:old1",
                confirmedTrackUri = "spotify:track:old1",
                confirmedAtMs = 4_900L,
                pendingTrackId = "new1",
                pendingItemUri = "spotify:track:new1",
                userSelectedAtMs = 5_000L,
                skipSentAtMs = 5_100L,
                nowMs = 5_500L,
                pendingUntilMs = 8_000L,
            ),
        )

        // Fresh Soloist confirmation after skipSentAt unlocks immediately even if rapid double-skip happened
        assertTrue(
            SoloistPlaybackRules.shouldClearPendingSkip(
                incomingTrackId = "new2",
                incomingUri = "spotify:track:new2",
                confirmedTrackUri = "spotify:track:new2",
                confirmedAtMs = 5_250L,
                pendingTrackId = "new1",
                pendingItemUri = "spotify:track:new1",
                userSelectedAtMs = 5_000L,
                skipSentAtMs = 5_100L,
                nowMs = 5_300L,
                pendingUntilMs = 8_000L,
            ),
        )

        // Expired pending lock clears cleanly
        assertTrue(
            SoloistPlaybackRules.shouldClearPendingSkip(
                incomingTrackId = "old1",
                incomingUri = "spotify:track:old1",
                confirmedTrackUri = null,
                confirmedAtMs = 0L,
                pendingTrackId = "new1",
                pendingItemUri = "spotify:track:new1",
                userSelectedAtMs = 5_000L,
                skipSentAtMs = 5_100L,
                nowMs = 8_001L,
                pendingUntilMs = 8_000L,
            ),
        )
    }
}
