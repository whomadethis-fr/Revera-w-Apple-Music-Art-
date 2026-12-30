/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/PlayerHost.kt and PlayerState.kt at edc1e6f.
 * Modified for Myspoti, 2026-10.
 *
 * Changes: only the shape is kept (a player screen that is given plain state and a set of
 * actions, and knows nothing about the engine). The state is filled from Myspoti's
 * CurrentSongState, SongPlayer and PlayerViewModel, read-only, and every action does what the
 * Classic player's does.
 */
package com.music.spotui.ui.immersive.player

import androidx.lifecycle.repeatOnLifecycle
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import app.myspoti.engine.R
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.navigation.PlayerSheet
import com.music.spotui.ui.screens.SmartShuffle
import com.music.spotui.ui.screens.nowPlayingSong
import com.music.spotui.ui.viewmodel.PlayerViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Repeat modes, as [SongPlayer.repeatMode] reports them. */
object ImmersiveRepeat {
    const val OFF = 0
    const val ALL = 1
    const val ONE = 2
    const val ONCE = 3
}

/**
 * What the Immersive player draws, with no engine behind it. [positionMs] is a provider: the
 * scrubber and the time labels call it every frame, so the screen does not recompose for it.
 */
@Immutable
data class ImmersivePlayerState(
    val title: String = "",
    val artist: String = "",
    /** The Spotify id of the track behind [title] and [artist] (blank for other songs): their artists are looked up from it. */
    val trackId: String = "",
    val album: String = "",
    val coverUrl: String = "",
    val playing: Boolean = false,
    val buffering: Boolean = false,
    /** The playhead in milliseconds, read per frame (SongPlayer.getCurrentPosition()). */
    val positionMs: () -> Long = { 0L },
    val durationMs: Long = 0L,
    /**
     * The length of the song a seek moves, read at the drop. Not [durationMs]: during a mix that is
     * the outgoing song's, and it follows the engine a poll late.
     */
    val seekLengthMs: (() -> Long)? = null,
    val shuffle: Boolean = false,
    /** Smart shuffle is on for the list that plays. */
    val smart: Boolean = false,
    /** [ImmersiveRepeat]. */
    val repeatMode: Int = ImmersiveRepeat.OFF,
    val liked: Boolean = false,
    val isEpisode: Boolean = false,
    val explicit: Boolean = false,
    /** An ad break: the page publishes no track, a label stands in for the title. */
    val adPlaying: Boolean = false,
    /** The list the music plays from (playlist, album, Liked Songs…), or blank. */
    val contextName: String = "",
    /** Spotify URI of the playing context, used to navigate when tapping the header. */
    val contextUri: String = "",
    /** The other device the sound goes to, or null for this phone. */
    val deviceName: String? = null,
    /** The track as the options sheet wants it; null while nothing is known. */
    val song: SongsModel? = null,
    /**
     * A real crossfade going on: its outgoing cover is laid over [coverUrl] and the colours
     * blend; until half way [title], [artist] and the times are still the outgoing song's.
     */
    val blend: com.music.spotui.ui.components.SongBlend? = null,
    /** An AutoMix mix planned or playing (see [com.music.spotui.ui.components.rememberMixCue]), and its beat. */
    val mixCue: com.music.spotui.di.LocalPlayer.MixCue? = null,
    val mixPulse: com.music.spotui.ui.components.MixPulse? = null,
)

/** What the player does; nothing here touches the UI, the screen owns its sheets and panels. */
@Stable
class ImmersivePlayerActions(
    val playPause: () -> Unit = {},
    val next: () -> Unit = {},
    val previous: () -> Unit = {},
    val swipePrevious: () -> Unit = previous,
    val seekTo: (Long) -> Unit = {},
    val toggleShuffle: () -> Unit = {},
    val cycleRepeat: () -> Unit = {},
    val toggleLike: () -> Unit = {},
    /** Opens the album of the playing track. */
    val openAlbum: () -> Unit = {},
    /** Opens the artist of the playing track (a choice first when there are several). */
    val openArtist: () -> Unit = {},
    /** Opens one artist of the credit line directly. */
    val openArtistRef: (app.myspoti.api.ArtistRef) -> Unit = {},
    /** Opens the playing context (playlist/album/artist/liked), or null when non-tappable (e.g. Search). */
    val openContext: (() -> Unit)? = null,
    /** Closes the player (PlayerSheet.close()). */
    val close: () -> Unit = {},
)

