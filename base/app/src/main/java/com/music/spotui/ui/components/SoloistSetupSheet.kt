// Adapted from Square (https://github.com/Lelonio/Square), GPL-3.0.
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.di.Haptics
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
 * Clean, streamlined setup & settings sheet for Spotify Lossless via Soloist (in-app FLAC audio).
 *
 * Works in both Immersive (Light & Dark) and Classic looks:
 *  - Compact header with live status indicator and master switch
 *  - Single-row engine actions (Use here / Restart / Stop or Start)
 *  - Grouped playback settings (Auto-start, Normalisation, 4-tier Quality bar, ±5s Lyrics Sync)
 *  - Collapsible 3-step Setup & Account section (auto-collapses once paired) + Diagnostics log
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoloistSetupSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val immersive = com.music.spotui.ui.navigation.isImmersive()
    val isLight = immersive && Immersive.isLight

    val state by SoloistEngine.state.collectAsState()
    val downloadProgress by SoloistDownload.progress.collectAsState()
    val lyricsOffsetMs by SoloistEngine.lyricsOffsetMs.collectAsState()

    val supported = remember { SoloistEngine.supported(context) }
    val connectName = remember { SoloistNames.connectName(context) }

    var enabled by remember { mutableStateOf(SoloistEngine.isEnabled(context)) }
    var autoStart by remember { mutableStateOf(SoloistEngine.isAutoStart(context)) }
    var quality by remember { mutableIntStateOf(SoloistEngine.quality(context)) }
    var normalise by remember { mutableStateOf(SoloistEngine.isNormalise(context)) }
    var keyInput by remember { mutableStateOf(SoloistRuntime.key(context)) }
    var keySaved by remember { mutableStateOf(SoloistRuntime.key(context).isNotEmpty()) }

    val binaryInstalled = SoloistRuntime.isInstalled(context) || downloadProgress is SoloistDownload.Progress.Done
    val pairedAccount = state.account ?: SoloistEngine.signedInAccount(context)
    val setupDoneCount = (if (keySaved) 1 else 0) + (if (binaryInstalled) 1 else 0) + (if (pairedAccount != null) 1 else 0)
    val setupComplete = setupDoneCount == 3

    var showSetup by remember { mutableStateOf(!setupComplete) }
    var showLog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { SoloistEngine.loadLyricsOffset(context) }
    LaunchedEffect(enabled, keySaved, binaryInstalled) {
        if (enabled && keySaved && binaryInstalled && !state.running) {
            SoloistEngine.start(context)
        }
    }

    val accent = if (immersive) Immersive.Accent else AppAccent
    val ink = if (immersive) Immersive.Text else AppText
    val muted = if (immersive) Immersive.TextSecondary else AppMuted
    val sheetBg = if (immersive) (if (isLight) Color(0xFFF7F7FA) else Color(0xFF141418)) else tone(0xFF1C1C1E)
    val cardBg = when {
        !immersive -> tone(0xFF282828)
        isLight -> Color.Black.copy(alpha = 0.045f)
        else -> Color.White.copy(alpha = 0.065f)
    }
    val cardBorder = if (isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.08f)
    val dividerCol = if (isLight) Color.Black.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.08f)
    val trackInactive = if (isLight) Color.Black.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.16f)
    val pillBg = if (isLight) Color.Black.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.09f)

    val statusDotColor = when {
        state.error != null -> Color(0xFFFF453A)
        state.active || state.playing -> Color(0xFF34C759)
        state.running && state.loggedIn -> accent
        state.running -> Color(0xFFFFB74D)
        else -> muted.copy(alpha = 0.45f)
    }
    val statusSummary = when {
        state.error != null -> state.error!!
        state.active || state.playing -> stringResource(R.string.soloist_status_playing, SoloistEngine.compactQualityLabel(context))
        state.running && state.loggedIn -> stringResource(R.string.soloist_status_ready, connectName)
        state.running -> stringResource(R.string.soloist_status_waiting_pair, connectName)
        pairedAccount != null -> stringResource(R.string.soloist_status_stopped_paired, pairedAccount)
        else -> connectName
    }

    LookSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = sheetBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ── Compact Header with Status + Master Toggle ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Text(
                            text = "Soloist",
                            color = ink,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFFFFB74D).copy(alpha = if (isLight) 0.22f else 0.16f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "BETA",
                                color = if (isLight) Color(0xFFB26A00) else Color(0xFFFFB74D),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(statusDotColor))
                        Text(
                            text = statusSummary,
                            color = if (state.error != null) Color(0xFFFF453A) else muted,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (supported) {
                    Switch(
                        checked = enabled,
                        onCheckedChange = { on ->
                            Haptics.tick()
                            enabled = on
                            SoloistEngine.setEnabled(context, on)
                        },
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = accent,
                            checkedThumbColor = Color.White,
                        ),
                    )
                }
            }

            if (!supported) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cardBg)
                        .border(0.75.dp, cardBorder, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(stringResource(R.string.soloist_arm64_only), color = ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = remember { SoloistRuntime.diagnostics(context) },
                        color = muted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Spacer(Modifier.height(10.dp))
                return@Column
            }

            // ── Engine Status & Quick Action Strip (only when configured or running) ──
            if (state.running || (keySaved && binaryInstalled)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cardBg)
                        .border(0.75.dp, cardBorder, RoundedCornerShape(16.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val audioDetail = buildString {
                        if (pairedAccount != null) append(pairedAccount)
                        if (SoloistAudio.sampleRateHz > 0) {
                            val khz = if (SoloistAudio.sampleRateHz % 1000 == 0) {
                                "${SoloistAudio.sampleRateHz / 1000} kHz"
                            } else {
                                "%.1f kHz".format(java.util.Locale.US, SoloistAudio.sampleRateHz / 1000.0)
                            }
                            val pcm = if (SoloistAudio.isFloatPcm) "32-bit float" else "16-bit PCM"
                            if (isNotEmpty()) append(" · ")
                            append("$khz · $pcm")
                        }
                        state.expiresInDays?.let { days ->
                            if (days <= 21) {
                                if (isNotEmpty()) append(" · ")
                                append("${days}d left")
                            }
                        }
                    }
                    if (audioDetail.isNotEmpty()) {
                        Text(
                            text = audioDetail,
                            color = muted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.running) {
                            if (state.loggedIn && !state.active) {
                                SoloistActionPill(
                                    label = "Use here",
                                    icon = Icons.Rounded.PlayArrow,
                                    bg = accent,
                                    fg = Color.White,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Haptics.light()
                                    scope.launch { SoloistEngine.transferHere(play = false) }
                                }
                            }
                            SoloistActionPill(
                                label = stringResource(R.string.soloist_restart),
                                icon = Icons.Rounded.Refresh,
                                bg = pillBg,
                                fg = ink,
                                modifier = Modifier.weight(1f),
                            ) {
                                Haptics.tick()
                                SoloistEngine.restart(context)
                            }
                            SoloistActionPill(
                                label = stringResource(R.string.soloist_stop),
                                icon = Icons.Rounded.Stop,
                                bg = pillBg,
                                fg = ink,
                                modifier = Modifier.weight(1f),
                            ) {
                                Haptics.tick()
                                SoloistEngine.stop()
                            }
                        } else {
                            SoloistActionPill(
                                label = stringResource(R.string.soloist_start),
                                icon = Icons.Rounded.PlayArrow,
                                bg = accent,
                                fg = Color.White,
                                modifier = Modifier.weight(1f),
                            ) {
                                Haptics.light()
                                enabled = true
                                SoloistEngine.setEnabled(context, true)
                            }
                        }
                    }
                }
            }

            // ── Grouped Playback & Audio Card ──
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (enabled) 1f else 0.55f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Quality 4-segment selector
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.soloist_quality_title),
                            color = ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = when (quality) {
                                SoloistEngine.QUALITY_LOSSLESS -> "Up to 24-bit FLAC"
                                SoloistEngine.QUALITY_VERY_HIGH -> "320 kbps Ogg"
                                SoloistEngine.QUALITY_HIGH -> "160 kbps Ogg"
                                else -> "96 kbps Ogg"
                            },
                            color = accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(11.dp))
                            .background(pillBg)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val tiers = listOf(
                            SoloistEngine.QUALITY_LOSSLESS to "FLAC",
                            SoloistEngine.QUALITY_VERY_HIGH to "320k",
                            SoloistEngine.QUALITY_HIGH to "160k",
                            SoloistEngine.QUALITY_NORMAL to "96k",
                        )
                        tiers.forEach { (level, label) ->
                            val selected = quality == level
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) accent else Color.Transparent)
                                    .clickable {
                                        Haptics.tick()
                                        quality = level
                                        SoloistEngine.setQuality(context, level)
                                    }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) Color.White else ink.copy(alpha = 0.80f),
                                    fontSize = 12.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }

                Box(Modifier.fillMaxWidth().height(0.75.dp).background(dividerCol))

                // Auto-start & Normalisation switches
                SoloistCompactSwitchRow(
                    title = stringResource(R.string.soloist_autostart_title),
                    subtitle = stringResource(R.string.soloist_autostart_detail),
                    checked = autoStart,
                    accent = accent,
                    ink = ink,
                    muted = muted,
                    onCheckedChange = { on ->
                        Haptics.tick()
                        autoStart = on
                        SoloistEngine.setAutoStart(context, on)
                    },
                )
                Box(Modifier.fillMaxWidth().height(0.75.dp).background(dividerCol))
                SoloistCompactSwitchRow(
                    title = stringResource(R.string.soloist_normalise_title),
                    subtitle = stringResource(R.string.soloist_normalise_detail),
                    checked = normalise,
                    accent = accent,
                    ink = ink,
                    muted = muted,
                    onCheckedChange = { on ->
                        Haptics.tick()
                        normalise = on
                        SoloistEngine.setNormalise(context, on)
                    },
                )

                // Compact inline Lyrics Sync control
                Box(Modifier.fillMaxWidth().height(0.75.dp).background(dividerCol))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Lyrics Sync", color = ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = SoloistEngine.formatLyricsOffset(lyricsOffsetMs),
                                color = if (lyricsOffsetMs == 0L) muted else accent,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (lyricsOffsetMs != 0L) {
                                Text(
                                    text = "Reset",
                                    color = accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(accent.copy(alpha = 0.14f))
                                        .clickable {
                                            Haptics.tick()
                                            SoloistEngine.setLyricsOffsetMs(context, 0L)
                                        }
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(34.dp), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier
                                .size(width = 2.dp, height = 10.dp)
                                .clip(CircleShape)
                                .background(muted.copy(alpha = 0.45f)),
                        )
                        Slider(
                            value = lyricsOffsetMs.toFloat(),
                            onValueChange = { v ->
                                val stepped = (round(v / 50f) * 50f).toLong()
                                val snapped = if (kotlin.math.abs(stepped) <= 100L && kotlin.math.abs(v) < 120f) 0L else stepped
                                SoloistEngine.setLyricsOffsetMs(context, snapped)
                            },
                            valueRange = SoloistEngine.LYRICS_OFFSET_MIN_MS.toFloat()..SoloistEngine.LYRICS_OFFSET_MAX_MS.toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = if (isLight) accent else Color.White,
                                activeTrackColor = accent,
                                inactiveTrackColor = trackInactive,
                            ),
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("-5s", color = muted, fontSize = 10.5.sp)
                        Text("0s", color = muted, fontSize = 10.5.sp)
                        Text("+5s", color = muted, fontSize = 10.5.sp)
                    }
                }
            }

            // ── Collapsible Setup & Account Card ──
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(16.dp)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            Haptics.tick()
                            showSetup = !showSetup
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (setupComplete) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF34C759), modifier = Modifier.size(19.dp))
                    } else {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("$setupDoneCount", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (setupComplete) "Setup & Account" else "Complete Setup ($setupDoneCount/3)",
                            color = ink,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (setupComplete) {
                                "Key saved · Engine ready · ${pairedAccount ?: connectName}"
                            } else {
                                "Add key, download arm64 engine, and pair once in Spotify"
                            },
                            color = muted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = if (showSetup) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = muted,
                        modifier = Modifier.size(20.dp),
                    )
                }

                AnimatedVisibility(
                    visible = showSetup,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.fillMaxWidth().height(0.75.dp).background(dividerCol))

                        // Step 1: Soloist Key
                        CompactSetupStep(
                            step = 1,
                            title = stringResource(R.string.soloist_step1_title),
                            done = keySaved,
                            accent = accent,
                            ink = ink,
                        ) {
                            OutlinedTextField(
                                value = keyInput,
                                onValueChange = { keyInput = it.trim() },
                                singleLine = true,
                                label = { Text(stringResource(R.string.soloist_key_label), fontSize = 12.5.sp) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = accent,
                                    unfocusedBorderColor = cardBorder,
                                    focusedLabelColor = accent,
                                    unfocusedLabelColor = muted,
                                    focusedTextColor = ink,
                                    unfocusedTextColor = ink,
                                ),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SoloistActionPill(
                                    label = stringResource(R.string.soloist_save_key),
                                    icon = null,
                                    bg = accent,
                                    fg = Color.White,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Haptics.tick()
                                    SoloistRuntime.setKey(context, keyInput)
                                    keyInput = SoloistRuntime.key(context)
                                    keySaved = keyInput.isNotEmpty()
                                }
                                SoloistActionPill(
                                    label = stringResource(R.string.soloist_get_key),
                                    icon = Icons.Rounded.OpenInNew,
                                    bg = pillBg,
                                    fg = ink,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse("https://developer.spotify.com/dashboard/soloist"))
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }
                                }
                            }
                        }

                        Box(Modifier.fillMaxWidth().height(0.75.dp).background(dividerCol))

                        // Step 2: Binary download
                        CompactSetupStep(
                            step = 2,
                            title = stringResource(R.string.soloist_step2_title),
                            done = binaryInstalled,
                            accent = accent,
                            ink = ink,
                        ) {
                            when (val p = downloadProgress) {
                                is SoloistDownload.Progress.Running -> {
                                    if (p.fraction != null) {
                                        LinearProgressIndicator(
                                            progress = { p.fraction },
                                            modifier = Modifier.fillMaxWidth().clip(CircleShape),
                                            color = accent,
                                        )
                                    } else {
                                        LinearProgressIndicator(
                                            modifier = Modifier.fillMaxWidth().clip(CircleShape),
                                            color = accent,
                                        )
                                    }
                                }
                                is SoloistDownload.Progress.Failed -> {
                                    Text(p.message, color = Color(0xFFFF453A), fontSize = 12.sp)
                                }
                                else -> Unit
                            }
                            SoloistActionPill(
                                label = stringResource(
                                    if (binaryInstalled) R.string.soloist_update_binary else R.string.soloist_download_binary,
                                ),
                                icon = Icons.Rounded.Download,
                                bg = if (binaryInstalled) pillBg else accent,
                                fg = if (binaryInstalled) ink else Color.White,
                                enabled = downloadProgress !is SoloistDownload.Progress.Running,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Haptics.light()
                                scope.launch { SoloistDownload.fetch(context, force = true) }
                            }
                        }

                        Box(Modifier.fillMaxWidth().height(0.75.dp).background(dividerCol))

                        // Step 3: Pair in Spotify Connect
                        CompactSetupStep(
                            step = 3,
                            title = stringResource(R.string.soloist_step3_title),
                            done = pairedAccount != null,
                            accent = accent,
                            ink = ink,
                        ) {
                            Text(
                                text = stringResource(R.string.soloist_step3_detail, connectName),
                                color = muted,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!state.running && keySaved && binaryInstalled) {
                                    SoloistActionPill(
                                        label = stringResource(R.string.soloist_start_pairing),
                                        icon = Icons.Rounded.PlayArrow,
                                        bg = accent,
                                        fg = Color.White,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Haptics.light()
                                        enabled = true
                                        SoloistEngine.setEnabled(context, true)
                                    }
                                }
                                SoloistActionPill(
                                    label = stringResource(R.string.soloist_open_spotify),
                                    icon = Icons.Rounded.OpenInNew,
                                    bg = pillBg,
                                    fg = ink,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    runCatching {
                                        val launch = context.packageManager.getLaunchIntentForPackage("com.spotify.music")
                                            ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://open.spotify.com"))
                                        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── Diagnostics Log (compact expandable footer) ──
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(14.dp)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showLog = !showLog }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Diagnostics log (${state.log.size})",
                        color = muted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.log.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    Haptics.tick()
                                    clipboard.setText(AnnotatedString(state.log.joinToString("\n")))
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Rounded.ContentCopy, null, tint = accent, modifier = Modifier.size(14.dp))
                            Text("Copy", color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Icon(
                        imageVector = if (showLog) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = muted,
                        modifier = Modifier.size(18.dp),
                    )
                }
                AnimatedVisibility(
                    visible = showLog,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isLight) Color.Black.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.40f))
                            .padding(10.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                text = state.log.takeLast(80).joinToString("\n").ifEmpty { "No log output yet." },
                                color = ink.copy(alpha = 0.78f),
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 14.5.sp,
                            )
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.soloist_experimental_notice),
                color = muted.copy(alpha = 0.78f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = 4.dp),
            )

            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun SoloistActionPill(
    label: String,
    icon: ImageVector?,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .height(38.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(11.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = label,
            color = fg,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SoloistCompactSwitchRow(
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
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = muted, fontSize = 11.5.sp, lineHeight = 15.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = Color.White),
        )
    }
}

