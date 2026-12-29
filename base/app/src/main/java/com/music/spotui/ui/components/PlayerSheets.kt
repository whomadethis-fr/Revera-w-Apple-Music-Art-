package com.music.spotui.ui.components
import app.myspoti.host.android.AppLog

import com.music.spotui.ui.theme.tone
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.AppMuted

import androidx.compose.ui.res.stringResource
import app.myspoti.engine.R

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Delete
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import com.music.spotui.ui.navigation.isImmersive
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.preferences.OutputLabelPref
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.immersive.player.rememberPlayerVolume
import com.music.spotui.ui.immersive.sheets.ImmersiveSheet
import com.music.spotui.ui.immersive.sheets.LocalImmersiveSheetLight
import com.music.spotui.ui.screens.ExplicitBadge

private val Green: Color get() = com.music.spotui.ui.theme.AppAccent
private val SheetColor: androidx.compose.ui.graphics.Color get() = tone(0xFF282828)

/**
 * The ground of a queue row at rest: the sheet's own colour, nothing on the Immersive glass
 * sheet (an opaque row there is a dark stripe across the glass).
 */
private val RowGround: androidx.compose.ui.graphics.Color
    @Composable get() = if (isImmersive()) androidx.compose.ui.graphics.Color.Transparent else SheetColor

/**
 * Name of the output playing now: the Connect device, else the headphones this phone
 * plays into (their Bluetooth name), else "This phone".
 */
@Composable
fun activeDeviceLabel(): String {
    val context = androidx.compose.ui.platform.LocalContext.current
    com.music.spotui.connect.ConnectDeviceCache.revision // subscribe Compose readers
    com.music.spotui.cast.CastPlayback.device.value?.let { dev ->
        val n = dev.name.trim()
        if (n.isNotEmpty() && !n.contains("searching", ignoreCase = true) && n != "..." && !n.equals("unknown", ignoreCase = true)) return n
    }
    SongPlayer.activeDevice.value?.let { dev ->
        val resolved = com.music.spotui.connect.ConnectDeviceCache.resolveName(context, dev.id, dev.name, dev.type)
        if (resolved.isNotBlank()) return resolved
    }
    val route = rememberAudioRoute()
    return when (route.kind) {
        AudioRoute.Kind.SPEAKER -> OutputLabelPref.speakerLabel(stringResource(R.string.connect_phone_is_self))
        AudioRoute.Kind.BLUETOOTH -> OutputLabelPref.headphonesLabel(route.name, stringResource(R.string.label_bluetooth))
        AudioRoute.Kind.WIRED -> OutputLabelPref.headphonesLabel("", stringResource(R.string.headphones))
        AudioRoute.Kind.USB_DAC -> OutputLabelPref.headphonesLabel(route.name, stringResource(R.string.nerd_output_usb))
        AudioRoute.Kind.CAR -> OutputLabelPref.headphonesLabel(route.name, "Car Audio")
    }
}

/** The icon of the output playing now, matching [activeDeviceLabel]: a phone when this phone plays. */
@Composable
fun activeDeviceIcon(): ImageVector {
    if (com.music.spotui.cast.CastPlayback.device.value != null) return Icons.Default.Cast
    SongPlayer.activeDevice.value?.let { return deviceIcon(it.type) }
    return when (rememberAudioRoute().kind) {
        AudioRoute.Kind.SPEAKER -> Icons.Default.Smartphone
        AudioRoute.Kind.BLUETOOTH -> Icons.Default.Bluetooth
        AudioRoute.Kind.WIRED -> Icons.Default.Headphones
        AudioRoute.Kind.USB_DAC -> Icons.Default.Headphones
        AudioRoute.Kind.CAR -> Icons.Default.DirectionsCar
    }
}

/**
 * Where the sound comes from while Myspoti's own player plays a song (an extension's stream: its
 * name and the quality it announced; a download; Spotify's codec and bitrate), shown under the
 * output device. Spotify music has a label even before codec and bitrate are known.
 */
@Composable
fun playingSourceLabel(): String {
    val uri = SongPlayer.nowPlaying.value.uri
    val answers = com.music.spotui.extensions.ExtensionAudio.answers.intValue
    val downloaded = stringResource(R.string.player_source_downloaded)
    // A source picked in the quality sheet for this session: said, discreetly, at the line's end.
    val temporary = com.music.spotui.extensions.Extensions.sessionSource.collectAsState().value?.let { stringResource(R.string.source_pick_tag) }
    if (SongPlayer.routing) return ""
    val soloistState by com.music.spotui.soloist.SoloistEngine.state.collectAsState()
    if (!soloistState.bypassed &&
        SongPlayer.isUsingSoloistNow() &&
        soloistState.running && soloistState.loggedIn && (soloistState.active || soloistState.playing)
    ) {
        return "SOLOIST"
    }
    val label = if (!com.music.spotui.di.LocalPlayer.active.value) spotifyQualityLabel(uri) else remember(uri, answers, downloaded) {
        com.music.spotui.di.LocalPlayer.current()?.let { com.music.spotui.extensions.ExtensionAudio.sourceLabel(it, downloaded) }.orEmpty()
    }
    return if (temporary == null || label.isBlank() || uri.startsWith("spotify:episode:")) label else "$label · $temporary"
}

/** How many times (every 2 s, about half a minute) the page is asked for the stream it plays. */
private const val QUALITY_TRIES = 15

/** Keep the source's tap target while waiting for its codec and bitrate. */
@Composable
private fun spotifyQualityLabel(uri: String): String {
    if (SongPlayer.activeDevice.value != null || uri.isBlank() ||
        com.music.spotui.cast.CastPlayback.device.value != null) return ""
    // Start with fresh quality state on a track change, not the previous stream's bitrate.
    return key(uri) {
        val details by androidx.compose.runtime.produceState("") {
            repeat(QUALITY_TRIES) { i ->
                kotlinx.coroutines.delay(if (i == 0) 1500L else 2000L)
                val (bitrate, mime) = app.myspoti.host.android.MyspotiRuntime.spotify.player.audioInfo()
                if (bitrate > 0) { value = "${codecName(mime)} · ${bitrate / 1000} kbit/s"; return@produceState }
            }
        }
        formatSpotifySourceLabel(uri, details, stringResource(R.string.sources_account), stringResource(R.string.player_source_spotify))
    }
}

internal fun formatSpotifySourceLabel(uri: String, details: String, name: String, qualityFormat: String): String = when {
    details.isNotBlank() -> qualityFormat.format(details)
    uri.startsWith("spotify:track:") && uri.length > "spotify:track:".length -> name
    else -> ""
}

/** The name of the extension streaming the song playing, for the mini player; null otherwise (see [playingSourceLabel]). */
@Composable
fun playingExtensionName(): String? {
    val uri = SongPlayer.nowPlaying.value.uri
    val answers = com.music.spotui.extensions.ExtensionAudio.answers.intValue
    if (!com.music.spotui.di.LocalPlayer.active.value || SongPlayer.routing) return null
    return remember(uri, answers) { com.music.spotui.di.LocalPlayer.current()?.let(com.music.spotui.extensions.ExtensionAudio::streamedBy) }
}

private fun deviceIcon(type: String): ImageVector = when (type.uppercase()) {
    "SMARTPHONE", "TABLET" -> Icons.Default.Smartphone
    "SPEAKER", "AVR", "STB", "AUDIO_DONGLE", "CAST_AUDIO" -> Icons.Default.Speaker
    "TV", "CAST_VIDEO", "GAME_CONSOLE" -> Icons.Default.Tv
    else -> Icons.Default.Computer
}

// ── Connect: where the music plays ──

private sealed class OutputRenameTarget {
    data class Speaker(val defaultLabel: String) : OutputRenameTarget()
    data class Headphones(val rawName: String, val defaultLabel: String) : OutputRenameTarget()
    data class ConnectDevice(val deviceId: String, val type: String, val detectedLabel: String) : OutputRenameTarget()
}

