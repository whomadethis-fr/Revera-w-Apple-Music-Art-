// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoQueuePolicyTest {

    @Test
    fun extractExpireEpochSecParsesQueryEncodedAndPathFormats() {
        assertEquals(
            1735689600L,
            VideoQueuePolicy.extractExpireEpochSec("https://rr1---sn.googlevideo.com/videoplayback?expire=1735689600&itag=137"),
        )
        assertEquals(
            1735689600L,
            VideoQueuePolicy.extractExpireEpochSec("https://rr1---sn.googlevideo.com/videoplayback?itag=18&expire=1735689600"),
        )
        assertEquals(
            1735689600L,
            VideoQueuePolicy.extractExpireEpochSec("https://proxy.example/stream?target=https%3A%2F%2Fcdn%2Fvp%3Ffoo%3D1%26expire%3D1735689600%26bar%3D2"),
        )
        assertEquals(
            1735689600L,
            VideoQueuePolicy.extractExpireEpochSec("https://manifest.googlevideo.com/api/manifest/hls_variant/expire/1735689600/itag/96/file/index.m3u8"),
        )
        assertNull(VideoQueuePolicy.extractExpireEpochSec("https://cdn.example/video.mp4?token=abc"))
        assertNull(VideoQueuePolicy.extractExpireEpochSec("https://cdn.example/video.mp4?expire=notanumber"))
        assertNull(VideoQueuePolicy.extractExpireEpochSec(""))
        assertNull(VideoQueuePolicy.extractExpireEpochSec(null))
    }

    @Test
    fun isStreamUrlFreshHonorsExpiryAndMargin() {
        val now = 1_700_000_000L
        val freshUrl = "https://cdn.example/vp?expire=${now + 600}&itag=137"
        val borderlineStaleUrl = "https://cdn.example/vp?expire=${now + 299}&itag=137"
        val expiredUrl = "https://cdn.example/vp?expire=${now - 10}&itag=137"
        val noExpireUrl = "https://cdn.example/static/video.mp4"

        assertTrue(VideoQueuePolicy.isStreamUrlFresh(freshUrl, nowEpochSec = now))
        assertFalse(VideoQueuePolicy.isStreamUrlFresh(borderlineStaleUrl, nowEpochSec = now))
        assertFalse(VideoQueuePolicy.isStreamUrlFresh(expiredUrl, nowEpochSec = now))
        assertTrue(VideoQueuePolicy.isStreamUrlFresh(noExpireUrl, nowEpochSec = now))
        assertFalse(VideoQueuePolicy.isStreamUrlFresh(null, nowEpochSec = now))
        assertFalse(VideoQueuePolicy.isStreamUrlFresh("   ", nowEpochSec = now))
    }

    @Test
    fun areStreamsFreshChecksVideoAudioAndHlsTogether() {
        val now = 1_700_000_000L
        val freshVideo = "https://cdn.example/vp?expire=${now + 900}&itag=137"
        val freshAudio = "https://cdn.example/vp?expire=${now + 900}&itag=140"
        val staleAudio = "https://cdn.example/vp?expire=${now + 60}&itag=140"
        val staleHls = "https://cdn.example/hls/expire/${now + 60}/index.m3u8"

        assertTrue(VideoQueuePolicy.areStreamsFresh(freshVideo, freshAudio, null, nowEpochSec = now))
        assertFalse(VideoQueuePolicy.areStreamsFresh(freshVideo, staleAudio, null, nowEpochSec = now))
        assertFalse(VideoQueuePolicy.areStreamsFresh(freshVideo, null, staleHls, nowEpochSec = now))
        assertFalse(VideoQueuePolicy.areStreamsFresh(null, freshAudio, null, nowEpochSec = now))
    }

    @Test
    fun isStreamingAllowedHonorsDataSaverAndWifiOnly() {
        assertTrue(VideoQueuePolicy.isStreamingAllowed(dataSaverActive = false, metered = false, wifiOnly = false))
        assertTrue(VideoQueuePolicy.isStreamingAllowed(dataSaverActive = false, metered = true, wifiOnly = false))
        assertTrue(VideoQueuePolicy.isStreamingAllowed(dataSaverActive = false, metered = false, wifiOnly = true))
        assertFalse(VideoQueuePolicy.isStreamingAllowed(dataSaverActive = false, metered = true, wifiOnly = true))
        assertFalse(VideoQueuePolicy.isStreamingAllowed(dataSaverActive = true, metered = false, wifiOnly = false))
        assertFalse(VideoQueuePolicy.isStreamingAllowed(dataSaverActive = true, metered = false, wifiOnly = true))
    }

    @Test
    fun decideNoMvActionRespectsModeFallbackUpcomingAndSkipCap() {
        assertEquals(
            NoMvAction.FALLBACK_TO_AUDIO,
            VideoQueuePolicy.decideNoMvAction(
                queueOnlyMode = false,
                fallbackMode = MusicVideoFallbackMode.SKIP_TO_NEXT,
                consecutiveSkips = 0,
                hasUpcoming = true,
            ),
        )
        assertEquals(
            NoMvAction.FALLBACK_TO_AUDIO,
            VideoQueuePolicy.decideNoMvAction(
                queueOnlyMode = true,
                fallbackMode = MusicVideoFallbackMode.AUDIO_FALLBACK,
                consecutiveSkips = 0,
                hasUpcoming = true,
            ),
        )
        assertEquals(
            NoMvAction.SKIP_NEXT,
            VideoQueuePolicy.decideNoMvAction(
                queueOnlyMode = true,
                fallbackMode = MusicVideoFallbackMode.SKIP_TO_NEXT,
                consecutiveSkips = 4,
                hasUpcoming = true,
            ),
        )
        assertEquals(
            NoMvAction.STOP_QUEUE,
            VideoQueuePolicy.decideNoMvAction(
                queueOnlyMode = true,
                fallbackMode = MusicVideoFallbackMode.SKIP_TO_NEXT,
                consecutiveSkips = VideoQueuePolicy.MAX_CONSECUTIVE_SKIPS,
                hasUpcoming = true,
            ),
        )
        assertEquals(
            NoMvAction.STOP_QUEUE,
            VideoQueuePolicy.decideNoMvAction(
                queueOnlyMode = true,
                fallbackMode = MusicVideoFallbackMode.SKIP_TO_NEXT,
                consecutiveSkips = 0,
                hasUpcoming = false,
            ),
        )
    }

    @Test
    fun fallbackModeKeyRoundTripsAndDefaultsToSkip() {
        assertEquals(MusicVideoFallbackMode.SKIP_TO_NEXT, MusicVideoFallbackMode.fromKey("skip"))
        assertEquals(MusicVideoFallbackMode.AUDIO_FALLBACK, MusicVideoFallbackMode.fromKey("audio"))
        assertEquals(MusicVideoFallbackMode.SKIP_TO_NEXT, MusicVideoFallbackMode.fromKey(null))
        assertEquals(MusicVideoFallbackMode.SKIP_TO_NEXT, MusicVideoFallbackMode.fromKey("unknown"))
    }
}
