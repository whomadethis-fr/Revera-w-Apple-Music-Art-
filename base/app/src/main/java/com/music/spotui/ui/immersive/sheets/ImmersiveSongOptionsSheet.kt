package com.music.spotui.ui.immersive.sheets

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.ArrowCircleDown
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HeartBroken
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SortByAlpha
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import androidx.navigation.NavController
import app.myspoti.engine.R
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.preferences.EqualizerPref
import com.music.spotui.di.Haptics
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.AddToPlaylistSheet
import com.music.spotui.ui.components.CreditsSheet
import com.music.spotui.ui.components.DownloadBadge
import com.music.spotui.ui.components.PitchSpeedSheet
import com.music.spotui.ui.components.SavedInSheet
import com.music.spotui.ui.components.ShareTarget
import com.music.spotui.ui.components.SongQueue
import com.music.spotui.ui.components.SpeedSheet
import com.music.spotui.ui.components.SpotifyCode
import com.music.spotui.ui.components.formatSpeedPitchSummary
import com.music.spotui.ui.immersive.sheets.ImmersiveSleepTimerSheet as SleepTimerSheet
import com.music.spotui.ui.navigation.albumRoute
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * The Immersive three-dot track menu, styled 1:1 after BitChord's floating frosted-glass popover:
 * - Top 3-tile Quick Action row (Like · Dislike/Hide · Share)
 * - Grouped action rows with inset hairline separators and muted subtitles (album/artist/pitch)
 * - Includes unified synced Pitch & Speed control in the Now Playing menu.
 */
