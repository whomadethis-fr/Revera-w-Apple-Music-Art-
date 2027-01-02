// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Pure-Kotlin ledger & priority cache index for songs played via Soloist.
 *
 * Keeps a durable note of played songs, play frequency, cumulative listening time, and metadata
 * (duration, artwork URL, album, context such as Liked Songs / On Repeat) so Soloist and the
 * playback UI can immediately hydrate metadata/durations, warm artwork, and track which songs
 * are already cached on disk.
 */
class SoloistSongCacheCore(
    private val backingFile: File? = null,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    data class Entry(
        val trackUri: String,
        val trackId: String,
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val albumId: String = "",
        val coverUrl: String = "",
        val durationMs: Long = 0L,
        val contextUri: String = "",
        val contextName: String = "",
        val playCount: Int = 1,
        val totalPlayedMs: Long = 0L,
        val firstPlayedAtMs: Long = 0L,
        val lastPlayedAtMs: Long = 0L,
        val inSoloistCache: Boolean = true,
        val favoriteContext: Boolean = false,
    )

    data class CacheStats(
        val trackedSongs: Int,
        val frequentSongs: Int,
        val totalPlays: Int,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()

    fun loadFromFile(): Boolean = synchronized(lock) {
        val f = backingFile ?: return false
        if (!f.isFile) return false
        val raw = runCatching { f.readText(Charsets.UTF_8) }.getOrNull() ?: return false
        return loadFromJson(raw)
    }

    fun loadFromJson(raw: String): Boolean = synchronized(lock) {
        if (raw.isBlank()) return false
        return runCatching {
            val arr = JSONObject(raw).optJSONArray("entries") ?: return false
            entries.clear()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val (normUri, normId) = normalizeTrackUriAndId(o.optString("uri").ifBlank { o.optString("id") })
                if (normId.isBlank()) continue
                val ctxUri = o.optString("ctxUri")
                val ctxName = o.optString("ctxName")
                entries[normId] = Entry(
                    trackUri = normUri,
                    trackId = normId,
                    title = o.optString("title"),
                    artist = o.optString("artist"),
                    album = o.optString("album"),
                    albumId = o.optString("albumId"),
                    coverUrl = o.optString("coverUrl"),
                    durationMs = o.optLong("durationMs", 0L).coerceAtLeast(0L),
                    contextUri = ctxUri,
                    contextName = ctxName,
                    playCount = o.optInt("plays", 1).coerceAtLeast(1),
                    totalPlayedMs = o.optLong("playedMs", 0L).coerceAtLeast(0L),
                    firstPlayedAtMs = o.optLong("firstAt", 0L).coerceAtLeast(0L),
                    lastPlayedAtMs = o.optLong("lastAt", 0L).coerceAtLeast(0L),
                    inSoloistCache = o.optBoolean("cached", true),
                    favoriteContext = o.optBoolean("favCtx", false) || isFavoriteOrRepeatContext(ctxUri, ctxName),
                )
            }
            trimLocked()
            true
        }.getOrDefault(false)
    }

    fun toJsonString(): String = synchronized(lock) {
        val root = JSONObject().put("version", 1)
        val arr = JSONArray()
        for (e in entries.values) {
            arr.put(
                JSONObject()
                    .put("uri", e.trackUri)
                    .put("id", e.trackId)
                    .put("title", e.title)
                    .put("artist", e.artist)
                    .put("album", e.album)
                    .put("albumId", e.albumId)
                    .put("coverUrl", e.coverUrl)
                    .put("durationMs", e.durationMs)
                    .put("ctxUri", e.contextUri)
                    .put("ctxName", e.contextName)
                    .put("plays", e.playCount)
                    .put("playedMs", e.totalPlayedMs)
                    .put("firstAt", e.firstPlayedAtMs)
                    .put("lastAt", e.lastPlayedAtMs)
                    .put("cached", e.inSoloistCache)
                    .put("favCtx", e.favoriteContext),
            )
        }
        root.put("entries", arr).toString()
    }

    fun saveToFile(): Boolean {
        val f = backingFile ?: return false
        val payload = toJsonString()
        return runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                f.writeText(payload, Charsets.UTF_8)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Notes a track play start or loop-replay on Soloist, keeping its metadata and incrementing
     * [Entry.playCount] when [incrementPlayCount] is true.
     */
    fun recordPlayStart(
        trackUriOrId: String,
        title: String = "",
        artist: String = "",
        album: String = "",
        albumId: String = "",
        coverUrl: String = "",
        durationMs: Long = 0L,
        contextUri: String = "",
        contextName: String = "",
        markAudioCached: Boolean = true,
        incrementPlayCount: Boolean = true,
        nowMs: Long = System.currentTimeMillis(),
    ): Entry? = synchronized(lock) {
        val (normUri, normId) = normalizeTrackUriAndId(trackUriOrId)
        if (normId.isBlank()) return@synchronized null
        val prev = entries[normId]
        val favCtx = isFavoriteOrRepeatContext(contextUri, contextName) || (prev?.favoriteContext == true)
        val merged = if (prev == null) {
            Entry(
                trackUri = normUri,
                trackId = normId,
                title = title.trim(),
                artist = artist.trim(),
                album = album.trim(),
                albumId = albumId.trim(),
                coverUrl = coverUrl.trim(),
                durationMs = durationMs.coerceAtLeast(0L),
                contextUri = contextUri.trim(),
                contextName = contextName.trim(),
                playCount = 1,
                totalPlayedMs = 0L,
                firstPlayedAtMs = nowMs,
                lastPlayedAtMs = nowMs,
                inSoloistCache = markAudioCached,
                favoriteContext = favCtx,
            )
        } else {
            val nextPlays = if (incrementPlayCount) prev.playCount + 1 else prev.playCount
            prev.copy(
                trackUri = normUri,
                title = title.trim().ifBlank { prev.title },
                artist = artist.trim().ifBlank { prev.artist },
                album = album.trim().ifBlank { prev.album },
                albumId = albumId.trim().ifBlank { prev.albumId },
                coverUrl = coverUrl.trim().ifBlank { prev.coverUrl },
                durationMs = durationMs.takeIf { it > 0L } ?: prev.durationMs,
                contextUri = contextUri.trim().ifBlank { prev.contextUri },
                contextName = contextName.trim().ifBlank { prev.contextName },
                playCount = nextPlays,
                firstPlayedAtMs = prev.firstPlayedAtMs.takeIf { it > 0L } ?: nowMs,
                lastPlayedAtMs = maxOf(prev.lastPlayedAtMs, nowMs),
                inSoloistCache = prev.inSoloistCache || markAudioCached,
                favoriteContext = favCtx,
            )
        }
        entries[normId] = merged
        trimLocked()
        merged
    }

    /** Adds active Soloist playback milliseconds for [trackUriOrId] without bumping play count. */
    fun recordListenProgress(
        trackUriOrId: String,
        deltaPlayedMs: Long,
        markAudioCached: Boolean = true,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = synchronized(lock) {
        if (deltaPlayedMs <= 0L) return@synchronized false
        val (_, normId) = normalizeTrackUriAndId(trackUriOrId)
        val prev = entries[normId] ?: return@synchronized false
        entries[normId] = prev.copy(
            totalPlayedMs = prev.totalPlayedMs + deltaPlayedMs.coerceAtMost(60_000L),
            lastPlayedAtMs = maxOf(prev.lastPlayedAtMs, nowMs),
            inSoloistCache = prev.inSoloistCache || markAudioCached,
        )
        true
    }

    /** Enriches a tracked song with catalog metadata (e.g. album art, albumId, duration). */
    fun updateMetadata(
        trackUriOrId: String,
        title: String = "",
        artist: String = "",
        album: String = "",
        albumId: String = "",
        coverUrl: String = "",
        durationMs: Long = 0L,
    ): Boolean = synchronized(lock) {
        val (_, normId) = normalizeTrackUriAndId(trackUriOrId)
        val prev = entries[normId] ?: return@synchronized false
        val updated = prev.copy(
            title = title.trim().ifBlank { prev.title },
            artist = artist.trim().ifBlank { prev.artist },
            album = album.trim().ifBlank { prev.album },
            albumId = albumId.trim().ifBlank { prev.albumId },
            coverUrl = coverUrl.trim().ifBlank { prev.coverUrl },
            durationMs = durationMs.takeIf { it > 0L } ?: prev.durationMs,
        )
        if (updated == prev) return@synchronized false
        entries[normId] = updated
        true
    }

    fun get(trackUriOrId: String): Entry? = synchronized(lock) {
        val (_, normId) = normalizeTrackUriAndId(trackUriOrId)
        if (normId.isBlank()) null else entries[normId]
    }

    fun isTrackedCached(trackUriOrId: String): Boolean = synchronized(lock) {
        val (_, normId) = normalizeTrackUriAndId(trackUriOrId)
        if (normId.isBlank()) false else entries[normId]?.inSoloistCache == true
    }

    /**
     * Most frequently replayed Soloist tracks (and Liked Songs / On Repeat staples), ordered so
     * repeat favorites come first.
     */
    fun frequentTracks(limit: Int = 32): List<Entry> = synchronized(lock) {
        if (limit <= 0) return@synchronized emptyList()
        entries.values
            .sortedWith(
                compareByDescending<Entry> { it.playCount }
                    .thenByDescending { if (it.favoriteContext) 1 else 0 }
                    .thenByDescending { it.totalPlayedMs }
                    .thenByDescending { it.lastPlayedAtMs },
            )
            .take(limit)
    }

    fun recentTracks(limit: Int = 32): List<Entry> = synchronized(lock) {
        if (limit <= 0) return@synchronized emptyList()
        entries.values
            .sortedByDescending { it.lastPlayedAtMs }
            .take(limit)
    }

    /** Combined priority list (top frequent + most recent) for fast startup hydration. */
    fun warmEntries(limit: Int = 48): List<Entry> = synchronized(lock) {
        if (limit <= 0 || entries.isEmpty()) return@synchronized emptyList()
        val half = (limit / 2).coerceAtLeast(1)
        val merged = LinkedHashMap<String, Entry>()
        for (e in frequentTracks(half)) merged[e.trackId] = e
        for (e in recentTracks(limit)) {
            if (merged.size >= limit) break
            merged.putIfAbsent(e.trackId, e)
        }
        merged.values.toList()
    }

    fun stats(): CacheStats = synchronized(lock) {
        var freq = 0
        var plays = 0
        for (e in entries.values) {
            if (e.playCount >= 2 || e.favoriteContext) freq++
            plays += e.playCount
        }
        CacheStats(trackedSongs = entries.size, frequentSongs = freq, totalPlays = plays)
    }

    fun remove(trackUriOrId: String): Boolean = synchronized(lock) {
        val (_, normId) = normalizeTrackUriAndId(trackUriOrId)
        if (normId.isBlank()) false else entries.remove(normId) != null
    }

    fun clear(): Boolean = synchronized(lock) {
        val had = entries.isNotEmpty()
        entries.clear()
        runCatching { backingFile?.delete() }
        had
    }

    private fun trimLocked() {
        if (entries.size <= maxEntries) return
        val keepPinnedCount = (maxEntries / 2).coerceAtLeast(1)
        val keepIds = HashSet<String>(maxEntries)
        entries.values
            .sortedWith(
                compareByDescending<Entry> { it.playCount }
                    .thenByDescending { if (it.favoriteContext) 1 else 0 }
                    .thenByDescending { it.totalPlayedMs }
                    .thenByDescending { it.lastPlayedAtMs },
            )
            .take(keepPinnedCount)
            .forEach { keepIds.add(it.trackId) }
        entries.values
            .sortedByDescending { it.lastPlayedAtMs }
            .forEach { e ->
                if (keepIds.size < maxEntries) keepIds.add(e.trackId)
            }
        val iter = entries.keys.iterator()
        while (iter.hasNext()) {
            if (iter.next() !in keepIds) iter.remove()
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 1_500
        private const val TRACK_PREFIX = "spotify:track:"
        private const val LIKED_CONTEXT = "spotify:collection:tracks"

        fun normalizeTrackUriAndId(raw: String): Pair<String, String> {
            val cleaned = raw.trim().substringBefore('|').trim()
            if (cleaned.isEmpty()) return "" to ""
            return when {
                cleaned.startsWith(TRACK_PREFIX) -> {
                    val id = cleaned.removePrefix(TRACK_PREFIX).substringBefore('?')
                    if (id.isBlank()) "" to "" else (TRACK_PREFIX + id) to id
                }
                cleaned.startsWith("spotify:") -> {
                    val tail = cleaned.substringAfterLast(':').substringBefore('?')
                    cleaned to tail
                }
                else -> (TRACK_PREFIX + cleaned) to cleaned
            }
        }

        fun isFavoriteOrRepeatContext(contextUri: String?, contextName: String?): Boolean {
            val uri = contextUri.orEmpty().trim().lowercase()
            val name = contextName.orEmpty().trim().lowercase()
            if (uri == LIKED_CONTEXT) return true
            if ("onrepeat" in uri || "on_repeat" in uri || "on-repeat" in uri) return true
            return "on repeat" in name || "repeat rewind" in name || "liked songs" in name
        }
    }
}

/**
 * Persistent Soloist played-song & frequency ledger backed by `filesDir/soloist/song_cache.json`.
 *
 * Works hand-in-hand with Soloist's native disk cache (`filesDir/soloist/cache`) so frequently
 * revisited tracks (Liked Songs, On Repeat, replayed tracks) retain their note, duration, cover
 * URL, and cached status across app restarts.
 */
object SoloistSongCache {
    private const val FILE_NAME = "song_cache.json"
    private const val CACHE_DIR_NAME = "cache"

    @Volatile private var core: SoloistSongCacheCore? = null
    @Volatile private var initialized = false
    @Volatile private var flushScheduled = false
    @Volatile private var cachedHasDiskData: Boolean? = null
    @Volatile private var cachedHasDiskDataAtMs: Long = 0L
    private val initLock = Any()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "soloist-song-cache-io").apply { isDaemon = true }
    }

    /** Compose-observed revision bumped whenever Soloist song cache stats change. */
    var revision by mutableIntStateOf(0)
        private set

    private fun bumpRevision() {
        mainHandler.post { revision++ }
    }

    fun init(context: Context) {
        if (initialized && core != null) return
        synchronized(initLock) {
            if (initialized && core != null) return
            val home = SoloistRuntime.home(context.applicationContext).apply { mkdirs() }
            val instance = SoloistSongCacheCore(File(home, FILE_NAME))
            val loadedFromDisk = instance.loadFromFile()
            core = instance
            initialized = true
            if (loadedFromDisk) bumpRevision()
        }
    }

    private fun store(): SoloistSongCacheCore? = core

    private fun scheduleFlush() {
        val c = core ?: return
        if (flushScheduled) return
        flushScheduled = true
        ioExecutor.execute {
            runCatching { Thread.sleep(250L) }
            flushScheduled = false
            c.saveToFile()
        }
    }

    fun recordPlayStart(
        context: Context,
        trackUriOrId: String,
        title: String = "",
        artist: String = "",
        album: String = "",
        albumId: String = "",
        coverUrl: String = "",
        durationMs: Long = 0L,
        contextUri: String = "",
        contextName: String = "",
        markAudioCached: Boolean = true,
        incrementPlayCount: Boolean = true,
    ) {
        init(context)
        val updated = store()?.recordPlayStart(
            trackUriOrId = trackUriOrId,
            title = title,
            artist = artist,
            album = album,
            albumId = albumId,
            coverUrl = coverUrl,
            durationMs = durationMs,
            contextUri = contextUri,
            contextName = contextName,
            markAudioCached = markAudioCached,
            incrementPlayCount = incrementPlayCount,
        )
        if (updated != null) {
            bumpRevision()
            scheduleFlush()
        }
    }

    fun recordListenProgress(
        context: Context,
        trackUriOrId: String,
        deltaPlayedMs: Long,
        markAudioCached: Boolean = true,
    ) {
        if (deltaPlayedMs <= 0L) return
        init(context)
        if (store()?.recordListenProgress(trackUriOrId, deltaPlayedMs, markAudioCached) == true) {
            scheduleFlush()
        }
    }

    fun updateMetadata(
        context: Context,
        trackUriOrId: String,
        title: String = "",
        artist: String = "",
        album: String = "",
        albumId: String = "",
        coverUrl: String = "",
        durationMs: Long = 0L,
    ) {
        init(context)
        if (store()?.updateMetadata(trackUriOrId, title, artist, album, albumId, coverUrl, durationMs) == true) {
            bumpRevision()
            scheduleFlush()
        }
    }

    fun get(trackUriOrId: String): SoloistSongCacheCore.Entry? = store()?.get(trackUriOrId)

    fun warmEntries(limit: Int = 120): List<SoloistSongCacheCore.Entry> = store()?.warmEntries(limit).orEmpty()

    fun isTrackCached(context: Context, trackUriOrId: String): Boolean {
        init(context)
        val tracked = store()?.isTrackedCached(trackUriOrId) == true
        if (!tracked) return false
        return hasDiskCacheData(context)
    }

    fun hasDiskCacheData(context: Context): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        val cached = cachedHasDiskData
        if (cached != null && now - cachedHasDiskDataAtMs < 5_000L) return cached
        val dir = File(SoloistRuntime.home(context.applicationContext), CACHE_DIR_NAME)
        val hasData = dir.isDirectory && runCatching {
            dir.walkTopDown().any { it.isFile && it.length() > 0L }
        }.getOrDefault(false)
        cachedHasDiskData = hasData
        cachedHasDiskDataAtMs = now
        return hasData
    }

    fun diskCacheBytes(context: Context): Long {
        val dir = File(SoloistRuntime.home(context.applicationContext), CACHE_DIR_NAME)
        if (!dir.isDirectory) return 0L
        return runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length().coerceAtLeast(0L) }
        }.getOrDefault(0L)
    }

    fun clearDiskCache(context: Context) {
        cachedHasDiskData = false
        cachedHasDiskDataAtMs = android.os.SystemClock.elapsedRealtime()
        val dir = File(SoloistRuntime.home(context.applicationContext), CACHE_DIR_NAME)
        runCatching {
            if (dir.isDirectory) {
                dir.listFiles().orEmpty().forEach { it.deleteRecursively() }
            }
            dir.mkdirs()
        }
        clearLedger(context)
    }

    fun frequentTracks(limit: Int = 32): List<SoloistSongCacheCore.Entry> =
        store()?.frequentTracks(limit).orEmpty()

    fun recentTracks(limit: Int = 32): List<SoloistSongCacheCore.Entry> =
        store()?.recentTracks(limit).orEmpty()

    fun warmEntries(limit: Int = 48): List<SoloistSongCacheCore.Entry> =
        store()?.warmEntries(limit).orEmpty()

    fun stats(): SoloistSongCacheCore.CacheStats {
        revision
        return store()?.stats() ?: SoloistSongCacheCore.CacheStats(0, 0, 0)
    }

    fun remove(context: Context, trackUriOrId: String): Boolean {
        init(context)
        val removed = store()?.remove(trackUriOrId) == true
        if (removed) {
            bumpRevision()
            scheduleFlush()
        }
        return removed
    }

    fun clearLedger(context: Context) {
        init(context)
        store()?.clear()
        bumpRevision()
        scheduleFlush()
    }
}
