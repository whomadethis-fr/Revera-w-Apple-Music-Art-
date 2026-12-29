/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.api

import app.myspoti.api.Album
import app.myspoti.host.android.MyspotiRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/** Another available release edition of the same album (Deluxe, Explicit, Clean, Remastered, etc.). */
@androidx.compose.runtime.Immutable
data class AlbumEdition(
    val uri: String,
    val id: String,
    val name: String,
    val artists: String,
    val coverUrl: String,
    val year: String,
    val badge: String,
)

/**
 * Discovers alternate editions of an album (Standard, Deluxe, Explicit, Clean, Extended,
 * Anniversary, Remastered) using normalized base-title + primary-artist matching so unrelated
 * releases and duplicate entries are never surfaced.
 */
object AlbumEditions {

    private const val CACHE_MAX = 24
    private val cache = object : LinkedHashMap<String, List<AlbumEdition>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<AlbumEdition>>) = size > CACHE_MAX
    }

    private val PAREN_EDITION_REGEX = Regex(
        """\s*[\(\[]([^)\]]*(deluxe|edition|explicit|clean|edited|extended|expanded|anniversary|remaster|complete|special|bonus|super|tour|collector|digital|standard|legacy|reissue|version|mono|stereo|atmos|spatial|instrumental|commentary|live|platinum|diamond|director|uncut|acoustic|sped\s*up|slowed|target|apple\s*music)[^)\]]*)[\)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val DASH_EDITION_REGEX = Regex(
        """\s*[-–—:]\s*(.*?(deluxe|edition|explicit|clean|edited|extended|expanded|anniversary|remaster|complete|special|bonus|super|tour|collector|standard|version|instrumental|live|platinum|diamond|director|uncut|acoustic).*)$""",
        RegexOption.IGNORE_CASE,
    )
    private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")

    suspend fun findFor(
        albumUri: String,
        albumName: String,
        artistName: String,
        artistUri: String? = null,
        currentExplicit: Boolean? = null,
    ): List<AlbumEdition> {
        val cleanName = albumName.trim()
        val primaryArtist = primaryArtistOf(artistName)
        if (cleanName.isBlank() || primaryArtist.isBlank()) return emptyList()

        val cacheKey = "${albumUri.trim()}|${normalize(cleanName)}|${normalize(primaryArtist)}|${currentExplicit ?: "u"}"
        synchronized(cache) { cache[cacheKey] }?.let { return it }

        val targetBase = baseTitle(cleanName)
        if (targetBase.length < 2) return emptyList()
        val targetArtistNorm = normalize(primaryArtist)

        val found = withContext(Dispatchers.IO) {
            val query = "$targetBase $primaryArtist".trim()
            val searchDeferred = async {
                runCatching { MyspotiRuntime.api.search.albums(query, limit = 24).items }
                    .getOrDefault(emptyList())
            }
            val deluxeDeferred = async {
                runCatching { MyspotiRuntime.api.search.albums("$targetBase deluxe $primaryArtist".trim(), limit = 12).items }
                    .getOrDefault(emptyList())
            }
            val twinQueryDeferred = async {
                val twinTerm = when (currentExplicit) {
                    true -> "clean"
                    false -> "explicit"
                    null -> ""
                }
                if (twinTerm.isEmpty()) emptyList()
                else runCatching { MyspotiRuntime.api.search.albums("$targetBase $twinTerm $primaryArtist".trim(), limit = 10).items }
                    .getOrDefault(emptyList())
            }
            val discoDeferred = async {
                val aUri = artistUri?.trim().orEmpty()
                if (aUri.startsWith("spotify:artist:")) {
                    runCatching { MyspotiRuntime.api.catalog.discography(aUri, limit = 100).items }
                        .getOrDefault(emptyList())
                } else emptyList()
            }
            val candidates = searchDeferred.await() + deluxeDeferred.await() + twinQueryDeferred.await() + discoDeferred.await()

            val seenUris = HashSet<String>().apply { add(albumUri.trim()) }
            val matched = ArrayList<Album>()
            for (candidate in candidates) {
                val uri = candidate.uri.trim()
                if (uri.isBlank() || !seenUris.add(uri)) continue
                val candName = candidate.name.trim()
                if (candName.isBlank()) continue
                if (baseTitle(candName) != targetBase) continue
                if (!artistMatches(candidate, targetArtistNorm)) continue
                matched += candidate
            }

            val currentBadge = editionBadge(cleanName)
            val twinExplicitByUri = HashMap<String, Boolean?>()
            val twinCandidates = matched.filter { c ->
                val b = editionBadge(c.name)
                !b.contains("Clean") && !b.contains("Explicit")
            }.take(12)

            if (twinCandidates.isNotEmpty()) {
                val checks = twinCandidates.map { c ->
                    c.uri to async {
                        runCatching {
                            MyspotiRuntime.api.catalog.albumTracks(c.uri, offset = 0, limit = 10).items.any { it.explicit }
                        }.getOrNull()
                    }
                }
                for ((u, def) in checks) {
                    twinExplicitByUri[u] = def.await()
                }
            }

            val seenSignatures = HashSet<String>()
            val editions = ArrayList<AlbumEdition>()

            for (candidate in matched) {
                val uri = candidate.uri.trim()
                val candName = candidate.name.trim()
                var badge = editionBadge(candName)
                val year = candidate.releaseDate?.take(4).orEmpty()
                val artists = candidate.artists.joinToString(", ") { it.name }.ifBlank { artistName }

                val candExplicit = twinExplicitByUri[uri]
                if (candExplicit != null && !badge.contains("Clean") && !badge.contains("Explicit")) {
                    val tag = if (candExplicit) "Explicit" else "Clean"
                    badge = if (badge == "Standard") tag else "$badge · $tag"
                } else if (normalize(candName) == normalize(cleanName) && badge == currentBadge) {
                    badge = if (currentExplicit == true) "Clean / Alternate" else "Alternate Version"
                }

                val sig = "${normalize(candName)}|${normalize(badge)}|$year"
                if (!seenSignatures.add(sig)) continue

                val coverUrl = candidate.images.maxByOrNull { it.width ?: 0 }?.url.orEmpty()
                editions += AlbumEdition(
                    uri = uri,
                    id = uri.substringAfterLast(':'),
                    name = candName,
                    artists = artists,
                    coverUrl = coverUrl,
                    year = year,
                    badge = badge,
                )
            }

            editions
                .sortedWith(compareBy<AlbumEdition> { badgePriority(it.badge, currentExplicit) }.thenByDescending { it.year })
                .take(12)
        }

        synchronized(cache) { cache[cacheKey] = found }
        return found
    }

    internal fun baseTitle(raw: String): String {
        var s = raw.trim()
        // Repeatedly strip trailing edition tags in parentheses/brackets or after dashes.
        repeat(3) {
            val next = s
                .replace(PAREN_EDITION_REGEX, "")
                .replace(DASH_EDITION_REGEX, "")
                .trim()
            if (next == s) return@repeat
            s = next
        }
        return normalize(s)
    }

    internal fun editionBadge(rawName: String): String {
        val low = rawName.lowercase()
        val tags = ArrayList<String>(2)
        when {
            low.contains("super deluxe") -> tags += "Super Deluxe"
            low.contains("deluxe") -> tags += "Deluxe"
            low.contains("anniversary") -> tags += "Anniversary"
            low.contains("extended") -> tags += "Extended"
            low.contains("expanded") -> tags += "Expanded"
            low.contains("complete") -> tags += "Complete"
            low.contains("remaster") -> tags += "Remastered"
            low.contains("special edition") || low.contains("collector") -> tags += "Special"
            low.contains("instrumental") -> tags += "Instrumental"
            low.contains("acoustic") -> tags += "Acoustic"
            low.contains("live") -> tags += "Live"
            low.contains("bonus") -> tags += "Bonus Tracks"
        }
        when {
            Regex("\\bclean\\b").containsMatchIn(low) || Regex("\\bedited\\b").containsMatchIn(low) -> tags += "Clean"
            Regex("\\bexplicit\\b").containsMatchIn(low) -> tags += "Explicit"
        }
        return if (tags.isEmpty()) "Standard" else tags.distinct().joinToString(" · ")
    }

    private fun badgePriority(badge: String, currentExplicit: Boolean?): Int = when {
        currentExplicit == true && badge.contains("Clean") -> 0
        currentExplicit == false && badge.contains("Explicit") -> 0
        badge.contains("Deluxe") -> 1
        badge == "Standard" -> 2
        badge.contains("Extended") || badge.contains("Expanded") -> 3
        badge.contains("Anniversary") -> 4
        badge.contains("Remastered") -> 5
        badge.contains("Explicit") || badge.contains("Clean") -> 6
        else -> 7
    }

    private fun primaryArtistOf(raw: String): String =
        raw.split(',', '&', '•', '·')
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()

    private fun artistMatches(album: Album, targetArtistNorm: String): Boolean {
        val names = album.artists.map { normalize(it.name) }.filter { it.isNotBlank() }
        if (names.isEmpty()) return false
        return names.any { it == targetArtistNorm || it.contains(targetArtistNorm) || targetArtistNorm.contains(it) }
    }

    private fun normalize(raw: String): String =
        java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFD)
            .replace(DIACRITICS_REGEX, "")
            .lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}
