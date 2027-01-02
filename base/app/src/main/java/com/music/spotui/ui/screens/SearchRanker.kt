/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.screens

import com.music.spotui.data.api.Api
import com.music.spotui.data.api.LyricSearchHit
import com.music.spotui.data.entity.AlbumsModel
import com.music.spotui.data.entity.ArtistsModel
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.data.entity.SearchResults
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.offline.OfflineStore
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer

sealed class TopSearchResult {
    data class Album(val album: AlbumsModel) : TopSearchResult()
    data class Artist(val artist: ArtistsModel) : TopSearchResult()
    data class Song(val song: SongsModel) : TopSearchResult()
    data class Playlist(val playlist: LibraryEntry) : TopSearchResult()
    data class LyricHit(val hit: LyricSearchHit) : TopSearchResult()
}

data class RankedSearchResults(
    val topResult: TopSearchResult?,
    val songs: List<SongsModel>,
    val artists: List<ArtistsModel>,
    val albums: List<AlbumsModel>,
    val playlists: List<LibraryEntry>,
    val lyricHits: List<LyricSearchHit> = emptyList(),
    /** True when an album/EP is the strongest intent match (e.g. "Scary Hours"). */
    val promoteAlbumsFirst: Boolean,
    /** True when a bar-for-bar lyric match is the strongest intent match. */
    val promoteLyricsFirst: Boolean = false,
    internal val personalContext: SearchRanker.PersonalContext? = null,
) {
    fun isSaved(song: SongsModel): Boolean = personalContext?.isSongSaved(song) == true
}

/**
 * Spotify / Apple Music-grade intent-aware search ranking, library preference, and
 * bar-for-bar lyric match promotion.
 */
object SearchRanker {

    private val ALBUM_HINT_RE = Regex("\\b(album|ep|lp|mixtape|soundtrack|deluxe)\\b")
    private val EDITION_SUFFIX_RE = Regex("\\s*(deluxe|edition|remastered|explicit|clean|expanded|version|ep).*$")
    private val NON_ALNUM_RE = Regex("[^a-z0-9\\s]")
    private val MULTI_SPACE_RE = Regex("\\s+")

    class PersonalContext(
        private val savedUris: Set<String> = emptySet(),
        private val savedTrackIds: Set<String> = emptySet(),
        private val savedSongKeys: Set<String> = emptySet(),
        private val savedAlbumKeys: Set<String> = emptySet(),
        private val savedArtistNames: Set<String> = emptySet(),
        private val downloadedTrackIds: Set<String> = emptySet(),
        private val recentArtists: Set<String> = emptySet(),
        private val recentTitles: Set<String> = emptySet(),
    ) {
        fun isSongSaved(song: SongsModel): Boolean {
            val tid = song.spotifyTrackId
            val uri = song.url.ifBlank { if (tid.isNotBlank()) "spotify:track:$tid" else "" }
            if (uri.isNotBlank() && uri in savedUris) return true
            if (tid.isNotBlank() && (tid in savedTrackIds || tid in downloadedTrackIds)) return true
            val key = "${cleanTitle(song.title)}|${primaryArtist(song.singer)}"
            return key.isNotBlank() && key in savedSongKeys
        }

        fun songBoost(song: SongsModel): Int {
            var bonus = 0
            val tid = song.spotifyTrackId
            if (isSongSaved(song)) bonus += 380
            if (tid.isNotBlank() && tid in downloadedTrackIds) bonus += 40
            val artistNorm = normalize(song.singer)
            if (artistNorm.isNotBlank() && savedArtistNames.any { artistNorm.contains(it) || it.contains(primaryArtist(song.singer)) }) {
                bonus += 120
            }
            if (artistNorm.isNotBlank() && recentArtists.any { artistNorm.contains(it) }) bonus += 45
            if (normalize(song.title) in recentTitles) bonus += 35
            return bonus
        }

        fun albumBoost(album: AlbumsModel): Int {
            var bonus = 0
            val uri = if (album.spotifyId.isNotBlank()) "spotify:album:${album.spotifyId}" else ""
            val key = "${cleanTitle(album.name)}|${primaryArtist(album.artists)}"
            if ((uri.isNotBlank() && uri in savedUris) || key in savedAlbumKeys) bonus += 340
            val artistNorm = normalize(album.artists)
            if (artistNorm.isNotBlank() && savedArtistNames.any { artistNorm.contains(it) }) bonus += 95
            if (artistNorm.isNotBlank() && recentArtists.any { artistNorm.contains(it) }) bonus += 45
            if (normalize(album.name) in recentTitles) bonus += 35
            return bonus
        }

        fun artistBoost(artist: ArtistsModel): Int {
            var bonus = 0
            val uri = if (artist.id.isNotBlank()) "spotify:artist:${artist.id}" else ""
            val norm = normalize(artist.name)
            if ((uri.isNotBlank() && uri in savedUris) || (norm.isNotBlank() && norm in savedArtistNames)) {
                bonus += 360
            }
            if (norm.isNotBlank() && norm in recentArtists) bonus += 60
            return bonus
        }

        fun playlistBoost(playlist: LibraryEntry): Int {
            var bonus = 0
            if (playlist.spotifyId.isNotBlank() && "spotify:playlist:${playlist.spotifyId}" in savedUris) bonus += 320
            if (playlist.uri.isNotBlank() && playlist.uri in savedUris) bonus += 320
            if (normalize(playlist.name) in recentTitles) bonus += 30
            return bonus
        }
    }

