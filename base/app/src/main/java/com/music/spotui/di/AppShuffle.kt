package com.music.spotui.di

import app.myspoti.host.android.AppLog
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.myspoti.host.android.MyspotiRuntime
import app.myspoti.engine.R
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.ContextPageModel
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.preferences.AppShufflePref
import com.music.spotui.ui.screens.SmartShuffle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * Persistent queue-level shuffle manager for Spotify playback across NativeAudio, Soloist, and
 * Web Player.
 *
 * When shuffle is enabled on a context (e.g. A -> B -> C -> D -> E -> F with A playing), this
 * manager generates ONE complete shuffled sequence (e.g. A -> E -> C -> F -> B -> D) and stores
 * it persistently in [order] with current playback index [at] and playback [history].
 *
 * Every track advancement — manual Next, manual Previous, AND automatic natural track completion —
 * routes through the shared [advance] / [onAutomaticTransition] logic so playback strictly follows
 * E -> C -> F -> B -> D through the entire shuffle cycle without ever falling back to the original
 * playlist order.
 */
object AppShuffle {
    private const val TRACK = "spotify:track:"
    private const val SYNTHETIC_CTX = "spotify:revera:shuffled"

    /** The page reporting another list for that long after a play: the play did not land. */
    private const val LAND_MS = 15_000L

    /** The page turning its shuffle back on within that after a play is Spotify keeping it. */
    private const val IMPOSED_MS = 30_000L

    /** Window during which an in-flight AppShuffle dispatch is expected to land on the engine. */
    private const val DISPATCH_GUARD_MS = 4_500L

    private val main = Handler(Looper.getMainLooper())

    /** Bumped by every play and by the end of the shuffle: a list loaded for an older one plays nothing. */
    private val gen = AtomicInteger()

    /** The list played in Revera's persistent shuffled order (null: none). */
    @Volatile private var list: String? = null
    /** Known equivalent URIs for the active track set (e.g. `collection:tracks` vs mirrored playlist URI). */
    private var contextAliases: MutableSet<String> = linkedSetOf()
    private var trackSetFp: TrackSetFingerprint = TrackSetFingerprint(0, 0L, 0L)

    /** Complete shuffled track URI sequence for the active cycle, [at]: index of playing song. */
    private var order: List<String> = emptyList()
    private var orderIndex: Map<String, Int> = emptyMap()
    private var orderedSongsCache: List<SongsModel> = emptyList()
    private var at = -1

    /** Track metadata lookup for every URI in [order] so queue UI and skips resolve cleanly. */
    private var songsByUri: Map<String, SongsModel> = emptyMap()

    /** Playback history of URIs played in the active shuffle cycle. */
    private val history = ArrayList<String>()

    /** The order the list plays in without shuffle (a sorted list's; null: the list's own). */
    private var plain: List<String>? = null
    private var plainSet: Set<String> = emptySet()

    /** True once [order] has been delivered to the active playback engine (Soloist / Native / Web). */
    private var orderLoadedInEngine = false

    /**
     * True when shuffle was enabled mid-song while [order][0] was already playing: the current
     * track keeps playing uninterrupted and the very next advance (manual Next OR natural end)
     * moves directly to [order][1] and loads the shuffled order into the engine.
     */
    private var pendingShuffleOn = false

    /** The page reported the list since the play. */
    private var landed = false
    private var startedAt = 0L

    /** Spotify's shuffle came back on once and was turned off again. */
    private var retried = false

    /** Guard preventing duplicate dispatch while our own playAtIndex command is landing. */
    @Volatile private var dispatchingTargetUri: String? = null
    @Volatile private var dispatchingUntilMs: Long = 0L

    /** Last track URI included in the most recent sliding window pushed to Soloist. */
    @Volatile private var pushedWindowTailUri: String? = null

    /**
     * When shuffle is turned OFF mid-song, keeps the current song playing without interruption
     * and transitions smoothly back into the original unshuffled playlist order on the next
     * manual skip or automatic track completion.
     */
    private data class PendingUnshuffle(
        val contextUri: String,
        val fromUri: String,
        val plainUris: List<String>,
        val plainIndex: Map<String, Int>,
        val backOrder: List<String>?,
        val songsByUri: Map<String, SongsModel>,
    )

    internal const val SYNTHETIC_CTX_PUBLIC = SYNTHETIC_CTX

    fun canonicalContextUri(raw: String?): String = com.music.spotui.di.canonicalContextUri(raw)

    @Volatile private var pendingUnshuffle: PendingUnshuffle? = null

    fun hasPendingUnshuffle(): Boolean = pendingUnshuffle != null

    /** True when the active order was armed by SmartShuffle rather than regular shuffle. */
    @Volatile private var smartOwned: Boolean = false

    /** Lists Spotify keeps on its own shuffle for this account, this session. */
    private val imposed = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /** The last dealt shuffled URI order, so turning Shuffle off and back on deals a fresh set. */
    private var lastDealtOrder: List<String>? = null

    /** Snapshot of the unshuffled queue taken before shuffling, so disabling Shuffle undoes cleanly. */
    private var savedUnshuffledCtx: String? = null
    private var savedUnshuffledNextUp: List<SongPlayer.QueueItem> = emptyList()
    private var savedUnshuffledTracks: List<SongsModel>? = null

    /** The last list played from its page, for shuffle turned on in the player. */
    private class Noted(val uri: String, val tracks: List<SongsModel>, val plain: List<String>?, val complete: Boolean)

    @Volatile private var noted: Noted? = null

    private fun indexMapOf(uris: List<String>): Map<String, Int> {
        val map = HashMap<String, Int>(uris.size * 2 + 1)
        for (i in uris.indices) {
            map.putIfAbsent(uris[i], i)
        }
        return map
    }

    private fun matchesContextLocked(candidate: String?): Boolean {
        val active = list ?: return false
        if (candidate == null) return true
        if (candidate == active || active == SYNTHETIC_CTX) return true
        if (candidate in contextAliases) return true
        val canon = canonicalContextUri(candidate)
        return canon.isNotEmpty() && (canon == canonicalContextUri(active) || canon in contextAliases)
    }

    private fun installAliasesLocked(ctx: String, uris: Iterable<String>) {
        contextAliases.clear()
        contextAliases.add(ctx)
        canonicalContextUri(ctx).takeIf { it.isNotEmpty() }?.let { contextAliases.add(it) }
        trackSetFp = TrackSetFingerprint.of(uris)
    }

    /** True when Revera's persistent shuffle owns [contextUri] (or any active list if null). */
    fun isActiveFor(contextUri: String? = null): Boolean = synchronized(this) {
        if (list == null || order.isEmpty()) return false
        matchesContextLocked(contextUri)
    }

    /** True when shuffle is active and manages playback order for the current session. */
    val isActive: Boolean get() = synchronized(this) { list != null && order.isNotEmpty() }

    /** Compact read-only summary for Soloist queue/shuffle diagnostic export. */
    fun briefDiagnosticSummary(): String = synchronized(this) {
        if (list == null || order.isEmpty()) {
            "active=false pendingUnshuffle=${pendingUnshuffle != null}"
        } else {
            val next3 = order.drop((at + 1).coerceAtLeast(0)).take(3)
            "active=true ctx=$list smart=$smartOwned at=$at/${order.size} cur=${order.getOrNull(at)} tail=$pushedWindowTailUri next3=$next3 pendingOn=$pendingShuffleOn pendingOff=${pendingUnshuffle != null}"
        }
    }

    /** Myspoti's order may play [contextUri] now (works on Spotify Web, NativeAudio, Soloist, and Connect). */
    private fun usable(contextUri: String): Boolean =
        AppShufflePref.on && contextUri.isNotBlank() && contextUri !in imposed && !SmartShuffle.matchesContext(contextUri)

    private fun recentTrackUris(): Set<String> {
        val out = HashSet<String>(history)
        runCatching {
            val recents = com.music.spotui.data.preferences.getRecentItems(Graph.app)
            for (r in recents) {
                if (r.type == "song" && r.key.isNotBlank()) {
                    out += if (r.key.startsWith(TRACK)) r.key else "$TRACK${r.key}"
                }
            }
        }
        return out
    }

    private fun dealBalanced(
        uris: List<String>,
        songs: Map<String, SongsModel>,
        first: String?,
        previous: List<String>?,
    ): List<String> = ShuffleOrder.drawBalanced(
        songs = uris,
        first = first,
        artistOf = { songs[it]?.singer.orEmpty() },
        albumOf = { songs[it]?.album.orEmpty() },
        recentSet = recentTrackUris(),
        previous = previous,
    )

    /** A list Myspoti reads in full: a playlist, an album, Liked Songs. */
    private fun dealable(contextUri: String): Boolean =
        contextUri.startsWith("spotify:playlist:") || contextUri.startsWith("spotify:album:") || contextUri.contains(":collection")

