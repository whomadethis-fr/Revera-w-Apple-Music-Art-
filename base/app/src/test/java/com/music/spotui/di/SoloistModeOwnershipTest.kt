/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.di

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoloistModeOwnershipTest {

    private fun tracks(count: Int, prefix: String = "t"): List<String> =
        (1..count).map { "spotify:track:$prefix$it" }

    private fun deterministicShuffle(
        uris: List<String>,
        anchor: String?,
        @Suppress("UNUSED_PARAMETER") prev: List<String>?,
    ): List<String> {
        val rest = uris.filter { it != anchor }.reversed()
        return if (anchor != null && anchor in uris) listOf(anchor) + rest else rest
    }

    @Test
    fun syncPlainOrderAroundCurrentRestoresUnshuffledOrderAndPreservesUserQueue() {
        val list = tracks(12)
        val controller = SoloistQueueController(::deterministicShuffle)

        controller.start("spotify:playlist:mix", list[4], list, shuffle = true)
        controller.addToQueue(list[11], playNext = false)

        // Turning Shuffle OFF syncs the plain playlist order cleanly around list[4]
        val plain = controller.syncPlainOrderAroundCurrent(
            currentUri = list[4],
            contextUri = "spotify:playlist:mix",
            plainOrder = list,
        )

        assertFalse(plain.shuffleEnabled)
        assertEquals(list[4], plain.currentUri)
        assertEquals(4, plain.currentIndex)
        assertEquals(list, plain.orderedUris)
        assertEquals(listOf(list[11]), plain.userQueuedUris)
        // Next up: user queued item first, followed immediately by list[5] (not list[0])
        assertEquals(list[11], plain.upcomingUris[0])
        assertEquals(list[5], plain.upcomingUris[1])
        assertEquals(list[4], plain.windowUris.first())
    }

    @Test
    fun togglingShuffleOnAfterPlainSyncDealsCleanlyAroundCurrentTrack() {
        val list = tracks(8)
        val controller = SoloistQueueController(::deterministicShuffle)

        val plain = controller.syncPlainOrderAroundCurrent(
            currentUri = list[3],
            contextUri = "spotify:album:a1",
            plainOrder = list,
        )
        assertEquals(3, plain.currentIndex)

        val shuffled = controller.toggleShuffle(true)
        assertTrue(shuffled.shuffleEnabled)
        assertEquals(list[3], shuffled.currentUri)
        assertEquals(0, shuffled.currentIndex)
        assertEquals(list.size, shuffled.orderedUris.size)
        assertEquals(list.toSet(), shuffled.orderedUris.toSet())
    }

    @Test
    fun crossfadeConfigLineMatchesSliderAndAutoMix() {
        assertEquals(0 to "1500 0\n", com.music.spotui.soloist.SoloistEngine.crossfadeConfigLine(0, autoMixOn = false))
        assertEquals(1000 to "1500 1000\n", com.music.spotui.soloist.SoloistEngine.crossfadeConfigLine(1, autoMixOn = false))
        assertEquals(6000 to "6000 6000\n", com.music.spotui.soloist.SoloistEngine.crossfadeConfigLine(6, autoMixOn = false))
        assertEquals(12000 to "12000 12000\n", com.music.spotui.soloist.SoloistEngine.crossfadeConfigLine(18, autoMixOn = false))
        assertEquals(3000 to "3000 3000\n", com.music.spotui.soloist.SoloistEngine.crossfadeConfigLine(9, autoMixOn = true))
    }
}

