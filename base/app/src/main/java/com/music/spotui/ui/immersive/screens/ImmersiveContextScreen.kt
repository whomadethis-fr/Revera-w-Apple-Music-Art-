/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/ui/screens/DetailScreen.kt at edc1e6f. Modified for Myspoti, 2026-10.
 */
package com.music.spotui.ui.immersive.screens

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.drop
import com.music.spotui.ui.immersive.shell.immersiveGlassSurface
import com.music.spotui.ui.immersive.sheets.ImmersiveAlertDialog
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.ArrowCircleDown
import com.music.spotui.ui.components.OptionRow
import com.music.spotui.ui.immersive.components.ImmersiveRowColors
import com.music.spotui.ui.immersive.components.LocalImmersiveRowColors
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.foundation.lazy.itemsIndexed
import com.music.spotui.ui.immersive.motion.immersiveItemPlacement
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import app.myspoti.engine.R
import app.myspoti.host.android.MyspotiRuntime
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.ContextPageModel
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.local.LocalPlaylists
import com.music.spotui.data.offline.OfflineCollections
import com.music.spotui.data.offline.OfflineStatus
import com.music.spotui.data.offline.OfflineStore
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.DownloadAsk
import com.music.spotui.ui.components.FastScrollbar
import com.music.spotui.ui.components.matchesFind
import com.music.spotui.ui.components.withRowKeys
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.components.ImmersiveCover
import com.music.spotui.ui.immersive.components.ImmersiveExplicitBadge
import com.music.spotui.ui.immersive.components.ImmersiveListRow
import com.music.spotui.ui.immersive.components.ImmersiveMessageState
import com.music.spotui.ui.immersive.components.ImmersiveRowDividerInset
import com.music.spotui.ui.immersive.components.ImmersiveSearchField
import com.music.spotui.ui.immersive.components.ImmersiveShelf
import com.music.spotui.ui.immersive.components.ImmersiveShelfCard
import com.music.spotui.ui.immersive.components.ImmersiveShimmerBox
import com.music.spotui.ui.immersive.components.ImmersiveSongRow
import com.music.spotui.ui.immersive.components.SectionHeader
import com.music.spotui.ui.immersive.components.immersiveClickable
import com.music.spotui.ui.immersive.components.immersiveDetailSkeleton
import com.music.spotui.ui.immersive.shell.ImmersiveBarAction
import com.music.spotui.ui.immersive.shell.ImmersiveTopBar
import com.music.spotui.ui.immersive.shell.immersiveHazeSource
import com.music.spotui.ui.immersive.shell.immersiveChromeScroll
import com.music.spotui.ui.immersive.shell.immersiveTopContentPadding
import com.music.spotui.ui.navigation.albumRoute
import com.music.spotui.ui.navigation.artistRoute
import com.music.spotui.ui.navigation.profileRoute
import com.music.spotui.ui.screens.ContextViewModel
import com.music.spotui.ui.screens.PlaylistReorder
import com.music.spotui.ui.screens.SmartShuffle
import com.music.spotui.ui.screens.movableRow
import com.music.spotui.ui.screens.rememberPlaylistDrag
import com.music.spotui.ui.screens.TrackOrder
import com.music.spotui.ui.screens.TrackSort
import com.music.spotui.ui.viewmodel.PlayerViewModel
import kotlinx.coroutines.launch

/** The framed sleeve on a release page, as a fraction of the page width. */
private const val SLEEVE_FRACTION = 0.76f

/** ...and of its height, so a landscape window still shows the title under it. */
private const val SLEEVE_MAX_HEIGHT = 0.5f

/** ...on a large window (see albumSleeve). */
private const val SLEEVE_MAX_HEIGHT_LARGE = 0.4f
private val SLEEVE_MAX_LARGE = 400.dp

private val SleeveShape = RoundedCornerShape(12.dp)
private val SleeveShadow = 18.dp

/** The inset the header text shares. */
private val HeaderGutter = Immersive.Gutter + 8.dp

/** Where the divider of a numbered row starts: clear of the track number. */
private val NumberedDividerInset = Immersive.Gutter + 24.dp + Immersive.Gutter

/** Where the find field sits once open: right under the header, which is item zero. */
private const val FIND_ITEM_INDEX = 1

/**
 * Album / playlist / Liked Songs page of the Immersive look, laid out as BitChord's: the whole
 * page in a deep shade of the cover's colour, a large centred sleeve, the title, owner and meta
 * line, Shuffle / Play / Save, "About" and the track list. Search, sort and the menu (download,
 * share, smart shuffle, move) are in the top bar. The data and every action are the Classic
 * page's (same [ContextViewModel]).
 *
 * @param type "album", "playlist", "liked" or "liked-artist", as for the Classic page.
 */
@Composable
fun ImmersiveContextScreen(navController: NavController, type: String, id: String) {
    val vm: ContextViewModel = viewModel(key = "$type:$id")
    // During composition, so a cached page is there for the very first frame.
    remember(type, id) { vm.load(type, id) }
    val resp by vm.page.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize().background(Immersive.PageFill)) {
        val sleeve = albumSleeve(maxWidth, maxHeight, com.music.spotui.ui.components.windowSize().large)
        com.music.spotui.ui.immersive.components.ImmersiveResponseHandoff(
            response = resp,
            label = "contextPageHandoff",
            loading = { ContextLoading(navController, sleeve) },
            error = { err ->
                Box(Modifier.fillMaxSize()) {
                    ImmersiveMessageState(
                        message = err,
                        actionLabel = stringResource(R.string.retry_button),
                        onAction = { vm.reload() },
                        modifier = Modifier.padding(top = immersiveTopContentPadding()),
                    )
                    ImmersiveTopBar(title = "", collapse = { 0f }, onBack = { navController.navigateUp() })
                }
            },
            success = { data ->
                ImmersiveContextContent(navController, vm, data, sleeve)
            },
        )
    }
}

/**
 * The sleeve's side on a page of this size. On a [large] window at most 40 % of the height and
 * [SLEEVE_MAX_LARGE]: at half the height (400-540 dp) the header filled the whole first screen.
 */
internal fun albumSleeve(maxWidth: Dp, maxHeight: Dp, large: Boolean = false): Dp =
    if (large) minOf(maxWidth * SLEEVE_FRACTION, maxHeight * SLEEVE_MAX_HEIGHT_LARGE, SLEEVE_MAX_LARGE)
    else (maxWidth * SLEEVE_FRACTION).coerceAtMost(maxHeight * SLEEVE_MAX_HEIGHT)

/** Nothing is known of the page yet: the sleeve and the track list stand as shimmer. */
@Composable
internal fun ContextLoading(navController: NavController, sleeve: Dp) {
    val listState = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            userScrollEnabled = false,
            contentPadding = PaddingValues(top = immersiveTopContentPadding(), bottom = Immersive.BottomChrome),
            modifier = Modifier.fillMaxSize().immersiveHazeSource(),
        ) {
            item(key = "skeleton:context:header", contentType = "skeleton_header") {
                Column(Modifier.fillMaxWidth().padding(bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    ImmersiveShimmerBox(Modifier.size(sleeve), SleeveShape)
                    Spacer(Modifier.height(20.dp))
                    ImmersiveShimmerBox(Modifier.fillMaxWidth(0.55f).height(26.dp), RoundedCornerShape(6.dp))
                    Spacer(Modifier.height(10.dp))
                    ImmersiveShimmerBox(Modifier.fillMaxWidth(0.35f).height(16.dp), RoundedCornerShape(6.dp))
                }
            }
            immersiveDetailSkeleton(isArtist = false)
        }
        ImmersiveTopBar(title = "", listState = listState, onBack = { navController.navigateUp() })
    }
}

