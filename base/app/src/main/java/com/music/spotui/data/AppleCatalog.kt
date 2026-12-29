/*
 * Adapted from AppleCatalog.kt in Square (https://github.com/Lelonio/Square), GPL-3.0.
 * Reduced to the artist logo and the album motion cover.
 */
package com.music.spotui.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Apple Music artwork, read with the public web player's developer token. Not a published
 * API: every failure ends as null, and the caller shows what it showed before.
 */
object AppleCatalog {
    private const val SITE = "https://beta.music.apple.com"
    private const val API = "https://amp-api.music.apple.com/v1/catalog"
    private const val PREFS = "apple-catalog"

    private val client by lazy {
        AppHttp.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
    }
    private val tokenLock = Mutex()
    private var token: String? = null

    /** Answers for this run, misses ("") included. Failed requests are not kept. */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The artist's name as Apple draws it (transparent PNG), or null. */
    suspend fun artistLogo(context: Context, name: String): String? {
        if (name.isBlank()) return null
        return cached("logo/${name.lowercase()}") {
            val match = search(context, name, "artists", storefront())
                .firstOrNull { it.text("name").equals(name, ignoreCase = true) }
                ?: return@cached null
            val editorial = match["editorialArtwork"] as? JsonObject
            val logo = listOf("musicContentColorLogoTrimmed", "brandLogo", "logo")
                .firstNotNullOfOrNull { editorial?.get(it) as? JsonObject }
                ?: return@cached null
            val width = logo.text("width").toIntOrNull()?.takeIf { it > 0 } ?: 1200
            val height = logo.text("height").toIntOrNull()?.takeIf { it > 0 } ?: 400
            logo.text("url")
                .replace("{w}", "1200")
                .replace("{h}", (1200L * height / width).coerceAtLeast(1).toString())
                .replace("{c}", "sr")
                .replace("{f}", "png")
                .replace(Regex("/\\d+x\\d+[a-z]{2}\\.(jpg|png|webp)$"), "/1200x${(1200L * height / width).coerceAtLeast(1)}sr.png")
                .ifBlank { null }
        }
    }

    /** Apple Music's portrait of the artist, the tall editorial one first, or null. */
    suspend fun artistPhoto(context: Context, name: String): String? {
        if (name.isBlank()) return null
        return cached("photo/${name.lowercase()}") {
            val match = search(context, name, "artists", storefront())
                .firstOrNull { it.text("name").equals(name, ignoreCase = true) }
                ?: return@cached null
            val editorial = match["editorialArtwork"] as? JsonObject
            val art = editorial?.get("superHeroTall") as? JsonObject
                ?: editorial?.get("staticDetailTall") as? JsonObject
                ?: match["artwork"] as? JsonObject
                ?: return@cached null
            // At the picture's own proportions, so nothing is cut here.
            val width = art.text("width").toIntOrNull()?.takeIf { it > 0 } ?: 1
            val height = art.text("height").toIntOrNull()?.takeIf { it > 0 } ?: width
            val h = (1440L * height / width).coerceAtLeast(1)
            art.text("url")
                .replace("{w}", "1440")
                .replace("{h}", h.toString())
                .replace("{c}", "bb")
                .replace("{f}", "jpg")
                .ifBlank { null }
        }
    }

    /** The artist's moving portrait (an HLS loop), or null: Apple has one for few artists. */
    suspend fun artistMotion(context: Context, name: String): String? {
        if (name.isBlank()) return null
        return cached("artist-motion/${name.lowercase()}") {
            // Some storefronts lack videos that the US one has.
            listOf(storefront(), "us").distinct().firstNotNullOfOrNull { front -> artistMotionIn(context, name, front) }
        }
    }

