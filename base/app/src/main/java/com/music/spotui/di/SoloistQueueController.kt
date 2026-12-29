// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.di

/**
 * Order-independent fingerprint of a set of track URIs so equivalent context links
 * (e.g. `spotify:collection:tracks` vs `spotify:user:<u>:collection` vs Spotify's
 * mirrored Liked Songs `spotify:playlist:...` containing the exact same 4,092 tracks)
 * match without rebuilding an active shuffle sequence.
 */
internal data class TrackSetFingerprint(
    val count: Int,
    val xorHash: Long,
    val sumHash: Long,
) {
    companion object {
        fun of(uris: Iterable<String>): TrackSetFingerprint {
            val seen = HashSet<String>(64)
            var xor = 0L
            var sum = 0L
            for (u in uris) {
                val cleaned = canonicalTrackUri(u) ?: continue
                if (seen.add(cleaned)) {
                    val h = mix64(cleaned.hashCode().toLong())
                    xor = xor xor h
                    sum += h
                }
            }
            return TrackSetFingerprint(seen.size, xor, sum)
        }

        private fun mix64(z0: Long): Long {
            var z = z0 + -7046029254386353131L
            z = (z xor (z ushr 30)) * -4658895280553007687L
            z = (z xor (z ushr 27)) * -7723592293110700685L
            return z xor (z ushr 31)
        }
    }
}

internal fun canonicalTrackUri(raw: String?): String? {
    val clean = raw?.substringBefore('|')?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        clean.startsWith("spotify:track:") -> clean
        clean.startsWith("spotify:episode:") -> clean
        clean.startsWith("spotify:chapter:") -> clean
        else -> null
    }
}

internal fun canonicalContextUri(raw: String?): String {
    val s = raw?.trim().orEmpty()
    if (s.isEmpty()) return ""
    // Treat `spotify:user:<id>:collection` and `spotify:collection:tracks` as the same context.
    if (s == "spotify:collection:tracks" || (s.startsWith("spotify:user:") && s.endsWith(":collection"))) {
        return "spotify:collection:tracks"
    }
    return s
}

/**
 * Pure-Kotlin, O(1)-indexed single-owner queue & shuffle controller used when Revera/Soloist
 * owns playback order.
 *
 * Guarantees:
 * - One explicit ordered list per session ([orderedUris]), plus [userQueued] ahead of context tail.
 * - O(1) index/membership checks ([orderIndex], [plainSet], [plainIndex]) so skips never freeze
 *   the main thread on 4,000+ track playlists.
 * - Switching only the context URI alias for the SAME track set never discards or reshuffles [orderedUris].
 * - Sliding window ([WINDOW_DEFAULT_SIZE]) avoids pushing 4,000+ URIs upfront and extends smoothly.
 * - Lookahead plans next 1..2 track IDs keyed by track ID, never by mutable list position.
 * - Server-reported upcoming orders never mutate local queue order while owned locally.
 */
