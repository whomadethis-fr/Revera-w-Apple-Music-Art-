package com.music.spotui.di

import kotlin.random.Random

/**
 * Myspoti's shuffle of a list (see [AppShuffle]): every song of the list once, in an order drawn
 * once, before the list starts over. A song twice in the list is there twice. [at] is the index of
 * the song playing in the order.
 */
internal object ShuffleOrder {
    /** [now] playing means [waitedOut] is over: another song, an ad in between does not count. */
    fun songOver(waitedOut: String?, now: String, songPrefix: String): Boolean =
        waitedOut != null && now != waitedOut && now.startsWith(songPrefix)

    /** Fisher-Yates over [songs]; [first] (one of them) opens the order. */
    fun <T> draw(songs: List<T>, first: T?, random: Random = Random.Default): List<T> {
        val order = songs.toMutableList()
        for (i in order.lastIndex downTo 1) {
            val j = random.nextInt(i + 1)
            val t = order[i]; order[i] = order[j]; order[j] = t
        }
        val from = if (first == null) -1 else order.indexOf(first)
        if (from > 0) order.add(0, order.removeAt(from))
        return order
    }

    /**
     * Deals a fresh permutation with [first] at index 0, seeded per call so consecutive shuffles
     * always yield a new order distinct from [previous] (and from [songs] when possible).
     */
    fun <T> drawFresh(songs: List<T>, first: T?, previous: List<T>? = null): List<T> {
        val rng = Random(System.nanoTime() xor (songs.size.toLong() shl 16) xor (previous?.hashCode()?.toLong() ?: 0L))
        var candidate = draw(songs, first, rng)
        val distinctCount = songs.distinct().size
        val canDiffer = if (first != null) distinctCount >= 3 else distinctCount >= 2
        if (!canDiffer) return candidate
        repeat(8) {
            val sameAsPrev = previous != null && candidate == previous
            val sameAsOrig = candidate == songs
            if (!sameAsPrev && !sameAsOrig) return candidate
            candidate = draw(songs, first, rng)
        }
        return candidate
    }

    /**
     * Balanced shuffle:
     * - Every song appears once before any repeats.
     * - [first] (if present) stays at index 0.
     * - Songs in [recentSet] are pushed toward the end of the cycle.
     * - Consecutive songs avoid sharing the same artist (and secondarily the same album)
     *   whenever alternatives exist.
     */
    fun <T> drawBalanced(
        songs: List<T>,
        first: T?,
        artistOf: (T) -> String,
        albumOf: (T) -> String,
        recentSet: Set<T> = emptySet(),
        previous: List<T>? = null,
        random: Random? = null,
    ): List<T> {
        if (songs.size <= 1) return songs
        val rng = random ?: Random(System.nanoTime() xor (songs.size.toLong() shl 16) xor (previous?.hashCode()?.toLong() ?: 0L))

        fun buildOnce(): List<T> {
            val pool = songs.toMutableList()
            val head: T? = if (first != null) {
                val idx = pool.indexOf(first)
                if (idx >= 0) pool.removeAt(idx) else null
            } else null

            val fresh = pool.filter { it !in recentSet }.shuffled(rng).toMutableList()
            val recent = pool.filter { it in recentSet }.shuffled(rng).toMutableList()

            fun spreadGroup(group: MutableList<T>, prevSeed: T?): List<T> {
                val out = ArrayList<T>(group.size)
                var lastArtist = prevSeed?.let(artistOf)?.trim()?.lowercase().orEmpty()
                var lastAlbum = prevSeed?.let(albumOf)?.trim()?.lowercase().orEmpty()
                val artistCounts = HashMap<String, Int>()
                for (item in group) {
                    val a = artistOf(item).trim().lowercase()
                    artistCounts[a] = (artistCounts[a] ?: 0) + 1
                }
                while (group.isNotEmpty()) {
                    var pickedIdx = -1
                    var bestScore = -1
                    for (i in group.indices) {
                        val a = artistOf(group[i]).trim().lowercase()
                        val al = albumOf(group[i]).trim().lowercase()
                        if (lastArtist.isEmpty() || a != lastArtist) {
                            val freq = artistCounts[a] ?: 0
                            val albumBonus = if (lastAlbum.isEmpty() || al != lastAlbum) 1000 else 0
                            val score = albumBonus + freq * 10
                            if (score > bestScore) {
                                bestScore = score
                                pickedIdx = i
                            }
                        }
                    }
                    if (pickedIdx < 0) pickedIdx = 0
                    val chosen = group.removeAt(pickedIdx)
                    out.add(chosen)
                    lastArtist = artistOf(chosen).trim().lowercase()
                    lastAlbum = albumOf(chosen).trim().lowercase()
                    artistCounts[lastArtist] = ((artistCounts[lastArtist] ?: 1) - 1).coerceAtLeast(0)
                }
                return out
            }

            val result = ArrayList<T>(songs.size)
            if (head != null) result.add(head)
            val spreadFresh = spreadGroup(fresh, head)
            result.addAll(spreadFresh)
            val spreadRecent = spreadGroup(recent, result.lastOrNull())
            result.addAll(spreadRecent)
            return result
        }

        var candidate = buildOnce()
        val distinctCount = songs.distinct().size
        val canDiffer = if (first != null) distinctCount >= 3 else distinctCount >= 2
        if (!canDiffer) return candidate
        repeat(6) {
            val sameAsPrev = previous != null && candidate == previous
            val sameAsOrig = candidate == songs
            if (!sameAsPrev && !sameAsOrig) return candidate
            candidate = buildOnce()
        }
        return candidate
    }