/** The two, as [rememberImmersivePlayer] returns them. */
@Immutable
data class ImmersivePlayerBridge(val state: ImmersivePlayerState, val actions: ImmersivePlayerActions)

/**
 * Fills the player's state from Myspoti's playback (read-only) and wires its actions to the
 * same calls the Classic player makes. Needs the [navController] for the artist and album pages.
 */
@Composable
fun rememberImmersivePlayer(navController: NavController): ImmersivePlayerBridge {
    val vm: PlayerViewModel = viewModel()
    val context = LocalContext.current
    val np by SongPlayer.nowPlaying
    val title = vm.currentSongTitle.value
    val singer = vm.currentSongSinger.value
    val cover = vm.currentSongCoverUri.value
    val album = vm.currentSongAlbum.value
    val playing = vm.currentSongPlayingState.value
    val songId = vm.currentSongId.value
    val liked = com.music.spotui.radio.RadioPlayer.likedOr(vm.likeState.value)
    val shuffle = vm.shuffleState.value
    val smart = SmartShuffle.matchesContext(np.contextUri)
    val smartScope = rememberCoroutineScope()
    val repeat = SongPlayer.repeatMode.value
    val buffering = SongPlayer.isBuffering
    val adPlaying = SongPlayer.adPlaying
    val episode = SongPlayer.isEpisode
    val device = SongPlayer.activeDevice.value?.name

    // The length is plain data in the engine, not Compose state: asked again until it changes
    // (a track still loading reports 0), then left alone.
    var duration by remember { mutableLongStateOf(SongPlayer.getDuration()) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    // On screen only (it ran on in the background, every 1.5 s, for good).
    LaunchedEffect(songId, np.uri, lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                val d = SongPlayer.getDuration()
                if (d != duration) duration = d
                delay(if (d > 0L) 10_000L else 300L)
            }
        }
    }

    // The words follow what is heard: the song going out until half way through a crossfade.
    val blend = com.music.spotui.ui.components.rememberSongBlend()
    val outgoing = blend?.takeIf { it.outgoingWords }
    val mixCue = com.music.spotui.ui.components.rememberMixCue()
    val mixPulse = com.music.spotui.ui.components.rememberMixPulse(mixCue)
    val videoActive = com.music.spotui.video.ReveraMusicVideoController.active.value
    val videoPlaying = com.music.spotui.video.ReveraMusicVideoController.videoPlaying.value
    val videoDuration = com.music.spotui.video.ReveraMusicVideoController.videoDurationMs.longValue
    val confirmedTrackId = com.music.spotui.ui.viewmodel.confirmedTrackIdForDisplay(np.uri, songId)
    val resolvedCoverUrl = com.music.spotui.data.offline.OfflineStore.localCoverUri(confirmedTrackId)
        ?: app.myspoti.host.android.Covers.large(cover)
    val state = ImmersivePlayerState(
        title = outgoing?.song?.title ?: title,
        artist = outgoing?.song?.artist ?: singer,
        trackId = confirmedTrackId,
        album = album,
        coverUrl = resolvedCoverUrl,
        playing = if (videoActive) videoPlaying else playing,
        buffering = if (videoActive) !com.music.spotui.video.ReveraMusicVideoController.videoReady.value else buffering,
        positionMs = remember(outgoing, videoActive) {
            if (videoActive) ({ com.music.spotui.video.ReveraMusicVideoController.currentPositionMs() })
            else outgoing?.let { o -> { o.positionMs() } } ?: { SongPlayer.getCurrentPosition() }
        },
        durationMs = if (videoActive && videoDuration > 0L) videoDuration else (outgoing?.song?.durationMs ?: duration),
        seekLengthMs = SongPlayer::getDuration,
        shuffle = shuffle,
        smart = smart,
        repeatMode = repeat,
        liked = liked,
        isEpisode = episode,
        // The queue knows the current track's flag when the now-playing record does not (as in the queue rows).
        explicit = np.explicit || SongPlayer.engineQueue.value.current?.explicit == true,
        adPlaying = adPlaying,
        contextName = when {
            np.contextUri == "spotify:internal:search" || np.contextUri.startsWith("spotify:search:") -> "Search"
            else -> np.contextName.ifBlank { SongPlayer.knownContextName(np.contextUri) }.ifBlank { album }
        },
        contextUri = np.contextUri,
        deviceName = device,
        song = if (title.isBlank()) null else nowPlayingSong(vm),
        blend = blend,
        mixCue = mixCue,
        mixPulse = mixPulse,
    )

    val canOpenCtx = np.contextUri.isNotBlank() &&
        np.contextUri != "spotify:internal:search" &&
        !np.contextUri.startsWith("spotify:search:") &&
        (np.contextUri.startsWith("spotify:playlist:") ||
            np.contextUri.startsWith("spotify:album:") ||
            np.contextUri.startsWith("spotify:artist:") ||
            np.contextUri.contains(":collection"))

    // Read at the moment of the tap, not captured: the lambdas below live as long as the screen.
    val actions = remember(vm, navController, canOpenCtx, np.contextUri, np.contextName) {
        ImmersivePlayerActions(
            playPause = {
                if (com.music.spotui.video.ReveraMusicVideoController.active.value) {
                    com.music.spotui.video.ReveraMusicVideoController.togglePlayPause()
                } else {
                    val nowPlaying = vm.currentSongPlayingState.value
                    if (nowPlaying) SongPlayer.pause() else SongPlayer.play()
                    com.music.spotui.di.Graph.currentSongState.updatePlayingState(!nowPlaying)
                }
            },
            next = { SongPlayer.swipeNext() },
            previous = { SongPlayer.previous() },
            swipePrevious = { SongPlayer.swipePrevious() },
            seekTo = { SongPlayer.seekTo(it) },
            toggleShuffle = {
                val ctx = SongPlayer.nowPlaying.value.contextUri
                if (SmartShuffle.matchesContext(ctx)) {
                    SongPlayer.disableSmartShuffle(ctx)
                } else {
                    vm.updateShuffleState(!vm.shuffleState.value)
                }
            },
            cycleRepeat = { SongPlayer.cycleRepeat() },
            toggleLike = {
                val on = !com.music.spotui.radio.RadioPlayer.likedOr(vm.likeState.value)
                com.music.spotui.di.Haptics.favorite(on)
                vm.updateLikeState(on)
                if (on && !com.music.spotui.di.YtmRuntime.chosen && com.music.spotui.radio.RadioPlayer.current() == null)
                    Toast.makeText(context, context.getString(R.string.immersive_player_added_to_liked), Toast.LENGTH_SHORT).show()
            },
            openAlbum = {
                com.music.spotui.ui.screens.openNowPlayingAlbum(vm, vm.currentSongSinger.value, smartScope) { navController.navigate(it) }
            },
            openArtist = {
                vm.goToArtist(SongPlayer.currentTrackId, vm.currentSongSinger.value) { route -> navController.navigate(route) }
            },
            openArtistRef = { a -> navController.navigate(com.music.spotui.ui.components.ArtistChooser.routeOf(a)) },
            openContext = if (!canOpenCtx) null else ({
                val ctxUri = SongPlayer.nowPlaying.value.contextUri.ifBlank { np.contextUri }
                val tid = SongPlayer.currentTrackId
                com.music.spotui.ui.navigation.ContextScrollTarget.request(ctxUri, tid)
                PlayerSheet.close()
                when {
                    ctxUri.contains(":collection") -> navController.navigate(com.music.spotui.ui.navigation.Routes.Liked.route)
                    ctxUri.startsWith("spotify:playlist:") -> {
                        val pid = ctxUri.substringAfterLast(':')
                        val encodedName = android.net.Uri.encode(np.contextName)
                        navController.navigate("${com.music.spotui.ui.navigation.Routes.Playlist.route}/$pid?name=$encodedName")
                    }
                    ctxUri.startsWith("spotify:album:") -> {
                        val aid = ctxUri.substringAfterLast(':')
                        val encodedName = android.net.Uri.encode(np.contextName.ifBlank { "_" })
                        navController.navigate("${com.music.spotui.ui.navigation.Routes.Album.route}/$encodedName?id=$aid")
                    }
                    ctxUri.startsWith("spotify:artist:") -> {
                        val aid = ctxUri.substringAfterLast(':')
                        val encodedName = android.net.Uri.encode(np.contextName.ifBlank { "_" })
                        navController.navigate("${com.music.spotui.ui.navigation.Routes.Artist.route}/$encodedName?id=$aid")
                    }
                }
            }),
            close = { PlayerSheet.close() },
        )
    }
    return ImmersivePlayerBridge(state, actions)
}
