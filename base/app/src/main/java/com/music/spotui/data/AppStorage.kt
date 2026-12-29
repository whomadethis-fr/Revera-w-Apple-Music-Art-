package com.music.spotui.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.music.spotui.di.Graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Settings > Storage: accurate on-disk storage breakdown and safe cache management.
 *
 * Categories reported accurately with zero double-counting:
 * - **Canvas & motion artwork**: Canvas loops and Apple Music motion videos cached in Media3's SimpleCache.
 * - **Cached music & audio**: Streamed audio tracks cached for seamless replay/preloading plus AutoMix analysis cache.
 * - **Other app data**: Cover artwork disk cache, screen/temp caches, and non-download app files.
 *
 * Clearing cache NEVER touches saved settings (`shared_prefs`), accounts, library data, or offline downloads.
 */
object AppStorage {
    private const val PREFS = "myspoti_prefs"
    private const val KEY_MEDIA_MB = "media_cache_mb"
    private const val KEY_CACHE_TRACKS = "cache_played_tracks"
    private const val MEDIA_DEFAULT_MB = 256

    /**
     * The sizes offered for the media cache, in MB. 256 MB unless chosen: it holds the songs the
     * extensions stream (the next one read whole ahead), and a lossless song is 30 to 40 MB.
     */
    val MEDIA_CACHE_CHOICES = listOf(128, 256, 512, 1024, 2048)

    /** The media cache's size as chosen, in MB (Compose state). */
    var mediaCacheMb by mutableStateOf(
        Graph.app.getSharedPreferences(PREFS, 0).getInt(KEY_MEDIA_MB, MEDIA_DEFAULT_MB).takeIf { it in MEDIA_CACHE_CHOICES } ?: MEDIA_DEFAULT_MB)
        private set

    /** The size the open cache was given (null before its first use): the cache is sized once, so a change applies at the next start. */
    var mediaCacheMbOpen by mutableStateOf<Int?>(null)
        private set

    fun chooseMediaCacheMb(mb: Int) {
        mediaCacheMb = mb
        Graph.app.getSharedPreferences(PREFS, 0).edit().putInt(KEY_MEDIA_MB, mb).apply()
    }

    var cacheTracks by mutableStateOf(
        Graph.app.getSharedPreferences(PREFS, 0).getBoolean(KEY_CACHE_TRACKS, true))
        private set

    fun chooseCacheTracks(on: Boolean) {
        cacheTracks = on
        Graph.app.getSharedPreferences(PREFS, 0).edit().putBoolean(KEY_CACHE_TRACKS, on).apply()
    }

    var clearMediaOnNewSession by mutableStateOf(
        Graph.app.getSharedPreferences(PREFS, 0).getBoolean("clear_media_on_new_session", false))
        private set

    fun chooseClearMediaOnNewSession(on: Boolean) {
        clearMediaOnNewSession = on
        Graph.app.getSharedPreferences(PREFS, 0).edit().putBoolean("clear_media_on_new_session", on).apply()
    }

    /** The media cache's limit in bytes, read once when the cache is opened. */
    fun mediaCacheLimit(): Long = mediaCacheMb.also { mediaCacheMbOpen = it } * 1024L * 1024

    /** Audio keys inside Media3's shared SimpleCache (`ExtStreamCache` prefixes tracks with `ext:` or `trk:`). */
    private fun isAudioCacheKey(key: String): Boolean =
        key.startsWith("ext:") || key.startsWith("trk:")