    /** Builds upcoming [SongPlayer.QueueItem] rows from [orderedUris] starting strictly after [index]. */
    private fun upcomingItemsAfterIndex(
        orderedUris: List<String>,
        byUri: Map<String, SongsModel>,
        index: Int,
    ): List<SongPlayer.QueueItem> {
        if (orderedUris.isEmpty()) return emptyList()
        val start = (index + 1).coerceIn(0, orderedUris.size)
        return orderedUris.subList(start, orderedUris.size).take(80).mapNotNull { u ->
            byUri[u]?.let { s -> SongPlayer.QueueItem(s, u, "", "") }
        }
    }

    /** Builds upcoming [SongPlayer.QueueItem] rows from [orderedUris] starting after [currentUri]. */
    private fun upcomingItemsFor(
        orderedUris: List<String>,
        byUri: Map<String, SongsModel>,
        currentUri: String,
        indexMap: Map<String, Int>? = null,
    ): List<SongPlayer.QueueItem> {
        if (orderedUris.isEmpty()) return emptyList()
        val idx = indexMap?.get(currentUri) ?: orderedUris.indexOf(currentUri)
        val after = if (idx >= 0) {
            orderedUris.subList((idx + 1).coerceAtMost(orderedUris.size), orderedUris.size)
        } else {
            orderedUris.filter { it != currentUri }
        }
        return after.take(80).mapNotNull { u ->
            byUri[u]?.let { s -> SongPlayer.QueueItem(s, u, "", "") }
        }
    }

    /**
     * Returns the authoritative upcoming shuffled queue rows for [currentUri] when [AppShuffle]
     * is active, so the Queue UI never reverts to unshuffled server rows.
     */
    fun upcomingForDisplay(currentUri: String): List<SongPlayer.QueueItem>? = synchronized(this) {
        if (list == null || order.isEmpty() || songsByUri.isEmpty()) return null
        val curCtx = SongPlayer.nowPlaying.value.contextUri
        if (curCtx.isNotBlank() && !matchesContextLocked(curCtx)) return null
        val idx = orderIndex[currentUri] ?: at.coerceIn(0, order.lastIndex)
        upcomingItemsAfterIndex(order, songsByUri, idx)
    }

    /**
     * Starts shuffle-playing an entire list ([SongPlayer.shufflePlay]) by generating ONE complete
     * shuffled sequence across all eligible tracks and playing from index 0.
     */
    fun startShuffledList(
        contextUri: String?,
        tracks: List<SongsModel>,
        plainOrder: List<String>? = null,
    ): Boolean {
        if (!AppShufflePref.on) return false
        val effectiveTracks = if (!com.music.spotui.data.offline.OfflineStore.online.value) {
            tracks.filter { com.music.spotui.data.offline.OfflineStore.isPlayableOffline(it) }.ifEmpty { tracks }
        } else tracks
        val songs = LinkedHashMap<String, SongsModel>(effectiveTracks.size * 2 + 1)
        for (t in effectiveTracks) {
            val uri = trackUriOf(t) ?: continue
            songs.putIfAbsent(uri, t)
        }
        val uris = songs.keys.toList()
        if (uris.isEmpty()) return false
        val ctx = contextUri?.takeIf { it.isNotBlank() } ?: SYNTHETIC_CTX
        if (ctx != SYNTHETIC_CTX && (ctx in imposed || SmartShuffle.matchesContext(ctx))) return false

        val dealt = dealBalanced(uris, songs, first = null, previous = lastDealtOrder)
        val idxMap = indexMapOf(dealt)
        val fullSongs = dealt.mapNotNull(songs::get)
        synchronized(this) {
            gen.incrementAndGet()
            list = ctx
            smartOwned = false
            installAliasesLocked(ctx, uris)
            order = dealt
            orderIndex = idxMap
            orderedSongsCache = fullSongs
            at = 0
            songsByUri = songs
            history.clear()
            history.add(dealt.first())
            plain = plainOrder
            plainSet = plainOrder?.toHashSet() ?: emptySet()
            orderLoadedInEngine = true
            pendingShuffleOn = false
            pendingUnshuffle = null
            landed = false
            startedAt = SystemClock.elapsedRealtime()
            retried = false
            lastDealtOrder = dealt
            savedUnshuffledCtx = ctx
            savedUnshuffledTracks = tracks
            dispatchingTargetUri = dealt.first()
            dispatchingUntilMs = SystemClock.elapsedRealtime() + DISPATCH_GUARD_MS
        }
        val firstSong = songs.getValue(dealt.first())
        val window = dealt.take(SoloistQueueController.WINDOW_DEFAULT_SIZE)
        pushedWindowTailUri = window.lastOrNull()
        AppLog.d("[SOLOIST] queue_build startShuffledList ctx=$ctx total=${dealt.size} window=${window.size} first=${firstSong.title}")
        val state = Graph.currentSongState
        SongPlayer.setPageShuffle(false, syncLocalQueue = false)
        state.shuffle.value = true
        state.updateQueue(fullSongs)
        SongPlayer.previewQueueOrder(firstSong, emptyList(), upcomingItemsAfterIndex(dealt, songs, 0))
        SongPlayer.playSong(
            song = firstSong.url,
            contextUri = ctx.takeUnless { it == SYNTHETIC_CTX },
            order = window,
            positionMs = 0L,
            askExtensions = false,
        )
        return true
    }

    /**
     * [song] picked in [p] (ContextViewModel, on Spotify), [plain] the order the list plays in
     * without shuffle. Always keeps the clicked [song] as the opening track (never chooses another
     * random song), shuffles all remaining tracks from that point, and if [song] is already playing
     * right now it adjusts the queue without stopping or restarting the track.
     */
    fun play(p: ContextPageModel, song: SongsModel, plain: List<String>?): Boolean {
        if (!AppShufflePref.on) return false
        noted = Noted(p.uri, p.tracks, plain, p.complete)
        if (!Graph.currentSongState.shuffle.value || !usable(p.uri) || !dealable(p.uri) || song.spotifyTrackId.isBlank()) return false
        val first = TRACK + song.spotifyTrackId
        val started = start(p.uri, p.tracks, first, plain)
        if (!started) return false
        if (!p.complete) {
            val g = gen.get()
            MyspotiRuntime.scope.launch {
                val all = load(p.uri)?.takeIf { l -> l.any { it.spotifyTrackId == song.spotifyTrackId } } ?: return@launch
                main.post {
                    if (g != gen.get()) return@post
                    mergeAdditionalTracks(p.uri, all)
                }
            }
        }
        return true
    }