    /**
     * Shuffles [items] into a fresh permutation whose keys differ from [previousKeys] (and from
     * the unshuffled key sequence) whenever at least 2 distinct items exist.
     */
    fun <T, K> shuffleFresh(items: List<T>, previousKeys: List<K>? = null, keyOf: (T) -> K): List<T> {
        if (items.size <= 1) return items
        val origKeys = items.map(keyOf)
        if (origKeys.distinct().size <= 1) return items
        val rng = Random(System.nanoTime() xor (items.size.toLong() shl 16) xor (previousKeys?.hashCode()?.toLong() ?: 0L))
        var candidate = items.shuffled(rng)
        repeat(8) {
            val keys = candidate.map(keyOf)
            val sameAsPrev = previousKeys != null && keys == previousKeys
            val sameAsOrig = keys == origKeys
            if (!sameAsPrev && !sameAsOrig) return candidate
            candidate = items.shuffled(rng)
        }
        return candidate
    }

    /**
     * The order dealt before, for the list as it is now ([songs]): the songs still in it keep their
     * place, the ones gone are dropped, and the ones added since go at random places after the song
     * playing, so they still come in this round. The new order and the playing song's index in it.
     */
    fun <T> refresh(order: List<T>, at: Int, songs: List<T>, random: Random = Random.Default): Pair<List<T>, Int> {
        val left = songs.groupingBy { it }.eachCount().toMutableMap()
        val kept = ArrayList<T>(songs.size)
        var now = -1
        order.forEachIndexed { i, t ->
            val n = left[t] ?: 0
            if (n > 0) {
                left[t] = n - 1
                if (i == at) now = kept.size
                kept += t
            } else if (i <= at) now = kept.lastIndex
        }
        val added = songs.filter { t -> (left[t] ?: 0).let { n -> if (n > 0) { left[t] = n - 1; true } else false } }
        added.forEach { kept.add(now + 1 + random.nextInt(kept.size - now), it) }
        return kept to now
    }

    /**
     * [song] picked in the list while its order plays: it plays now, right after the song at [at]
     * (the songs before stay as heard, the rest keeps its order). Its first place still to come is
     * taken, else its last one. The new order and the picked song's index; null: not in the order.
     */
    fun <T> pick(order: List<T>, at: Int, song: T): Pair<List<T>, Int>? {
        val from = (at + 1 until order.size).firstOrNull { order[it] == song } ?: order.lastIndexOf(song).takeIf { it >= 0 } ?: return null
        val to = if (from > at) at + 1 else at.coerceAtLeast(0)
        if (from == to) return order to to
        val moved = order.toMutableList()
        moved.add(to, moved.removeAt(from))
        return moved to to
    }
}
