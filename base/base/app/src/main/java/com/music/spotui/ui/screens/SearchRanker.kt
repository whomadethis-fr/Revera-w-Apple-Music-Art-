/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.screens

import com.music.spotui.data.entity.AlbumsModel
import com.music.spotui.data.entity.ArtistsModel
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.data.entity.SearchResults
import com.music.spotui.data.entity.SongsModel

sealed class TopSearchResult {
    data class Album(val album: AlbumsModel) : TopSearchResult()
    data class Artist(val artist: ArtistsModel) : TopSearchResult()
    data class Song(val song: SongsModel) : TopSearchResult()
    data class Playlist(val playlist: LibraryEntry) : TopSearchResult()
}

data class RankedSearchResults(
    val topResult: TopSearchResult?,
    val songs: List<SongsModel>,
    val artists: List<ArtistsModel>,
    val albums: List<AlbumsModel>,
    val playlists: List<LibraryEntry>,
    /** True when an album/EP is the strongest intent match (e.g. "Scary Hours"). */
    val promoteAlbumsFirst: Boolean,
)

/**
 * Intent-aware search ranking and deduplication for Spotify-style search results.
 *
 * Ensures exact and near-exact album/EP/artist queries (such as "Scary Hours") promote the
 * matching release to Top Result and surface Albums prominently rather than burying them beneath
 * loosely matched tracks.
 */
object SearchRanker {

    fun rank(rawQuery: String, data: SearchResults): RankedSearchResults {
        val q = normalize(rawQuery)

        val uniqueSongs = data.songs.distinctBy {
            it.spotifyTrackId.ifBlank { "${normalize(it.title)}|${normalize(it.singer)}" }
        }
        val uniqueAlbums = data.albums.distinctBy {
            it.spotifyId.ifBlank { "${normalize(it.name)}|${normalize(it.artists)}" }
        }
        val uniqueArtists = data.artists.distinctBy {
            it.id.ifBlank { normalize(it.name) }
        }
        val uniquePlaylists = data.playlists.distinctBy {
            it.spotifyId.ifBlank { "${normalize(it.name)}|${normalize(it.subtitle)}" }
        }

        if (q.isBlank()) {
            val fallbackTop = uniqueSongs.firstOrNull()?.let { TopSearchResult.Song(it) }
                ?: uniqueAlbums.firstOrNull()?.let { TopSearchResult.Album(it) }
                ?: uniqueArtists.firstOrNull()?.let { TopSearchResult.Artist(it) }
                ?: uniquePlaylists.firstOrNull()?.let { TopSearchResult.Playlist(it) }
            return RankedSearchResults(
                topResult = fallbackTop,
                songs = uniqueSongs,
                artists = uniqueArtists,
                albums = uniqueAlbums,
                playlists = uniquePlaylists,
                promoteAlbumsFirst = false,
            )
        }

        val rankedAlbums = uniqueAlbums
            .mapIndexed { idx, a -> a to (scoreEntity(q, a.name, a.artists, idx) + albumTypeBonus(a)) }
            .sortedByDescending { it.second }
        val rankedArtists = uniqueArtists
            .mapIndexed { idx, a -> a to scoreEntity(q, a.name, "", idx) }
            .sortedByDescending { it.second }
        val rankedSongs = uniqueSongs
            .mapIndexed { idx, s -> s to scoreEntity(q, s.title, s.singer, idx) }
            .sortedByDescending { it.second }
        val rankedPlaylists = uniquePlaylists
            .mapIndexed { idx, p -> p to (scoreEntity(q, p.name, p.subtitle, idx) - 40) }
            .sortedByDescending { it.second }

        val bestAlbum = rankedAlbums.firstOrNull()
        val bestArtist = rankedArtists.firstOrNull()
        val bestSong = rankedSongs.firstOrNull()
        val bestPlaylist = rankedPlaylists.firstOrNull()

        // Album/EP intent boost: when the query matches an album/EP title exactly or as a clean
        // prefix (e.g. "Scary Hours" -> Scary Hours EP), favor the album over loosely matched songs.
        val albumScore = bestAlbum?.let { (album, base) ->
            val titleMatch = titleAffinity(q, album.name)
            if (titleMatch >= 850) base + 130 else base + 40
        } ?: Int.MIN_VALUE
        val artistScore = bestArtist?.let { (artist, base) ->
            val nameMatch = titleAffinity(q, artist.name)
            if (nameMatch >= 950) base + 110 else base + 20
        } ?: Int.MIN_VALUE
        val songScore = bestSong?.second ?: Int.MIN_VALUE
        val playlistScore = bestPlaylist?.second ?: Int.MIN_VALUE

        val candidates = listOfNotNull(
            bestAlbum?.let { TopSearchResult.Album(it.first) to albumScore },
            bestArtist?.let { TopSearchResult.Artist(it.first) to artistScore },
            bestSong?.let { TopSearchResult.Song(it.first) to songScore },
            bestPlaylist?.let { TopSearchResult.Playlist(it.first) to playlistScore },
        )
        val winner = candidates.maxByOrNull { it.second }?.first
        val promoteAlbums = winner is TopSearchResult.Album ||
            (bestAlbum != null && titleAffinity(q, bestAlbum.first.name) >= 850)

        return RankedSearchResults(
            topResult = winner,
            songs = rankedSongs.map { it.first },
            artists = rankedArtists.map { it.first },
            albums = rankedAlbums.map { it.first },
            playlists = rankedPlaylists.map { it.first },
            promoteAlbumsFirst = promoteAlbums,
        )
    }

