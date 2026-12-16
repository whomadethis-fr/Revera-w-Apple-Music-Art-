/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.screens

import com.music.spotui.data.api.LyricSearchHit
import com.music.spotui.data.api.LyricsSearch
import com.music.spotui.data.entity.AlbumsModel
import com.music.spotui.data.entity.ArtistsModel
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.data.entity.SearchResults
import com.music.spotui.data.entity.SongsModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRankerLyricsTest {

    private fun song(
        id: String,
        title: String,
        singer: String,
        album: String = "",
        explicit: Boolean = false,
    ) = SongsModel(
        id = id.hashCode() and 0x7fffffff,
        title = title,
        album = album,
        singer = singer,
        coverUri = "https://example.com/$id.jpg",
        url = "spotify:track:$id",
        spotifyTrackId = id,
        explicit = explicit,
    )

    @Test
    fun savedLikedTrackBeatsHigherIndexedCatalogSong() {
        val catalogFirst = song("cat1", "Diamonds", "Rihanna")
        val catalogSecond = song("cat2", "Diamonds Dancing", "Drake, Future")
        val likedSong = song("lib1", "Diamonds", "Avenoir")
        val personal = SearchRanker.PersonalContext(
            savedUris = setOf("spotify:track:lib1"),
            savedTrackIds = setOf("lib1"),
            savedSongKeys = setOf("diamonds|avenoir"),
        )
        val ranked = SearchRanker.rank(
            rawQuery = "Diamonds",
            data = SearchResults(songs = listOf(catalogFirst, catalogSecond, likedSong)),
            personalOverride = personal,
        )
        assertEquals("lib1", ranked.songs.first().spotifyTrackId)
    }

    @Test
    fun savedArtistBoostsTracksEvenWhenTrackNotIndividuallySaved() {
        val unrelated = song("u1", "Midnight", "Unknown Artist")
        val savedArtistTrack = song("d1", "Midnight in Milan", "Drake")
        val personal = SearchRanker.PersonalContext(
            savedArtistNames = setOf("drake"),
        )
        val ranked = SearchRanker.rank(
            rawQuery = "Midnight",
            data = SearchResults(songs = listOf(unrelated, savedArtistTrack)),
            personalOverride = personal,
        )
        assertEquals("d1", ranked.songs.first().spotifyTrackId)
    }

    @Test
    fun barForBarExactLyricMatchBecomesTopResultAndPromotesLyrics() {
        val partialTitleTrack = song("jr1", "JUST A RAPPER (feat. HUNXHO)", "BabyDrill", explicit = true)
        val realHerExplicit = song("trh1", "The Real Her", "Drake", explicit = true)
        val realHerClean = song("trh2", "The Real Her (Clean)", "Drake", explicit = false)
        val hits = listOf(
            LyricSearchHit(
                song = realHerClean,
                snippet = "'Cause to her I'm just a rapper, and soon\nshe'll have met another",
                matchScore = 960,
                isExactBarMatch = true,
                isLibrary = false,
            ),
            LyricSearchHit(
                song = realHerExplicit,
                snippet = "'Cause to her I'm just a rapper, and soon\nshe'll have met another",
                matchScore = 960,
                isExactBarMatch = true,
                isLibrary = true,
            ),
        )
        val personal = SearchRanker.PersonalContext(
            savedUris = setOf("spotify:track:trh1"),
            savedTrackIds = setOf("trh1"),
        )
        val ranked = SearchRanker.rank(
            rawQuery = "because to her I'm just a rapper",
            data = SearchResults(
                songs = listOf(partialTitleTrack),
                lyricMatches = hits,
            ),
            personalOverride = personal,
        )

        assertTrue("Expected bar-for-bar lyrics promotion", ranked.promoteLyricsFirst)
        assertTrue(ranked.topResult is TopSearchResult.LyricHit)
        assertEquals("trh1", (ranked.topResult as TopSearchResult.LyricHit).hit.song.spotifyTrackId)
        assertEquals(1, ranked.lyricHits.count { it.song.title.startsWith("The Real Her") })
    }

    @Test
    fun scoreLyricMatchHandlesContractionsAndBuildsTwoLineSnippet() {
        val lyrics = """
            [01:12.40] All these women think they know me
            [01:15.10] 'Cause to her I'm just a rapper, and soon
            [01:18.80] she'll have met another
        """.trimIndent()

        val result = LyricsSearch.scoreLyricMatch(lyrics, "because to her I'm just a rapper")
        assertNotNull(result)
        assertTrue(result!!.isExactBarMatch)
        assertTrue(result.score >= 900)
        assertTrue(result.snippet.contains("'Cause to her I'm just a rapper"))
        assertTrue(result.snippet.contains("\n"))
    }

    @Test
    fun filterLibraryResultsFiltersSavedCollectionsCleanly() {
        val libSongs = listOf(
            song("s1", "The Real Her", "Drake", album = "Take Care"),
            song("s2", "Passionfruit", "Drake", album = "More Life"),
        )
        val libAlbums = listOf(
            AlbumsModel(1, "Drake", "", "Take Care", "2011-11-15", "ALBUM", "alb1"),
            AlbumsModel(2, "Frank Ocean", "", "Blonde", "2016-08-20", "ALBUM", "alb2"),
        )
        val libArtists = listOf(
            ArtistsModel("Drake", "", "art1"),
            ArtistsModel("SZA", "", "art2"),
        )
        val libPlaylists = listOf(
            LibraryEntry("pl1", "Late Night Drake", "Playlist", "", isPlaylist = true),
            LibraryEntry("pl2", "Gym Mix", "Playlist", "", isPlaylist = true),
        )

        val out = SearchRanker.filterLibraryResults(
            rawQuery = "drake",
            songs = libSongs,
            albums = libAlbums,
            artists = libArtists,
            playlists = libPlaylists,
        )
        assertEquals(2, out.songs.size)
        assertEquals(1, out.albums.size)
        assertEquals("Take Care", out.albums.first().name)
        assertEquals(1, out.artists.size)
        assertEquals("Drake", out.artists.first().name)
        assertEquals(1, out.playlists.size)
        assertEquals("Late Night Drake", out.playlists.first().name)
        assertFalse(out.albums.any { it.name == "Blonde" })
    }
}
