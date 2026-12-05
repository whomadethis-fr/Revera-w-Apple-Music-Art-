/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0:
 * data/canvas/AppleMusicCanvas.kt and CanvasArtwork.kt.
 */
package com.music.spotui.data.api

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/**
 * Apple Music's motion artwork (the catalogue's `editorialVideo`, HLS) for a song.
 *
 * Unofficial: the catalogue is read with the anonymous token Apple's own web player ships in its
 * script. Apple may change the page or refuse the token at any time; the lookup then finds nothing
 * and the player shows Spotify's Canvas or the cover. Every method blocks: call off the main thread.
 */
object AppleMusicArt {
    private const val AMP = "https://amp-api.music.apple.com/v1/catalog"
    private const val WEB = "https://music.apple.com"
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
    /** An exact artist and an exact title reach 25; anything under this matched on too little. */
    private const val MIN_SCORE = 12
    private const val TOKEN_RETRY_MS = 30L * 60 * 1000

    class Reply(val code: Int, val body: String?)

    /** A GET; tests answer in its place. */
    internal var get: (url: String, headers: Map<String, String>) -> Reply = ::httpGet

    private var token: String? = null
    private var tokenUntil = 0L
    private var retryAfter = 0L
    private val refused = HashSet<String>()

    /** The motion artwork's address for the song, or null. The tall (3:4) clip first: it fills a phone. */
    fun find(title: String, artist: String, album: String?, country: String = Locale.getDefault().country): String? {
        if (title.isBlank() || artist.isBlank()) return null
        val bearer = token() ?: return null
        val store = country.takeIf { it.length == 2 }?.lowercase(Locale.ROOT) ?: "us"
        val term = listOfNotNull(artist, title, album?.takeIf { it.isNotBlank() && !it.equals(title, true) }).joinToString(" ")
        val found = read("$AMP/$store/search?term=${enc(term)}&types=songs&limit=10&extend=editorialVideo&include=albums", bearer)
            ?: return null
        val hits = found.optJSONObject("results")?.optJSONObject("songs")?.optJSONArray("data").objects()
        val ranked = hits.mapNotNull { hit -> score(hit, title, artist, album)?.let { it to hit } }
            .filter { it.first >= MIN_SCORE }.sortedByDescending { it.first }
        val asked = HashSet<String>()
        for ((_, song) in ranked) {
            song.optJSONObject("attributes")?.optJSONObject("editorialVideo")?.let(::motionUrl)?.let { return it }
            val id = albumId(song)?.takeIf(asked::add) ?: continue
            val record = read("$AMP/$store/albums/$id?extend=editorialVideo", bearer)
                ?.optJSONArray("data").objects().firstOrNull()?.optJSONObject("attributes") ?: continue
            if (isCompilation(record.optString("name"))) continue
            record.optJSONObject("editorialVideo")?.let(::motionUrl)?.let { return it }
        }
        return null
    }

    /** How well a search hit matches, or null to refuse it. The artists must all be there. */
    internal fun score(song: JSONObject, title: String, artist: String, album: String?): Int? {
        val a = song.optJSONObject("attributes") ?: return null
        val name = a.optString("name")
        val albumName = a.optString("albumName")
        if (isCompilation(name) || isCompilation(albumName)) return null
        val wanted = artists(artist)
        val credited = artists(a.optString("artistName"))
        if (wanted.isEmpty() || !credited.containsAll(wanted)) return null
        var score = 10
        val want = fold(title)
        val got = fold(name)
        score += when {
            want.isEmpty() || got.isEmpty() -> -10
            got == want -> 15
            got.contains(want) || want.contains(got) -> 7
            else -> -10
        }
        if (!album.isNullOrBlank() && albumName.isNotBlank()) {
            val wa = fold(album)
            val ga = fold(albumName)
            if (wa.isNotEmpty() && ga.isNotEmpty()) score += if (ga == wa) 20 else if (ga.contains(wa) || wa.contains(ga)) 10 else 0
        }
        for (word in EDITIONS) {
            val inWanted = title.contains(word, true)
            val inHit = name.contains(word, true)
            if (inWanted && inHit) score += 5 else if (inHit) score -= 3
        }
        return score
    }

    internal fun motionUrl(video: JSONObject): String? =
        listOf("motionDetailTall", "motionTallVideo3x4", "motionDetailSquare", "motionSquareVideo1x1", "motionDetailRaw")
            .firstNotNullOfOrNull { key -> video.optJSONObject(key)?.optString("video")?.takeIf { it.startsWith("https://") } }