@Composable
private fun ImmersiveContextContent(navController: NavController, vm: ContextViewModel, p: ContextPageModel, sleeve: Dp) {
    val context = LocalContext.current
    val playerVm: PlayerViewModel = viewModel()
    val currentSongId = playerVm.currentSongId.value
    val playing = playerVm.currentSongPlayingState.value
    val shuffle = playerVm.shuffleState.value
    val np by SongPlayer.nowPlaying
    val isLiked = p.type == "liked" || p.type == "liked-artist"
    val isThisContext = SongPlayer.isPlayingContext(p.uri) || (isLiked && np.contextUri.contains(":collection"))
    val contextSaved by vm.contextSaved
    val savedTracks by vm.savedUris
    val smart = SmartShuffle.on.value == p.uri
    val tapper = rememberTrackTapper()

    // The page's colours, all from the cover (Liked Songs: from its drawn sleeve).
    val rawPal = rememberDetailPalette(
        imageUrl = com.music.spotui.ui.components.spotifyImageUrl(p.coverUri) ?: p.coverUri,
        fixed = if (isLiked) DetailSeed(LikedTint, LikedAccent) else null,
    )
    val isLight = Immersive.isLight
    val pal = remember(rawPal, isLight) {
        if (!isLight) {
            ContextVisualPalette(
                background = rawPal.background,
                secondary = rawPal.secondary,
                accent = rawPal.accent,
                elevated = rawPal.elevated,
                divider = rawPal.divider,
            )
        } else {
            val hsl = FloatArray(3)
            androidx.core.graphics.ColorUtils.colorToHSL(
                android.graphics.Color.argb(
                    255,
                    (rawPal.accent.red * 255f).toInt().coerceIn(0, 255),
                    (rawPal.accent.green * 255f).toInt().coerceIn(0, 255),
                    (rawPal.accent.blue * 255f).toInt().coerceIn(0, 255),
                ),
                hsl,
            )
            val bgHsl = floatArrayOf(hsl[0], hsl[1].coerceIn(0.06f, 0.22f), 0.955f)
            val accHsl = floatArrayOf(hsl[0], hsl[1].coerceIn(0.62f, 0.92f), hsl[2].coerceAtMost(0.45f))
            ContextVisualPalette(
                background = Color(androidx.core.graphics.ColorUtils.HSLToColor(bgHsl)),
                secondary = Color(0xFF111114).copy(alpha = 0.60f),
                accent = Color(androidx.core.graphics.ColorUtils.HSLToColor(accHsl)),
                elevated = Color.Black.copy(alpha = 0.055f),
                divider = Color.Black.copy(alpha = 0.09f),
            )
        }
    }
    // A wallpaper the user chose stays visible behind lists; an album is its own cover's colour.
    val tinted = p.type == "album" || !com.music.spotui.data.preferences.WallpaperPref.active
    val pageColor = if (tinted) pal.background else Color.Transparent

    var menuSong by remember { mutableStateOf<SongsModel?>(null) }
    // "Find in Liked Songs / in playlist", opened from the top bar.
    var find by rememberSaveable { mutableStateOf("") }
    var finding by rememberSaveable { mutableStateOf(false) }
    // A song tapped in the found rows puts the keyboard away; the search and the list stay as they are.
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val dismissKeyboard = { keyboard?.hide(); focusManager.clearFocus() }
    // "Sort by" for the list, kept per list (also after leaving it or restarting the app).
    var sort by remember(p.uri) { mutableStateOf(TrackOrder.load(context, p.uri)) }
    var sortMenu by remember { mutableStateOf(false) }
    var askRemoveDownloads by remember { mutableStateOf(false) }
    var playlistMenu by remember { mutableStateOf(false) }
    var addingSongs by remember { mutableStateOf(false) }
    var albumMenu by remember { mutableStateOf(false) }
    // Collaborative playlists, as on the Classic page: the people, leaving, who added what.
    var showMembers by remember { mutableStateOf(false) }
    var leaveAsk by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { com.music.spotui.data.api.ProfileCache.ensure(context) }
    val ownPlaylist = com.music.spotui.data.api.ProfileCache.let { cache ->
        cache.name
        cache.id?.let { me -> p.ownerUri == "spotify:user:$me" } == true
    }
    val crew = vm.members.value
    if (showMembers && crew.size > 1) com.music.spotui.ui.screens.MembersSheet(
        members = crew, navController = navController,
        ownPlaylist = ownPlaylist, me = com.music.spotui.data.api.ProfileCache.id, canLeave = p.canLeave,
        onChange = { m, collaborator ->
            vm.changeMember(p, m, collaborator) { ok ->
                if (!ok) android.widget.Toast.makeText(context, R.string.playlist_change_refused, android.widget.Toast.LENGTH_SHORT).show()
            }
        },
        onLeave = { showMembers = false; leaveAsk = true },
    ) { showMembers = false }
    if (leaveAsk) ImmersiveAlertDialog(
        onDismissRequest = { leaveAsk = false },
        title = { Text(stringResource(R.string.playlist_leave), color = Immersive.Text) },
        text = { Text(stringResource(R.string.playlist_leave_confirm, p.name), color = Immersive.TextSecondary) },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                leaveAsk = false
                com.music.spotui.data.api.LibraryEdits.run(context, null,
                    write = { app.myspoti.host.android.MyspotiRuntime.api.playlists.leave(p.uri) },
                    onDone = { ok -> if (ok) com.music.spotui.data.api.LibraryEdits.reloadSoon() })
                navController.navigateUp()
            }) { Text(stringResource(R.string.playlist_leave_button), color = Immersive.Destructive) }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = { leaveAsk = false }) { Text(stringResource(R.string.cancel), color = Immersive.Text) }
        },
    )
    // Confirmations (and their Undo) float above the list, not inside a menu that closes.
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // The row goes at once, then the removal is written. The snackbar keeps the mistake
    // reversible: Undo adds the track back and the page is read again.
    fun removeFromThisPlaylist(song: SongsModel) {
        val playlistId = p.uri.substringAfterLast(':')
        vm.dropTrack(song)
        com.music.spotui.data.api.SpotifySync.removeTrackFromPlaylist(context, playlistId, song.spotifyTrackId) { ok ->
            if (!ok) {
                vm.reload()
                Toast.makeText(context, context.getString(R.string.playlist_change_refused), Toast.LENGTH_SHORT).show()
            } else scope.launch {
                val chosen = snackbar.showSnackbar(
                    message = context.getString(R.string.removed_from, p.name),
                    actionLabel = context.getString(R.string.undo),
                    withDismissAction = false,
                    // Long: the write has just gone through, the mistake deserves time to be undone.
                    duration = SnackbarDuration.Long,
                )
                if (chosen == SnackbarResult.ActionPerformed) {
                    com.music.spotui.data.api.SpotifySync.addTrackToPlaylist(context, playlistId, song.spotifyTrackId) { back ->
                        if (back) vm.reload()
                        else Toast.makeText(context, context.getString(R.string.playlist_change_refused), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    if (addingSongs) com.music.spotui.ui.components.AddSongsScreen(p) { added -> addingSongs = false; if (added) vm.reload() }
    if (sortMenu) TrackSortSheet(
        // An album's songs share their album and were never "added".
        options = if (p.type == "album") TrackSort.entries - TrackSort.ALBUM - TrackSort.ADDED else TrackSort.entries,
        sort = sort,
        coverUrl = p.coverUri,
        onDismiss = { sortMenu = false },
        onSort = {
            sort = it
            TrackOrder.save(context, p.uri, it)
        },
    )
    if (askRemoveDownloads) ImmersiveAlertDialog(
        onDismissRequest = { askRemoveDownloads = false },
        title = { Text(stringResource(R.string.playlist_entity_remove_download_dialog_title), style = Immersive.Headline) },
        text = { Text(stringResource(R.string.playlist_entity_remove_download_dialog_description), style = Immersive.Subhead) },
        confirmButton = {
            TextButton(onClick = {
                askRemoveDownloads = false
                OfflineCollections.remove(p.uri)
                Toast.makeText(context, context.getString(R.string.toast_undownload), Toast.LENGTH_SHORT).show()
            }) { Text(stringResource(R.string.playlist_entity_remove_download_dialog_positive_button), style = Immersive.BodyStrong.copy(color = Immersive.Accent)) }
        },
        dismissButton = {
            TextButton(onClick = { askRemoveDownloads = false }) {
                Text(stringResource(R.string.add_to_playlist_button_cancel), style = Immersive.BodyStrong)
            }
        },
    )
    androidx.compose.runtime.LaunchedEffect(p.uri) {
        if (p.uri.startsWith("ytmusic:")) com.music.spotui.di.YtmRuntime.account.home.version.drop(1).collect { vm.reload() }
    }
    menuSong?.let { sel ->
        val inPlaylist = p.type == "playlist"
        val canRemove = inPlaylist && vm.editableContext.value
        com.music.spotui.ui.immersive.sheets.ImmersiveSongOptionsSheet(
            song = sel,
            navController = navController,
            context = context,
            onDismiss = { menuSong = null },
            // The removal entry only exists on a playlist page the user may change: nowhere else
            // is there a list to take the track out of.
            onRemoveFromPlaylist = if (canRemove) ({ removeFromThisPlaylist(sel) }) else null,
            currentPlaylistId = if (inPlaylist) p.uri.substringAfterLast(':') else null,
        )
    }

    // Liked Songs: a track unliked anywhere leaves the list right away. Derived state:
    // recomputed when the page, the search, the sort or a like changes, while a recomposition
    // with nothing new in them re-sorts nothing (a 900-track list is real work).
    val findable = p.type == "liked" || p.type == "playlist" || p.type == "album"
    val all by remember(p) {
        derivedStateOf {
            val base = p.tracks.toList()
            if (isLiked) base.filter { SongPlayer.library["spotify:track:${it.spotifyTrackId}"] != false } else base
        }
    }
    // An own playlist in its own order: its songs can be moved by hand, a handle on each while
    // "Move" is on, as on the Classic page.
    var moving by remember(p.uri) { mutableStateOf(false) }
    val canMove = remember(p, vm.editableContext.value, sort, find) {
        PlaylistReorder.allowed(p.type, vm.editableContext.value, p.isBlend, sort.isCustom, p.complete, find, p.tracks.map { it.rowUid })
    }
    val reordering = moving && canMove
    val shown by remember(p, find, sort, reordering) {
        derivedStateOf {
            val found = if (findable) all.filter { matchesFind(find, it.title, it.singer, it.album) } else all
            withRowKeys(if (findable) sort.apply(found) else found) { if (reordering) PlaylistReorder.key(it) else it.id.toString() }
        }
    }
    val rows = shown.first

    // What the Play pill does: pause / resume this list, else start it. Albums always play in track order by default.
    fun onPlay() = when {
        isThisContext && playing -> SongPlayer.pause()
        isThisContext -> SongPlayer.play()
        all.isNotEmpty() && SmartShuffle.on.value == p.uri -> vm.playSmart(p, null)
        all.isNotEmpty() -> {
            if (p.type == "album") {
                if (shuffle) playerVm.updateShuffleState(false)
                vm.play(p, sort.apply(all).first(), sort, explicitShuffle = false)
            } else {
                vm.play(p, if (shuffle) all.random() else sort.apply(all).first(), sort)
            }
        }
        else -> Unit
    }
    fun toggleSmart() {
        if (smart) {
            SmartShuffle.on.value = null
            playerVm.updateShuffleState(false)
        } else {
            SmartShuffle.on.value = p.uri
            Toast.makeText(context, context.getString(R.string.immersive_detail_smart_shuffle_on), Toast.LENGTH_SHORT).show()
            if (isThisContext) vm.playSmart(p, p.tracks.firstOrNull { it.id == currentSongId })
        }
    }
    // Start another list shuffled from a random song. For the selection already playing, keep the
    // current song and only toggle shuffle; smart shuffle has its own button under the pill.
    fun onShuffle() {
        if (all.isEmpty()) return
        if (isThisContext) {
            if (smart) SmartShuffle.on.value = null
            playerVm.updateShuffleState(if (smart) true else !shuffle)
            return
        }
        if (smart) return vm.playSmart(p, null)
        playerVm.updateShuffleState(true)
        vm.play(p, all.random(), sort, explicitShuffle = true)
    }

    // What the page can do beyond Play: offered in its ⋯ menu.
    val catalogPage = com.music.spotui.data.catalog.CatalogRuntime.isCatalogUri(p.uri)
    val onSpotify = !catalogPage
    val canDownload = p.tracks.isNotEmpty() && (onSpotify || p.uri.startsWith("ytmusic:"))
    val listKept = OfflineCollections.isDownloaded(p.uri)
    LaunchedEffect(listKept, p.complete, p.tracks.size) { if (listKept && p.complete) OfflineCollections.sync(p) }
    if (albumMenu) com.music.spotui.ui.components.AlbumOptionsSheet(
        albumUri = p.uri,
        name = p.name,
        known = p,
        extra = {
            ContextExtraMenuEntries(
                p = p,
                catalogPage = catalogPage,
                onSpotify = onSpotify,
                canDownload = canDownload,
                listKept = listKept,
                canSmartShuffle = SmartShuffle.canPlay(p.uri),
                smart = smart,
                canMove = canMove,
                moving = moving,
                onClose = { albumMenu = false; playlistMenu = false },
                onAskRemoveDownloads = { askRemoveDownloads = true },
                onToggleSmart = ::toggleSmart,
                onToggleMoving = { moving = !moving },
                onOpenSort = if (findable && all.isNotEmpty()) ({ sortMenu = true }) else null,
            )
        },
    ) { albumMenu = false }
    if (playlistMenu) com.music.spotui.ui.components.PlaylistOptionsSheet(
        page = p,
        onAddSongs = if (p.type == "playlist" && vm.editableContext.value && !p.isBlend) ({ addingSongs = true }) else null,
        onDismiss = { playlistMenu = false },
        onChanged = { vm.reload() },
        onEdited = { name, description -> vm.showDetails(name, description) },
        onDeleted = { navController.navigateUp() },
        onProfile = { navController.navigate(profileRoute(it, p.ownerName)) },
        extra = {
            ContextExtraMenuEntries(
                p = p,
                catalogPage = catalogPage,
                onSpotify = onSpotify,
                canDownload = canDownload,
                listKept = listKept,
                canSmartShuffle = SmartShuffle.canPlay(p.uri),
                smart = smart,
                canMove = canMove,
                moving = moving,
                onClose = { albumMenu = false; playlistMenu = false },
                onAskRemoveDownloads = { askRemoveDownloads = true },
                onToggleSmart = ::toggleSmart,
                onToggleMoving = { moving = !moving },
                onOpenSort = if (findable && all.isNotEmpty()) ({ sortMenu = true }) else null,
            )
        },
    )

    val listState = rememberLazyListState()
    val drag = rememberPlaylistDrag(listState)
    drag.rows = rows
    drag.onDrop = { move ->
        vm.moveRow(move) { ok ->
            if (!ok) Toast.makeText(context, context.getString(R.string.playlist_change_refused), Toast.LENGTH_SHORT).show()
        }
    }
    // The page has the new order (or had it put back): its own rows are shown again.
    LaunchedEffect(p, reordering) { drag.settle() }
    var highlightedScrollTrackId by remember(p.uri) { mutableStateOf<Int?>(null) }
    val pendingTargetTrackId = com.music.spotui.ui.navigation.ContextScrollTarget.pendingTrackId
    LaunchedEffect(p.uri, rows.size, pendingTargetTrackId) {
        if (pendingTargetTrackId != null && com.music.spotui.ui.navigation.ContextScrollTarget.matches(p.uri, p.type)) {
            val idx = rows.indexOfFirst {
                it.spotifyTrackId == pendingTargetTrackId || it.id.toString() == pendingTargetTrackId
            }
            if (idx >= 0) {
                com.music.spotui.ui.navigation.ContextScrollTarget.consume()
                val headerCount = listState.layoutInfo.totalItemsCount - rows.size
                val targetIndex = (idx + headerCount.coerceAtLeast(1)).coerceAtLeast(0)
                runCatching { listState.animateScrollToItem(targetIndex, -120) }
                highlightedScrollTrackId = rows[idx].id
                kotlinx.coroutines.delay(2_400L)
                highlightedScrollTrackId = null
            }
        }
    }
    val findFocus = remember { FocusRequester() }
    val findStop = with(LocalDensity.current) { immersiveTopContentPadding().roundToPx() }
    // Opening the search carries the page up to it, so the field lands just clear of the bar with
    // the tracks under it. Done as an effect so the row it scrolls to is already in the list.
    LaunchedEffect(finding) {
        if (finding) {
            runCatching {
                if (listState.layoutInfo.totalItemsCount > FIND_ITEM_INDEX) {
                    listState.animateScrollToItem(FIND_ITEM_INDEX, -findStop)
                }
            }
            runCatching { findFocus.requestFocus() }
        } else find = ""
    }

    val refreshing by vm.refreshing
    val appleAlbumBio = if (p.type == "album") {
        com.music.spotui.ui.components.rememberAlbumBio(p.name, p.ownerName)
            ?: p.description.takeIf { it.isNotBlank() }
    } else null
    Box(Modifier.fillMaxSize().background(pageColor)) {
      // Pull down to read the page again, as in the Classic look.
      com.music.spotui.ui.immersive.components.HoldPullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { vm.refresh() },
        modifier = Modifier.fillMaxSize(),
      ) {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalImmersiveRowColors provides if (tinted) ImmersiveRowColors(pal.secondary, pal.accent) else null,
        ) {
        val numbered = p.type == "album"
        // A song keeps its number on the album when the list is searched or sorted.
        val numbers = remember(p.tracks, numbered) {
            if (numbered) p.tracks.withIndex().associate { it.value.id to it.index + 1 } else emptyMap()
        }
        val adders = vm.adders.value
        val swipeBg = if (tinted) pal.background else Immersive.Page
        val dividerColor = if (tinted) pal.divider else Immersive.Separator
        LazyColumn(
            state = listState,
            flingBehavior = com.music.spotui.ui.immersive.motion.rememberKineticFlingBehavior(),
            contentPadding = PaddingValues(bottom = Immersive.BottomChrome),
            // The colour is painted inside the recorded layer too, so the glass over the list sees it.
            modifier = Modifier.fillMaxSize().immersiveHazeSource().background(pageColor).immersiveChromeScroll(),
        ) {
            item(key = "header", contentType = "header") {
                ContextHeader(
                    navController = navController,
                    p = p,
                    pal = pal,
                    pageColor = if (tinted) pal.background else Immersive.Page,
                    sleeve = sleeve,
                    isLiked = isLiked,
                    isThisContext = isThisContext,
                    playing = playing,
                    saved = SongPlayer.library[p.uri] ?: contextSaved,
                    smart = smart,
                    shuffled = isThisContext && (shuffle || smart),
                    onPlay = ::onPlay,
                    onShuffle = ::onShuffle,
                    onToggleSaved = { vm.toggleContextSaved(p) },
                    members = crew,
                    onMembers = { showMembers = true },
                    scrollOffset = {
                        if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else 10_000f
                    },
                )
            }
            // Right under the header ([FIND_ITEM_INDEX]), above "About".
            if (finding && findable) item(key = "find", contentType = "find") {
                ImmersiveSearchField(
                    query = find,
                    onQueryChange = { find = it },
                    onSubmit = {},
                    focusRequester = findFocus,
                    placeholder = stringResource(
                        when (p.type) {
                            "liked" -> R.string.find_in_context_edit_text_liked_songs_hint
                            "album" -> R.string.detail_find_in_album
                            else -> R.string.find_in_context_edit_text_playlist_hint
                        },
                    ),
                    modifier = Modifier.padding(horizontal = Immersive.Gutter, vertical = 8.dp),
                )
            }
            val about = when (p.type) {
                "album" -> appleAlbumBio
                "playlist" -> p.description
                else -> null
            }
            if (!about.isNullOrBlank()) item(key = "about", contentType = "about") {
                AboutSection(
                    title = if (p.type == "album") "" else stringResource(R.string.about_playlist),
                    text = about,
                    pal = pal,
                    fadeBg = pageColor,
                )
            }
            // Someone else's collaborative playlist this account was never invited to.
            if (vm.collabLocked.value && !vm.editableContext.value) item(key = "collab-locked", contentType = "banner") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = Immersive.Gutter, vertical = 6.dp).fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp)).background(pal.elevated).padding(12.dp),
                ) {
                    Icon(androidx.compose.material.icons.Icons.Outlined.Group, contentDescription = null, tint = Immersive.TextSecondary, modifier = Modifier.size(20.dp))
                    Text(
                        stringResource(R.string.playlist_collab_locked, p.ownerName.ifBlank { stringResource(R.string.playlist_collab_owner) }),
                        style = Immersive.Caption.copy(color = Immersive.TextSecondary),
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }
            }
            if (rows.isEmpty() && find.isNotBlank()) item(key = "find-empty", contentType = "message") {
                ImmersiveMessageState(stringResource(R.string.assisted_curation_search_empty_view_no_result_title, find.trim()))
            }
            if (reordering) item(key = "reorder-hint", contentType = "banner") {
                Text(
                    stringResource(R.string.playlist_reorder_hint),
                    style = Immersive.Caption.copy(color = Immersive.TextSecondary),
                    modifier = Modifier.padding(horizontal = Immersive.Gutter, vertical = 6.dp),
                )
            }
            // While a song is moved: the rows in the order under the finger.
            val (listed, keys) = drag.order?.takeIf { reordering }?.let { o -> o to o.map(PlaylistReorder::key) } ?: shown
            itemsIndexed(listed, key = { i, _ -> keys[i] }, contentType = { _, _ -> "track" }) { index, song ->
                val adder = if (adders.isEmpty()) null else adders["row:" + song.rowUid] ?: adders["song:" + song.spotifyTrackId]
                Column(if (reordering) movableRow(drag, song, Immersive.Raised) else Modifier) {
                    ImmersiveSwipeToQueue(song, background = swipeBg) {
                        val isHighlighted = song.id == currentSongId || song.id == highlightedScrollTrackId
                        ImmersiveSongRow(
                            song = song,
                            playing = song.id == currentSongId && playing,
                            current = isHighlighted,
                            modifier = if (numbered) Modifier.heightIn(min = 52.dp) else Modifier,
                            onClick = {
                                dismissKeyboard()
                                tapper.tap(song) { if (SmartShuffle.on.value == p.uri) vm.playSmart(p, song) else vm.play(p, song, sort) }
                            },
                            onMore = { menuSong = song },
                            trackNumber = if (numbered) numbers[song.id] ?: (index + 1) else null,
                            showDuration = numbered,
                            showAlbum = !numbered,
                            // As in the Classic list: the heart and the download of the song, from the same state
                            // (what Spotify last reported, the list's one batch check, the downloads kept on the phone).
                            liked = com.music.spotui.di.trackSaved(song, savedTracks),
                            offline = OfflineStore.statusOf(com.music.spotui.data.offline.OfflineSongKey.of(song)),
                            // Collaborative: the small face of who added the song. Being moved: its handle.
                            trailing = if (adder == null && !reordering) null else ({
                                PlaylistAdderTrailing(
                                    member = adder,
                                    reordering = reordering,
                                    handleModifier = drag.handle(song.rowUid),
                                )
                            }),
                        )
                    }
                    if (index < listed.lastIndex) ImmersiveRowDivider(if (numbered) NumberedDividerInset else ImmersiveRowDividerInset, dividerColor)
                }
            }
            // Phone files added to this playlist on this phone (the catalogue can't hold them).
            if (p.type == "playlist") {
                val playlistId = p.uri.substringAfterLast(":")
                val additions = LocalPlaylists.additions[playlistId].orEmpty()
                if (additions.isNotEmpty()) {
                    item(key = "local-header", contentType = "section_header") { SectionHeader(stringResource(R.string.local_added_section), modifier = Modifier.padding(top = 14.dp)) }
                    itemsIndexed(additions, key = { _, item -> "local:${item.key}" }, contentType = { _, _ -> "local_track" }) { index, item ->
                        val track = item.toTrack()
                        ImmersiveListRow(
                            title = item.title,
                            subtitle = item.artist,
                            imageUrl = item.artUri,
                            round = false,
                            playing = LocalPlayer.active.value && np.uri == "local:${track.id}",
                            onClick = { LocalPlayer.play(additions.map { it.toTrack() }, index, context = p.name) },
                            trailing = {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.immersive_detail_remove_local),
                                    tint = Immersive.TextSecondary,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .immersiveClickable(onClick = { LocalPlaylists.removeFromSpotify(playlistId, item.key) })
                                        .padding(8.dp),
                                )
                            },
                        )
                    }
                }
            }
            // "Recommended songs", as under an own playlist in the official apps (an empty one too).
            if (p.type == "playlist" && vm.editableContext.value && find.isBlank() && !p.isBlend) immersiveRecommended(vm, p, context, currentSongId)
            // An album: "More like this", albums close to its first song.
            // Under an album's songs: its release date, label and copyright lines.
            if (p.type == "album" && p.footer.isNotEmpty() && find.isBlank()) item(key = "album-footer", contentType = "album_footer") {
                Column(immersiveItemPlacement().padding(horizontal = Immersive.Gutter, vertical = 14.dp)) {
                    p.footer.forEachIndexed { i, line ->
                        Text(line, style = Immersive.Caption.copy(color = if (i == 0) Immersive.TextSecondary else Immersive.TextTertiary), modifier = Modifier.padding(vertical = 1.dp))
                    }
                }
            }
            if (p.type == "album" && find.isBlank()) item(key = "album-editions", contentType = "shelf") {
                Box(immersiveItemPlacement()) {
                    AlbumEditionsShelf(
                        navController = navController,
                        albumUri = p.uri,
                        albumName = p.name,
                        artistName = p.ownerName,
                        artistUri = p.ownerUri,
                        currentExplicit = p.tracks.any { it.explicit },
                    )
                }
            }
            if (p.type == "album" && find.isBlank()) item(key = "more-by-artist", contentType = "shelf") {
                Box(immersiveItemPlacement()) {
                    MoreByArtistShelf(navController, p.ownerUri, p.ownerName, p.uri)
                }
            }
            if (p.type == "album" && find.isBlank()) item(key = "featured-on", contentType = "shelf") {
                Box(immersiveItemPlacement()) {
                    FeaturedOnShelf(navController, p.ownerUri, p.ownerName)
                }
            }
            if (p.type == "album") item(key = "similar", contentType = "shelf") {
                Box(immersiveItemPlacement()) {
                    SimilarAlbums(navController, p.tracks.firstOrNull()?.spotifyTrackId.orEmpty(), p.uri)
                }
            }
        }
      }
        }
        FastScrollbar(listState, Modifier.align(Alignment.CenterEnd))

        // Search and the page's menu live in the bar; Sort lives inside the More menu.
        val hasMenu = p.type == "playlist" || p.type == "album" || (onSpotify && isLiked)
        ImmersiveTopBar(
            title = p.name,
            collapse = com.music.spotui.ui.immersive.shell.rememberTopBarCollapse(listState, 220.dp),
            onBack = { navController.navigateUp() },
            scrim = null,
            actions = if (findable || hasMenu) {
                {
                    if (reordering) ImmersiveBarAction(
                        icon = Icons.Rounded.Check,
                        contentDescription = stringResource(R.string.done),
                        onClick = { moving = false },
                        tint = pal.accent,
                    )
                    if (findable && all.isNotEmpty()) ImmersiveBarAction(
                        icon = Icons.Rounded.Search,
                        contentDescription = stringResource(R.string.immersive_detail_find),
                        onClick = { finding = !finding },
                        tint = if (finding) pal.accent else Immersive.Text,
                    )
                    if (hasMenu) ImmersiveBarAction(
                        icon = Icons.Rounded.MoreHoriz,
                        contentDescription = stringResource(R.string.content_description_context_menu),
                        onClick = { if (p.type == "playlist") playlistMenu = true else albumMenu = true },
                    )
                }
            } else null,
        )
        // Opened from a collaborative-playlist invitation (…?pt=): the playlist is joined from here.
        InviteJoinBar(vm, p, Modifier.align(Alignment.BottomCenter).padding(start = Immersive.Gutter, end = Immersive.Gutter, bottom = Immersive.BottomChrome))
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = Immersive.BottomChrome),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = Immersive.Raised,
                contentColor = Immersive.Text,
                actionContentColor = Immersive.Accent,
            )
        }
    }
}

