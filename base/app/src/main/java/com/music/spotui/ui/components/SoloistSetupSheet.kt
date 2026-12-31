// Adapted from Square (https://github.com/Lelonio/Square), GPL-3.0.
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.soloist.SoloistAudio
import com.music.spotui.soloist.SoloistDownload
import com.music.spotui.soloist.SoloistEngine
import com.music.spotui.soloist.SoloistNames
import com.music.spotui.soloist.SoloistRuntime
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone
import kotlinx.coroutines.launch
import kotlin.math.round

/**
 * Guided setup & settings sheet for Spotify Lossless via Soloist (in-app FLAC audio).
 *
 * Restored to Revera's clean, direct card structure across Immersive and Classic looks:
 *  - Header + live status dot & experimental notice
 *  - Master toggles (Enable Soloist, Auto-start, Volume normalisation)
 *  - Live engine status & controls (Use here / Restart / Stop / Start)
 *  - Stream quality selector (Lossless FLAC / Very High / High / Normal)
 *  - 3-step setup: Soloist key -> ARM64 download -> Connect "<Phone> (Revera)" in Spotify
 *  - Expandable copyable diagnostics log
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoloistSetupSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val immersive = com.music.spotui.ui.navigation.isImmersive()

    val state by SoloistEngine.state.collectAsState()
    val downloadProgress by SoloistDownload.progress.collectAsState()

    val supported = remember { SoloistEngine.supported(context) }
    val connectName = remember { SoloistNames.connectName(context) }

    var enabled by remember { mutableStateOf(SoloistEngine.isEnabled(context)) }
    var autoStart by remember { mutableStateOf(SoloistEngine.isAutoStart(context)) }
    var quality by remember { mutableIntStateOf(SoloistEngine.quality(context)) }
    var normalise by remember { mutableStateOf(SoloistEngine.isNormalise(context)) }
    var keyInput by remember { mutableStateOf(SoloistRuntime.key(context)) }
    var keySaved by remember { mutableStateOf(SoloistRuntime.key(context).isNotEmpty()) }
    var showLog by remember { mutableStateOf(false) }

    val binaryInstalled = SoloistRuntime.isInstalled(context) || downloadProgress is SoloistDownload.Progress.Done
    val pairedAccount = state.account ?: SoloistEngine.signedInAccount(context)

    LaunchedEffect(state.running, state.enabled, state.bypassed) {
        val currentEnabled = SoloistEngine.isEnabled(context)
        if (enabled != currentEnabled) {
            enabled = currentEnabled
        }
    }

    LaunchedEffect(downloadProgress) {
        if (downloadProgress is SoloistDownload.Progress.Done && SoloistRuntime.isInstalled(context)) {
            SoloistEngine.onConfigChanged(context)
        }
    }

    LaunchedEffect(enabled, keySaved, binaryInstalled) {
        if (enabled && keySaved && binaryInstalled && !state.running) {
            SoloistEngine.start(context)
        }
    }

    val sheetLight = immersive && com.music.spotui.ui.immersive.sheets.LocalImmersiveSheetLight.current
    val sheetAccent = if (immersive) com.music.spotui.ui.immersive.sheets.LocalImmersiveSheetTint.current.accent else AppAccent
    val cardBg = when {
        !immersive -> tone(0xFF282828)
        sheetLight -> Color.Black.copy(alpha = 0.055f)
        else -> Immersive.Raised.copy(alpha = 0.92f)
    }
    val sheetBg = when {
        !immersive -> tone(0xFF1C1C1E)
        sheetLight -> Color(0xFFF6F6F9)
        else -> Color(0xFF141418)
    }
    val ink = if (immersive) (if (sheetLight) Color(0xFF111114) else Color.White) else AppText
    val muted = if (immersive) ink.copy(alpha = 0.62f) else AppMuted
    val dividerCol = if (sheetLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.08f)

    LookSheet(onDismissRequest = onDismiss, containerColor = sheetBg) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.soloist_title),
                            color = ink,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFFFFB74D).copy(alpha = if (sheetLight) 0.22f else 0.20f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.soloist_experimental_badge),
                                color = if (sheetLight) Color(0xFFB26A00) else Color(0xFFFFB74D),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.6.sp,
                            )
                        }
                    }
                    Text(
                        text = connectName,
                        color = sheetAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                StatusDot(
                    running = state.running,
                    active = !state.bypassed && (state.active || state.playing),
                    loggedIn = state.loggedIn,
                    accent = sheetAccent,
                    ink = ink,
                )
            }

            // Experimental notice
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFFFFB74D).copy(alpha = if (sheetLight) 0.14f else 0.10f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(
                    text = stringResource(R.string.soloist_experimental_notice),
                    color = ink.copy(alpha = 0.84f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }

            if (!supported) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cardBg)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.soloist_arm64_only),
                        color = muted,
                        fontSize = 13.sp,
                    )
                    Text(
                        text = remember { SoloistRuntime.diagnostics(context) },
                        color = muted.copy(alpha = 0.75f),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Spacer(Modifier.height(16.dp))
                return@Column
            }

            // Master controls card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SoloistSwitchRow(
                    title = stringResource(R.string.soloist_enable_title),
                    subtitle = stringResource(R.string.soloist_enable_detail, connectName),
                    checked = enabled,
                    accent = sheetAccent,
                    ink = ink,
                    muted = muted,
                    onCheckedChange = { on ->
                        enabled = on
                        SoloistEngine.setEnabled(context, on)
                    },
                )
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(dividerCol))
                SoloistSwitchRow(
                    title = stringResource(R.string.soloist_autostart_title),
                    subtitle = stringResource(R.string.soloist_autostart_detail),
                    checked = autoStart,
                    accent = sheetAccent,
                    ink = ink,
                    muted = muted,
                    onCheckedChange = { on ->
                        autoStart = on
                        SoloistEngine.setAutoStart(context, on)
                    },
                )
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(dividerCol))
                SoloistSwitchRow(
                    title = stringResource(R.string.soloist_normalise_title),
                    subtitle = stringResource(R.string.soloist_normalise_detail),
                    checked = normalise,
                    accent = sheetAccent,
                    ink = ink,
                    muted = muted,
                    onCheckedChange = { on ->
                        normalise = on
                        SoloistEngine.setNormalise(context, on)
                    },
                )
            }

            // Live stream status
            if (state.running || state.error != null || pairedAccount != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cardBg)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val statusText = when {
                        state.error != null -> state.error!!
                        state.bypassed -> "Paused · Using alternate playback source"
                        state.active || state.playing -> stringResource(R.string.soloist_status_playing, SoloistEngine.qualityLabel(context))
                        state.running && state.loggedIn -> stringResource(R.string.soloist_status_ready, connectName)
                        state.running -> stringResource(R.string.soloist_status_waiting_pair, connectName)
                        pairedAccount != null -> stringResource(R.string.soloist_status_stopped_paired, pairedAccount)
                        else -> stringResource(R.string.soloist_status_stopped)
                    }
                    Text(
                        text = statusText,
                        color = if (state.error != null) Color(0xFFFF6B6B) else ink,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (pairedAccount != null) {
                        Text(
                            text = stringResource(R.string.soloist_signed_in_as, pairedAccount),
                            color = muted,
                            fontSize = 12.sp,
                        )
                    }
                    val rateHz = state.sampleRateHz.takeIf { it > 0 } ?: SoloistAudio.sampleRateHz
                    val floatPcm = if (state.sampleRateHz > 0) state.isFloatPcm else SoloistAudio.isFloatPcm
                    if (rateHz > 0 && state.running) {
                        val khz = if (rateHz % 1000 == 0) {
                            "${rateHz / 1000} kHz"
                        } else {
                            "%.1f kHz".format(java.util.Locale.US, rateHz / 1000.0)
                        }
                        val pcm = if (floatPcm) "32-bit float PCM" else "16-bit PCM"
                        Text(
                            text = "In-app AudioTrack · $khz · $pcm",
                            color = muted,
                            fontSize = 12.sp,
                        )
                    }
                    state.expiresInDays?.let { days ->
                        Text(
                            text = stringResource(R.string.soloist_expires_days, days),
                            color = if (days <= 14) Color(0xFFFFB74D) else muted,
                            fontSize = 12.sp,
                        )
                    }
                    val cacheStats = remember(com.music.spotui.soloist.SoloistSongCache.revision) {
                        com.music.spotui.soloist.SoloistSongCache.init(context)
                        com.music.spotui.soloist.SoloistSongCache.stats()
                    }
                    val cacheBytes = remember(com.music.spotui.soloist.SoloistSongCache.revision) {
                        com.music.spotui.soloist.SoloistSongCache.diskCacheBytes(context)
                    }
                    if (cacheStats.trackedSongs > 0 || cacheBytes > 0L) {
                        val sizeText = android.text.format.Formatter.formatShortFileSize(context, cacheBytes)
                        Text(
                            text = "Song cache · ${cacheStats.trackedSongs} played (${cacheStats.frequentSongs} frequent) · $sizeText",
                            color = muted,
                            fontSize = 12.sp,
                        )
                    }
                    if (!app.myspoti.power.BatteryExemption.isExempt(context)) {
                        OutlinedButton(
                            onClick = { app.myspoti.power.BatteryExemption.request(context) },
                            modifier = Modifier.padding(top = 2.dp),
                        ) {
                            Text("Allow unrestricted battery", fontSize = 12.sp)
                        }
                    }
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.running) {
                            if (state.loggedIn && (!state.active || state.bypassed)) {
                                Button(
                                    onClick = {
                                        enabled = true
                                        SoloistEngine.resumeRoutingFromSourceSwitch()
                                        scope.launch { SoloistEngine.transferHere(play = false) }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = sheetAccent),
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Use here")
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    enabled = true
                                    SoloistEngine.resumeRoutingFromSourceSwitch()
                                    SoloistEngine.restart(context)
                                },
                            ) {
                                Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.soloist_restart))
                            }
                            OutlinedButton(
                                onClick = {
                                    enabled = false
                                    SoloistEngine.setEnabled(context, false)
                                },
                            ) {
                                Icon(Icons.Rounded.Stop, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.soloist_stop))
                            }
                        } else if (keySaved && binaryInstalled) {
                            Button(
                                onClick = {
                                    enabled = true
                                    SoloistEngine.setEnabled(context, true)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = sheetAccent),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.soloist_start))
                            }
                        }
                    }
                }
            }

            // Stream quality selector
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg),
            ) {
                Text(
                    text = stringResource(R.string.soloist_quality_title),
                    color = muted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                )
                val levels = listOf(
                    Triple(SoloistEngine.QUALITY_LOSSLESS, R.string.soloist_quality_lossless, R.string.soloist_quality_lossless_detail),
                    Triple(SoloistEngine.QUALITY_VERY_HIGH, R.string.soloist_quality_very_high, R.string.soloist_quality_very_high_detail),
                    Triple(SoloistEngine.QUALITY_HIGH, R.string.soloist_quality_high, R.string.soloist_quality_high_detail),
                    Triple(SoloistEngine.QUALITY_NORMAL, R.string.soloist_quality_normal, R.string.soloist_quality_normal_detail),
                )
                levels.forEachIndexed { idx, (level, titleRes, detailRes) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                quality = level
                                SoloistEngine.setQuality(context, level)
                            }
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(titleRes), color = ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(stringResource(detailRes), color = muted, fontSize = 12.sp)
                        }
                        if (quality == level) {
                            Icon(Icons.Rounded.Check, null, tint = sheetAccent, modifier = Modifier.size(20.dp))
                        }
                    }
                    if (idx < levels.lastIndex) {
                        Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(dividerCol))
                    }
                }
            }

            // Step 1: Soloist Key
            SetupStepCard(
                stepNumber = 1,
                title = stringResource(R.string.soloist_step1_title),
                done = keySaved,
                cardBg = cardBg,
                accent = sheetAccent,
                ink = ink,
            ) {
                Text(
                    text = stringResource(R.string.soloist_step1_detail),
                    color = muted,
                    fontSize = 13.sp,
                )
                OutlinedTextField(
                    value = keyInput,
                    onValueChange = { keyInput = it.trim() },
                    singleLine = true,
                    label = { Text(stringResource(R.string.soloist_key_label)) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = sheetAccent,
                        focusedLabelColor = sheetAccent,
                        focusedTextColor = ink,
                        unfocusedTextColor = ink,
                    ),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            SoloistRuntime.setKey(context, keyInput)
                            keyInput = SoloistRuntime.key(context)
                            keySaved = keyInput.isNotEmpty()
                            SoloistEngine.onConfigChanged(context, keyChanged = true)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = sheetAccent),
                    ) {
                        Text(stringResource(R.string.soloist_save_key))
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://developer.spotify.com/dashboard/soloist"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                    ) {
                        Icon(Icons.Rounded.OpenInNew, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.soloist_get_key))
                    }
                }
            }

            // Step 2: Download Soloist binary
            SetupStepCard(
                stepNumber = 2,
                title = stringResource(R.string.soloist_step2_title),
                done = binaryInstalled,
                cardBg = cardBg,
                accent = sheetAccent,
                ink = ink,
            ) {
                Text(
                    text = stringResource(R.string.soloist_step2_detail),
                    color = muted,
                    fontSize = 13.sp,
                )
                when (val p = downloadProgress) {
                    is SoloistDownload.Progress.Running -> {
                        if (p.fraction != null) {
                            LinearProgressIndicator(
                                progress = { p.fraction },
                                modifier = Modifier.fillMaxWidth(),
                                color = sheetAccent,
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = sheetAccent)
                        }
                    }
                    is SoloistDownload.Progress.Failed -> {
                        Text(p.message, color = Color(0xFFFF6B6B), fontSize = 12.sp)
                    }
                    else -> Unit
                }
                Button(
                    onClick = { scope.launch { SoloistDownload.fetch(context, force = true) } },
                    enabled = downloadProgress !is SoloistDownload.Progress.Running,
                    colors = ButtonDefaults.buttonColors(containerColor = sheetAccent),
                ) {
                    Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(
                            if (binaryInstalled) R.string.soloist_update_binary else R.string.soloist_download_binary,
                        ),
                    )
                }
            }

            // Step 3: Pair in Spotify Connect
            SetupStepCard(
                stepNumber = 3,
                title = stringResource(R.string.soloist_step3_title),
                done = pairedAccount != null,
                cardBg = cardBg,
                accent = sheetAccent,
                ink = ink,
            ) {
                Text(
                    text = stringResource(R.string.soloist_step3_detail, connectName),
                    color = muted,
                    fontSize = 13.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!state.running && keySaved && binaryInstalled) {
                        Button(
                            onClick = {
                                enabled = true
                                SoloistEngine.setEnabled(context, true)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = sheetAccent),
                        ) {
                            Text(stringResource(R.string.soloist_start_pairing))
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                val launch = context.packageManager.getLaunchIntentForPackage("com.spotify.music")
                                    ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://open.spotify.com"))
                                context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        },
                    ) {
                        Icon(Icons.Rounded.OpenInNew, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.soloist_open_spotify))
                    }
                }
            }

            // Expandable diagnostic log
            val logLines by SoloistEngine.log.collectAsState()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = { showLog = !showLog }) {
                    Text(
                        text = if (showLog) "Hide log (${logLines.size})" else "Show log (${logLines.size})",
                        color = muted,
                    )
                }
                TextButton(
                    onClick = {
                        com.music.spotui.di.Haptics.light()
                        val report = com.music.spotui.di.SongPlayer.soloistDiagnosticsReport(context)
                        clipboard.setText(AnnotatedString(report))
                        android.widget.Toast.makeText(context, "Soloist diagnostics copied", android.widget.Toast.LENGTH_SHORT).show()
                    },
                ) {
                    Icon(Icons.Rounded.ContentCopy, null, tint = sheetAccent, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy diagnostics", color = sheetAccent)
                }
            }
            AnimatedVisibility(visible = showLog) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (sheetLight) Color.Black.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.45f))
                        .padding(12.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = logLines.takeLast(80).joinToString("\n").ifEmpty { "No log output yet." },
                            color = ink.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 15.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun StatusDot(running: Boolean, active: Boolean, loggedIn: Boolean, accent: Color, ink: Color) {
    val color = when {
        active -> Color(0xFF34C759)
        running && loggedIn -> accent
        running -> Color(0xFFFFB74D)
        else -> ink.copy(alpha = 0.25f)
    }
    Box(Modifier.size(10.dp).clip(CircleShape).background(color))
}

@Composable
private fun SoloistSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    accent: Color,
    ink: Color,
    muted: Color,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                val next = !checked
                com.music.spotui.di.Haptics.toggle(next)
                onCheckedChange(next)
            }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = muted, fontSize = 12.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = {
                com.music.spotui.di.Haptics.toggle(it)
                onCheckedChange(it)
            },
            colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = Color.White),
        )
    }
}

@Composable
private fun SetupStepCard(
    stepNumber: Int,
    title: String,
    done: Boolean,
    cardBg: Color,
    accent: Color,
    ink: Color,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (done) {
                Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF34C759), modifier = Modifier.size(22.dp))
            } else {
                Box(
                    modifier = Modifier.size(22.dp).clip(CircleShape).background(accent.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "$stepNumber",
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Text(title, color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        content()
    }
}

/**
 * Compact, non-bulky Lyrics Sync delay sheet for Soloist playback (-5s..+5s).
 *
 * Soloist's audio buffer lag is compensated automatically; this slider lets the listener fine-tune
 * lyrics earlier (+) or later (-) in 50 ms steps if a device or Bluetooth route still drifts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoloistLyricsSyncSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val immersive = com.music.spotui.ui.navigation.isImmersive()
    val sheetLight = immersive && com.music.spotui.ui.immersive.sheets.LocalImmersiveSheetLight.current
    val accent = if (immersive) com.music.spotui.ui.immersive.sheets.LocalImmersiveSheetTint.current.accent else AppAccent
    val sheetBg = when {
        !immersive -> tone(0xFF1C1C1E)
        sheetLight -> Color(0xFFF6F6F9)
        else -> Color(0xFF141418)
    }
    val ink = if (immersive) (if (sheetLight) Color(0xFF111114) else Color.White) else AppText
    val muted = if (immersive) ink.copy(alpha = 0.62f) else AppMuted

    val offsetMs by SoloistEngine.lyricsOffsetMs.collectAsState()
    val autoLagMs = remember(SoloistAudio.aheadMs) { SoloistEngine.autoBufferLagMs() }

    LaunchedEffect(Unit) { SoloistEngine.loadLyricsOffset(context) }

    LookSheet(onDismissRequest = onDismiss, containerColor = sheetBg) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("Lyrics Sync", color = ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = if (SoloistEngine.isHandlingPlayback) {
                            "Soloist buffer auto-lag: ${autoLagMs} ms"
                        } else {
                            "Adjust lyric timing across all playback sources"
                        },
                        color = muted,
                        fontSize = 12.sp,
                    )
                }
                Text(
                    text = SoloistEngine.formatLyricsOffset(offsetMs),
                    color = if (offsetMs == 0L) muted else accent,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Slider(
                value = offsetMs.toFloat(),
                onValueChange = { v ->
                    val stepped = (round(v / 50f) * 50f).toLong()
                    SoloistEngine.setLyricsOffsetMs(context, stepped)
                },
                valueRange = SoloistEngine.LYRICS_OFFSET_MIN_MS.toFloat()..SoloistEngine.LYRICS_OFFSET_MAX_MS.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = if (sheetLight) Color(0xFF111114) else Color.White,
                    activeTrackColor = accent,
                    inactiveTrackColor = ink.copy(alpha = 0.16f),
                ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Later (-5s)", color = muted, fontSize = 11.sp)
                Text("Auto (0s)", color = muted, fontSize = 11.sp)
                Text("Earlier (+5s)", color = muted, fontSize = 11.sp)
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { SoloistEngine.setLyricsOffsetMs(context, offsetMs - 100L) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("-0.1s", color = ink)
                }
                OutlinedButton(
                    onClick = { SoloistEngine.setLyricsOffsetMs(context, 0L) },
                    enabled = offsetMs != 0L,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Reset", color = if (offsetMs != 0L) accent else muted)
                }
                OutlinedButton(
                    onClick = { SoloistEngine.setLyricsOffsetMs(context, offsetMs + 100L) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("+0.1s", color = ink)
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}
