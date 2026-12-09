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

        val personal = buildPersonalContext()

        val rankedAlbums = uniqueAlbums
            .mapIndexed { idx, a ->
                val pBoost = personal.albumBoost(a)
                a to (scoreEntity(q, a.name, a.artists, idx) + albumTypeBonus(a) + pBoost)
            }
            .sortedByDescending { it.second }
        val rankedArtists = uniqueArtists
            .mapIndexed { idx, a ->
                val pBoost = personal.artistBoost(a)
                a to (scoreEntity(q, a.name, "", idx) + pBoost)
            }
            .sortedByDescending { it.second }
        val rankedSongs = uniqueSongs
            .mapIndexed { idx, s ->
                val pBoost = personal.songBoost(s)
                s to (scoreEntity(q, s.title, s.singer, idx) + pBoost)
            }
            .sortedByDescending { it.second }
        val rankedPlaylists = uniquePlaylists
            .mapIndexed { idx, p ->
                val pBoost = personal.playlistBoost(p)
                p to (scoreEntity(q, p.name, p.subtitle, idx) - 40 + pBoost)
            }
            .sortedByDescending { it.second }

        val bestAlbum = rankedAlbums.firstOrNull()
        val bestArtist = rankedArtists.firstOrNull()
        val bestSong = rankedSongs.firstOrNull()
        val bestPlaylist = rankedPlaylists.firstOrNull()

        // Album/EP intent boost: when the query matches an album/EP title closely (or explicitly
        // contains "album" / "ep" / "lp"), prioritize albums over individual songs — even when an
        // eponymous title track also exists.
        val explicitAlbumHint = Regex("\\b(album|ep|lp|mixtape|soundtrack|deluxe)\\b").containsMatchIn(q)
        val albumScore = bestAlbum?.let { (album, base) ->
            val titleMatch = titleAffinity(q, album.name)
            val fullMatch = titleAffinity(q, "${album.name} ${album.artists}")
            when {
                explicitAlbumHint && titleMatch >= 500 -> base + 260
                titleMatch >= 900 || fullMatch >= 900 -> base + 200
                titleMatch >= 800 -> base + 140
                else -> base + 45
            }
        } ?: Int.MIN_VALUE
        val artistScore = bestArtist?.let { (artist, base) ->
            val nameMatch = titleAffinity(q, artist.name)
            if (nameMatch >= 950) base + 120 else base + 20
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
            explicitAlbumHint ||
            (bestAlbum != null && titleAffinity(q, bestAlbum.first.name) >= 820)

        return RankedSearchResults(
            topResult = winner,
            songs = rankedSongs.map { it.first },
            artists = rankedArtists.map { it.first },
            albums = rankedAlbums.map { it.first },
            playlists = rankedPlaylists.map { it.first },
            promoteAlbumsFirst = promoteAlbums,
        )
    }

    /**
     * Detects when [rawQuery] is an artist search (either exact/near-exact artist name match or
     * the top result is an artist) and [selectedSong] belongs to that artist.
     */
    fun matchedArtistForSong(
        rawQuery: String,
        results: SearchResults,
        selectedSong: SongsModel,
    ): String? {
        val q = normalize(rawQuery)
        if (q.length < 2) return null
        val songArtistNorm = normalize(selectedSong.singer)
        if (songArtistNorm.isBlank()) return null

        val matchingArtist = results.artists.firstOrNull { artist ->
            val aNorm = normalize(artist.name)
            aNorm.isNotBlank() &&
                (titleAffinity(q, artist.name) >= 820 || q == aNorm) &&
                (songArtistNorm.contains(aNorm) || aNorm.contains(songArtistNorm))
        }
        if (matchingArtist != null) return matchingArtist.name

        // Also catch direct artist-name queries where the tapped track's artist matches the query.
        if (songArtistNorm == q || songArtistNorm.split(" ").joinToString(" ").startsWith(q) && q.length >= 4) {
            return selectedSong.singer.split(',', '&').firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
        }
        return null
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

    private class PersonalContext(
        private val savedUris: Set<String>,
        private val recentArtists: Set<String>,
        private val recentTitles: Set<String>,
    ) {
        fun songBoost(song: SongsModel): Int {
            var bonus = 0
            val uri = song.url.ifBlank { if (song.spotifyTrackId.isNotBlank()) "spotify:track:${song.spotifyTrackId}" else "" }
            if (uri in savedUris) bonus += 95
            val artistNorm = normalize(song.singer)
            if (recentArtists.any { artistNorm.contains(it) }) bonus += 45
            if (normalize(song.title) in recentTitles) bonus += 35
            return bonus
        }

        fun albumBoost(album: AlbumsModel): Int {
            var bonus = 0
            if (album.spotifyId.isNotBlank() && "spotify:album:${album.spotifyId}" in savedUris) bonus += 90
            val artistNorm = normalize(album.artists)
            if (recentArtists.any { artistNorm.contains(it) }) bonus += 45
            if (normalize(album.name) in recentTitles) bonus += 35
            return bonus
        }

        fun artistBoost(artist: ArtistsModel): Int {
            var bonus = 0
            if (artist.id.isNotBlank() && "spotify:artist:${artist.id}" in savedUris) bonus += 95
            if (normalize(artist.name) in recentArtists) bonus += 60
            return bonus
        }

        fun playlistBoost(playlist: LibraryEntry): Int {
            var bonus = 0
            if (playlist.spotifyId.isNotBlank() && "spotify:playlist:${playlist.spotifyId}" in savedUris) bonus += 85
            if (normalize(playlist.name) in recentTitles) bonus += 30
            return bonus
        }
    }

    private fun buildPersonalContext(): PersonalContext {
        val saved = HashSet<String>()
        runCatching {
            for ((uri, kept) in com.music.spotui.di.SongPlayer.library) {
                if (kept) saved += uri
            }
        }
        val recentArtists = HashSet<String>()
        val recentTitles = HashSet<String>()
        runCatching {
            val ctx = com.music.spotui.di.Graph.app
            for (item in com.music.spotui.data.preferences.getRecentItems(ctx)) {
                val nName = normalize(item.name)
                val nSinger = normalize(item.singer)
                if (item.type == "artist" && nName.isNotBlank()) recentArtists += nName
                if (nSinger.isNotBlank()) {
                    nSinger.split(" ").takeIf { it.isNotEmpty() }?.let {
                        recentArtists += nSinger
                    }
                }
                if (nName.isNotBlank()) recentTitles += nName
            }
        }
        return PersonalContext(saved, recentArtists, recentTitles)
    }

    private fun albumTypeBonus(album: AlbumsModel): Int = when (album.type.uppercase()) {
        "ALBUM", "EP" -> 35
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
