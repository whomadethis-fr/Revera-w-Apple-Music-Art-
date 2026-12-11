package com.music.spotui.data.local

import android.content.Context
import com.music.spotui.di.Graph
import org.json.JSONObject
import kotlin.math.pow

/**
 * Which artists this user goes to most, kept on the phone only. Two signals: the songs played
 * ([ListenHistory], each listen counts less the older it is) and the artist pages opened (kept
 * here). [ArtistWarmer] loads the top ones ahead of time so their pages open at once.
 */
object ArtistAffinity {
    private const val PREFS = "myspoti_artist_affinity"
    private const val KEY = "visits"
    private const val MAX_VISITS = 150
    /** A play or a visit counts half after this many days. */
    const val HALF_LIFE_DAYS = 30.0
    /** An opened page says more about interest than one song played. */
    private const val VISIT_WEIGHT = 3.0

    data class Visit(val name: String, val id: String, val score: Double, val atMs: Long)
    data class Candidate(val name: String, val id: String, val score: Double)

    @Volatile private var visits: Map<String, Visit>? = null
    private val lock = Any()

    private fun prefs() = Graph.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun keyOf(name: String) = name.trim().lowercase()

    private fun load(): Map<String, Visit> = visits ?: synchronized(lock) {
        visits ?: runCatching {
            val j = JSONObject(prefs().getString(KEY, null) ?: "{}")
            j.keys().asSequence().associate { k ->
                val o = j.getJSONObject(k)
                k to Visit(o.optString("n"), o.optString("i"), o.optDouble("s", 0.0), o.optLong("t"))
            }
        }.getOrDefault(emptyMap()).also { visits = it }
    }

    /** An artist page was opened. [id] may be empty (opened by name). */
    fun recordVisit(name: String, id: String, nowMs: Long = System.currentTimeMillis()) {
        if (name.isBlank() && id.isBlank()) return
        runCatching {
            synchronized(lock) {
                val cur = load()
                val k = keyOf(name).ifBlank { id }
                val old = cur[k]
                val score = (old?.let { decayed(it.score, it.atMs, nowMs) } ?: 0.0) + 1.0
                val merged = LinkedHashMap(cur)
                merged[k] = Visit(name.ifBlank { old?.name.orEmpty() }, id.ifBlank { old?.id.orEmpty() }, score, nowMs)
                if (merged.size > MAX_VISITS) merged.entries.sortedBy { it.value.atMs }.take(merged.size - MAX_VISITS).forEach { merged.remove(it.key) }
                visits = merged
                val j = JSONObject()
                merged.forEach { (key, v) -> j.put(key, JSONObject().put("n", v.name).put("i", v.id).put("s", v.score).put("t", v.atMs)) }
                prefs().edit().putString(KEY, j.toString()).apply()
            }
        }
    }

    /** The [n] artists most likely to be opened next, best first. */
    fun top(n: Int, nowMs: Long = System.currentTimeMillis()): List<Candidate> =
        rank(runCatching { ListenHistory.all() }.getOrDefault(emptyList()), load().values.toList(), nowMs, n)

    internal fun decayed(score: Double, atMs: Long, nowMs: Long): Double {
        val days = ((nowMs - atMs).coerceAtLeast(0L)) / 86_400_000.0
        return score * 0.5.pow(days / HALF_LIFE_DAYS)
    }

    internal fun rank(listens: List<ListenHistory.Listen>, visits: List<Visit>, nowMs: Long, n: Int): List<Candidate> {
        val scores = HashMap<String, Double>()
        val names = HashMap<String, String>()
        val ids = HashMap<String, String>()
        listens.forEach { l ->
            val w = decayed(1.0, l.atMs, nowMs)
            l.artists.filter { it.isNotBlank() }.forEach { a ->
                val k = keyOf(a)
                scores[k] = (scores[k] ?: 0.0) + w
                names.putIfAbsent(k, a.trim())
            }
        }
        visits.forEach { v ->
            val k = keyOf(v.name).ifBlank { return@forEach }
            scores[k] = (scores[k] ?: 0.0) + VISIT_WEIGHT * decayed(v.score, v.atMs, nowMs)
            names[k] = v.name.trim()
            if (v.id.isNotBlank()) ids[k] = v.id
        }
        return scores.entries.sortedByDescending { it.value }.take(n)
            .map { Candidate(names[it.key].orEmpty(), ids[it.key].orEmpty(), it.value) }
    }
}