    /**
     * Arms Revera's persistent shuffle when the user clicks [clickedUri] inside any list ([tracks])
     * while Shuffle is enabled. Never selects a different song; puts [clickedUri] at index 0 and
     * shuffles all remaining tracks after it.
     *
     * Returns `(handledInPlace, shuffledOrder)`:
     * - `handledInPlace = true`: [clickedUri] is already playing right now, so playback is NOT
     *   stopped or restarted — only the upcoming shuffled queue is updated.
     * - `handledInPlace = false`: caller should play [clickedUri] with `order = shuffledOrder`.
     */
    fun armFromClick(
        contextUri: String?,
        clickedUri: String,
        tracks: List<SongsModel>,
        plainOrder: List<String>? = null,
    ): Pair<Boolean, List<String>?> {
        if (!AppShufflePref.on || SongPlayer.activeDevice.value != null || !clickedUri.startsWith(TRACK)) {
            return false to null
        }
        val songs = LinkedHashMap<String, SongsModel>(tracks.size * 2 + 1)
        for (t in tracks) {
            val u = trackUriOf(t) ?: continue
            songs.putIfAbsent(u, t)
        }
        if (clickedUri !in songs || songs.size < 2) return false to null
        val ctx = contextUri?.takeIf { it.isNotBlank() } ?: SYNTHETIC_CTX
        if (ctx != SYNTHETIC_CTX && (ctx in imposed || SmartShuffle.on.value == ctx)) return false to null

        // If Revera's shuffle ALREADY owns this context (or an alias with the exact same track set),
        // do NOT discard and rebuild the entire 4,092-song shuffle sequence when the user taps a track
        // in the same session! Instead keep or rotate cleanly to the tapped track.
        val uris = songs.keys.toList()
        val candidateFp = TrackSetFingerprint.of(uris)
        val alreadyPlayingThis = SongPlayer.nowPlaying.value.uri == clickedUri && SongPlayer.isPlaying()
        val nowMs = SystemClock.elapsedRealtime()
        val preservedDecision: Pair<Boolean, List<String>?>? = synchronized(this) {
            val active = list
            val sameDeck = active != null && order.isNotEmpty() &&
                (matchesContextLocked(ctx) || (trackSetFp.count > 0 && candidateFp == trackSetFp)) &&
                clickedUri in orderIndex
            if (!sameDeck) null
            else {
                if (ctx != SYNTHETIC_CTX) {
                    contextAliases.add(ctx)
                    canonicalContextUri(ctx).takeIf { it.isNotEmpty() }?.let { contextAliases.add(it) }
                }
                val existingIdx = orderIndex.getValue(clickedUri)
                if (alreadyPlayingThis) {
                    at = existingIdx
                    true to null
                } else {
                    val curIdx = at.coerceIn(0, order.lastIndex)
                    val (updated, newAt) = if (existingIdx > curIdx) {
                        order to existingIdx
                    } else {
                        ShuffleOrder.pick(order, curIdx, clickedUri) ?: (order to existingIdx)
                    }
                    order = updated
                    orderIndex = indexMapOf(updated)
                    at = newAt
                    orderedSongsCache = updated.mapNotNull(songs::get)
                    songsByUri = songs
                    if (history.lastOrNull() != clickedUri) history.add(clickedUri)
                    dispatchingTargetUri = clickedUri
                    dispatchingUntilMs = nowMs + DISPATCH_GUARD_MS
                    val tailWindow = updated.subList(newAt, minOf(updated.size, newAt + SoloistQueueController.WINDOW_DEFAULT_SIZE))
                    pushedWindowTailUri = tailWindow.lastOrNull()
                    false to tailWindow
                }
            }
        }
        if (preservedDecision != null) {
            val state = Graph.currentSongState
            SongPlayer.setPageShuffle(false, syncLocalQueue = false)
            state.shuffle.value = true
            val curAt = synchronized(this) { at.coerceIn(0, order.lastIndex) }
            val liveQ = SongPlayer.engineQueue.value
            val seq = synchronized(this) { order }
            SongPlayer.previewQueueOrder(
                songs[clickedUri] ?: liveQ.current,
                if (alreadyPlayingThis) liveQ.queued else emptyList(),
                upcomingItemsAfterIndex(seq, songs, curAt),
            )
            AppLog.d("[SOLOIST] queue_build preserved shuffle sequence across alias/re-tap ctx=$ctx ($clickedUri, inPlace=$alreadyPlayingThis)")
            return preservedDecision
        }

        val dealt = ShuffleOrder.drawFresh(uris, clickedUri, previous = lastDealtOrder)
        val idxMap = indexMapOf(dealt)
        val fullSongs = dealt.mapNotNull(songs::get)
        synchronized(this) {
            gen.incrementAndGet()
            list = ctx
            smartOwned = false
            installAliasesLocked(ctx, uris)
            order = dealt
            orderIndex = idxMap
            orderedSongsCache = fullSongs
            at = 0
            songsByUri = songs
            history.clear()
            history.add(clickedUri)
            plain = plainOrder
            plainSet = plainOrder?.toHashSet() ?: emptySet()
            orderLoadedInEngine = !alreadyPlayingThis
            pendingShuffleOn = alreadyPlayingThis
            pendingUnshuffle = null
            landed = alreadyPlayingThis
            startedAt = nowMs
            retried = false
            lastDealtOrder = dealt
            savedUnshuffledCtx = ctx
            savedUnshuffledTracks = tracks
            dispatchingTargetUri = if (alreadyPlayingThis) null else clickedUri
            dispatchingUntilMs = if (alreadyPlayingThis) 0L else nowMs + DISPATCH_GUARD_MS
        }
        val state = Graph.currentSongState
        SongPlayer.setPageShuffle(false, syncLocalQueue = false)
        state.shuffle.value = true
        state.updateQueue(fullSongs)
        val liveQ = SongPlayer.engineQueue.value
        val window = dealt.take(SoloistQueueController.WINDOW_DEFAULT_SIZE)
        pushedWindowTailUri = if (alreadyPlayingThis) null else window.lastOrNull()
        SongPlayer.previewQueueOrder(
            songs[clickedUri] ?: liveQ.current,
            if (alreadyPlayingThis) liveQ.queued else emptyList(),
            upcomingItemsAfterIndex(dealt, songs, 0),
        )
        AppLog.d("[SOLOIST] queue_build armed fresh shuffle from $clickedUri in $ctx total=${dealt.size} window=${window.size} inPlace=$alreadyPlayingThis")
        return alreadyPlayingThis to (if (alreadyPlayingThis) null else window)
    }

    /**
     * Arms a prepared Smart Shuffle order [mixed] in [AppShuffle] WITHOUT disrupting or restarting
     * the currently playing [anchorUri], so Next/Prev/Auto-end and Shuffle OFF work seamlessly.
     */
    fun armPreparedSmartOrder(
        contextUri: String,
        anchorUri: String,
        mixed: List<SongsModel>,
        plainOrder: List<String>? = null,
    ) {
        val songs = LinkedHashMap<String, SongsModel>(mixed.size * 2 + 1)
        for (t in mixed) {
            val u = trackUriOf(t) ?: continue
            songs.putIfAbsent(u, t)
        }
        val uris = songs.keys.toList()
        if (uris.isEmpty()) return
        val idxMap = indexMapOf(uris)
        val curIdx = (idxMap[anchorUri] ?: 0).coerceAtLeast(0)
        val fullSongs = uris.mapNotNull(songs::get)
        synchronized(this) {
            gen.incrementAndGet()
            list = contextUri
            smartOwned = true
            installAliasesLocked(contextUri, uris)
            order = uris
            orderIndex = idxMap
            orderedSongsCache = fullSongs
            at = curIdx
            songsByUri = songs
            history.clear()
            history.add(uris[curIdx])
            plain = plainOrder
            plainSet = plainOrder?.toHashSet() ?: emptySet()
            orderLoadedInEngine = false
            pendingShuffleOn = false
            pendingUnshuffle = null
            landed = true
            startedAt = SystemClock.elapsedRealtime()
            retried = false
            lastDealtOrder = uris
        }
    }

    /** Clears SmartShuffle ownership while keeping plain restoration metadata intact for callers. */
    fun clearSmartOrder() = synchronized(this) {
        if (smartOwned) {
            clearLocked()
            pendingUnshuffle = null
        }
    }

    /**
     * Jumps directly to [targetUri] inside the active shuffled queue (e.g. tapping a song out of
     * order in the Queue screen), keeping the remaining shuffled queue intact from that point.
     */
    fun skipToUri(targetUri: String): Boolean {
        if (!targetUri.startsWith(TRACK)) return false
        val target = synchronized(this) {
            val activeCtx = list ?: return false
            if (order.isEmpty()) return false
            val existingIdx = orderIndex[targetUri] ?: return false
            // If already playing this exact song, keep it playing without restarting.
            if (SongPlayer.nowPlaying.value.uri == targetUri && SongPlayer.isPlaying()) {
                at = existingIdx
                return true
            }
            val curIdx = at.coerceIn(0, order.lastIndex)
            val (nextOrder, nextIdx) = if (existingIdx > curIdx) {
                // Jump straight to the chosen upcoming song; everything after it stays shuffled.
                order to existingIdx
            } else {
                // Move an earlier track right after current so the remaining unplayed tracks still follow.
                ShuffleOrder.pick(order, curIdx, targetUri) ?: (order to existingIdx)
            }
            if (nextOrder !== order) {
                order = nextOrder
                orderIndex = indexMapOf(nextOrder)
                orderedSongsCache = nextOrder.mapNotNull(songsByUri::get)
            }
            Triple(activeCtx, nextOrder, nextIdx)
        }
        return playAtIndex(
            ctx = target.first,
            seq = target.second,
            targetIdx = target.third,
            positionMs = 0L,
            recordHistory = true,
        )
    }

    /** Merges newly fetched playlist tracks into the tail after the currently playing song without interrupting playback. */
    private fun mergeAdditionalTracks(ctx: String, allTracks: List<SongsModel>) {
        val (upcoming, curSong, fullSongs) = synchronized(this) {
            if (!matchesContextLocked(ctx) || order.isEmpty()) return
            val songs = LinkedHashMap(songsByUri)
            for (t in allTracks) {
                val u = trackUriOf(t) ?: continue
                songs.putIfAbsent(u, t)
            }
            val uris = songs.keys.toList()
            val curIdx = at.coerceIn(0, order.lastIndex)
            val (refreshed, refreshedAt) = ShuffleOrder.refresh(order, curIdx, uris)
            val full = refreshed.mapNotNull(songs::get)
            order = refreshed
            orderIndex = indexMapOf(refreshed)
            orderedSongsCache = full
            trackSetFp = TrackSetFingerprint.of(uris)
            at = refreshedAt.coerceIn(0, (refreshed.size - 1).coerceAtLeast(0))
            songsByUri = songs
            savedUnshuffledCtx = ctx
            savedUnshuffledTracks = allTracks
            lastDealtOrder = refreshed
            Triple(
                upcomingItemsAfterIndex(refreshed, songs, at),
                songs[refreshed.getOrNull(at)],
                full,
            )
        }
        val liveQ = SongPlayer.engineQueue.value
        SongPlayer.previewQueueOrder(curSong ?: liveQ.current, liveQ.queued, upcoming)
        if (fullSongs.isNotEmpty()) Graph.currentSongState.updateQueue(fullSongs)
    }