class SoloistQueueController(
    private val shuffleFn: (uris: List<String>, anchor: String?, prev: List<String>?) -> List<String> = ShuffleOrder::drawFresh,
) {
    companion object {
        const val REPEAT_OFF = 0
        const val REPEAT_CONTEXT = 1
        const val REPEAT_TRACK = 2
        const val REPEAT_ONCE = 3
        const val WINDOW_DEFAULT_SIZE = 80
        const val WINDOW_EXTEND_THRESHOLD = 25
    }

    data class Snapshot(
        val contextUri: String?,
        val currentUri: String?,
        val currentIndex: Int,
        val orderedUris: List<String>,
        val userQueuedUris: List<String>,
        val shuffleEnabled: Boolean,
        val upcomingUris: List<String>,
        val windowUris: List<String>,
    )

    private var contextUri: String? = null
    private var contextAliases: LinkedHashSet<String> = linkedSetOf()
    private var orderedUris: MutableList<String> = ArrayList()
    private val orderIndex = HashMap<String, Int>()
    private var plainUris: List<String> = emptyList()
    private val plainSet = HashSet<String>()
    private val plainIndex = HashMap<String, Int>()
    private var trackSetFp: TrackSetFingerprint = TrackSetFingerprint(0, 0L, 0L)
    private var userQueued: MutableList<String> = ArrayList()
    private val history = ArrayList<String>()
    private var currentIndex: Int = -1
    private var currentUri: String? = null
    private var shuffleEnabled: Boolean = false
    private var lastShuffled: List<String>? = null
    private var pushedWindowTailUri: String? = null
    private var lastPreloadedIds: Set<String> = emptySet()

    @Synchronized
    fun start(
        contextUri: String?,
        tappedUri: String?,
        plainOrder: List<String>,
        shuffle: Boolean,
    ): Snapshot {
        val dedupPlain = ArrayList<String>(plainOrder.size)
        val seen = HashSet<String>(plainOrder.size * 2 + 1)
        for (raw in plainOrder) {
            val u = canonicalTrackUri(raw) ?: continue
            if (seen.add(u)) dedupPlain.add(u)
        }
        val cleanTap = canonicalTrackUri(tappedUri)
        if (cleanTap != null && seen.add(cleanTap)) {
            dedupPlain.add(0, cleanTap)
        }
        plainUris = dedupPlain
        rebuildPlainMapsLocked()
        trackSetFp = TrackSetFingerprint.of(dedupPlain)

        this.contextUri = contextUri
        contextAliases.clear()
        if (!contextUri.isNullOrBlank()) {
            contextAliases.add(contextUri)
            contextAliases.add(canonicalContextUri(contextUri))
        }
        userQueued.clear()
        history.clear()
        shuffleEnabled = shuffle
        pushedWindowTailUri = null

        if (dedupPlain.isEmpty()) {
            orderedUris.clear()
            orderIndex.clear()
            currentIndex = -1
            currentUri = cleanTap
            if (cleanTap != null) history.add(cleanTap)
            return snapshotLocked()
        }

        val anchor = cleanTap ?: dedupPlain.first()
        val seq = if (shuffle) {
            shuffleFn(dedupPlain, anchor, lastShuffled).also { lastShuffled = it }
        } else {
            dedupPlain
        }
        orderedUris = ArrayList(seq)
        rebuildOrderIndexLocked()
        currentIndex = orderIndex[anchor] ?: 0
        currentUri = orderedUris.getOrNull(currentIndex) ?: anchor
        currentUri?.let { history.add(it) }
        pushedWindowTailUri = peekWindowLocked().lastOrNull()
        return snapshotLocked()
    }

    /**
     * Handles an incoming click or context switch while playing.
     * - If the target context is just an alias / mirrored playlist for the SAME track set while
     *   shuffled and [tappedUri] is null or inside the active deck, preserves the existing order.
     * - If switching to a different context/track set, cleanly replaces the session starting at [tappedUri].
     */
    @Synchronized
    fun selectOrSwitch(
        newContextUri: String?,
        tappedUri: String?,
        newPlainOrder: List<String>,
        shuffle: Boolean,
    ): Snapshot {
        val cleanTap = canonicalTrackUri(tappedUri)
        val sameTrackSet = matchesTrackSetLocked(newPlainOrder)
        val isAlias = isSameContextAliasLocked(newContextUri)
        if ((isAlias || sameTrackSet) && orderedUris.isNotEmpty() && this.shuffleEnabled == shuffle) {
            if (!newContextUri.isNullOrBlank()) {
                contextAliases.add(newContextUri)
                contextAliases.add(canonicalContextUri(newContextUri))
            }
            if (cleanTap == null || cleanTap == currentUri) {
                return snapshotLocked()
            }
            // User tapped a specific song inside the same already-active session: move immediately to it.
            jumpTo(cleanTap)
            return snapshotLocked()
        }
        return start(newContextUri, cleanTap, newPlainOrder, shuffle)
    }

    /**
     * Called when Spotify reports another URI (e.g. mirrored playlist URI for Liked Songs)
     * with the same track set: records the alias without resetting or reshuffling.
     */
    @Synchronized
    fun preserveOrderOnContextAlias(newContextUri: String?, candidateTrackUris: List<String>? = null): Boolean {
        if (orderedUris.isEmpty()) return false
        val matches = isSameContextAliasLocked(newContextUri) ||
            (candidateTrackUris != null && matchesTrackSetLocked(candidateTrackUris))
        if (!matches) return false
        if (!newContextUri.isNullOrBlank()) {
            contextAliases.add(newContextUri)
            contextAliases.add(canonicalContextUri(newContextUri))
        }
        return true
    }

    /**
     * Ignores any external/Spotify-reported "next" track order while Revera owns the queue.
     * Returns false so callers know server order was rejected.
     */
    fun acceptServerProposedOrder(@Suppress("UNUSED_PARAMETER") serverNextUris: List<String>): Boolean = false

    @Synchronized
    fun toggleShuffle(enable: Boolean): Snapshot {
        val cur = currentUri ?: orderedUris.getOrNull(currentIndex)
        if (enable == shuffleEnabled && orderedUris.isNotEmpty()) return snapshotLocked()
        shuffleEnabled = enable
        if (plainUris.isEmpty()) return snapshotLocked()

        if (enable) {
            val anchor = cur?.takeIf { it in plainSet } ?: plainUris.first()
            val dealt = shuffleFn(plainUris, anchor, lastShuffled)
            lastShuffled = dealt
            orderedUris = ArrayList(dealt)
            rebuildOrderIndexLocked()
            currentIndex = orderIndex[anchor] ?: 0
            currentUri = orderedUris.getOrNull(currentIndex) ?: anchor
        } else {
            orderedUris = ArrayList(plainUris)
            rebuildOrderIndexLocked()
            currentIndex = if (cur != null) orderIndex[cur] ?: 0 else 0
            currentUri = orderedUris.getOrNull(currentIndex) ?: cur
        }
        pushedWindowTailUri = peekWindowLocked().lastOrNull()
        return snapshotLocked()
    }

    /**
     * Installs or restores an unshuffled [plainOrder] around [currentUri] (e.g., when turning
     * Shuffle OFF mid-track) while keeping any user-queued tracks at the front of Next Up.
     */
    @Synchronized
    fun syncPlainOrderAroundCurrent(
        currentUri: String,
        contextUri: String?,
        plainOrder: List<String>,
        userQueuedUris: List<String> = userQueued.toList(),
    ): Snapshot {
        val cleanCur = canonicalTrackUri(currentUri) ?: currentUri
        val dedupPlain = ArrayList<String>(plainOrder.size + 1)
        val seen = HashSet<String>(plainOrder.size * 2 + 2)
        for (raw in plainOrder) {
            val u = canonicalTrackUri(raw) ?: continue
            if (seen.add(u)) dedupPlain.add(u)
        }
        if (cleanCur.startsWith("spotify:") && seen.add(cleanCur)) {
            dedupPlain.add(0, cleanCur)
        }
        plainUris = dedupPlain
        rebuildPlainMapsLocked()
        trackSetFp = TrackSetFingerprint.of(dedupPlain)
        if (!contextUri.isNullOrBlank()) {
            this.contextUri = contextUri
            contextAliases.add(contextUri)
            contextAliases.add(canonicalContextUri(contextUri))
        }
        userQueued = ArrayList(userQueuedUris.mapNotNull(::canonicalTrackUri))
        shuffleEnabled = false
        orderedUris = ArrayList(dedupPlain)
        rebuildOrderIndexLocked()
        currentIndex = orderIndex[cleanCur] ?: 0
        this.currentUri = orderedUris.getOrNull(currentIndex) ?: cleanCur
        pushedWindowTailUri = peekWindowLocked().lastOrNull()
        return snapshotLocked()
    }

    @Synchronized
    fun addToQueue(uri: String, playNext: Boolean = false): Snapshot {
        val clean = canonicalTrackUri(uri) ?: return snapshotLocked()
        if (playNext) userQueued.add(0, clean) else userQueued.add(clean)
        return snapshotLocked()
    }

    @Synchronized
    fun addAllToQueue(uris: List<String>, playNext: Boolean = false): Snapshot {
        val cleaned = uris.mapNotNull(::canonicalTrackUri)
        if (cleaned.isEmpty()) return snapshotLocked()
        if (playNext) {
            userQueued.addAll(0, cleaned)
        } else {
            userQueued.addAll(cleaned)
        }
        pushedWindowTailUri = null
        return snapshotLocked()
    }

    @Synchronized
    fun insertUserQueued(uri: String, index: Int): Snapshot {
        val clean = canonicalTrackUri(uri) ?: return snapshotLocked()
        userQueued.add(index.coerceIn(0, userQueued.size), clean)
        pushedWindowTailUri = null
        return snapshotLocked()
    }

    @Synchronized
    fun clear() {
        contextUri = null
        contextAliases.clear()
        orderedUris.clear()
        orderIndex.clear()
        plainUris = emptyList()
        plainSet.clear()
        plainIndex.clear()
        trackSetFp = TrackSetFingerprint(0, 0L, 0L)
        userQueued.clear()
        history.clear()
        currentIndex = -1
        currentUri = null
        pushedWindowTailUri = null
        lastPreloadedIds = emptySet()
    }

    @Synchronized
    fun syncCurrentUri(uri: String): Boolean {
        val clean = canonicalTrackUri(uri) ?: return false
        if (clean == currentUri) return true
        val qIdx = userQueued.indexOf(clean)
        if (qIdx >= 0) {
            userQueued.subList(0, qIdx + 1).clear()
            currentUri = clean
            if (history.lastOrNull() != clean) history.add(clean)
            return true
        }
        val idx = orderIndex[clean] ?: return false
        currentIndex = idx
        currentUri = clean
        if (history.lastOrNull() != clean) history.add(clean)
        return true
    }

    @Synchronized
    fun reorderUserQueued(fromIdx: Int, toIdx: Int): Snapshot {
        if (fromIdx !in userQueued.indices || toIdx !in userQueued.indices || fromIdx == toIdx) {
            return snapshotLocked()
        }
        val moved = userQueued.removeAt(fromIdx)
        userQueued.add(toIdx, moved)
        pushedWindowTailUri = null
        return snapshotLocked()
    }

    @Synchronized
    fun removeUserQueued(uri: String): Snapshot {
        val clean = canonicalTrackUri(uri) ?: uri
        val idx = userQueued.indexOf(clean)
        if (idx >= 0) {
            userQueued.removeAt(idx)
            pushedWindowTailUri = null
        }
        return snapshotLocked()
    }

    @Synchronized
    fun removeUpcoming(uri: String): Snapshot {
        val clean = canonicalTrackUri(uri) ?: uri
        val idx = orderIndex[clean] ?: return snapshotLocked()
        if (idx > currentIndex) {
            orderedUris.removeAt(idx)
            rebuildOrderIndexLocked(startAt = idx)
            pushedWindowTailUri = null
        }
        return snapshotLocked()
    }

    @Synchronized
    fun clearUserQueued(): Snapshot {
        userQueued.clear()
        pushedWindowTailUri = null
        return snapshotLocked()
    }

    @Synchronized
    fun reorderUpcoming(fromOffset: Int, toOffset: Int): Snapshot {
        val base = currentIndex + 1
        val upcomingCount = (orderedUris.size - base).coerceAtLeast(0)
        if (fromOffset !in 0 until upcomingCount || toOffset !in 0 until upcomingCount || fromOffset == toOffset) {
            return snapshotLocked()
        }
        val moved = orderedUris.removeAt(base + fromOffset)
        orderedUris.add(base + toOffset, moved)
        rebuildOrderIndexLocked(startAt = base)
        pushedWindowTailUri = null
        return snapshotLocked()
    }

    /** Jumps directly to [targetUri], preferring queued tracks first or rotating/indexing context order. */
    @Synchronized
    fun jumpTo(targetUri: String): Boolean {
        val clean = canonicalTrackUri(targetUri) ?: return false
        val qIdx = userQueued.indexOf(clean)
        if (qIdx >= 0) {
            val picked = userQueued.removeAt(qIdx)
            currentUri = picked
            if (history.lastOrNull() != picked) history.add(picked)
            return true
        }
        val idx = orderIndex[clean] ?: return false
        if (shuffleEnabled && idx < currentIndex && currentIndex in orderedUris.indices) {
            val (pickedOrder, pickedAt) = ShuffleOrder.pick(orderedUris, currentIndex, clean) ?: (orderedUris to idx)
            orderedUris = ArrayList(pickedOrder)
            rebuildOrderIndexLocked()
            currentIndex = pickedAt
        } else {
            currentIndex = idx
        }
        currentUri = orderedUris.getOrNull(currentIndex) ?: clean
        if (history.lastOrNull() != clean) history.add(clean)
        pushedWindowTailUri = null
        return true
    }

    @Synchronized
    fun skipForward(repeatMode: Int = REPEAT_OFF, naturalEnd: Boolean = false): String? {
        if (naturalEnd && (repeatMode == REPEAT_TRACK || repeatMode == REPEAT_ONCE)) {
            return currentUri
        }
        if (userQueued.isNotEmpty()) {
            val nextQ = userQueued.removeAt(0)
            currentUri = nextQ
            if (history.lastOrNull() != nextQ) history.add(nextQ)
            return nextQ
        }
        if (orderedUris.isEmpty()) return null
        val nextIdx = currentIndex + 1
        if (nextIdx < orderedUris.size) {
            currentIndex = nextIdx
            val next = orderedUris[nextIdx]
            currentUri = next
            if (history.lastOrNull() != next) history.add(next)
            return next
        }
        if (repeatMode == REPEAT_CONTEXT) {
            if (shuffleEnabled && orderedUris.size >= 2) {
                val finished = currentUri
                var fresh = shuffleFn(plainUris.ifEmpty { orderedUris }, null, orderedUris)
                if (fresh.firstOrNull() == finished && fresh.size >= 2) {
                    val m = fresh.toMutableList()
                    m.add(m.removeAt(0))
                    fresh = m
                }
                lastShuffled = fresh
                orderedUris = ArrayList(fresh)
                rebuildOrderIndexLocked()
            }
            currentIndex = 0
            val next = orderedUris.firstOrNull() ?: return null
            currentUri = next
            if (history.lastOrNull() != next) history.add(next)
            pushedWindowTailUri = null
            return next
        }
        return null
    }

    @Synchronized
    fun skipBackward(): String? {
        if (orderedUris.isEmpty()) return null
        if (currentIndex > 0) {
            currentIndex -= 1
            val prev = orderedUris[currentIndex]
            currentUri = prev
            return prev
        }
        val cur = currentUri
        if (history.size >= 2) {
            val prevFromHistory = history[history.size - 2]
            if (prevFromHistory != cur) {
                val idx = orderIndex[prevFromHistory]
                if (idx != null) {
                    currentIndex = idx
                    currentUri = prevFromHistory
                    return prevFromHistory
                }
            }
        }
        return orderedUris.firstOrNull()
    }

    /**
     * Sliding window starting at the active song (`currentUri` at window index 0) and taking up to
     * [maxWindow] total items (hand-queued first, then context tail) so huge playlists start immediately
     * without uploading 4,000+ URIs upfront.
     */
    @Synchronized
    fun currentWindow(maxWindow: Int = WINDOW_DEFAULT_SIZE): List<String> {
        val out = peekWindowLocked(maxWindow)
        pushedWindowTailUri = out.lastOrNull()
        return out
    }

    @Synchronized
    fun markWindowPushed(tailUri: String?) {
        pushedWindowTailUri = tailUri?.let { canonicalTrackUri(it) ?: it }
    }

    @Synchronized
    fun contextUpcoming(limit: Int = WINDOW_DEFAULT_SIZE): List<String> {
        if (orderedUris.isEmpty()) return emptyList()
        val cap = limit.coerceAtLeast(1)
        val start = (currentIndex + 1).coerceAtLeast(0)
        if (start >= orderedUris.size) return emptyList()
        return orderedUris.subList(start, minOf(orderedUris.size, start + cap)).toList()
    }

    sealed class AutoTransitionResult {
        /** Engine naturally transitioned to the exact expected next track; local cursor is now synced. */
        object Aligned : AutoTransitionResult()
        /** Engine drifted (e.g. Spotify artist/track autoplay); local cursor advanced to [expectedNextUri] to enforce. */
        data class Drifted(val expectedNextUri: String) : AutoTransitionResult()
        /** Controller has no active session, repeat-track is active, or the queue finished naturally. */
        object Unmanaged : AutoTransitionResult()
    }

    /**
     * Evaluates an automatic (non-manual) track transition reported by Soloist ([fromUri] -> [toUri]).
     * - If [toUri] matches the expected next track (user-queued head or next context item), advances
     *   local state cleanly and returns [AutoTransitionResult.Aligned].
     * - If Soloist drifted to an unexpected track (such as Spotify's single-track artist radio /
     *   autoplay), advances local state to the true next track and returns [AutoTransitionResult.Drifted]
     *   so the caller immediately enforces the real queue order.
     */
    @Synchronized
    fun onAutomaticTransition(
        fromUri: String,
        toUri: String,
        repeatMode: Int = REPEAT_OFF,
    ): AutoTransitionResult {
        val cleanFrom = canonicalTrackUri(fromUri) ?: return AutoTransitionResult.Unmanaged
        val cleanTo = canonicalTrackUri(toUri) ?: return AutoTransitionResult.Unmanaged
        if (cleanFrom == cleanTo) return AutoTransitionResult.Unmanaged
        if (orderedUris.isEmpty() && userQueued.isEmpty()) return AutoTransitionResult.Unmanaged
        if (repeatMode == REPEAT_TRACK || repeatMode == REPEAT_ONCE) return AutoTransitionResult.Unmanaged

        // 1. User-queued items always come strictly first.
        if (userQueued.isNotEmpty()) {
            val expectedQ = userQueued.first()
            return if (cleanTo == expectedQ) {
                userQueued.removeAt(0)
                currentUri = cleanTo
                if (history.lastOrNull() != cleanTo) history.add(cleanTo)
                AutoTransitionResult.Aligned
            } else {
                val nextQ = userQueued.removeAt(0)
                currentUri = nextQ
                if (history.lastOrNull() != nextQ) history.add(nextQ)
                AutoTransitionResult.Drifted(nextQ)
            }
        }

        if (orderedUris.isEmpty()) return AutoTransitionResult.Unmanaged

        // Anchor strictly on the track that just finished (`cleanFrom`), not on any drifted URI.
        val fromIdx = when {
            currentIndex in orderedUris.indices && orderedUris[currentIndex] == cleanFrom -> currentIndex
            else -> orderIndex[cleanFrom] ?: if (currentUri == cleanFrom) currentIndex else return AutoTransitionResult.Unmanaged
        }
        if (fromIdx !in orderedUris.indices) return AutoTransitionResult.Unmanaged

        val nextIdx = fromIdx + 1
        if (nextIdx < orderedUris.size) {
            val expected = orderedUris[nextIdx]
            currentIndex = nextIdx
            currentUri = expected
            if (history.lastOrNull() != expected) history.add(expected)
            return if (cleanTo == expected) {
                AutoTransitionResult.Aligned
            } else {
                AutoTransitionResult.Drifted(expected)
            }
        }

        if (repeatMode == REPEAT_CONTEXT) {
            val expected = if (shuffleEnabled && orderedUris.size >= 2) {
                val finished = cleanFrom
                var fresh = shuffleFn(plainUris.ifEmpty { orderedUris }, null, orderedUris)
                if (fresh.firstOrNull() == finished && fresh.size >= 2) {
                    val m = fresh.toMutableList()
                    m.add(m.removeAt(0))
                    fresh = m
                }
                lastShuffled = fresh
                orderedUris = ArrayList(fresh)
                rebuildOrderIndexLocked()
                pushedWindowTailUri = null
                orderedUris.firstOrNull()
            } else {
                orderedUris.firstOrNull()
            } ?: return AutoTransitionResult.Unmanaged
            currentIndex = 0
            currentUri = expected
            if (history.lastOrNull() != expected) history.add(expected)
            return if (cleanTo == expected) {
                AutoTransitionResult.Aligned
            } else {
                AutoTransitionResult.Drifted(expected)
            }
        }

        return AutoTransitionResult.Unmanaged
    }

    /** True when the remaining context items up to [pushedWindowTailUri] fall below [threshold] and more context tracks exist. */
    @Synchronized
    fun needsWindowExtension(threshold: Int = WINDOW_EXTEND_THRESHOLD): Boolean {
        val contextRemaining = (orderedUris.size - 1 - currentIndex).coerceAtLeast(0)
        if (contextRemaining <= 0) return false
        val tailUri = pushedWindowTailUri ?: return true
        val windowContext = contextUpcoming(limit = WINDOW_DEFAULT_SIZE)
        val idxTail = windowContext.indexOf(tailUri)
        val remainingInWindow = if (idxTail >= 0) idxTail + 1 else 0
        return remainingInWindow <= threshold && contextRemaining > remainingInWindow
    }

    /** Returns up to [maxCount] next track IDs (keyed by ID) that need preloading now. */
    @Synchronized
    fun planLookaheadIds(maxCount: Int = 2): List<String> {
        val candidates = upcomingLocked(limit = maxCount).map { it.substringAfterLast(':') }.filter { it.isNotBlank() }
        val toPrepare = candidates.filter { it !in lastPreloadedIds }
        lastPreloadedIds = LinkedHashSet(candidates)
        return toPrepare
    }

    /** O(1) / O(|sent|) subset check replacing `ArrayList.containsAll` O(N^2) freezes. */
    @Synchronized
    fun isSubsetOfPlain(ctx: String, sent: List<String>?): Boolean {
        if (sent == null || !isSameContextAliasLocked(ctx)) return false
        if (sent === orderedUris || sent === plainUris) return true
        if (sent.size > plainSet.size && sent.size > orderIndex.size) return false
        for (raw in sent) {
            val u = canonicalTrackUri(raw) ?: raw
            if (u !in plainSet && u !in orderIndex) return false
        }
        return true
    }

    @Synchronized
    fun containsUri(uri: String): Boolean {
        val clean = canonicalTrackUri(uri) ?: uri
        return clean in orderIndex || clean in userQueued
    }

    @Synchronized
    fun hasSession(): Boolean = orderedUris.isNotEmpty() || userQueued.isNotEmpty()

    @Synchronized
    fun snapshot(): Snapshot = snapshotLocked()

    private fun peekWindowLocked(maxWindow: Int = WINDOW_DEFAULT_SIZE): List<String> {
        val cap = maxWindow.coerceAtLeast(1)
        val out = ArrayList<String>(cap)
        val cur = currentUri ?: orderedUris.getOrNull(currentIndex)
        if (cur != null) out.add(cur)
        for (q in userQueued) {
            if (out.size >= cap) break
            out.add(q)
        }
        val tailStart = (currentIndex + 1).coerceAtLeast(0)
        for (i in tailStart until orderedUris.size) {
            if (out.size >= cap) break
            out.add(orderedUris[i])
        }
        return out
    }

    private fun snapshotLocked(): Snapshot {
        val upcoming = upcomingLocked(limit = WINDOW_DEFAULT_SIZE)
        return Snapshot(
            contextUri = contextUri,
            currentUri = currentUri,
            currentIndex = currentIndex,
            orderedUris = orderedUris.toList(),
            userQueuedUris = userQueued.toList(),
            shuffleEnabled = shuffleEnabled,
            upcomingUris = upcoming,
            windowUris = peekWindowLocked(),
        )
    }

    private fun upcomingLocked(limit: Int): List<String> {
        val out = ArrayList<String>(minOf(limit, orderedUris.size + userQueued.size))
        for (u in userQueued) {
            if (out.size >= limit) return out
            out.add(u)
        }
        val start = (currentIndex + 1).coerceAtLeast(0)
        for (i in start until orderedUris.size) {
            if (out.size >= limit) break
            out.add(orderedUris[i])
        }
        return out
    }

    private fun isSameContextAliasLocked(candidate: String?): Boolean {
        if (candidate.isNullOrBlank()) return contextUri.isNullOrBlank()
        if (candidate == contextUri || candidate in contextAliases) return true
        val canon = canonicalContextUri(candidate)
        return canon in contextAliases
    }

    private fun matchesTrackSetLocked(candidateUris: List<String>): Boolean {
        if (trackSetFp.count == 0 || candidateUris.isEmpty()) return false
        val fp = TrackSetFingerprint.of(candidateUris)
        return fp == trackSetFp
    }

    private fun rebuildOrderIndexLocked(startAt: Int = 0) {
        if (startAt == 0) orderIndex.clear()
        for (i in startAt until orderedUris.size) {
            orderIndex[orderedUris[i]] = i
        }
    }

    private fun rebuildPlainMapsLocked() {
        plainSet.clear()
        plainIndex.clear()
        plainUris.forEachIndexed { idx, uri ->
            plainSet.add(uri)
            plainIndex[uri] = idx
        }
    }
}
