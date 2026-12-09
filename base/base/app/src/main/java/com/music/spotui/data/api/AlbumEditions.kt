/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.api

import app.myspoti.api.Album
import app.myspoti.host.android.MyspotiRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Another available release edition of the same album (Deluxe, Explicit, Clean, Remastered, etc.). */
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
        """\s*[\(\[]([^)\]]*(deluxe|edition|explicit|clean|extended|expanded|anniversary|remaster|complete|special|bonus|super|tour|collector|digital|standard|legacy|reissue|version|mono|stereo|atmos|spatial|instrumental|commentary|live)[^)\]]*)[\)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val DASH_EDITION_REGEX = Regex(
        """\s*[-–—:]\s*(.*?(deluxe|edition|explicit|clean|extended|expanded|anniversary|remaster|complete|special|bonus|super|tour|collector|standard|version|instrumental|live).*)$""",
        RegexOption.IGNORE_CASE,
    )

    suspend fun findFor(
        albumUri: String,
        albumName: String,
        artistName: String,
    ): List<AlbumEdition> {
        val cleanName = albumName.trim()
        val primaryArtist = primaryArtistOf(artistName)
        if (cleanName.isBlank() || primaryArtist.isBlank()) return emptyList()

        val cacheKey = "${albumUri.trim()}|${normalize(cleanName)}|${normalize(primaryArtist)}"
        synchronized(cache) { cache[cacheKey] }?.let { return it }

        val targetBase = baseTitle(cleanName)
        if (targetBase.length < 2) return emptyList()
        val targetArtistNorm = normalize(primaryArtist)

        val found = withContext(Dispatchers.IO) {
            val query = "$targetBase $primaryArtist".trim()
            val candidates = runCatching {
                MyspotiRuntime.api.search.albums(query, limit = 18).items
            }.getOrDefault(emptyList())

            val seenUris = HashSet<String>().apply { add(albumUri.trim()) }
            val seenSignatures = HashSet<String>()
            val currentBadge = editionBadge(cleanName)
            val editions = ArrayList<AlbumEdition>()

            for (candidate in candidates) {
                val uri = candidate.uri.trim()
                if (uri.isBlank() || !seenUris.add(uri)) continue
                val candName = candidate.name.trim()
                if (candName.isBlank()) continue

                // Strict base-title match so unrelated albums by the same artist are excluded.
                val candBase = baseTitle(candName)
                if (candBase != targetBase) continue

                // Strict primary-artist overlap so covers/tributes by other artists are excluded.
                if (!artistMatches(candidate, targetArtistNorm)) continue

                val badge = editionBadge(candName)
                val year = candidate.releaseDate?.take(4).orEmpty()
                val artists = candidate.artists.joinToString(", ") { it.name }.ifBlank { artistName }
                val sig = "${normalize(candName)}|${normalize(badge)}|$year"
                if (!seenSignatures.add(sig)) continue

                // Avoid showing an identical duplicate with the exact same name & badge as current.
                if (normalize(candName) == normalize(cleanName) && badge == currentBadge && seenUris.size > 2) {
                    // Keep at most one explicit/clean twin if Spotify distinguishes by separate URI.
                    val twinKey = "twin:$badge:$year"
                    if (!seenSignatures.add(twinKey)) continue
                }

                val coverUrl = candidate.images.maxByOrNull { it.width ?: 0 }?.url.orEmpty()
                editions += AlbumEdition(
                    uri = uri,
                    id = uri.substringAfterLast(':'),
                    name = candName,
                    artists = artists,
                    coverUrl = coverUrl,
                    year = year,
                    badge = if (badge == currentBadge && normalize(candName) == normalize(cleanName)) {
                        "Alternate Version"
                    } else {
                        badge
                    },
                )
            }

            editions
                .sortedWith(compareBy<AlbumEdition> { badgePriority(it.badge) }.thenByDescending { it.year })
                .take(8)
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
            low.contains("live") -> tags += "Live"
            low.contains("bonus") -> tags += "Bonus Tracks"
        }
        when {
            Regex("\\bclean\\b").containsMatchIn(low) || low.contains("edited") -> tags += "Clean"
            Regex("\\bexplicit\\b").containsMatchIn(low) -> tags += "Explicit"
        }
        return if (tags.isEmpty()) "Standard" else tags.distinct().joinToString(" · ")
    }

    private fun badgePriority(badge: String): Int = when {
        badge == "Standard" -> 0
        badge.contains("Deluxe") -> 1
        badge.contains("Extended") || badge.contains("Expanded") -> 2
        badge.contains("Anniversary") -> 3
        badge.contains("Remastered") -> 4
        badge.contains("Explicit") || badge.contains("Clean") -> 5
        else -> 6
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
        raw.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}
