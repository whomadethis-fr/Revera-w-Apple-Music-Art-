/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/screens/SearchScreen.kt at edc1e6f.
 * Modified for Myspoti, 2026-10.
 */
package com.music.spotui.ui.immersive.screens

import com.music.spotui.ui.components.cappedPageWidth
import com.music.spotui.ui.immersive.shell.immersiveHazeSource
import com.music.spotui.ui.immersive.shell.immersiveChromeScroll
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import app.myspoti.api.MediaCard
import app.myspoti.engine.R
import app.myspoti.host.android.MyspotiRuntime
import com.music.spotui.data.api.Features
import com.music.spotui.data.api.LyricSearchHit
import com.music.spotui.data.api.LyricsSearch
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.AlbumsModel
import com.music.spotui.data.entity.ArtistsModel
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.data.entity.PodcastModel
import com.music.spotui.data.entity.SearchResults
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.preferences.RecentItem
import com.music.spotui.data.preferences.addRecentItem
import com.music.spotui.data.preferences.clearRecentItems
import com.music.spotui.data.preferences.getRecentItems
import com.music.spotui.data.preferences.removeRecentItem
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.immersive.sheets.ImmersiveSongOptionsSheet
import com.music.spotui.ui.components.launchVoiceSearch
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.components.ImmersiveButton
import com.music.spotui.ui.immersive.components.ImmersiveCover
import com.music.spotui.ui.immersive.components.ImmersiveListRow
import com.music.spotui.ui.immersive.components.ImmersiveMessageState
import com.music.spotui.ui.immersive.components.ImmersiveMoreButton
import com.music.spotui.ui.immersive.components.ImmersivePlayingBars
import com.music.spotui.ui.immersive.components.ImmersiveRowDividerInset
import com.music.spotui.ui.immersive.components.ImmersiveSearchField
import com.music.spotui.ui.immersive.components.ImmersiveSongRow
import com.music.spotui.ui.immersive.components.ImmersiveSongTitle
import com.music.spotui.ui.immersive.components.SectionHeader
import com.music.spotui.ui.immersive.components.immersiveClickable
import com.music.spotui.ui.immersive.components.immersiveSongListSkeleton
import com.music.spotui.ui.immersive.shell.ImmersiveTopBar
import com.music.spotui.ui.immersive.shell.immersiveLargeTitle
import com.music.spotui.ui.navigation.Routes
import com.music.spotui.ui.navigation.TabReselect
import com.music.spotui.ui.navigation.albumRoute
import com.music.spotui.ui.navigation.artistRoute
import com.music.spotui.ui.navigation.categoryRoute
import com.music.spotui.ui.navigation.playlistRoute
import com.music.spotui.ui.navigation.profileRoute
import com.music.spotui.ui.navigation.showRoute
import com.music.spotui.ui.screens.RankedSearchResults
import com.music.spotui.ui.screens.SearchFilter
import com.music.spotui.ui.screens.SearchRanker
import com.music.spotui.ui.screens.TopSearchResult
import com.music.spotui.ui.viewmodel.SearchViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.music.spotui.data.preferences.toRecentItem
import com.music.spotui.data.preferences.toSong