private fun friendlyConnectSubtitle(type: String): String = when (type.uppercase()) {
    "COMPUTER" -> "Spotify Connect · Computer"
    "SPEAKER" -> "Spotify Connect · Speaker"
    "TV" -> "Spotify Connect · TV"
    "SMARTPHONE" -> "Spotify Connect · Phone"
    "TABLET" -> "Spotify Connect · Tablet"
    "AVR" -> "Spotify Connect · Receiver"
    "AUDIO_DONGLE" -> "Spotify Connect · Audio"
    "CAST_VIDEO", "CAST_AUDIO" -> "Spotify Connect · Cast"
    "AUTOMOBILE" -> "Spotify Connect · Car"
    else -> "Spotify Connect"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesSheet(onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val connectRev = com.music.spotui.connect.ConnectDeviceCache.revision
    val liveDevices = if (app.myspoti.host.android.MyspotiRuntime.isStarted) {
        app.myspoti.host.android.MyspotiRuntime.spotify.devices.devices.collectAsStateWithLifecycle().value
    } else emptyList()
    var refreshedDevices by remember { mutableStateOf<List<SongPlayer.ConnectDevice>?>(null) }
    var quality by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<OutputRenameTarget?>(null) }
    val spotifyReady by app.myspoti.host.android.MyspotiRuntime.spotify.ready.collectAsStateWithLifecycle()
    LaunchedEffect(Unit, spotifyReady) { refreshedDevices = SongPlayer.devices() }
    val devices = remember(liveDevices, refreshedDevices, connectRev) {
        when {
            liveDevices.isNotEmpty() -> liveDevices.map {
                val own = it.local || com.music.spotui.soloist.SoloistEngine.isOwnDevice(it.id, it.name)
                val resolvedName = if (own) {
                    it.name
                } else {
                    com.music.spotui.connect.ConnectDeviceCache.observeAndResolve(
                        context = context,
                        id = it.id,
                        rawName = it.name,
                        type = it.type,
                        isActive = it.active,
                        isSelf = false,
                    )
                }
                SongPlayer.ConnectDevice(it.id, resolvedName, it.type, own, it.active)
            }.sortedWith(compareByDescending<SongPlayer.ConnectDevice> { it.isSelf }.thenBy { it.name })
            refreshedDevices != null -> refreshedDevices!!.map { d ->
                if (d.isSelf) d else d.copy(
                    name = com.music.spotui.connect.ConnectDeviceCache.resolveName(context, d.id, d.name, d.type),
                )
            }
            else -> emptyList()
        }
    }
    val cachedRemoteDevices = remember(devices, connectRev) {
        val liveIds = devices.mapTo(HashSet()) { it.id }
        com.music.spotui.connect.ConnectDeviceCache.recentConnectedRemote(
            context = context,
            excludingIds = liveIds,
            limit = 5,
        ).filterNot { saved ->
            com.music.spotui.soloist.SoloistEngine.isOwnDevice(saved.id, saved.displayName())
        }.map { saved ->
            SongPlayer.ConnectDevice(
                id = saved.id,
                name = saved.displayName(),
                type = saved.type,
                isSelf = false,
                isActive = false,
            )
        }
    }
    val remote = SongPlayer.activeDevice.value
    val casting = com.music.spotui.cast.CastPlayback.device.value
    val route = rememberAudioRoute()
    val headphones = remote == null && casting == null && route.kind != AudioRoute.Kind.SPEAKER
    val speakerActive = remote == null && casting == null && route.kind == AudioRoute.Kind.SPEAKER
    val speakerFallback = stringResource(R.string.connect_phone_is_self)
    val speakerName = OutputLabelPref.speakerLabel(speakerFallback)
    val speakerDefault = OutputLabelPref.defaultSpeakerName(speakerFallback)
    val rawHpName = if (route.kind == AudioRoute.Kind.WIRED) "" else route.name
    val hpFallback = when (route.kind) {
        AudioRoute.Kind.BLUETOOTH -> stringResource(R.string.label_bluetooth)
        AudioRoute.Kind.USB_DAC -> stringResource(R.string.nerd_output_usb)
        AudioRoute.Kind.CAR -> "Car Audio"
        else -> stringResource(R.string.headphones)
    }
    val hpName = OutputLabelPref.headphonesLabel(rawHpName, hpFallback)
    val hpDefault = rawHpName.trim().ifBlank { hpFallback }

    if (quality) QualitySheet(onDismiss = { quality = false })
    renameTarget?.let { target ->
        OutputLabelRenameDialog(
            target = target,
            onDismiss = { renameTarget = null },
        )
    }

    if (isImmersive()) {
        val soloistState by com.music.spotui.soloist.SoloistEngine.state.collectAsStateWithLifecycle()
        val soloistActive = !com.music.spotui.di.LocalPlayer.active.value &&
            remote == null &&
            !soloistState.bypassed &&
            soloistState.running && soloistState.loggedIn && (soloistState.active || soloistState.playing)
        val volume = rememberPlayerVolume()
        val pipelineSubtitle = remember(soloistActive, soloistState.codec, soloistState.bitrateBps, soloistState.sampleRateHz, soloistState.isFloatPcm) {
            val rate = soloistState.sampleRateHz.takeIf { it > 0 } ?: com.music.spotui.soloist.SoloistAudio.sampleRateHz
            val isFloat = if (soloistState.sampleRateHz > 0) soloistState.isFloatPcm else com.music.spotui.soloist.SoloistAudio.isFloatPcm
            when {
                soloistActive && rate > 0 -> {
                    val pcm = if (isFloat) "32-bit float" else "16-bit PCM"
                    val khz = "%.1f kHz".format(java.util.Locale.US, rate / 1000.0)
                    "$pcm · $khz"
                }
                soloistActive -> com.music.spotui.soloist.SoloistEngine.compactQualityLabel(context)
                else -> null
            }
        } ?: stringResource(streamingLabel(com.music.spotui.data.preferences.getStreamingQuality(context, com.music.spotui.data.DataSaver.metered)))

        ImmersiveSheet(
            onDismiss = onDismiss,
            imageUrl = Graph.currentSongState.coverUri.value,
            maxHeightFraction = 0.88f,
        ) {
            val sheetLight = LocalImmersiveSheetLight.current
            val ink = if (sheetLight) Color(0xFF111114) else Color.White
            val muted = ink.copy(alpha = 0.58f)
            val list = devices
            val self = if (com.music.spotui.soloist.SoloistEngine.shouldRouteSpotify) {
                list.firstOrNull { it.isSelf && com.music.spotui.soloist.SoloistEngine.isOwnDevice(it.id, it.name) }
                    ?: list.firstOrNull { it.isSelf }
            } else {
                list.firstOrNull { it.isSelf && !com.music.spotui.soloist.SoloistEngine.isOwnDevice(it.id, it.name) }
                    ?: list.firstOrNull { it.isSelf }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 18.dp),
            ) {
                Text(
                    text = stringResource(R.string.audio_output_title),
                    color = ink,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )

                // Phone speaker card (tappable + rename pencil)
                val connectSelfHint = self?.name?.takeIf { it.isNotBlank() }?.let { "Spotify Connect · $it" }
                BitChordOutputCard(
                    icon = Icons.Default.Smartphone,
                    title = speakerName,
                    subtitle = if (speakerActive) stringResource(R.string.audio_output_playing_here) else connectSelfHint,
                    active = speakerActive,
                    ink = ink,
                    onEdit = { renameTarget = OutputRenameTarget.Speaker(speakerDefault) },
                    onClick = {
                        when {
                            casting != null -> com.music.spotui.cast.CastPlayback.stop(back = true)
                            remote != null -> self?.let { SongPlayer.transferTo(it) }
                            headphones -> AudioRoute.pickOutput(context)
                        }
                        if (!speakerActive) onDismiss()
                    },
                )

                // Connected headphones / Bluetooth / USB DAC card (tappable + rename pencil)
                if (route.kind != AudioRoute.Kind.SPEAKER) {
                    BitChordOutputCard(
                        icon = Icons.Default.Headphones,
                        title = hpName,
                        subtitle = if (headphones) stringResource(R.string.audio_output_playing_here)
                            else if (route.kind == AudioRoute.Kind.BLUETOOTH) stringResource(R.string.label_bluetooth) else null,
                        active = headphones,
                        ink = ink,
                        onEdit = { renameTarget = OutputRenameTarget.Headphones(rawHpName, hpDefault) },
                        onClick = {
                            when {
                                casting != null -> com.music.spotui.cast.CastPlayback.stop(back = true)
                                remote != null -> self?.let { SongPlayer.transferTo(it) }
                                else -> AudioRoute.pickOutput(context)
                            }
                            if (!headphones) onDismiss()
                        },
                    )
                }

                // Spotify Connect devices
                list.filter { !it.isSelf }.forEach { d ->
                    val active = d.isActive && casting == null
                    BitChordOutputCard(
                        icon = deviceIcon(d.type),
                        title = d.name,
                        subtitle = if (active) stringResource(R.string.audio_output_playing_here) else friendlyConnectSubtitle(d.type),
                        active = active,
                        ink = ink,
                        onEdit = {
                            renameTarget = OutputRenameTarget.ConnectDevice(
                                deviceId = d.id,
                                type = d.type,
                                detectedLabel = com.music.spotui.connect.ConnectDeviceCache.detectedName(context, d.id, d.name),
                            )
                        },
                        onClick = {
                            if (!active) SongPlayer.transferTo(d)
                            onDismiss()
                        },
                    )
                }

                // Recently connected Connect devices preserved with friendly names
                cachedRemoteDevices.forEach { saved ->
                    BitChordOutputCard(
                        icon = deviceIcon(saved.type),
                        title = saved.name,
                        subtitle = stringResource(R.string.audio_output_saved_device),
                        active = false,
                        ink = ink,
                        onEdit = {
                            renameTarget = OutputRenameTarget.ConnectDevice(
                                deviceId = saved.id,
                                type = saved.type,
                                detectedLabel = com.music.spotui.connect.ConnectDeviceCache.detectedName(context, saved.id, saved.name),
                            )
                        },
                        onClick = {
                            SongPlayer.transferTo(saved)
                            onDismiss()
                        },
                    )
                }

                // LAN Connect + Chromecast devices (styled as matching BitChord glass cards)
                com.music.spotui.connect.LanDeviceRows()
                com.music.spotui.cast.CastDeviceRows(onDismiss)

                // Bluetooth system output picker card
                BitChordOutputCard(
                    icon = Icons.Default.Bluetooth,
                    title = stringResource(R.string.label_bluetooth),
                    subtitle = stringResource(R.string.audio_output_bluetooth_subtitle),
                    active = false,
                    ink = ink,
                    onClick = { AudioRoute.openBluetooth(context) },
                )

                // Inline BitChord volume slider card
                BitChordVolumeCard(
                    level = volume.shown,
                    ink = ink,
                    onChange = { volume.drag(it) },
                    onRelease = { volume.release() },
                )

                // Audio Pipeline card -> opens QualitySheet
                BitChordOutputCard(
                    icon = Icons.Rounded.GraphicEq,
                    title = stringResource(R.string.audio_output_pipeline_title),
                    subtitle = pipelineSubtitle,
                    active = false,
                    ink = ink,
                    onClick = { quality = true },
                )

                // Jam card (monochrome translucent glass)
                JamSectionImmersive(ink = ink, muted = muted, onDismiss = onDismiss)
            }
        }
        return
    }

    com.music.spotui.ui.components.LookSheet(onDismissRequest = onDismiss, containerColor = SheetColor) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                stringResource(R.string.listen_on),
                color = AppText, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            // The output playing now, the song, and its quality (tap: what plays, and change it).
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(16.dp)).background(tone(0xFF333333)).padding(16.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(activeDeviceLabel(), color = AppText, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        val soloistState by com.music.spotui.soloist.SoloistEngine.state.collectAsState()
                        val soloistActive = soloistState.running && soloistState.loggedIn && (soloistState.active || soloistState.playing)
                        if (remote == null) Text(
                            if (soloistActive) com.music.spotui.soloist.SoloistEngine.compactQualityLabel(context)
                            else stringResource(streamingLabel(com.music.spotui.data.preferences.getStreamingQuality(context, com.music.spotui.data.DataSaver.metered))),
                            color = Color(0xFFDDDDDD), fontSize = 12.sp, fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF4A4A4A))
                                .clickable { quality = true }.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    val title = Graph.currentSongState.title.value
                    if (title.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Icon(Icons.Default.Equalizer, null, tint = Green, modifier = Modifier.size(16.dp))
                        Text("$title — ${Graph.currentSongState.singer.value}", color = Green, fontSize = 14.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
                    }
                }
                Icon(
                    when {
                        casting != null -> Icons.Default.Cast
                        remote != null -> deviceIcon(remote.type)
                        headphones -> Icons.Default.Headphones
                        else -> Icons.Default.Smartphone
                    },
                    contentDescription = null, tint = Green, modifier = Modifier.padding(start = 12.dp).size(40.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
            val list = devices
            val self = list.firstOrNull { it.isSelf }
            if (remote != null || headphones) DeviceRow(Icons.Default.Smartphone, speakerName, self?.name?.takeIf { it.isNotBlank() }?.let { "Spotify Connect · $it" }) {
                if (remote != null) self?.let { SongPlayer.transferTo(it) } else AudioRoute.pickOutput(context)
                onDismiss()
            }
            if (remote != null && route.kind != AudioRoute.Kind.SPEAKER || headphones) DeviceRow(
                Icons.Default.Headphones,
                hpName,
                if (route.kind == AudioRoute.Kind.BLUETOOTH) stringResource(R.string.label_bluetooth) else null,
                current = headphones,
            ) {
                if (remote != null) self?.let { SongPlayer.transferTo(it) } else AudioRoute.pickOutput(context)
                onDismiss()
            }
            list.filter { !it.isSelf && !it.isActive }.forEach { d ->
                DeviceRow(
                    icon = deviceIcon(d.type),
                    name = d.name,
                    detail = friendlyConnectSubtitle(d.type),
                    onEdit = {
                        renameTarget = OutputRenameTarget.ConnectDevice(
                            deviceId = d.id,
                            type = d.type,
                            detectedLabel = com.music.spotui.connect.ConnectDeviceCache.detectedName(context, d.id, d.name),
                        )
                    },
                ) { SongPlayer.transferTo(d); onDismiss() }
            }
            cachedRemoteDevices.forEach { saved ->
                DeviceRow(
                    icon = deviceIcon(saved.type),
                    name = saved.name,
                    detail = stringResource(R.string.audio_output_saved_device),
                    onEdit = {
                        renameTarget = OutputRenameTarget.ConnectDevice(
                            deviceId = saved.id,
                            type = saved.type,
                            detectedLabel = com.music.spotui.connect.ConnectDeviceCache.detectedName(context, saved.id, saved.name),
                        )
                    },
                ) { SongPlayer.transferTo(saved); onDismiss() }
            }
            if (list.none { !it.isSelf } && cachedRemoteDevices.isEmpty() && !headphones && remote == null && com.music.spotui.cast.CastDiscovery.devices.isEmpty() &&
                com.music.spotui.connect.LanDiscovery.devices.isEmpty() && casting == null)
                Text(stringResource(R.string.no_devices), color = AppText.copy(alpha = 0.7f), modifier = Modifier.padding(20.dp))
            com.music.spotui.connect.LanDeviceRows()
            com.music.spotui.cast.CastDeviceRows(onDismiss)
            JamSection(onDismiss)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(12.dp)).background(tone(0xFF333333))
                    .clickable { AudioRoute.openBluetooth(context) }.padding(14.dp),
            ) {
                Icon(Icons.Default.Bluetooth, null, tint = Green, modifier = Modifier.size(26.dp))
                Text(stringResource(R.string.label_bluetooth), color = Green, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun BitChordOutputCard(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    active: Boolean,
    ink: Color,
    onEdit: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val cardFill = ink.copy(alpha = if (active) 0.14f else 0.08f)
    val badgeFill = ink.copy(alpha = if (active) 0.17f else 0.10f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(cardFill)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(badgeFill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = ink,
                fontSize = 16.5.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = ink.copy(alpha = 0.58f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onEdit != null) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onEdit),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = null,
                    tint = ink.copy(alpha = 0.52f),
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        Icon(
            imageVector = if (active) Icons.Rounded.Check else Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = ink.copy(alpha = if (active) 0.96f else 0.44f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun BitChordVolumeCard(
    level: Float,
    ink: Color,
    onChange: (Float) -> Unit,
    onRelease: () -> Unit,
) {
    val clamped = level.coerceIn(0f, 1f)
    var barWidthPx by remember { mutableStateOf(1f) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(ink.copy(alpha = 0.08f))
            .padding(horizontal = 18.dp, vertical = 17.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.VolumeUp,
            contentDescription = null,
            tint = ink.copy(alpha = 0.72f),
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(14.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(24.dp)
                .onSizeChanged { if (it.width > 0) barWidthPx = it.width.toFloat() }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        onChange((offset.x / barWidthPx).coerceIn(0f, 1f))
                        onRelease()
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = { onRelease() },
                        onDragCancel = { onRelease() },
                    ) { change, _ ->
                        change.consume()
                        onChange((change.position.x / barWidthPx).coerceIn(0f, 1f))
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(ink.copy(alpha = 0.22f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(clamped)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(ink.copy(alpha = 0.94f)),
                )
            }
        }
    }
}

@Composable
private fun OutputLabelRenameDialog(
    target: OutputRenameTarget,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val immersive = isImmersive()
    val ink = if (immersive && com.music.spotui.ui.immersive.Immersive.isLight && !com.music.spotui.ui.navigation.PlayerSheet.open.value) {
        Color(0xFF111114)
    } else if (immersive) {
        Color.White
    } else {
        AppText
    }
    val muted = if (immersive) ink.copy(alpha = 0.62f) else AppMuted
    val initial = when (target) {
        is OutputRenameTarget.Speaker -> OutputLabelPref.customSpeakerLabel()
        is OutputRenameTarget.Headphones -> OutputLabelPref.customHeadphonesLabel(target.rawName)
        is OutputRenameTarget.ConnectDevice -> com.music.spotui.connect.ConnectDeviceCache.customName(context, target.deviceId)
    }
    val defaultName = when (target) {
        is OutputRenameTarget.Speaker -> target.defaultLabel
        is OutputRenameTarget.Headphones -> target.defaultLabel
        is OutputRenameTarget.ConnectDevice -> target.detectedLabel
    }
    val titleRes = when (target) {
        is OutputRenameTarget.Speaker -> R.string.audio_output_rename_speaker
        is OutputRenameTarget.Headphones -> R.string.audio_output_rename_headphones
        is OutputRenameTarget.ConnectDevice -> R.string.audio_output_rename_connect
    }
    var draft by remember(target) { mutableStateOf(initial) }

    fun save(value: String) {
        when (target) {
            is OutputRenameTarget.Speaker -> OutputLabelPref.setSpeakerLabel(context, value)
            is OutputRenameTarget.Headphones -> OutputLabelPref.setHeadphonesLabel(context, target.rawName, value)
            is OutputRenameTarget.ConnectDevice -> com.music.spotui.connect.ConnectDeviceCache.setCustomName(
                context = context,
                id = target.deviceId,
                customName = value,
                type = target.type,
                detectedName = target.detectedLabel,
            )
        }
        onDismiss()
    }

    LookAlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tone(0xFF282828),
        title = { Text(stringResource(titleRes), color = ink, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.audio_output_rename_hint, defaultName),
                    color = muted,
                    fontSize = 13.sp,
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 42) draft = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.audio_output_rename_placeholder), color = muted) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ink.copy(alpha = 0.72f),
                        unfocusedBorderColor = ink.copy(alpha = 0.25f),
                        focusedTextColor = ink,
                        unfocusedTextColor = ink,
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { save(draft) }) {
                Text(stringResource(R.string.audio_output_rename_save), color = ink, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row {
                if (initial.isNotBlank()) {
                    TextButton(onClick = { save("") }) {
                        Text(stringResource(R.string.audio_output_rename_reset), color = muted)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.add_to_playlist_button_cancel), color = muted)
                }
            }
        },
    )
}

@Composable
private fun DeviceRow(
    icon: ImageVector,
    name: String,
    detail: String?,
    current: Boolean = false,
    onEdit: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (current) Green else AppText, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = if (current) Green else AppText, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (detail != null) Text(detail, color = AppMuted, fontSize = 13.sp)
        }
        if (onEdit != null) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onEdit),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Edit, contentDescription = null, tint = AppMuted, modifier = Modifier.size(16.dp))
            }
        }
    }
}

