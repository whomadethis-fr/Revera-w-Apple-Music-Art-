package com.music.spotui.ui.viewmodel

import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.myspoti.api.Category
import app.myspoti.api.MediaCard
import app.myspoti.host.android.MyspotiRuntime
import com.music.spotui.data.api.Api
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.SearchResults
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.CurrentSongState
import com.music.spotui.di.Graph
import com.music.spotui.ui.repository.AppRepository
import com.music.spotui.ui.screens.RankedSearchResults
import com.music.spotui.ui.screens.SearchFilter
import com.music.spotui.ui.screens.SearchRanker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** In-memory TTL cache for Browse All categories so Search renders instantly on re-entry. */
object SearchBrowseCache {
    private const val TTL_MS = 15 * 60_000L

    @Volatile private var fetchedAtMs = 0L
    @Volatile private var cached: List<Category>? = null

    fun peek(): List<Category>? =
        cached?.takeIf { it.isNotEmpty() && System.currentTimeMillis() - fetchedAtMs < TTL_MS }

    suspend fun get(): List<Category> {
        peek()?.let { return it }
        val fresh = runCatching { MyspotiRuntime.api.home.categories() }.getOrDefault(emptyList())
        if (fresh.isNotEmpty()) {
            cached = fresh
            fetchedAtMs = System.currentTimeMillis()
        }
        return fresh.ifEmpty { cached.orEmpty() }
    }
}

data class RankedSearchSnapshot(
    val query: String = "",
    val rawCatalog: SearchResults = SearchResults(),
    val effective: SearchResults = SearchResults(),
    val ranked: RankedSearchResults = EMPTY_RANKED,
    val hasInstantPreview: Boolean = false,
) {
    companion object {
        val EMPTY_RANKED = RankedSearchResults(
            topResult = null,
            songs = emptyList(),
            artists = emptyList(),
            albums = emptyList(),
            playlists = emptyList(),
            lyricHits = emptyList(),
            promoteAlbumsFirst = false,
            promoteLyricsFirst = false,
        )
        val EMPTY = RankedSearchSnapshot()
    }
}

