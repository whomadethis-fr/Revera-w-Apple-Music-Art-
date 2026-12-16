/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.api

import app.myspoti.host.android.MyspotiRuntime
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.offline.OfflineStore
import com.music.spotui.di.SongPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** A song matched by a searched lyric line along with the matching bar-for-bar snippet. */
data class LyricSearchHit(
    val song: SongsModel,
    val snippet: String,
    val matchScore: Int = 0,
    val isExactBarMatch: Boolean = false,
    val isLibrary: Boolean = false,
)

internal data class LyricMatchScore(
    val snippet: String,
    val score: Int,
    val isExactBarMatch: Boolean,
)

/**
 * Lightweight, cached lyrics search backed by LRCLIB so users can search bar-for-bar by
 * remembered lyrics, deduplicating explicit/clean pairs and preferring tracks in the user's library.
 */
object LyricsSearch {

    private const val MAX_HITS = 10
    private const val CACHE_SIZE = 32
    private const val TIMEOUT_MS = 2_800L

    private val TIMESTAMP_RE = Regex("\\[\\d{1,2}:\\d{2}(?:[.:]\\d{1,3})?\\]")
    private val NON_ALNUM_RE = Regex("[^a-z0-9\\s]")
    private val MULTI_SPACE_RE = Regex("\\s+")
    private val EDITION_SUFFIX_RE = Regex("\\s*(?:\\(|\\[|-)?\\s*(?:explicit|clean|deluxe|remaster(?:ed)?|album version|radio edit|version).*$")