internal fun streamingLabel(q: com.music.spotui.data.preferences.StreamingQuality): Int = when (q) {
    com.music.spotui.data.preferences.StreamingQuality.AUTO -> R.string.quality_streaming_auto
    com.music.spotui.data.preferences.StreamingQuality.LOW -> R.string.quality_streaming_low
    com.music.spotui.data.preferences.StreamingQuality.NORMAL -> R.string.quality_streaming_normal
    com.music.spotui.data.preferences.StreamingQuality.HIGH -> R.string.quality_streaming_high
    com.music.spotui.data.preferences.StreamingQuality.VERY_HIGH -> R.string.quality_streaming_very_high
}

/** The sound quality page: what plays now (codec and bitrate, the downloaded file, or what an extension announced), and the setting. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualitySheet(onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val local = com.music.spotui.di.LocalPlayer.active.value
    val soloistState by com.music.spotui.soloist.SoloistEngine.state.collectAsState()
    val soloistActive = !local &&
        SongPlayer.activeDevice.value == null &&
        !soloistState.bypassed &&
        soloistState.running && soloistState.loggedIn &&
        (soloistState.active || soloistState.playing)
    val sourceLabel = if (local && com.music.spotui.di.LocalPlayer.current()?.uri?.scheme == "file") playingSourceLabel() else ""
    val answers = com.music.spotui.extensions.ExtensionAudio.answers.intValue
    val now by androidx.compose.runtime.produceState<String?>(null, local, answers, soloistActive, soloistState.codec, soloistState.bitrateBps, soloistState.sampleRateHz) {
        value = when {
            soloistActive -> com.music.spotui.soloist.SoloistEngine.detailedQualityLabel(context)
            local -> {
                val t = com.music.spotui.di.LocalPlayer.current()
                val file = t?.let { com.music.spotui.data.offline.OfflineStore.byLocalId(it.id) }
                file?.let { "${it.file.substringAfterLast('.').uppercase()} · ${it.source}" }
                    ?: t?.uri?.takeIf { it.scheme == com.music.spotui.extensions.ExtensionAudio.SCHEME }
                        ?.let { com.music.spotui.extensions.ExtensionAudio.qualityOf(it.lastPathSegment.orEmpty()) }
                    ?: ""
            }
            else -> {
                val (bitrate, mime) = app.myspoti.host.android.MyspotiRuntime.spotify.player.audioInfo()
                if (bitrate <= 0) "" else "${codecName(mime)} · ${bitrate / 1000} kbit/s"
            }
        }
    }

    if (isImmersive()) {
        ImmersiveSheet(
            onDismiss = onDismiss,
            imageUrl = Graph.currentSongState.coverUri.value,
            maxHeightFraction = 0.85f,
        ) {
            val sheetLight = LocalImmersiveSheetLight.current
            val ink = if (sheetLight) Color(0xFF111114) else Color.White
            val muted = ink.copy(alpha = 0.58f)
            Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = if (soloistActive) "Soloist (Beta) Quality" else stringResource(R.string.audio_output_pipeline_title),
                        color = ink,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (soloistActive) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFFFFB74D).copy(alpha = 0.18f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text("BETA", color = if (sheetLight) Color(0xFFB26A00) else Color(0xFFFFC168), fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Live audio pipeline summary card
                val text = now
                val summary = when {
                    text == null -> "…"
                    text.isBlank() -> stringResource(R.string.quality_now_unknown)
                    else -> text
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 5.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(ink.copy(alpha = 0.10f))
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                ) {
                    Box(
                        modifier = Modifier.size(42.dp).clip(CircleShape).background(ink.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(summary, color = ink, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                        val detailLine = when {
                            soloistActive -> stringResource(R.string.soloist_premium_only_note)
                            sourceLabel.isNotBlank() -> sourceLabel
                            else -> activeDeviceLabel()
                        }
                        Text(detailLine, color = muted, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                val extId = if (local) com.music.spotui.di.LocalPlayer.current()?.uri
                    ?.takeIf { it.scheme == com.music.spotui.extensions.ExtensionAudio.SCHEME }?.lastPathSegment else null
                var why by remember { androidx.compose.runtime.mutableStateOf(false) }
                if (extId != null) {
                    BitChordOutputCard(
                        icon = Icons.Default.Equalizer,
                        title = stringResource(R.string.why_source_title),
                        subtitle = null,
                        active = false,
                        ink = ink,
                        onClick = { why = true },
                    )
                    if (why) WhySourceSheet(extId, detectedLabel(com.music.spotui.di.LocalPlayer.audioFormat())) { why = false }
                }

                SourcePicker(Modifier.padding(top = 10.dp))
                if (soloistActive) {
                    SoloistQualityPickerImmersive(ink = ink, muted = muted, modifier = Modifier.padding(top = 10.dp))
                    Text(
                        text = stringResource(R.string.soloist_lyrics_disclaimer),
                        color = muted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                } else if (!local) {
                    StreamingQualityPicker(
                        Modifier.padding(top = 12.dp),
                        cellular = com.music.spotui.data.DataSaver.metered,
                        title = if (com.music.spotui.data.DataSaver.metered) R.string.quality_streaming_cell_title else R.string.quality_streaming_wifi_title,
                    )
                }
            }
        }
        return
    }

    com.music.spotui.ui.components.LookSheet(onDismissRequest = onDismiss, containerColor = SheetColor) {
        Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                if (soloistActive) "Soloist (Beta) Quality" else stringResource(R.string.quality_sheet_title),
                color = AppText, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            val text = now
            Text(
                when {
                    text == null -> "…"
                    text.isBlank() -> stringResource(R.string.quality_now_unknown)
                    else -> stringResource(R.string.quality_now, text)
                },
                color = Green, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            if (sourceLabel.isNotBlank()) {
                Text(sourceLabel, color = AppText, fontSize = 15.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            }
            val extId = if (local) com.music.spotui.di.LocalPlayer.current()?.uri
                ?.takeIf { it.scheme == com.music.spotui.extensions.ExtensionAudio.SCHEME }?.lastPathSegment else null
            var why by remember { androidx.compose.runtime.mutableStateOf(false) }
            if (extId != null) {
                Text(stringResource(R.string.why_source_title), color = AppText, fontSize = 15.sp,
                    modifier = Modifier.fillMaxWidth().clickable { why = true }.padding(horizontal = 20.dp, vertical = 12.dp))
                if (why) WhySourceSheet(extId, detectedLabel(com.music.spotui.di.LocalPlayer.audioFormat())) { why = false }
            }
            SourcePicker(Modifier.padding(top = 12.dp))
            if (soloistActive) {
                SoloistQualityPicker(Modifier.padding(top = 12.dp))
            } else if (!local) {
                StreamingQualityPicker(Modifier.padding(top = 12.dp), cellular = com.music.spotui.data.DataSaver.metered,
                    title = if (com.music.spotui.data.DataSaver.metered) R.string.quality_streaming_cell_title else R.string.quality_streaming_wifi_title)
            }
        }
    }
}

@Composable
private fun SoloistQualityPickerImmersive(ink: Color, muted: Color, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var selected by remember { mutableStateOf(com.music.spotui.soloist.SoloistEngine.quality(context)) }
    val tiers = listOf(
        Triple(com.music.spotui.soloist.SoloistEngine.QUALITY_LOSSLESS, "Lossless", "FLAC · up to 24-bit / 44.1 kHz"),
        Triple(com.music.spotui.soloist.SoloistEngine.QUALITY_VERY_HIGH, "Very High", "Ogg Vorbis · 320 kbit/s"),
        Triple(com.music.spotui.soloist.SoloistEngine.QUALITY_HIGH, "High", "Ogg Vorbis · 160 kbit/s"),
        Triple(com.music.spotui.soloist.SoloistEngine.QUALITY_NORMAL, "Normal", "Ogg Vorbis · 96 kbit/s"),
    )
    Column(modifier.fillMaxWidth()) {
        Text(
            "SOLOIST (BETA) STREAMING QUALITY",
            color = muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )
        tiers.forEach { (level, title, detail) ->
            val current = selected == level
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(ink.copy(alpha = if (current) 0.14f else 0.07f))
                    .clickable {
                        if (!current) {
                            com.music.spotui.di.Haptics.light()
                            selected = level
                            com.music.spotui.soloist.SoloistEngine.setQuality(context, level)
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        color = ink,
                        fontSize = 15.5.sp,
                        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                    )
                    Text(detail, color = muted, fontSize = 12.5.sp)
                }
                if (current) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = ink.copy(alpha = 0.95f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SoloistQualityPicker(modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var selected by remember { mutableStateOf(com.music.spotui.soloist.SoloistEngine.quality(context)) }
    val tiers = listOf(
        Triple(com.music.spotui.soloist.SoloistEngine.QUALITY_LOSSLESS, "Lossless", "FLAC · up to 24-bit / 44.1 kHz"),
        Triple(com.music.spotui.soloist.SoloistEngine.QUALITY_VERY_HIGH, "Very High", "Ogg Vorbis · 320 kbit/s"),
        Triple(com.music.spotui.soloist.SoloistEngine.QUALITY_HIGH, "High", "Ogg Vorbis · 160 kbit/s"),
        Triple(com.music.spotui.soloist.SoloistEngine.QUALITY_NORMAL, "Normal", "Ogg Vorbis · 96 kbit/s"),
    )
    Column(modifier.fillMaxWidth()) {
        Text(
            "SOLOIST (BETA) STREAMING QUALITY",
            color = AppMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )
        tiers.forEach { (level, title, detail) ->
            val current = selected == level
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (!current) {
                            com.music.spotui.di.Haptics.light()
                            selected = level
                            com.music.spotui.soloist.SoloistEngine.setQuality(context, level)
                        }
                    }
                    .padding(horizontal = 20.dp, vertical = 11.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        color = if (current) Green else AppText,
                        fontSize = 15.sp,
                        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    Text(detail, color = AppMuted, fontSize = 12.sp)
                }
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (current) Green else Color.Transparent),
                )
            }
        }
    }
}

internal fun codecName(mime: String): String = when {
    "mp4a" in mime -> "AAC"
    "flac" in mime -> "FLAC"
    "opus" in mime -> "Opus"
    "vorbis" in mime -> "Ogg Vorbis"
    "mpeg" in mime -> "MP3"
    else -> mime.substringBefore(';').substringAfter('/').uppercase()
}

@Composable
private fun JamSectionImmersive(ink: Color, muted: Color, onDismiss: () -> Unit) {
    val jam = app.myspoti.host.android.MyspotiRuntime.api.jam
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val session by jam.session.collectAsState()
    val availability by androidx.compose.runtime.produceState<app.myspoti.api.JamAvailability?>(null) {
        value = runCatching { jam.refresh(); jam.availability() }.getOrDefault(app.myspoti.api.JamAvailability.UNKNOWN)
    }
    fun failed() = android.widget.Toast.makeText(context, context.getString(R.string.jam_failed), android.widget.Toast.LENGTH_SHORT).show()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(ink.copy(alpha = 0.08f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.jam_title), color = ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        val s = session
        if (s != null) {
            Text(stringResource(R.string.jam_members, s.members.size), color = ink.copy(alpha = 0.85f), fontSize = 13.sp)
            if (!s.isHost) Text(
                stringResource(if (s.listensHere) R.string.jam_plays_here else R.string.jam_plays_on_host),
                color = muted, fontSize = 12.5.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(ink.copy(alpha = 0.14f))
                        .clickable {
                            scope.launch {
                                val url = runCatching { jam.inviteLink() }.getOrNull() ?: return@launch failed()
                                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, url)
                                context.startActivity(android.content.Intent.createChooser(send, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                        .padding(vertical = 10.dp),
                ) { Text(stringResource(R.string.jam_invite), color = ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium) }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(ink.copy(alpha = 0.10f))
                        .clickable {
                            scope.launch { runCatching { if (s.isHost) jam.end() else jam.leave() }; onDismiss() }
                        }
                        .padding(vertical = 10.dp),
                ) { Text(stringResource(R.string.jam_leave), color = ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium) }
            }
            return@Column
        }
        if (availability == app.myspoti.api.JamAvailability.RESTRICTED) {
            Text(stringResource(R.string.jam_start_premium), color = muted, fontSize = 12.5.sp, lineHeight = 16.sp)
        }
        if (availability == app.myspoti.api.JamAvailability.AVAILABLE) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(ink.copy(alpha = 0.15f))
                    .clickable { scope.launch { if (runCatching { jam.start() }.isFailure) failed() } }
                    .padding(vertical = 10.dp),
            ) { Text(stringResource(R.string.jam_start), color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(ink.copy(alpha = 0.10f))
                    .clickable {
                        com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(context).startScan()
                            .addOnSuccessListener { code -> joinJam(context, code.rawValue.orEmpty(), onDismiss) }
                            .addOnFailureListener { failed() }
                    }
                    .padding(horizontal = 8.dp, vertical = 10.dp),
            ) { Text(stringResource(R.string.jam_scan), color = ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(ink.copy(alpha = 0.10f))
                    .clickable {
                        val clip = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
                        val raw = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        joinJam(context, raw, onDismiss)
                    }
                    .padding(horizontal = 8.dp, vertical = 10.dp),
            ) { Text(stringResource(R.string.jam_paste_link), color = ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Spotify Jam: listen together. Free accounts can join (Spotify keeps starting one to Premium). */
