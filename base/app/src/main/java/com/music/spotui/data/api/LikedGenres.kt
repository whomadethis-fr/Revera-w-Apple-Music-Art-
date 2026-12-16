/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.api

import android.content.Context
import app.myspoti.engine.R
import app.myspoti.host.android.MyspotiRuntime
import com.music.spotui.data.entity.SongsModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONArray

/**
 * Broad filters & music vibes inferred from Spotify's artist genres plus fast offline artist/title
 * priors so Liked Songs and Search vibe pills appear instantaneously without waiting on slow batches.
 */
enum class LikedGenre(
    val label: Int,
    val searchQuery: String,
    private vararg val words: String,
) {
    POP_RAP(R.string.liked_vibe_pop_rap, "pop rap melodic rap", "pop rap", "melodic rap", "emo rap", "toronto rap"),
    RAP(R.string.liked_vibe_rap, "rap hip hop", "rap", "trap", "drill", "grime", "hip hop", "hip-hop", "rage", "plugg"),
    CHILL(R.string.liked_vibe_chill, "chill late night r&b", "chill", "lo-fi", "lofi", "ambient", "dream pop", "bedroom pop", "neo soul", "downtempo", "alternative r&b"),
    BEATS(R.string.liked_vibe_beats, "beats instrumental phonk", "beat", "beats", "instrumental", "phonk", "boom bap", "cloud rap", "electronic", "house", "club"),
    ROCK(R.string.liked_genre_rock, "rock alternative", "rock", "punk", "grunge"),
    TRAP(R.string.liked_vibe_trap, "trap rage atl", "trap", "atl trap", "rage", "plugg", "dark trap", "southern hip hop", "dirty south"),
    POP(R.string.liked_genre_pop, "pop hits", "pop"),
    HIP_HOP(R.string.liked_genre_hip_hop, "hip hop rap", "hip hop", "hip-hop", "rap", "trap", "drill", "grime"),
    R_AND_B(R.string.liked_genre_r_and_b, "r&b soul", "r&b", "rnb", "rhythm and blues", "soul", "funk"),
    LATE_NIGHT(R.string.liked_vibe_late_night, "late night dark r&b drive", "alternative r&b", "trap soul", "dark r&b", "cloud rap", "chill"),
    WORKOUT(R.string.liked_vibe_workout, "workout hype rap", "workout", "gym", "rage", "drill", "edm", "phonk"),
    FOCUS(R.string.liked_vibe_focus, "focus instrumental lofi", "focus", "instrumental", "classical", "ambient", "lo-fi", "lofi"),
    ELECTRONIC(R.string.liked_genre_electronic, "electronic dance house", "electronic", "electro", "edm", "house", "techno", "trance", "dubstep", "drum and bass", "dnb"),
    INDIE(R.string.liked_genre_indie, "indie alternative", "indie", "alternative"),
    METAL(R.string.liked_genre_metal, "metal heavy rock", "metal"),
    JAZZ(R.string.liked_genre_jazz, "jazz blues", "jazz", "blues"),
    CLASSICAL(R.string.liked_genre_classical, "classical piano", "classical", "orchestra", "opera"),
    LATIN(R.string.liked_genre_latin, "latin reggaeton", "latin", "reggaeton", "salsa", "bachata"),
    COUNTRY(R.string.liked_genre_country, "country americana", "country", "bluegrass");

    companion object {
        /** Quick-pick vibes featured prominently inside Search's vibe selector. */
        val searchVibes: List<LikedGenre> = listOf(
            POP_RAP,
            RAP,
            CHILL,
            BEATS,
            TRAP,
            LATE_NIGHT,
            R_AND_B,
            WORKOUT,
            FOCUS,
            ROCK,
            POP,
            INDIE,
            ELECTRONIC,
        )

        fun fromNames(names: List<String>): Set<LikedGenre> = entries.filterTo(linkedSetOf()) { genre ->
            names.any { name ->
                val lower = name.lowercase()
                genre.words.any { it in lower }
            }
        }
    }
}