@Composable
private fun CompactSetupStep(
    step: Int,
    title: String,
    done: Boolean,
    accent: Color,
    ink: Color,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (done) {
                Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF34C759), modifier = Modifier.size(18.dp))
            } else {
                Box(
                    modifier = Modifier.size(18.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("$step", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text(title, color = ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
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
    val overPlayer = com.music.spotui.ui.navigation.PlayerSheet.open.value
    val isLight = immersive && Immersive.isLight && !overPlayer
    val accent = if (immersive) Immersive.Accent else AppAccent
    val sheetBg = if (immersive) (if (isLight) Color(0xFFF7F7FA) else Color(0xFF141418)) else tone(0xFF1C1C1E)
    val ink = if (immersive) (if (isLight) Color(0xFF111114) else Color.White) else AppText
    val muted = if (immersive) ink.copy(alpha = 0.60f) else AppMuted
    val pillBg = if (isLight) Color.Black.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.09f)
    val trackInactive = if (isLight) Color.Black.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.16f)

    val offsetMs by SoloistEngine.lyricsOffsetMs.collectAsState()
    val autoLagMs = remember(SoloistAudio.aheadMs) { SoloistEngine.autoBufferLagMs() }

    LaunchedEffect(Unit) { SoloistEngine.loadLyricsOffset(context) }

    LookSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = sheetBg,
    ) {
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
                        text = "Soloist buffer auto-lag: ${autoLagMs} ms",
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

            Box(Modifier.fillMaxWidth().height(38.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(width = 2.dp, height = 11.dp)
                        .clip(CircleShape)
                        .background(muted.copy(alpha = 0.45f)),
                )
                Slider(
                    value = offsetMs.toFloat(),
                    onValueChange = { v ->
                        val stepped = (round(v / 50f) * 50f).toLong()
                        val snapped = if (kotlin.math.abs(stepped) <= 100L && kotlin.math.abs(v) < 120f) 0L else stepped
                        SoloistEngine.setLyricsOffsetMs(context, snapped)
                    },
                    valueRange = SoloistEngine.LYRICS_OFFSET_MIN_MS.toFloat()..SoloistEngine.LYRICS_OFFSET_MAX_MS.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = if (isLight) accent else Color.White,
                        activeTrackColor = accent,
                        inactiveTrackColor = trackInactive,
                    ),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Later (-5s)", color = muted, fontSize = 11.sp)
                Text("Auto (0s)", color = if (offsetMs == 0L) accent else muted, fontSize = 11.sp, fontWeight = if (offsetMs == 0L) FontWeight.SemiBold else FontWeight.Normal)
                Text("Earlier (+5s)", color = muted, fontSize = 11.sp)
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SoloistActionPill("-0.1s", null, pillBg, ink, Modifier.weight(1f)) {
                    Haptics.tick()
                    SoloistEngine.setLyricsOffsetMs(context, offsetMs - 100L)
                }
                SoloistActionPill(
                    label = "Reset",
                    icon = null,
                    bg = if (offsetMs != 0L) accent.copy(alpha = 0.16f) else pillBg,
                    fg = if (offsetMs != 0L) accent else muted,
                    modifier = Modifier.weight(1f),
                    enabled = offsetMs != 0L,
                ) {
                    Haptics.tick()
                    SoloistEngine.setLyricsOffsetMs(context, 0L)
                }
                SoloistActionPill("+0.1s", null, pillBg, ink, Modifier.weight(1f)) {
                    Haptics.tick()
                    SoloistEngine.setLyricsOffsetMs(context, offsetMs + 100L)
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}