@Composable
private fun JamSection(onDismiss: () -> Unit) {
    val jam = app.myspoti.host.android.MyspotiRuntime.api.jam
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val session by jam.session.collectAsState()
    val availability by androidx.compose.runtime.produceState<app.myspoti.api.JamAvailability?>(null) {
        value = runCatching { jam.refresh(); jam.availability() }.getOrDefault(app.myspoti.api.JamAvailability.UNKNOWN)
    }
    fun failed() = android.widget.Toast.makeText(context, context.getString(R.string.jam_failed), android.widget.Toast.LENGTH_SHORT).show()
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.jam_title), color = AppText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        val s = session
        if (s != null) {
            Text(stringResource(R.string.jam_members, s.members.size), color = Green, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            if (!s.isHost) Text(stringResource(if (s.listensHere) R.string.jam_plays_here else R.string.jam_plays_on_host),
                color = AppMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
            Text(stringResource(R.string.jam_invite), color = AppText, fontSize = 15.sp,
                modifier = Modifier.fillMaxWidth().clickable {
                    scope.launch {
                        val url = runCatching { jam.inviteLink() }.getOrNull() ?: return@launch failed()
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, url)
                        context.startActivity(android.content.Intent.createChooser(send, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }.padding(vertical = 10.dp))
            Text(stringResource(R.string.jam_leave), color = AppText, fontSize = 15.sp,
                modifier = Modifier.fillMaxWidth().clickable {
                    scope.launch { runCatching { if (s.isHost) jam.end() else jam.leave() }; onDismiss() }
                }.padding(vertical = 10.dp))
            return@Column
        }
        if (availability == app.myspoti.api.JamAvailability.AVAILABLE) Text(stringResource(R.string.jam_start), color = Green, fontSize = 15.sp,
            modifier = Modifier.fillMaxWidth().clickable {
                scope.launch { if (runCatching { jam.start() }.isFailure) failed() }
            }.padding(vertical = 10.dp))
        if (availability == app.myspoti.api.JamAvailability.RESTRICTED && session == null) Text(stringResource(R.string.jam_start_premium),
            color = AppMuted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
        Text(stringResource(R.string.jam_scan), color = Green, fontSize = 15.sp,
            modifier = Modifier.fillMaxWidth().clickable {
                com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(context).startScan()
                    .addOnSuccessListener { code ->
                        val raw = code.rawValue.orEmpty()
                        joinJam(context, raw, onDismiss)
                    }
                    .addOnFailureListener { failed() }
            }.padding(vertical = 10.dp))
        Text(stringResource(R.string.jam_paste_link), color = Green, fontSize = 15.sp,
            modifier = Modifier.fillMaxWidth().clickable {
                val clip = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
                val raw = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                joinJam(context, raw, onDismiss)
            }.padding(vertical = 10.dp))
    }
}

/**
 * Joins the Jam of the invite [raw] (a link, a QR code's text) on the app's scope, not the sheet's.
 * Reported: "Spotify refused the Jam" while the phone was in it: the sheet closes as soon as the
 * Jam's device shows up, which cancelled the join still waiting on the page, and that cancellation
 * was shown as a failure. Only an answer Spotify refused (or a link that is not one) says so now.
 */
private fun joinJam(context: android.content.Context, raw: String, onDismiss: () -> Unit) {
    fun failed() = android.widget.Toast.makeText(context.applicationContext, context.getString(R.string.jam_failed), android.widget.Toast.LENGTH_SHORT).show()
    onDismiss()
    app.myspoti.host.android.MyspotiRuntime.scope.launch {
        // A short link (spotify.link) is followed to its token first.
        val token = JamLinks.token(raw)
            ?: return@launch kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { failed() }
        val error = runCatching { app.myspoti.host.android.MyspotiRuntime.api.jam.join(token) }.exceptionOrNull()
        if (error != null && error !is kotlinx.coroutines.CancellationException) {
            AppLog.d("jam: join failed: ${error.message}")
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { failed() }
        }
    }
}

/** Jam invite codes: `open.spotify.com/socialsession/<token>`, or a spotify.link short link to it. */
private object JamLinks {
    private val http by lazy { com.music.spotui.data.AppHttp.newBuilder().followRedirects(true).build() }

    suspend fun token(raw: String): String? {
        val url = if (raw.contains("spotify.link") || raw.contains("spoti.fi")) resolve(raw) ?: raw else raw
        Regex("socialsession/([A-Za-z0-9_-]+)").find(url)?.let { return it.groupValues[1] }
        Regex("spotify:socialsession:([A-Za-z0-9_-]+)").find(url)?.let { return it.groupValues[1] }
        return null
    }

    /** Where a short link leads (its final URL after redirects). */
    private suspend fun resolve(link: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            http.newCall(okhttp3.Request.Builder().url(link).header("user-agent", "Mozilla/5.0").build()).execute().use { r ->
                val final = r.request.url.toString()
                // Some short links answer with a page that holds the target in a meta refresh / link.
                if (final.contains("socialsession")) final
                else Regex("https://open\\.spotify\\.com/socialsession/[A-Za-z0-9_-]+").find(r.body.string())?.value ?: final
            }
        }.getOrNull()
    }
}

// ── Sleep timer ──

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepTimerSheet(onDismiss: () -> Unit) {
    val active = SongPlayer.sleepEndsAt.value != null
    com.music.spotui.ui.components.LookSheet(onDismissRequest = onDismiss, containerColor = SheetColor) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                stringResource(R.string.context_menu_sleep_timer),
                color = AppText, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            val endOfTrack = stringResource(R.string.context_menu_sleep_timer_end_of_track)
            val options = buildList {
                for (m in listOf(5, 10, 15, 30, 45)) add(stringResource(R.string.sleep_minutes, m) to m)
                add(stringResource(R.string.mute_chat_duration_one_hour) to 60)
                add(endOfTrack to 0)
            }
            options.forEach { (label, minutes) ->
                Text(
                    label,
                    color = AppText, fontSize = 16.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { SongPlayer.setSleepTimer(minutes); onDismiss() }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                )
            }
            if (active) {
                Text(
                    stringResource(R.string.context_menu_sleep_timer_turn_off),
                    color = Green, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { SongPlayer.setSleepTimer(null); onDismiss() }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                )
            }
        }
    }
}