    /**
     * Shuffle toggled ON or OFF while a list plays on Spotify / NativeAudio / Soloist.
     * - Turning ON generates ONE complete shuffled sequence with the current track at index 0,
     *   keeps the current track playing uninterrupted, and updates the visible queue immediately.
     * - Turning OFF keeps the current track playing uninterrupted, restores the original
     *   unshuffled playlist order in the queue, and resumes normal order on the next track.
     */
    fun toggle(on: Boolean): Boolean {
        if (!AppShufflePref.on) return false
        val np = SongPlayer.nowPlaying.value
        val ctx = np.contextUri
        val curQueue = SongPlayer.engineQueue.value
        if (!on) {
            val was = list ?: return false
            val (matches, wasSmart) = synchronized(this) { (matchesContextLocked(ctx) || ctx.isBlank()) to smartOwned }
            val back = plain
            val prevOrder = order
            val dealt = prevOrder.isNotEmpty()
            val savedTracks = savedUnshuffledTracks
                ?: noted?.takeIf { matchesContextLocked(it.uri) }?.tracks
                ?: SongPlayer.preservedSongsFor(was).takeIf { it.isNotEmpty() }
            val savedNextUp = if (savedUnshuffledCtx == was || matchesContextLocked(savedUnshuffledCtx)) savedUnshuffledNextUp else emptyList()
            val knownSongs = songsByUri
            if (dealt) lastDealtOrder = prevOrder
            clear()
            if (was != SYNTHETIC_CTX && !matches) return false
            if ((!wasSmart && SmartShuffle.matchesContext(was)) || !np.uri.startsWith(TRACK)) return false
            if (wasSmart) {
                SmartShuffle.on.value = null
                SmartShuffle.recommended.value = emptySet()
            }
            Graph.currentSongState.shuffle.value = false

            // Immediately restore the original unshuffled playlist/album order in the visible queue.
            val plainUris = back
                ?: savedTracks?.mapNotNull(::trackUriOf)
                ?: SongPlayer.preservedUrisFor(was).takeIf { it.isNotEmpty() }
                ?: savedNextUp.map { it.uri }.takeIf { it.isNotEmpty() }
            val byUri = buildMap<String, SongsModel> {
                putAll(knownSongs)
                savedTracks?.forEach { t -> trackUriOf(t)?.let { u -> put(u, t) } }
                curQueue.current?.let { put(np.uri, it) }
                savedNextUp.forEach { put(it.uri, it.song) }
            }
            val plainIdxMap = plainUris?.let(::indexMapOf)
            val restoredNextUp = when {
                !plainUris.isNullOrEmpty() && byUri.isNotEmpty() -> upcomingItemsFor(plainUris, byUri, np.uri, plainIdxMap)
                savedNextUp.isNotEmpty() -> savedNextUp.filter { it.uri != np.uri }
                else -> null
            }
            if (restoredNextUp != null) {
                SongPlayer.previewQueueOrder(curQueue.current, curQueue.queued, restoredNextUp)
                if (byUri.isNotEmpty() && !plainUris.isNullOrEmpty()) {
                    Graph.currentSongState.updateQueue(plainUris.mapNotNull(byUri::get))
                }
                if (SongPlayer.activeDevice.value == null && com.music.spotui.soloist.SoloistEngine.isHandlingPlayback) {
                    val uris = restoredNextUp.map { it.uri }
                    if (!plainUris.isNullOrEmpty()) {
                        SongPlayer.syncSoloistPlainOrder(was, np.uri, plainUris, curQueue.queued.map { it.uri })
                    }
                    SongPlayer.pushSoloistUpcomingFromShuffle(uris)
                }
            } else {
                SongPlayer.clearShuffleQueueHold()
                if (SongPlayer.activeDevice.value == null && com.music.spotui.soloist.SoloistEngine.isHandlingPlayback) {
                    com.music.spotui.soloist.SoloistEngine.setShuffle(false)
                }
            }
            if ((back == null && savedTracks == null) && dealable(was)) {
                restoreOriginalOrderAsync(was, np.uri)
            }

            if (!dealt) return true
            // Keep current song playing cleanly; restore normal playlist/album order on the next advance.
            if (!plainUris.isNullOrEmpty() && plainIdxMap != null) {
                pendingUnshuffle = PendingUnshuffle(
                    contextUri = was,
                    fromUri = np.uri,
                    plainUris = plainUris,
                    plainIndex = plainIdxMap,
                    backOrder = back,
                    songsByUri = byUri,
                )
            }
            SongPlayer.setPageShuffle(false, syncLocalQueue = false)
            return true
        }

        val effectiveCtx = ctx.ifBlank { SYNTHETIC_CTX }
        val canDealContext = ctx.isNotBlank() && dealable(ctx)
        val preserved = if (ctx.isNotBlank()) SongPlayer.preservedSongsFor(ctx) else emptyList()
        val hasLiveQueue = curQueue.nextUp.isNotEmpty() || preserved.size >= 2
        val usableNow = if (ctx.isNotBlank()) usable(ctx) else AppShufflePref.on
        if (!usableNow || (!canDealContext && !hasLiveQueue) || !np.uri.startsWith(TRACK)) return false

        val g = gen.incrementAndGet()
        val notedMatch = if (ctx.isNotBlank()) noted?.takeIf { it.uri == ctx || canonicalContextUri(it.uri) == canonicalContextUri(ctx) } else null
        val back = notedMatch?.plain
        val prevShuffle = lastDealtOrder

        // Snapshot original unshuffled queue once per context so disabling Shuffle restores it.
        if (savedUnshuffledCtx != effectiveCtx || savedUnshuffledNextUp.isEmpty()) {
            savedUnshuffledCtx = effectiveCtx
            savedUnshuffledNextUp = curQueue.nextUp
            if (notedMatch != null && notedMatch.tracks.isNotEmpty()) {
                savedUnshuffledTracks = notedMatch.tracks
            } else if (preserved.size >= 2) {
                savedUnshuffledTracks = preserved
            }
        }

        fun installShuffledDeck(tracks: List<SongsModel>, mergeWithExisting: Boolean = false) {
            val effectiveTracks = if (!com.music.spotui.data.offline.OfflineStore.online.value) {
                tracks.filter { com.music.spotui.data.offline.OfflineStore.isPlayableOffline(it) }.ifEmpty { tracks }
            } else tracks
            val songs = LinkedHashMap<String, SongsModel>(effectiveTracks.size * 2 + 1)
            for (t in effectiveTracks) {
                val u = trackUriOf(t) ?: continue
                songs.putIfAbsent(u, t)
            }
            val cur = SongPlayer.nowPlaying.value
            if (cur.uri.startsWith(TRACK) && cur.uri !in songs) {
                curQueue.current?.let { songs[cur.uri] = it }
            }
            val uris = songs.keys.toList()
            if (uris.size < 2) return
            val anchor = if (cur.uri in songs) cur.uri else uris.first()
            val dealt: List<String>
            val nextAt: Int
            synchronized(this) {
                if (g != gen.get()) return
                if (mergeWithExisting && matchesContextLocked(effectiveCtx) && order.isNotEmpty()) {
                    val (refreshed, refreshedAt) = ShuffleOrder.refresh(order, at.coerceAtLeast(0), uris)
                    dealt = refreshed
                    nextAt = refreshedAt.coerceIn(0, (refreshed.size - 1).coerceAtLeast(0))
                } else {
                    dealt = dealBalanced(uris, songs, anchor, previous = prevShuffle)
                    nextAt = 0
                    history.clear()
                    history.add(dealt.first())
                }
                val full = dealt.mapNotNull(songs::get)
                list = effectiveCtx
                smartOwned = false
                installAliasesLocked(effectiveCtx, uris)
                order = dealt
                orderIndex = indexMapOf(dealt)
                orderedSongsCache = full
                at = nextAt
                songsByUri = songs
                plain = back
                plainSet = back?.toHashSet() ?: emptySet()
                orderLoadedInEngine = false
                pendingShuffleOn = true
                pendingUnshuffle = null
                landed = true
                startedAt = SystemClock.elapsedRealtime()
                retried = false
                lastDealtOrder = dealt
                savedUnshuffledCtx = effectiveCtx
                savedUnshuffledTracks = tracks
                persistStateLocked()
            }
            val liveQ = SongPlayer.engineQueue.value
            val upcoming = upcomingItemsAfterIndex(dealt, songs, nextAt)
            val fullList = synchronized(this) { orderedSongsCache }
            SongPlayer.previewQueueOrder(liveQ.current ?: songs[anchor], liveQ.queued, upcoming)
            Graph.currentSongState.updateQueue(fullList)
            if (SongPlayer.activeDevice.value == null && com.music.spotui.soloist.SoloistEngine.isHandlingPlayback) {
                val upcomingUris = upcoming.map { it.uri }
                markWindowPushed(upcomingUris.lastOrNull())
                SongPlayer.pushSoloistUpcomingFromShuffle(upcomingUris) { pushed ->
                    if (pushed) {
                        synchronized(this@AppShuffle) {
                            if (g == gen.get()) {
                                orderLoadedInEngine = true
                                pendingShuffleOn = false
                            }
                        }
                    }
                }
            }
            AppLog.d("[SOLOIST] queue_build shuffle armed ctx=$effectiveCtx total=${dealt.size} next=${dealt.getOrNull(nextAt + 1)}")
        }

        synchronized(this) {
            list = effectiveCtx
            order = emptyList()
            at = -1
            songsByUri = emptyMap()
            history.clear()
            plain = back
            orderLoadedInEngine = false
            pendingShuffleOn = true
            pendingUnshuffle = null
            landed = true
            startedAt = SystemClock.elapsedRealtime()
            retried = false
        }
        // Keep Spotify/Soloist's own shuffle OFF so our persistent sequence owns track advancement
        // while keeping the currently playing song completely uninterrupted.
        SongPlayer.setPageShuffle(false, syncLocalQueue = false)
        Graph.currentSongState.shuffle.value = true

        // Fast path: full tracks already cached -> deal & show immediately with zero wait.
        val cachedTracks = notedMatch?.takeIf { it.complete && it.tracks.isNotEmpty() }?.tracks
            ?: savedUnshuffledTracks?.takeIf { savedUnshuffledCtx == effectiveCtx && it.size >= 2 }
            ?: preserved.takeIf { it.size >= 2 }
        if (cachedTracks != null) {
            installShuffledDeck(cachedTracks, mergeWithExisting = false)
            // If we only had a partial preserved snapshot for a dealable playlist, fetch full tracks in background.
            if (canDealContext && notedMatch?.complete != true && savedUnshuffledTracks == null) {
                fetchFullInBackground(g, effectiveCtx, ::installShuffledDeck)
            }
            return true
        }

        // Instant deck from live engine queue while full playlist loads (or for Artist/Radio/Search).
        if (curQueue.nextUp.isNotEmpty()) {
            val instantTracks = buildList {
                curQueue.current?.let(::add)
                curQueue.nextUp.forEach { add(it.song) }
            }
            if (instantTracks.size >= 2) {
                installShuffledDeck(instantTracks, mergeWithExisting = false)
            }
        }

        if (!canDealContext) return isActive
        fetchFullInBackground(g, effectiveCtx, ::installShuffledDeck)
        return true
    }