@Composable
fun ImmersiveSongOptionsSheet(
    song: SongsModel,
    navController: NavController,
    context: Context,
    onDismiss: () -> Unit,
    nowPlaying: Boolean = false,
    onOpenQueue: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    currentPlaylistId: String? = null,
    /** The player's lyrics panel is open: the translation row works on the lyrics it shows. */
    lyricsOpen: Boolean = false,
) {
    if (song.url.removePrefix("catalog:").startsWith("ytmusic:track:")) {
        com.music.spotui.ui.components.YtmSongMenu(song, navController, onDismiss, nowPlaying, onOpenQueue, currentPlaylistId)
        return
    }
    val playerViewModel: com.music.spotui.ui.viewmodel.PlayerViewModel =
        androidx.lifecycle.viewmodel.compose.viewModel()
    val liked = com.music.spotui.di.rememberTrackSaved(song.spotifyTrackId)
    var showSavedIn by remember { mutableStateOf(false) }
    var showAddTo by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showCredits by remember { mutableStateOf(false) }
    var showSpeed by remember { mutableStateOf(false) }
    var showPitchSpeed by remember { mutableStateOf(false) }
    var showMeaning by remember { mutableStateOf(false) }
    var showSources by remember { mutableStateOf(false) }
    var showNerd by remember { mutableStateOf(false) }
    var showQuality by remember { mutableStateOf(false) }
    var showDevices by remember { mutableStateOf(false) }
    var showAbLoop by remember { mutableStateOf(false) }
    var showPlaybackSource by remember { mutableStateOf(false) }
    var showLyricsSync by remember { mutableStateOf(false) }

    if (showPlaybackSource) { SoloistPlaybackSourceSheet(onDismiss = { showPlaybackSource = false; onDismiss() }); return }
    if (showLyricsSync) { com.music.spotui.ui.components.SoloistLyricsSyncSheet(onDismiss = { showLyricsSync = false; onDismiss() }); return }
    if (showAbLoop) { com.music.spotui.ui.components.AbLoopSheet(onDismiss = { showAbLoop = false; onDismiss() }); return }
    if (showQuality) { com.music.spotui.ui.components.QualitySheet(onDismiss = { showQuality = false; onDismiss() }); return }
    if (showDevices) { com.music.spotui.ui.components.DevicesSheet(onDismiss = { showDevices = false; onDismiss() }); return }
    if (showNerd) { com.music.spotui.ui.components.StatsForNerdsSheet(onDismiss = { showNerd = false; onDismiss() }); return }
    if (showSources) { com.music.spotui.ui.components.LyricsSourceSheet(onDismiss = { showSources = false; onDismiss() }); return }
    if (showCredits) { CreditsSheet(song = song, onDismiss = { showCredits = false; onDismiss() }); return }
    if (showMeaning) {
        ImmersiveMeaningSheet(song.spotifyTrackId, song.title, song.singer, null, coverUrl = song.coverUri) { showMeaning = false; onDismiss() }
        return
    }
    if (showPitchSpeed) { PitchSpeedSheet(onDismiss = { showPitchSpeed = false; onDismiss() }); return }
    if (showSpeed) { SpeedSheet(episode = song.url.startsWith("episode:"), onDismiss = { showSpeed = false; onDismiss() }); return }
    if (showSavedIn) { SavedInSheet(song = song, context = context, onDismiss = { showSavedIn = false; onDismiss() }); return }
    if (showAddTo) {
        AddToPlaylistSheet(song = song, context = context, onDismiss = { showAddTo = false; onDismiss() }, excludePlaylistId = currentPlaylistId)
        return
    }
    if (showSleep) { SleepTimerSheet(onDismiss = { showSleep = false; onDismiss() }); return }

    val hasId = song.spotifyTrackId.isNotBlank()
    val isRadio = nowPlaying && com.music.spotui.radio.RadioPlayer.current() != null
    val isEpisode = song.url.startsWith("episode:")
    val episodeKey = com.music.spotui.data.offline.episodeKeyOf(song)
    val downloadKey = episodeKey ?: song.spotifyTrackId
    val hidden = hasId && episodeKey == null && com.music.spotui.data.preferences.HiddenSongs.isHidden(song.spotifyTrackId)
    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    ImmersivePopoverMenu(onDismiss = onDismiss, coverUrl = song.coverUri) {
        val accent = LocalImmersiveSheetTint.current.accent
        val closePopover = LocalPopoverDismiss.current
        val dismissSmooth: () -> Unit = { closePopover(onDismiss) }

        // ── Group 1: BitChord Top 3-Tile Quick Action Row (Like · Dislike · Share) ──
        ImmersivePopoverQuickActions {
            ImmersivePopoverQuickAction(
                icon = if (liked) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                label = stringResource(if (liked) R.string.menu_quick_liked else R.string.menu_quick_like),
                tint = if (liked) accent else null,
                enabled = hasId,
            ) {
                Haptics.favorite(!liked)
                SongPlayer.setTrackSaved(song.spotifyTrackId, !liked)
                toast(context.getString(if (liked) R.string.snackbar_removed_from_liked_songs else R.string.snackbar_added_to_liked_songs))
            }
            ImmersivePopoverQuickAction(
                icon = Icons.Rounded.HeartBroken,
                label = stringResource(R.string.menu_quick_dislike),
                tint = if (hidden) accent else null,
                enabled = hasId && episodeKey == null,
            ) {
                Haptics.toggle(!hidden)
                if (hidden) com.music.spotui.data.preferences.HiddenSongs.show(context, song.spotifyTrackId)
                else SongPlayer.hideSong(song)
                dismissSmooth()
            }
            ImmersivePopoverQuickAction(
                icon = Icons.Rounded.Share,
                label = stringResource(R.string.context_menu_share),
                enabled = hasId || isRadio,
            ) {
                Haptics.light()
                closePopover {
                    if (isRadio) com.music.spotui.radio.RadioPlayer.share(context)
                    else SpotifyCode.show(ShareTarget("spotify:track:${song.spotifyTrackId}", song.title, song.singer, song.coverUri))
                    onDismiss()
                }
            }
        }

        // ── Group 2: Player Audio & Video Controls (Music Video + Synced Pitch & Speed + Sleep Timer + Equalizer) ──
        if (nowPlaying) {
            ImmersivePopoverSeparator()
            val mvMatch = com.music.spotui.video.ReveraMusicVideoController.currentMatch.value
            val mvActive = com.music.spotui.video.ReveraMusicVideoController.active.value
            if (!isRadio && !isEpisode && mvMatch != null && (com.music.spotui.data.preferences.MusicVideoPref.on || mvActive)) {
                ImmersivePopoverRow(
                    icon = if (mvActive) Icons.Rounded.MusicNote else Icons.Rounded.PlayCircleOutline,
                    label = stringResource(if (mvActive) R.string.music_video_switch_to_audio else R.string.music_video_switch_to_video),
                    subtitle = mvMatch.channel.takeIf { it.isNotBlank() },
                    tint = if (mvActive) accent else null,
                ) {
                    Haptics.tick()
                    if (mvActive) com.music.spotui.video.ReveraMusicVideoController.switchToAudio(resumePlayback = true)
                    else com.music.spotui.video.ReveraMusicVideoController.switchToVideo()
                    dismissSmooth()
                }
            }
            if (!isRadio && !isEpisode && song.spotifyTrackId.isNotBlank()) {
                val vqEnabled = com.music.spotui.data.preferences.VideoQueuePref.enabled
                ImmersivePopoverRow(
                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                    label = stringResource(R.string.settings_video_queue_only_title),
                    subtitle = if (vqEnabled) stringResource(R.string.music_video_video) else stringResource(R.string.music_video_song),
                    tint = if (vqEnabled) accent else null,
                ) {
                    val enableNext = !vqEnabled
                    Haptics.toggle(enableNext)
                    com.music.spotui.data.preferences.VideoQueuePref.setEnabled(context, enableNext)
                    if (enableNext && !com.music.spotui.video.ReveraMusicVideoController.queueOnlyActive) {
                        val uri = SongPlayer.nowPlaying.value.uri.ifBlank { "spotify:track:${song.spotifyTrackId}" }
                        val ctx = SongPlayer.nowPlaying.value.contextUri.ifBlank { null }
                        SongPlayer.playSong(
                            song = song.url.ifBlank { uri },
                            contextUri = ctx,
                            positionMs = SongPlayer.getCurrentPosition(),
                            askExtensions = false,
                        )
                    }
                    dismissSmooth()
                }
            }
            if (!isRadio) {
                if (isEpisode) {
                    ImmersivePopoverRow(
                        icon = Icons.Rounded.Speed,
                        label = stringResource(R.string.playback_speed),
                    ) { closePopover { showSpeed = true } }
                } else {
                    val activeRate = abs(EqualizerPref.speed - 1f) > 0.005f || abs(EqualizerPref.pitch - 1f) > 0.005f
                    ImmersivePopoverRow(
                        icon = Icons.Rounded.Tune,
                        label = stringResource(R.string.pitch_speed_title),
                        subtitle = formatSpeedPitchSummary(EqualizerPref.speed, EqualizerPref.pitch, EqualizerPref.pitchSpeedSynced),
                        tint = if (activeRate) accent else null,
                    ) { closePopover { showPitchSpeed = true } }
                }
            }
            val sleepEndsAt = SongPlayer.sleepEndsAt.value
            var sleepLeftMs by remember(sleepEndsAt) { mutableStateOf(SongPlayer.sleepRemainingMs()) }
            LaunchedEffect(sleepEndsAt) {
                if (sleepEndsAt == null) {
                    sleepLeftMs = null
                    return@LaunchedEffect
                }
                if (sleepEndsAt < 0L) {
                    sleepLeftMs = -1L
                    return@LaunchedEffect
                }
                while (true) {
                    val left = SongPlayer.sleepRemainingMs()
                    sleepLeftMs = left
                    if (left == null || left <= 0L) break
                    delay(1_000L)
                }
            }
            val sleepActive = sleepEndsAt != null && (sleepEndsAt < 0L || (sleepLeftMs ?: 0L) > 0L)
            val sleepSubtitle = when {
                sleepEndsAt == null -> null
                sleepEndsAt < 0L -> stringResource(R.string.sleep_timer_end_of_track_short)
                (sleepLeftMs ?: 0L) > 0L -> stringResource(R.string.sleep_timer_remaining, formatSleepCountdown(sleepLeftMs ?: 0L))
                else -> null
            }
            ImmersivePopoverRow(
                icon = Icons.Rounded.Bedtime,
                label = stringResource(R.string.context_menu_sleep_timer),
                subtitle = sleepSubtitle,
                tint = if (sleepActive) accent else null,
            ) { closePopover { showSleep = true } }
            if (!isRadio && com.music.spotui.di.LocalPlayer.active.value) {
                ImmersivePopoverRow(
                    icon = Icons.Rounded.GraphicEq,
                    label = stringResource(R.string.equalizer_title),
                ) {
                    closePopover {
                        onDismiss()
                        navController.navigate(com.music.spotui.ui.navigation.Routes.Equalizer.route)
                    }
                }
            }
        }

        // ── Group 3: Playlists ──
        ImmersivePopoverSeparator()
        ImmersivePopoverRow(
            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
            label = stringResource(R.string.context_menu_add_to_playlist),
            enabled = hasId,
        ) { closePopover { showSavedIn = true } }
        ImmersivePopoverRow(
            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
            label = stringResource(R.string.context_menu_add_to_another_playlist),
            enabled = hasId,
        ) { closePopover { showAddTo = true } }
        if (onRemoveFromPlaylist != null) {
            ImmersivePopoverRow(
                icon = Icons.Rounded.DeleteOutline,
                label = stringResource(R.string.context_menu_remove_from_playlist),
                enabled = hasId,
            ) {
                closePopover {
                    onDismiss()
                    onRemoveFromPlaylist()
                }
            }
        }

        // ── Group 4: Radio, Queue & Download ──
        ImmersivePopoverSeparator()
        ImmersivePopoverRow(
            icon = Icons.Rounded.Radio,
            label = stringResource(R.string.context_menu_go_to_song_radio),
            enabled = hasId,
        ) {
            closePopover {
                onDismiss()
                playerViewModel.goToSongRadio(
                    song.spotifyTrackId, song.title,
                    navigate = { route -> navController.navigate(route) },
                    onFailed = { toast(context.getString(R.string.song_radio_failed)) },
                )
            }
        }
        if (!nowPlaying) {
            ImmersivePopoverRow(
                icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                label = stringResource(R.string.context_menu_play_next),
                enabled = SongQueue.canQueue(song),
            ) {
                SongQueue.add(context, song, next = true)
                dismissSmooth()
            }
            ImmersivePopoverRow(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                label = stringResource(R.string.context_menu_add_to_queue),
                enabled = SongQueue.canQueue(song),
            ) {
                SongQueue.add(context, song)
                dismissSmooth()
            }
        } else if (onOpenQueue != null) {
            ImmersivePopoverRow(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                label = stringResource(R.string.context_menu_go_to_queue),
                enabled = !isRadio,
            ) {
                closePopover {
                    onDismiss()
                    onOpenQueue()
                }
            }
        }
        val offline = com.music.spotui.data.offline.OfflineStore.statusOf(downloadKey)
        when {
            offline == com.music.spotui.data.offline.OfflineStatus.Done -> ImmersivePopoverRow(
                icon = null,
                label = stringResource(R.string.context_menu_undownload),
                leading = { DownloadBadge(offline, size = 20.dp) },
            ) {
                val gone = if (episodeKey != null) {
                    com.music.spotui.data.offline.PodcastDownloader.remove(downloadKey)
                    true
                } else com.music.spotui.data.offline.OfflineCollections.removeSong(downloadKey)
                toast(if (gone) context.getString(R.string.toast_undownload) else com.music.spotui.data.offline.OfflineCollections.keptMessage(context, downloadKey))
                dismissSmooth()
            }
            offline == com.music.spotui.data.offline.OfflineStatus.Queued ||
                offline is com.music.spotui.data.offline.OfflineStatus.Downloading -> ImmersivePopoverRow(
                icon = null,
                label = stringResource(R.string.download_cancel),
                leading = { DownloadBadge(offline, size = 20.dp) },
            ) {
                if (episodeKey != null) com.music.spotui.data.offline.PodcastDownloader.cancel(downloadKey)
                else com.music.spotui.data.offline.OfflineDownloader.cancel(downloadKey)
                dismissSmooth()
            }
            else -> ImmersivePopoverRow(
                icon = Icons.Rounded.ArrowCircleDown,
                label = stringResource(R.string.context_menu_download),
                enabled = downloadKey.isNotBlank(),
                leading = if (offline != null) ({ DownloadBadge(offline, size = 20.dp) }) else null,
            ) {
                if (episodeKey != null) {
                    com.music.spotui.data.offline.PodcastDownloader.enqueue(song)
                } else com.music.spotui.ui.components.DownloadAsk.start(context) { q ->
                    com.music.spotui.data.offline.OfflineCollections.downloadSong(song, q)
                    Haptics.confirm()
                    toast(context.getString(R.string.download_notification_downloading))
                }
                dismissSmooth()
            }
        }

        // ── Group 5: Navigation & Song Info (BitChord subtitle style) ──
        ImmersivePopoverSeparator()
        ImmersivePopoverRow(
            icon = Icons.Rounded.Album,
            label = stringResource(R.string.context_menu_browse_album),
            subtitle = song.album.takeIf { it.isNotBlank() },
            enabled = !isRadio && (song.album.isNotBlank() || song.albumId.isNotBlank()),
        ) {
            closePopover {
                onDismiss()
                navController.navigate(albumRoute(song.album, song.singer, song.albumId))
            }
        }
        ImmersivePopoverRow(
            icon = Icons.Rounded.Mic,
            label = stringResource(R.string.context_menu_browse_artist),
            subtitle = song.singer.takeIf { it.isNotBlank() },
            enabled = !isRadio && song.singer.isNotBlank(),
        ) {
            closePopover {
                onDismiss()
                playerViewModel.goToArtist(song.spotifyTrackId, song.singer) { route -> navController.navigate(route) }
            }
        }
        ImmersivePopoverRow(
            icon = Icons.Rounded.Info,
            label = stringResource(R.string.track_credits),
            enabled = hasId,
        ) { closePopover { showCredits = true } }
        if (nowPlaying && hasId && !isEpisode && com.music.spotui.data.preferences.GeniusPref.on) {
            ImmersivePopoverRow(
                icon = Icons.Rounded.Lightbulb,
                label = stringResource(R.string.lyrics_meaning_title),
            ) { closePopover { showMeaning = true } }
        }

        // ── Group 6: Lyrics actions (when lyrics panel is open) ──
        if (nowPlaying && lyricsOpen) {
            val lyricsVm: com.music.spotui.ui.viewmodel.LyricsViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
            val lyricsState = lyricsVm.state.collectAsState().value
            val lyrics = lyricsState as? com.music.spotui.ui.viewmodel.LyricsViewModel.State.Loaded
            val target = com.music.spotui.data.preferences.getLyricTranslateLang(context)
                .ifBlank { java.util.Locale.getDefault().language.ifBlank { "en" } }
            val sameLanguage = lyrics?.sourceLanguage?.substringBefore('-')
                ?.equals(target.substringBefore('-'), ignoreCase = true) == true
            if (lyrics != null || lyricsState !is com.music.spotui.ui.viewmodel.LyricsViewModel.State.Loading) {
                ImmersivePopoverSeparator()
            }
            if (lyrics != null) {
                ImmersivePopoverRow(Icons.Rounded.Share, stringResource(R.string.lyrics_share)) {
                    lyricsVm.startSelecting()
                    dismissSmooth()
                }
            }
            if (lyrics != null && !sameLanguage) {
                ImmersivePopoverRow(
                    Icons.Rounded.Translate,
                    stringResource(if (lyrics.showTranslation) R.string.lyrics_fullscreen_translate_button_enabled_readout_value else R.string.lyrics_fullscreen_context_menu_main_page_translate_lyrics_action),
                ) {
                    lyricsVm.toggleTranslation(target)
                    dismissSmooth()
                }
            }
            if (lyrics != null && lyrics.lyrics.hasRomanization) {
                val on = com.music.spotui.data.preferences.LyricsRomanizationPref.on
                ImmersivePopoverRow(
                    Icons.Rounded.SortByAlpha,
                    stringResource(R.string.lyrics_romanization),
                    tint = if (on) accent else null,
                ) {
                    com.music.spotui.data.preferences.LyricsRomanizationPref.set(context, !on)
                    dismissSmooth()
                }
            }
            if (lyricsState !is com.music.spotui.ui.viewmodel.LyricsViewModel.State.Loading) {
                ImmersivePopoverRow(Icons.Rounded.SwapHoriz, stringResource(R.string.lyrics_other_source)) { closePopover { showSources = true } }
            }
        }

        // ── Group 7: Loop, Diagnostics & Account Controls ──
        ImmersivePopoverSeparator()
        if (nowPlaying) {
            val soloistState by com.music.spotui.soloist.SoloistEngine.state.collectAsState()
            val soloistActive = SongPlayer.isUsingSoloistNow()
            val lyricsOffsetMs by com.music.spotui.soloist.SoloistEngine.lyricsOffsetMs.collectAsState()
            LaunchedEffect(soloistActive) {
                if (soloistActive) com.music.spotui.soloist.SoloistEngine.loadLyricsOffset(context)
            }
            val canSwitchSource = SongPlayer.canSwitchPlaybackSourceWithSoloist()
            if (canSwitchSource) {
                ImmersivePopoverRow(
                    icon = Icons.Rounded.SwapHoriz,
                    label = "Playback Source",
                    value = SongPlayer.currentPlaybackSourceLabel(),
                    tint = if (soloistActive) accent else null,
                ) { closePopover { showPlaybackSource = true } }
            }
            if (soloistActive) {
                ImmersivePopoverRow(
                    icon = Icons.Rounded.GraphicEq,
                    label = "Soloist Quality",
                    value = com.music.spotui.soloist.SoloistEngine.compactQualityLabel(context),
                    tint = if (soloistState.isLossless) accent else null,
                ) { closePopover { showQuality = true } }
                ImmersivePopoverRow(
                    icon = Icons.Rounded.Tune,
                    label = "Lyrics Sync",
                    value = com.music.spotui.soloist.SoloistEngine.formatLyricsOffset(lyricsOffsetMs),
                    tint = if (lyricsOffsetMs != 0L) accent else null,
                ) { closePopover { showLyricsSync = true } }
            }
            val ab = SongPlayer.abLoop.value
            ImmersivePopoverRow(
                icon = Icons.Rounded.Repeat,
                label = stringResource(R.string.ab_loop_title),
                tint = if (ab.aMs != null || ab.bMs != null) accent else null,
            ) { closePopover { showAbLoop = true } }
            if (!soloistActive) {
                val currentQualityLabel = com.music.spotui.ui.components.playingSourceLabel().takeIf { it.isNotBlank() }
                ImmersivePopoverRow(
                    icon = Icons.Rounded.GraphicEq,
                    label = stringResource(R.string.quality_sheet_title),
                    subtitle = currentQualityLabel,
                ) { closePopover { showQuality = true } }
            }
            if (!com.music.spotui.data.preferences.PlayerCapsulePref.shown) {
                ImmersivePopoverRow(Icons.Rounded.Devices, stringResource(R.string.listen_on)) { closePopover { showDevices = true } }
            }
            ImmersivePopoverRow(Icons.Rounded.Analytics, stringResource(R.string.nerd_title)) { closePopover { showNerd = true } }
            val isTrackCached by produceState(false, song.spotifyTrackId, song.url, isRadio) {
                value = if (isRadio) false else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.music.spotui.data.offline.ExtStreamCache.isTrackCached(context, song.spotifyTrackId, song.url)
                }
            }
            if (!isRadio && isTrackCached) {
                ImmersivePopoverRow(
                    icon = Icons.Rounded.DeleteOutline,
                    label = "Remove from cache",
                ) {
                    val appCtx = context.applicationContext
                    app.myspoti.host.android.MyspotiRuntime.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        val removed = com.music.spotui.data.offline.ExtStreamCache.removeTrackFromCache(
                            appCtx,
                            song.spotifyTrackId,
                            song.url,
                        )
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            Toast.makeText(
                                appCtx,
                                if (removed) "Removed from cache" else "Track is not cached",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                    Haptics.confirm()
                    dismissSmooth()
                }
            }
        }
        if (hasId && !isRadio) {
            ImmersivePopoverRow(Icons.Rounded.ContentCopy, stringResource(R.string.copy_link)) {
                SpotifyCode.copyLink(context, "spotify:track:${song.spotifyTrackId}")
                dismissSmooth()
            }
        }
        if (isEpisode) {
            val episodeUri = "spotify:episode:" + song.url.removePrefix("episode:")
            val saved by produceState<Boolean?>(null, episodeUri) {
                value = runCatching { app.myspoti.host.android.MyspotiRuntime.api.library.contains(listOf(episodeUri)).single() }.getOrNull()
            }
            ImmersivePopoverRow(
                Icons.Rounded.Bookmark,
                stringResource(if (saved == true) R.string.episode_unsave else R.string.episode_save),
                enabled = saved != null,
            ) {
                val save = saved != true
                app.myspoti.host.android.MyspotiRuntime.scope.launch {
                    runCatching { app.myspoti.host.android.MyspotiRuntime.api.podcasts.setEpisodeSaved(episodeUri, save) }
                }
                Haptics.confirm()
                dismissSmooth()
            }
        }
        val trackUri = "spotify:track:${song.spotifyTrackId}"
        val excluded by produceState<Boolean?>(null, trackUri) {
            value = if (!hasId) null else runCatching { app.myspoti.host.android.MyspotiRuntime.api.extras.isExcludedFromTaste(listOf(trackUri)).single() }.getOrNull()
        }
        ImmersivePopoverRow(
            Icons.Rounded.Block,
            stringResource(if (excluded == true) R.string.include_taste else R.string.exclude_taste),
            enabled = hasId && excluded != null,
        ) {
            val exclude = excluded != true
            app.myspoti.host.android.MyspotiRuntime.scope.launch {
                runCatching { app.myspoti.host.android.MyspotiRuntime.api.extras.setExcludedFromTaste(trackUri, exclude) }
            }
            Haptics.confirm()
            dismissSmooth()
        }
        val artistBan by produceState<Pair<String, Boolean>?>(null, trackUri) {
            if (!hasId) return@produceState
            val api = app.myspoti.host.android.MyspotiRuntime.api
            value = runCatching {
                val artist = api.catalog.track(trackUri).artists.first().uri
                artist to api.extras.isArtistBanned(listOf(artist)).single()
            }.getOrNull()
        }
        ImmersivePopoverRow(
            Icons.Rounded.Block,
            stringResource(if (artistBan?.second == true) R.string.artist_unban else R.string.artist_ban),
            enabled = artistBan != null,
        ) {
            val (artist, banned) = artistBan ?: return@ImmersivePopoverRow
            app.myspoti.host.android.MyspotiRuntime.scope.launch {
                runCatching { app.myspoti.host.android.MyspotiRuntime.api.extras.setArtistBanned(artist, !banned) }
            }
            toast(context.getString(if (banned) R.string.artist_unbanned else R.string.artist_banned, song.singer.substringBefore(",").trim()))
            Haptics.confirm()
            dismissSmooth()
        }

        // Extension entries
        if (hasId) com.music.spotui.extensions.ExtensionMenuEntries(
            app.myspoti.extensions.Surface.TRACK_MENU, trackUri, song.title, song.singer, onDone = dismissSmooth,
        )
    }
}

@Composable
private fun SoloistPlaybackSourceSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val usingSoloist = SongPlayer.isUsingSoloistNow()
    val altLabel = SongPlayer.availableAlternatePlaybackSourceLabel() ?: return
    ImmersiveSheet(onDismiss = onDismiss) {
        ImmersiveSheetTitle(
            title = "Playback Source",
            subtitle = "Choose which engine handles playback",
        )
        ImmersiveSheetDivider()
        ImmersiveSheetOption(
            label = "Soloist",
            detail = "Lossless FLAC & direct Spotify Connect engine",
            selected = usingSoloist,
            onClick = {
                Haptics.toggle(true)
                SongPlayer.switchPlaybackSource(toSoloist = true)
                Toast.makeText(context, "Switched playback to Soloist", Toast.LENGTH_SHORT).show()
                onDismiss()
            },
        )
        ImmersiveSheetOption(
            label = altLabel,
            detail = "Pauses Soloist and hands off track & position cleanly",
            selected = !usingSoloist,
            onClick = {
                Haptics.toggle(false)
                SongPlayer.switchPlaybackSource(toSoloist = false)
                Toast.makeText(context, "Switched playback to $altLabel", Toast.LENGTH_SHORT).show()
                onDismiss()
            },
        )
    }
}

