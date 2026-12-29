// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.video

import android.util.Log
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Resolved YouTube music video match for a playing track (Mode A — True Switch to Video).
 * Keeps ranked fallback IDs in case the primary video blocks third-party embedding.
 */
data class ReveraMusicVideoMatch(
    val trackKey: String,
    val videoId: String,
    val fallbackVideoIds: List<String> = emptyList(),
    val title: String,
    val channel: String,
    val durationSec: Int,
) {
    val allVideoIds: List<String>
        get() = (listOf(videoId) + fallbackVideoIds).distinct()
}

/**
 * Strictly resolves OFFICIAL artist Music Videos for a track.
 * Rejects fan pages, random re-uploaders, Topic art tracks, static visualizers,
 * lyric videos, audio-only uploads, covers, remixes, live clips, and reactions.
 * Returns null if no verified official artist music video exists.
 */
object ReveraMusicVideoResolver {
    private const val TAG = "ReveraMusicVideo"
    private const val SEARCH_URL = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private const val MAX_CACHE_ENTRIES = 200

    private val client by lazy {
        com.music.spotui.data.AppHttp.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private class CachedEntry(val match: ReveraMusicVideoMatch?)
    private val cache = ConcurrentHashMap<String, CachedEntry>()

    private val bracketCleanup = Regex(
        """[\(\[\{][^)\]\}]*(?:feat\.?|ft\.?|with |remaster|deluxe|bonus|explicit|clean|version|radio edit)[^)\]\}]*[\)\]\}]""",
        RegexOption.IGNORE_CASE,
    )
    private val extraSpaces = Regex("""\s+""")

    private val hardRejectTitleRegex = Regex(
        """(?i)\b(lyrics?|paroles|letra|testo|sub\s*espa[nñ]ol|subtitulad[oa]|traducid[oa]|traduction|official\s+audio|audio\s+only|audio\s+officiel|visuali[sz]er|reaction|reacts|cover|karaok[eé]|instrumental|nightcore|8d\s*audio|slowed|sped\s*up|reverb|teaser|trailer|behind\s+the\s+scenes|making\s+of|fan\s*made|fanmade|fan\s*video|amv|gmv|tribute|mashup|bootleg|choreography|dance\s+practice|1\s*hour|loop)\b|\((?:audio|lyrics?)\)|\[(?:audio|lyrics?)]""",
    )
    private val conditionalLiveRegex = Regex("""(?i)\b(live|concert|session|tour\s+video|unplugged|acoustic)\b""")
    private val conditionalRemixRegex = Regex("""(?i)\bremix\b""")
    private val fanChannelRegex = Regex(
        """(?i)\b(fans?|fanpage|fan\s*club|lyrics?|paroles|subs|subtitles|edits?|amv|tribute|reupload|unofficial|updates?|daily|stan|karaoke|covers?)\b""",
    )
    private val officialMvTitleRegex = Regex(
        """(?i)\b(official\s+(?:music\s+)?video|music\s+video|clip\s+officiel|vid[eé]o\s+officielle|video\s+oficial|vid[eé]oclip|videoclip|m/v)\b|\(mv\)|\[mv]|\bmv\b""",
    )

    fun trackKey(trackUri: String, title: String, artist: String): String {
        val cleanUri = trackUri.substringBefore('|').trim()
        return if (cleanUri.isNotBlank()) cleanUri else "${title.trim().lowercase(Locale.US)}|${artist.trim().lowercase(Locale.US)}"
    }

    fun peekCache(trackKey: String): ReveraMusicVideoMatch? = cache[trackKey]?.match

    suspend fun resolve(
        trackUri: String,
        title: String,
        artist: String,
        durationMs: Long,
    ): ReveraMusicVideoMatch? = withContext(Dispatchers.IO) {
        val key = trackKey(trackUri, title, artist)
        cache[key]?.let { return@withContext it.match }

        val cleanTitle = cleanTrackTitle(title)
        val artists = extractArtists(artist)
        val primaryArtist = artists.firstOrNull().orEmpty()
        if (cleanTitle.isBlank() || primaryArtist.isBlank()) {
            cacheResult(key, null)
            return@withContext null
        }

        val candidates = runCatching {
            searchYouTube("$cleanTitle $primaryArtist official music video")
        }.onFailure {
            Log.w(TAG, "YouTube video search failed for '$cleanTitle': ${it.message}")
        }.getOrDefault(emptyList())

        val expectedSec = (durationMs / 1000L).toInt().coerceAtLeast(0)
        val preFiltered = candidates
            .mapNotNull { c ->
                val score = scoreCandidate(c, cleanTitle, artists, title, expectedSec)
                if (score >= 50) c to score else null
            }
            .sortedByDescending { it.second }
            .take(5)

        val verified = ArrayList<Candidate>(3)
        for ((cand, _) in preFiltered) {
            if (verifyOfficialMusicVideo(cand, cleanTitle, artists, title, expectedSec)) {
                verified.add(cand)
                if (verified.size >= 3) break
            }
        }

        // Strict guarantee: NEVER play any fallback or unverified video if no official MV was verified.
        val match = verified.firstOrNull()?.let { top ->
            ReveraMusicVideoMatch(
                trackKey = key,
                videoId = top.videoId,
                fallbackVideoIds = verified.drop(1).map { it.videoId }.distinct(),
                title = top.title,
                channel = top.channel,
                durationSec = top.durationSec,
            )
        }

        cacheResult(key, match)
        match
    }

    private fun cacheResult(key: String, match: ReveraMusicVideoMatch?) {
        if (cache.size >= MAX_CACHE_ENTRIES) {
            cache.clear()
        }
        cache[key] = CachedEntry(match)
    }

    private data class Candidate(
        val videoId: String,
        val title: String,
        val channel: String,
        val durationSec: Int,
        val isVerifiedArtist: Boolean,
    )

    private fun searchYouTube(query: String): List<Candidate> {
        val payload = JSONObject()
            .put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject()
                        .put("clientName", "WEB")
                        .put("clientVersion", "2.20250101.00.00")
                        .put("hl", "en")
                        .put("gl", "US"),
                ),
            )
            .put("query", query)
            // Filter: Videos only ("EgIQAQ==")
            .put("params", "EgIQAQ==")

