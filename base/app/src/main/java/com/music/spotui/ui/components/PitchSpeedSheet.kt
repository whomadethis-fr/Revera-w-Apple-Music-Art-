/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.components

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.data.preferences.EqualizerPref
import com.music.spotui.di.Haptics
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.navigation.isImmersive
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Converts a pitch frequency ratio (0.5..2.0) to musical semitones (-12..+12). */
internal fun pitchRatioToSemitones(ratio: Float): Float =
    (12.0 * ln(ratio.coerceIn(0.5f, 2f).toDouble()) / ln(2.0)).toFloat()

/** Converts musical semitones (-12..+12) to a pitch frequency ratio (0.5..2.0). */
internal fun semitonesToPitchRatio(semitones: Float): Float =
    2.0.pow(semitones.coerceIn(-12f, 12f).toDouble() / 12.0).toFloat()

/** Maps playback speed (0.50×..2.00×) onto a symmetric octave coordinate [-1f..+1f] so 1.00× sits at exact 0.0 (50% center). */
private fun speedToOctave(speed: Float): Float =
    (ln(speed.coerceIn(0.5f, 2f).toDouble()) / ln(2.0)).toFloat().coerceIn(-1f, 1f)

/** Inverse of [speedToOctave]: converts symmetric [-1f..+1f] slider position back to 0.50×..2.00× speed. */
private fun octaveToSpeed(octave: Float): Float =
    2.0.pow(octave.coerceIn(-1f, 1f).toDouble()).toFloat()

/** Formats a compact summary of the current speed & pitch for menu rows. */
internal fun formatSpeedPitchSummary(speed: Float, pitch: Float, synced: Boolean): String {
    val spdText = String.format(Locale.US, "%.2f×", speed)
    val st = pitchRatioToSemitones(pitch)
    val stText = if (abs(st) < 0.05f) "0 st" else String.format(Locale.US, "%+.1f st", st)
    return when {
        abs(speed - 1f) < 0.005f && abs(pitch - 1f) < 0.005f -> "1.00× · 0 st"
        synced -> "$spdText · $stText"
        else -> "$spdText · $stText"
    }
}

private val PRESET_RATES = listOf(0.80f, 0.85f, 0.90f, 1.00f, 1.15f, 1.25f)

