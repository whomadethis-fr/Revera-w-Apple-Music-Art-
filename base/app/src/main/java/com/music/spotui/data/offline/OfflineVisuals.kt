// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.data.offline

import android.content.Context
import android.net.Uri
import android.util.Log
import com.music.spotui.data.AppleCatalog
import com.music.spotui.di.Graph
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Keeps Spotify Canvases, Apple Music motion covers (tall 3:4 & square 1:1 HLS loops), and
 * album artwork saved alongside downloaded songs in `filesDir/offline/visuals/` so downloaded
 * tracks display their full artwork, Canvas, and animated covers 100% offline.
 */
object OfflineVisuals {
    private const val TAG = "OfflineVisuals"
    private const val LOOKUP_TIMEOUT_MS = 12_000L
    private const val MAX_CANVAS_BYTES = 18L * 1024L * 1024L
    private const val MAX_HLS_TOTAL_BYTES = 24L * 1024L * 1024L
    private const val MAX_HLS_SEGMENTS = 48

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fetchGate = Semaphore(2)
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val safeId = Regex("[A-Za-z0-9_-]{1,64}")

    @Volatile private var visualsRoot: File? = null
    @Volatile private var syncedExisting = false

    private val http: OkHttpClient by lazy {
        com.music.spotui.data.AppHttp.newBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun init(offlineRoot: File) {
        val dir = File(offlineRoot, "visuals").apply { mkdirs() }
        visualsRoot = dir
    }

    private fun rootDir(): File? {
        val existing = visualsRoot
        if (existing != null) return existing
        val app = runCatching { Graph.app }.getOrNull() ?: return null
        return File(File(app.filesDir, "offline"), "visuals").apply { mkdirs() }.also { visualsRoot = it }
    }

    private fun albumHash(album: String, artist: String): String {
        val key = "${album.trim().lowercase(Locale.US)}|${artist.trim().lowercase(Locale.US)}"
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(Locale.US, it) }
    }

    private fun canvasFile(trackId: String): File? {
        if (!trackId.matches(safeId)) return null
        return rootDir()?.let { File(it, "canvas_$trackId.mp4") }
    }

    private fun tallDir(album: String, artist: String): File? {
        if (album.isBlank() || artist.isBlank()) return null
        return rootDir()?.let { File(it, "apple_tall_${albumHash(album, artist)}") }
    }

    private fun squareDir(album: String, artist: String): File? {
        if (album.isBlank() || artist.isBlank()) return null
        return rootDir()?.let { File(it, "apple_square_${albumHash(album, artist)}") }
    }

    /** Local `file://` URI of a saved Spotify Canvas for [trackId], or null if not saved offline. */
    fun localCanvasUri(trackId: String): String? {
        val f = canvasFile(trackId) ?: return null
        return if (f.isFile && f.length() > 4_096L) Uri.fromFile(f).toString() else null
    }

    /** Local `file://` URI of a saved Apple Music 3:4 tall motion cover playlist, or null. */
    fun localTallMotionUri(album: String, artist: String): String? {
        val dir = tallDir(album, artist) ?: return null
        val playlist = File(dir, "playlist.m3u8")
        return if (playlist.isFile && playlist.length() > 16L) Uri.fromFile(playlist).toString() else null
    }

    /** Local `file://` URI of a saved Apple Music 1:1 square motion cover playlist, or null. */
    fun localSquareMotionUri(album: String, artist: String): String? {
        val dir = squareDir(album, artist) ?: return null
        val playlist = File(dir, "playlist.m3u8")
        return if (playlist.isFile && playlist.length() > 16L) Uri.fromFile(playlist).toString() else null
    }

    /**
     * Downloads and saves the track's Spotify Canvas, Apple Tall & Square motion covers, and
     * missing static album cover so the downloaded track works 100% offline.
     */
    fun keepForOffline(
        context: Context,
        trackId: String,
        artist: String,
        album: String,
        coverUrl: String = "",
    ) {
        if (trackId.isBlank() || isEpisodeKey(trackId)) return
        val app = context.applicationContext
        scope.launch {
            fetchGate.withPermit {
                keepForOfflineNow(app, trackId, artist, album, coverUrl)
            }
        }
    }

