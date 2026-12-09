// Adapted from Square (https://github.com/Lelonio/Square), GPL-3.0.
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.ui.components

import android.content.Context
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
import androidx.compose.runtime.Immutable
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

@Immutable
private data class SoloistSheetColors(
    val immersive: Boolean,
    val sheetLight: Boolean,
    val accent: Color,
    val ink: Color,
    val muted: Color,
    val cardBg: Color,
    val cardBorder: Color,
    val dividerCol: Color,
    val trackInactive: Color,
    val pillBg: Color,
    val primaryPillBg: Color,
    val primaryPillFg: Color,
    val switchTrackOn: Color,
    val switchThumbOn: Color,
)

@Composable
private fun rememberSoloistSheetColors(immersive: Boolean): SoloistSheetColors {
    val sheetLight = immersive && com.music.spotui.ui.immersive.sheets.LocalImmersiveSheetLight.current
    val sheetAccent = if (immersive) com.music.spotui.ui.immersive.sheets.LocalImmersiveSheetTint.current.accent else AppAccent
    val ink = if (immersive) (if (sheetLight) Color(0xFF111114) else Color.White) else AppText
    val muted = if (immersive) ink.copy(alpha = 0.62f) else AppMuted
    val cardBg = when {
        !immersive -> tone(0xFF282828)
        sheetLight -> Color.Black.copy(alpha = 0.055f)
        else -> Color.White.copy(alpha = 0.085f)
    }
    val cardBorder = if (sheetLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.09f)
    val dividerCol = if (sheetLight) Color.Black.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.09f)
    val trackInactive = if (sheetLight) Color.Black.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.18f)
    val pillBg = if (sheetLight) Color.Black.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.11f)
    val primaryPillBg = if (immersive) (if (sheetLight) Color(0xFF111114) else Color.White) else sheetAccent
    val primaryPillFg = if (immersive) (if (sheetLight) Color.White else Color(0xFF111114)) else Color.White
    val switchTrackOn = if (immersive) (if (sheetLight) Color(0xFF111114) else Color.White.copy(alpha = 0.90f)) else sheetAccent
    val switchThumbOn = if (immersive) (if (sheetLight) Color.White else Color(0xFF141418)) else Color.White
    return remember(immersive, sheetLight, sheetAccent) {
        SoloistSheetColors(
            immersive = immersive,
            sheetLight = sheetLight,
            accent = sheetAccent,
            ink = ink,
            muted = muted,
            cardBg = cardBg,
            cardBorder = cardBorder,
            dividerCol = dividerCol,
            trackInactive = trackInactive,
            pillBg = pillBg,
            primaryPillBg = primaryPillBg,
            primaryPillFg = primaryPillFg,
            switchTrackOn = switchTrackOn,
            switchThumbOn = switchThumbOn,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SoloistSheetContainer(
    immersive: Boolean,
    maxHeightFraction: Float = 0.85f,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (immersive) {
        com.music.spotui.ui.immersive.sheets.ImmersiveSheet(
            onDismiss = onDismiss,
            imageUrl = com.music.spotui.di.Graph.currentSongState.coverUri.value,
            maxHeightFraction = maxHeightFraction,
        ) {
            content()
        }
    } else {
        LookSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = tone(0xFF1C1C1E),
        ) {
            content()
        }
    }
}

/**
 * Clean, streamlined setup & settings sheet for Spotify Lossless via Soloist (in-app FLAC audio).
 *
 * Works in both Immersive (Light & Dark) and Classic looks:
 *  - Compact header with live status indicator and master switch
 *  - Single-row engine actions (Use here / Restart / Stop or Start)
 *  - Grouped playback settings (Auto-start, Normalisation, 4-tier Quality bar, +-5s Lyrics Sync)
 *  - Collapsible 3-step Setup & Account section (auto-collapses once paired) + Diagnostics log
 */
@Composable
fun SoloistSetupSheet(onDismiss: () -> Unit) {
    val immersive = com.music.spotui.ui.navigation.isImmersive()
    SoloistSheetContainer(
        immersive = immersive,
        maxHeightFraction = 0.90f,
        onDismiss = onDismiss,
    ) {
        SoloistSetupBody(immersive = immersive)
    }
}

@Composable
private fun SoloistSetupBody(immersive: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = rememberSoloistSheetColors(immersive)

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

    val statusDotColor = when {
        state.error != null -> Color(0xFFFF453A)
        state.active || state.playing -> Color(0xFF34C759)
        state.running && state.loggedIn -> if (immersive) Color.White else AppAccent
        state.running -> Color(0xFFFFB74D)
        else -> (if (immersive) Immersive.TextSecondary else AppMuted).copy(alpha = 0.45f)
    }
    val statusSummary = when {
        state.error != null -> state.error!!
        state.active || state.playing -> stringResource(R.string.soloist_status_playing, SoloistEngine.compactQualityLabel(context))
        state.running && state.loggedIn -> stringResource(R.string.soloist_status_ready, connectName)
        state.running -> stringResource(R.string.soloist_status_waiting_pair, connectName)
        pairedAccount != null -> stringResource(R.string.soloist_status_stopped_paired, pairedAccount)
        else -> connectName
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (immersive) Modifier else Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()))
            .padding(horizontal = 18.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SoloistHeaderSection(
            colors = colors,
            statusDotColor = statusDotColor,
            statusSummary = statusSummary,
            hasError = state.error != null,
            supported = supported,
            enabled = enabled,
            onToggleEnabled = { on ->
                Haptics.tick()
                enabled = on
                SoloistEngine.setEnabled(context, on)
            },
        )

        if (!supported) {
            SoloistUnsupportedCard(context = context, colors = colors)
            Spacer(Modifier.height(10.dp))
        } else {
            if (state.running || (keySaved && binaryInstalled)) {
                SoloistEngineStatusCard(
                    context = context,
                    colors = colors,
                    state = state,
                    pairedAccount = pairedAccount,
                    onUseHere = {
                        Haptics.light()
                        scope.launch { SoloistEngine.transferHere(play = false) }
                    },
                    onRestart = {
                        Haptics.tick()
                        SoloistEngine.restart(context)
                    },
                    onStop = {
                        Haptics.tick()
                        SoloistEngine.stop()
                    },
                    onStart = {
                        Haptics.light()
                        enabled = true
                        SoloistEngine.setEnabled(context, true)
                    },
                )
            }

            SoloistPlaybackSettingsCard(
                context = context,
                colors = colors,
                enabled = enabled,
                quality = quality,
                autoStart = autoStart,
                normalise = normalise,
                lyricsOffsetMs = lyricsOffsetMs,
                onQualityChange = { level ->
                    Haptics.tick()
                    quality = level
                    SoloistEngine.setQuality(context, level)
                },
                onAutoStartChange = { on ->
                    Haptics.tick()
                    autoStart = on
                    SoloistEngine.setAutoStart(context, on)
                },
                onNormaliseChange = { on ->
                    Haptics.tick()
                    normalise = on
                    SoloistEngine.setNormalise(context, on)
                },
            )

            SoloistSetupStepsCard(
                context = context,
                colors = colors,
                connectName = connectName,
                setupComplete = setupComplete,
                setupDoneCount = setupDoneCount,
                pairedAccount = pairedAccount,
                showSetup = showSetup,
                onToggleShowSetup = {
                    Haptics.tick()
                    showSetup = !showSetup
                },
                keyInput = keyInput,
                onKeyInputChange = { keyInput = it },
                keySaved = keySaved,
                onSaveKey = {
                    Haptics.tick()
                    SoloistRuntime.setKey(context, keyInput)
                    keyInput = SoloistRuntime.key(context)
                    keySaved = keyInput.isNotEmpty()
                },
                binaryInstalled = binaryInstalled,
                downloadProgress = downloadProgress,
                onDownloadBinary = {
                    Haptics.light()
                    scope.launch { SoloistDownload.fetch(context, force = true) }
                },
                engineRunning = state.running,
                onStartPairing = {
                    Haptics.light()
                    enabled = true
                    SoloistEngine.setEnabled(context, true)
                },
            )

            // Prominent, unmissable WIP notice directly below Setup.
            val warnTint = if (colors.sheetLight) Color(0xFFB45309) else Color(0xFFFBBF24)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(warnTint.copy(alpha = if (colors.sheetLight) 0.11f else 0.14f))
                    .border(1.dp, warnTint.copy(alpha = 0.42f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = stringResource(R.string.soloist_wip_title),
                    color = warnTint,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.soloist_wip_queue_note),
                    color = colors.ink.copy(alpha = 0.90f),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }

            SoloistDiagnosticsCard(
                colors = colors,
                log = state.log,
                showLog = showLog,
                onToggleLog = { showLog = !showLog },
            )

            Text(
                text = stringResource(R.string.soloist_experimental_notice),
                color = colors.muted.copy(alpha = 0.78f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = 4.dp),
            )

            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun SoloistHeaderSection(
    colors: SoloistSheetColors,
    statusDotColor: Color,
    statusSummary: String,
    hasError: Boolean,
    supported: Boolean,
    enabled: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Soloist",
                    color = colors.ink,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFFFFB74D).copy(alpha = if (colors.sheetLight) 0.22f else 0.18f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.soloist_experimental_badge),
                        color = if (colors.sheetLight) Color(0xFFB26A00) else Color(0xFFFFC168),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.ink.copy(alpha = if (colors.sheetLight) 0.10f else 0.14f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.soloist_premium_only_badge),
                        color = colors.ink.copy(alpha = 0.88f),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4.sp,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(statusDotColor))
                Text(
                    text = "$statusSummary · ${stringResource(R.string.soloist_premium_only_note)}",
                    color = if (hasError) Color(0xFFFF453A) else colors.muted,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (supported) {
            Switch(
                checked = enabled,
                onCheckedChange = onToggleEnabled,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = colors.switchTrackOn,
                    checkedThumbColor = colors.switchThumbOn,
                    uncheckedTrackColor = colors.pillBg,
                    uncheckedBorderColor = colors.cardBorder,
                ),
            )
        }
    }
}