    private suspend fun artistMotionIn(context: Context, name: String, front: String): String? {
        val bearer = token(context)
        val found = get(context, "$API/$front/search?term=${java.net.URLEncoder.encode(name, "UTF-8")}&types=artists&limit=25", bearer)
        val results = Json.parseToJsonElement(found).jsonObject["results"] as? JsonObject
        val rows = (results?.get("artists") as? JsonObject)?.get("data")?.jsonArray ?: return null
        val id = rows.map { it.jsonObject }
            .firstOrNull { (it["attributes"] as? JsonObject)?.text("name").equals(name, ignoreCase = true) }
            ?.text("id")?.ifBlank { null } ?: return null
        // The videos are on the artist's own entry, not in a search.
        val entry = get(context, "$API/$front/artists/$id?extend=editorialVideo", bearer)
        val attributes = Json.parseToJsonElement(entry).jsonObject["data"]?.jsonArray
            ?.firstOrNull()?.jsonObject?.get("attributes") as? JsonObject
        val videos = attributes?.get("editorialVideo") as? JsonObject ?: return null
        return listOf("motionArtistSquare1x1", "motionArtistFullscreen16x9", "motionArtistWide16x9")
            .firstNotNullOfOrNull { (videos[it] as? JsonObject)?.text("video")?.ifBlank { null } }
    }

    /** Synchronous cache peek for [motionCover]: `(hitInCache, urlOrNull)`. */
    fun peekMotionCover(album: String, artist: String): Pair<Boolean, String?> {
        if (!com.music.spotui.data.preferences.AppleArtworkPref.on || album.isBlank() || artist.isBlank()) return true to null
        val raw = cache["motion/${artist.lowercase()}/${album.lowercase()}"] ?: return false to null
        return true to raw.ifEmpty { null }
    }

    /** Synchronous cache peek for [squareMotionCover]: `(hitInCache, urlOrNull)`. */
    fun peekSquareMotionCover(album: String, artist: String): Pair<Boolean, String?> {
        if (!com.music.spotui.data.preferences.AppleArtworkPref.on || album.isBlank() || artist.isBlank()) return true to null
        val raw = cache["motion-square/${artist.lowercase()}/${album.lowercase()}"] ?: return false to null
        return true to raw.ifEmpty { null }
    }

    /** The album's full-screen (tall) moving cover, an HLS loop, or null. */
    suspend fun motionCover(context: Context, album: String, artist: String): String? =
        albumMotionLookup(context, album, artist, cachePrefix = "motion", ::tallMotionOf)

    /** The album's square (1:1) animated cover, an HLS loop (falling back to tall cropped), or null. */
    suspend fun squareMotionCover(context: Context, album: String, artist: String): String? =
        albumMotionLookup(context, album, artist, cachePrefix = "motion-square", ::squareMotionOf)

    private suspend fun albumMotionLookup(
        context: Context,
        album: String,
        artist: String,
        cachePrefix: String,
        picker: (JsonObject) -> String?,
    ): String? {
        if (album.isBlank() || artist.isBlank()) return null
        return cached("$cachePrefix/${artist.lowercase()}/${album.lowercase()}") {
            val credited = artist.split(",", "&", "feat.").map { it.trim() }.filter { it.isNotEmpty() }
            val lead = credited.firstOrNull() ?: artist
            val local = storefront()
            // Some storefronts lack videos that the US one has.
            listOf(local, "us").distinct().firstNotNullOfOrNull { front ->
                search(context, "$lead $album", "albums", front)
                    .filter { plain(it.text("name")) == plain(album) }
                    .filter { row ->
                        val filed = row.text("artistName")
                        filed.isNotBlank() && credited.any {
                            filed.contains(it, ignoreCase = true) || it.contains(filed, ignoreCase = true)
                        }
                    }
                    // The exact edition first.
                    .sortedByDescending { it.text("name").equals(album, ignoreCase = true) }
                    .firstNotNullOfOrNull(picker)
            }
        }
    }

    private fun tallMotionOf(album: JsonObject): String? {
        val videos = album["editorialVideo"] as? JsonObject ?: return null
        // Tall only: a square one cropped to fill a phone loses half the picture.
        return listOf("motionDetailTall", "motionTallVideo3x4")
            .firstNotNullOfOrNull { (videos[it] as? JsonObject)?.text("video")?.ifBlank { null } }
    }

    private fun squareMotionOf(album: JsonObject): String? {
        val videos = album["editorialVideo"] as? JsonObject ?: return null
        return listOf("motionDetailSquare", "motionSquareVideo1x1", "motionDetailTall", "motionTallVideo3x4")
            .firstNotNullOfOrNull { (videos[it] as? JsonObject)?.text("video")?.ifBlank { null } }
    }

    @androidx.compose.runtime.Immutable
    data class AlbumMetadata(
        val genre: String?,
        val year: String?,
        val lossless: Boolean,
        val hiResLossless: Boolean,
    )