    private fun fetchFullInBackground(
        generation: Int,
        ctx: String,
        onLoaded: (List<SongsModel>, Boolean) -> Unit,
    ) {
        MyspotiRuntime.scope.launch {
            val tracks = load(ctx)
            main.post {
                if (generation != gen.get()) return@post
                val now = SongPlayer.nowPlaying.value
                if (tracks == null || now.contextUri != ctx || LocalPlayer.active.value) {
                    if (!isActive) {
                        clear()
                        if (tracks == null && now.contextUri == ctx) SongPlayer.setPageShuffle(true)
                    }
                    return@post
                }
                val alreadyArmed = synchronized(this@AppShuffle) { list == ctx && order.isNotEmpty() }
                onLoaded(tracks, alreadyArmed)
            }
        }
    }

    /**
     * Never stops, reloads, or restarts the paused song when resuming after toggling shuffle;
     * simply lets playback continue smoothly while [pendingShuffleOn] / [pendingUnshuffle]
     * seamlessly govern the next track advance.
     */
    fun resume(): Boolean = false

    /**
     * Shared queue-level advancement function used by:
     * - Manual Next button (`forward = true, naturalEnd = false`)
     * - Manual Previous button (`forward = false, naturalEnd = false`)
     * - Automatic track completion (`forward = true, naturalEnd = true`)
     *
     * Strictly advances along the stored shuffled sequence [order] without ever re-rolling on Next
     * or falling back to the original playlist order.
     */
    fun advance(
        forward: Boolean,
        repeatMode: Int,
        naturalEnd: Boolean,
        userQueued: Boolean,
        fromUriOverride: String? = null,
    ): Boolean {
        // 1. Respect user-queued "Add to Queue" items first when moving forward.
        if (forward && userQueued) return false

        // 2. If user disabled shuffle mid-song, transition cleanly into original playlist order.
        val unshuf = pendingUnshuffle
        if (unshuf != null && forward) {
            pendingUnshuffle = null
            val now = SongPlayer.nowPlaying.value
            val curUri = fromUriOverride?.takeIf { it.startsWith(TRACK) }
                ?: now.uri.takeIf { it.startsWith(TRACK) }
                ?: unshuf.fromUri
            val idx = unshuf.plainIndex[curUri] ?: -1
            val nextIdx = when {
                idx >= 0 && idx + 1 < unshuf.plainUris.size -> idx + 1
                idx >= 0 && repeatMode == LocalRepeat.ALL && unshuf.plainUris.isNotEmpty() -> 0
                else -> -1
            }
            if (nextIdx >= 0) {
                val nextUri = unshuf.plainUris[nextIdx]
                AppLog.d("shuffle: unshuffled advance ${unshuf.contextUri} -> $nextUri (#${nextIdx + 1})")
                SongPlayer.setPageShuffle(false, syncLocalQueue = false)
                val nextSong = unshuf.songsByUri[nextUri]
                val upcoming = upcomingItemsAfterIndex(unshuf.plainUris, unshuf.songsByUri, nextIdx)
                SongPlayer.previewQueueOrder(nextSong, emptyList(), upcoming)
                val window = unshuf.backOrder?.let { b ->
                    val atB = b.indexOf(nextUri).takeIf { it >= 0 } ?: nextIdx
                    b.subList(atB, minOf(b.size, atB + SoloistQueueController.WINDOW_DEFAULT_SIZE))
                }
                SongPlayer.playSong(
                    song = nextSong?.url ?: nextUri,
                    contextUri = unshuf.contextUri.takeUnless { it == SYNTHETIC_CTX },
                    order = window,
                    positionMs = 0L,
                    askExtensions = false,
                )
                return true
            }
            return false
        }

        // 3. Respect Repeat-Track / Repeat-Once on natural completion (never advance index).
        if (naturalEnd && (repeatMode == LocalRepeat.ONE || repeatMode == LocalRepeat.ONCE)) {
            return false
        }

        // 4. Advance strictly along the persistent shuffled sequence [order] using O(1) index map.
        val step = synchronized(this) {
            val activeCtx = list ?: return false
            if (order.isEmpty()) return false
            val curUri = fromUriOverride?.takeIf { it.startsWith(TRACK) } ?: SongPlayer.nowPlaying.value.uri
            val curIdx = if (at in order.indices && order[at] == curUri) at else (orderIndex[curUri] ?: at.coerceIn(0, order.lastIndex))

            if (!forward) {
                val prevIdx = curIdx - 1
                if (prevIdx >= 0) {
                    StepTarget(activeCtx, order, prevIdx, recordHistory = false)
                } else {
                    val histPrev = if (history.size >= 2) history[history.size - 2] else null
                    val hIdx = histPrev?.let { orderIndex[it] }
                    if (hIdx != null) StepTarget(activeCtx, order, hIdx, recordHistory = false)
                    else return false
                }
            } else {
                val nextIdx = curIdx + 1
                if (nextIdx < order.size) {
                    StepTarget(activeCtx, order, nextIdx, recordHistory = true)
                } else if (repeatMode == LocalRepeat.ALL && order.size >= 2) {
                    val finishedUri = order[curIdx]
                    var fresh = ShuffleOrder.drawFresh(order, first = null, previous = order)
                    if (fresh.first() == finishedUri && fresh.size >= 2) {
                        val mutable = fresh.toMutableList()
                        mutable.add(mutable.removeAt(0))
                        fresh = mutable
                    }
                    order = fresh
                    orderIndex = indexMapOf(fresh)
                    orderedSongsCache = fresh.mapNotNull(songsByUri::get)
                    lastDealtOrder = fresh
                    StepTarget(activeCtx, fresh, 0, recordHistory = true)
                } else {
                    AppLog.d("shuffle: completed full shuffled cycle (${order.size} tracks) for $activeCtx")
                    clearLocked()
                    return false
                }
            }
        }

        return playAtIndex(
            ctx = step.ctx,
            seq = step.seq,
            targetIdx = step.targetIdx,
            positionMs = 0L,
            recordHistory = step.recordHistory,
        )
    }

    private data class StepTarget(
        val ctx: String,
        val seq: List<String>,
        val targetIdx: Int,
        val recordHistory: Boolean,
    )

    /**
     * Backward-compatible hook for [SongPlayer.sendNext]: routes manual Next through [advance].
     */
    fun applyPendingOnSkip(repeatMode: Int = SongPlayer.repeatMode.value, userQueued: Boolean = false): Boolean =
        advance(forward = true, repeatMode = repeatMode, naturalEnd = false, userQueued = userQueued)