/**
 * Search in the Immersive look: the page's large title over a sticky search field and horizontal
 * filter pills; the category tiles and the recent searches while nothing is typed; with a query,
 * ranked Top Result, songs, bar-for-bar lyric matches, artists, albums, playlists and podcasts.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImmersiveSearchScreen(navController: NavController) {
    val vm: SearchViewModel = viewModel()
    val results by vm.results.collectAsStateWithLifecycle()
    val rankedSnap by vm.rankedState.collectAsStateWithLifecycle()
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val text = vm.query
    val resolved = remember(rankedSnap, results, text) { vm.resolveSnapshot(results) }
    val data = resolved.effective
    val ranked = resolved.ranked
    val loading = results is Response.Loading
    val failed = results is Response.Error
    val context = LocalContext.current
    val filter = vm.filter

    // Recents are the items opened from results, not the typed queries, and show only once the
    // field is focused.
    var searchFocused by remember { mutableStateOf(false) }
    var recents by remember { mutableStateOf(loadRecents(context)) }
    var menuSong by remember { mutableStateOf<SongsModel?>(null) }
    menuSong?.let { sel ->
        ImmersiveSongOptionsSheet(song = sel, navController = navController, context = context, onDismiss = { menuSong = null })
    }
    // A tap on a result puts the keyboard away; the query and the list stay as they are.
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val dismissKeyboard = { keyboard?.hide(); focusManager.clearFocus() }
    val recordRecent: (RecentItem) -> Unit = { item ->
        dismissKeyboard()
        addRecentItem(context, item)
        recents = loadRecents(context)
    }

    // Re-tapping the Search tab focuses the field, selects any existing query so the next
    // keystroke replaces it cleanly (without clearing current results), and scrolls to the top.
    val listState = rememberLazyListState()
    val fieldFocus = remember { FocusRequester() }
    var selectAllToken by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        TabReselect.search.collect {
            selectAllToken++
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                listState.animateScrollToItem(0)
            }
        }
    }

    LaunchedEffect(text, filter) {
        vm.ensureProfiles(text, filter)
    }
    val tiles = rememberBrowseTiles()

    val title = stringResource(R.string.navigationbar_musicappitems_search_title)
    val playSong: (SongsModel) -> Unit = { song ->
        vm.playFromSearch(song, text, data, context)
    }

    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(Immersive.PageFill)) {
        // Wide windows: more browse tiles per row (two on phones), counted in the list's capped width.
        val browseCols = com.music.spotui.ui.components.WindowSize.columnsIn(
            minOf(maxWidth, com.music.spotui.ui.components.WindowSize.MaxPageWidth), 2, 220.dp)
        LazyColumn(
            state = listState,
            flingBehavior = com.music.spotui.ui.immersive.motion.rememberKineticFlingBehavior(),
            contentPadding = PaddingValues(bottom = Immersive.BottomChrome),
            // The field and the results capped at a readable width, centred, on wide windows
            // (they ran 1800 dp long).
            // Padded below the status bar as a whole, so the pinned search field stops under it, not behind the clock.
            modifier = Modifier.fillMaxSize()
                .padding(top = androidx.compose.foundation.layout.WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
                .cappedPageWidth().immersiveHazeSource().immersiveChromeScroll(),
        ) {
            immersiveLargeTitle(title)
            stickyHeader(key = "search:field") {
                Column(Modifier.fillMaxWidth().background(Immersive.Page).padding(top = 4.dp, bottom = 6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = Immersive.Gutter),
                    ) {
                        ImmersiveSearchField(
                            query = text,
                            onQueryChange = { vm.search(it) },
                            onSubmit = { vm.searchNow(text); dismissKeyboard() },
                            focusRequester = fieldFocus,
                            placeholder = stringResource(R.string.search_header_field_hint),
                            selectAllToken = selectAllToken,
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { searchFocused = it.hasFocus },
                        )
                        Spacer(Modifier.width(8.dp))
                        // Voice search: the Google app's own "Search with your voice" for music.
                        ImmersiveVoiceSearchButton(onClick = { launchVoiceSearch(context) })
                    }
                    if (text.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        ImmersiveChipRow {
                            val filters = SearchFilter.entries.filter {
                                it != SearchFilter.Podcasts || Features.PODCASTS
                            }
                            filters.forEach { f ->
                                val on = f == filter
                                ImmersiveChip(stringResource(f.label), selected = on) {
                                    vm.filter = if (on && f != SearchFilter.Top) SearchFilter.Top else f
                                }
                            }
                        }
                    }
                }
            }

            if (text.isBlank()) {
                if (searchFocused && recents.isNotEmpty()) {
                    recentSearches(
                        recents = recents,
                        onOpen = { item -> openRecent(item, navController, vm, context) },
                        onRemove = {
                            removeRecentItem(context, it)
                            recents = loadRecents(context)
                        },
                        onClear = {
                            clearRecentItems(context)
                            recents = emptyList()
                            // The account's own list too, so other devices forget them as well.
                            val runtime = MyspotiRuntime
                            runtime.scope.launch { runCatching { runtime.api.search.clearRecent() } }
                        },
                    )
                } else {
                    item(key = "search:browse-header", contentType = "section_header") { SectionHeader(stringResource(R.string.browse_all)) }
                    items(tiles.chunked(browseCols), key = { row -> "browse:" + row.first().key }, contentType = { "browse_row" }) { row ->
                        BrowseTileRow(row = row, columns = browseCols) { tile ->
                            // A genre opens a catalogue (a page of curated playlists), not a keyword search.
                            if (tile.key == ImmersiveNewReleasesGenre) navController.navigate(Routes.NewReleases.route)
                            else navController.navigate(categoryRoute(tile.key, tile.title))
                        }
                    }
                }
            } else {
                // The completions for what is typed: one tap searches it.
                if (suggestions.isNotEmpty() && filter != SearchFilter.Lyrics) {
                    items(suggestions, key = { term -> "suggest:${term.lowercase()}" }, contentType = { "suggestion" }) { term ->
                        SuggestionRow(term) { vm.searchNow(term); dismissKeyboard() }
                    }
                }
                searchResults(
                    data = data,
                    ranked = ranked,
                    filter = filter,
                    profiles = profiles,
                    text = text,
                    loading = loading,
                    failed = failed,
                    onRetry = { vm.retry() },
                    onPickFilter = { vm.filter = it },
                    currentSongId = vm.currentSongId.value,
                    playing = Graph.currentSongState.playingState.value,
                    onSong = { song -> recordRecent(song.toRecentItem()); playSong(song) },
                    onSongMore = { menuSong = it },
                    onArtist = { artist ->
                        recordRecent(RecentItem(type = "artist", key = artist.id.ifBlank { artist.name }, name = artist.name, image = artist.coverUri))
                        navController.navigate(artistRoute(artist.name, artist.id))
                    },
                    onAlbum = { album ->
                        recordRecent(RecentItem(type = "album", key = album.spotifyId.ifBlank { album.name }, name = album.name, singer = album.artists, image = album.coverUri))
                        navController.navigate(albumRoute(album.name, album.artists, album.spotifyId))
                    },
                    onPlaylist = { playlist ->
                        recordRecent(RecentItem(type = "playlist", key = playlist.spotifyId, name = playlist.name, singer = playlist.subtitle, image = playlist.coverUri))
                        navController.navigate(playlistRoute(playlist.spotifyId, playlist.name))
                    },
                    onShow = { show ->
                        recordRecent(RecentItem(type = "show", key = show.id, name = show.name, singer = show.publisher, image = show.coverUri))
                        navController.navigate(showRoute(show.id, show.name))
                    },
                    onProfile = { card ->
                        dismissKeyboard()
                        navController.navigate(profileRoute(card.uri.substringAfterLast(':'), card.title))
                    },
                )
            }
        }
    }
}

private fun loadRecents(context: Context): List<RecentItem> =
    getRecentItems(context)
        .filter { Features.PODCASTS || it.type != "show" }
        .distinctBy { "${it.type}:${it.key}:${it.name}" }

/** Replays a recent song or opens its album, artist, show or playlist, as the Classic screen does. */
private fun openRecent(item: RecentItem, navController: NavController, vm: SearchViewModel, context: Context) {
    when (item.type) {
        "song" -> item.toSong()?.let { song ->
            vm.startRadioFromSong(song)
            SongPlayer.playSong(song.url, context, songs = listOf(song), alone = true)
        }
        "artist" -> navController.navigate(artistRoute(item.name, item.key.takeIf { it != item.name }.orEmpty()))
        "album" -> navController.navigate(albumRoute(item.name, item.singer, item.key.takeIf { it != item.name }.orEmpty()))
        "show" -> navController.navigate(showRoute(item.key, item.name))
        "playlist" -> navController.navigate(playlistRoute(item.key, item.name))
    }
}