@Composable
private fun SoloistUnsupportedCard(context: Context, colors: SoloistSheetColors) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.cardBg)
            .border(0.75.dp, colors.cardBorder, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(R.string.soloist_arm64_only),
            color = colors.ink,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = remember { SoloistRuntime.diagnostics(context) },
            color = colors.muted,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun SoloistEngineStatusCard(
    context: Context,
    colors: SoloistSheetColors,
    state: SoloistEngine.State,
    pairedAccount: String?,
    onUseHere: () -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit,
    onStart: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.cardBg)
            .border(0.75.dp, colors.cardBorder, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val audioDetail = remember(pairedAccount, SoloistAudio.sampleRateHz, SoloistAudio.isFloatPcm, state.expiresInDays) {
            buildString {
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
        }
        if (audioDetail.isNotEmpty()) {
            Text(
                text = audioDetail,
                color = colors.muted,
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
                        bg = colors.primaryPillBg,
                        fg = colors.primaryPillFg,
                        modifier = Modifier.weight(1f),
                        onClick = onUseHere,
                    )
                }
                SoloistActionPill(
                    label = stringResource(R.string.soloist_restart),
                    icon = Icons.Rounded.Refresh,
                    bg = colors.pillBg,
                    fg = colors.ink,
                    modifier = Modifier.weight(1f),
                    onClick = onRestart,
                )
                SoloistActionPill(
                    label = stringResource(R.string.soloist_stop),
                    icon = Icons.Rounded.Stop,
                    bg = colors.pillBg,
                    fg = colors.ink,
                    modifier = Modifier.weight(1f),
                    onClick = onStop,
                )
            } else {
                SoloistActionPill(
                    label = stringResource(R.string.soloist_start),
                    icon = Icons.Rounded.PlayArrow,
                    bg = colors.primaryPillBg,
                    fg = colors.primaryPillFg,
                    modifier = Modifier.weight(1f),
                    onClick = onStart,
                )
            }
        }
    }
}