    private val metadataCache = java.util.concurrent.ConcurrentHashMap<String, AlbumMetadata>()

    /** Apple Music album metadata: primary genre, release year, and lossless availability. */
    suspend fun albumMetadata(context: Context, album: String, artist: String): AlbumMetadata? {
        if (album.isBlank() || artist.isBlank()) return null
        val key = "${artist.lowercase()}/${album.lowercase()}"
        metadataCache[key]?.let { return it }
        return try {
            withContext(Dispatchers.IO) {
                val credited = artist.split(",", "&", "feat.").map { it.trim() }.filter { it.isNotEmpty() }
                val lead = credited.firstOrNull() ?: artist
                val cleanAlbumTitle = stripEditionSuffix(album)
                val targetPlain = plain(album)
                val targetBasePlain = plain(cleanAlbumTitle)
                val local = storefront()
                val bearer = runCatching { token(context) }.getOrNull()
                var matchedFront: String? = null
                var matchedId: String? = null
                val match = if (bearer != null) {
                    listOf(local, "us").distinct().firstNotNullOfOrNull { front ->
                        val term = cleanAlbumTitle.ifBlank { album }
                        val url = "$API/$front/search?term=${java.net.URLEncoder.encode("$lead $term", "UTF-8")}" +
                            "&types=albums&limit=25&extend=audioTraits"
                        val body = runCatching { get(context, url, bearer) }.getOrNull() ?: return@firstNotNullOfOrNull null
                        val results = Json.parseToJsonElement(body).jsonObject["results"] as? JsonObject
                        val data = (results?.get("albums") as? JsonObject)?.get("data")?.jsonArray ?: return@firstNotNullOfOrNull null
                        val candidates = data.map { it.jsonObject }
                            .filter { row ->
                                val attrs = row["attributes"] as? JsonObject ?: return@filter false
                                val candName = attrs.text("name")
                                val exactPlain = plain(candName) == targetPlain
                                val basePlain = targetBasePlain.isNotBlank() && plain(stripEditionSuffix(candName)) == targetBasePlain
                                if (!exactPlain && !basePlain) return@filter false
                                val filed = attrs.text("artistName")
                                filed.isNotBlank() && credited.any {
                                    filed.contains(it, ignoreCase = true) || it.contains(filed, ignoreCase = true)
                                }
                            }
                            .sortedWith(
                                compareByDescending<JsonObject> {
                                    (it["attributes"] as? JsonObject)?.text("name").equals(album, ignoreCase = true)
                                }.thenByDescending {
                                    plain((it["attributes"] as? JsonObject)?.text("name").orEmpty()) == targetPlain
                                },
                            )
                        val picked = candidates.firstOrNull()
                        if (picked != null) {
                            matchedFront = front
                            matchedId = picked.text("id").ifBlank { null }
                            picked["attributes"] as? JsonObject
                        } else null
                    }
                } else null

                if (match != null) {
                    var resolvedAttrs: JsonObject = match
                    var traits = (resolvedAttrs["audioTraits"] as? kotlinx.serialization.json.JsonArray)
                        ?.map { it.jsonPrimitive.content.lowercase() }
                        .orEmpty()
                    if (traits.isEmpty() && matchedFront != null && matchedId != null && bearer != null) {
                        runCatching {
                            val detail = get(context, "$API/$matchedFront/albums/$matchedId?extend=audioTraits", bearer)
                            val detailAttrs = Json.parseToJsonElement(detail).jsonObject["data"]?.jsonArray
                                ?.firstOrNull()?.jsonObject?.get("attributes") as? JsonObject
                            if (detailAttrs != null) {
                                resolvedAttrs = detailAttrs
                                traits = (detailAttrs["audioTraits"] as? kotlinx.serialization.json.JsonArray)
                                    ?.map { it.jsonPrimitive.content.lowercase() }
                                    .orEmpty()
                            }
                        }
                    }
                    val genres = (resolvedAttrs["genreNames"] as? kotlinx.serialization.json.JsonArray)
                        ?.mapNotNull { it.jsonPrimitive.content.takeIf { g -> g.isNotBlank() && !g.equals("Music", ignoreCase = true) } }
                        .orEmpty()
                    val year = resolvedAttrs.text("releaseDate").take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }
                    val meta = AlbumMetadata(
                        genre = genres.firstOrNull(),
                        year = year,
                        lossless = traits.any { it.contains("lossless") },
                        hiResLossless = traits.any { it.contains("hi-res-lossless") },
                    )
                    metadataCache[key] = meta
                    return@withContext meta
                }

                // Fallback to unauthenticated iTunes Search API when Apple Music web token/search fails.
                val itunesTerm = "$lead ${cleanAlbumTitle.ifBlank { album }}".trim()
                val itunesUrl = "https://itunes.apple.com/search?term=${java.net.URLEncoder.encode(itunesTerm, "UTF-8")}&entity=album&limit=10"
                val itunesBody = runCatching { get(context, itunesUrl, null) }.getOrNull() ?: return@withContext null
                val itunesRows = Json.parseToJsonElement(itunesBody).jsonObject["results"]?.jsonArray ?: return@withContext null
                val itunesPick = itunesRows.map { it.jsonObject }.firstOrNull { row ->
                    val name = row.text("collectionName")
                    val art = row.text("artistName")
                    val nameOk = plain(name) == targetPlain || (targetBasePlain.isNotBlank() && plain(stripEditionSuffix(name)) == targetBasePlain)
                    val artOk = art.isNotBlank() && credited.any { art.contains(it, ignoreCase = true) || it.contains(art, ignoreCase = true) }
                    nameOk && artOk
                } ?: return@withContext null
                val genre = itunesPick.text("primaryGenreName").takeIf { it.isNotBlank() && !it.equals("Music", ignoreCase = true) }
                val year = itunesPick.text("releaseDate").take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }
                val meta = AlbumMetadata(genre = genre, year = year, lossless = false, hiResLossless = false)
                metadataCache[key] = meta
                meta
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    /** Apple Music's editorial bio / album notes (plain text), or null. */
    suspend fun albumBio(context: Context, album: String, artist: String): String? {
        if (album.isBlank() || artist.isBlank()) return null
        return cached("bio/${artist.lowercase()}/${album.lowercase()}") {
            val credited = artist.split(",", "&", "feat.").map { it.trim() }.filter { it.isNotEmpty() }
            val lead = credited.firstOrNull() ?: artist
            val local = storefront()
            listOf(local, "us").distinct().firstNotNullOfOrNull { front ->
                albumBioIn(context, album, lead, credited, front)
            }
        }
    }

    private suspend fun albumBioIn(
        context: Context,
        album: String,
        lead: String,
        credited: List<String>,
        front: String,
    ): String? {
        val bearer = token(context)
        val url = "$API/$front/search?term=${java.net.URLEncoder.encode("$lead $album", "UTF-8")}" +
            "&types=albums&limit=25"
        val body = get(context, url, bearer)
        val results = Json.parseToJsonElement(body).jsonObject["results"] as? JsonObject
        val rows = (results?.get("albums") as? JsonObject)?.get("data")?.jsonArray ?: return null
        val matched = rows.map { it.jsonObject }
            .filter { row ->
                val attrs = row["attributes"] as? JsonObject ?: return@filter false
                if (plain(attrs.text("name")) != plain(album)) return@filter false
                val filed = attrs.text("artistName")
                filed.isNotBlank() && credited.any {
                    filed.contains(it, ignoreCase = true) || it.contains(filed, ignoreCase = true)
                }
            }
            .sortedByDescending { (it["attributes"] as? JsonObject)?.text("name").equals(album, ignoreCase = true) }

        for (row in matched) {
            val attrs = row["attributes"] as? JsonObject
            val inline = attrs?.let(::editorialNoteOf)
            if (!inline.isNullOrBlank()) return inline
        }
        // Fallback: fetch the top matched album entry directly when search omits editorialNotes.
        val id = matched.firstOrNull()?.text("id")?.ifBlank { null } ?: return null
        val detail = get(context, "$API/$front/albums/$id", bearer)
        val detailAttrs = Json.parseToJsonElement(detail).jsonObject["data"]?.jsonArray
            ?.firstOrNull()?.jsonObject?.get("attributes") as? JsonObject
            ?: return null
        return editorialNoteOf(detailAttrs)
    }

    private fun editorialNoteOf(attributes: JsonObject): String? {
        val notes = attributes["editorialNotes"] as? JsonObject ?: return null
        val raw = notes.text("standard").ifBlank { notes.text("short") }.ifBlank { return null }
        val plain = android.text.Html.fromHtml(raw, android.text.Html.FROM_HTML_MODE_LEGACY)
            .toString()
            .replace("\u00A0", " ")
            .replace(Regex("[ \\t]+\\n"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
        return plain.ifBlank { null }
    }

    private suspend fun cached(key: String, lookUp: suspend () -> String?): String? {
        // Settings, "Apple Music artwork" off: nothing is asked or shown.
        if (!com.music.spotui.data.preferences.AppleArtworkPref.on) return null
        cache[key]?.let { return it.ifEmpty { null } }
        return try {
            withContext(Dispatchers.IO) { lookUp() }.also { cache[key] = it.orEmpty() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            android.util.Log.w("AppleCatalog", "lookup failed: ${failure.message}")
            null
        }
    }

    private suspend fun search(context: Context, term: String, type: String, front: String): List<JsonObject> {
        val url = "$API/$front/search?term=${java.net.URLEncoder.encode(term, "UTF-8")}" +
            "&types=$type&limit=25&extend=editorialArtwork,editorialVideo"
        val body = get(context, url, token(context))
        val results = Json.parseToJsonElement(body).jsonObject["results"] as? JsonObject
        val data = (results?.get(type) as? JsonObject)?.get("data")?.jsonArray ?: return emptyList()
        return data.mapNotNull { it.jsonObject["attributes"] as? JsonObject }
    }

    /** The web player's token, kept on the phone until it expires: finding it costs megabytes. */
    private suspend fun token(context: Context): String = tokenLock.withLock {
        token?.let { return it }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val kept = prefs.getString("token", null)
        if (kept != null && expiry(kept) > System.currentTimeMillis() + 60_000) {
            token = kept
            return kept
        }
        val page = get(context, SITE, null)
        val script = Regex("""/assets/[^"']*index[^"']*\.js""").find(page)?.value ?: error("no player script")
        val bundle = get(context, "$SITE$script", null)
        val jwt = Regex("""eyJ[\w-]+\.[\w-]+\.[\w-]+""").find(bundle)?.value ?: error("no token")
        token = jwt
        prefs.edit().putString("token", jwt).apply()
        jwt
    }

    private fun expiry(jwt: String): Long = runCatching {
        val flags = android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING
        val claims = String(android.util.Base64.decode(jwt.split('.')[1], flags))
        Regex("\"exp\"\\s*:\\s*(\\d+)").find(claims)!!.groupValues[1].toLong() * 1000
    }.getOrDefault(0L)

    private fun get(context: Context, url: String, bearer: String?): String {
        val request = Request.Builder().url(url).apply {
            if (bearer != null) {
                header("Authorization", "Bearer $bearer")
                header("Origin", "https://music.apple.com")
                header("Referer", "https://music.apple.com/")
            }
        }.build()
        client.newCall(request).execute().use { response ->
            if (response.code == 401 || response.code == 403) {
                token = null
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("token").apply()
            }
            if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code}")
            return response.body?.string() ?: throw java.io.IOException("empty answer")
        }
    }

    private fun JsonObject.text(key: String): String =
        runCatching { get(key)?.jsonPrimitive?.content }.getOrNull().orEmpty()

    private fun stripEditionSuffix(title: String): String = title
        .replace(Regex("\\s*[\\(\\[][^)\\]]*(deluxe|edition|explicit|clean|edited|extended|expanded|anniversary|remaster|complete|special|bonus|super|tour|collector|digital|standard|legacy|reissue|version|mono|stereo|atmos|spatial|ep|single)[^)\\]]*[\\)\\]]", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s*[-–—:]\\s*(ep|single|deluxe.*|remaster.*|explicit.*|clean.*|expanded.*)$", RegexOption.IGNORE_CASE), "")
        .trim()

    /** A title without "(Deluxe)", "- Remastered" and punctuation. */
    private fun plain(title: String): String = title
        .replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
        .substringBefore(" - ")
        .replace(Regex("[^\\p{L}\\p{N}]"), "")
        .lowercase()

    private fun storefront(): String = java.util.Locale.getDefault().country.lowercase().ifBlank { "us" }
}