/** The recent searches: a heading with "Clear", then a row per item opened. */
private fun LazyListScope.recentSearches(
    recents: List<RecentItem>,
    onOpen: (RecentItem) -> Unit,
    onRemove: (RecentItem) -> Unit,
    onClear: () -> Unit,
) {
    item(key = "recent:header", contentType = "section_header") {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Immersive.Gutter, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.assisted_curation_search_search_history_title),
                style = Immersive.Title,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.chat_content_picker_clear_recent_searches),
                style = Immersive.Subhead.copy(color = Immersive.Accent, fontWeight = FontWeight.Medium),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClear)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
    items(recents, key = { item -> "recent:${item.type}:${item.key}:${item.name}" }, contentType = { "recent" }) { item ->
        val subtitle = when (item.type) {
            "song" -> stringResource(R.string.assisted_curation_search_song) + " • ${item.singer}"
            "artist" -> stringResource(R.string.artist_subtitle)
            "album" -> stringResource(R.string.album) + " • ${item.singer}"
            "show" -> stringResource(R.string.album_type_podcast) + (if (item.singer.isNotBlank()) " • ${item.singer}" else "")
            "playlist" -> stringResource(R.string.assisted_curation_search_playlist) + (if (item.singer.isNotBlank()) " • ${item.singer}" else "")
            else -> ""
        }
        val row: @Composable () -> Unit = { ImmersiveListRow(
            title = item.name,
            subtitle = subtitle,
            imageUrl = item.image,
            round = item.type == "artist",
            onClick = { onOpen(item) },
            trailing = {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.aligned_curation_first_save_default_row_remove_action_description),
                    tint = Immersive.TextSecondary,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onRemove(item) }
                        .padding(6.dp),
                )
            },
        ) }
        // A recent song slides into the queue like a result does.
        val song = item.toSong()
        if (song != null) ImmersiveSwipeToQueue(song, content = row) else row()
    }
}

