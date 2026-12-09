/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.api

import app.myspoti.host.android.MyspotiRuntime
import com.music.spotui.data.entity.SongsModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** A song matched by a searched lyric line along with the matching snippet. */
data class LyricSearchHit(
    val song: SongsModel,
    val snippet: String,
)

/**
 * Lightweight, cached lyrics search backed by LRCLIB so users can search by remembered lyrics
 * without slowing down or cluttering normal title/artist/album results.
 */
object LyricsSearch {

    private const val MAX_HITS = 3
    private const val CACHE_SIZE = 24
    private const val TIMEOUT_MS = 2_400L

    private val cache = object : LinkedHashMap<String, List<LyricSearchHit>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<LyricSearchHit>>) = size > CACHE_SIZE
    }

    /**
     * Searches lyrics for [rawQuery] when the query looks like a lyric phrase (at least 2 words
     * or >= 8 characters), returning up to [MAX_HITS] playable tracks with matched lyric snippets.
     */
    suspend fun search(
        rawQuery: String,
        existingSongs: List<SongsModel>,
        mapper: (app.myspoti.api.Track) -> SongsModel,
    ): List<LyricSearchHit> {
        val query = rawQuery.trim()
        val words = query.split(Regex("\\s+")).filter { it.length >= 2 }
        if (query.length < 5 || (words.size < 2 && query.length < 9)) return emptyList()

        val key = query.lowercase()
        synchronized(cache) { cache[key] }?.let { return it }

        val hits = withTimeoutOrNull(TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                val rawMatches = fetchLrcLib(query)
                if (rawMatches.isEmpty()) return@withContext emptyList()

                val out = ArrayList<LyricSearchHit>(MAX_HITS)
                val seenIds = HashSet<String>()

                for (entry in rawMatches) {
                    if (out.size >= MAX_HITS) break
                    val normTitle = normalize(entry.trackName)
                    val normArtist = normalize(entry.artistName)
                    if (normTitle.isBlank()) continue

                    // First try matching an already-fetched Spotify track (zero extra network calls).
                    val localMatch = existingSongs.firstOrNull { song ->
                        val st = normalize(song.title)
                        val sa = normalize(song.singer)
                        (st == normTitle || st.contains(normTitle) || normTitle.contains(st)) &&
                            (normArtist.isBlank() || sa.contains(normArtist) || normArtist.contains(sa))
                    }

                    val resolvedSong = localMatch ?: runCatching {
                        val lookupQ = "${entry.trackName} ${entry.artistName}".trim()
                        MyspotiRuntime.api.search.tracks(lookupQ, limit = 2).items
                            .firstOrNull()
                            ?.let(mapper)
                    }.getOrNull() ?: continue

                    val dedupKey = resolvedSong.spotifyTrackId.ifBlank { "${normalize(resolvedSong.title)}|${normalize(resolvedSong.singer)}" }
                    if (!seenIds.add(dedupKey)) continue

                    out += LyricSearchHit(song = resolvedSong, snippet = entry.snippet)
                }
                out
            }
        }.orEmpty()

        synchronized(cache) { cache[key] = hits }
        return hits
    }

    private data class RawLrcMatch(
        val trackName: String,
        val artistName: String,
        val snippet: String,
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
            val normQ = normalize(query)
            val qTokens = normQ.split(' ').filter { it.length >= 2 }
            val out = ArrayList<RawLrcMatch>(6)
            val seen = HashSet<String>()
            for (i in 0 until minOf(arr.length(), 12)) {
                val obj = arr.optJSONObject(i) ?: continue
                val track = obj.optString("trackName").trim()
                val artist = obj.optString("artistName").trim()
                val plain = obj.optString("plainLyrics").ifBlank { obj.optString("syncedLyrics") }
                if (track.isBlank() || plain.isBlank()) continue
                val snippet = extractMatchingSnippet(plain, normQ, qTokens) ?: continue
                val sig = "${normalize(track)}|${normalize(artist)}"
                if (!seen.add(sig)) continue
                out += RawLrcMatch(track, artist, snippet)
                if (out.size >= 5) break
            }
            out
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(emptyList())

    private fun extractMatchingSnippet(rawLyrics: String, normQuery: String, tokens: List<String>): String? {
        val lines = rawLyrics.lineSequence()
            .map { it.replace(Regex("\\[\\d{1,2}:\\d{2}(?:\\.\\d{1,3})?\\]"), "").trim() }
            .filter { it.length in 4..160 }
            .toList()
        if (lines.isEmpty()) return null

        // Direct substring match on a single line is strongest.
        lines.firstOrNull { normalize(it).contains(normQuery) }?.let { return it }

        // Otherwise look for a line (or adjacent pair) containing most query tokens.
        val minNeeded = if (tokens.size <= 2) tokens.size else (tokens.size * 2 + 2) / 3
        for (i in lines.indices) {
            val lineNorm = normalize(lines[i])
            if (tokens.count { lineNorm.contains(it) } >= minNeeded) return lines[i]
            if (i + 1 < lines.size) {
                val pair = "${lines[i]} / ${lines[i + 1]}"
                val pairNorm = normalize(pair)
                if (tokens.count { pairNorm.contains(it) } >= minNeeded) return pair
            }
        }
        return null
    }

    private fun normalize(raw: String): String =
        raw.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}