    /** Formats e.g. "EP · 2018 · Drake" or "Album · 2023 · Drake". */
    fun albumMetaLine(album: AlbumsModel, fallbackKind: String): String {
        val kind = when (album.type.uppercase()) {
            "SINGLE" -> "Single"
            "EP" -> "EP"
            "COMPILATION" -> "Compilation"
            "" -> fallbackKind
            else -> fallbackKind
        }
        return listOf(kind, album.year, album.artists)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
    }

    private fun albumTypeBonus(album: AlbumsModel): Int = when (album.type.uppercase()) {
        "ALBUM", "EP" -> 25
        "SINGLE" -> 10
        else -> 0
    }

    private fun scoreEntity(q: String, title: String, subtitle: String, originalIndex: Int): Int {
        val primary = titleAffinity(q, title)
        val combined = if (subtitle.isNotBlank()) {
            val subNorm = normalize(subtitle)
            val full = "${normalize(title)} $subNorm"
            when {
                full == q -> 940
                q.split(' ').all { token -> token.isBlank() || full.contains(token) } -> 560
                subNorm == q -> 500
                subNorm.contains(q) -> 220
                else -> 0
            }
        } else 0
        // Preserve Spotify's own popularity tie-breaking via a gentle index bonus.
        val orderBonus = (20 - originalIndex).coerceAtLeast(0) * 6
        return maxOf(primary, combined) + orderBonus
    }

    private fun titleAffinity(q: String, rawTitle: String): Int {
        val t = normalize(rawTitle)
        if (t.isEmpty()) return 0
        val stripped = stripEditionSuffix(t)
        return when {
            t == q -> 1000
            stripped == q -> 950
            t.startsWith("$q ") || t.startsWith(q) -> 860
            stripped.startsWith(q) -> 800
            q.length >= 3 && t.contains(q) -> 600
            allWordsPresent(q, t) -> 520
            else -> 120
        }
    }

    private fun allWordsPresent(q: String, text: String): Boolean {
        val words = q.split(' ').filter { it.length >= 2 }
        if (words.isEmpty()) return false
        return words.all { text.contains(it) }
    }

    private fun stripEditionSuffix(norm: String): String =
        norm.replace(Regex("\\s*(deluxe|edition|remastered|explicit|clean|expanded|version|ep).*$"), "").trim()

    private fun normalize(raw: String): String =
        raw.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}