@Composable
private fun ContextExtraMenuEntries(
    p: ContextPageModel,
    catalogPage: Boolean,
    onSpotify: Boolean,
    canDownload: Boolean,
    listKept: Boolean,
    canSmartShuffle: Boolean,
    smart: Boolean,
    canMove: Boolean,
    moving: Boolean,
    onClose: () -> Unit,
    onAskRemoveDownloads: () -> Unit,
    onToggleSmart: () -> Unit,
    onToggleMoving: () -> Unit,
    onOpenSort: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    if (canDownload) {
        if (listKept) OptionRow(Icons.Rounded.DeleteOutline, stringResource(R.string.context_menu_undownload)) {
            onClose()
            onAskRemoveDownloads()
        } else OptionRow(Icons.Rounded.ArrowCircleDown, stringResource(R.string.detail_download_all)) {
            onClose()
            DownloadAsk.start(context) { q ->
                com.music.spotui.di.Haptics.confirm()
                OfflineCollections.download(p, q)
                Toast.makeText(context, context.getString(R.string.download_notification_downloading), Toast.LENGTH_SHORT).show()
            }
        }
    }
    if (onSpotify && p.tracks.isNotEmpty() && canSmartShuffle) {
        OptionRow(if (smart) Icons.Rounded.Check else Icons.Rounded.AutoAwesome, stringResource(R.string.smart_shuffle_title)) {
            onClose()
            onToggleSmart()
        }
    }
    if (onSpotify && canMove) {
        OptionRow(Icons.Rounded.DragHandle, stringResource(if (moving) R.string.done else R.string.edit_playlist_items_move_chip)) {
            onClose()
            onToggleMoving()
        }
    }
    if (p.type == "album" && catalogPage && p.uri.isNotBlank() && !p.uri.startsWith("ytmusic:")) {
        OptionRow(Icons.Rounded.Share, stringResource(R.string.context_menu_share)) {
            onClose()
            com.music.spotui.ui.components.SpotifyCode.show(
                com.music.spotui.ui.components.ShareTarget(p.uri, p.name, p.ownerName, p.coverUri),
            )
        }
    }
    if (onOpenSort != null) {
        OptionRow(Icons.AutoMirrored.Rounded.Sort, stringResource(R.string.filter_and_sort_sort_section_title)) {
            onClose()
            onOpenSort()
        }
    }
}