    private fun albumId(song: JSONObject): String? {
        val related = song.optJSONObject("relationships")?.optJSONObject("albums")?.optJSONArray("data")
            .objects().firstOrNull()?.optString("id")?.takeIf { it.isNotBlank() }
        if (related != null) return related.takeUnless { it.startsWith("pl.") }
        // The web address ends in the album id: .../album/<slug>/<id>?i=<song id>
        return song.optJSONObject("attributes")?.optString("url").orEmpty()
            .substringAfter("/album/", "").substringBefore("?").substringAfterLast("/")
            .takeIf { id -> id.isNotEmpty() && id.all(Char::isDigit) }
    }

    private val EDITIONS = listOf("deluxe", "expanded", "remastered", "remix", "version", "edit", "mix", "bonus")
    /** Playlists and mixes have motion artwork of their own, never the song's. */
    private val COMPILATIONS = listOf("playlist", "set list", "essentials", "dj mix", "mixed", "apple music", "today's hits", "session")
    private fun isCompilation(name: String) = name.lowercase(Locale.ROOT).let { n -> COMPILATIONS.any(n::contains) }

    private val marks = Regex("\\p{Mn}+")
    private val punctuation = Regex("[^\\p{L}\\p{N}\\s]")
    private val spaces = Regex("\\s+")
    /** Case, accents and punctuation folded away; letters of every script are kept. */
    internal fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "")
        .lowercase(Locale.ROOT).replace(punctuation, " ").replace(spaces, " ").trim()

    private val separators = Regex(
        "(?:\\s*,\\s*|\\s*&\\s*|\\s+×\\s+|\\s+x\\s+|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bfeaturing\\b|\\bwith\\b)",
        RegexOption.IGNORE_CASE,
    )
    internal fun artists(raw: String): Set<String> = raw.split(separators).map(::fold).filter { it.isNotEmpty() }.toSet()

    /** The web player's anonymous token, kept until shortly before it expires. */
    @Synchronized
    private fun token(): String? {
        val now = System.currentTimeMillis()
        token?.let { if (now < tokenUntil - 60_000) return it }
        if (now < retryAfter) return null
        val browser = mapOf("User-Agent" to UA)
        val html = get("$WEB/us/browse", browser).body.orEmpty()
        val scripts = Regex("""/assets/index(?:-legacy)?[~-][A-Za-z0-9_-]+\.js""").findAll(html).map { it.value }.distinct()
        for (path in scripts) {
            val script = get("$WEB$path", browser).body ?: continue
            val usable = Regex("""ey[A-Za-z0-9_-]+\.ey[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""").findAll(script)
                .map { it.value }.distinct().filter { it !in refused }
                .mapNotNull { jwt -> expiry(jwt)?.let { jwt to it } }.filter { it.second > now }.toList()
            // The script holds several tokens; the web player's own names itself.
            val (jwt, until) = usable.firstOrNull { decoded(it.first, 0).contains("WebPlayKid") || decoded(it.first, 1).contains("AMPWebPlay") }
                ?: usable.firstOrNull() ?: continue
            token = jwt
            tokenUntil = until
            return jwt
        }
        // Not asked again for every song when the page has changed.
        retryAfter = now + TOKEN_RETRY_MS
        return null
    }

    private fun decoded(jwt: String, part: Int): String =
        runCatching { String(java.util.Base64.getUrlDecoder().decode(jwt.split(".")[part]), Charsets.UTF_8) }.getOrDefault("")

    private fun expiry(jwt: String): Long? =
        Regex("\"exp\"\\s*:\\s*(\\d+)").find(decoded(jwt, 1))?.groupValues?.get(1)?.toLongOrNull()?.times(1000)

    /** A catalogue read; a refused token is struck off and the next lookup reads another. */
    private fun read(url: String, bearer: String): JSONObject? {
        val reply = get(url, mapOf("Authorization" to "Bearer $bearer", "Origin" to WEB, "Referer" to "$WEB/", "User-Agent" to UA))
        if (reply.code == 401) synchronized(this) {
            refused += bearer
            if (token == bearer) token = null
        }
        return reply.body?.let { runCatching { JSONObject(it) }.getOrNull() }
    }

    /** Tests: forget the token. */
    @Synchronized
    internal fun reset() { token = null; tokenUntil = 0; retryAfter = 0; refused.clear() }

    private fun httpGet(url: String, headers: Map<String, String>): Reply = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 6_000
            conn.readTimeout = 8_000
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            val code = conn.responseCode
            Reply(code, if (code == 200) conn.inputStream.bufferedReader().use { it.readText() } else null)
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(Reply(0, null))

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
