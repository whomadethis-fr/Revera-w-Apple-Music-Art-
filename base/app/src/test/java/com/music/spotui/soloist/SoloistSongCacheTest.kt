// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SoloistSongCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun recordsPlayCountsPriorityAndPersistsAcrossRestarts() {
        val file = File(tempFolder.root, "soloist/song_cache.json")
        val store = SoloistSongCacheCore(backingFile = file, maxEntries = 100)

        store.recordPlayStart(
            trackUriOrId = "spotify:track:t1",
            title = "Liked Jam",
            artist = "Artist One",
            album = "Night",
            coverUrl = "https://img/1.jpg",
            durationMs = 210_000L,
            contextUri = "spotify:collection:tracks",
            contextName = "Liked Songs",
            nowMs = 1_000L,
        )
        store.recordListenProgress("spotify:track:t1", 95_000L, nowMs = 2_000L)

        store.recordPlayStart(
            trackUriOrId = "t2",
            title = "On Repeat Anthem",
            artist = "Artist Two",
            durationMs = 185_000L,
            contextUri = "spotify:playlist:37i9dQZF1Epxyz",
            contextName = "On Repeat",
            nowMs = 3_000L,
        )
        store.recordPlayStart(trackUriOrId = "spotify:track:t2", nowMs = 4_000L)
        store.recordPlayStart(trackUriOrId = "spotify:track:t2", nowMs = 5_000L)
        store.recordListenProgress("spotify:track:t2", 40_000L, nowMs = 6_000L)

        assertTrue(store.saveToFile())

        val reloaded = SoloistSongCacheCore(backingFile = file, maxEntries = 100)
        assertTrue(reloaded.loadFromFile())
        assertTrue(reloaded.isTrackedCached("t1"))
        assertTrue(reloaded.isTrackedCached("spotify:track:t2"))

        val t2 = reloaded.get("spotify:track:t2")
        assertNotNull(t2)
        assertEquals(3, t2!!.playCount)
        assertEquals(40_000L, t2.totalPlayedMs)
        assertEquals("On Repeat Anthem", t2.title)
        assertTrue(t2.favoriteContext)

        val freq = reloaded.frequentTracks(10)
        assertEquals(listOf("t2", "t1"), freq.map { it.trackId })

        val stats = reloaded.stats()
        assertEquals(2, stats.trackedSongs)
        assertEquals(2, stats.frequentSongs)
        assertEquals(4, stats.totalPlays)
    }

    @Test
    fun trimmingPreservesFrequentlyPlayedSongsOverOneOffTracks() {
        val store = SoloistSongCacheCore(maxEntries = 4)

        store.recordPlayStart("fav1", title = "Favorite", contextName = "On Repeat", nowMs = 100L)
        store.recordPlayStart("fav1", nowMs = 101L)
        store.recordPlayStart("fav1", nowMs = 102L)

        store.recordPlayStart("fav2", title = "Liked", contextUri = "spotify:collection:tracks", nowMs = 150L)
        store.recordPlayStart("fav2", nowMs = 151L)

        // Newer one-off listens exceed maxEntries
        store.recordPlayStart("once1", title = "Once 1", nowMs = 500L)
        store.recordPlayStart("once2", title = "Once 2", nowMs = 600L)
        store.recordPlayStart("once3", title = "Once 3", nowMs = 700L)

        assertNotNull(store.get("fav1"))
        assertNotNull(store.get("fav2"))
        assertNotNull(store.get("once3"))
        assertEquals(4, store.stats().trackedSongs)
        assertFalse(store.isTrackedCached("once1"))
    }

    @Test
    fun updateMetadataFillsMissingDurationAndCoverWithoutBumpingPlays() {
        val store = SoloistSongCacheCore()
        store.recordPlayStart("trk99", title = "", durationMs = 0L, nowMs = 1_000L)
        assertTrue(
            store.updateMetadata(
                trackUriOrId = "spotify:track:trk99",
                title = "Resolved Title",
                artist = "Resolved Singer",
                album = "Resolved Album",
                albumId = "alb99",
                coverUrl = "https://img/99.jpg",
                durationMs = 244_000L,
            ),
        )
        val entry = store.get("trk99")!!
        assertEquals(1, entry.playCount)
        assertEquals("Resolved Title", entry.title)
        assertEquals(244_000L, entry.durationMs)
        assertEquals("alb99", entry.albumId)
        assertEquals("https://img/99.jpg", entry.coverUrl)
    }

    @Test
    fun soloistEngineCacheBudgetScalesSafelyWithStorageAndPreference() {
        assertEquals(64L, SoloistEngine.computeCacheSizeMb(freeMb = 20_000L, cacheTracksEnabled = false, preferredMb = 512))
        assertEquals(4096L, SoloistEngine.computeCacheSizeMb(freeMb = 20_000L, cacheTracksEnabled = true, preferredMb = 512))
        assertEquals(1024L, SoloistEngine.computeCacheSizeMb(freeMb = 4_000L, cacheTracksEnabled = true, preferredMb = 256))
        assertEquals(2048L, SoloistEngine.computeCacheSizeMb(freeMb = 8_000L, cacheTracksEnabled = true, preferredMb = 1024))
        // Tight free storage still safely bounds cache below available free space
        assertEquals(200L, SoloistEngine.computeCacheSizeMb(freeMb = 600L, cacheTracksEnabled = true, preferredMb = 512))
    }
}