@Composable
private fun PlaylistAdderTrailing(
    member: app.myspoti.api.PlaylistMember?,
    reordering: Boolean,
    handleModifier: Modifier,
) {
    if (member != null) com.music.spotui.ui.components.ProfileAvatar(member.imageUrl, member.name, 22.dp)
    if (reordering) Icon(
        Icons.Rounded.DragHandle,
        contentDescription = stringResource(R.string.edit_playlist_items_move_chip),
        tint = Immersive.TextSecondary,
        modifier = Modifier.padding(start = if (member != null) 8.dp else 0.dp).then(handleModifier).size(28.dp),
    )
}

/** The colours of Liked Songs' page, from its purple-to-blue sleeve. */
private val LikedTint = Color(0xFF4A3FA8)
private val LikedAccent = Color(0xFFA9A2FF)

/** Resolved light- or dark-mode page colours derived from the cover's [DetailPalette]. */
private data class ContextVisualPalette(
    val background: Color,
    val secondary: Color,
    val accent: Color,
    val elevated: Color,
    val divider: Color,
)

/**
 * Everything above "About" and the track list: the sleeve, the title, the owner, the meta line and
 * the Shuffle / Play / Save row.
 */
@Composable
private fun ContextHeader(
    navController: NavController,
    p: ContextPageModel,
    pal: ContextVisualPalette,
    pageColor: Color,
    sleeve: Dp,
    isLiked: Boolean,
    isThisContext: Boolean,
    playing: Boolean,
    saved: Boolean,
    smart: Boolean,
    shuffled: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onToggleSaved: () -> Unit,
    members: List<app.myspoti.api.PlaylistMember> = emptyList(),
    onMembers: () -> Unit = {},
    scrollOffset: () -> Float = { 0f },
) {
    val isAlbum = p.type == "album"
    val effectiveSleeve = if (isAlbum) 240.dp else sleeve
    val coverShape = RoundedCornerShape(14.dp)
    // An album with Apple's tall moving cover opens full screen when Full-screen motion covers is on;
    // when off, Apple's square 1:1 motion cover plays inside the rounded square sleeve.
    val window = com.music.spotui.ui.components.windowSize()
    val motion = if (isAlbum && !window.large && !window.shortAndWide)
        com.music.spotui.ui.components.rememberAlbumMotion(p.name, p.ownerName) else null
    val squareMotion = if (isAlbum && motion == null)
        com.music.spotui.ui.components.rememberSquareAlbumMotion(
            album = p.name,
            artist = p.ownerName,
            allowWhenFullscreen = window.large || window.shortAndWide,
        ) else null
    val reduceMotion = com.music.spotui.ui.look.rememberReduceMotion()
    val parallaxRefPx = with(LocalDensity.current) { effectiveSleeve.toPx().coerceAtLeast(1f) }
    // Coordinated artwork-into-album-page expansion so opening an album feels visually connected.
    val artExpand = remember(p.uri) { androidx.compose.animation.core.Animatable(if (reduceMotion) 1f else 0.91f) }
    LaunchedEffect(p.uri, reduceMotion) {
        if (!reduceMotion) {
            artExpand.animateTo(
                1f,
                com.music.spotui.ui.immersive.motion.ImmersiveMotion.bouncySpring(reduceMotion),
            )
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (motion != null) 0.dp else immersiveTopContentPadding(), bottom = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (motion != null) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val scrollPx = scrollOffset().coerceAtLeast(0f)
                        val progress = (scrollPx / (parallaxRefPx * 1.3f)).coerceIn(0f, 1f)
                        val s = artExpand.value * (if (reduceMotion) 1f else 1f - 0.05f * progress)
                        scaleX = s
                        scaleY = s
                        if (!reduceMotion) {
                            translationY = scrollPx * 0.28f
                            alpha = 1f - 0.30f * progress
                        }
                    },
            ) {
                com.music.spotui.ui.components.AlbumMotionHero(motion, p.coverUri, pageColor)
            }
        } else {
            val sleeveRim = if (Immersive.isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.14f)
            Box(
                modifier = Modifier
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(effectiveSleeve)
                        .graphicsLayer {
                            val scrollPx = scrollOffset().coerceAtLeast(0f)
                            val progress = (scrollPx / parallaxRefPx).coerceIn(0f, 1f)
                            val s = artExpand.value * (if (reduceMotion) 1f else 1f - 0.06f * progress)
                            scaleX = s
                            scaleY = s
                            if (!reduceMotion) {
                                translationY = scrollPx * 0.26f
                                alpha = 1f - 0.34f * progress
                            }
                        }
                        .shadow(SleeveShadow, coverShape)
                        .clip(coverShape),
                ) {
                    if (isLiked) LikedSleeve(Modifier.matchParentSize())
                    else {
                        ImmersiveCover(
                            url = p.coverUri,
                            modifier = Modifier.matchParentSize(),
                            shape = coverShape,
                            placeholderIcon = if (isAlbum) Icons.Rounded.Album else Icons.Rounded.QueueMusic,
                        )
                        if (squareMotion != null) {
                            com.music.spotui.ui.components.MotionVideo(
                                url = squareMotion,
                                modifier = Modifier.matchParentSize().clip(coverShape),
                            )
                        }
                    }
                    Box(Modifier.matchParentSize().border(0.5.dp, sleeveRim, coverShape))
                }
            }
        }
        // When motion artwork is present, pull metadata & Play/Shuffle buttons higher into the
        // feathered lower vignette of the motion hero without overlapping artwork or text.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (motion != null) {
                        Modifier
                            .graphicsLayer { translationY = -36.dp.toPx() }
                    } else {
                        Modifier
                    },
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
        Spacer(Modifier.height(if (motion != null) 4.dp else 20.dp))
        val isExplicit = p.explicit || (isAlbum && p.tracks.any { it.explicit })
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = HeaderGutter),
        ) {
            Text(
                text = p.name,
                style = Immersive.LargeTitle.copy(fontSize = 23.sp, lineHeight = 28.sp),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (isExplicit) {
                Spacer(Modifier.width(7.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (Immersive.isLight) Color.Black.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.22f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "E",
                        style = Immersive.Caption.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Immersive.Text,
                        ),
                    )
                }
            }
        }
        if (members.size > 1) {
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = HeaderGutter).immersiveClickable(onClick = onMembers),
            ) {
                Box(Modifier.width((24 + 16 * (members.size.coerceAtMost(4) - 1)).dp).height(24.dp)) {
                    members.take(4).forEachIndexed { n, m ->
                        Box(Modifier.padding(start = (16 * n).dp).size(24.dp).clip(CircleShape).background(pageColor).padding(1.dp)) {
                            com.music.spotui.ui.components.ProfileAvatar(m.imageUrl, m.name, 22.dp)
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (members.size <= 2) members.joinToString(", ") { it.name }
                    else stringResource(R.string.playlist_members_more, members.first().name, members.size - 1),
                    style = Immersive.Headline.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal, color = pal.secondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else if (p.ownerName.isNotBlank()) {
            Spacer(Modifier.height(if (motion != null) 4.dp else 8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(horizontal = HeaderGutter)
                    .immersiveClickable(onClick = {
                        if (p.ownerUri.startsWith("spotify:artist:")) {
                            navController.navigate(artistRoute(p.ownerName.substringBefore(",").trim(), p.ownerUri.substringAfterLast(":")))
                        } else if (com.music.spotui.data.catalog.CatalogRuntime.isCatalogUri(p.ownerUri)) {
                            navController.navigate(artistRoute(p.ownerName.substringBefore(",").trim(), p.ownerUri))
                        } else if (p.ownerUri.startsWith("spotify:user:")) {
                            navController.navigate(profileRoute(p.ownerUri.substringAfterLast(":"), p.ownerName))
                        }
                    }),
            ) {
                Text(
                    text = p.ownerName,
                    style = Immersive.Headline.copy(
                        fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal,
                        color = pal.secondary,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val albumMetaInfo by produceState<com.music.spotui.data.AppleCatalog.AlbumMetadata?>(
            initialValue = null,
            key1 = p.name,
            key2 = p.ownerName,
            key3 = isAlbum,
        ) {
            if (isAlbum) {
                value = com.music.spotui.data.AppleCatalog.albumMetadata(ctx, p.name, p.ownerName)
            }
        }
        val reduceMotionMeta = com.music.spotui.ui.look.rememberReduceMotion()
        if (p.metaLine.isNotBlank() || p.explicit || albumMetaInfo != null) {
            Spacer(Modifier.height(4.dp))
            val year = Regex("(19|20)\\d{2}").find(p.metaLine)?.value ?: albumMetaInfo?.year
            val genre = albumMetaInfo?.genre?.takeIf { it.isNotBlank() }
            val hasLossless = isAlbum && albumMetaInfo?.lossless == true
            val isHiRes = albumMetaInfo?.hiResLossless == true
            androidx.compose.animation.Crossfade(
                targetState = Triple(genre, year, if (hasLossless) (if (isHiRes) 2 else 1) else 0),
                animationSpec = com.music.spotui.ui.immersive.motion.ImmersiveMotion.fadeSpring(reduceMotionMeta),
                modifier = Modifier.animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
                label = "albumMetaSubtext",
            ) { (resolvedGenre, resolvedYear, losslessTier) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = HeaderGutter),
                ) {
                    val subtext = if (isAlbum) {
                        val parts = listOfNotNull(resolvedGenre, resolvedYear)
                        if (parts.isNotEmpty()) parts.joinToString(" · ")
                        else if (p.complete && p.tracks.isNotEmpty()) {
                            val minutes = (p.tracks.sumOf { it.durationMs.toLong() } / 60_000L).toInt()
                            listOfNotNull(
                                stringResource(R.string.album_meta_album),
                                resolvedYear,
                                stringResource(R.string.album_meta_tracks, p.tracks.size),
                                minutes.takeIf { it > 0 }?.let { stringResource(R.string.album_meta_min, it) },
                            ).joinToString(" · ")
                        } else p.metaLine
                    } else {
                        p.metaLine
                    }
                    Text(
                        text = subtext,
                        style = Immersive.Caption.copy(fontWeight = FontWeight.Medium, color = pal.secondary),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (losslessTier > 0) {
                        if (subtext.isNotBlank()) {
                            Text(
                                text = " · ",
                                style = Immersive.Caption.copy(fontWeight = FontWeight.Medium, color = pal.secondary),
                            )
                        }
                        Icon(
                            painter = androidx.compose.ui.res.painterResource(R.drawable.ic_bc_lossless),
                            contentDescription = null,
                            tint = pal.secondary,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(
                                if (losslessTier == 2) R.string.player_badge_hi_res_lossless
                                else R.string.player_badge_lossless,
                            ),
                            style = Immersive.Caption.copy(fontWeight = FontWeight.Medium, color = pal.secondary),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        if (p.tracks.isNotEmpty()) {
            Spacer(Modifier.height(if (motion != null) 12.dp else 18.dp))
            DetailActionRow(
                playing = isThisContext && playing,
                shuffled = shuffled,
                smart = smart,
                saved = saved,
                canSave = !isLiked && !com.music.spotui.data.catalog.CatalogRuntime.isCatalogUri(p.uri),
                accent = pal.accent,
                onPlay = onPlay,
                onShuffle = onShuffle,
                onToggleSaved = onToggleSaved,
            )
        }
        }
    }
}

/**
 * BitChord's action row: a round Shuffle, the wide white Play pill, and a round "+" that puts the
 * album or playlist in the library (a check once it is there).
 */
@Composable
private fun DetailActionRow(
    playing: Boolean,
    shuffled: Boolean,
    smart: Boolean,
    saved: Boolean,
    canSave: Boolean,
    accent: Color,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onToggleSaved: () -> Unit,
) {
    val isLight = Immersive.isLight
    val disc = Modifier.size(46.dp).clip(CircleShape)
        .background(if (isLight) Color.White.copy(alpha = 0.88f) else Color.White.copy(alpha = 0.10f))
        .border(1.dp, if (isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.14f), CircleShape)
    val discIdleTint = if (isLight) Color(0xFF111114) else Color.White
    val playPillBg = if (isLight) Color(0xFF111114) else Color.White
    val playPillFg = if (isLight) Color.White else Color.Black
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = HeaderGutter),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(disc.immersiveClickable(onClick = onShuffle), contentAlignment = Alignment.Center) {
            Icon(
                if (smart) Icons.Rounded.AutoAwesome else Icons.Rounded.Shuffle,
                contentDescription = stringResource(R.string.immersive_shell_shuffle),
                tint = if (shuffled || smart) accent else discIdleTint,
                modifier = Modifier.size(22.dp),
            )
        }
        Row(
            Modifier.width(180.dp).height(46.dp).clip(CircleShape).background(playPillBg).immersiveClickable(onClick = onPlay),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = null, tint = playPillFg, modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(if (playing) R.string.immersive_detail_pause else R.string.immersive_shell_play),
                style = Immersive.BodyStrong.copy(color = playPillFg, fontSize = 17.sp),
            )
        }
        // A spacer where there is nothing to save, so Play keeps the middle.
        if (canSave) Box(disc.immersiveClickable(onClick = onToggleSaved), contentAlignment = Alignment.Center) {
            Icon(
                if (saved) Icons.Rounded.Check else Icons.Rounded.Add,
                contentDescription = stringResource(if (saved) R.string.immersive_detail_unsave else R.string.immersive_detail_save),
                tint = if (saved) accent else discIdleTint,
                modifier = Modifier.size(26.dp),
            )
        } else Spacer(Modifier.size(54.dp))
    }
}

/**
 * "About" under the header, after BitChord's: two lines that open on a tap, with a More / Less
 * link in the cover's accent. Links in a playlist's description stay links.
 */
@Composable
private fun AboutSection(
    title: String,
    text: String,
    pal: ContextVisualPalette,
    fadeBg: Color = Immersive.Page,
) {
    var expanded by remember(text) { mutableStateOf(false) }
    var clipped by remember(text) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 12.dp)) {
        if (title.isNotBlank()) {
            Text(
                text = title,
                style = Immersive.Headline.copy(fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.padding(start = Immersive.Gutter, end = Immersive.Gutter, top = 2.dp, bottom = 6.dp),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(
                    animationSpec = com.music.spotui.ui.immersive.motion.ImmersiveMotion.sizeSpring(
                        com.music.spotui.ui.look.rememberReduceMotion(),
                    ),
                )
                .padding(horizontal = Immersive.Gutter)
                .let { m -> if (clipped || expanded) m.clickable { expanded = !expanded } else m },
        ) {
            Text(
                text = com.music.spotui.ui.components.rememberLinkedText(text, pal.accent),
                style = Immersive.Subhead.copy(fontSize = 14.sp, lineHeight = 20.sp, color = pal.secondary),
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Clip,
                onTextLayout = { result -> if (!expanded) clipped = result.hasVisualOverflow },
                modifier = Modifier.fillMaxWidth(),
            )
            if (!expanded && clipped) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .background(
                            Brush.horizontalGradient(
                                0f to fadeBg.copy(alpha = 0f),
                                0.35f to fadeBg.copy(alpha = 0.92f),
                                1f to fadeBg,
                            ),
                        )
                        .padding(start = 24.dp),
                ) {
                    Text(
                        text = stringResource(R.string.album_bio_more),
                        style = Immersive.Subhead.copy(
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = Immersive.Text,
                        ),
                    )
                }
            }
        }
    }
}

/** The Liked Songs artwork: purple-to-blue gradient with a white heart. */
@Composable
private fun LikedSleeve(modifier: Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(SleeveShape)
            .background(Brush.linearGradient(listOf(Color(0xFF450AF5), Color(0xFF8E8EE5), Color(0xFFC4EFD9)))),
    ) {
        Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color.White, modifier = Modifier.fillMaxSize(0.4f))
    }
}

/** Picking the current sort again reverses its direction. */
@Composable
private fun TrackSortSheet(options: List<TrackSort>, sort: TrackOrder, coverUrl: String? = null, onDismiss: () -> Unit, onSort: (TrackOrder) -> Unit) {
    com.music.spotui.ui.immersive.sheets.ImmersivePopoverMenu(onDismiss = onDismiss, coverUrl = coverUrl, anchorTop = true) {
        val closePopover = com.music.spotui.ui.immersive.sheets.LocalPopoverDismiss.current
        val headerColor = if (com.music.spotui.ui.immersive.sheets.LocalImmersivePopoverLight.current) {
            Color(0xFF111114).copy(alpha = 0.56f)
        } else {
            Color.White.copy(alpha = 0.56f)
        }
        Text(
            text = stringResource(R.string.filter_and_sort_sort_section_title),
            style = Immersive.Caption.copy(color = headerColor),
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
        )
        for (option in options) {
            val selected = option == sort.sort
            com.music.spotui.ui.immersive.sheets.ImmersivePopoverRow(
                icon = if (selected) (if (sort.reversed) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward) else null,
                label = stringResource(option.label),
                tint = if (selected) Immersive.Accent else null,
            ) {
                onSort(if (selected) sort.copy(reversed = !sort.reversed) else TrackOrder(option))
                closePopover(onDismiss)
            }
        }
    }
}

/** Other available versions of the same album (Clean, Explicit, Deluxe, Remastered, etc.). */
@Composable
private fun AlbumEditionsShelf(
    navController: NavController,
    albumUri: String,
    albumName: String,
    artistName: String,
    artistUri: String? = null,
    currentExplicit: Boolean? = null,
) {
    val editions by produceState(
        initialValue = emptyList<com.music.spotui.data.api.AlbumEdition>(),
        key1 = albumUri,
        key2 = albumName,
        key3 = currentExplicit,
    ) {
        value = com.music.spotui.data.api.AlbumEditions.findFor(
            albumUri = albumUri,
            albumName = albumName,
            artistName = artistName,
            artistUri = artistUri,
            currentExplicit = currentExplicit,
        )
    }
    val reduceMotion = com.music.spotui.ui.look.rememberReduceMotion()
    androidx.compose.animation.AnimatedVisibility(
        visible = editions.isNotEmpty(),
        enter = if (reduceMotion) androidx.compose.animation.EnterTransition.None
        else androidx.compose.animation.fadeIn(
            com.music.spotui.ui.immersive.motion.ImmersiveMotion.fadeSpring(false),
        ) + androidx.compose.animation.expandVertically(
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        ),
        exit = androidx.compose.animation.ExitTransition.None,
    ) {
        ImmersiveShelf(title = "Other Versions", modifier = Modifier.padding(top = 20.dp)) {
            items(editions.size, key = { editions[it].uri }, contentType = { "shelf_card" }) { i ->
                val ed = editions[i]
                val meta = listOf(ed.badge, ed.year).filter { it.isNotBlank() }.joinToString(" · ")
                ImmersiveShelfCard(
                    title = ed.name,
                    subtitle = meta.ifBlank { ed.artists },
                    imageUrl = ed.coverUrl.ifBlank { null },
                    onClick = {
                        com.music.spotui.di.Haptics.light()
                        navController.navigate(albumRoute(ed.name, ed.artists, ed.id))
                    },
                )
            }
        }
    }
}

private data class FeaturedOnResult(
    val playlists: List<app.myspoti.api.Playlist> = emptyList(),
    val appearsOn: List<app.myspoti.api.Album> = emptyList(),
)

/** Other albums and singles by the primary artist. */
@Composable
private fun MoreByArtistShelf(
    navController: NavController,
    artistUri: String,
    artistName: String,
    currentAlbumUri: String,
) {
    val leadName = artistName.substringBefore(",").trim()
    if (!artistUri.startsWith("spotify:artist:") || leadName.isBlank()) return
    val response by produceState<com.music.spotui.data.api.Response<List<app.myspoti.api.Album>>>(
        initialValue = com.music.spotui.data.api.Response.Loading(),
        artistUri,
        currentAlbumUri,
    ) {
        val list = runCatching { MyspotiRuntime.api.catalog.discography(artistUri, limit = 16).items }
            .getOrDefault(emptyList())
            .filter { it.uri != currentAlbumUri }
            .distinctBy { it.uri }
            .take(12)
        value = com.music.spotui.data.api.Response.Success(list)
    }
    com.music.spotui.ui.immersive.components.ImmersiveResponseHandoff(
        response = response,
        modifier = Modifier.animateContentSize(
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        ),
        label = "moreByArtist",
        loading = {
            Box(Modifier.padding(top = 24.dp)) {
                com.music.spotui.ui.immersive.components.ImmersiveShelfSkeleton(index = 0)
            }
        },
        error = {},
        success = { albums ->
            if (albums.isEmpty()) return@ImmersiveResponseHandoff
            ImmersiveShelf(title = "More By $leadName", modifier = Modifier.padding(top = 24.dp)) {
                items(albums.size, key = { albums[it].uri }, contentType = { "shelf_card" }) { i ->
                    val a = albums[i]
                    val artists = a.artists.joinToString(", ") { it.name }.ifBlank { leadName }
                    ImmersiveShelfCard(
                        title = a.name,
                        subtitle = artists,
                        imageUrl = a.images.maxByOrNull { it.width ?: 0 }?.url,
                        onClick = { navController.navigate(albumRoute(a.name, artists, a.uri.substringAfterLast(':'))) },
                    )
                }
            }
        },
    )
}

/** Playlists & compilations featuring this artist. */
@Composable
private fun FeaturedOnShelf(
    navController: NavController,
    artistUri: String,
    artistName: String,
) {
    val leadName = artistName.substringBefore(",").trim()
    if (leadName.isBlank()) return
    val response by produceState<com.music.spotui.data.api.Response<FeaturedOnResult>>(
        initialValue = com.music.spotui.data.api.Response.Loading(),
        artistUri,
        leadName,
    ) {
        val result = coroutineScope {
            val playlistsDef = async {
                runCatching { MyspotiRuntime.api.search.playlists(leadName, limit = 10).items }
                    .getOrDefault(emptyList())
                    .distinctBy { it.uri }
            }
            val appearsOnDef = async {
                if (!artistUri.startsWith("spotify:artist:")) emptyList()
                else runCatching { MyspotiRuntime.api.catalog.appearsOn(artistUri) }
                    .getOrDefault(emptyList())
                    .distinctBy { it.uri }
                    .take(10)
            }
            FeaturedOnResult(playlists = playlistsDef.await(), appearsOn = appearsOnDef.await())
        }
        value = com.music.spotui.data.api.Response.Success(result)
    }
    com.music.spotui.ui.immersive.components.ImmersiveResponseHandoff(
        response = response,
        modifier = Modifier.animateContentSize(
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        ),
        label = "featuredOn",
        loading = {
            Box(Modifier.padding(top = 24.dp)) {
                com.music.spotui.ui.immersive.components.ImmersiveShelfSkeleton(index = 1)
            }
        },
        error = {},
        success = { data ->
            val playlists = data.playlists
            val appearsOn = data.appearsOn
            if (playlists.isEmpty() && appearsOn.isEmpty()) return@ImmersiveResponseHandoff
            ImmersiveShelf(title = "Featured On", modifier = Modifier.padding(top = 24.dp)) {
                if (playlists.isNotEmpty()) {
                    items(playlists.size, key = { playlists[it].uri }, contentType = { "shelf_card" }) { i ->
                        val pl = playlists[i]
                        ImmersiveShelfCard(
                            title = pl.name,
                            subtitle = pl.owner.orEmpty(),
                            imageUrl = pl.images.maxByOrNull { it.width ?: 0 }?.url,
                            onClick = {
                                navController.navigate(
                                    com.music.spotui.ui.navigation.playlistRoute(
                                        pl.uri.substringAfterLast(':'),
                                        pl.name,
                                    )
                                )
                            },
                        )
                    }
                } else {
                    items(appearsOn.size, key = { appearsOn[it].uri }, contentType = { "shelf_card" }) { i ->
                        val a = appearsOn[i]
                        val artists = a.artists.joinToString(", ") { it.name }
                        ImmersiveShelfCard(
                            title = a.name,
                            subtitle = artists,
                            imageUrl = a.images.maxByOrNull { it.width ?: 0 }?.url,
                            onClick = { navController.navigate(albumRoute(a.name, artists, a.uri.substringAfterLast(':'))) },
                        )
                    }
                }
            }
        },
    )
}

/** "More like this" under an album: the catalogue's similar albums, from its first song. */
@Composable
private fun SimilarAlbums(navController: NavController, firstTrackId: String, albumUri: String) {
    if (firstTrackId.isBlank()) return
    val response by produceState<com.music.spotui.data.api.Response<List<app.myspoti.api.Album>>>(
        initialValue = com.music.spotui.data.api.Response.Loading(),
        firstTrackId,
        albumUri,
    ) {
        val list = runCatching { MyspotiRuntime.api.catalog.similarAlbums("spotify:track:$firstTrackId", 12) }
            .getOrDefault(emptyList())
            .filter { it.uri != albumUri }
        value = com.music.spotui.data.api.Response.Success(list)
    }
    com.music.spotui.ui.immersive.components.ImmersiveResponseHandoff(
        response = response,
        modifier = Modifier.animateContentSize(
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        ),
        label = "similarAlbums",
        loading = {
            Box(Modifier.padding(top = 24.dp)) {
                com.music.spotui.ui.immersive.components.ImmersiveShelfSkeleton(index = 2)
            }
        },
        error = {},
        success = { albums ->
            if (albums.isEmpty()) return@ImmersiveResponseHandoff
            ImmersiveShelf(title = stringResource(R.string.more_like_this), modifier = Modifier.padding(top = 24.dp)) {
                items(albums.size, key = { albums[it].uri }, contentType = { "shelf_card" }) { i ->
                    val a = albums[i]
                    val artists = a.artists.joinToString(", ") { it.name }
                    ImmersiveShelfCard(
                        title = a.name,
                        subtitle = artists,
                        imageUrl = a.images.maxByOrNull { it.width ?: 0 }?.url,
                        onClick = { navController.navigate(albumRoute(a.name, artists, a.uri.substringAfterLast(':'))) },
                    )
                }
            }
        },
    )
}

private const val RECS_COUNT_SHOWN = 10

/** The suggestions under an own playlist: tap to listen, "+" to add, "Refresh" for others. */
private fun androidx.compose.foundation.lazy.LazyListScope.immersiveRecommended(
    vm: ContextViewModel, p: ContextPageModel, context: android.content.Context, currentSongId: Int,
) {
    item(key = "recs-title", contentType = "section_header") {
        LaunchedEffect(p.uri) { vm.loadRecs(p) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = Immersive.Gutter, end = 8.dp, top = 28.dp, bottom = 4.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.recommended_songs), style = Immersive.Headline)
                Text(
                    stringResource(if (p.tracks.isEmpty()) R.string.recommended_songs_from_name else R.string.recommended_songs_from_songs),
                    style = Immersive.Caption.copy(color = Immersive.TextSecondary),
                )
            }
            androidx.compose.material3.TextButton(onClick = { vm.loadRecs(p, refresh = true) }) {
                Text(stringResource(R.string.recommended_songs_refresh), color = Immersive.Accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    val recs = vm.recs.value
    if (recs == null) item(key = "recs-loading", contentType = "loading") {
        Column(Modifier.padding(horizontal = Immersive.Gutter)) {
            repeat(3) { ImmersiveShimmerBox(Modifier.fillMaxWidth().height(52.dp).padding(vertical = 4.dp), RoundedCornerShape(8.dp)) }
        }
    }
    else items(recs.take(RECS_COUNT_SHOWN), key = { "rec-" + it.spotifyTrackId }, contentType = { "rec_track" }) { song ->
        ImmersiveSongRow(
            song = song,
            playing = false,
            current = song.id == currentSongId,
            onClick = { SongPlayer.playSong(song.url, context, songs = listOf(song)) },
            onMore = null,
            modifier = immersiveItemPlacement(),
            trailing = {
                Icon(
                    androidx.compose.material.icons.Icons.Outlined.AddCircleOutline,
                    contentDescription = stringResource(R.string.recommended_songs_add),
                    tint = Immersive.Text,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .immersiveClickable(onClick = {
                            vm.takeRec(p, song)
                            com.music.spotui.data.api.SpotifySync.addTrackToPlaylist(context, p.uri.substringAfterLast(':'), song.spotifyTrackId) { ok ->
                                if (ok) vm.reload()
                                else android.widget.Toast.makeText(context, context.getString(R.string.playlist_change_refused), android.widget.Toast.LENGTH_SHORT).show()
                            }
                        })
                        .padding(8.dp),
                )
            },
        )
    }
}

/** A collaborative-playlist invitation for this page: "Join" over the list, as on the Classic page. */
@Composable
private fun InviteJoinBar(vm: ContextViewModel, p: ContextPageModel, modifier: Modifier) {
    val context = LocalContext.current
    val invite by com.music.spotui.data.api.InviteLinks.pending.collectAsStateWithLifecycle()
    var joining by remember { mutableStateOf(false) }
    val offered = invite?.takeIf { p.type == "playlist" && it.uri == p.uri && !vm.editableContext.value } ?: return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            // Floats over the list: glass, not an opaque card.
            .immersiveGlassSurface(RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Text(stringResource(R.string.playlist_invite_banner), style = Immersive.Body, modifier = Modifier.weight(1f).padding(end = 12.dp))
        androidx.compose.material3.Button(
            enabled = !joining,
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Immersive.Accent, contentColor = Color.White),
            onClick = {
                joining = true
                com.music.spotui.data.api.InviteLinks.join(context, offered, p) { ok ->
                    joining = false
                    if (ok) {
                        vm.editableContext.value = true
                        vm.contextSaved.value = true
                        SongPlayer.library[p.uri] = true
                        vm.reload()
                        android.widget.Toast.makeText(context, context.getString(R.string.playlist_invite_joined), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            },
        ) { Text(stringResource(R.string.playlist_invite_join), fontWeight = FontWeight.Bold) }
    }
}