@Composable
private fun SoloistPlaybackSettingsCard(
    context: Context,
    colors: SoloistSheetColors,
    enabled: Boolean,
    quality: Int,
    autoStart: Boolean,
    normalise: Boolean,
    lyricsOffsetMs: Long,
    onQualityChange: (Int) -> Unit,
    onAutoStartChange: (Boolean) -> Unit,
    onNormaliseChange: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.55f)
            .clip(RoundedCornerShape(22.dp))
            .background(colors.cardBg)
            .border(0.75.dp, colors.cardBorder, RoundedCornerShape(22.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.soloist_quality_title),
                    color = colors.ink,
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
                    color = if (colors.immersive) colors.ink.copy(alpha = 0.78f) else colors.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(colors.pillBg)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val tiers = remember {
                    listOf(
                        SoloistEngine.QUALITY_LOSSLESS to "FLAC",
                        SoloistEngine.QUALITY_VERY_HIGH to "320k",
                        SoloistEngine.QUALITY_HIGH to "160k",
                        SoloistEngine.QUALITY_NORMAL to "96k",
                    )
                }
                tiers.forEach { (level, label) ->
                    val selected = quality == level
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) colors.primaryPillBg else Color.Transparent)
                            .clickable { onQualityChange(level) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (selected) colors.primaryPillFg else colors.ink.copy(alpha = 0.80f),
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
        }

        Box(Modifier.fillMaxWidth().height(0.75.dp).background(colors.dividerCol))

        SoloistCompactSwitchRow(
            title = stringResource(R.string.soloist_autostart_title),
            subtitle = stringResource(R.string.soloist_autostart_detail),
            checked = autoStart,
            accent = colors.switchTrackOn,
            thumbChecked = colors.switchThumbOn,
            ink = colors.ink,
            muted = colors.muted,
            onCheckedChange = onAutoStartChange,
        )
        Box(Modifier.fillMaxWidth().height(0.75.dp).background(colors.dividerCol))
        SoloistCompactSwitchRow(
            title = stringResource(R.string.soloist_normalise_title),
            subtitle = stringResource(R.string.soloist_normalise_detail),
            checked = normalise,
            accent = colors.switchTrackOn,
            thumbChecked = colors.switchThumbOn,
            ink = colors.ink,
            muted = colors.muted,
            onCheckedChange = onNormaliseChange,
        )

        Box(Modifier.fillMaxWidth().height(0.75.dp).background(colors.dividerCol))
        SoloistInlineLyricsOffsetControl(
            colors = colors,
        )
    }
}