/**
 * Classifies and filters tracks by vibe/genre using both Spotify artist metadata (cached + bounded
 * concurrent fetch) and instant offline metadata priors so pills populate in 0 ms.
 */
object LikedGenres {
    private const val PREFS = "liked_artist_genres"
    private const val MAX_REMOTE_ARTISTS = 250
    private const val CONCURRENT_BATCHES = 4
    private val idPattern = Regex("[A-Za-z0-9]{22}")

    private val artistPriors: List<Pair<Regex, Set<LikedGenre>>> = listOf(
        Regex("\\b(drake|travis scott|don toliver|future|metro boomin|quavo|offset|21 savage|gunna|lil baby|lil uzi|playboi carti|ken carson|destroy lonely|yeat|cochise|young thug|kendrick lamar|j cole|kanye west|ye|tyler the creator|a\\\$ap rocky|jack harlow|post malone|juice wrld|xxxtentacion|trippie redd|baby keem|savage|migos|chief keef|polo g|roddy ricch|kodak black|nardo wick|lil tecca|sosocamo|camo|baby drill|babydrill)\\b")
            to setOf(LikedGenre.RAP, LikedGenre.HIP_HOP, LikedGenre.POP_RAP, LikedGenre.TRAP, LikedGenre.WORKOUT),
        Regex("\\b(partynextdoor|bryson tiller|the weeknd|weeknd|sza|frank ocean|brent faiyaz|summer walker|daniel caesar|giveon|6lack|khalid|tory lanez|jhene aiko|h\\.e\\.r\\.|steve lacy|omar apollo|miguel|kali uchis|pinkpantheress|don toliver)\\b")
            to setOf(LikedGenre.R_AND_B, LikedGenre.CHILL, LikedGenre.LATE_NIGHT),
        Regex("\\b(taylor swift|ariana grande|dua lipa|billie eilish|olivia rodrigo|sabrina carpenter|harry styles|justin bieber|doja cat|charli xcx|sza|the weeknd)\\b")
            to setOf(LikedGenre.POP),
        Regex("\\b(nirvana|metallica|radiohead|deftones|linkin park|arctic monkeys|tame impala|foo fighters|green day|red hot chili peppers|queens of the stone age|pearl jam|paramore|the strokes)\\b")
            to setOf(LikedGenre.ROCK, LikedGenre.INDIE),
        Regex("\\b(fred again|kaytranada|disclosure|skrillex|daft punk|calvin harris|flume|odesza|rufus du sol|four tet|deadmau5|fisher|justice)\\b")
            to setOf(LikedGenre.ELECTRONIC, LikedGenre.BEATS, LikedGenre.CHILL),
        Regex("\\b(bad bunny|feid|karol g|rauw alejandro|j balvin|peso pluma|maluma|daddy yankee|ozuna)\\b")
            to setOf(LikedGenre.LATIN),
        Regex("\\b(morgan wallen|zach bryan|luke combs|chris stapleton|kacey musgraves)\\b")
            to setOf(LikedGenre.COUNTRY),
        Regex("\\b(miles davis|john coltrane|chet baker|kamasi washington|bill evans|robert glasper|laufey)\\b")
            to setOf(LikedGenre.JAZZ, LikedGenre.CHILL),
        Regex("\\b(ludovico einaudi|max richter|nils frahm|olafur arnalds|yiruma|hans zimmer)\\b")
            to setOf(LikedGenre.CLASSICAL, LikedGenre.FOCUS, LikedGenre.CHILL),
    )