    /**
     * Accurate storage breakdown in bytes.
     *
     * Legacy fields ([media], [automix], [images], [caches]) are preserved for compatibility while
     * [canvasAndMotion], [cachedAudio], [otherAppData], [downloads], and [totalUsed] provide exact
     * user-facing totals.
     */
    class Usage(
        val media: Long,
        val automix: Long,
        val images: Long,
        val canvasAndMotion: Long = 0L,
        val cachedAudio: Long = automix,
        val otherAppData: Long = images,
        val clearableOtherCache: Long = images,
        val downloads: Long = 0L,
    ) {
        /** Total clearable cache bytes across Canvas/motion, cached audio, and clearable image/temp caches. */
        val caches: Long get() = canvasAndMotion + cachedAudio + clearableOtherCache

        /** Total storage used by the app across all categories (including offline downloads when present). */
        val totalUsed: Long get() = canvasAndMotion + cachedAudio + otherAppData + downloads
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    suspend fun usage(context: Context): Usage = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val mediaDir = File(appCtx.cacheDir, "media")
        val mediaDirBytes = size(mediaDir)

        var visualMediaBytes = 0L
        var audioMediaBytes = 0L
        if (mediaDir.exists() && mediaDirBytes > 0L) {
            val inspected = runCatching {
                val cache = com.music.spotui.di.SongPlayer.mediaCache(appCtx)
                var vis = 0L
                var aud = 0L
                for (key in cache.keys.toList()) {
                    val keyBytes = runCatching {
                        cache.getCachedSpans(key).sumOf { it.length.coerceAtLeast(0L) }
                    }.getOrDefault(0L)
                    if (isAudioCacheKey(key)) aud += keyBytes else vis += keyBytes
                }
                vis to aud
            }.getOrNull()
            if (inspected != null) {
                visualMediaBytes = inspected.first
                audioMediaBytes = inspected.second
            } else {
                // Fallback if index is momentarily unavailable: attribute to Canvas/motion safely.
                visualMediaBytes = mediaDirBytes
            }
        }
        // Any small SimpleCache index metadata overhead on disk stays accounted for accurately.
        val mediaIndexOverhead = (mediaDirBytes - visualMediaBytes - audioMediaBytes).coerceAtLeast(0L)

        val automixBytes = runCatching { com.music.spotui.automix.AutoMix.cacheBytes() }.getOrDefault(0L)
        val soloistAudioCacheBytes = runCatching { com.music.spotui.soloist.SoloistSongCache.diskCacheBytes(appCtx) }.getOrDefault(0L)
        val cachedAudioTotal = audioMediaBytes + automixBytes + soloistAudioCacheBytes

        val glideDir = File(appCtx.cacheDir, com.bumptech.glide.load.engine.cache.DiskCache.Factory.DEFAULT_DISK_CACHE_DIR)
        val imagesBytes = size(glideDir)

        // Other clearable cache files in cacheDir (excluding media & Glide dir) and externalCacheDir.
        val otherCacheDirBytes = runCatching {
            appCtx.cacheDir.listFiles().orEmpty()
                .filter { it.name != "media" && it.name != glideDir.name }
                .sumOf { size(it) }
        }.getOrDefault(0L)
        val extCacheBytes = appCtx.externalCacheDir?.let { size(it) } ?: 0L
        val screenCacheDir = File(appCtx.filesDir, "screen_cache1")
        val legacyScreenCacheDir = File(appCtx.filesDir, "screen_cache")
        val screenCacheBytes = size(screenCacheDir) + size(legacyScreenCacheDir)

        val clearableOther = imagesBytes + otherCacheDirBytes + extCacheBytes + screenCacheBytes

        // Offline downloads are counted separately and never wiped by cache actions.
        val downloadsBytes = runCatching { com.music.spotui.data.offline.OfflineStore.totalBytes() }.getOrDefault(0L)

        // Remaining app files inside filesDir (excluding automix4, offline, and screen_cache1 already counted,
        // and excluding soloist/cache which is already attributed to cachedAudioTotal).
        val otherFilesBytes = (runCatching {
            appCtx.filesDir.listFiles().orEmpty()
                .filter { it.name != "automix4" && it.name != "offline" && it.name != "screen_cache1" && it.name != "screen_cache" }
                .sumOf { size(it) }
        }.getOrDefault(0L) - soloistAudioCacheBytes).coerceAtLeast(0L)

        val otherAppDataTotal = clearableOther + otherFilesBytes + mediaIndexOverhead

        Usage(
            media = mediaDirBytes,
            automix = automixBytes,
            images = imagesBytes,
            canvasAndMotion = visualMediaBytes,
            cachedAudio = cachedAudioTotal,
            otherAppData = otherAppDataTotal,
            clearableOtherCache = clearableOther,
            downloads = downloadsBytes,
        )
    }

    /** Clears only cached Canvas loops and Apple Music motion artwork videos. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    suspend fun clearCanvasAndMotion(context: Context) {
        withContext(Dispatchers.IO) {
            runCatching {
                val media = com.music.spotui.di.SongPlayer.mediaCache(context.applicationContext)
                media.keys.toList()
                    .filterNot(::isAudioCacheKey)
                    .forEach { runCatching { media.removeResource(it) } }
            }
        }
    }

    /** Clears only cached streamed audio tracks and AutoMix analysis cache (offline downloads stay untouched). */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    suspend fun clearCachedAudio(context: Context) {
        val appCtx = context.applicationContext
        withContext(Dispatchers.IO) {
            runCatching {
                val media = com.music.spotui.di.SongPlayer.mediaCache(appCtx)
                media.keys.toList()
                    .filter(::isAudioCacheKey)
                    .forEach { runCatching { media.removeResource(it) } }
            }
            runCatching { com.music.spotui.automix.AutoMix.clearCache() }
            runCatching { com.music.spotui.soloist.SoloistSongCache.clearDiskCache(appCtx) }
        }
    }

    /**
     * Clears cover image disk cache and temporary cache files (shared cards, update APKs, screen cache).
     * Never touches saved settings, accounts, library playlists, history, Soloist runtime, or offline downloads.
     */
    suspend fun clearOtherCaches(context: Context) {
        val appCtx = context.applicationContext
        withContext(Dispatchers.IO) {
            runCatching { com.bumptech.glide.Glide.get(appCtx).clearDiskCache() }
            runCatching { File(appCtx.cacheDir, "shared").deleteRecursively() }
            runCatching { File(appCtx.cacheDir, "updates").deleteRecursively() }
            runCatching { File(appCtx.filesDir, "screen_cache1").deleteRecursively() }
            runCatching { File(appCtx.filesDir, "screen_cache").deleteRecursively() }
            val glideName = com.bumptech.glide.load.engine.cache.DiskCache.Factory.DEFAULT_DISK_CACHE_DIR
            runCatching {
                appCtx.cacheDir.listFiles().orEmpty()
                    .filter {
                        it.name != "media" &&
                            it.name != glideName &&
                            !it.name.startsWith("soloist-pcm") &&
                            it.name != "soloist-skip"
                    }
                    .forEach { runCatching { it.deleteRecursively() } }
            }
            appCtx.externalCacheDir?.let { ext ->
                runCatching { ext.listFiles().orEmpty().forEach { runCatching { it.deleteRecursively() } } }
            }
        }
        withContext(Dispatchers.Main) {
            runCatching { com.bumptech.glide.Glide.get(appCtx).clearMemory() }
        }
    }

    /** Empties all safe caches; saved settings, accounts, library, and offline downloads are preserved. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    suspend fun clearCaches(context: Context) {
        clearCanvasAndMotion(context)
        clearCachedAudio(context)
        clearOtherCaches(context)
    }

    private fun size(file: File): Long = runCatching {
        if (!file.exists()) 0L
        else if (file.isFile) file.length()
        else file.walk().filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)
}