/** The mic button beside the search field: opens the device's voice search for music. */
@Composable
private fun ImmersiveVoiceSearchButton(onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(Immersive.Raised, CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Icon(
            Icons.Outlined.Mic,
            contentDescription = stringResource(R.string.voice_search),
            tint = Immersive.Text,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** What the engine would complete the half-typed query to: tap to search it. */
@Composable
private fun SuggestionRow(term: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Immersive.Gutter, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = Immersive.TextSecondary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(text = term, style = Immersive.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A hairline between rows of a section, starting clear of the cover. */
@Composable
private fun RowDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = ImmersiveRowDividerInset)
            .height(0.5.dp)
            .background(Immersive.Separator),
    )
}

/**
 * The results for the typed query: with Top, the top result then a section per kind; with one
 * kind picked, that kind's rows alone. Loading, nothing found and a failure each say what they
 * are (never an empty page).
 */
private fun LazyListScope.searchResults(
    data: SearchResults,
    ranked: RankedSearchResults,
    filter: SearchFilter,
    profiles: List<MediaCard>,
    text: String,
    loading: Boolean,
    failed: Boolean,
    onRetry: () -> Unit,
    onPickFilter: (SearchFilter) -> Unit,
    currentSongId: Int,
    playing: Boolean,
    onSong: (SongsModel) -> Unit,
    onSongMore: (SongsModel) -> Unit,
    onArtist: (ArtistsModel) -> Unit,
    onAlbum: (AlbumsModel) -> Unit,
    onPlaylist: (LibraryEntry) -> Unit,
    onShow: (PodcastModel) -> Unit,
    onProfile: (MediaCard) -> Unit,
) {
    val top = filter == SearchFilter.Top
    val songs = if (top || filter == SearchFilter.Songs) ranked.songs else emptyList()
    val artists = if (top || filter == SearchFilter.Artists) ranked.artists else emptyList()
    val albums = if (top || filter == SearchFilter.Albums) ranked.albums else emptyList()
    val playlists = if (top || filter == SearchFilter.Playlists) ranked.playlists else emptyList()
    val podcasts = Features.PODCASTS && (top || filter == SearchFilter.Podcasts)
    val shows = if (podcasts) data.shows.distinctBy { it.id.ifBlank { it.name } } else emptyList()
    val episodes = if (podcasts) data.episodes.distinctBy { it.url.ifBlank { "${it.id}:${it.title}" } } else emptyList()
    val lyricMatches = if (top || filter == SearchFilter.Songs || filter == SearchFilter.Lyrics) ranked.lyricHits else emptyList()
    val sectioned = top
    val previewLimit = 5

    val emptyForTab = if (filter == SearchFilter.Lyrics) {
        lyricMatches.isEmpty()
    } else {
        songs.isEmpty() && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty() && shows.isEmpty() && episodes.isEmpty() && lyricMatches.isEmpty()
    }
    if (filter != SearchFilter.Profiles && emptyForTab) {
        when {
            loading -> immersiveSongListSkeleton(keyPrefix = "skeleton:search")
            failed -> item(key = "search:failed", contentType = "message") {
                ImmersiveMessageState(
                    message = stringResource(R.string.search_failed),
                    actionLabel = stringResource(R.string.home_retry),
                    onAction = onRetry,
                )
            }
            else -> item(key = "search:empty", contentType = "message") {
                ImmersiveMessageState(stringResource(R.string.assisted_curation_search_empty_view_no_result_title, text.trim()))
            }
        }
        return
    }

    if (filter == SearchFilter.Profiles) {
        items(profiles, key = { "profile:${it.uri.ifBlank { it.title }}" }, contentType = { "profile" }) { card ->
            ImmersiveListRow(
                title = card.title,
                subtitle = stringResource(R.string.recently_played_user_profile),
                imageUrl = card.images.firstOrNull()?.url,
                round = true,
                onClick = { onProfile(card) },
            )
        }
        return
    }

    if (filter == SearchFilter.Lyrics) {
        items(lyricMatches.size, key = { n ->
            val s = lyricMatches[n].song
            "lyric:tab:${s.spotifyTrackId.ifBlank { "${s.title}|${s.singer}" }}"
        }, contentType = { "lyric_match" }) { n ->
            val hit = lyricMatches[n]
            LyricSearchRow(
                hit = hit,
                query = text,
                currentSongId = currentSongId,
                playing = playing,
                onClick = { onSong(hit.song) },
                onMore = { onSongMore(hit.song) },
            )
            if (n < lyricMatches.lastIndex) RowDivider()
        }
        return
    }

    // Intent-ranked Top Result: can be a Bar-for-Bar Lyric Hit, Album/EP, Artist, Song, or Playlist.
    if (top && ranked.topResult != null) {
        item(key = "search:top-result", contentType = "top_result") {
            TopResultCard(
                result = ranked.topResult,
                query = text,
                onSong = onSong,
                onSongMore = onSongMore,
                onAlbum = onAlbum,
                onArtist = onArtist,
                onPlaylist = onPlaylist,
            )
        }
    }
    fun title(res: Int): @Composable () -> String = { stringResource(res) }
    val emitAlbums: LazyListScope.() -> Unit = {
        val shown = if (sectioned) albums.take(previewLimit) else albums
        section(
            id = "albums",
            titled = sectioned,
            title = title(R.string.assisted_curation_search_filter_albums),
            count = shown.size,
            onSeeAll = if (sectioned && albums.size > previewLimit) ({ onPickFilter(SearchFilter.Albums) }) else null,
        ) { range ->
            items(range.count(), key = {
                val a = shown[range.first + it]
                "album:${a.spotifyId.ifBlank { "${a.name}|${a.artists}" }}"
            }, contentType = { "album" }) { n ->
                val album = shown[range.first + n]
                val fallbackKind = stringResource(R.string.album)
                ImmersiveListRow(
                    title = album.name,
                    subtitle = SearchRanker.albumMetaLine(album, fallbackKind),
                    imageUrl = album.coverUri,
                    round = false,
                    onClick = { onAlbum(album) },
                )
                if (n < range.count() - 1) RowDivider()
            }
        }
    }
    val emitSongs: LazyListScope.() -> Unit = {
        val shown = if (sectioned) songs.take(previewLimit) else songs
        section(
            id = "songs",
            titled = sectioned,
            title = title(R.string.assisted_curation_search_filter_songs),
            count = shown.size,
            onSeeAll = if (sectioned && songs.size > previewLimit) ({ onPickFilter(SearchFilter.Songs) }) else null,
        ) { range ->
            items(range.count(), key = {
                val s = shown[range.first + it]
                "song:${s.spotifyTrackId.ifBlank { s.url.ifBlank { "${s.title}|${s.singer}" } }}"
            }, contentType = { "song" }) { n ->
                val song = shown[range.first + n]
                SongResultRow(song, ranked.isSaved(song), currentSongId, playing, onClick = { onSong(song) }, onMore = { onSongMore(song) })
                if (n < range.count() - 1) RowDivider()
            }
        }
    }
    val emitArtists: LazyListScope.() -> Unit = {
        val shown = if (sectioned) artists.take(previewLimit) else artists
        section(
            id = "artists",
            titled = sectioned,
            title = title(R.string.assisted_curation_search_filter_artists),
            count = shown.size,
            onSeeAll = if (sectioned && artists.size > previewLimit) ({ onPickFilter(SearchFilter.Artists) }) else null,
        ) { range ->
            items(range.count(), key = {
                val ar = shown[range.first + it]
                "artist:${ar.id.ifBlank { ar.name }}"
            }, contentType = { "artist" }) { n ->
                val artist = shown[range.first + n]
                ImmersiveListRow(
                    title = artist.name,
                    subtitle = stringResource(R.string.artist_subtitle),
                    imageUrl = artist.coverUri,
                    round = true,
                    onClick = { onArtist(artist) },
                )
                if (n < range.count() - 1) RowDivider()
            }
        }
    }
    val emitLyrics: LazyListScope.() -> Unit = {
        if (lyricMatches.isNotEmpty()) {
            val previewCap = if (sectioned) 3 else lyricMatches.size
            val shown = lyricMatches.take(previewCap)
            section(
                id = "lyrics",
                titled = sectioned,
                title = title(R.string.search_filter_lyrics),
                count = shown.size,
                onSeeAll = if (sectioned && lyricMatches.size > previewCap) ({ onPickFilter(SearchFilter.Lyrics) }) else null,
            ) { range ->
                items(range.count(), key = {
                    val s = shown[range.first + it].song
                    "lyric:${s.spotifyTrackId.ifBlank { "${s.title}|${s.singer}" }}"
                }, contentType = { "lyric_match" }) { n ->
                    val hit = shown[range.first + n]
                    LyricSearchRow(
                        hit = hit,
                        query = text,
                        currentSongId = currentSongId,
                        playing = playing,
                        onClick = { onSong(hit.song) },
                        onMore = { onSongMore(hit.song) },
                    )
                    if (n < range.count() - 1) RowDivider()
                }
            }
        }
    }

    when {
        ranked.promoteLyricsFirst -> {
            emitLyrics()
            emitSongs()
            emitAlbums()
            emitArtists()
        }
        ranked.promoteAlbumsFirst -> {
            emitAlbums()
            emitSongs()
            emitLyrics()
            emitArtists()
        }
        else -> {
            emitSongs()
            emitLyrics()
            emitAlbums()
            emitArtists()
        }
    }

    val shownPlaylists = if (sectioned) playlists.take(previewLimit) else playlists
    section(
        id = "playlists",
        titled = sectioned,
        title = title(R.string.assisted_curation_search_filter_playlists),
        count = shownPlaylists.size,
        onSeeAll = if (sectioned && playlists.size > previewLimit) ({ onPickFilter(SearchFilter.Playlists) }) else null,
    ) { range ->
        items(range.count(), key = {
            val p = shownPlaylists[range.first + it]
            "playlist:${p.spotifyId.ifBlank { p.uri.ifBlank { "${p.name}|${p.subtitle}" } }}"
        }, contentType = { "playlist" }) { n ->
            val playlist = shownPlaylists[range.first + n]
            ImmersiveListRow(
                title = playlist.name,
                subtitle = stringResource(R.string.assisted_curation_search_playlist) +
                    (if (playlist.subtitle.isNotBlank()) " · ${playlist.subtitle}" else ""),
                imageUrl = playlist.coverUri,
                round = false,
                onClick = { onPlaylist(playlist) },
            )
            if (n < range.count() - 1) RowDivider()
        }
    }
    // Podcasts: shows (open their page) then individual episodes (play).
    section("shows", sectioned, title(R.string.assisted_curation_search_filter_podcasts), shows.size) { range ->
        items(range.count(), key = {
            val sh = shows[range.first + it]
            "show:${sh.id.ifBlank { sh.name }}"
        }, contentType = { "show" }) { n ->
            val show = shows[range.first + n]
            ImmersiveListRow(
                title = show.name,
                subtitle = stringResource(R.string.album_type_podcast) + (if (show.publisher.isNotBlank()) " · ${show.publisher}" else ""),
                imageUrl = show.coverUri,
                round = false,
                onClick = { onShow(show) },
            )
            if (n < range.count() - 1) RowDivider()
        }
    }
    section("episodes", sectioned, title(R.string.assisted_curation_search_filter_episodes), episodes.size) { range ->
        items(range.count(), key = {
            val ep = episodes[range.first + it]
            "episode:${ep.url.ifBlank { "${ep.id}:${ep.title}" }}"
        }, contentType = { "episode" }) { n ->
            val ep = episodes[range.first + n]
            SongResultRow(ep, ranked.isSaved(ep), currentSongId, playing, onClick = { onSong(ep) }, onMore = { onSongMore(ep) })
            if (n < range.count() - 1) RowDivider()
        }
    }
    // What extensions add for this search (search.provide), under Spotify's results.
    if (filter != SearchFilter.Profiles && text.isNotBlank()) item(key = "search:extensions", contentType = "extensions") {
        com.music.spotui.extensions.ExtensionBlocks(
            app.myspoti.extensions.Hook.SEARCH, app.myspoti.extensions.Surface.SEARCH,
            kotlinx.serialization.json.buildJsonObject { put("query", kotlinx.serialization.json.JsonPrimitive(text.trim())) }.toString(),
            delayMs = 400,
        )
    }
}

/** A section's heading (when the page is sectioned) with optional "See all" and its rows. */
private fun LazyListScope.section(
    id: String,
    titled: Boolean,
    title: @Composable () -> String,
    count: Int,
    onSeeAll: (() -> Unit)? = null,
    rows: LazyListScope.(IntRange) -> Unit,
) {
    if (count == 0) return
    if (titled) item(key = "section:$id", contentType = "section_header") {
        if (onSeeAll != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Immersive.Gutter, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = title(), style = Immersive.Title, modifier = Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.search_see_all),
                    style = Immersive.Subhead.copy(color = Immersive.Accent, fontWeight = FontWeight.Medium),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onSeeAll)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        } else {
            SectionHeader(title())
        }
    }
    rows(0 until count)
}