    /**
     * Quietly backfills missing offline covers, Canvases, and Apple Motion covers for songs
     * already downloaded before this update (runs once per session when online).
     */
    fun syncExistingDownloads(context: Context) {
        if (syncedExisting) return
        val app = context.applicationContext
        if (!OfflineStore.isOnline(app)) return
        syncedExisting = true
        scope.launch {
            val tracks = OfflineStore.list().filter { !it.isEpisode }
            for (t in tracks) {
                if (!OfflineStore.isOnline(app)) break
                val missingCover = OfflineStore.coverFile(t) == null && t.coverUrl.isNotBlank()
                val missingCanvas = localCanvasUri(t.trackId) == null && OfflineSongKey.ytmUri(t.trackId) == null
                val missingTall = t.album.isNotBlank() && t.artist.isNotBlank() && localTallMotionUri(t.album, t.artist) == null
                val missingSquare = t.album.isNotBlank() && t.artist.isNotBlank() && localSquareMotionUri(t.album, t.artist) == null
                if (missingCover || missingCanvas || missingTall || missingSquare) {
                    fetchGate.withPermit {
                        keepForOfflineNow(app, t.trackId, t.artist, t.album, t.coverUrl)
                    }
                }
            }
        }
    }

    private suspend fun keepForOfflineNow(
        context: Context,
        trackId: String,
        artist: String,
        album: String,
        coverUrl: String,
    ) {
        if (!OfflineStore.isOnline(context)) return

        // 1. Ensure static cover JPEG exists on disk for offline display.
        if (coverUrl.isNotBlank() && !coverUrl.startsWith("file:") && trackId.matches(safeId)) {
            val coverTarget = File(OfflineStore.coverDir, "$trackId.jpg")
            if (!coverTarget.isFile || coverTarget.length() < 512L) {
                if (inFlight.add("cover:$trackId")) {
                    try {
                        val largeUrl = app.myspoti.host.android.Covers.large(coverUrl)
                        if (downloadToFile(largeUrl, coverTarget, maxBytes = 8L * 1024L * 1024L)) {
                            OfflineStore.updateCoverName(trackId, coverTarget.name)
                        }
                    } finally {
                        inFlight.remove("cover:$trackId")
                    }
                }
            }
        }

        // 2. Save Spotify Canvas MP4 (Spotify tracks only).
        val spotifyId = trackId.takeIf { OfflineSongKey.ytmUri(it) == null && it.matches(safeId) }
        if (spotifyId != null && localCanvasUri(spotifyId) == null && inFlight.add("canvas:$spotifyId")) {
            try {
                val canvasUrl = withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
                    runCatching { Graph.api.getCanvasUrl(spotifyId) }.getOrNull()
                }
                val out = canvasFile(spotifyId)
                if (!canvasUrl.isNullOrBlank() && out != null) {
                    if (downloadToFile(canvasUrl, out, maxBytes = MAX_CANVAS_BYTES)) {
                        Log.i(TAG, "saved offline Canvas for $spotifyId (${out.length() / 1024} KB)")
                    }
                }
            } finally {
                inFlight.remove("canvas:$spotifyId")
            }
        }

        // 3. Save Apple Music Tall (3:4) & Square (1:1) motion covers (deduplicated per album).
        if (album.isNotBlank() && artist.isNotBlank()) {
            val hash = albumHash(album, artist)
            if (localTallMotionUri(album, artist) == null && inFlight.add("tall:$hash")) {
                try {
                    val tallUrl = withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
                        runCatching { AppleCatalog.motionCover(context, album, artist) }.getOrNull()
                    }
                    val dest = tallDir(album, artist)
                    if (!tallUrl.isNullOrBlank() && dest != null) {
                        if (downloadMotionAsset(tallUrl, dest)) {
                            Log.i(TAG, "saved offline tall motion cover for '$album' ($hash)")
                        }
                    }
                } finally {
                    inFlight.remove("tall:$hash")
                }
            }

