/*
 * Response parsing adapted from Square (https://github.com/Lelonio/Square), GPL-3.0:
 * backend/lyrics/SpicyLyrics.kt. API: https://developers.spicylyrics.org/docs
 */
package com.music.spotui.data.api

import com.music.spotui.data.entity.LyricLine
import com.music.spotui.data.entity.LyricWord
import com.music.spotui.data.entity.Lyrics
import com.music.spotui.data.entity.LyricsCredit
import org.json.JSONArray
import org.json.JSONObject

/**
 * Spicy Lyrics' official API, with the listener's own publishable key (`sl_pk_...`, its
 * application set to accept requests without an Origin header, which an app has none of).
 * Their terms (developers.spicylyrics.org/terms): no secret key in an app, no borrowed Origin,
 * the provider and the sync's authors shown with the lyrics, nothing kept past 30 days.
 */
object SpicyLyrics {
    const val PROVIDER = "Spicy Lyrics"
    private const val API = "https://api.spicylyrics.org/v1/lyrics"
    private val spotifyId = Regex("[0-9A-Za-z]{22}")

    /** A key the app may use: a publishable one. A secret key (`sl_sk_`) belongs on a server. */
    fun usableKey(key: String): Boolean = key.trim().let { it.startsWith("sl_pk_") && it.length > 6 && it.none(Char::isWhitespace) }

    fun url(trackId: String): String? = trackId.takeIf(spotifyId::matches)?.let { "$API/$it" }

    fun isFrom(lyrics: Lyrics): Boolean = lyrics.provider?.contains(PROVIDER) == true

    /** The lyrics in an answer ([json] is the whole of it), or null when it holds none. */
    fun parse(json: JSONObject): Lyrics? {
        val body = json.optJSONObject("Body") ?: json
        val type = body.optString("Type")
        val items = body.optJSONArray(if (type == "Static") "Lines" else "Content").objects()
        // Duets: the second singer's lines are marked as aligned to the other side.
        val duet = items.any { it.optBoolean("OppositeAligned") }
        fun voice(o: JSONObject): Int? = if (!duet) null else if (o.optBoolean("OppositeAligned")) 2 else 1
        val lines = when (type) {
            "Syllable" -> items.mapNotNull { syllableLine(it, voice(it)) }
            "Line" -> items.mapNotNull { line ->
                val text = line.optString("Text").trim()
                val start = ms(line, "StartTime")
                if (text.isEmpty() || start == null) null else LyricLine(start, text, voice = voice(line))
            }
            "Static" -> items.mapNotNull { line -> line.optString("Text").trim().ifEmpty { null }?.let { LyricLine(0L, it) } }
            else -> emptyList()
        }
        if (lines.isEmpty()) return null
        val source = body.optString("source")
        val name = when (source) {
            "spicy_lyrics" -> PROVIDER
            "apple_music" -> "Apple Music · $PROVIDER"
            "spotify" -> "Spotify · $PROVIDER"
            else -> "$PROVIDER (source unknown)"
        }
        return Lyrics(lines, synced = type != "Static", provider = name, credits = if (source == "spicy_lyrics") credits(body) else emptyList())
    }

    private class Sung(val text: String, val words: List<LyricWord>)

    /** A voice's syllables: those of one word are written together, each timed on its own. */
    private fun sung(vocal: JSONObject): Sung? {
        val text = StringBuilder()
        val words = ArrayList<LyricWord>()
        val syllables = vocal.optJSONArray("Syllables").objects()
        for ((i, s) in syllables.withIndex()) {
            val piece = s.optString("Text").trim()
            if (piece.isEmpty()) continue
            val gap = if (s.optBoolean("IsPartOfWord") || i == syllables.lastIndex) "" else " "
            text.append(piece).append(gap)
            val start = ms(s, "StartTime") ?: continue
            words += LyricWord(start, ms(s, "EndTime") ?: 0L, piece + gap)
        }
        return text.toString().trim().ifEmpty { null }?.let { Sung(it, words) }
    }

    private fun syllableLine(item: JSONObject, voice: Int?): LyricLine? {
        val lead = item.optJSONObject("Lead") ?: return null
        val main = sung(lead) ?: return null
        val start = ms(lead, "StartTime") ?: main.words.firstOrNull()?.startMs ?: return null
        val back = item.optJSONArray("Background").objects().mapNotNull(::sung)
        return LyricLine(
            start, main.text, main.words.ifEmpty { null }, voice = voice,
            background = back.joinToString(" ") { it.text }.removeSurrounding("(", ")").ifEmpty { null },
            backgroundWords = back.flatMap { it.words }.ifEmpty { null },
        )
    }

    private fun credits(body: JSONObject): List<LyricsCredit> {
        val attribution = body.optJSONObject("UploadAttribution") ?: return emptyList()
        fun credit(key: String, role: LyricsCredit.Role): LyricsCredit? {
            val who = attribution.optJSONObject(key) ?: return null
            val name = who.optString("username").takeIf { it.isNotBlank() && it != "null" } ?: return null
            return LyricsCredit(role, name, who.optString("url").takeIf { it.startsWith("https://") })
        }
        return listOfNotNull(credit("Maker", LyricsCredit.Role.MAKER), credit("Uploader", LyricsCredit.Role.UPLOADER))
    }

    private fun ms(o: JSONObject, key: String): Long? =
        o.optDouble(key, Double.NaN).takeIf { !it.isNaN() }?.let { (it * 1000).toLong() }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