    private val cache = object : LinkedHashMap<String, List<LyricSearchHit>>(36, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<LyricSearchHit>>) = size > CACHE_SIZE
    }

    /**
     * Searches lyrics for [rawQuery] when the query looks like a lyric phrase (at least 2 words
     * or >= 8 characters), returning up to [MAX_HITS] playable deduplicated tracks with matched snippets.
     */
    suspend fun search(
        rawQuery: String,
        existingSongs: List<SongsModel>,
        mapper: (app.myspoti.api.Track) -> SongsModel,
    ): List<LyricSearchHit> {
        val query = rawQuery.trim()
        val words = canonicalWords(query).filter { it.length >= 2 }
        if (query.length < 5 || (words.size < 2 && query.length < 9)) return emptyList()

        val key = query.lowercase()
        synchronized(cache) { cache[key] }?.let { return it }

        val hits = withTimeoutOrNull(TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                val rawMatches = fetchLrcLib(query)
                if (rawMatches.isEmpty()) return@withContext emptyList()

                val likedTracks = Api.LikedCache.tracks.orEmpty()
                val localPool = (likedTracks + existingSongs)
                    .distinctBy { it.spotifyTrackId.ifBlank { "${normalize(it.title)}|${normalize(it.singer)}" } }
                val libraryTrackIds = buildLibraryTrackIdSet()

                val sem = Semaphore(4)
                val resolvedEntries = coroutineScope {
                    rawMatches.map { entry ->
                        async {
                            if (normalize(entry.trackName).isBlank()) return@async null
                            val resolvedSong = sem.withPermit {
                                resolvePlayableSong(
                                    trackName = entry.trackName,
                                    artistName = entry.artistName,
                                    localPool = localPool,
                                    libraryTrackIds = libraryTrackIds,
                                    mapper = mapper,
                                )
                            } ?: return@async null
                            entry to resolvedSong
                        }
                    }.awaitAll()
                }

                val out = ArrayList<LyricSearchHit>(MAX_HITS)
                val seenIds = HashSet<String>()
                val seenTrackArtists = HashSet<String>()

                for (pair in resolvedEntries) {
                    val (entry, resolvedSong) = pair ?: continue
                    if (out.size >= MAX_HITS) break

                    val tid = resolvedSong.spotifyTrackId
                    val dedupId = tid.ifBlank { "${cleanTitle(resolvedSong.title)}|${primaryArtist(resolvedSong.singer)}" }
                    val dedupPair = "${cleanTitle(resolvedSong.title)}|${primaryArtist(resolvedSong.singer)}"
                    if (!seenIds.add(dedupId) || !seenTrackArtists.add(dedupPair)) continue

                    val inLib = isSongInLibrary(resolvedSong, libraryTrackIds)
                    out += LyricSearchHit(
                        song = resolvedSong,
                        snippet = entry.score.snippet,
                        matchScore = entry.score.score,
                        isExactBarMatch = entry.score.isExactBarMatch,
                        isLibrary = inLib,
                    )
                }
                out.sortedWith(
                    compareByDescending<LyricSearchHit> { it.isExactBarMatch }
                        .thenByDescending { it.isLibrary }
                        .thenByDescending { it.matchScore }
                        .thenByDescending { it.song.explicit },
                )
            }
        }.orEmpty()

        synchronized(cache) { cache[key] = hits }
        return hits
    }

    internal fun scoreLyricMatch(rawLyrics: String, rawQuery: String): LyricMatchScore? {
        val lines = rawLyrics.lineSequence()
            .map { TIMESTAMP_RE.replace(it, "").trim() }
            .filter { it.length in 3..180 }
            .toList()
        if (lines.isEmpty()) return null

        val qWords = canonicalWords(rawQuery)
        val qJoined = qWords.joinToString(" ")
        if (qJoined.isBlank()) return null
        val meaningfulTokens = qWords.filter { it.length >= 2 }.ifEmpty { qWords }
        val minNeeded = if (meaningfulTokens.size <= 2) meaningfulTokens.size else (meaningfulTokens.size * 2 + 2) / 3

        var best: LyricMatchScore? = null
        fun consider(candidate: LyricMatchScore) {
            if (best == null || candidate.score > best!!.score) {
                best = candidate
            }
        }

        for (i in lines.indices) {
            val line = lines[i]
            val lineWords = canonicalWords(line)
            val lineJoined = lineWords.joinToString(" ")
            val twoLineSnippet = if (i + 1 < lines.size && lines[i + 1].length <= 80 && line.length <= 72) {
                "$line\n${lines[i + 1]}"
            } else {
                line
            }

            if (lineJoined == qJoined) {
                consider(LyricMatchScore(twoLineSnippet, 1000, isExactBarMatch = true))
                continue
            }
            if (qWords.size >= 2 && lineJoined.contains(qJoined)) {
                consider(LyricMatchScore(twoLineSnippet, 940 + minOf(qWords.size, 10) * 5, isExactBarMatch = true))
                continue
            }

            val lineContig = longestContiguousOverlap(qWords, lineWords)
            if (lineContig >= minOf(qWords.size, 3) && (lineContig >= 4 || lineContig * 100 / qWords.size.coerceAtLeast(1) >= 65)) {
                consider(LyricMatchScore(twoLineSnippet, 860 + lineContig * 14, isExactBarMatch = true))
            } else {
                val hits = meaningfulTokens.count { token -> lineWords.any { w -> w == token || (token.length >= 4 && w.contains(token)) } }
                if (hits >= minNeeded) {
                    consider(LyricMatchScore(twoLineSnippet, 480 + (hits * 220 / meaningfulTokens.size.coerceAtLeast(1)), isExactBarMatch = false))
                }
            }

            if (i + 1 < lines.size) {
                val nextLine = lines[i + 1]
                val pairText = "$line\n$nextLine"
                val pairWords = canonicalWords("$line $nextLine")
                val pairJoined = pairWords.joinToString(" ")
                if (pairJoined == qJoined) {
                    consider(LyricMatchScore(pairText, 970, isExactBarMatch = true))
                } else if (qWords.size >= 2 && pairJoined.contains(qJoined)) {
                    consider(LyricMatchScore(pairText, 910 + minOf(qWords.size, 10) * 4, isExactBarMatch = true))
                } else {
                    val pairContig = longestContiguousOverlap(qWords, pairWords)
                    if (pairContig >= minOf(qWords.size, 4) && pairContig * 100 / qWords.size.coerceAtLeast(1) >= 65) {
                        consider(LyricMatchScore(pairText, 830 + pairContig * 12, isExactBarMatch = true))
                    } else {
                        val pairHits = meaningfulTokens.count { token -> pairWords.any { w -> w == token || (token.length >= 4 && w.contains(token)) } }
                        if (pairHits >= minNeeded) {
                            consider(LyricMatchScore(pairText, 440 + (pairHits * 200 / meaningfulTokens.size.coerceAtLeast(1)), isExactBarMatch = false))
                        }
                    }
                }
            }
        }
        return best
    }

    private fun longestContiguousOverlap(queryWords: List<String>, lineWords: List<String>): Int {
        if (queryWords.isEmpty() || lineWords.isEmpty()) return 0
        var maxRun = 0
        for (qi in queryWords.indices) {
            for (li in lineWords.indices) {
                if (queryWords[qi] != lineWords[li]) continue
                var run = 0
                while (qi + run < queryWords.size && li + run < lineWords.size && queryWords[qi + run] == lineWords[li + run]) {
                    run++
                }
                if (run > maxRun) maxRun = run
            }
        }
        return maxRun
    }

    private suspend fun resolvePlayableSong(
        trackName: String,
        artistName: String,
        localPool: List<SongsModel>,
        libraryTrackIds: Set<String>,
        mapper: (app.myspoti.api.Track) -> SongsModel,
    ): SongsModel? {
        val normTitle = cleanTitle(trackName)
        val normArtist = primaryArtist(artistName)
        val poolCandidates = localPool.filter { song ->
            val st = cleanTitle(song.title)
            val sa = normalize(song.singer)
            (st == normTitle || st.contains(normTitle) || normTitle.contains(st)) &&
                (normArtist.isBlank() || sa.contains(normArtist) || normArtist.contains(primaryArtist(song.singer)))
        }
        if (poolCandidates.isNotEmpty()) {
            return poolCandidates.maxWithOrNull(
                compareBy<SongsModel> { isSongInLibrary(it, libraryTrackIds) }
                    .thenBy { cleanTitle(it.title) == normTitle }
                    .thenBy { it.explicit },
            )
        }
        val lookupQ = "$trackName $artistName".trim()
        val searched = runCatching {
            MyspotiRuntime.api.search.tracks(lookupQ, limit = 4).items.map(mapper)
        }.getOrDefault(emptyList())
        return searched.maxWithOrNull(
            compareBy<SongsModel> { isSongInLibrary(it, libraryTrackIds) }
                .thenBy { cleanTitle(it.title) == normTitle }
                .thenBy { primaryArtist(it.singer) == normArtist }
                .thenBy { it.explicit },
        )
    }

    private fun buildLibraryTrackIdSet(): Set<String> {
        val ids = HashSet<String>()
        runCatching {
            for ((uri, kept) in SongPlayer.library) {
                if (kept && uri.isNotBlank()) ids += uri.substringAfterLast(':')
            }
        }
        runCatching {
            Api.LikedCache.tracks?.forEach { t ->
                if (t.spotifyTrackId.isNotBlank()) ids += t.spotifyTrackId
            }
        }
        runCatching {
            ids += OfflineStore.tracks.keys
        }
        return ids
    }

    private fun isSongInLibrary(song: SongsModel, libraryTrackIds: Set<String>): Boolean {
        if (song.spotifyTrackId.isNotBlank() && song.spotifyTrackId in libraryTrackIds) return true
        val uriId = song.url.substringAfterLast(':')
        return uriId.isNotBlank() && uriId in libraryTrackIds
    }

    private data class RawLrcMatch(
        val trackName: String,
        val artistName: String,
        val score: LyricMatchScore,
    )

    private fun fetchLrcLib(query: String): List<RawLrcMatch> = runCatching {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = URL("https://lrclib.net/api/search?q=$encoded")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 1_600
            readTimeout = 1_800
            setRequestProperty("User-Agent", "Revera/1.0 (Android)")
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching emptyList()
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(body)
            val bestBySig = LinkedHashMap<String, RawLrcMatch>()
            for (i in 0 until minOf(arr.length(), 18)) {
                val obj = arr.optJSONObject(i) ?: continue
                val track = obj.optString("trackName").trim()
                val artist = obj.optString("artistName").trim()
                val plain = obj.optString("plainLyrics").ifBlank { obj.optString("syncedLyrics") }
                if (track.isBlank() || plain.isBlank()) continue
                val matchScore = scoreLyricMatch(plain, query) ?: continue
                val sig = "${cleanTitle(track)}|${primaryArtist(artist)}"
                val candidate = RawLrcMatch(track, artist, matchScore)
                val existing = bestBySig[sig]
                if (existing == null || matchScore.score > existing.score.score) {
                    bestBySig[sig] = candidate
                }
            }
            bestBySig.values
                .sortedByDescending { it.score.score }
                .take(12)
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(emptyList())

    internal fun canonicalWords(raw: String): List<String> =
        raw.lowercase()
            .replace("'", "")
            .replace("\u2019", "")
            .replace(NON_ALNUM_RE, " ")
            .trim()
            .split(MULTI_SPACE_RE)
            .filter { it.isNotEmpty() }
            .map { if (it == "because") "cause" else it }

    internal fun cleanTitle(raw: String): String =
        normalize(EDITION_SUFFIX_RE.replace(raw.lowercase(), ""))

    internal fun primaryArtist(raw: String): String =
        normalize(raw.substringBefore(',').substringBefore('&').substringBefore("feat."))

    private fun normalize(raw: String): String =
        raw.lowercase()
            .replace("'", "")
            .replace("\u2019", "")
            .replace(NON_ALNUM_RE, " ")
            .replace(MULTI_SPACE_RE, " ")
            .trim()
}