class SearchViewModel constructor(
    private val repository: AppRepository = Graph.repository,
    private val currentSongState: CurrentSongState = Graph.currentSongState,
) : ViewModel() {

    private val _songs: MutableStateFlow<Response<List<SongsModel>>> = MutableStateFlow(Response.Success(emptyList()))
    val songs: StateFlow<Response<List<SongsModel>>> = _songs

    private val _results: MutableStateFlow<Response<SearchResults>> = MutableStateFlow(Response.Success(SearchResults()))
    val results: StateFlow<Response<SearchResults>> = _results

    private val _rankedState = MutableStateFlow(RankedSearchSnapshot.EMPTY)
    val rankedState: StateFlow<RankedSearchSnapshot> = _rankedState

    private val _suggestions = MutableStateFlow<List<String>>(emptyList())
    val suggestions: StateFlow<List<String>> = _suggestions

    private val _profiles = MutableStateFlow<List<MediaCard>>(emptyList())
    val profiles: StateFlow<List<MediaCard>> = _profiles

    val likeState = currentSongState.likeState
    val currentSongId: State<Int> get() = currentSongState.songId

    fun updateLikeState(likeState: Boolean) {
        currentSongState.updateLikeState(likeState)
    }

    private var searchJob: Job? = null
    private var suggestionJob: Job? = null
    private var profileJob: Job? = null

    /** What is typed and the filter chip picked: kept across screen navigation. */
    var query by mutableStateOf("")
    var filter by mutableStateOf(SearchFilter.Top)

    /** Runs the last search again (after an error). */
    fun retry() {
        lastSubmittedNorm = ""
        runSearchInternal(query)
    }

    init {
        _songs.value = Response.Success(emptyList())
        // Warm LikedCache in the background so catalog ranking can personalize liked matches at 0 ms.
        Api.LikedCache.loadOnce()
    }

    fun ensureProfiles(rawQuery: String, activeFilter: SearchFilter) {
        if (activeFilter != SearchFilter.Profiles || rawQuery.isBlank()) {
            profileJob?.cancel()
            if (_profiles.value.isNotEmpty()) _profiles.value = emptyList()
            return
        }
        val trimmed = rawQuery.trim()
        val norm = trimmed.lowercase()
        RecentProfiles.get(norm)?.let { cached ->
            profileJob?.cancel()
            _profiles.value = cached
            return
        }
        profileJob?.cancel()
        profileJob = viewModelScope.launch(Dispatchers.IO) {
            delay(140)
            val items = runCatching {
                MyspotiRuntime.api.search.users(trimmed, limit = 30).items
            }.getOrDefault(emptyList())
                .distinctBy { it.uri.ifBlank { it.title } }
            RecentProfiles.put(norm, items)
            if (query.trim().lowercase() == norm) {
                _profiles.value = items
            }
        }
    }

    /**
     * Resolves a ready snapshot for Compose UI: O(1) when precomputed off-main-thread by this
     * ViewModel, falling back smoothly only if test code pokes `_results` directly.
     */
    fun resolveSnapshot(resultsResponse: Response<SearchResults>): RankedSearchSnapshot {
        val snap = _rankedState.value
        val activeQuery = query
        if (snap.query == activeQuery) {
            if (resultsResponse is Response.Loading && snap.hasInstantPreview) return snap
            if (resultsResponse is Response.Success && snap.rawCatalog === resultsResponse.data) return snap
        }
        val catalogData = (resultsResponse as? Response.Success)?.data ?: SearchResults()
        if (activeQuery.isBlank() && catalogData == SearchResults()) return RankedSearchSnapshot.EMPTY
        val ranked = SearchRanker.rank(activeQuery, catalogData)
        return RankedSearchSnapshot(
            query = activeQuery,
            rawCatalog = catalogData,
            effective = catalogData,
            ranked = ranked,
            hasInstantPreview = false,
        )
    }

    fun effectiveResults(catalogData: SearchResults): SearchResults = catalogData

    fun updateQueue(songs: List<SongsModel>) = currentSongState.updateQueue(songs)

    /**
     * Start playback of a single search result as a *radio*, the way Spotify does:
     * the queue becomes just this track, then Spotify-recommended tracks (seeded from
     * it) are appended as they load.
     */
    fun startRadioFromSong(song: SongsModel) {
        currentSongState.updateQueue(listOf(song))
        val seed = song.spotifyTrackId
        if (seed.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val recs = repository.provideRecommendations(listOf(seed))
            val current = currentSongState.queue.value
            if (current.size == 1 && current.first().id == song.id) {
                val fresh = recs.filter { it.id != song.id }
                if (fresh.isNotEmpty()) currentSongState.updateQueue(current + fresh)
            }
        }
    }

    /**
     * Plays a tapped track from Search:
     * - When the search is for an artist and [song] is by that artist, preserves that artist's
     *   song order in the queue (or shuffles the artist's liked songs when shuffle is active).
     * - Otherwise starts a clean radio from the selected track.
     */
    fun playFromSearch(
        song: SongsModel,
        searchQuery: String,
        results: SearchResults,
        context: android.content.Context,
    ) {
        val matchedArtist = SearchRanker.matchedArtistForSong(searchQuery, results, song)
        if (matchedArtist != null) {
            val normArtist = matchedArtist.lowercase().trim()
            val artistSongs = results.songs.filter {
                it.singer.lowercase().contains(normArtist) || it.id == song.id
            }.distinctBy { it.spotifyTrackId.ifBlank { it.url } }
            if (artistSongs.size >= 2) {
                currentSongState.updateQueue(artistSongs)
                val artistUri = results.artists.firstOrNull {
                    it.name.equals(matchedArtist, ignoreCase = true)
                }?.id?.takeIf { it.isNotBlank() }?.let { "spotify:artist:$it" }
                    ?: song.artistIds.firstOrNull()?.takeIf { it.isNotBlank() }?.let { "spotify:artist:$it" }
                    ?: ""
                com.music.spotui.di.SongPlayer.playArtistSearchSelection(
                    selected = song,
                    artistTracks = artistSongs,
                    artistName = matchedArtist,
                    artistUri = artistUri,
                )
                return
            }
        }
        startRadioFromSong(song)
        com.music.spotui.di.SongPlayer.playSong(song.url, context, songs = listOf(song), alone = true)
    }

    private var localPreviewJob: Job? = null
    private var lastSubmittedNorm = ""

    fun search(query: String) = runSearchInternal(query, immediate = false)

    fun searchNow(query: String) {
        lastSubmittedNorm = ""
        runSearchInternal(query, immediate = true)
    }

    private fun refreshSuggestions(trimmed: String) {
        if (trimmed.isBlank()) {
            suggestionJob?.cancel()
            _suggestions.value = emptyList()
            return
        }
        val norm = trimmed.lowercase()
        RecentSuggestions.get(norm)?.let { cached ->
            suggestionJob?.cancel()
            _suggestions.value = cached
            return
        }
        suggestionJob?.cancel()
        suggestionJob = viewModelScope.launch(Dispatchers.IO) {
            delay(55)
            val got = runCatching { MyspotiRuntime.api.search.suggestions(trimmed, 6) }.getOrDefault(emptyList())
                .filter { !it.equals(trimmed, ignoreCase = true) }
                .distinctBy { it.lowercase() }
            RecentSuggestions.put(norm, got)
            if (query.trim().lowercase() == norm) {
                _suggestions.value = got
            }
        }
    }

    private fun runSearchInternal(query: String, immediate: Boolean = false) {
        this.query = query
        val trimmed = query.trim()
        val norm = trimmed.lowercase()
        if (norm.isBlank()) {
            searchJob?.cancel()
            localPreviewJob?.cancel()
            suggestionJob?.cancel()
            profileJob?.cancel()
            lastSubmittedNorm = ""
            _rankedState.value = RankedSearchSnapshot.EMPTY
            _results.value = Response.Success(SearchResults())
            _songs.value = Response.Success(emptyList())
            _suggestions.value = emptyList()
            _profiles.value = emptyList()
            return
        }

        refreshSuggestions(trimmed)

        // Cache hit: zero-delay display using pre-ranked snapshot.
        RecentSearches.get(query)?.let { cached ->
            searchJob?.cancel()
            localPreviewJob?.cancel()
            lastSubmittedNorm = norm
            _rankedState.value = RankedSearchSnapshot(
                query = query,
                rawCatalog = cached.catalog,
                effective = cached.catalog,
                ranked = cached.rankedCatalog,
                hasInstantPreview = true,
            )
            _results.value = Response.Success(cached.catalog)
            _songs.value = Response.Success(cached.catalog.songs)
            return
        }

        if (!immediate && norm == lastSubmittedNorm && searchJob?.isActive == true) return
        searchJob?.cancel()
        localPreviewJob?.cancel()
        lastSubmittedNorm = norm

        // Instant 0 ms cached prefix + local library & offline downloads preview while Spotify catalog loads.
        localPreviewJob = viewModelScope.launch(Dispatchers.Default) {
            val cachedPrefix = RecentSearches.bestPrefixFallback(trimmed)
            val local = runCatching { SearchRanker.searchLocalLibrary(trimmed) }.getOrNull()
            val merged = mergeInstantPreview(cachedPrefix, local) ?: return@launch
            val hasAny = merged.songs.isNotEmpty() || merged.albums.isNotEmpty() ||
                merged.artists.isNotEmpty() || merged.playlists.isNotEmpty()
            if (!hasAny) return@launch
            val rankedLocal = SearchRanker.rank(trimmed, merged)
            if (this@SearchViewModel.query.trim().lowercase() == norm &&
                (_rankedState.value.query.trim().lowercase() != norm || _rankedState.value.hasInstantPreview)
            ) {
                _rankedState.value = RankedSearchSnapshot(
                    query = this@SearchViewModel.query,
                    rawCatalog = merged,
                    effective = merged,
                    ranked = rankedLocal,
                    hasInstantPreview = true,
                )
                _results.value = Response.Success(merged)
                _songs.value = Response.Success(merged.songs)
            }
        }

        searchJob = viewModelScope.launch(Dispatchers.IO) {
            if (!immediate) delay(30) // Ultra-crisp debounce without firing on every keystroke
            var lastCatalog: SearchResults? = null
            var lastRanked: RankedSearchResults? = null
            repository.searchEverything(trimmed).collect { result ->
                when (result) {
                    is Response.Loading -> {
                        val snap = _rankedState.value
                        val hasPreviewForQuery = snap.hasInstantPreview && snap.query.trim().lowercase() == norm
                        if (!hasPreviewForQuery &&
                            (_results.value as? Response.Success)?.data?.let { it != SearchResults() } != true
                        ) {
                            _results.value = result
                            _songs.value = Response.Loading()
                        }
                    }
                    is Response.Success -> {
                        localPreviewJob?.cancel()
                        val catalogData = result.data
                        lastCatalog = catalogData
                        val ranked = withContext(Dispatchers.Default) {
                            SearchRanker.rank(trimmed, catalogData)
                        }
                        lastRanked = ranked
                        if (this@SearchViewModel.query.trim().lowercase() == norm) {
                            _rankedState.value = RankedSearchSnapshot(
                                query = this@SearchViewModel.query,
                                rawCatalog = catalogData,
                                effective = catalogData,
                                ranked = ranked,
                                hasInstantPreview = false,
                            )
                            _results.value = result
                            _songs.value = Response.Success(catalogData.songs)
                        }
                    }
                    is Response.Error -> {
                        val snap = _rankedState.value
                        val hasPreviewForQuery = snap.hasInstantPreview && snap.query.trim().lowercase() == norm
                        if (!hasPreviewForQuery) {
                            val local = withContext(Dispatchers.Default) {
                                runCatching { SearchRanker.searchLocalLibrary(trimmed) }.getOrNull()
                            }
                            val hasLocal = local != null && (
                                local.songs.isNotEmpty() || local.albums.isNotEmpty() ||
                                    local.artists.isNotEmpty() || local.playlists.isNotEmpty()
                                )
                            if (hasLocal && local != null) {
                                val rankedLocal = withContext(Dispatchers.Default) { SearchRanker.rank(trimmed, local) }
                                if (this@SearchViewModel.query.trim().lowercase() == norm) {
                                    _rankedState.value = RankedSearchSnapshot(
                                        query = this@SearchViewModel.query,
                                        rawCatalog = local,
                                        effective = local,
                                        ranked = rankedLocal,
                                        hasInstantPreview = true,
                                    )
                                    _results.value = Response.Success(local)
                                    _songs.value = Response.Success(local.songs)
                                }
                            } else {
                                _results.value = result
                                _songs.value = Response.Error(result.error)
                            }
                        }
                    }
                }
            }
            val finishedCatalog = lastCatalog
            val finishedRanked = lastRanked
            if (finishedCatalog != null && finishedRanked != null) {
                RecentSearches.put(query, finishedCatalog, finishedRanked)
            }
        }
    }

    private fun mergeInstantPreview(cached: SearchResults?, local: SearchResults?): SearchResults? {
        if (cached == null) return local
        if (local == null) return cached
        return SearchResults(
            songs = (local.songs + cached.songs).distinctBy { it.spotifyTrackId.ifBlank { "${it.title}|${it.singer}" } },
            albums = (local.albums + cached.albums).distinctBy { it.spotifyId.ifBlank { "${it.name}|${it.artists}" } },
            artists = (local.artists + cached.artists).distinctBy { it.id.ifBlank { it.name } },
            shows = (local.shows + cached.shows).distinctBy { it.id.ifBlank { it.name } },
            episodes = (local.episodes + cached.episodes).distinctBy { it.spotifyTrackId.ifBlank { it.title } },
            playlists = (local.playlists + cached.playlists).distinctBy { it.spotifyId.ifBlank { it.name } },
            lyricMatches = (local.lyricMatches + cached.lyricMatches),
        )
    }

    private data class CachedSearchBundle(
        val atMs: Long,
        val catalog: SearchResults,
        val rankedCatalog: RankedSearchResults,
    )

    /** The last searches by their text + pre-ranked result, shared across instances. */
    private object RecentSearches {
        private const val KEEP = 24
        private const val FRESH_MS = 3 * 60_000L
        private val map = object : LinkedHashMap<String, CachedSearchBundle>(28, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedSearchBundle>) = size > KEEP
        }

        @Synchronized fun get(query: String): CachedSearchBundle? =
            map[key(query)]?.takeIf { System.currentTimeMillis() - it.atMs < FRESH_MS }

        @Synchronized fun bestPrefixFallback(query: String): SearchResults? {
            val q = key(query)
            if (q.length < 2) return null
            val now = System.currentTimeMillis()
            val best = map.entries
                .asSequence()
                .filter { now - it.value.atMs < FRESH_MS && q.startsWith(it.key) && it.key.length >= 2 }
                .maxByOrNull { it.key.length }
                ?.value?.catalog ?: return null
            val tokens = q.split(' ').filter { it.isNotBlank() }
            fun matches(vararg fields: String): Boolean {
                val hay = fields.joinToString(" ").lowercase()
                return tokens.all { hay.contains(it) }
            }
            return SearchResults(
                songs = best.songs.filter { matches(it.title, it.singer, it.album) },
                albums = best.albums.filter { matches(it.name, it.artists) },
                artists = best.artists.filter { matches(it.name) },
                shows = best.shows.filter { matches(it.name, it.publisher) },
                episodes = best.episodes.filter { matches(it.title, it.singer) },
                playlists = best.playlists.filter { matches(it.name, it.subtitle) },
                lyricMatches = best.lyricMatches.filter { matches(it.song.title, it.song.singer, it.snippet) },
            )
        }

        @Synchronized fun put(query: String, results: SearchResults, ranked: RankedSearchResults) {
            if (results != SearchResults()) map[key(query)] = CachedSearchBundle(System.currentTimeMillis(), results, ranked)
        }

        private fun key(query: String) = query.trim().lowercase()
    }

    private object RecentSuggestions {
        private const val KEEP = 40
        private const val FRESH_MS = 3 * 60_000L
        private val map = object : LinkedHashMap<String, Pair<Long, List<String>>>(44, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<String>>>) = size > KEEP
        }

        @Synchronized fun get(normQuery: String): List<String>? =
            map[normQuery]?.takeIf { System.currentTimeMillis() - it.first < FRESH_MS }?.second

        @Synchronized fun put(normQuery: String, items: List<String>) {
            map[normQuery] = System.currentTimeMillis() to items
        }
    }

    private object RecentProfiles {
        private const val KEEP = 24
        private const val FRESH_MS = 2 * 60_000L
        private val map = object : LinkedHashMap<String, Pair<Long, List<MediaCard>>>(28, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<MediaCard>>>) = size > KEEP
        }

        @Synchronized fun get(normQuery: String): List<MediaCard>? =
            map[normQuery]?.takeIf { System.currentTimeMillis() - it.first < FRESH_MS }?.second

        @Synchronized fun put(normQuery: String, items: List<MediaCard>) {
            map[normQuery] = System.currentTimeMillis() to items
        }
    }
}
