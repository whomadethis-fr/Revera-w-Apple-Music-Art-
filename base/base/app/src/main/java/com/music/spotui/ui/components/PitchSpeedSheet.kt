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
 * Defaults to synced mode ("Sync Pitch & Speed"), where one fluid control adjusts tempo and pitch
 * together like a turntable/tape deck (slowed & reverb / nightcore). Unlinking lets you tune
 * speed and pitch independently in semitones.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PitchSpeedSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val immersive = isImmersive()
    val ink = if (immersive) Immersive.Text else AppText
    val muted = if (immersive) Immersive.TextSecondary else AppMuted
    val accent = if (immersive) Immersive.Accent else AppAccent
    val cardBg = if (immersive) Color.White.copy(alpha = 0.07f) else tone(0xFF282828)

    val synced = EqualizerPref.pitchSpeedSynced
    var speedDraft by remember(EqualizerPref.speed) { mutableFloatStateOf(EqualizerPref.speed) }
    var pitchDraft by remember(EqualizerPref.pitch) { mutableFloatStateOf(EqualizerPref.pitch) }

    val effectivePitch = if (synced) speedDraft else pitchDraft
    val semitones = pitchRatioToSemitones(effectivePitch)
    val isDefault = abs(speedDraft - 1f) < 0.005f && abs(effectivePitch - 1f) < 0.005f
    val externalCast = com.music.spotui.cast.CastPlayback.active

    fun commit(s: Float, p: Float, sync: Boolean = synced) {
        val cs = ((s * 100f).roundToInt() / 100f).coerceIn(0.5f, 2f)
        val cp = if (sync) cs else ((p * 100f).roundToInt() / 100f).coerceIn(0.5f, 2f)
        speedDraft = cs
        pitchDraft = cp
        EqualizerPref.setSpeedAndPitch(ctx, cs, cp, sync)
    }

    LookSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = tone(0xFF1C1C1E),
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
                            .background(Color.White.copy(alpha = 0.10f))
                            .clickable {
                                Haptics.tick()
                                speedDraft = 1f
                                pitchDraft = 1f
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
                    .border(0.75.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(16.dp))
                    .clickable {
                        Haptics.tick()
                        val next = !synced
                        EqualizerPref.setPitchSpeedSynced(ctx, next)
                        if (next) pitchDraft = speedDraft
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
                        if (next) pitchDraft = speedDraft
                    },
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = accent,
                        checkedThumbColor = Color.White,
                    ),
                )
            }

            if (synced) {
                // Unified Pitch + Speed slider (linked as one)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .border(0.75.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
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
                            StepPill(Icons.Rounded.Remove, ink) {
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
                            StepPill(Icons.Rounded.Add, ink) {
                                Haptics.tick()
                                commit(speedDraft + 0.05f, speedDraft + 0.05f, sync = true)
                            }
                        }
                    }
                    Slider(
                        value = speedDraft,
                        onValueChange = { v ->
                            val snapped = if (abs(v - 1f) < 0.02f) 1f else v
                            speedDraft = snapped
                            pitchDraft = snapped
                            EqualizerPref.setSpeedAndPitch(ctx, snapped, snapped, synced = true)
                        },
                        valueRange = 0.5f..1.75f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = accent,
                            inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                        ),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("0.50× (-12 st)", color = muted, fontSize = 11.sp)
                        Text("1.00× (0 st)", color = muted, fontSize = 11.sp)
                        Text("1.75× (+9.7 st)", color = muted, fontSize = 11.sp)
                    }
                }
            } else {
                // Separate Speed & Pitch sliders when unlinked
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .border(0.75.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(stringResource(R.string.playback_speed), color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(String.format(Locale.US, "%.2f×", speedDraft), color = accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                        Slider(
                            value = speedDraft,
                            onValueChange = { v ->
                                val snapped = if (abs(v - 1f) < 0.02f) 1f else v
                                speedDraft = snapped
                                EqualizerPref.setSpeedAndPitch(ctx, snapped, pitchDraft, synced = false)
                            },
                            valueRange = 0.5f..2.0f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = accent,
                                inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                            ),
                        )
                    }
                    Column {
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
                        Slider(
                            value = stVal,
                            onValueChange = { st ->
                                val snappedSt = if (abs(st) < 0.25f) 0f else st
                                val ratio = semitonesToPitchRatio(snappedSt)
                                pitchDraft = ratio
                                EqualizerPref.setSpeedAndPitch(ctx, speedDraft, ratio, synced = false)
                            },
                            valueRange = -12f..12f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = accent,
                                inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                            ),
                        )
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
                            .background(if (active) accent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.07f))
                            .border(
                                width = 0.75.dp,
                                color = if (active) accent.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.08f),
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
private fun StepPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.10f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
    }
}