    /**
     * Called on every track change reported by the playback engine (Spotify Connect / NativeAudio /
     * Soloist / Web Player).
     *
     * Guarantees that automatic natural track completion ALWAYS follows the persistent shuffled
     * sequence [order] (e.g. A -> E -> C -> F -> B -> D) instead of falling back to the original
     * playlist order (A -> B or E -> F) or drifting into Spotify artist/track autoplay.
     */
    fun onAutomaticTransition(
        contextUri: String,
        fromUri: String,
        toUri: String,
        provider: String,
        repeatMode: Int,
    ): Boolean {
        if (!fromUri.startsWith(TRACK) || !toUri.startsWith(TRACK) || fromUri == toUri) return false
        // User-added "Add to Queue" tracks play untouched; we resume the shuffled sequence after.
        if (provider == "queue" || SongPlayer.engineQueue.value.queued.firstOrNull()?.uri == toUri) return false

        val nowMs = SystemClock.elapsedRealtime()

        // If our own advance/playAtIndex command just landed, acknowledge it and keep queue synced.
        val expectedDispatch = dispatchingTargetUri
        if (expectedDispatch != null && nowMs < dispatchingUntilMs) {
            if (toUri == expectedDispatch) {
                dispatchingTargetUri = null
                syncIndexAndQueue(toUri)
                return false
            }
            // Still waiting for our dispatched track to land; don't re-dispatch on stale frames.
            return false
        }

        // Handle pending unshuffle restoration when the song playing during toggle-off ends naturally.
        val unshuf = pendingUnshuffle
        if (unshuf != null && fromUri == unshuf.fromUri) {
            val idx = unshuf.plainIndex[fromUri] ?: -1
            val expectedPlain = if (idx >= 0 && idx + 1 < unshuf.plainUris.size) unshuf.plainUris[idx + 1] else null
            if (expectedPlain != null && toUri == expectedPlain) {
                pendingUnshuffle = null
                return false
            }
            return advance(forward = true, repeatMode = repeatMode, naturalEnd = true, userQueued = false, fromUriOverride = fromUri)
        }

        // Check active shuffled sequence.
        val decision = synchronized(this) {
            val activeCtx = list ?: return false
            if (order.isEmpty()) return false
            val fromInOrder = fromUri in orderIndex
            if (!fromInOrder && contextUri.isNotBlank() && !matchesContextLocked(contextUri) && toUri !in orderIndex && landed) {
                return false
            }
            if (contextUri.isNotBlank() && !matchesContextLocked(contextUri) && toUri in orderIndex) {
                contextAliases.add(contextUri)
                canonicalContextUri(contextUri).takeIf { it.isNotEmpty() }?.let { contextAliases.add(it) }
            }
            if (repeatMode == LocalRepeat.ONE || repeatMode == LocalRepeat.ONCE) return false

            val curIdx = if (at in order.indices && order[at] == fromUri) at
            else (orderIndex[fromUri] ?: at.coerceIn(0, order.lastIndex))
            at = curIdx

            val expectedNextIdx = curIdx + 1
            val expectedNextUri = order.getOrNull(expectedNextIdx)

            when {
                expectedNextUri != null && toUri == expectedNextUri -> {
                    at = expectedNextIdx
                    if (history.lastOrNull() != toUri) history.add(toUri)
                    orderLoadedInEngine = true
                    pendingShuffleOn = false
                    TransitionDecision.ALIGNED
                }
                expectedNextUri != null || repeatMode == LocalRepeat.ALL -> {
                    AppLog.d("[SOLOIST] shuffle auto-end drifted ($fromUri -> $toUri, expected $expectedNextUri); enforcing shuffled sequence")
                    TransitionDecision.ENFORCE_NEXT
                }
                else -> {
                    clearLocked()
                    TransitionDecision.CYCLE_DONE
                }
            }
        }

        return when (decision) {
            TransitionDecision.ALIGNED -> {
                syncIndexAndQueue(toUri)
                false
            }
            TransitionDecision.ENFORCE_NEXT -> {
                advance(forward = true, repeatMode = repeatMode, naturalEnd = true, userQueued = false, fromUriOverride = fromUri)
            }
            TransitionDecision.CYCLE_DONE -> false
        }
    }

    private enum class TransitionDecision { ALIGNED, ENFORCE_NEXT, CYCLE_DONE }

    private fun syncIndexAndQueue(currentUri: String) {
        val (curSong, upcoming, fullList) = synchronized(this) {
            if (list == null || order.isEmpty()) return
            val idx = orderIndex[currentUri] ?: return
            at = idx
            val cur = songsByUri[currentUri]
            val up = upcomingItemsAfterIndex(order, songsByUri, idx)
            Triple(cur, up, orderedSongsCache)
        }
        val liveQ = SongPlayer.engineQueue.value
        SongPlayer.previewQueueOrder(curSong ?: liveQ.current, liveQ.queued, upcoming)
        if (fullList.isNotEmpty() && Graph.currentSongState.queue.value !== fullList) {
            Graph.currentSongState.updateQueue(fullList)
        }
    }

    private fun playAtIndex(
        ctx: String,
        seq: List<String>,
        targetIdx: Int,
        positionMs: Long?,
        recordHistory: Boolean,
    ): Boolean {
        val targetUri = seq.getOrNull(targetIdx) ?: return false
        val songs = synchronized(this) { songsByUri }
        val song = songs[targetUri]
        // Send a bounded 80-track window instead of 4,092 tracks to avoid blocking on large lists.
        val remainingWindow = seq.subList(targetIdx, minOf(seq.size, targetIdx + SoloistQueueController.WINDOW_DEFAULT_SIZE))
        val upcoming = upcomingItemsAfterIndex(seq, songs, targetIdx)
        val nowMs = SystemClock.elapsedRealtime()
        val fullSongs: List<SongsModel>

        synchronized(this) {
            gen.incrementAndGet()
            list = ctx
            if (order !== seq) {
                order = seq
                orderIndex = indexMapOf(seq)
                orderedSongsCache = seq.mapNotNull(songs::get)
            }
            fullSongs = orderedSongsCache
            at = targetIdx
            orderLoadedInEngine = true
            pendingShuffleOn = false
            pendingUnshuffle = null
            landed = false
            startedAt = nowMs
            retried = false
            lastDealtOrder = seq
            dispatchingTargetUri = targetUri
            dispatchingUntilMs = nowMs + DISPATCH_GUARD_MS
            pushedWindowTailUri = remainingWindow.lastOrNull()
            if (recordHistory && history.lastOrNull() != targetUri) {
                history.add(targetUri)
            }
        }

        AppLog.d("[SOLOIST] queue_build shuffle advance $ctx -> #${targetIdx + 1}/${seq.size} ($targetUri) window=${remainingWindow.size}")
        val state = Graph.currentSongState
        SongPlayer.setPageShuffle(false, syncLocalQueue = false)
        state.shuffle.value = true
        if (fullSongs.isNotEmpty() && state.queue.value !== fullSongs) {
            state.updateQueue(fullSongs)
        }
        val liveQ = SongPlayer.engineQueue.value
        SongPlayer.previewQueueOrder(song ?: liveQ.current, liveQ.queued, upcoming)

        SongPlayer.playSong(
            song = song?.url ?: targetUri,
            contextUri = ctx.takeUnless { it == SYNTHETIC_CTX },
            order = remainingWindow,
            positionMs = positionMs,
            askExtensions = false,
        )
        return true
    }