    private val titleMoodPriors: List<Pair<Regex, Set<LikedGenre>>> = listOf(
        Regex("\\b(chill|lofi|lo-fi|ambient|acoustic|slowed|reverb|interlude|dream|moon|night|midnight|late night|sunset|dilemma)\\b")
            to setOf(LikedGenre.CHILL, LikedGenre.LATE_NIGHT),
        Regex("\\b(beat|type beat|instrumental|prod\\.?|phonk|mixtape|club|riddim|jersey|remix)\\b")
            to setOf(LikedGenre.BEATS, LikedGenre.ELECTRONIC),
        Regex("\\b(trap|rage|slatt|808|freestyle|cypher|drill|hood|trappin)\\b")
            to setOf(LikedGenre.TRAP, LikedGenre.RAP, LikedGenre.HIP_HOP),
        Regex("\\b(gym|workout|hype|sprint|pump|beast|beast mode)\\b")
            to setOf(LikedGenre.WORKOUT),
        Regex("\\b(focus|study|piano|prelude|sonata|symphony|nocturne|instrumental)\\b")
            to setOf(LikedGenre.FOCUS, LikedGenre.CLASSICAL),
        Regex("\\b(rock|guitar|punk|grunge)\\b") to setOf(LikedGenre.ROCK),
        Regex("\\b(metal|deathcore|thrash)\\b") to setOf(LikedGenre.METAL),
        Regex("\\b(jazz|blues|bossa)\\b") to setOf(LikedGenre.JAZZ),
        Regex("\\b(latin|reggaeton|salsa|bachata|corrido)\\b") to setOf(LikedGenre.LATIN),
        Regex("\\b(country|rodeo|cowboy)\\b") to setOf(LikedGenre.COUNTRY),
    )

    /** Pure offline vibe/genre inference for any track from artist & title cues. */
    fun inferGenresForTrack(song: SongsModel): Set<LikedGenre> {
        val artistNorm = song.singer.lowercase()
        val combined = "${song.singer} ${song.title} ${song.album}".lowercase()
        val out = linkedSetOf<LikedGenre>()
        for ((pattern, tags) in artistPriors) {
            if (pattern.containsMatchIn(artistNorm)) out += tags
        }
        for ((pattern, tags) in titleMoodPriors) {
            if (pattern.containsMatchIn(combined)) out += tags
        }
        if (out.isEmpty() && Regex("\\b(lil |young |yung |big |dj |mc )").containsMatchIn(artistNorm)) {
            out += LikedGenre.RAP
            out += LikedGenre.HIP_HOP
            out += LikedGenre.TRAP
        }
        if (song.explicit && out.isEmpty() && Regex("\\b(feat\\.|ft\\.)\\b").containsMatchIn(song.title.lowercase())) {
            out += LikedGenre.RAP
            out += LikedGenre.POP_RAP
        }
        if (LikedGenre.POP_RAP in out) out += LikedGenre.RAP
        if (LikedGenre.TRAP in out) {
            out += LikedGenre.RAP
            out += LikedGenre.BEATS
        }
        return out
    }

    /** Detects the strongest vibe for a single track (e.g. "Match playing"). */
    fun detectVibeForTrack(song: SongsModel): LikedGenre? {
        val inferred = inferGenresForTrack(song)
        return LikedGenre.searchVibes.firstOrNull { it in inferred } ?: inferred.firstOrNull()
    }

    fun matchesTrack(
        song: SongsModel,
        genre: LikedGenre,
        byArtist: Map<String, Set<LikedGenre>>,
    ): Boolean {
        if (song.artistIds.any { raw -> genre in byArtist[raw.substringAfterLast(':')].orEmpty() }) {
            return true
        }
        return genre in inferGenresForTrack(song)
    }

    fun availableGenres(
        tracks: List<SongsModel>,
        byArtist: Map<String, Set<LikedGenre>>,
    ): List<LikedGenre> = LikedGenre.entries.filter { genre ->
        tracks.any { song -> matchesTrack(song, genre, byArtist) }
    }

    fun filter(
        tracks: List<SongsModel>,
        genre: LikedGenre?,
        byArtist: Map<String, Set<LikedGenre>> = emptyMap(),
    ): List<SongsModel> =
        if (genre == null) tracks else tracks.filter { song -> matchesTrack(song, genre, byArtist) }