    fun rank(rawQuery: String, data: SearchResults): RankedSearchResults =
        rank(rawQuery, data, personalOverride = null)

    internal fun rank(
        rawQuery: String,
        data: SearchResults,
        personalOverride: PersonalContext? = null,
    ): RankedSearchResults {
        val personal = personalOverride ?: buildPersonalContext()
        val q = normalize(rawQuery)

        val uniqueSongs = data.songs.distinctBy {
            it.spotifyTrackId.ifBlank { "${cleanTitle(it.title)}|${primaryArtist(it.singer)}" }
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

        val rankedLyrics = deduplicateLyrics(data.lyricMatches, personal)
            .map { hit ->
                val libBonus = if (hit.isLibrary || personal.isSongSaved(hit.song)) 260 else 0
                val barBonus = if (hit.isExactBarMatch) 220 else 0
                val explicitBonus = if (hit.song.explicit) 12 else 0
                val artistLibBonus = personal.songBoost(hit.song) / 3
                hit to (hit.matchScore + barBonus + libBonus + artistLibBonus + explicitBonus)
            }
            .sortedByDescending { it.second }

        if (q.isBlank()) {
            val fallbackTop = rankedLyrics.firstOrNull()?.let { TopSearchResult.LyricHit(it.first) }
                ?: uniqueSongs.firstOrNull()?.let { TopSearchResult.Song(it) }
                ?: uniqueAlbums.firstOrNull()?.let { TopSearchResult.Album(it) }
                ?: uniqueArtists.firstOrNull()?.let { TopSearchResult.Artist(it) }
                ?: uniquePlaylists.firstOrNull()?.let { TopSearchResult.Playlist(it) }
            return RankedSearchResults(
                topResult = fallbackTop,
                songs = uniqueSongs,
                artists = uniqueArtists,
                albums = uniqueAlbums,
                playlists = uniquePlaylists,
                lyricHits = rankedLyrics.map { it.first },
                promoteAlbumsFirst = false,
                promoteLyricsFirst = false,
                personalContext = personal,
            )
        }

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
        val bestLyric = rankedLyrics.firstOrNull()

        // Album/EP intent boost: when the query matches an album/EP title closely (or explicitly
        // contains "album" / "ep" / "lp"), prioritize albums over individual songs.
        val explicitAlbumHint = ALBUM_HINT_RE.containsMatchIn(q)
        val albumTitleAffinity = bestAlbum?.let { titleAffinity(q, it.first.name) } ?: 0
        val albumScore = bestAlbum?.let { (album, base) ->
            val fullMatch = titleAffinity(q, "${album.name} ${album.artists}")
            when {
                explicitAlbumHint && albumTitleAffinity >= 500 -> base + 260
                albumTitleAffinity >= 900 || fullMatch >= 900 -> base + 200
                albumTitleAffinity >= 800 -> base + 140
                else -> base + 45
            }
        } ?: Int.MIN_VALUE

        val artistTitleAffinity = bestArtist?.let { titleAffinity(q, it.first.name) } ?: 0
        val artistScore = bestArtist?.let { (_, base) ->
            if (artistTitleAffinity >= 950) base + 120 else base + 20
        } ?: Int.MIN_VALUE

        val songTitleAffinity = bestSong?.let { titleAffinity(q, it.first.title) } ?: 0
        val songScore = bestSong?.second ?: Int.MIN_VALUE
        val playlistScore = bestPlaylist?.second ?: Int.MIN_VALUE

        val bestDirectTitleAffinity = maxOf(albumTitleAffinity, artistTitleAffinity, songTitleAffinity)
        val lyricHitScore = bestLyric?.let { (hit, score) ->
            when {
                hit.isExactBarMatch && bestDirectTitleAffinity < 880 -> score + 420
                hit.isExactBarMatch -> score + 90
                else -> score
            }
        } ?: Int.MIN_VALUE

        val candidates = listOfNotNull(
            bestLyric?.let { TopSearchResult.LyricHit(it.first) to lyricHitScore },
            bestAlbum?.let { TopSearchResult.Album(it.first) to albumScore },
            bestArtist?.let { TopSearchResult.Artist(it.first) to artistScore },
            bestSong?.let { TopSearchResult.Song(it.first) to songScore },
            bestPlaylist?.let { TopSearchResult.Playlist(it.first) to playlistScore },
        )
        val winner = candidates.maxByOrNull { it.second }?.first
        val promoteLyrics = winner is TopSearchResult.LyricHit
        val promoteAlbums = !promoteLyrics && (
            winner is TopSearchResult.Album ||
                explicitAlbumHint ||
                (bestAlbum != null && albumTitleAffinity >= 820)
            )

        return RankedSearchResults(
            topResult = winner,
            songs = rankedSongs.map { it.first },
            artists = rankedArtists.map { it.first },
            albums = rankedAlbums.map { it.first },
            playlists = rankedPlaylists.map { it.first },
            lyricHits = rankedLyrics.map { it.first },
            promoteAlbumsFirst = promoteAlbums,
            promoteLyricsFirst = promoteLyrics,
            personalContext = personal,
        )
    }

    /** Instant 0 ms offline + cached Library search for the Library scope toggle. */
    fun searchLocalLibrary(rawQuery: String): SearchResults {
        val likedSongs = runCatching { Api.LikedCache.tracks?.toList().orEmpty() }.getOrDefault(emptyList())
        val offlineSongs = runCatching {
            OfflineStore.tracks.values.toList()
                .filter { !it.isEpisode }
                .map { t ->
                    SongsModel(
                        id = t.trackId.hashCode() and 0x7fffffff,
                        title = t.title,
                        album = t.album,
                        singer = t.artist,
                        coverUri = OfflineStore.localCoverUri(t.trackId) ?: t.coverUrl,
                        url = "spotify:track:${t.trackId}",
                        spotifyTrackId = t.trackId,
                        durationMs = t.durationMs.toInt(),
                        albumId = t.albumId,
                    )
                }
        }.getOrDefault(emptyList())
        val cachedPlayedSongs = runCatching {
            com.music.spotui.soloist.SoloistSongCache.warmEntries(120)
                .filter { it.title.isNotBlank() && it.trackId.isNotBlank() }
                .map { e ->
                    SongsModel(
                        id = e.trackId.hashCode() and 0x7fffffff,
                        title = e.title,
                        album = e.album,
                        singer = e.artist,
                        coverUri = e.coverUrl,
                        url = e.trackUri.ifBlank { "spotify:track:${e.trackId}" },
                        spotifyTrackId = e.trackId,
                        durationMs = e.durationMs.toInt(),
                        albumId = e.albumId,
                    )
                }
        }.getOrDefault(emptyList())
        val albums = runCatching { Api.HomeCache.albums?.toList().orEmpty() }.getOrDefault(emptyList())
        val artists = runCatching { Api.HomeCache.artists?.toList().orEmpty() }.getOrDefault(emptyList())
        val playlists = runCatching {
            (Api.HomeCache.library?.toList().orEmpty() +
                Api.HomeCache.libraryRoot?.toList().orEmpty() +
                Api.HomeCache.folders.values.toList().flatten())
                .filter { it.isPlaylist && !it.isFolder }
        }.getOrDefault(emptyList())

        return filterLibraryResults(
            rawQuery = rawQuery,
            songs = (likedSongs + offlineSongs + cachedPlayedSongs),
            albums = albums,
            artists = artists,
            playlists = playlists,
        )
    }

    /** Pure filter over library collections; unit-tested on JVM without Android framework state. */
    internal fun filterLibraryResults(
        rawQuery: String,
        songs: List<SongsModel>,
        albums: List<AlbumsModel>,
        artists: List<ArtistsModel>,
        playlists: List<LibraryEntry>,
        lyricMatches: List<LyricSearchHit> = emptyList(),
    ): SearchResults {
        val q = normalize(rawQuery)
        if (q.isBlank()) return SearchResults()
        val tokens = q.split(' ').filter { it.length >= 2 }.ifEmpty { listOf(q) }

        fun matches(vararg fields: String): Boolean {
            val combined = normalize(fields.joinToString(" "))
            if (combined.isBlank()) return false
            if (combined.contains(q)) return true
            if (tokens.all { combined.contains(it) }) return true
            val words = combined.split(' ').filter { it.isNotEmpty() }
            if (q.length >= 3 && !q.contains(' ') && matchesInitials(q, words)) return true
            return tokens.all { tok ->
                combined.contains(tok) || words.any { w -> fuzzyWordMatch(tok, w) }
            }
        }

        val dedupedSongs = songs.distinctBy {
            it.spotifyTrackId.ifBlank { "${cleanTitle(it.title)}|${primaryArtist(it.singer)}" }
        }
        val matchedSongs = dedupedSongs.filter { song ->
            matches(song.title, song.singer, song.album)
        }
        val matchedAlbums = albums
            .distinctBy { it.spotifyId.ifBlank { "${normalize(it.name)}|${normalize(it.artists)}" } }
            .filter { matches(it.name, it.artists) }
        val matchedArtists = artists
            .distinctBy { it.id.ifBlank { normalize(it.name) } }
            .filter { matches(it.name) }
        val matchedPlaylists = playlists
            .distinctBy { it.spotifyId.ifBlank { "${normalize(it.name)}|${normalize(it.subtitle)}" } }
            .filter { matches(it.name, it.subtitle, it.artists) }
        val librarySongIds = matchedSongs.mapNotNull { it.spotifyTrackId.takeIf(String::isNotBlank) }.toHashSet()
        val librarySongPairs = matchedSongs.mapTo(HashSet()) { "${cleanTitle(it.title)}|${primaryArtist(it.singer)}" }
        val matchedLyrics = lyricMatches.filter { hit ->
            hit.isLibrary ||
                (hit.song.spotifyTrackId.isNotBlank() && hit.song.spotifyTrackId in librarySongIds) ||
                "${cleanTitle(hit.song.title)}|${primaryArtist(hit.song.singer)}" in librarySongPairs
        }

        return SearchResults(
            songs = matchedSongs,
            albums = matchedAlbums,
            artists = matchedArtists,
            playlists = matchedPlaylists,
            lyricMatches = matchedLyrics,
        )
    }

    /** Returns true when [song] is saved in Liked Songs, Library, or Offline Downloads. */
    fun isSongInLibrary(song: SongsModel): Boolean = buildPersonalContext().isSongSaved(song)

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

    private fun deduplicateLyrics(hits: List<LyricSearchHit>, personal: PersonalContext): List<LyricSearchHit> {
        val bestByPair = LinkedHashMap<String, LyricSearchHit>()
        for (hit in hits) {
            val pair = "${cleanTitle(hit.song.title)}|${primaryArtist(hit.song.singer)}"
            val enriched = hit.copy(isLibrary = hit.isLibrary || personal.isSongSaved(hit.song))
            val prev = bestByPair[pair]
            if (prev == null || isBetterLyricHit(enriched, prev)) {
                bestByPair[pair] = enriched
            }
        }
        return bestByPair.values.toList()
    }

    private fun isBetterLyricHit(candidate: LyricSearchHit, current: LyricSearchHit): Boolean {
        if (candidate.isLibrary != current.isLibrary) return candidate.isLibrary
        if (candidate.isExactBarMatch != current.isExactBarMatch) return candidate.isExactBarMatch
        if (candidate.song.explicit != current.song.explicit) return candidate.song.explicit
        return candidate.matchScore > current.matchScore
    }

    @Volatile private var cachedPersonalAtMs = 0L
    @Volatile private var cachedPersonalSignature = ""
    @Volatile private var cachedPersonal: PersonalContext? = null

    @Synchronized
    private fun buildPersonalContext(): PersonalContext {
        val now = System.currentTimeMillis()
        val libCount = runCatching { SongPlayer.library.size }.getOrDefault(0)
        val likedCount = runCatching { Api.LikedCache.tracks?.size ?: 0 }.getOrDefault(0)
        val offlineCount = runCatching { OfflineStore.tracks.size }.getOrDefault(0)
        val sig = "$libCount:$likedCount:$offlineCount"
        cachedPersonal?.let { cached ->
            if (sig == cachedPersonalSignature && now - cachedPersonalAtMs < 1_500L) return cached
        }

        val saved = HashSet<String>()
        val trackIds = HashSet<String>()
        val songKeys = HashSet<String>()
        val albumKeys = HashSet<String>()
        val artistNames = HashSet<String>()
        val downloaded = HashSet<String>()

        runCatching {
            for ((uri, kept) in SongPlayer.library.entries.toList()) {
                if (kept && uri.isNotBlank()) {
                    saved += uri
                    if (uri.startsWith("spotify:track:")) {
                        trackIds += uri.substringAfterLast(':')
                    }
                }
            }
        }
        runCatching {
            Api.LikedCache.tracks?.toList()?.forEach { t ->
                if (t.spotifyTrackId.isNotBlank()) trackIds += t.spotifyTrackId
                if (t.url.isNotBlank()) saved += t.url
                val key = "${cleanTitle(t.title)}|${primaryArtist(t.singer)}"
                if (key != "|") songKeys += key
                primaryArtist(t.singer).takeIf { it.isNotBlank() }?.let { artistNames += it }
            }
        }
        runCatching {
            for ((tid, t) in OfflineStore.tracks.entries.toList()) {
                downloaded += tid
                trackIds += tid
                val key = "${cleanTitle(t.title)}|${primaryArtist(t.artist)}"
                if (key != "|") songKeys += key
                primaryArtist(t.artist).takeIf { it.isNotBlank() }?.let { artistNames += it }
            }
        }
        runCatching {
            Api.HomeCache.albums?.toList()?.forEach { a ->
                if (a.spotifyId.isNotBlank()) saved += "spotify:album:${a.spotifyId}"
                val key = "${cleanTitle(a.name)}|${primaryArtist(a.artists)}"
                if (key != "|") albumKeys += key
                primaryArtist(a.artists).takeIf { it.isNotBlank() }?.let { artistNames += it }
            }
        }
        runCatching {
            Api.HomeCache.artists?.toList()?.forEach { ar ->
                if (ar.id.isNotBlank()) saved += "spotify:artist:${ar.id}"
                normalize(ar.name).takeIf { it.isNotBlank() }?.let { artistNames += it }
            }
        }
        runCatching {
            val allEntries = Api.HomeCache.library?.toList().orEmpty() +
                Api.HomeCache.libraryRoot?.toList().orEmpty() +
                Api.HomeCache.folders.values.toList().flatten()
            for (entry in allEntries) {
                if (entry.spotifyId.isNotBlank()) {
                    saved += if (entry.isPlaylist) "spotify:playlist:${entry.spotifyId}" else "spotify:album:${entry.spotifyId}"
                }
                if (entry.uri.isNotBlank()) saved += entry.uri
            }
        }

        val recentArtists = HashSet<String>()
        val recentTitles = HashSet<String>()
        runCatching {
            val ctx = Graph.app
            for (item in com.music.spotui.data.preferences.getRecentItems(ctx)) {
                val nName = normalize(item.name)
                val nSinger = normalize(item.singer)
                if (item.type == "artist" && nName.isNotBlank()) recentArtists += nName
                if (nSinger.isNotBlank()) recentArtists += nSinger
                if (nName.isNotBlank()) recentTitles += nName
            }
        }
        return PersonalContext(
            savedUris = saved,
            savedTrackIds = trackIds,
            savedSongKeys = songKeys,
            savedAlbumKeys = albumKeys,
            savedArtistNames = artistNames,
            downloadedTrackIds = downloaded,
            recentArtists = recentArtists,
            recentTitles = recentTitles,
        ).also { built ->
            cachedPersonal = built
            cachedPersonalSignature = sig
            cachedPersonalAtMs = now
        }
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
        val orderBonus = (20 - originalIndex).coerceAtLeast(0) * 6
        return maxOf(primary, combined) + orderBonus
    }

    private fun titleAffinity(q: String, rawTitle: String): Int {
        val t = normalize(rawTitle)
        if (t.isEmpty()) return 0
        val stripped = stripEditionSuffix(t)
        val words = t.split(' ').filter { it.isNotEmpty() }
        return when {
            t == q -> 1000
            stripped == q -> 950
            t.startsWith("$q ") || t.startsWith(q) -> 860
            stripped.startsWith(q) -> 800
            q.length >= 3 && t.contains(q) -> 600
            allWordsPresent(q, t) -> 520
            allWordPrefixesPresent(q, words) -> 480
            q.length >= 3 && !q.contains(' ') && matchesInitials(q, words) -> 440
            q.length >= 4 && words.any { fuzzyWordMatch(q, it) } -> 340
            else -> 120
        }
    }

    private fun allWordPrefixesPresent(q: String, words: List<String>): Boolean {
        val qWords = q.split(' ').filter { it.length >= 2 }
        if (qWords.isEmpty() || words.isEmpty()) return false
        return qWords.all { qw -> words.any { w -> w.startsWith(qw) || (qw.length >= 4 && fuzzyWordMatch(qw, w)) } }
    }

    private fun matchesInitials(q: String, words: List<String>): Boolean {
        if (words.size < q.length) return false
        var wi = 0
        for (ch in q) {
            while (wi < words.size && words[wi].firstOrNull() != ch) wi++
            if (wi >= words.size) return false
            wi++
        }
        return true
    }

    private fun fuzzyWordMatch(queryWord: String, candidateWord: String): Boolean {
        if (candidateWord.startsWith(queryWord)) return true
        if (queryWord.length < 4 || candidateWord.length < 3) return false
        val maxDist = if (queryWord.length >= 7) 2 else 1
        if (kotlin.math.abs(queryWord.length - candidateWord.length) > maxDist) return false
        return boundedEditDistance(queryWord, candidateWord, maxDist) <= maxDist
    }

    private fun boundedEditDistance(a: String, b: String, limit: Int): Int {
        val n = a.length
        val m = b.length
        if (kotlin.math.abs(n - m) > limit) return limit + 1
        var prev = IntArray(m + 1) { it }
        var curr = IntArray(m + 1)
        for (i in 1..n) {
            curr[0] = i
            var rowMin = curr[0]
            val ai = a[i - 1]
            for (j in 1..m) {
                val cost = if (ai == b[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
                if (curr[j] < rowMin) rowMin = curr[j]
            }
            if (rowMin > limit) return limit + 1
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[m]
    }

    private fun allWordsPresent(q: String, text: String): Boolean {
        val words = q.split(' ').filter { it.length >= 2 }
        if (words.isEmpty()) return false
        return words.all { text.contains(it) }
    }

    private fun stripEditionSuffix(norm: String): String =
        EDITION_SUFFIX_RE.replace(norm, "").trim()

    private fun cleanTitle(raw: String): String =
        stripEditionSuffix(normalize(raw))

    private fun primaryArtist(raw: String): String =
        normalize(raw.substringBefore(',').substringBefore('&').substringBefore("feat."))

    private fun normalize(raw: String): String =
        raw.lowercase()
            .replace("'", "")
            .replace("\u2019", "")
            .let { MULTI_SPACE_RE.replace(NON_ALNUM_RE.replace(it, " "), " ") }
            .trim()
}
