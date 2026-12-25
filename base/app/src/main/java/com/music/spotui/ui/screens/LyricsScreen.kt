package com.music.spotui.ui.screens

import com.music.spotui.ui.components.secondaryClick
import com.music.spotui.ui.look.lastPress
import com.music.spotui.ui.look.tapTime
import com.music.spotui.ui.look.toSwept
import com.music.spotui.ui.components.pressable
import androidx.compose.ui.res.stringResource

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.rounded.Abc
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import com.music.spotui.data.entity.LyricWord
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.music.spotui.data.api.LyricsApi
import com.music.spotui.data.entity.LyricLine
import com.music.spotui.data.entity.Lyrics
import com.music.spotui.data.preferences.LyricsRomanizationPref
import com.music.spotui.data.preferences.getLyricTranslateLang
import com.music.spotui.data.preferences.isLyricsExtraSources
import com.music.spotui.data.preferences.setLyricsExtraSources
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.rememberFrameClock
import com.music.spotui.ui.components.shareLyricLines
import com.music.spotui.ui.viewmodel.LyricsViewModel
import app.myspoti.engine.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.util.Locale

/**
 * Spotify's lyrics, as the official Android app shows them: the lyrics card in the
 * Now Playing scroll and the full-screen view, both on the track's own colour
 * (color-lyrics `colors`). Sung and current lines are in the highlight colour,
 * upcoming lines in the text colour; tapping a line seeks to it.
 */

/** WCAG contrast ratio of two colours (1 = the same, 21 = black on white). */
private fun contrast(a: Color, b: Color): Float {
    val la = a.luminance(); val lb = b.luminance()
    return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
}

/** Playback position, re-read on every frame while playing (smooth word highlight). */
@Composable
private fun rememberPosition(running: Boolean): () -> Long {
    val frame = rememberFrameClock(running, fps = 30)
    return remember(frame) {
        // What is heard: Bluetooth plays it a little later than the player is.
        { frame.value; (SongPlayer.getCurrentPosition() - com.music.spotui.di.OutputLag.ms()).coerceAtLeast(0L) }
    }
}

/**
 * How early a line turns current and a word lights, the same for both: words lit only when sung,
 * after their line had turned current early, looked late next to line-timed lyrics (reported).
 */
private const val LINE_LEAD_MS = 150L

private fun activeIndexFor(lyrics: Lyrics, positionMs: Long): Int {
    if (!lyrics.synced) return -1
    // Binary search: last line starting at or before the position.
    var lo = 0
    var hi = lyrics.lines.size - 1
    var found = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (lyrics.lines[mid].timeMs <= positionMs + LINE_LEAD_MS) { found = mid; lo = mid + 1 } else hi = mid - 1
    }
    return found
}

/** Seek to a tapped synced line and make sure we're playing. */
private fun jumpTo(timeMs: Long) {
    com.music.spotui.di.Haptics.click()
    SongPlayer.logLyricJump(timeMs)
    SongPlayer.seekTo(timeMs)
    if (!SongPlayer.isPlaying()) SongPlayer.play()
}

@Composable
internal fun rememberLyricsState(vm: LyricsViewModel, title: String, artist: String, hold: Boolean = false): LyricsViewModel.State {
    // currentTrackId is plain data, not Compose state: the playing item's uri re-runs the load on a skip.
    val playingUri = SongPlayer.nowPlaying.value.uri
    // The lyrics extensions changed (one installed, removed…): the song is read again from the new set.
    val sources by com.music.spotui.data.api.LyricsApi.sourcesTick.collectAsState()
    var seen by remember { mutableStateOf(sources) }
    LaunchedEffect(title, artist, playingUri, SongPlayer.currentTrackId, sources, hold) {
        // The first half of a mix: the words of the song going out stay, the new song's load after it.
        if (hold) return@LaunchedEffect
        val again = seen != sources
        seen = sources
        SongPlayer.currentLyricsTrack()?.let { vm.load(it, force = again) }
    }
    return vm.state.collectAsState().value
}

/**
 * The screen stays on while [active] (the lyrics shown and the song playing), unless turned off in
 * the settings ([com.music.spotui.data.preferences.LyricsKeepAwakePref]). Both looks. For
 * [LYRICS_AWAKE_MS] after the last touch, or with no limit while the phone charges: a phone left
 * on a table with the lyrics open stayed lit (and drew them) until its battery ran out.
 */
@Composable
internal fun KeepScreenOnForLyrics(active: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    val on = active && com.music.spotui.data.preferences.LyricsKeepAwakePref.on
    LaunchedEffect(view, on) {
        if (!on) return@LaunchedEffect
        val battery = view.context.getSystemService(android.os.BatteryManager::class.java)
        try {
            while (true) {
                val charging = runCatching { battery?.isCharging == true }.getOrDefault(false)
                val touchedAt = com.music.spotui.ui.components.UserTouch.lastAt.value
                val left = LYRICS_AWAKE_MS - (android.os.SystemClock.uptimeMillis() - touchedAt)
                view.keepScreenOn = charging || left > 0
                // Looked at again at the limit, a touch, or now and then for the charger.
                kotlinx.coroutines.withTimeoutOrNull(if (!charging && left > 0) left else LYRICS_AWAKE_RECHECK_MS) {
                    com.music.spotui.ui.components.UserTouch.lastAt.first { it != touchedAt }
                }
            }
        } finally { view.keepScreenOn = false }
    }
}

/** The lyrics keep the screen on this long after the last touch (see [KeepScreenOnForLyrics]). */
private const val LYRICS_AWAKE_MS = 10 * 60_000L
/** How often a kept screen looks whether the phone was put on or off its charger. */
private const val LYRICS_AWAKE_RECHECK_MS = 60_000L

/**
 * The line being sung and the one after it, for the picture-in-picture window ([SongPip]): both
 * null while the song has no synced lyrics (or none were found).
 */
@Composable
internal fun rememberPipLyricLines(title: String, artist: String): Pair<String?, String?> {
    val state = rememberLyricsState(viewModel(), title, artist)
    val l = (state as? LyricsViewModel.State.Loaded)?.lyrics?.takeIf { it.synced } ?: return null to null
    val position = rememberPosition(com.music.spotui.di.Graph.currentSongState.playingState.value)
    val active by remember(l) { derivedStateOf { activeIndexFor(l, position()) } }
    val now = l.lines.getOrNull(active)?.text?.takeIf { it.isNotBlank() }
    val next = l.lines.drop(active + 1).firstOrNull { it.text.isNotBlank() }?.text
    return now to next
}