/** A song hit: the shared song row with Library star indicator & swipe-to-queue. */
@Composable
private fun SongResultRow(
    song: SongsModel,
    inLibrary: Boolean,
    currentSongId: Int,
    playing: Boolean,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val current = song.id == currentSongId
    ImmersiveSwipeToQueue(song) {
        ImmersiveSongRow(
            song = song,
            playing = current && playing,
            current = current,
            liked = inLibrary,
            onClick = onClick,
            onMore = onMore,
            modifier = Modifier.background(Immersive.Page),
            showAlbum = true,
        )
    }
}

/**
 * Lyric search row modeled after Screenshot 1: album cover, title + Explicit E badge, artist, and a
 * 2-line bar-for-bar lyric snippet with the matched phrase bolded.
 */
@Composable
private fun LyricSearchRow(
    hit: LyricSearchHit,
    query: String,
    currentSongId: Int,
    playing: Boolean,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val song = hit.song
    val current = song.id == currentSongId
    val isPlayingHere = current && playing
    val highlighted = remember(hit.snippet, query, Immersive.Text, Immersive.TextSecondary) {
        buildHighlightedLyricSnippet(
            snippet = hit.snippet,
            query = query,
            highlightColor = Immersive.Text,
            baseColor = Immersive.TextSecondary,
        )
    }
    ImmersiveSwipeToQueue(song) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Immersive.Page)
                .immersiveClickable(onClick = onClick, onLongClick = onMore)
                .padding(horizontal = Immersive.Gutter, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(52.dp)) {
                ImmersiveCover(song.coverUri, Modifier.matchParentSize(), Immersive.CoverSmall, decodeSize = 52.dp)
                if (isPlayingHere) ImmersivePlayingBars(Modifier.align(Alignment.Center))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                ImmersiveSongTitle(
                    title = song.title,
                    explicit = song.explicit,
                    style = Immersive.Body.copy(fontWeight = FontWeight.Medium),
                    color = if (current) Immersive.Accent else Immersive.Text,
                )
                if (song.singer.isNotBlank()) {
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = song.singer,
                        style = Immersive.Subhead.copy(color = Immersive.TextSecondary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (hit.snippet.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = highlighted,
                        style = Immersive.Subhead.copy(fontSize = 13.5.sp, lineHeight = 18.sp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (hit.isLibrary) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = stringResource(R.string.search_in_library),
                    tint = Immersive.Accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            ImmersiveMoreButton(onClick = onMore, tint = Immersive.TextSecondary)
        }
    }
}

private data class WordSpan(val start: Int, val end: Int, val canon: String)

private val WORD_SPAN_RE = Regex("[A-Za-z0-9'\\u2019]+")

private fun buildHighlightedLyricSnippet(
    snippet: String,
    query: String,
    highlightColor: Color,
    baseColor: Color,
): AnnotatedString {
    val cleanSnippet = snippet.trim()
    val qWords = LyricsSearch.canonicalWords(query)
    if (cleanSnippet.isBlank() || qWords.isEmpty()) {
        return AnnotatedString(cleanSnippet)
    }
    val spans = WORD_SPAN_RE.findAll(cleanSnippet).mapNotNull { m ->
        val c = LyricsSearch.canonicalWords(m.value).firstOrNull() ?: return@mapNotNull null
        WordSpan(m.range.first, m.range.last + 1, c)
    }.toList()
    if (spans.isEmpty()) return AnnotatedString(cleanSnippet)

    // Find the longest contiguous phrase match in the snippet (bar-for-bar highlight).
    var bestStart = -1
    var bestLen = 0
    for (si in spans.indices) {
        for (qi in qWords.indices) {
            if (spans[si].canon != qWords[qi]) continue
            var len = 0
            while (si + len < spans.size && qi + len < qWords.size && spans[si + len].canon == qWords[qi + len]) {
                len++
            }
            if (len > bestLen) {
                bestLen = len
                bestStart = si
            }
        }
    }

    val highlightRanges = ArrayList<IntRange>()
    if (bestStart >= 0 && bestLen >= minOf(2, qWords.size)) {
        highlightRanges += spans[bestStart].start until spans[bestStart + bestLen - 1].end
    } else {
        val meaningful = qWords.filter { it.length >= 3 }.toHashSet()
        for (s in spans) {
            if (s.canon in meaningful) {
                highlightRanges += s.start until s.end
            }
        }
    }

    if (highlightRanges.isEmpty()) {
        return buildAnnotatedString {
            withStyle(SpanStyle(color = baseColor)) { append(cleanSnippet) }
        }
    }

    return buildAnnotatedString {
        var cursor = 0
        for (r in highlightRanges) {
            if (r.first > cursor) {
                withStyle(SpanStyle(color = baseColor)) {
                    append(cleanSnippet.substring(cursor, r.first))
                }
            }
            val safeEnd = (r.last + 1).coerceAtMost(cleanSnippet.length)
            withStyle(SpanStyle(color = highlightColor, fontWeight = FontWeight.SemiBold)) {
                append(cleanSnippet.substring(r.first, safeEnd))
            }
            cursor = safeEnd
        }
        if (cursor < cleanSnippet.length) {
            withStyle(SpanStyle(color = baseColor)) {
                append(cleanSnippet.substring(cursor))
            }
        }
    }
}

/**
 * Promoted Top Result card supporting Bar-for-Bar Lyric Hits, Albums/EPs, Artists, Songs, and
 * Playlists with Apple Music artwork prominence and clear metadata.
 */
@Composable
private fun TopResultCard(
    result: TopSearchResult,
    query: String,
    onSong: (SongsModel) -> Unit,
    onSongMore: (SongsModel) -> Unit,
    onAlbum: (AlbumsModel) -> Unit,
    onArtist: (ArtistsModel) -> Unit,
    onPlaylist: (LibraryEntry) -> Unit,
) {
    val albumFallback = stringResource(R.string.album)
    val coverUrl = when (result) {
        is TopSearchResult.Album -> result.album.coverUri
        is TopSearchResult.Artist -> result.artist.coverUri
        is TopSearchResult.Song -> result.song.coverUri
        is TopSearchResult.Playlist -> result.playlist.coverUri
        is TopSearchResult.LyricHit -> result.hit.song.coverUri
    }
    val heading = when (result) {
        is TopSearchResult.Album -> result.album.name
        is TopSearchResult.Artist -> result.artist.name
        is TopSearchResult.Song -> result.song.title
        is TopSearchResult.Playlist -> result.playlist.name
        is TopSearchResult.LyricHit -> result.hit.song.title
    }
    val songForAction = when (result) {
        is TopSearchResult.Song -> result.song
        is TopSearchResult.LyricHit -> result.hit.song
        else -> null
    }
    val subtitle = when (result) {
        is TopSearchResult.Album ->
            SearchRanker.albumMetaLine(result.album, albumFallback)
        is TopSearchResult.Artist -> stringResource(R.string.artist_subtitle)
        is TopSearchResult.Song ->
            stringResource(R.string.assisted_curation_search_song) + " · ${result.song.singer}"
        is TopSearchResult.Playlist ->
            stringResource(R.string.assisted_curation_search_playlist) +
                (if (result.playlist.subtitle.isNotBlank()) " · ${result.playlist.subtitle}" else "")
        is TopSearchResult.LyricHit ->
            stringResource(R.string.search_filter_lyrics) + " · ${result.hit.song.singer}"
    }
    val isArtist = result is TopSearchResult.Artist
    val onOpen: () -> Unit = {
        when (result) {
            is TopSearchResult.Album -> onAlbum(result.album)
            is TopSearchResult.Artist -> onArtist(result.artist)
            is TopSearchResult.Song -> onSong(result.song)
            is TopSearchResult.Playlist -> onPlaylist(result.playlist)
            is TopSearchResult.LyricHit -> onSong(result.hit.song)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Immersive.Gutter)
            .padding(top = 18.dp, bottom = 8.dp),
    ) {
        Text(text = stringResource(R.string.immersive_screens_top_result), style = Immersive.Title)
        Spacer(Modifier.height(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Immersive.Raised.copy(alpha = 0.72f))
                .immersiveClickable(
                    onClick = onOpen,
                    onLongClick = songForAction?.let { s -> { onSongMore(s) } },
                )
                .padding(12.dp),
        ) {
            ImmersiveCover(
                url = coverUrl,
                modifier = Modifier.size(80.dp),
                shape = if (isArtist) CircleShape else Immersive.CoverMedium,
                decodeSize = 80.dp,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                if (songForAction != null) {
                    ImmersiveSongTitle(
                        title = heading,
                        explicit = songForAction.explicit,
                        style = Immersive.Headline,
                        color = Immersive.Text,
                    )
                } else {
                    Text(text = heading, style = Immersive.Headline, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(4.dp))
                Text(text = subtitle, style = Immersive.Subhead, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (result is TopSearchResult.LyricHit && result.hit.snippet.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    val highlighted = remember(result.hit.snippet, query, Immersive.Text, Immersive.TextSecondary) {
                        buildHighlightedLyricSnippet(
                            snippet = result.hit.snippet,
                            query = query,
                            highlightColor = Immersive.Text,
                            baseColor = Immersive.TextSecondary,
                        )
                    }
                    Text(
                        text = highlighted,
                        style = Immersive.Subhead.copy(fontSize = 13.sp, lineHeight = 17.sp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (songForAction != null) {
                ImmersiveMoreButton(onClick = { onSongMore(songForAction) }, tint = Immersive.Text, iconSize = 24.dp)
            }
        }
        if (songForAction != null) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ImmersiveButton(
                    text = stringResource(R.string.immersive_shell_play),
                    onClick = { onSong(songForAction) },
                    icon = Icons.Rounded.PlayArrow,
                )
            }
        }
    }
}