    /**
     * Deals [tracks] starting strictly at [first] (never picks another song) and shuffles all
     * remaining tracks from that point. If [first] is already playing right now, keeps it playing
     * uninterrupted and only adjusts the upcoming shuffled queue.
     */
    private fun start(uri: String, tracks: List<SongsModel>, first: String, back: List<String>?, positionMs: Long? = null): Boolean {
        val songs = LinkedHashMap<String, SongsModel>(tracks.size * 2 + 1)
        for (t in tracks) {
            val u = trackUriOf(t) ?: continue
            songs.putIfAbsent(u, t)
        }
        val uris = songs.keys.toList()
        if (first !in songs) return false
        val alreadyPlayingThis = SongPlayer.nowPlaying.value.uri == first && SongPlayer.isPlaying()
        val nowMs = SystemClock.elapsedRealtime()
        val candidateFp = TrackSetFingerprint.of(uris)
        val preservedWindow: Pair<Boolean, List<String>?>? = synchronized(this) {
            val active = list
            val sameDeck = active != null && order.isNotEmpty() &&
                (matchesContextLocked(uri) || (trackSetFp.count > 0 && candidateFp == trackSetFp)) &&
                first in orderIndex
            if (!sameDeck) null
            else {
                contextAliases.add(uri)
                canonicalContextUri(uri).takeIf { it.isNotEmpty() }?.let { contextAliases.add(it) }
                if (back != null) {
                    plain = back
                    plainSet = back.toHashSet()
                }
                val existingIdx = orderIndex.getValue(first)
                if (alreadyPlayingThis) {
                    at = existingIdx
                    songsByUri = songs
                    true to null
                } else {
                    val curIdx = at.coerceIn(0, order.lastIndex)
                    val (updated, newAt) = if (existingIdx > curIdx) {
                        order to existingIdx
                    } else {
                        ShuffleOrder.pick(order, curIdx, first) ?: (order to existingIdx)
                    }
                    order = updated
                    orderIndex = indexMapOf(updated)
                    at = newAt
                    orderedSongsCache = updated.mapNotNull(songs::get)
                    songsByUri = songs
                    if (history.lastOrNull() != first) history.add(first)
                    dispatchingTargetUri = first
                    dispatchingUntilMs = nowMs + DISPATCH_GUARD_MS
                    val window = updated.subList(newAt, minOf(updated.size, newAt + SoloistQueueController.WINDOW_DEFAULT_SIZE))
                    pushedWindowTailUri = window.lastOrNull()
                    false to window
                }
            }
        }
        if (preservedWindow != null) {
            val (inPlace, window) = preservedWindow
            val curAt = synchronized(this) { at.coerceIn(0, order.lastIndex) }
            val fullSongs = synchronized(this) { orderedSongsCache }
            val seq = synchronized(this) { order }
            val song = songs.getValue(first)
            AppLog.d("[SOLOIST] queue_build preserved shuffle in start() ctx=$uri track=${song.title} total=${seq.size} inPlace=$inPlace")
            val state = Graph.currentSongState
            SongPlayer.setPageShuffle(false, syncLocalQueue = false)
            state.shuffle.value = true
            if (fullSongs.isNotEmpty() && state.queue.value !== fullSongs) state.updateQueue(fullSongs)
            val liveQ = SongPlayer.engineQueue.value
            SongPlayer.previewQueueOrder(
                song,
                if (inPlace) liveQ.queued else emptyList(),
                upcomingItemsAfterIndex(seq, songs, curAt),
            )
            if (inPlace) return true
            SongPlayer.playSong(
                song = song.url,
                contextUri = uri,
                order = window,
                positionMs = positionMs,
                askExtensions = false,
            )
            return true
        }

        val dealt = ShuffleOrder.drawFresh(uris, first, previous = lastDealtOrder)
        val idxMap = indexMapOf(dealt)
        val fullSongs = dealt.mapNotNull(songs::get)
        synchronized(this) {
            gen.incrementAndGet()
            list = uri
            installAliasesLocked(uri, uris)
            order = dealt
            orderIndex = idxMap
            orderedSongsCache = fullSongs
            at = 0
            songsByUri = songs
            plain = back
            plainSet = back?.toHashSet() ?: emptySet()
            orderLoadedInEngine = !alreadyPlayingThis
            pendingShuffleOn = alreadyPlayingThis
            pendingUnshuffle = null
            history.clear()
            history.add(first)
            lastDealtOrder = dealt
            savedUnshuffledCtx = uri
            savedUnshuffledTracks = tracks
            landed = alreadyPlayingThis
            startedAt = nowMs
            retried = false
            dispatchingTargetUri = if (alreadyPlayingThis) null else first
            dispatchingUntilMs = if (alreadyPlayingThis) 0L else nowMs + DISPATCH_GUARD_MS
        }
        val song = songs.getValue(first)
        val window = dealt.take(SoloistQueueController.WINDOW_DEFAULT_SIZE)
        pushedWindowTailUri = if (alreadyPlayingThis) null else window.lastOrNull()
        AppLog.d("[SOLOIST] queue_build persistent order for $uri (${dealt.size} songs, window=${window.size}), starting at ${song.title} (inPlace=$alreadyPlayingThis)")
        val state = Graph.currentSongState
        SongPlayer.setPageShuffle(false, syncLocalQueue = false)
        state.shuffle.value = true
        state.updateQueue(fullSongs)
        val liveQ = SongPlayer.engineQueue.value
        SongPlayer.previewQueueOrder(
            song,
            if (alreadyPlayingThis) liveQ.queued else emptyList(),
            upcomingItemsAfterIndex(dealt, songs, 0),
        )
        if (alreadyPlayingThis) return true
        SongPlayer.playSong(
            song = song.url,
            contextUri = uri,
            order = window,
            positionMs = positionMs,
            askExtensions = false,
        )
        return true
    }

    /**
     * A state of the page (SongPlayer.applyState) on [contextUri] and the song [uri]; [trusted]: its
     * [shuffle] is not an older state than the last shuffle asked for. True: Revera's shuffled
     * order owns the list (the player shows shuffle on).
     */
    fun onPage(contextUri: String, uri: String, shuffle: Boolean, trusted: Boolean): Boolean {
        if (SongPlayer.activeDevice.value != null) {
            // Remote Connect owns playback & shuffle completely: never override a speaker/desktop.
            synchronized(this) { clearLocked() }
            return false
        }
        var told: String? = null
        var restore = false
        val mine = synchronized(this) {
            val l = list ?: return false
            val inOrder = uri in orderIndex
            val sameCtx = matchesContextLocked(contextUri)
            when {
                !AppShufflePref.on || (!smartOwned && SmartShuffle.matchesContext(l)) -> { clearLocked(); false }
                l == SYNTHETIC_CTX || (contextUri.isBlank() && inOrder) -> {
                    if (inOrder) {
                        landed = true
                        if (dispatchingTargetUri == null || dispatchingTargetUri == uri) {
                            orderIndex[uri]?.let { at = it }
                        }
                        true
                    } else if (landed || SystemClock.elapsedRealtime() - startedAt > LAND_MS) {
                        clearLocked(); false
                    } else true
                }
                !sameCtx -> if (inOrder) {
                    // Mirrored context URI (e.g. Liked Songs reported as playlist URI) with active deck track: absorb alias without rebuilding!
                    contextAliases.add(contextUri)
                    canonicalContextUri(contextUri).takeIf { it.isNotEmpty() }?.let { contextAliases.add(it) }
                    landed = true
                    if (dispatchingTargetUri == null || dispatchingTargetUri == uri) {
                        orderIndex[uri]?.let { at = it }
                    }
                    true
                } else if (landed || SystemClock.elapsedRealtime() - startedAt > LAND_MS) {
                    clearLocked(); restore = !shuffle; restore
                } else true
                else -> {
                    landed = true
                    if (dispatchingTargetUri == null || dispatchingTargetUri == uri) {
                        orderIndex[uri]?.let { at = it }
                    }
                    if (!shuffle || !trusted) true
                    else if (SystemClock.elapsedRealtime() - startedAt > IMPOSED_MS) {
                        clearLocked(); false
                    } else if (!retried) {
                        retried = true
                        SongPlayer.setPageShuffle(false, syncLocalQueue = false)
                        true
                    } else {
                        imposed += l; told = l; clearLocked(); false
                    }
                }
            }
        }
        if (restore) SongPlayer.setPageShuffle(true)
        told?.let { l ->
            AppLog.d("shuffle: Spotify keeps its own shuffle on $l, Revera's order left")
            main.post { android.widget.Toast.makeText(Graph.app, Graph.app.getString(R.string.myspoti_shuffle_imposed), android.widget.Toast.LENGTH_LONG).show() }
        }
        return mine
    }

    /** The order a play of [contextUri] in [sent] leaves when shuffle is off (SongPlayer's plain order). */
    fun unshuffled(contextUri: String, sent: List<String>?): List<String>? =
        synchronized(this) {
            if (!matchesContextLocked(contextUri) || sent == null) return@synchronized sent
            if (sent === order || sent === plain) return@synchronized plain
            if (sent.size <= orderIndex.size + plainSet.size && sent.all { it in orderIndex || it in plainSet }) {
                plain
            } else sent
        }

    /** The option turned off: a list playing in Myspoti's order goes on in Spotify's shuffle. */
    fun forget() {
        val was = list
        clear()
        noted = null
        lastDealtOrder = null
        savedUnshuffledCtx = null
        savedUnshuffledNextUp = emptyList()
        savedUnshuffledTracks = null
        pendingUnshuffle = null
        if (was != null && was != SYNTHETIC_CTX && SongPlayer.nowPlaying.value.contextUri == was) {
            SongPlayer.setPageShuffle(true)
        }
    }

    fun activeContextUri(): String? = synchronized(this) { list }

    fun containsUri(uri: String): Boolean = synchronized(this) { list != null && uri in orderIndex }

    fun findSong(uri: String): SongsModel? = synchronized(this) { songsByUri[uri] }

    /** Best-effort lookup of the song immediately preceding [currentUri] for smooth Previous cover caching. */
    fun peekPreviousSong(currentUri: String): SongsModel? = synchronized(this) {
        val prevHistUri = if (history.size >= 2) {
            if (history.last() == currentUri) history[history.size - 2] else history.last()
        } else null
        prevHistUri?.let(songsByUri::get)?.let { return@synchronized it }
        if (list != null && order.isNotEmpty()) {
            val idx = orderIndex[currentUri] ?: at
            if (idx > 0) return@synchronized songsByUri[order[idx - 1]]
        }
        null
    }

    /** Loads the full original list for [contextUri] in background and restores plain upcoming queue around [currentUri]. */
    fun restoreOriginalOrderAsync(contextUri: String, currentUri: String) {
        if (contextUri.isBlank() || !dealable(contextUri)) return
        MyspotiRuntime.scope.launch {
            val tracks = load(contextUri) ?: return@launch
            if (SongPlayer.nowPlaying.value.contextUri != contextUri && canonicalContextUri(SongPlayer.nowPlaying.value.contextUri) != canonicalContextUri(contextUri)) {
                return@launch
            }
            if (SongPlayer.isShuffleOn() || SmartShuffle.matchesContext(contextUri)) return@launch
            SongPlayer.applyRestoredPlainOrder(contextUri, tracks)
        }
    }

