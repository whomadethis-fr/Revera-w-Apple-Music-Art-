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

    /** Complete shuffled track URI sequence for the active cycle, [at]: index of playing song. */
    private var order: List<String> = emptyList()
    private var at = -1

    /** Track metadata lookup for every URI in [order] so queue UI and skips resolve cleanly. */
    private var songsByUri: Map<String, SongsModel> = emptyMap()

    /** Playback history of URIs played in the active shuffle cycle. */
    private val history = ArrayList<String>()

    /** The order the list plays in without shuffle (a sorted list's; null: the list's own). */
    private var plain: List<String>? = null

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

    /**
     * When shuffle is turned OFF mid-song, keeps the current song playing without interruption
     * and transitions smoothly back into the original unshuffled playlist order on the next
     * manual skip or automatic track completion.
     */
    private data class PendingUnshuffle(
        val contextUri: String,
        val fromUri: String,
        val plainUris: List<String>,
        val backOrder: List<String>?,
        val songsByUri: Map<String, SongsModel>,
    )

    @Volatile private var pendingUnshuffle: PendingUnshuffle? = null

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

    /** True when Revera's persistent shuffle owns [contextUri] (or any active list if null). */
    fun isActiveFor(contextUri: String? = null): Boolean = synchronized(this) {
        val active = list ?: return false
        if (order.isEmpty()) return false
        contextUri == null || contextUri == active || active == SYNTHETIC_CTX
    }

    /** True when shuffle is active and manages playback order for the current session. */
    val isActive: Boolean get() = synchronized(this) { list != null && order.isNotEmpty() }

    /** Myspoti's order may play [contextUri] now (works on Spotify Web, NativeAudio, and Soloist). */
    private fun usable(contextUri: String): Boolean =
        AppShufflePref.on && contextUri.isNotBlank() && contextUri !in imposed && SmartShuffle.on.value != contextUri &&
            SongPlayer.activeDevice.value == null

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
    ): List<SongPlayer.QueueItem> {
        if (orderedUris.isEmpty()) return emptyList()
        val idx = orderedUris.indexOf(currentUri)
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
        val active = list ?: return null
        if (order.isEmpty() || songsByUri.isEmpty()) return null
        val curCtx = SongPlayer.nowPlaying.value.contextUri
        if (active != SYNTHETIC_CTX && curCtx.isNotBlank() && curCtx != active) return null
        val idx = order.indexOf(currentUri).takeIf { it >= 0 } ?: at.coerceIn(0, order.lastIndex)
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
        if (!AppShufflePref.on || SongPlayer.activeDevice.value != null) return false
        val songs = LinkedHashMap<String, SongsModel>()
        for (t in tracks) {
            val uri = trackUriOf(t) ?: continue
            songs.putIfAbsent(uri, t)
        }
        val uris = songs.keys.toList()
        if (uris.isEmpty()) return false
        val ctx = contextUri?.takeIf { it.isNotBlank() } ?: SYNTHETIC_CTX
        if (ctx != SYNTHETIC_CTX && (ctx in imposed || SmartShuffle.on.value == ctx)) return false

        val dealt = ShuffleOrder.drawFresh(uris, first = null, previous = lastDealtOrder)
        synchronized(this) {
            gen.incrementAndGet()
            list = ctx
            order = dealt
            at = 0
            songsByUri = songs
            history.clear()
            history.add(dealt.first())
            plain = plainOrder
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
        AppLog.d("shuffle: startShuffledList $ctx (${dealt.size} tracks), first=${firstSong.title}")
        val state = Graph.currentSongState
        SongPlayer.setPageShuffle(false)
        state.shuffle.value = true
        state.updateQueue(dealt.mapNotNull(songs::get))
        SongPlayer.previewQueueOrder(firstSong, emptyList(), upcomingItemsAfterIndex(dealt, songs, 0))
        SongPlayer.playSong(
            song = firstSong.url,
            contextUri = ctx.takeUnless { it == SYNTHETIC_CTX },
            order = dealt,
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
        val songs = LinkedHashMap<String, SongsModel>()
        for (t in tracks) {
            val u = trackUriOf(t) ?: continue
            songs.putIfAbsent(u, t)
        }
        if (clickedUri !in songs || songs.size < 2) return false to null
        val ctx = contextUri?.takeIf { it.isNotBlank() } ?: SYNTHETIC_CTX
        if (ctx != SYNTHETIC_CTX && (ctx in imposed || SmartShuffle.on.value == ctx)) return false to null

        val uris = songs.keys.toList()
        val dealt = ShuffleOrder.drawFresh(uris, clickedUri, previous = lastDealtOrder)
        val alreadyPlayingThis = SongPlayer.nowPlaying.value.uri == clickedUri && SongPlayer.isPlaying()
        val nowMs = SystemClock.elapsedRealtime()
        synchronized(this) {
            gen.incrementAndGet()
            list = ctx
            order = dealt
            at = 0
            songsByUri = songs
            history.clear()
            history.add(clickedUri)
            plain = plainOrder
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
        SongPlayer.setPageShuffle(false)
        state.shuffle.value = true
        state.updateQueue(dealt.mapNotNull(songs::get))
        val liveQ = SongPlayer.engineQueue.value
        SongPlayer.previewQueueOrder(
            songs[clickedUri] ?: liveQ.current,
            if (alreadyPlayingThis) liveQ.queued else emptyList(),
            upcomingItemsAfterIndex(dealt, songs, 0),
        )
        AppLog.d("shuffle: armed from clicked track $clickedUri in $ctx (${dealt.size} tracks, inPlace=$alreadyPlayingThis)")
        return alreadyPlayingThis to (if (alreadyPlayingThis) null else dealt)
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
        val songs = LinkedHashMap<String, SongsModel>()
        for (t in mixed) {
            val u = trackUriOf(t) ?: continue
            songs.putIfAbsent(u, t)
        }
        val uris = songs.keys.toList()
        if (uris.isEmpty()) return
        val curIdx = uris.indexOf(anchorUri).coerceAtLeast(0)
        synchronized(this) {
            gen.incrementAndGet()
            list = contextUri
            order = uris
            at = curIdx
            songsByUri = songs
            history.clear()
            history.add(uris[curIdx])
            plain = plainOrder
            orderLoadedInEngine = false
            pendingShuffleOn = false
            pendingUnshuffle = null
            landed = true
            startedAt = SystemClock.elapsedRealtime()
            retried = false
            lastDealtOrder = uris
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
            val existingIdx = order.indexOf(targetUri)
            if (existingIdx < 0) return false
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
            order = nextOrder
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
            if (list != ctx || order.isEmpty()) return
            val songs = LinkedHashMap(songsByUri)
            for (t in allTracks) {
                val u = trackUriOf(t) ?: continue
                songs.putIfAbsent(u, t)
            }
            val uris = songs.keys.toList()
            val curIdx = at.coerceIn(0, order.lastIndex)
            val (refreshed, refreshedAt) = ShuffleOrder.refresh(order, curIdx, uris)
            order = refreshed
            at = refreshedAt.coerceIn(0, (refreshed.size - 1).coerceAtLeast(0))
            songsByUri = songs
            savedUnshuffledCtx = ctx
            savedUnshuffledTracks = allTracks
            lastDealtOrder = refreshed
            Triple(
                upcomingItemsAfterIndex(refreshed, songs, at),
                songs[refreshed.getOrNull(at)],
                refreshed.mapNotNull(songs::get),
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
            val back = plain
            val prevOrder = order
            val dealt = prevOrder.isNotEmpty()
            val savedTracks = savedUnshuffledTracks ?: noted?.takeIf { it.uri == was }?.tracks
            val savedNextUp = if (savedUnshuffledCtx == was) savedUnshuffledNextUp else emptyList()
            val knownSongs = songsByUri
            if (dealt) lastDealtOrder = prevOrder
            clear()
            if (was != SYNTHETIC_CTX && ctx != was) return false
            if (SmartShuffle.on.value == was || !np.uri.startsWith(TRACK)) return false
            Graph.currentSongState.shuffle.value = false

            // Immediately restore the original unshuffled playlist order in the visible queue.
            val plainUris = back
                ?: savedTracks?.mapNotNull(::trackUriOf)
                ?: savedNextUp.map { it.uri }.takeIf { it.isNotEmpty() }
            val byUri = buildMap<String, SongsModel> {
                putAll(knownSongs)
                savedTracks?.forEach { t -> trackUriOf(t)?.let { u -> put(u, t) } }
                curQueue.current?.let { put(np.uri, it) }
                savedNextUp.forEach { put(it.uri, it.song) }
            }
            val restoredNextUp = when {
                !plainUris.isNullOrEmpty() && byUri.isNotEmpty() -> upcomingItemsFor(plainUris, byUri, np.uri)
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
                    MyspotiRuntime.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        com.music.spotui.soloist.SoloistEngine.setUpcomingQueue(uris)
                    }
                }
            } else {
                SongPlayer.clearShuffleQueueHold()
            }

            if (!dealt) return true
            // Keep current song playing cleanly; restore normal playlist order on the next advance.
            if (!plainUris.isNullOrEmpty()) {
                pendingUnshuffle = PendingUnshuffle(
                    contextUri = was,
                    fromUri = np.uri,
                    plainUris = plainUris,
                    backOrder = back,
                    songsByUri = byUri,
                )
            }
            SongPlayer.setPageShuffle(false)
            return true
        }

        val effectiveCtx = ctx.ifBlank { SYNTHETIC_CTX }
        val canDealContext = ctx.isNotBlank() && dealable(ctx)
        val preserved = if (ctx.isNotBlank()) SongPlayer.preservedSongsFor(ctx) else emptyList()
        val hasLiveQueue = curQueue.nextUp.isNotEmpty() || preserved.size >= 2
        val usableNow = if (ctx.isNotBlank()) usable(ctx) else (AppShufflePref.on && SongPlayer.activeDevice.value == null)
        if (!usableNow || (!canDealContext && !hasLiveQueue) || !np.uri.startsWith(TRACK)) return false

        val g = gen.incrementAndGet()
        val notedMatch = if (ctx.isNotBlank()) noted?.takeIf { it.uri == ctx } else null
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
            val songs = LinkedHashMap<String, SongsModel>()
            for (t in tracks) {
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
                if (mergeWithExisting && list == effectiveCtx && order.isNotEmpty()) {
                    val (refreshed, refreshedAt) = ShuffleOrder.refresh(order, at.coerceAtLeast(0), uris)
                    dealt = refreshed
                    nextAt = refreshedAt.coerceIn(0, (refreshed.size - 1).coerceAtLeast(0))
                } else {
                    dealt = ShuffleOrder.drawFresh(uris, anchor, previous = prevShuffle)
                    nextAt = 0
                    history.clear()
                    history.add(dealt.first())
                }
                list = effectiveCtx
                order = dealt
                at = nextAt
                songsByUri = songs
                plain = back
                orderLoadedInEngine = false
                pendingShuffleOn = true
                pendingUnshuffle = null
                landed = true
                startedAt = SystemClock.elapsedRealtime()
                retried = false
                lastDealtOrder = dealt
                savedUnshuffledCtx = effectiveCtx
                savedUnshuffledTracks = tracks
            }
            val liveQ = SongPlayer.engineQueue.value
            val upcoming = upcomingItemsAfterIndex(dealt, songs, nextAt)
            SongPlayer.previewQueueOrder(liveQ.current ?: songs[anchor], liveQ.queued, upcoming)
            Graph.currentSongState.updateQueue(dealt.mapNotNull(songs::get))
            if (SongPlayer.activeDevice.value == null && com.music.spotui.soloist.SoloistEngine.isHandlingPlayback) {
                val upcomingUris = upcoming.map { it.uri }
                MyspotiRuntime.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    com.music.spotui.soloist.SoloistEngine.setUpcomingQueue(upcomingUris)
                }
            }
            AppLog.d("shuffle: armed persistent sequence for $effectiveCtx (${dealt.size} tracks, next=${dealt.getOrNull(nextAt + 1)})")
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
        SongPlayer.setPageShuffle(false)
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
    ): Boolean {
        // 1. Respect user-queued "Add to Queue" items first when moving forward.
        if (forward && userQueued) return false

        // 2. If user disabled shuffle mid-song, transition cleanly into original playlist order.
        val unshuf = pendingUnshuffle
        if (unshuf != null && forward) {
            pendingUnshuffle = null
            val now = SongPlayer.nowPlaying.value
            val curUri = now.uri.takeIf { it.startsWith(TRACK) } ?: unshuf.fromUri
            val idx = unshuf.plainUris.indexOf(curUri)
            val nextIdx = when {
                idx >= 0 && idx + 1 < unshuf.plainUris.size -> idx + 1
                idx >= 0 && repeatMode == LocalRepeat.ALL && unshuf.plainUris.isNotEmpty() -> 0
                else -> -1
            }
            if (nextIdx >= 0) {
                val nextUri = unshuf.plainUris[nextIdx]
                AppLog.d("shuffle: unshuffled advance ${unshuf.contextUri} -> $nextUri (#${nextIdx + 1})")
                SongPlayer.setPageShuffle(false)
                val nextSong = unshuf.songsByUri[nextUri]
                val upcoming = upcomingItemsAfterIndex(unshuf.plainUris, unshuf.songsByUri, nextIdx)
                SongPlayer.previewQueueOrder(nextSong, emptyList(), upcoming)
                SongPlayer.playSong(
                    song = nextSong?.url ?: nextUri,
                    contextUri = unshuf.contextUri.takeUnless { it == SYNTHETIC_CTX },
                    order = unshuf.backOrder,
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

        // 4. Advance strictly along the persistent shuffled sequence [order].
        val step = synchronized(this) {
            val activeCtx = list ?: return false
            if (order.isEmpty()) return false
            val curUri = SongPlayer.nowPlaying.value.uri
            val curIdx = if (at in order.indices) at else order.indexOf(curUri).coerceAtLeast(0)

            if (!forward) {
                val prevIdx = curIdx - 1
                if (prevIdx >= 0) {
                    StepTarget(activeCtx, order, prevIdx, recordHistory = false)
                } else {
                    // Look back in history if available
                    val histPrev = if (history.size >= 2) history[history.size - 2] else null
                    val hIdx = histPrev?.let { order.indexOf(it) }?.takeIf { it >= 0 }
                    if (hIdx != null) StepTarget(activeCtx, order, hIdx, recordHistory = false)
                    else return false
                }
            } else {
                val nextIdx = curIdx + 1
                if (nextIdx < order.size) {
                    StepTarget(activeCtx, order, nextIdx, recordHistory = true)
                } else if (repeatMode == LocalRepeat.ALL && order.size >= 2) {
                    // End of full shuffle cycle with Repeat Context ON -> deal one fresh cycle,
                    // ensuring we never immediately repeat the just-finished track.
                    val finishedUri = order[curIdx]
                    var fresh = ShuffleOrder.drawFresh(order, first = null, previous = order)
                    if (fresh.first() == finishedUri && fresh.size >= 2) {
                        val mutable = fresh.toMutableList()
                        mutable.add(mutable.removeAt(0))
                        fresh = mutable
                    }
                    order = fresh
                    lastDealtOrder = fresh
                    StepTarget(activeCtx, fresh, 0, recordHistory = true)
                } else {
                    // End of complete shuffle cycle with Repeat OFF: cycle finished cleanly.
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
     * playlist order (A -> B or E -> F).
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
        if (provider == "queue") return false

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
            val idx = unshuf.plainUris.indexOf(fromUri)
            val expectedPlain = if (idx >= 0 && idx + 1 < unshuf.plainUris.size) unshuf.plainUris[idx + 1] else null
            if (expectedPlain != null && toUri == expectedPlain) {
                // Engine already moved to the exact original next track cleanly.
                pendingUnshuffle = null
                return false
            }
            return advance(forward = true, repeatMode = repeatMode, naturalEnd = true, userQueued = false)
        }

        // Check active shuffled sequence.
        val decision = synchronized(this) {
            val activeCtx = list ?: return false
            if (order.isEmpty()) return false
            if (activeCtx != SYNTHETIC_CTX && contextUri.isNotBlank() && contextUri != activeCtx && landed) {
                // User started a completely different playlist/context.
                return false
            }
            if (repeatMode == LocalRepeat.ONE || repeatMode == LocalRepeat.ONCE) return false

            val curIdx = if (at in order.indices && order[at] == fromUri) at
            else order.indexOf(fromUri).takeIf { it >= 0 } ?: at.coerceIn(0, order.lastIndex)
            at = curIdx

            val expectedNextIdx = curIdx + 1
            val expectedNextUri = order.getOrNull(expectedNextIdx)

            when {
                // Happy path: engine already gaplessly moved to the exact next shuffled track!
                !pendingShuffleOn && expectedNextUri != null && toUri == expectedNextUri -> {
                    at = expectedNextIdx
                    if (history.lastOrNull() != toUri) history.add(toUri)
                    orderLoadedInEngine = true
                    TransitionDecision.ALIGNED
                }
                // Engine landed on a DIFFERENT track (e.g. A -> B after mid-song shuffle enable,
                // or E -> F because Spotify/Soloist fell back to original playlist order) -> enforce!
                expectedNextUri != null || repeatMode == LocalRepeat.ALL -> {
                    AppLog.d("shuffle: auto-end drifted ($fromUri -> $toUri, expected $expectedNextUri); enforcing shuffled sequence")
                    TransitionDecision.ENFORCE_NEXT
                }
                else -> {
                    // End of complete shuffle cycle (Repeat OFF).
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
                advance(forward = true, repeatMode = repeatMode, naturalEnd = true, userQueued = false)
            }
            TransitionDecision.CYCLE_DONE -> false
        }
    }

    private enum class TransitionDecision { ALIGNED, ENFORCE_NEXT, CYCLE_DONE }

    private fun syncIndexAndQueue(currentUri: String) {
        val (curSong, upcoming, fullList) = synchronized(this) {
            if (list == null || order.isEmpty()) return
            val idx = order.indexOf(currentUri).takeIf { it >= 0 } ?: return
            at = idx
            val cur = songsByUri[currentUri]
            val up = upcomingItemsAfterIndex(order, songsByUri, idx)
            val full = order.mapNotNull(songsByUri::get)
            Triple(cur, up, full)
        }
        val liveQ = SongPlayer.engineQueue.value
        SongPlayer.previewQueueOrder(curSong ?: liveQ.current, liveQ.queued, upcoming)
        if (fullList.isNotEmpty()) Graph.currentSongState.updateQueue(fullList)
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
        val remainingOrder = seq.subList(targetIdx, seq.size)
        val upcoming = upcomingItemsAfterIndex(seq, songs, targetIdx)
        val nowMs = SystemClock.elapsedRealtime()

        synchronized(this) {
            gen.incrementAndGet()
            list = ctx
            order = seq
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
            if (recordHistory && history.lastOrNull() != targetUri) {
                history.add(targetUri)
            }
        }

        AppLog.d("shuffle: advancing $ctx -> #${targetIdx + 1}/${seq.size} ($targetUri)")
        val state = Graph.currentSongState
        SongPlayer.setPageShuffle(false)
        state.shuffle.value = true
        val fullSongs = seq.mapNotNull(songs::get)
        if (fullSongs.isNotEmpty()) state.updateQueue(fullSongs)
        val liveQ = SongPlayer.engineQueue.value
        SongPlayer.previewQueueOrder(song ?: liveQ.current, liveQ.queued, upcoming)

        SongPlayer.playSong(
            song = song?.url ?: targetUri,
            contextUri = ctx.takeUnless { it == SYNTHETIC_CTX },
            order = remainingOrder,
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
        val songs = LinkedHashMap<String, SongsModel>()
        for (t in tracks) {
            val u = trackUriOf(t) ?: continue
            songs.putIfAbsent(u, t)
        }
        val uris = songs.keys.toList()
        if (first !in songs) return false
        val alreadyPlayingThis = SongPlayer.nowPlaying.value.uri == first && SongPlayer.isPlaying()
        val nowMs = SystemClock.elapsedRealtime()
        val dealt = ShuffleOrder.drawFresh(uris, first, previous = lastDealtOrder)
        synchronized(this) {
            gen.incrementAndGet()
            list = uri
            order = dealt
            at = 0
            songsByUri = songs
            plain = back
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
        AppLog.d("shuffle: persistent order for $uri (${dealt.size} songs), starting at ${song.title} (inPlace=$alreadyPlayingThis)")
        val state = Graph.currentSongState
        SongPlayer.setPageShuffle(false)
        state.shuffle.value = true
        state.updateQueue(dealt.mapNotNull(songs::get))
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
            order = dealt,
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
        var told: String? = null
        var restore = false
        val mine = synchronized(this) {
            val l = list ?: return false
            when {
                !AppShufflePref.on || SmartShuffle.on.value == l -> { clearLocked(); false }
                l == SYNTHETIC_CTX || (contextUri.isBlank() && uri in order) -> {
                    if (uri in order) {
                        landed = true
                        if (dispatchingTargetUri == null || dispatchingTargetUri == uri) {
                            order.indexOf(uri).takeIf { it >= 0 }?.let { at = it }
                        }
                        true
                    } else if (landed || SystemClock.elapsedRealtime() - startedAt > LAND_MS) {
                        clearLocked(); false
                    } else true
                }
                contextUri != l -> if (uri in order && contextUri.isBlank()) {
                    landed = true
                    if (dispatchingTargetUri == null || dispatchingTargetUri == uri) {
                        order.indexOf(uri).takeIf { it >= 0 }?.let { at = it }
                    }
                    true
                } else if (landed || SystemClock.elapsedRealtime() - startedAt > LAND_MS) {
                    clearLocked(); restore = !shuffle; restore
                } else true
                else -> {
                    landed = true
                    if (dispatchingTargetUri == null || dispatchingTargetUri == uri) {
                        order.indexOf(uri).takeIf { it >= 0 }?.let { at = it }
                    }
                    if (!shuffle || !trusted) true
                    else if (SystemClock.elapsedRealtime() - startedAt > IMPOSED_MS) {
                        clearLocked(); false
                    } else if (!retried) {
                        retried = true
                        SongPlayer.setPageShuffle(false)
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
            if (list == contextUri && sent != null && (sent == order || order.containsAll(sent))) plain else sent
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

    fun containsUri(uri: String): Boolean = synchronized(this) { list != null && uri in order }

    fun clearForExternalSelection() = synchronized(this) {
        clearLocked()
        pendingUnshuffle = null
    }

    private fun clear() = synchronized(this) { clearLocked() }

    private fun clearLocked() {
        gen.incrementAndGet()
        list = null
        order = emptyList()
        at = -1
        songsByUri = emptyMap()
        history.clear()
        plain = null
        orderLoadedInEngine = false
        pendingShuffleOn = false
        landed = false
        dispatchingTargetUri = null
        dispatchingUntilMs = 0L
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
