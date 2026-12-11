package com.music.spotui.data.local

import org.junit.Assert.assertEquals
import org.junit.Test

class ArtistAffinityTest {
    private val day = 86_400_000L
    private val now = 100 * day

    private fun listen(artist: String, daysAgo: Int) =
        ListenHistory.Listen(now - daysAgo * day, "k$artist$daysAgo", "t", artist, "", "", 60_000, ListenHistory.Source.SPOTIFY, listOf(artist))

    @Test fun recentListensOutweighOldOnes() {
        val listens = List(6) { listen("Old", 120) } + List(3) { listen("New", 1) }
        assertEquals("New", ArtistAffinity.rank(listens, emptyList(), now, 5).first().name)
    }

    @Test fun anOpenedPageCountsMoreThanASongPlayed() {
        val listens = List(2) { listen("A", 1) }
        val visits = listOf(ArtistAffinity.Visit("B", "id-b", 1.0, now - day))
        val top = ArtistAffinity.rank(listens, visits, now, 5)
        assertEquals("B", top.first().name)
        assertEquals("id-b", top.first().id)
    }

    @Test fun namesMatchWithoutCaseAndTheListIsCut() {
        val listens = listOf(listen("Drake", 1), listen("drake", 2), listen("Other", 1))
        val top = ArtistAffinity.rank(listens, emptyList(), now, 1)
        assertEquals(1, top.size)
        assertEquals("Drake", top.first().name)
    }

    @Test fun scoreHalvesAfterTheHalfLife() {
        val d = ArtistAffinity.decayed(8.0, now - 30 * day, now)
        assertEquals(4.0, d, 1e-9)
    }
}
