package com.music.spotui.data.api
import app.myspoti.host.android.AppLog

import com.music.spotui.data.entity.AlbumsModel
import com.music.spotui.data.entity.ArtistsModel
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.di.Graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Prefetches Home, Liked Songs, and top playlists/albums/artists on unmetered Wi-Fi while idle so
 * opening them is instant (memory or disk cache) and refreshes quietly in the background.
 * Always respects [com.music.spotui.data.DataSaver.active] and [com.music.spotui.data.DataSaver.metered].
 */
object PagePrefetch {
    private const val COUNT = 4
    private const val ALBUM_COUNT = 3
    private const val ARTIST_COUNT = 3
    /** Pages kept on storage: the prefetched ones plus the most recent playlists the user opened. */
    const val KEEP = 12
    private const val IDLE_MS = 20_000L
    private const val FRESH_MS = 30 * 60_000L
    private const val MIN_GAP_MS = 10 * 60_000L
    /** A bigger playlist is left to the network: its file would be large for one open. */
    private const val MAX_TRACKS = 1_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var lastRun = 0L

    private fun prefetchBlocked(): Boolean =
        com.music.spotui.data.DataSaver.active ||
            com.music.spotui.data.DataSaver.metered ||
            !com.music.spotui.data.offline.OfflineStore.isOnline(Graph.app)

    /**
     * At startup, once the player is ready: the library as last saved, so the prefetch does not
     * wait for the Library tab to be opened.
     */
    fun start() {
        scope.launch {
            if (kotlinx.coroutines.withTimeoutOrNull(60_000) { app.myspoti.host.android.MyspotiRuntime.api.ready.first { it } } == null) return@launch
            if (prefetchBlocked()) return@launch
            val root = Api.HomeCache.libraryRoot ?: ScreenCache.libraryRoot.read() ?: return@launch
            schedule(root)
        }
    }

    /** Called with the library's first level each time it is read; runs at most every 10 minutes. */
    fun schedule(entries: List<LibraryEntry>) {
        if (prefetchBlocked()) return
        val now = System.currentTimeMillis()
        if (now - lastRun < MIN_GAP_MS) return
        lastRun = now
        val playlistIds = entries.asSequence()
            .filter { it.isPlaylist && it.uri.startsWith("spotify:playlist:") }
            .map { it.uri.substringAfterLast(':') }
            .take(COUNT).toList()
        val albumIds = entries.asSequence()
            .filter { !it.isPlaylist && it.uri.startsWith("spotify:album:") }
            .map { it.uri.substringAfterLast(':') }
            .take(ALBUM_COUNT).toList()
        val artistTargets = (Api.HomeCache.home?.sections.orEmpty()
            .flatMap { it.items }
            .filterIsInstance<ArtistsModel>()
            .map { it.name to it.id } +
            entries.asSequence()
                .filter { it.uri.startsWith("spotify:artist:") }
                .map { it.name to it.uri.substringAfterLast(':') })
            .distinctBy { it.second.ifBlank { it.first } }
            .take(ARTIST_COUNT).toList()
        val homeAlbumIds = Api.HomeCache.home?.sections.orEmpty()
            .flatMap { it.items }
            .filterIsInstance<AlbumsModel>()
            .map { it.spotifyId }
            .filter { it.isNotBlank() }
            .take(ALBUM_COUNT).toList()
        val allAlbums = (albumIds + homeAlbumIds).distinct().take(ALBUM_COUNT)

        scope.launch {
            delay(IDLE_MS)
            if (prefetchBlocked()) return@launch
            if (Api.HomeCache.home == null && ScreenCache.home.read() == null) {
                runCatching { Graph.api.getHomeFeed().first { it is Response.Success || it is Response.Error } }
                delay(1_000)
            }
            if (prefetchBlocked()) return@launch
            if (ScreenCache.liked.read() == null) {
                runCatching { Graph.api.getLikedPage().first { it is Response.Success || it is Response.Error } }
                delay(1_000)
            }
            for (id in playlistIds) {
                if (prefetchBlocked()) return@launch
                val saved = ScreenCache.pageSavedAt(id)
                if (saved != null && System.currentTimeMillis() - saved < FRESH_MS) continue
                val page = runCatching {
                    Graph.api.getPlaylistPage(id).first { it is Response.Success && it.data.complete || it is Response.Error }
                }.getOrNull()
                val kept = (page as? Response.Success)?.data?.takeIf { it.tracks.isNotEmpty() && it.tracks.size <= MAX_TRACKS }
                kept?.let { ScreenCache.page(id).write(it) }
                AppLog.d("prefetch playlist ${id.take(6)}…: ${kept?.tracks?.size?.let { "$it songs kept on storage" } ?: "not kept"}")
                delay(1_500)
            }
            for (id in allAlbums) {
                if (prefetchBlocked()) return@launch
                if (ScreenCache.albumPage(id).read() != null) continue
                runCatching {
                    Graph.api.getAlbumPage(id).first { it is Response.Success || it is Response.Error }
                }
                delay(1_200)
            }
            for ((name, id) in artistTargets) {
                if (prefetchBlocked()) return@launch
                if (id.isNotBlank() && ScreenCache.artistPage(id).read() != null) continue
                runCatching {
                    Graph.api.getArtistOverview(name, knownArtistId = id, warmOnly = true)
                        .first { it is Response.Success || it is Response.Error }
                }
                delay(1_200)
            }
            ScreenCache.prunePages(KEEP)
            ScreenCache.pruneAlbumPages(KEEP)
            ScreenCache.pruneArtistPages(KEEP)
        }
    }

    /** A page just read whole from the network: cache on storage so reopening it is instant. */
    fun refreshed(id: String, page: com.music.spotui.data.entity.ContextPageModel) {
        if (!page.complete || page.tracks.isEmpty() || page.tracks.size > MAX_TRACKS) return
        ScreenCache.page(id).write(page)
        ScreenCache.prunePages(KEEP)
    }
}