/**
 * Unified Pitch & Speed control sheet opened from the Now Playing three-dot menu.
 *
 * Uses a symmetric logarithmic octave scale (`-1..+1`, i.e. `0.50×..2.00×`) so `1.00×` (0 st)
 * sits mathematically and visually in the exact center of the slider with a subtle detent tick
 * and haptic snap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PitchSpeedSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val immersive = isImmersive()
    val overPlayer = com.music.spotui.ui.navigation.PlayerSheet.open.value
    val isLight = immersive && Immersive.isLight && !overPlayer
    val ink = if (immersive) (if (isLight) Color(0xFF111114) else Color.White) else AppText
    val muted = if (immersive) ink.copy(alpha = 0.60f) else AppMuted
    val accent = if (immersive) Immersive.Accent else AppAccent
    val sheetBg = if (immersive) (if (isLight) Color(0xFFF7F7FA) else Color(0xFF141418)) else tone(0xFF1C1C1E)
    val cardBg = when {
        !immersive -> tone(0xFF282828)
        isLight -> Color.Black.copy(alpha = 0.045f)
        else -> Color.White.copy(alpha = 0.07f)
    }
    val cardBorder = if (isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.09f)
    val pillBg = if (isLight) Color.Black.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.09f)
    val trackInactive = if (isLight) Color.Black.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.16f)

    val synced = EqualizerPref.pitchSpeedSynced
    var speedDraft by remember(EqualizerPref.speed) { mutableFloatStateOf(EqualizerPref.speed) }
    var pitchDraft by remember(EqualizerPref.pitch) { mutableFloatStateOf(EqualizerPref.pitch) }
    var speedCentered by remember { mutableStateOf(abs(speedDraft - 1f) < 0.005f) }
    var pitchCentered by remember { mutableStateOf(abs(pitchDraft - 1f) < 0.005f) }

    val effectivePitch = if (synced) speedDraft else pitchDraft
    val semitones = pitchRatioToSemitones(effectivePitch)
    val isDefault = abs(speedDraft - 1f) < 0.005f && abs(effectivePitch - 1f) < 0.005f
    val externalCast = com.music.spotui.cast.CastPlayback.active

    fun commit(s: Float, p: Float, sync: Boolean = synced) {
        val cs = ((s * 100f).roundToInt() / 100f).coerceIn(0.5f, 2f)
        val cp = if (sync) cs else ((p * 100f).roundToInt() / 100f).coerceIn(0.5f, 2f)
        speedDraft = cs
        pitchDraft = cp
        speedCentered = abs(cs - 1f) < 0.005f
        pitchCentered = abs(cp - 1f) < 0.005f
        EqualizerPref.setSpeedAndPitch(ctx, cs, cp, sync)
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
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header + Reset button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.pitch_speed_title),
                        color = ink,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = formatSpeedPitchSummary(speedDraft, effectivePitch, synced),
                        color = accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (!isDefault) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(pillBg)
                            .clickable {
                                Haptics.tick()
                                speedDraft = 1f
                                pitchDraft = 1f
                                speedCentered = true
                                pitchCentered = true
                                EqualizerPref.resetSpeedAndPitch(ctx)
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = null,
                            tint = ink,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.lyrics_sources_reset),
                            color = ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // Sync Pitch & Speed toggle card
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(16.dp))
                    .clickable {
                        Haptics.tick()
                        val next = !synced
                        EqualizerPref.setPitchSpeedSynced(ctx, next)
                        if (next) {
                            pitchDraft = speedDraft
                            pitchCentered = speedCentered
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = if (synced) Icons.Rounded.Link else Icons.Rounded.LinkOff,
                    contentDescription = null,
                    tint = if (synced) accent else muted,
                    modifier = Modifier.size(22.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.pitch_speed_sync_title),
                        color = ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.pitch_speed_sync_detail),
                        color = muted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
                Switch(
                    checked = synced,
                    onCheckedChange = { next ->
                        Haptics.tick()
                        EqualizerPref.setPitchSpeedSynced(ctx, next)
                        if (next) {
                            pitchDraft = speedDraft
                            pitchCentered = speedCentered
                        }
                    },
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = accent,
                        checkedThumbColor = Color.White,
                    ),
                )
            }

            if (synced) {
                // Unified Pitch + Speed slider (symmetric octave scale: -1..+1 -> 0.50×..2.00× with 1.00× dead center)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .border(0.75.dp, cardBorder, RoundedCornerShape(18.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.pitch_speed_linked_label),
                            color = ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StepPill(Icons.Rounded.Remove, ink, pillBg) {
                                Haptics.tick()
                                commit(speedDraft - 0.05f, speedDraft - 0.05f, sync = true)
                            }
                            Text(
                                text = "${String.format(Locale.US, "%.2f×", speedDraft)}  ·  ${
                                    if (abs(semitones) < 0.05f) "0.0 st"
                                    else String.format(Locale.US, "%+.1f st", semitones)
                                }",
                                color = accent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            StepPill(Icons.Rounded.Add, ink, pillBg) {
                                Haptics.tick()
                                commit(speedDraft + 0.05f, speedDraft + 0.05f, sync = true)
                            }
                        }
                    }
                    CenteredDetentSlider(
                        value = speedToOctave(speedDraft),
                        valueRange = -1f..1f,
                        accent = accent,
                        trackInactive = trackInactive,
                        detentColor = muted.copy(alpha = 0.50f),
                        isLight = isLight,
                        onValueChange = { t ->
                            val snappedT = if (abs(t) < 0.045f) 0f else t
                            val atCenter = snappedT == 0f
                            if (atCenter && !speedCentered) Haptics.tick()
                            speedCentered = atCenter
                            pitchCentered = atCenter
                            val next = if (atCenter) 1f else ((octaveToSpeed(snappedT) * 100f).roundToInt() / 100f).coerceIn(0.5f, 2f)
                            speedDraft = next
                            pitchDraft = next
                            EqualizerPref.setSpeedAndPitch(ctx, next, next, synced = true)
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("0.50× (-12 st)", color = muted, fontSize = 11.sp)
                        Text(
                            text = "1.00× (0 st)",
                            color = if (speedCentered) accent else muted,
                            fontSize = 11.sp,
                            fontWeight = if (speedCentered) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        Text("2.00× (+12 st)", color = muted, fontSize = 11.sp)
                    }
                }
            } else {
                // Separate Speed & Pitch sliders when unlinked (both centered at 1.00× / 0.0 st)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .border(0.75.dp, cardBorder, RoundedCornerShape(18.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(stringResource(R.string.playback_speed), color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(String.format(Locale.US, "%.2f×", speedDraft), color = accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                        CenteredDetentSlider(
                            value = speedToOctave(speedDraft),
                            valueRange = -1f..1f,
                            accent = accent,
                            trackInactive = trackInactive,
                            detentColor = muted.copy(alpha = 0.50f),
                            isLight = isLight,
                            onValueChange = { t ->
                                val snappedT = if (abs(t) < 0.045f) 0f else t
                                val atCenter = snappedT == 0f
                                if (atCenter && !speedCentered) Haptics.tick()
                                speedCentered = atCenter
                                val next = if (atCenter) 1f else ((octaveToSpeed(snappedT) * 100f).roundToInt() / 100f).coerceIn(0.5f, 2f)
                                speedDraft = next
                                EqualizerPref.setSpeedAndPitch(ctx, next, pitchDraft, synced = false)
                            },
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("0.50×", color = muted, fontSize = 10.5.sp)
                            Text(
                                text = "1.00×",
                                color = if (speedCentered) accent else muted,
                                fontSize = 10.5.sp,
                                fontWeight = if (speedCentered) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            Text("2.00×", color = muted, fontSize = 10.5.sp)
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val stVal = pitchRatioToSemitones(pitchDraft)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(stringResource(R.string.pitch_label), color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (abs(stVal) < 0.05f) "0.0 st" else String.format(Locale.US, "%+.1f st", stVal),
                                color = accent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        CenteredDetentSlider(
                            value = stVal,
                            valueRange = -12f..12f,
                            accent = accent,
                            trackInactive = trackInactive,
                            detentColor = muted.copy(alpha = 0.50f),
                            isLight = isLight,
                            onValueChange = { st ->
                                val snappedSt = if (abs(st) < 0.45f) 0f else st
                                val atCenter = snappedSt == 0f
                                if (atCenter && !pitchCentered) Haptics.tick()
                                pitchCentered = atCenter
                                val ratio = if (atCenter) 1f else semitonesToPitchRatio(snappedSt)
                                pitchDraft = ratio
                                EqualizerPref.setSpeedAndPitch(ctx, speedDraft, ratio, synced = false)
                            },
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("-12 st", color = muted, fontSize = 10.5.sp)
                            Text(
                                text = "0 st",
                                color = if (pitchCentered) accent else muted,
                                fontSize = 10.5.sp,
                                fontWeight = if (pitchCentered) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            Text("+12 st", color = muted, fontSize = 10.5.sp)
                        }
                    }
                }
            }

            // Quick presets row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PRESET_RATES.forEach { preset ->
                    val active = abs(speedDraft - preset) < 0.015f && (!synced || abs(effectivePitch - preset) < 0.015f)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (active) accent.copy(alpha = if (isLight) 0.16f else 0.24f) else pillBg)
                            .border(
                                width = 0.75.dp,
                                color = if (active) accent.copy(alpha = 0.75f) else cardBorder,
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clickable {
                                Haptics.tick()
                                commit(preset, if (synced) preset else pitchDraft, synced)
                            }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (preset == 1f) "1×" else String.format(Locale.US, "%.2f×", preset),
                            color = if (active) accent else ink,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }

            if (externalCast) {
                Text(
                    text = stringResource(R.string.pitch_speed_cast_note),
                    color = muted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun CenteredDetentSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accent: Color,
    trackInactive: Color,
    detentColor: Color,
    isLight: Boolean,
    onValueChange: (Float) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Center tick mark indicating exact 1.00× / 0 st neutral midpoint.
        Box(
            modifier = Modifier
                .size(width = 2.dp, height = 11.dp)
                .clip(CircleShape)
                .background(detentColor),
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = if (isLight) accent else Color.White,
                activeTrackColor = accent,
                inactiveTrackColor = trackInactive,
            ),
        )
    }
}

@Composable
private fun StepPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    bg: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
    }
}