// ── Queue (official layout: sheet over the now-playing screen) ──

private val QueueRowHeight = 64.dp

@OptIn(ExperimentalMaterial3Api::class, ExperimentalGlideComposeApi::class)
@Composable
fun QueueSheet(contextName: String, onDismiss: () -> Unit) {
    val q by SongPlayer.engineQueue
    val state = Graph.currentSongState
    val playing = state.playingState.value
    val shuffle = state.shuffle.value
    var showTimer by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    if (showTimer) SleepTimerSheet { showTimer = false }

    // The queue rows are all ONE LazyColumn item, so a drag can only scroll the sheet
    // through this state.
    val listState = rememberLazyListState()

    com.music.spotui.ui.components.LookSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetColor,
    ) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f).navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.action_queue_label), color = AppText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    if (contextName.isNotBlank()) Row(modifier = Modifier.padding(top = 4.dp)) {
                        Text(stringResource(R.string.playing_on), color = AppText.copy(alpha = 0.7f), fontSize = 14.sp)
                        Text(contextName, color = AppText, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)) {
                        Icon(activeDeviceIcon(), contentDescription = null, tint = Green, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(activeDeviceLabel(), color = Green, fontSize = 13.sp)
                    }
                }
                PillButton(if (editing) "OK" else stringResource(R.string.curation_actions_edit_button_title)) { editing = !editing }
            }
            LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                q.current?.let { cur ->
                    item(key = "current") {
                        QueueSheetRow(cur, current = true, trailing = {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(AppText)
                                    .clickable { if (playing) SongPlayer.pause() else SongPlayer.play() },
                            ) {
                                Icon(
                                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (playing) stringResource(R.string.content_description_pause_button) else stringResource(R.string.content_description_play_button),
                                    tint = com.music.spotui.ui.theme.AppBackground, modifier = Modifier.size(22.dp),
                                )
                            }
                        }, onClick = {})
                    }
                }
                item(key = "queue") { QueueList(q, contextName, editing, listState) }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                QueueAction(Icons.Default.Shuffle, stringResource(R.string.play_mode_item_shuffle_title), shuffle, Modifier.weight(1f)) {
                    SongPlayer.setShuffle(!shuffle); state.shuffle.value = !shuffle
                }
                val mode = SongPlayer.repeatMode.value
                QueueAction(when (mode) { 2 -> Icons.Default.RepeatOne; 3 -> RepeatIcons.once; else -> Icons.Default.Repeat }, stringResource(R.string.np_content_desc_repeat), mode != 0, Modifier.weight(1f)) {
                    SongPlayer.cycleRepeat()
                }
                QueueAction(Icons.Outlined.Timer, stringResource(R.string.np_content_desc_sleep_timer), SongPlayer.sleepEndsAt.value != null, Modifier.weight(1f)) {
                    showTimer = true
                }
            }
        }
    }
}