    /**
     * Returns up to [maxSize] upcoming URIs strictly after [currentUri] in the active shuffled order,
     * plus total remaining count for sliding-window extension checks. Null when shuffle is inactive.
     */
    fun upcomingWindowFor(
        currentUri: String,
        maxSize: Int = SoloistQueueController.WINDOW_DEFAULT_SIZE,
    ): Pair<List<String>, Int>? = synchronized(this) {
        if (list == null || order.isEmpty()) return null
        val idx = orderIndex[currentUri] ?: at.takeIf { it in order.indices } ?: return null
        val start = (idx + 1).coerceAtMost(order.size)
        val remaining = (order.size - start).coerceAtLeast(0)
        val slice = if (start >= order.size) emptyList() else order.subList(start, minOf(order.size, start + maxSize)).toList()
        slice to remaining
    }

    fun markWindowPushed(tailUri: String?) = synchronized(this) {
        pushedWindowTailUri = tailUri?.let { canonicalTrackUri(it) ?: it }
    }

    /**
     * True when fewer than [threshold] shuffled tracks remain before [pushedWindowTailUri]
     * and additional tracks exist beyond it (or no window tail has been recorded yet).
     */
    fun needsWindowExtension(
        currentUri: String,
        threshold: Int = SoloistQueueController.WINDOW_EXTEND_THRESHOLD,
    ): Boolean = synchronized(this) {
        if (list == null || order.isEmpty()) return@synchronized false
        val idx = orderIndex[currentUri] ?: at.takeIf { it in order.indices } ?: return@synchronized false
        val start = (idx + 1).coerceAtMost(order.size)
        val totalRemaining = (order.size - start).coerceAtLeast(0)
        if (totalRemaining <= 0) return@synchronized false
        val tailUri = pushedWindowTailUri ?: return@synchronized true
        val tailIdx = orderIndex[tailUri] ?: -1
        val remainingInWindow = if (tailIdx >= start) (tailIdx - start + 1) else 0
        remainingInWindow <= threshold && totalRemaining > remainingInWindow
    }

    /** Reorders an upcoming track inside the active shuffled order. Returns updated upcoming window or null. */
    fun reorderUpcoming(movingUri: String, targetUri: String, after: Boolean): List<String>? {
        val result = synchronized(this) {
            if (list == null || order.isEmpty()) return@synchronized null
            val curIdx = at.coerceIn(0, order.lastIndex)
            val fromIdx = orderIndex[movingUri] ?: return@synchronized null
            val tIdx = orderIndex[targetUri] ?: return@synchronized null
            if (fromIdx <= curIdx || tIdx <= curIdx || fromIdx == tIdx) return@synchronized null
            val mutable = order.toMutableList()
            val moved = mutable.removeAt(fromIdx)
            val adjTarget = if (fromIdx < tIdx) tIdx - 1 else tIdx
            val insertAt = (if (after) adjTarget + 1 else adjTarget).coerceIn(curIdx + 1, mutable.size)
            mutable.add(insertAt, moved)
            order = mutable
            orderIndex = indexMapOf(mutable)
            orderedSongsCache = mutable.mapNotNull(songsByUri::get)
            lastDealtOrder = mutable
            val start = (curIdx + 1).coerceAtMost(mutable.size)
            val slice = mutable.subList(start, minOf(mutable.size, start + SoloistQueueController.WINDOW_DEFAULT_SIZE)).toList()
            pushedWindowTailUri = slice.lastOrNull()
            slice
        } ?: return null
        syncIndexAndQueue(SongPlayer.nowPlaying.value.uri)
        return result
    }

    /** Removes [uri] from the active upcoming shuffled order. Returns updated upcoming window or null. */
    fun removeUpcoming(uri: String): List<String>? {
        val result = synchronized(this) {
            if (list == null || order.isEmpty()) return@synchronized null
            val curIdx = at.coerceIn(0, order.lastIndex)
            val idx = orderIndex[uri] ?: return@synchronized null
            if (idx <= curIdx) return@synchronized null
            val mutable = order.toMutableList()
            mutable.removeAt(idx)
            order = mutable
            orderIndex = indexMapOf(mutable)
            orderedSongsCache = mutable.mapNotNull(songsByUri::get)
            lastDealtOrder = mutable
            val start = (curIdx + 1).coerceAtMost(mutable.size)
            val slice = mutable.subList(start, minOf(mutable.size, start + SoloistQueueController.WINDOW_DEFAULT_SIZE)).toList()
            pushedWindowTailUri = slice.lastOrNull()
            slice
        } ?: return null
        syncIndexAndQueue(SongPlayer.nowPlaying.value.uri)
        return result
    }

    fun clearForExternalSelection() = synchronized(this) {
        clearLocked()
        pendingUnshuffle = null
    }

    private fun clear() = synchronized(this) { clearLocked() }

    private fun clearLocked() {
        gen.incrementAndGet()
        list = null
        smartOwned = false
        contextAliases.clear()
        trackSetFp = TrackSetFingerprint(0, 0L, 0L)
        order = emptyList()
        orderIndex = emptyMap()
        orderedSongsCache = emptyList()
        at = -1
        songsByUri = emptyMap()
        history.clear()
        plain = null
        plainSet = emptySet()
        orderLoadedInEngine = false
        pendingShuffleOn = false
        landed = false
        dispatchingTargetUri = null
        dispatchingUntilMs = 0L
        pushedWindowTailUri = null
        clearPersistedPrefsAsync()
    }

    private fun shufflePrefs() =
        Graph.app.getSharedPreferences("myspoti_app_shuffle", android.content.Context.MODE_PRIVATE)

    private fun clearPersistedPrefsAsync() {
        runCatching { shufflePrefs().edit().clear().apply() }
    }

    internal fun persistStateLocked() {
        val ctx = list ?: return
        if (order.isEmpty()) return
        val orderCopy = order.toList()
        val plainCopy = plain?.toList()
        val atCopy = at
        val smartCopy = smartOwned
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                shufflePrefs().edit()
                    .putString("list", ctx)
                    .putInt("at", atCopy)
                    .putBoolean("smart", smartCopy)
                    .putString("order", orderCopy.joinToString("\n"))
                    .putString("plain", plainCopy?.joinToString("\n").orEmpty())
                    .apply()
            }
        }
    }

    internal fun restorePersistedIfNeeded(contextUri: String, currentUri: String, songs: List<SongsModel>): Boolean {
        val p = runCatching { shufflePrefs() }.getOrNull() ?: return false
        val savedCtx = p.getString("list", null)?.takeIf { it.isNotBlank() } ?: return false
        if (contextUri.isNotBlank() && savedCtx != contextUri && canonicalContextUri(savedCtx) != canonicalContextUri(contextUri)) {
            return false
        }
        val savedOrder = p.getString("order", null)?.split('\n')?.filter { it.startsWith(TRACK) }.orEmpty()
        if (savedOrder.size < 2 || currentUri !in savedOrder) return false
        val savedPlain = p.getString("plain", null)?.split('\n')?.filter { it.startsWith(TRACK) }?.takeIf { it.isNotEmpty() }
        val byUri = HashMap<String, SongsModel>(songs.size * 2 + 1)
        for (s in songs) {
            trackUriOf(s)?.let { u -> byUri.putIfAbsent(u, s) }
        }
        synchronized(this) {
            if (list != null && order.isNotEmpty()) return false
            list = savedCtx
            smartOwned = p.getBoolean("smart", false)
            installAliasesLocked(savedCtx, savedOrder)
            order = savedOrder
            orderIndex = indexMapOf(savedOrder)
            orderedSongsCache = savedOrder.mapNotNull(byUri::get)
            at = orderIndex[currentUri] ?: p.getInt("at", 0).coerceIn(0, savedOrder.lastIndex)
            songsByUri = byUri
            history.clear()
            history.add(currentUri)
            plain = savedPlain
            plainSet = savedPlain?.toHashSet() ?: emptySet()
            orderLoadedInEngine = false
            pendingShuffleOn = false
            pendingUnshuffle = null
            landed = true
            lastDealtOrder = savedOrder
        }
        return true
    }

    private fun trackUriOf(song: SongsModel): String? =
        song.spotifyTrackId.takeIf(String::isNotBlank)?.let { TRACK + it }
            ?: song.url.substringBefore('|').trim().takeIf { it.startsWith(TRACK) }

    /** Every song of the list [contextUri] (all its pages), null when it cannot be read in full. */
    private suspend fun load(contextUri: String): List<SongsModel>? {
        noted?.takeIf { it.uri == contextUri && it.complete && it.tracks.isNotEmpty() }?.let { return it.tracks }
        val api = Graph.api
        val id = contextUri.substringAfterLast(':')
        val flow: Flow<Response<ContextPageModel>> = when {
            contextUri.contains(":collection") -> api.getLikedPage()
            contextUri.startsWith("spotify:playlist:") -> api.getPlaylistPage(id)
            contextUri.startsWith("spotify:album:") -> api.getAlbumPage(id)
            else -> return null
        }
        val page = withContext(Dispatchers.IO) { runCatching { flow.filterIsInstance<Response.Success<ContextPageModel>>().lastOrNull()?.data }.getOrNull() }
        return page?.takeIf { it.complete }?.tracks?.takeIf { it.isNotEmpty() }
    }
}