            if (localSquareMotionUri(album, artist) == null && inFlight.add("square:$hash")) {
                try {
                    val squareUrl = withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
                        runCatching { AppleCatalog.squareMotionCover(context, album, artist) }.getOrNull()
                    }
                    val dest = squareDir(album, artist)
                    if (!squareUrl.isNullOrBlank() && dest != null) {
                        if (downloadMotionAsset(squareUrl, dest)) {
                            Log.i(TAG, "saved offline square motion cover for '$album' ($hash)")
                        }
                    }
                } finally {
                    inFlight.remove("square:$hash")
                }
            }
        }
    }

    /**
     * Downloads an Apple Music HLS `.m3u8` motion loop (or direct `.mp4`) into [destDir] with a
     * local rewritten `playlist.m3u8` that ExoPlayer plays natively offline.
     */
    private fun downloadMotionAsset(sourceUrl: String, destDir: File): Boolean {
        val parent = destDir.parentFile ?: return false
        parent.mkdirs()
        val tmpDir = File(parent, "${destDir.name}.part-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val ok = if (sourceUrl.contains(".m3u8", ignoreCase = true)) {
                downloadHlsLoop(sourceUrl, tmpDir)
            } else {
                val mp4 = File(tmpDir, "loop.mp4")
                if (!downloadToFile(sourceUrl, mp4, maxBytes = MAX_HLS_TOTAL_BYTES)) {
                    false
                } else {
                    File(tmpDir, "playlist.m3u8").writeText(
                        "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:15\n#EXTINF:10.0,\nloop.mp4\n#EXT-X-ENDLIST\n",
                    )
                    true
                }
            }
            if (!ok) {
                tmpDir.deleteRecursively()
                return false
            }
            if (destDir.exists()) destDir.deleteRecursively()
            if (!tmpDir.renameTo(destDir)) {
                tmpDir.copyRecursively(destDir, overwrite = true)
                tmpDir.deleteRecursively()
            }
            return File(destDir, "playlist.m3u8").isFile
        } catch (t: Throwable) {
            Log.w(TAG, "motion download failed ($sourceUrl): ${t.message}")
            tmpDir.deleteRecursively()
            return false
        }
    }

    private fun downloadHlsLoop(masterOrMediaUrl: String, outDir: File): Boolean {
        val firstText = fetchText(masterOrMediaUrl) ?: return false
        val (mediaUrl, mediaText) = if (firstText.contains("#EXT-X-STREAM-INF")) {
            val variantUrl = pickBestHlsVariant(masterOrMediaUrl, firstText) ?: return false
            val text = fetchText(variantUrl) ?: return false
            variantUrl to text
        } else {
            masterOrMediaUrl to firstText
        }

        val lines = mediaText.lines()
        val rewritten = StringBuilder()
        var totalBytes = 0L
        var segCount = 0
        var mapCount = 0

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXT-X-MAP:")) {
                val uriMatch = Regex("URI=\"([^\"]+)\"").find(line)
                val mapRel = uriMatch?.groupValues?.getOrNull(1)
                if (!mapRel.isNullOrBlank()) {
                    val mapAbs = resolveUrl(mediaUrl, mapRel) ?: return false
                    val ext = fileExtFromUrl(mapAbs, defaultExt = "mp4")
                    val localName = "init_${mapCount++}.$ext"
                    val outFile = File(outDir, localName)
                    if (!downloadToFile(mapAbs, outFile, maxBytes = MAX_HLS_TOTAL_BYTES - totalBytes)) return false
                    totalBytes += outFile.length()
                    if (totalBytes > MAX_HLS_TOTAL_BYTES) return false
                    val replaced = line.replace(uriMatch.value, "URI=\"$localName\"")
                    rewritten.appendLine(replaced)
                } else {
                    rewritten.appendLine(line)
                }
            } else if (line.startsWith("#EXT-X-KEY:")) {
                // Encrypted HLS streams cannot be rewritten cleanly offline.
                if (!line.contains("METHOD=NONE", ignoreCase = true)) return false
                rewritten.appendLine(line)
            } else if (line.startsWith("#")) {
                rewritten.appendLine(line)
            } else {
                if (segCount >= MAX_HLS_SEGMENTS) return false
                val segAbs = resolveUrl(mediaUrl, line) ?: return false
                val ext = fileExtFromUrl(segAbs, defaultExt = "m4s")
                val localName = "seg_${segCount++}.$ext"
                val outFile = File(outDir, localName)
                if (!downloadToFile(segAbs, outFile, maxBytes = MAX_HLS_TOTAL_BYTES - totalBytes)) return false
                totalBytes += outFile.length()
                if (totalBytes > MAX_HLS_TOTAL_BYTES) return false
                rewritten.appendLine(localName)
            }
        }

        if (segCount == 0) return false
        File(outDir, "playlist.m3u8").writeText(rewritten.toString())
        return true
    }

    /** Picks the sharpest AVC/H.264 stream <= 1440p (or best fallback <= 1440p) from an HLS master playlist. */
    private fun pickBestHlsVariant(masterUrl: String, masterText: String): String? {
        data class Variant(val url: String, val bandwidth: Int, val height: Int, val isAvc: Boolean)
        val lines = masterText.lines()
        val variants = mutableListOf<Variant>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                val bw = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                val res = Regex("""RESOLUTION=\d+x(\d+)""").find(line)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                val isAvc = line.contains("avc1", ignoreCase = true)
                var j = i + 1
                while (j < lines.size && (lines[j].trim().isEmpty() || lines[j].trim().startsWith("#"))) j++
                if (j < lines.size) {
                    val resolved = resolveUrl(masterUrl, lines[j].trim())
                    if (resolved != null) variants.add(Variant(resolved, bw, res, isAvc))
                }
                i = j + 1
            } else {
                i++
            }
        }
        if (variants.isEmpty()) return null
        val capped = variants.filter { it.height == 0 || it.height <= 1440 }.ifEmpty { variants }
        val preferred = capped.filter { it.isAvc }.ifEmpty { capped }
        return preferred.maxByOrNull { it.height * 10_000L + it.bandwidth }?.url
    }

    private fun fetchText(url: String): String? = runCatching {
        val req = Request.Builder().url(url).build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@use null
            res.body?.string()?.takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    private fun downloadToFile(url: String, target: File, maxBytes: Long): Boolean {
        if (maxBytes <= 0L) return false
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        return try {
            val req = Request.Builder().url(url).build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return false
                val body = res.body ?: return false
                var written = 0L
                body.byteStream().use { input ->
                    tmp.outputStream().use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            written += n
                            if (written > maxBytes) return false
                            output.write(buf, 0, n)
                        }
                    }
                }
                if (written < 256L) return false
            }
            if (target.exists()) target.delete()
            tmp.renameTo(target) || run { tmp.copyTo(target, overwrite = true); tmp.delete(); true }
        } catch (_: Throwable) {
            false
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun resolveUrl(baseUrl: String, relative: String): String? = runCatching {
        URI(baseUrl).resolve(relative).toString()
    }.getOrNull()

    private fun fileExtFromUrl(url: String, defaultExt: String): String {
        val clean = url.substringBefore('?').substringBefore('#')
        val ext = clean.substringAfterLast('.', "").lowercase(Locale.US)
        return if (ext.length in 2..5 && ext.all(Char::isLetterOrDigit)) ext else defaultExt
    }

    /** Cleans up offline Canvas & any unreferenced album motion cover folders after a track is deleted. */
    fun onTrackRemoved(trackId: String, remaining: Collection<OfflineTrack>) {
        canvasFile(trackId)?.delete()
        pruneOrphans(remaining)
    }

    /** Deletes any saved visual files not belonging to [kept] downloaded tracks. */
    fun pruneOrphans(kept: Collection<OfflineTrack>) {
        val dir = rootDir() ?: return
        val validCanvasNames = kept.mapTo(HashSet()) { "canvas_${it.trackId}.mp4" }
        val validAlbumDirs = HashSet<String>()
        for (t in kept) {
            if (t.album.isNotBlank() && t.artist.isNotBlank()) {
                val h = albumHash(t.album, t.artist)
                validAlbumDirs.add("apple_tall_$h")
                validAlbumDirs.add("apple_square_$h")
            }
        }
        dir.listFiles()?.forEach { f ->
            val keep = when {
                f.isFile && f.name.startsWith("canvas_") -> f.name in validCanvasNames
                f.isDirectory && (f.name.startsWith("apple_tall_") || f.name.startsWith("apple_square_")) -> f.name in validAlbumDirs
                else -> false
            }
            if (!keep) f.deleteRecursively()
        }
    }

    fun removeAll() {
        rootDir()?.listFiles()?.forEach { it.deleteRecursively() }
    }

    fun totalBytes(): Long {
        val dir = rootDir() ?: return 0L
        return dirSize(dir)
    }

    private fun dirSize(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }
}