@Composable
private fun PillButton(label: String, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(tone(0xFF3E3E3E))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 8.dp),
    ) { Text(label, color = AppText, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
}

private val QueueHeaderHeight = 48.dp

/** Strip at each end of the list where a held row starts scrolling it. */
private val QueueEdgeZone = 48.dp

/** Scroll speed at the very edge, a second: about six rows. See [QueueDragMath.edgeSpeed] for the curve. */
private val QueueEdgeSpeed = 360.dp

/**
 * Top of the queue block in viewport pixels (negative once scrolled past the top).
 * The sheet's list holds the current track (optional) and the queue block, so
 * [queueContentTop] is that first item's height; [firstVisibleIndex] / [firstVisibleScrollOffset]
 * are [LazyListState]'s own numbers, which keeps this in step with the scroll.
 */
internal fun queueTopInViewport(
    totalItems: Int,
    firstVisibleIndex: Int,
    firstVisibleScrollOffset: Int,
    queueContentTop: Float,
): Float {
    if (totalItems == 0) return 0f
    val firstItemTop = if (firstVisibleIndex > 0 && totalItems > 1) queueContentTop else 0f
    return queueContentTop - (firstItemTop + firstVisibleScrollOffset)
}

/** The y (in the queue block) of the gap [item] would drop into from [centerY]; mirrors the drop's own placement. */
private fun dropLineY(
    entries: List<QEntry>, item: SongPlayer.QueueItem, fromQueued: Boolean, centerY: Float,
    headerPx: Float, rowPx: Float, topOf: (Int) -> Float,
): Float? {
    val rowsOf = { queuedSection: Boolean -> entries.filterIsInstance<QEntry.Row>().filter { it.queued == queuedSection }.map { it.item } }
    fun rowTop(target: SongPlayer.QueueItem) = topOf(entries.indexOfFirst { it is QEntry.Row && it.item == target })
    val nextHeaderIndex = entries.indexOfFirst { it is QEntry.Header && !it.queuedSection }
    val nextHeaderMid = if (nextHeaderIndex >= 0) topOf(nextHeaderIndex) + headerPx / 2 else Float.MAX_VALUE
    val toQueue = centerY < nextHeaderMid
    val others = rowsOf(toQueue) - item
    if (others.isEmpty()) return if (toQueue && !fromQueued) 0f else null
    val slot = if (toQueue) ((centerY - headerPx) / rowPx).toInt().coerceIn(0, others.size)
        else ((centerY - (topOf(nextHeaderIndex) + headerPx)) / rowPx).toInt().coerceIn(0, others.size)
    return if (slot < others.size) rowTop(others[slot]) else rowTop(others.last()) + rowPx
}

private sealed class QEntry {
    data class Header(val queuedSection: Boolean) : QEntry()
    data class Row(val item: SongPlayer.QueueItem, val queued: Boolean) : QEntry()
}

/**
 * The upcoming tracks as ONE draggable list: "Prochains titres dans la file d'attente"
 * then "Suivants de : …". Dragging a track above the "Suivants" header moves it into
 * the queue (official behaviour). Drag handle on every row; swipe right removes.
 */
@Composable
private fun QueueList(
    q: SongPlayer.EngineQueue,
    contextName: String,
    editing: Boolean,
    listState: LazyListState,
) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val scope = rememberCoroutineScope()
    val rowPx = with(density) { QueueRowHeight.toPx() }
    val headerPx = with(density) { QueueHeaderHeight.toPx() }
    val edgePx = with(density) { QueueEdgeZone.toPx() }
    val edgeSpeedPx = with(density) { QueueEdgeSpeed.toPx() }

    var queued by remember(q.queued) { mutableStateOf(q.queued) }
    var nextUp by remember(q.nextUp) { mutableStateOf(q.nextUp) }
    var dragging by remember { mutableStateOf<SongPlayer.QueueItem?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    var lastSlot by remember { mutableStateOf(-1) }
    var autoScrollJob by remember { mutableStateOf<Job?>(null) }

    // Kept while the drag moves: dragOffset recomposes this on every pointer move.
    val entries = remember(queued, nextUp) {
        buildList {
            if (queued.isNotEmpty()) add(QEntry.Header(true))
            queued.forEach { add(QEntry.Row(it, true)) }
            if (nextUp.isNotEmpty()) add(QEntry.Header(false))
            nextUp.forEach { add(QEntry.Row(it, false)) }
        }
    }
    fun height(e: QEntry) = if (e is QEntry.Header) headerPx else rowPx
    // Prefix sums: the drag indicator asks for a row's top on every draw frame, and taking and
    // summing the rows before it each time allocated and walked the list.
    val tops = remember(entries, rowPx, headerPx) {
        FloatArray(entries.size + 1).also { tops ->
            var acc = 0f
            entries.forEachIndexed { index, e ->
                tops[index] = acc
                acc += height(e)
            }
            tops[entries.size] = acc
        }
    }
    fun topOf(index: Int) = tops[index.coerceIn(0, entries.size)]

    /** Entry under a y position (list coordinates), found in [tops]. */
    fun entryAt(y: Float): Int {
        if (entries.isEmpty()) return -1
        var low = 0
        var high = entries.lastIndex
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (tops[mid] <= y) low = mid else high = mid - 1
        }
        return low
    }

    /**
     * Top of the queue block in viewport coordinates (negative once scrolled past the
     * top). Computing it from the scroll state instead of measuring the composable
     * guarantees it matches the scroll the drag itself is doing.
     */
    fun queueBlockTop(): Float {
        val total = listState.layoutInfo.totalItemsCount
        return queueTopInViewport(
            totalItems = total,
            firstVisibleIndex = listState.firstVisibleItemIndex,
            firstVisibleScrollOffset = listState.firstVisibleItemScrollOffset,
            queueContentTop = if (total > 1) rowPx else 0f,
        )
    }

    /** Pixels a second to scroll for the held row's top at [rowTop]: negative near the top edge, positive near the bottom. */
    fun edgeScrollSpeed(rowTop: Float): Float {
        val info = listState.layoutInfo
        return com.music.spotui.ui.immersive.lyrics.QueueDragMath.edgeSpeed(
            rowTop, rowTop + rowPx,
            info.viewportStartOffset.toFloat(), info.viewportEndOffset.toFloat(),
            edgePx, edgeSpeedPx,
        )
    }

    /** Recomputes the hovered entry after the list moved; ticks only when it changes. */
    fun syncHoveredSlot(itemIndex: Int) {
        val slot = entryAt(topOf(itemIndex) + dragOffset + rowPx / 2)
        if (slot != lastSlot) {
            lastSlot = slot
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
        }
    }

    /** Scrolls the list, paced by the clock rather than by frames, while the dragged row stays in an edge zone. */
    fun startAutoScroll(itemIndex: Int) {
        autoScrollJob?.cancel()
        autoScrollJob = scope.launch {
            var previous = withFrameNanos { it }
            while (isActive) {
                val now = withFrameNanos { it }
                // A dropped frame paid back in full lands as a lurch, so it is not.
                val seconds = ((now - previous) / 1_000_000_000f).coerceAtMost(1f / 30f)
                previous = now
                val rowTop = queueBlockTop() + topOf(itemIndex) + dragOffset
                val step = edgeScrollSpeed(rowTop) * seconds
                if (step != 0f) {
                    val moved = listState.scrollBy(step)
                    if (moved != 0f) {
                        // The rows live in list CONTENT space: the content slid under a
                        // still finger, so the drag has to slide by the same amount or
                        // the row escapes the finger and the hovered slot stops matching.
                        dragOffset += moved
                        syncHoveredSlot(itemIndex)
                    }
                }
            }
        }
    }

    fun stopAutoScroll() {
        autoScrollJob?.cancel()
        autoScrollJob = null
    }

    fun drop(item: SongPlayer.QueueItem, fromQueued: Boolean, centerY: Float) {
        val nextHeaderIndex = entries.indexOfFirst { it is QEntry.Header && !it.queuedSection }
        val nextHeaderMid = if (nextHeaderIndex >= 0) topOf(nextHeaderIndex) + headerPx / 2 else Float.MAX_VALUE
        // Either way across the line: a song moved up into the queue can be taken back down.
        val toQueue = centerY < nextHeaderMid
        // A queued Spotify song cannot go back into "next from" (Spotify has no such move).
        if (!toQueue && fromQueued && item.provider != SongPlayer.LOCAL) return
        if (toQueue) {
            val others = queued - item
            if (others.isEmpty()) {
                if (!fromQueued) {
                    // Empty queue: becomes the first queued track.
                    nextUp = nextUp - item; queued = listOf(item)
                    SongPlayer.showQueueOrder(queued, nextUp)
                    SongPlayer.moveToQueueFront(item)
                }
                return
            }
            // Position among the queued rows (rows start after the queue header).
            val slot = ((centerY - headerPx) / rowPx).toInt().coerceIn(0, others.size)
            val newQueued = others.toMutableList().apply { add(slot, item) }
            if (newQueued == queued) return
            if (!fromQueued) nextUp = nextUp - item
            queued = newQueued
            SongPlayer.showQueueOrder(queued, nextUp)
            val (target, after) = if (slot < others.size) others[slot] to false else others[slot - 1] to true
            if (fromQueued) SongPlayer.reorder(item, target, after) else SongPlayer.moveIntoQueue(item, target, after)
        } else {
            val others = nextUp - item
            if (others.isEmpty()) return
            val startY = topOf(nextHeaderIndex) + headerPx
            val slot = ((centerY - startY) / rowPx).toInt().coerceIn(0, others.size)
            val newNext = others.toMutableList().apply { add(slot, item) }
            if (newNext == nextUp) return
            if (fromQueued) queued = queued - item
            nextUp = newNext
            SongPlayer.showQueueOrder(queued, nextUp)
            if (slot < others.size) SongPlayer.reorder(item, others[slot], after = false)
            else SongPlayer.reorder(item, others[slot - 1], after = true)
        }
    }

    // Where the dragged song would land if let go: a thin accent bar between two rows, worked
    // out exactly as [drop] places it.
    val accent = com.music.spotui.ui.theme.AppAccent
    val dropBar = Modifier.drawWithContent {
        drawContent()
        val item = dragging ?: return@drawWithContent
        val from = entries.indexOfFirst { it is QEntry.Row && it.item == item }
        if (from < 0) return@drawWithContent
        val y = dropLineY(entries, item, (entries[from] as QEntry.Row).queued, topOf(from) + dragOffset + rowPx / 2, headerPx, rowPx, ::topOf)
            ?: return@drawWithContent
        val inset = 20.dp.toPx()
        val h = 1.5.dp.toPx()
        drawRoundRect(androidx.compose.ui.graphics.lerp(accent, Color.Black, 0.35f).copy(alpha = 0.8f), topLeft = androidx.compose.ui.geometry.Offset(inset, y - h / 2),
            size = androidx.compose.ui.geometry.Size(size.width - inset * 2, h), cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2))
    }
    Column(dropBar) {
        entries.forEachIndexed { index, e ->
            when (e) {
                is QEntry.Header -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().height(QueueHeaderHeight),
                ) {
                    Box(Modifier.weight(1f)) {
                        SheetHeader(
                            if (e.queuedSection) stringResource(R.string.next_in_queue)
                            else if (contextName.isNotBlank()) stringResource(R.string.next_from, contextName) else stringResource(R.string.next_up)
                        )
                    }
                    if (e.queuedSection) Text(
                        stringResource(R.string.clear_queue),
                        color = AppText, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .padding(end = 20.dp)
                            .clickable {
                                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm)
                                queued = emptyList(); SongPlayer.clearQueue()
                            },
                    )
                }
                is QEntry.Row -> {
                    val item = e.item
                    val isDragged = dragging == item
                    // The gesture below outlives this composition (keyed by the song only): it calls the
                    // latest of these, so it works on the rows as they are now, not as at its first frame.
                    val onDragStartNow by androidx.compose.runtime.rememberUpdatedState {
                        dragging = item; dragOffset = 0f; lastSlot = index
                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        startAutoScroll(index)
                    }
                    val onDragEndNow by androidx.compose.runtime.rememberUpdatedState {
                        stopAutoScroll()
                        val center = topOf(index) + dragOffset + rowPx / 2
                        drop(item, e.queued, center)
                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.GestureEnd)
                        dragging = null; dragOffset = 0f
                    }
                    val onDragNow by androidx.compose.runtime.rememberUpdatedState { dy: Float ->
                        dragOffset += dy
                        syncHoveredSlot(index)
                    }
                    Box(
                        modifier = Modifier
                            .graphicsLayer { translationY = if (isDragged) dragOffset else 0f }
                            .zIndex(if (isDragged) 1f else 0f)
                            .background(if (isDragged) tone(0xFF3A3A3A) else RowGround)
                    ) {
                        SwipeLeftToRemove(enabled = !editing && dragging == null, onRemove = {
                            if (e.queued) queued = queued - item else nextUp = nextUp - item
                            SongPlayer.removeFromQueue(item)
                        }) {
                            QueueSheetRow(item.song, current = false, leading = {
                                if (editing) Icon(
                                    Icons.Default.RemoveCircleOutline,
                                    contentDescription = stringResource(R.string.aligned_curation_first_save_default_row_remove_action_description),
                                    tint = AppText.copy(alpha = 0.8f),
                                    modifier = Modifier
                                        .padding(end = 12.dp)
                                        .size(24.dp)
                                        .clickable {
                                            if (e.queued) queued = queued - item else nextUp = nextUp - item
                                            SongPlayer.removeFromQueue(item)
                                        },
                                )
                            }, trailing = {
                                Icon(
                                    Icons.Default.DragHandle,
                                    contentDescription = stringResource(R.string.edit_playlist_items_move_chip),
                                    tint = AppText.copy(alpha = 0.8f),
                                    modifier = Modifier
                                        .size(28.dp)
                                        .pointerInput(item.uid + item.uri) {
                                            detectDragGestures(
                                                onDragStart = { onDragStartNow() },
                                                onDragEnd = { onDragEndNow() },
                                                onDragCancel = {
                                                    stopAutoScroll()
                                                    dragging = null; dragOffset = 0f
                                                },
                                            ) { change, amount ->
                                                change.consume()
                                                onDragNow(amount.y)
                                            }
                                        },
                                )
                            }, onClick = { if (!editing) SongPlayer.skipTo(item) })
                        }
                    }
                }
            }
        }
    }
}

