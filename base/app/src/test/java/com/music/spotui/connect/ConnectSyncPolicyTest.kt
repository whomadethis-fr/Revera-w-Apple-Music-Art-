// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.connect

import com.music.spotui.soloist.SoloistHealthPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectSyncPolicyTest {

    @Test
    fun `idle phone opening while PC or speaker plays never auto-pulls playback`() {
        assertFalse(
            ConnectSyncPolicy.shouldAutoPullFromRefresh(
                hasRemoteActive = true,
                chosenRemoteId = null,
                hasActiveLocalSession = false,
                hasLocalIntent = false,
                nativeOrSoloistLocal = true,
                msSinceLastAutoPull = 120_000L,
            ),
        )
    }

    @Test
    fun `active local playback hijacked by unchosen device auto-pulls once cooldown elapses`() {
        assertTrue(
            ConnectSyncPolicy.shouldAutoPullFromRefresh(
                hasRemoteActive = true,
                chosenRemoteId = null,
                hasActiveLocalSession = true,
                hasLocalIntent = false,
                nativeOrSoloistLocal = true,
                msSinceLastAutoPull = ConnectSyncPolicy.AUTO_PULL_COOLDOWN_MS + 1L,
            ),
        )
        assertFalse(
            ConnectSyncPolicy.shouldAutoPullFromRefresh(
                hasRemoteActive = true,
                chosenRemoteId = null,
                hasActiveLocalSession = true,
                hasLocalIntent = false,
                nativeOrSoloistLocal = true,
                msSinceLastAutoPull = ConnectSyncPolicy.AUTO_PULL_COOLDOWN_MS - 1L,
            ),
        )
    }

    @Test
    fun `chosen remote device is never auto-pulled even when local session was running`() {
        assertFalse(
            ConnectSyncPolicy.shouldAutoPullFromRefresh(
                hasRemoteActive = true,
                chosenRemoteId = "living-room-speaker",
                hasActiveLocalSession = true,
                hasLocalIntent = true,
                nativeOrSoloistLocal = true,
                msSinceLastAutoPull = 300_000L,
            ),
        )
    }

    @Test
    fun `leading-edge Connect volume sends immediately and coalesces within 45 ms window`() {
        assertEquals(0L, ConnectSyncPolicy.nextVolumeDelayMs(elapsedSinceLastSendMs = 500L))
        assertEquals(0L, ConnectSyncPolicy.nextVolumeDelayMs(elapsedSinceLastSendMs = 45L))
        assertEquals(30L, ConnectSyncPolicy.nextVolumeDelayMs(elapsedSinceLastSendMs = 15L))
    }

    @Test
    fun `Soloist health circuit opens on second consecutive failure or active crash exhaustion`() {
        assertFalse(SoloistHealthPolicy.shouldTripOnFailures(1))
        assertTrue(SoloistHealthPolicy.shouldTripOnFailures(2))

        assertFalse(SoloistHealthPolicy.shouldTripOnCrashExhaustion(crashes = 4, wasPlayingOrActive = false))
        assertFalse(SoloistHealthPolicy.shouldTripOnCrashExhaustion(crashes = 3, wasPlayingOrActive = true))
        assertTrue(SoloistHealthPolicy.shouldTripOnCrashExhaustion(crashes = 4, wasPlayingOrActive = true))
    }
}