    /** Builds a targeted Catalog search query for [vibe], optionally seeded by a library or playing artist. */
    fun buildCatalogQuery(vibe: LikedGenre, seedArtist: String? = null): String {
        val cleanArtist = seedArtist?.substringBefore(',')?.substringBefore('&')?.trim().orEmpty()
        return if (cleanArtist.isNotBlank()) "$cleanArtist ${vibe.searchQuery}" else vibe.searchQuery
    }

    suspend fun load(
        context: Context,
        tracks: List<SongsModel>,
        onBatch: (Map<String, Set<LikedGenre>>) -> Unit,
    ) {
        if (tracks.isEmpty()) return

        val names = withContext(Dispatchers.IO) {
            val prefs = context.getSharedPreferences(PREFS, 0)
            val seeded = LinkedHashMap<String, List<String>>()
            for (song in tracks) {
                val inferred = inferGenresForTrack(song)
                for (rawId in song.artistIds) {
                    val id = rawId.substringAfterLast(':')
                    if (!idPattern.matches(id) || id in seeded) continue
                    val stored = prefs.getString(id, null)?.let { rawJson ->
                        runCatching { JSONArray(rawJson) }.getOrNull()?.let { arr ->
                            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                        }
                    }
                    if (!stored.isNullOrEmpty()) {
                        seeded[id] = stored
                    } else if (inferred.isNotEmpty()) {
                        seeded[id] = inferred.map { it.name.lowercase().replace('_', ' ') }
                    }
                }
            }
            seeded
        }.toMutableMap()

        onBatch(names.mapValues { LikedGenre.fromNames(it.value) })

        // Prioritize most-frequent uncached artist IDs and cap total remote calls so large libraries stay snappy.
        val prefs = context.getSharedPreferences(PREFS, 0)
        val counts = LinkedHashMap<String, Int>()
        for (song in tracks) {
            for (raw in song.artistIds) {
                val id = raw.substringAfterLast(':')
                if (idPattern.matches(id) && prefs.getString(id, null) == null) {
                    counts[id] = (counts[id] ?: 0) + 1
                }
            }
        }
        val missingIds = counts.entries
            .sortedByDescending { it.value }
            .take(MAX_REMOTE_ARTISTS)
            .map { it.key }
        if (missingIds.isEmpty()) return

        var emptyStreak = 0
        for (group in missingIds.chunked(50).chunked(CONCURRENT_BATCHES)) {
            val groupResults = coroutineScope {
                group.map { batch ->
                    async(Dispatchers.IO) {
                        val raw = withTimeoutOrNull(4_500L) {
                            runCatching {
                                MyspotiRuntime.spotify.raw.get("https://api.spotify.com/v1/artists?ids=${batch.joinToString(",")}")
                            }.getOrNull()
                        } as? JsonObject ?: return@async emptyMap<String, List<String>>()
                        val artists = raw["artists"] as? JsonArray ?: return@async emptyMap<String, List<String>>()
                        artists.mapNotNull { entry ->
                            val artist = entry as? JsonObject ?: return@mapNotNull null
                            val id = artist["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                            val genres = (artist["genres"] as? JsonArray).orEmpty()
                                .mapNotNull { it.jsonPrimitive.contentOrNull }
                            id to genres
                        }.toMap()
                    }
                }.awaitAll()
            }
            val merged = LinkedHashMap<String, List<String>>()
            for (res in groupResults) merged.putAll(res)
            if (merged.isEmpty() || merged.values.all { it.isEmpty() }) {
                emptyStreak++
                if (emptyStreak >= 2) break
            } else {
                emptyStreak = 0
                withContext(Dispatchers.IO) {
                    val editor = context.getSharedPreferences(PREFS, 0).edit()
                    merged.forEach { (id, genres) ->
                        if (genres.isNotEmpty()) editor.putString(id, JSONArray(genres).toString())
                    }
                    editor.apply()
                }
                for ((id, genres) in merged) {
                    if (genres.isNotEmpty()) names[id] = genres
                }
                onBatch(names.mapValues { LikedGenre.fromNames(it.value) })
            }
        }
    }
}