/** Swipe a queue row from right to left to remove it (red strip, haptic tick at the threshold). */
@Composable
private fun SwipeLeftToRemove(enabled: Boolean, onRemove: () -> Unit, content: @Composable () -> Unit) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // 40 % of the row (at least 110 dp): a slanted scroll of the sheet took songs out of the queue.
    var rowWidth by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val minimum = with(androidx.compose.ui.platform.LocalDensity.current) { 110.dp.toPx() }
    val threshold = maxOf(minimum, rowWidth * 0.4f)
    val offset = remember { androidx.compose.animation.core.Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    // The offset moves every drag and spring frame: read it through derived state so only the
    // strip appearing and the row coming to rest, not the whole row, recompose.
    val revealed by remember(offset) { derivedStateOf { offset.value < 0f } }
    val atRest by remember(offset) { derivedStateOf { offset.value == 0f } }
    Box(modifier = Modifier.fillMaxWidth().onSizeChanged { rowWidth = it.width.toFloat() }) {
        if (revealed) Box(
            contentAlignment = Alignment.CenterEnd,
            modifier = Modifier.matchParentSize().background(if (armed) Color(0xFFE22134) else Color(0xFF7A1F1F)),
        ) {
            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.aligned_curation_first_save_default_row_remove_action_description), tint = AppText, modifier = Modifier.padding(end = 24.dp).size(24.dp))
        }
        Box(
            modifier = Modifier
                .graphicsLayer { translationX = offset.value }
                // Opaque once it slides, to cover the red strip it uncovers.
                .background(if (atRest) RowGround else SheetColor)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (armed) {
                                scope.launch { offset.animateTo(-size.width.toFloat()) ; onRemove(); offset.snapTo(0f) }
                            } else scope.launch { offset.animateTo(0f) }
                            armed = false
                        },
                        onDragCancel = { armed = false; scope.launch { offset.animateTo(0f) } },
                    ) { change, dx ->
                        change.consume()
                        val next = (offset.value + dx).coerceIn(-size.width.toFloat(), 0f)
                        scope.launch { offset.snapTo(next) }
                        val nowArmed = -next >= threshold
                        if (nowArmed && !armed) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.GestureThresholdActivate)
                        armed = nowArmed
                    }
                },
        ) { content() }
    }
}