        val request = Request.Builder()
            .url(SEARCH_URL)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string().orEmpty()
            if (body.isBlank()) return emptyList()
            val root = JSONObject(body)
            val sections = root
                .optJSONObject("contents")
                ?.optJSONObject("twoColumnSearchResultsRenderer")
                ?.optJSONObject("primaryContents")
                ?.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents")
                ?: return emptyList()

            val out = ArrayList<Candidate>(14)
            for (i in 0 until sections.length()) {
                val items = sections.optJSONObject(i)
                    ?.optJSONObject("itemSectionRenderer")
                    ?.optJSONArray("contents")
                    ?: continue
                for (j in 0 until items.length()) {
                    val vr = items.optJSONObject(j)?.optJSONObject("videoRenderer") ?: continue
                    val videoId = vr.optString("videoId").trim()
                    if (videoId.length !in 8..16) continue
                    val vTitle = readText(vr.optJSONObject("title"))
                    if (vTitle.isBlank()) continue
                    val channel = readText(vr.optJSONObject("ownerText"))
                        .ifBlank { readText(vr.optJSONObject("longBylineText")) }
                    val durationSec = parseDurationSeconds(readText(vr.optJSONObject("lengthText")))
                    val verified = hasArtistOrVerifiedBadge(vr.optJSONArray("ownerBadges"))
                    out.add(Candidate(videoId, vTitle, channel, durationSec, verified))
                    if (out.size >= 14) return out
                }
            }
            return out
        }
    }

    private fun scoreCandidate(
        c: Candidate,
        cleanTitle: String,
        artists: List<String>,
        rawTitle: String,
        expectedSec: Int,
    ): Int {
        if (!durationAligned(c.durationSec, expectedSec)) return -100
        if (!isCleanMvTitle(c.title, rawTitle)) return -100
        if (!titleMatchesStrictly(c.title, cleanTitle)) return -100

        val vChannelLower = c.channel.lowercase(Locale.US).trim()
        // Reject Topic auto-generated still art tracks & obvious fan/lyrics uploaders immediately.
        if (vChannelLower.isBlank() || vChannelLower.endsWith("- topic")) return -100
        if (hasFanChannelKeywords(c.channel, artists)) return -100

        val sameChannel = matchesArtistChannel(c.channel, artists)
        val isVevo = isOfficialVevoChannel(c.channel, artists)
        val artistInTitle = artists.any { a ->
            val na = normalizeForMatch(a)
            na.isNotBlank() && normalizeForMatch(c.title).contains(na)
        }

        // Must have a strong signal that this is an official artist/label upload, never a random channel.
        if (!sameChannel && !isVevo && !c.isVerifiedArtist) return -100
        if (!sameChannel && !isVevo && !artistInTitle) return -100

        var score = 0
        val normTitle = normalizeForMatch(cleanTitle)
        val normVTitle = normalizeForMatch(c.title)
        score += if (normTitle.isNotBlank() && normVTitle.contains(normTitle)) 45 else 25

        if (sameChannel) score += 45
        if (isVevo) score += 40
        if (c.isVerifiedArtist) score += 25
        if (artistInTitle) score += 15

        val vTitleLower = c.title.lowercase(Locale.US)
        when {
            "official music video" in vTitleLower -> score += 45
            "official video" in vTitleLower -> score += 36
            "clip officiel" in vTitleLower || "video oficial" in vTitleLower -> score += 36
            "music video" in vTitleLower -> score += 26
            officialMvTitleRegex.containsMatchIn(c.title) -> score += 20
        }

        if (expectedSec > 0) {
            val diff = kotlin.math.abs(c.durationSec - expectedSec)
            score += when {
                diff <= 18 -> 24
                diff <= 55 -> 14
                else -> 4
            }
        }
        return score
    }

    /**
     * Authoritative check against full YouTube StreamInfo + YouTube Music video classification
     * + storyboard frame motion so fan re-uploads or static cover-art uploads never play.
     */
    private fun verifyOfficialMusicVideo(
        c: Candidate,
        cleanTitle: String,
        artists: List<String>,
        rawTitle: String,
        expectedSec: Int,
    ): Boolean {
        val watchUrl = "https://www.youtube.com/watch?v=${c.videoId}"
        val ytType = YouTubeSource.musicVideoType(watchUrl)
        // Explicit ATV (Audio Track Video = static cover art) or Topic track is never an MV.
        if (ytType == "MUSIC_VIDEO_TYPE_ATV") return false

        val info = runCatching { YouTubeSource.info(watchUrl) }.getOrNull() ?: return false
        val realTitle = info.name.orEmpty().ifBlank { c.title }
        val realUploader = info.uploaderName.orEmpty().ifBlank { c.channel }
        val realDurSec = if (info.duration > 0L) info.duration.toInt() else c.durationSec

        val uploaderLower = realUploader.lowercase(Locale.US).trim()
        if (uploaderLower.isBlank() || uploaderLower.endsWith("- topic")) return false
        if (hasFanChannelKeywords(realUploader, artists)) return false
        if (!durationAligned(realDurSec, expectedSec)) return false
        if (!isCleanMvTitle(realTitle, rawTitle)) return false
        if (!titleMatchesStrictly(realTitle, cleanTitle)) return false

        val sameArtist = matchesArtistChannel(realUploader, artists)
        val isVevo = isOfficialVevoChannel(realUploader, artists)
        val verifiedUploader = info.isUploaderVerified || c.isVerifiedArtist
        val artistMentioned = sameArtist || isVevo || artists.any { a ->
            val na = normalizeForMatch(a)
            na.isNotBlank() && normalizeForMatch(realTitle).contains(na)
        }
        if (!artistMentioned) return false

        val hasMvTitle = officialMvTitleRegex.containsMatchIn(realTitle)
        // Authority gate:
        //  - Official artist channel or VEVO channel (verified or OMV-classified by YT Music), OR
        //  - Verified official label/publisher channel explicitly stating Official Music Video / Video and typed OMV.
        val authoritative = when {
            isVevo -> true
            sameArtist && (verifiedUploader || ytType == "MUSIC_VIDEO_TYPE_OMV") -> true
            ytType == "MUSIC_VIDEO_TYPE_OMV" && verifiedUploader && hasMvTitle -> true
            verifiedUploader && hasMvTitle && ytType != "MUSIC_VIDEO_TYPE_UGC" -> true
            else -> false
        }
        if (!authoritative) return false

        // Reject UGC uploads on third-party channels unconditionally.
        if (ytType == "MUSIC_VIDEO_TYPE_UGC" && !sameArtist && !isVevo) return false

        // Reject static cover-art / frozen single-image uploads when storyboard frames can be checked.
        val isStatic = YouTubeSource.isStatic(info)
        if (isStatic == true) {
            Log.d(TAG, "Rejected static image upload for '$cleanTitle': ${c.videoId} ($realUploader)")
            return false
        }
        return true
    }

    private fun durationAligned(durSec: Int, expectedSec: Int): Boolean {
        if (durSec < 45 || durSec > 900) return false
        if (expectedSec <= 0) return true
        val tol = maxOf(95, (expectedSec * 0.45).toInt())
        return kotlin.math.abs(durSec - expectedSec) <= tol
    }

    private fun isCleanMvTitle(candidateTitle: String, rawTrackTitle: String): Boolean {
        if (hardRejectTitleRegex.containsMatchIn(candidateTitle)) return false
        val rawLower = rawTrackTitle.lowercase(Locale.US)
        if (conditionalLiveRegex.containsMatchIn(candidateTitle) &&
            !conditionalLiveRegex.containsMatchIn(rawLower)
        ) {
            return false
        }
        if (conditionalRemixRegex.containsMatchIn(candidateTitle) &&
            !conditionalRemixRegex.containsMatchIn(rawLower)
        ) {
            return false
        }
        return true
    }

    private fun titleMatchesStrictly(candidateTitle: String, cleanTitle: String): Boolean {
        val normTitle = normalizeForMatch(cleanTitle)
        val normVTitle = normalizeForMatch(candidateTitle)
        if (normTitle.isBlank() || normVTitle.isBlank()) return false
        if (normVTitle.contains(normTitle)) return true
        val words = normTitle.split(' ').filter { it.length >= 3 }
        if (words.isEmpty()) return normVTitle.replace(" ", "").contains(normTitle.replace(" ", ""))
        val hits = words.count { normVTitle.contains(it) }
        return hits * 10 >= words.size * 7
    }

    private fun hasFanChannelKeywords(channel: String, artists: List<String>): Boolean {
        val artistAll = artists.joinToString(" ").lowercase(Locale.US)
        val matched = fanChannelRegex.findAll(channel).map { it.value.lowercase(Locale.US) }.toList()
        if (matched.isEmpty()) return false
        return matched.any { word -> word !in artistAll }
    }

    private fun matchesArtistChannel(channel: String, artists: List<String>): Boolean {
        val cleanedChannel = channel
            .replace(Regex("""(?i)\s*-\s*topic$"""), "")
            .replace(Regex("""(?i)\s+official$"""), "")
            .replace(Regex("""(?i)(?<=.)vevo$"""), "")
            .trim()
        val normChan = compactNorm(cleanedChannel)
        if (normChan.isBlank()) return false
        return artists.any { artist ->
            val na = compactNorm(artist)
            na.isNotBlank() && normChan == na
        }
    }

    private fun isOfficialVevoChannel(channel: String, artists: List<String>): Boolean {
        val compact = compactNorm(channel)
        if (!compact.endsWith("vevo")) return false
        val prefix = compact.removeSuffix("vevo")
        if (prefix.isBlank()) return false
        return artists.any { artist ->
            val na = compactNorm(artist)
            na.isNotBlank() && (prefix == na || prefix.contains(na))
        }
    }

    private fun readText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText")
        if (simple.isNotEmpty()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return sb.toString().trim()
    }

    private fun hasArtistOrVerifiedBadge(badges: JSONArray?): Boolean {
        if (badges == null) return false
        for (i in 0 until badges.length()) {
            val style = badges.optJSONObject(i)
                ?.optJSONObject("metadataBadgeRenderer")
                ?.optString("style")
                .orEmpty()
            if (style == "BADGE_STYLE_TYPE_VERIFIED_ARTIST" || style == "BADGE_STYLE_TYPE_VERIFIED") {
                return true
            }
        }
        return false
    }

    private fun parseDurationSeconds(text: String): Int {
        val parts = text.trim().split(':').mapNotNull { it.trim().toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }

    private fun cleanTrackTitle(title: String): String {
        val noBrackets = bracketCleanup.replace(title, " ")
        val beforeDash = noBrackets.substringBefore(" - Remaster").substringBefore(" - Radio")
        return extraSpaces.replace(beforeDash, " ").trim()
    }

    private fun extractArtists(artist: String): List<String> =
        artist.split(',', '&', ';')
            .map {
                it.substringBefore(" feat.")
                    .substringBefore(" ft.")
                    .trim()
            }
            .filter { it.isNotBlank() }
            .distinct()

    private fun folded(text: String): String =
        Normalizer.normalize(text.replace('$', 's'), Normalizer.Form.NFD)
            .replace(Regex("""\p{M}+"""), "")
            .lowercase(Locale.US)

    private fun normalizeForMatch(text: String): String =
        folded(text)
            .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .replace(extraSpaces, " ")
            .trim()

    private fun compactNorm(text: String): String =
        folded(text).filter { it.isLetterOrDigit() }
}
