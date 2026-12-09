package com.music.spotui.ui.viewmodel

import com.music.spotui.di.Graph
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.SearchResults
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.CurrentSongState
import com.music.spotui.ui.repository.AppRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class SearchViewModel constructor(private val repository: AppRepository = Graph.repository, private val currentSongState: CurrentSongState = Graph.currentSongState) : ViewModel() {

    private val _songs : MutableStateFlow<Response<List<SongsModel>>> = MutableStateFlow(Response.Loading())
    val songs : StateFlow<Response<List<SongsModel>>> = _songs

    private val _results : MutableStateFlow<Response<SearchResults>> = MutableStateFlow(Response.Success(SearchResults()))
    val results : StateFlow<Response<SearchResults>> = _results

    val likeState = currentSongState.likeState

    val currentSongId: State<Int> get() = currentSongState.songId


    fun updateLikeState(likeState : Boolean){
        currentSongState.updateLikeState(likeState)
    }

    private var searchJob: Job? = null

    /** What is typed and the chip picked: kept here so they are still there back from a result. */
    var query by androidx.compose.runtime.mutableStateOf("")
    var filter by androidx.compose.runtime.mutableStateOf(com.music.spotui.ui.screens.SearchFilter.Top)

    /** Runs the last search again (after an error). */
    fun retry() = search(query)

    init {
        // Start empty — results come from live searches, not the rate-limited
        // personalized top-tracks feed (which returned 429 and blanked the screen).
        _songs.value = Response.Success(emptyList())
    }

    fun updateQueue(songs: List<SongsModel>) = currentSongState.updateQueue(songs)

    /**
     * Start playback of a single search result as a *radio*, the way Spotify does:
     * the queue becomes just this track, then Spotify-recommended tracks (seeded from
     * it) are appended as they load — instead of queuing the rest of the search list
     * (which made playback "just go down the search results"). The append is skipped
     * if the user has since started something else.
     */
    fun startRadioFromSong(song: SongsModel) {
        currentSongState.updateQueue(listOf(song))
        val seed = song.spotifyTrackId
        if (seed.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val recs = repository.provideRecommendations(listOf(seed))
            val current = currentSongState.queue.value
            // Only extend if this radio is still the active queue (user didn't tap away).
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
        val matchedArtist = com.music.spotui.ui.screens.SearchRanker.matchedArtistForSong(searchQuery, results, song)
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

    private var lastSubmittedNorm = ""

    fun search(query: String) {
        this.query = query
        val norm = query.trim().lowercase()
        if (norm.isBlank()) {
            searchJob?.cancel()
            lastSubmittedNorm = ""
            _results.value = Response.Success(SearchResults())
            _songs.value = Response.Success(emptyList())
            return
        }
        // Typed again lately (back to a shorter text, a retyped word): return cached results immediately.
        RecentSearches.get(query)?.let { cached ->
            searchJob?.cancel()
            lastSubmittedNorm = norm
            _results.value = Response.Success(cached)
            _songs.value = Response.Success(cached.songs)
            return
        }
        if (norm == lastSubmittedNorm && searchJob?.isActive == true) return
        searchJob?.cancel()
        lastSubmittedNorm = norm
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(170) // crisp debounce: fast response without firing per keystroke
            var last: SearchResults? = null
            repository.searchEverything(query.trim()).collect { result ->
                // While the next results load, keep the previous results visible without jarring flashes.
                val keep = result is Response.Loading && (_results.value as? Response.Success)?.data?.let { it != SearchResults() } == true
                if (!keep) _results.value = result
                if (result is Response.Success) last = result.data
                // Keep the legacy songs flow in sync for any remaining consumers.
                _songs.value = when (result) {
                    is Response.Success -> Response.Success(result.data.songs)
                    is Response.Error -> Response.Error(result.error)
                    is Response.Loading -> Response.Loading()
                }
            }
            // Only a search that ran to its end (not one cut by the next letter, nor an error) is remembered.
            last?.let { RecentSearches.put(query, it) }
        }
    }

    /** The last searches by their text, for a few minutes; shared by every instance. */
    private object RecentSearches {
        private const val KEEP = 20
        private const val FRESH_MS = 3 * 60_000L
        private val map = object : LinkedHashMap<String, Pair<Long, SearchResults>>(24, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, SearchResults>>) = size > KEEP
        }

        @Synchronized fun get(query: String): SearchResults? =
            map[key(query)]?.takeIf { System.currentTimeMillis() - it.first < FRESH_MS }?.second

        @Synchronized fun put(query: String, results: SearchResults) {
            if (results != SearchResults()) map[key(query)] = System.currentTimeMillis() to results
        }

        private fun key(query: String) = query.trim().lowercase()
    }
}