@Composable
private fun SheetHeader(text: String) {
    Text(
        text, color = AppText, fontSize = 15.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 20.dp),
    )
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun QueueSheetRow(
    song: SongsModel,
    current: Boolean,
    leading: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val rec = com.music.spotui.ui.screens.SmartShuffle.isRecommendation(song.spotifyTrackId)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(QueueRowHeight)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp),
    ) {
        leading()
        GlideImage(
            model = song.coverUri, contentDescription = "", contentScale = ContentScale.Crop,
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(4.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (current) {
                    Icon(Icons.Default.Equalizer, contentDescription = null, tint = Green, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    song.title, color = if (current) Green else AppText, fontSize = 16.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                // Mixed in by smart shuffle: marked, as in the official app, not taken for one of the playlist's songs.
                if (rec) { Icon(Icons.Outlined.AutoAwesome, contentDescription = stringResource(R.string.smart_shuffle_recommended), tint = Green, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
                if (song.explicit) { ExplicitBadge(); Spacer(Modifier.width(6.dp)) }
                Text(song.singer, color = AppText.copy(alpha = 0.7f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (rec) Icon(
            Icons.Outlined.AddCircleOutline,
            contentDescription = stringResource(R.string.smart_shuffle_add),
            tint = AppText,
            modifier = Modifier.padding(end = 12.dp).size(26.dp).clip(CircleShape).clickable { com.music.spotui.ui.screens.SmartShuffle.keep(context, song) },
        )
        trailing()
    }
}

@Composable
private fun QueueAction(icon: ImageVector, label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(tone(0xFF3E3E3E))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (active) Green else AppText, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, color = if (active) Green else AppText, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
