// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.di

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoloistQueueControllerTest {
    private fun tracks(count: Int, prefix: String = "t"): List<String> =
        (1..count).map { "spotify:track:$prefix$it" }

    private fun deterministicShuffle(uris: List<String>, anchor: String?, @Suppress("UNUSED_PARAMETER") prev: List<String>?): List<String> {
        val rest = uris.filter { it != anchor }.reversed()
        return if (anchor != null && anchor in uris) listOf(anchor) + rest else rest
    }

    @Test
    fun shuffleOffAndOnPreservesCurrentTrackWithoutRestarting() {
        val list = tracks(10)
        val controller = SoloistQueueController(::deterministicShuffle)

        val s0 = controller.start("spotify:playlist:mix", list[2], list, shuffle = false)
        assertEquals(list[2], s0.currentUri)
        assertEquals(list, s0.orderedUris)
        assertEquals(list[3], s0.upcomingUris.first())

        val sShuffled = controller.toggleShuffle(true)
        assertEquals(list[2], sShuffled.currentUri)
        assertTrue(sShuffled.shuffleEnabled)
        assertEquals(0, sShuffled.currentIndex)
        assertEquals(list.toSet(), sShuffled.orderedUris.toSet())
        assertEquals(list[9], sShuffled.upcomingUris.first())

        val sPlain = controller.toggleShuffle(false)
        assertEquals(list[2], sPlain.currentUri)
        assertFalse(sPlain.shuffleEnabled)
        assertEquals(list, sPlain.orderedUris)
        assertEquals(2, sPlain.currentIndex)
        assertEquals(list[3], sPlain.upcomingUris.first())
    }

    @Test
    fun tapInMiddleStartsAtTappedSongWithCorrectTailWindow() {
        val list = tracks(150)
        val controller = SoloistQueueController(::deterministicShuffle)

        val unshuffled = controller.start("spotify:album:alb1", list[49], list, shuffle = false)
        assertEquals(list[49], unshuffled.currentUri)
        assertEquals(49, unshuffled.currentIndex)
        assertEquals(list[50], unshuffled.upcomingUris.first())
        assertEquals(SoloistQueueController.WINDOW_DEFAULT_SIZE, unshuffled.windowUris.size)
        assertEquals(list[49], unshuffled.windowUris.first())
        assertEquals(list[128], unshuffled.windowUris.last())

        val shuffled = controller.start("spotify:collection:tracks", list[75], list, shuffle = true)
        assertEquals(list[75], shuffled.currentUri)
        assertEquals(0, shuffled.currentIndex)
        assertEquals(SoloistQueueController.WINDOW_DEFAULT_SIZE, shuffled.windowUris.size)
        assertEquals(list[75], shuffled.windowUris.first())
    }

    @Test
    fun switchContextWhilePlayingReplacesOrderCleanly() {
        val ctxA = tracks(20, prefix = "a")
        val ctxB = tracks(12, prefix = "b")
        val controller = SoloistQueueController(::deterministicShuffle)

        controller.start("spotify:album:A", ctxA[4], ctxA, shuffle = false)
        controller.addToQueue(ctxA[10], playNext = false)

        val switched = controller.selectOrSwitch("spotify:album:B", ctxB[3], ctxB, shuffle = false)
        assertEquals("spotify:album:B", switched.contextUri)
        assertEquals(ctxB[3], switched.currentUri)
        assertTrue(switched.userQueuedUris.isEmpty())
        assertEquals(ctxB[4], switched.upcomingUris.first())
        assertFalse(controller.containsUri(ctxA[10]))
    }

    @Test
    fun contextLinkChangeWithSameTrackSetDoesNotRebuildShuffleOrder() {
        val liked = tracks(4_092, prefix = "liked")
        var draws = 0
        val controller = SoloistQueueController { uris, anchor, prev ->
            draws++
            deterministicShuffle(uris, anchor, prev)
        }

        val initial = controller.start("spotify:collection:tracks", liked[100], liked, shuffle = true)
        assertEquals(1, draws)
        val expectedOrder = initial.orderedUris

        // Alias 1: spotify:user:alice:collection
        assertTrue(controller.preserveOrderOnContextAlias("spotify:user:alice:collection"))
        val afterUserAlias = controller.selectOrSwitch("spotify:user:alice:collection", null, liked, shuffle = true)
        assertEquals(1, draws)
        assertEquals(expectedOrder, afterUserAlias.orderedUris)

        // Alias 2: Mirrored playlist URI reporting the exact same 4,092 tracks in any order
        val mirroredOrder = liked.asReversed()
        val afterMirrored = controller.selectOrSwitch(
            "spotify:playlist:37i9dQZF1F5p3rmiWPIYgZ",
            tappedUri = expectedOrder[5],
            newPlainOrder = mirroredOrder,
            shuffle = true,
        )
        assertEquals(1, draws)
        assertEquals(expectedOrder, afterMirrored.orderedUris)
        assertEquals(expectedOrder[5], afterMirrored.currentUri)
        assertEquals(5, afterMirrored.currentIndex)
    }

    @Test
    fun addToQueueAndReorderAndSkipForwardBackward() {
        val list = tracks(10)
        val controller = SoloistQueueController(::deterministicShuffle)
        controller.start("spotify:playlist:p1", list[0], list, shuffle = false)

        controller.addToQueue(list[8], playNext = false)
        controller.addToQueue(list[9], playNext = false)
        controller.addToQueue(list[7], playNext = true)

        var snap = controller.snapshot()
        assertEquals(listOf(list[7], list[8], list[9]), snap.userQueuedUris)
        assertEquals(list[7], snap.upcomingUris[0])

        // Reorder user queued: move index 2 (list[9]) to index 0
        snap = controller.reorderUserQueued(2, 0)
        assertEquals(listOf(list[9], list[7], list[8]), snap.userQueuedUris)

        // Reorder upcoming context: swap upcoming[0] (list[1]) and upcoming[1] (list[2])
        snap = controller.reorderUpcoming(0, 1)
        assertEquals(list[2], snap.orderedUris[1])
        assertEquals(list[1], snap.orderedUris[2])

        // Skip forward consumes user-queued before context
        assertEquals(list[9], controller.skipForward())
        assertEquals(list[7], controller.skipForward())
        assertEquals(list[8], controller.skipForward())
        // Now resumes modified context order (list[2] then list[1])
        assertEquals(list[2], controller.skipForward())
        assertEquals(list[1], controller.skipForward())

        // Skip backward walks back through ordered indices
        assertEquals(list[2], controller.skipBackward())
        assertEquals(list[0], controller.skipBackward())
    }

    @Test
    fun serverOrderDiffersFromLocalListIsIgnored() {
        val list = tracks(10)
        val controller = SoloistQueueController(::deterministicShuffle)
        val initial = controller.start("spotify:playlist:p2", list[0], list, shuffle = true)

        val serverProposed = list.filter { it != list[0] }
        assertFalse(controller.acceptServerProposedOrder(serverProposed))
        val after = controller.snapshot()
        assertEquals(initial.orderedUris, after.orderedUris)
        assertEquals(initial.upcomingUris, after.upcomingUris)
    }

    @Test
    fun slidingWindowExtendsOnlyNearTailAndLookaheadKeysByTrackId() {
        val list = tracks(200)
        val controller = SoloistQueueController(::deterministicShuffle)
        controller.start("spotify:playlist:big", list[0], list, shuffle = false)

        val firstWindow = controller.currentWindow(maxWindow = 80)
        assertEquals(80, firstWindow.size)
        assertEquals(list[0], firstWindow.first())
        assertEquals(list[79], firstWindow.last())
        assertFalse(controller.needsWindowExtension(threshold = 25))

        // First lookahead plans next 2 IDs
        val initialPlan = controller.planLookaheadIds(2)
        assertEquals(listOf("t2", "t3"), initialPlan)
        // Re-planning with same upcoming returns nothing
        assertTrue(controller.planLookaheadIds(2).isEmpty())

        // Adding playNext shifts only the changed next-1 slot ("t199"); "t2" remains in next-2 and is not re-planned
        controller.addToQueue(list[198], playNext = true)
        assertEquals(listOf("t199"), controller.planLookaheadIds(2))

        // Advance near end of first 80-track window (track index 55 -> <= 25 remaining before list[79])
        assertTrue(controller.syncCurrentUri(list[55]))
        assertTrue(controller.needsWindowExtension(threshold = 25))

        val extended = controller.currentWindow(maxWindow = 80)
        assertEquals(list[55], extended.first())
        assertEquals(list[134], extended.last())
        assertFalse(controller.needsWindowExtension(threshold = 25))
    }

    @Test
    fun subsetCheckOn4092TracksIsLinearAndFast() {
        val liked = tracks(4_092, prefix = "lk")
        val controller = SoloistQueueController(::deterministicShuffle)
        val snap = controller.start("spotify:collection:tracks", liked[0], liked, shuffle = true)
        val subset = snap.windowUris

        val startNs = System.nanoTime()
        repeat(500) {
            assertTrue(controller.isSubsetOfPlain("spotify:collection:tracks", subset))
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        assertTrue("Expected fast O(|sent|) subset check, took ${elapsedMs}ms", elapsedMs < 500L)
        assertNotEquals(listOf("spotify:track:missing"), subset)
        assertNull(snap.orderedUris.firstOrNull { !it.startsWith("spotify:track:") })
    }

    @Test
    fun automaticTransitionDetectsArtistRadioDriftAndEnforcesQueueOrder() {
        val playlist = tracks(6, prefix = "pl")
        val controller = SoloistQueueController(::deterministicShuffle)
        controller.start("spotify:playlist:myMix", playlist[0], playlist, shuffle = false)

        // Add a user-queued track ahead of playlist[1]
        val queuedTrack = "spotify:track:queued99"
        controller.addToQueue(queuedTrack, playNext = true)

        // Soloist drifts to an unrelated artist-radio track instead of the user-queued track
        val drift1 = controller.onAutomaticTransition(
            fromUri = playlist[0],
            toUri = "spotify:track:randomArtist1",
            repeatMode = SoloistQueueController.REPEAT_OFF,
        )
        assertEquals(SoloistQueueController.AutoTransitionResult.Drifted(queuedTrack), drift1)
        assertEquals(queuedTrack, controller.snapshot().currentUri)
        assertTrue(controller.snapshot().userQueuedUris.isEmpty())

        // After the queued track finishes, Soloist drifts again instead of resuming playlist[1]
        val drift2 = controller.onAutomaticTransition(
            fromUri = queuedTrack,
            toUri = "spotify:track:randomArtist2",
            repeatMode = SoloistQueueController.REPEAT_OFF,
        )
        assertEquals(SoloistQueueController.AutoTransitionResult.Drifted(playlist[1]), drift2)
        assertEquals(playlist[1], controller.snapshot().currentUri)

        // When Soloist lands on the exact expected next track (playlist[2]), it reports Aligned
        val aligned = controller.onAutomaticTransition(
            fromUri = playlist[1],
            toUri = playlist[2],
            repeatMode = SoloistQueueController.REPEAT_OFF,
        )
        assertEquals(SoloistQueueController.AutoTransitionResult.Aligned, aligned)
        assertEquals(playlist[2], controller.snapshot().currentUri)
    }

    @Test
    fun windowExtensionTriggersWhenJumpingPastPushedTail() {
        val list = tracks(200, prefix = "w")
        val controller = SoloistQueueController(::deterministicShuffle)
        controller.start("spotify:playlist:huge", list[0], list, shuffle = false)
        controller.currentWindow(maxWindow = 80) // tail is list[79]

        assertFalse(controller.needsWindowExtension(threshold = 25))
        // Jump past list[79] directly to list[90]
        assertTrue(controller.syncCurrentUri(list[90]))
        assertTrue(controller.needsWindowExtension(threshold = 25))
    }

    @Test
    fun automaticTransitionHonorsRepeatModesAndShuffledWrapAround() {
        val list = tracks(4, prefix = "rp")
        val controller = SoloistQueueController(::deterministicShuffle)
        val snap = controller.start("spotify:playlist:rep", list[0], list, shuffle = true)
        val order = snap.orderedUris
        assertEquals(4, order.size)

        // Repeat-track / repeat-once let the engine loop the active track untouched (Unmanaged)
        assertEquals(
            SoloistQueueController.AutoTransitionResult.Unmanaged,
            controller.onAutomaticTransition(order[0], "spotify:track:anything", SoloistQueueController.REPEAT_TRACK),
        )
        assertEquals(
            SoloistQueueController.AutoTransitionResult.Unmanaged,
            controller.onAutomaticTransition(order[0], "spotify:track:anything", SoloistQueueController.REPEAT_ONCE),
        )

        // Walk to the last track in the shuffled cycle
        assertTrue(controller.syncCurrentUri(order.last()))

        // With REPEAT_OFF, natural completion at the tail finishes unmanaged without forcing drift
        assertEquals(
            SoloistQueueController.AutoTransitionResult.Unmanaged,
            controller.onAutomaticTransition(order.last(), "spotify:track:autoplayTail", SoloistQueueController.REPEAT_OFF),
        )

        // With REPEAT_CONTEXT, natural completion at the tail wraps into a fresh shuffle without immediate repeat
        val wrap = controller.onAutomaticTransition(
            fromUri = order.last(),
            toUri = "spotify:track:artistRadioDrift",
            repeatMode = SoloistQueueController.REPEAT_CONTEXT,
        )
        assertTrue(wrap is SoloistQueueController.AutoTransitionResult.Drifted)
        val wrappedNext = (wrap as SoloistQueueController.AutoTransitionResult.Drifted).expectedNextUri
        assertNotEquals(order.last(), wrappedNext)
        assertEquals(wrappedNext, controller.snapshot().currentUri)
    }

    @Test
    fun syncPlainOrderAroundCurrentPreservesUserQueuedAndProtectsAgainstDrift() {
        val list = tracks(8, prefix = "pl")
        val controller = SoloistQueueController(::deterministicShuffle)
        controller.start("spotify:playlist:mix", list[0], list, shuffle = true)
        controller.addToQueue("spotify:track:userNext1", playNext = true)

        // User turns shuffle OFF while list[3] is playing: plain order restores around list[3], keeping userNext1 ahead
        val restored = controller.syncPlainOrderAroundCurrent(
            currentUri = list[3],
            contextUri = "spotify:playlist:mix",
            plainOrder = list,
        )
        assertFalse(restored.shuffleEnabled)
        assertEquals(list[3], restored.currentUri)
        assertEquals(listOf("spotify:track:userNext1"), restored.userQueuedUris)

        // First natural transition enforces userNext1 if Soloist drifts
        val r1 = controller.onAutomaticTransition(list[3], "spotify:track:drifted1", SoloistQueueController.REPEAT_OFF)
        assertEquals(SoloistQueueController.AutoTransitionResult.Drifted("spotify:track:userNext1"), r1)

        // Next natural transition resumes unshuffled plain order at list[4] right after list[3]
        val r2 = controller.onAutomaticTransition("spotify:track:userNext1", "spotify:track:drifted2", SoloistQueueController.REPEAT_OFF)
        assertEquals(SoloistQueueController.AutoTransitionResult.Drifted(list[4]), r2)
    }

    @Test
    fun windowExtensionIgnoresUserQueuedAndContextUpcomingExcludesQueued() {
        val list = tracks(200, prefix = "u")
        val controller = SoloistQueueController(::deterministicShuffle)
        controller.start("spotify:playlist:big", list[0], list, shuffle = false)
        controller.currentWindow(maxWindow = 80) // tail is list[79]

        val q1 = "spotify:track:q1"
        val q2 = "spotify:track:q2"
        controller.addAllToQueue(listOf(q1, q2), playNext = true)
        controller.markWindowPushed(list[79])

        // Context tail is still 79 tracks ahead (> threshold 25), so extension must NOT fire.
        assertFalse(controller.needsWindowExtension(threshold = 25))

        // contextUpcoming must never duplicate user-queued entries.
        val ctxUp = controller.contextUpcoming()
        assertFalse(q1 in ctxUp)
        assertFalse(q2 in ctxUp)
        assertEquals(list[1], ctxUp.first())
    }

    @Test
    fun addAllToQueueAndInsertUserQueuedPreserveExactSlots() {
        val list = tracks(5, prefix = "slot")
        val controller = SoloistQueueController(::deterministicShuffle)
        controller.start("spotify:playlist:slots", list[0], list, shuffle = false)

        controller.addAllToQueue(listOf("spotify:track:a", "spotify:track:b"), playNext = false)
        controller.addAllToQueue(listOf("spotify:track:first1", "spotify:track:first2"), playNext = true)
        assertEquals(
            listOf("spotify:track:first1", "spotify:track:first2", "spotify:track:a", "spotify:track:b"),
            controller.snapshot().userQueuedUris,
        )

        controller.insertUserQueued("spotify:track:mid", index = 2)
        assertEquals(
            listOf("spotify:track:first1", "spotify:track:first2", "spotify:track:mid", "spotify:track:a", "spotify:track:b"),
            controller.snapshot().userQueuedUris,
        )

        controller.insertUserQueued("spotify:track:front", index = 0)
        assertEquals("spotify:track:front", controller.snapshot().userQueuedUris.first())

        controller.insertUserQueued("spotify:track:end", index = 99)
        assertEquals("spotify:track:end", controller.snapshot().userQueuedUris.last())
    }

    @Test
    fun queueIsIdenticalBeforeAndAfterTogglingShuffle() {
        val list = tracks(15, prefix = "ctx")
        val controller = SoloistQueueController(::deterministicShuffle)
        controller.start("spotify:playlist:qkeep", list[2], list, shuffle = false)

        val queued = listOf("spotify:track:q1", "spotify:track:q2", "spotify:track:q3")
        controller.addAllToQueue(queued, playNext = false)
        val before = controller.snapshot().userQueuedUris
        assertEquals(queued, before)

        val onSnap = controller.toggleShuffle(true)
        assertEquals(before, onSnap.userQueuedUris)
        assertEquals(queued, onSnap.upcomingUris.take(queued.size))

        val offSnap = controller.toggleShuffle(false)
        assertEquals(before, offSnap.userQueuedUris)
        assertEquals(queued, offSnap.upcomingUris.take(queued.size))
        assertEquals(list[3], offSnap.upcomingUris[queued.size])

        val onAgain = controller.toggleShuffle(true)
        assertEquals(before, onAgain.userQueuedUris)
        assertEquals(queued, onAgain.upcomingUris.take(queued.size))
    }
}