@Composable
private fun SoloistInlineLyricsOffsetControl(
    colors: SoloistSheetColors,
) {
    val preloadCount = SoloistEngine.effectivePreloadCount()
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Lyrics Sync & Preload", color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(
                text = "Auto · Preload $preloadCount",
                color = colors.muted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            text = "Lyrics stay locked to hardware audio playback automatically. Soloist 1.9 preloads the next track ($preloadCount) when connected.",
            color = colors.muted,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
        )
    }
}

@Composable
private fun SoloistSetupStepsCard(
    context: Context,
    colors: SoloistSheetColors,
    connectName: String,
    setupComplete: Boolean,
    setupDoneCount: Int,
    pairedAccount: String?,
    showSetup: Boolean,
    onToggleShowSetup: () -> Unit,
    keyInput: String,
    onKeyInputChange: (String) -> Unit,
    keySaved: Boolean,
    onSaveKey: () -> Unit,
    binaryInstalled: Boolean,
    downloadProgress: SoloistDownload.Progress,
    onDownloadBinary: () -> Unit,
    engineRunning: Boolean,
    onStartPairing: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.cardBg)
            .border(0.75.dp, colors.cardBorder, RoundedCornerShape(16.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleShowSetup)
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
                        .background(colors.ink.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("$setupDoneCount", color = colors.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (setupComplete) "Setup & Account" else "Complete Setup ($setupDoneCount/3)",
                    color = colors.ink,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (setupComplete) {
                        "Key saved · Engine ready · ${pairedAccount ?: connectName}"
                    } else {
                        "Add key, download arm64 engine, and pair once in Spotify"
                    },
                    color = colors.muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = if (showSetup) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = colors.muted,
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
                Box(Modifier.fillMaxWidth().height(0.75.dp).background(colors.dividerCol))

                CompactSetupStep(
                    step = 1,
                    title = stringResource(R.string.soloist_step1_title),
                    done = keySaved,
                    accent = if (colors.immersive) colors.ink else colors.accent,
                    ink = colors.ink,
                ) {
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { onKeyInputChange(it.trim()) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.soloist_key_label), fontSize = 12.5.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = if (colors.immersive) colors.ink.copy(alpha = 0.7f) else colors.accent,
                            unfocusedBorderColor = colors.cardBorder,
                            focusedLabelColor = if (colors.immersive) colors.ink else colors.accent,
                            unfocusedLabelColor = colors.muted,
                            focusedTextColor = colors.ink,
                            unfocusedTextColor = colors.ink,
                        ),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoloistActionPill(
                            label = stringResource(R.string.soloist_save_key),
                            icon = null,
                            bg = colors.primaryPillBg,
                            fg = colors.primaryPillFg,
                            modifier = Modifier.weight(1f),
                            onClick = onSaveKey,
                        )
                        SoloistActionPill(
                            label = stringResource(R.string.soloist_get_key),
                            icon = Icons.Rounded.OpenInNew,
                            bg = colors.pillBg,
                            fg = colors.ink,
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

                Box(Modifier.fillMaxWidth().height(0.75.dp).background(colors.dividerCol))

                CompactSetupStep(
                    step = 2,
                    title = stringResource(R.string.soloist_step2_title),
                    done = binaryInstalled,
                    accent = if (colors.immersive) colors.ink else colors.accent,
                    ink = colors.ink,
                ) {
                    when (downloadProgress) {
                        is SoloistDownload.Progress.Running -> {
                            val fraction = downloadProgress.fraction
                            if (fraction != null) {
                                LinearProgressIndicator(
                                    progress = { fraction },
                                    modifier = Modifier.fillMaxWidth().clip(CircleShape),
                                    color = colors.primaryPillBg,
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().clip(CircleShape),
                                    color = colors.primaryPillBg,
                                )
                            }
                        }
                        is SoloistDownload.Progress.Failed -> {
                            Text(downloadProgress.message, color = Color(0xFFFF453A), fontSize = 12.sp)
                        }
                        else -> Unit
                    }
                    SoloistActionPill(
                        label = stringResource(
                            if (binaryInstalled) R.string.soloist_update_binary else R.string.soloist_download_binary,
                        ),
                        icon = Icons.Rounded.Download,
                        bg = if (binaryInstalled) colors.pillBg else colors.primaryPillBg,
                        fg = if (binaryInstalled) colors.ink else colors.primaryPillFg,
                        enabled = downloadProgress !is SoloistDownload.Progress.Running,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onDownloadBinary,
                    )
                }

                Box(Modifier.fillMaxWidth().height(0.75.dp).background(colors.dividerCol))

                CompactSetupStep(
                    step = 3,
                    title = stringResource(R.string.soloist_step3_title),
                    done = pairedAccount != null,
                    accent = if (colors.immersive) colors.ink else colors.accent,
                    ink = colors.ink,
                ) {
                    Text(
                        text = stringResource(R.string.soloist_step3_detail, connectName),
                        color = colors.muted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!engineRunning && keySaved && binaryInstalled) {
                            SoloistActionPill(
                                label = stringResource(R.string.soloist_start_pairing),
                                icon = Icons.Rounded.PlayArrow,
                                bg = colors.primaryPillBg,
                                fg = colors.primaryPillFg,
                                modifier = Modifier.weight(1f),
                                onClick = onStartPairing,
                            )
                        }
                        SoloistActionPill(
                            label = stringResource(R.string.soloist_open_spotify),
                            icon = Icons.Rounded.OpenInNew,
                            bg = colors.pillBg,
                            fg = colors.ink,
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
}

@Composable
private fun SoloistDiagnosticsCard(
    colors: SoloistSheetColors,
    log: List<String>,
    showLog: Boolean,
    onToggleLog: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.cardBg)
            .border(0.75.dp, colors.cardBorder, RoundedCornerShape(14.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleLog)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Diagnostics log (${log.size})",
                color = colors.muted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (log.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            Haptics.tick()
                            clipboard.setText(AnnotatedString(log.joinToString("\n")))
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Rounded.ContentCopy, null, tint = colors.ink, modifier = Modifier.size(14.dp))
                    Text("Copy", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Icon(
                imageVector = if (showLog) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = colors.muted,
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
                    .background(if (colors.sheetLight) Color.Black.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.40f))
                    .padding(10.dp),
            ) {
                SelectionContainer {
                    Text(
                        text = log.takeLast(80).joinToString("\n").ifEmpty { "No log output yet." },
                        color = colors.ink.copy(alpha = 0.78f),
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 14.5.sp,
                    )
                }
            }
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
    thumbChecked: Color = Color.White,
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
            colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = thumbChecked),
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
@Composable
fun SoloistLyricsSyncSheet(onDismiss: () -> Unit) {
    val immersive = com.music.spotui.ui.navigation.isImmersive()
    SoloistSheetContainer(immersive = immersive, onDismiss = onDismiss) {
        SoloistLyricsSyncBody(immersive = immersive)
    }
}

@Composable
private fun SoloistLyricsSyncBody(immersive: Boolean) {
    val context = LocalContext.current
    val colors = rememberSoloistSheetColors(immersive)
    val offsetMs by SoloistEngine.lyricsOffsetMs.collectAsState()
    val autoLagMs = remember(SoloistAudio.aheadMs) { SoloistEngine.autoBufferLagMs() }
    val isDefaultOffset = offsetMs == SoloistEngine.DEFAULT_LYRICS_OFFSET_MS

    LaunchedEffect(Unit) { SoloistEngine.loadLyricsOffset(context) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (immersive) Modifier else Modifier.navigationBarsPadding())
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text("Lyrics Sync", color = colors.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = if (SoloistEngine.isHandlingPlayback) {
                        "Soloist buffer auto-lag: ${autoLagMs} ms"
                    } else {
                        "Adjust lyric timing across all playback sources"
                    },
                    color = colors.muted,
                    fontSize = 12.sp,
                )
            }
            Text(
                text = SoloistEngine.formatLyricsOffset(offsetMs),
                color = if (isDefaultOffset) colors.muted else colors.ink,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colors.pillBg)
                .padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            Text(
                text = stringResource(R.string.soloist_lyrics_disclaimer),
                color = colors.muted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }

        Box(Modifier.fillMaxWidth().height(38.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(width = 2.dp, height = 11.dp)
                    .clip(CircleShape)
                    .background(colors.muted.copy(alpha = 0.45f)),
            )
            Slider(
                value = offsetMs.toFloat(),
                onValueChange = { v ->
                    val stepped = (round(v / 50f) * 50f).toLong()
                    val snapped = if (kotlin.math.abs(stepped - SoloistEngine.DEFAULT_LYRICS_OFFSET_MS) <= 50L) {
                        SoloistEngine.DEFAULT_LYRICS_OFFSET_MS
                    } else {
                        stepped
                    }
                    SoloistEngine.setLyricsOffsetMs(context, snapped)
                },
                valueRange = SoloistEngine.LYRICS_OFFSET_MIN_MS.toFloat()..SoloistEngine.LYRICS_OFFSET_MAX_MS.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = if (colors.sheetLight) Color(0xFF111114) else Color.White,
                    activeTrackColor = if (immersive) (if (colors.sheetLight) Color(0xFF111114) else Color.White) else colors.accent,
                    inactiveTrackColor = colors.trackInactive,
                ),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Later (-5s)", color = colors.muted, fontSize = 11.sp)
            Text(
                "Default (0.00s)",
                color = if (isDefaultOffset) colors.ink else colors.muted,
                fontSize = 11.sp,
                fontWeight = if (isDefaultOffset) FontWeight.SemiBold else FontWeight.Normal,
            )
            Text("Earlier (+5s)", color = colors.muted, fontSize = 11.sp)
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SoloistActionPill("-0.1s", null, colors.pillBg, colors.ink, Modifier.weight(1f)) {
                Haptics.tick()
                SoloistEngine.setLyricsOffsetMs(context, offsetMs - 100L)
            }
            SoloistActionPill(
                label = "Reset",
                icon = null,
                bg = if (!isDefaultOffset) colors.ink.copy(alpha = 0.16f) else colors.pillBg,
                fg = if (!isDefaultOffset) colors.ink else colors.muted,
                modifier = Modifier.weight(1f),
                enabled = !isDefaultOffset,
            ) {
                Haptics.tick()
                SoloistEngine.setLyricsOffsetMs(context, SoloistEngine.DEFAULT_LYRICS_OFFSET_MS)
            }
            SoloistActionPill("+0.1s", null, colors.pillBg, colors.ink, Modifier.weight(1f)) {
                Haptics.tick()
                SoloistEngine.setLyricsOffsetMs(context, offsetMs + 100L)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}
