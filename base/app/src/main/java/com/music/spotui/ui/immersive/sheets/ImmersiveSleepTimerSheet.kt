/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.immersive.sheets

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.di.Haptics
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.immersive.Immersive
import java.util.Locale
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Formats remaining sleep timer milliseconds as `M:SS` or `H:MM:SS`. */
internal fun formatSleepCountdown(remainingMs: Long): String {
    val totalSec = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%d:%02d", mins, secs)
    }
}

/**
 * Sleep Timer sheet opened from the Now Playing three-dot menu.
 *
 * Shows a live ticking countdown with `+5 min` extension and Turn Off controls when active,
 * quick preset durations (5 min .. 1 hour + End of track), and a custom duration picker
 * (1..120 min) with Apple Music-style tactile detents.
 */
@Composable
fun ImmersiveSleepTimerSheet(onDismiss: () -> Unit) {
    val sleepEndsAt = SongPlayer.sleepEndsAt.value
    var remainingMs by remember(sleepEndsAt) { mutableStateOf(SongPlayer.sleepRemainingMs()) }
    var customMinutes by remember { mutableIntStateOf(20) }

    LaunchedEffect(sleepEndsAt) {
        if (sleepEndsAt == null) {
            remainingMs = null
            return@LaunchedEffect
        }
        if (sleepEndsAt < 0L) {
            remainingMs = -1L
            return@LaunchedEffect
        }
        while (true) {
            val left = SongPlayer.sleepRemainingMs()
            remainingMs = left
            if (left == null || left <= 0L) break
            delay(1_000L)
        }
    }

    ImmersiveSheet(onDismiss = onDismiss) {
        val accent = LocalImmersiveSheetTint.current.accent
        val isLight = LocalImmersiveSheetLight.current
        val ink = if (isLight) Color(0xFF111114) else Color.White
        val muted = ink.copy(alpha = 0.60f)
        val cardBg = if (isLight) Color.Black.copy(alpha = 0.045f) else Color.White.copy(alpha = 0.06f)
        val cardBorder = if (isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.09f)
        val pillBg = if (isLight) Color.Black.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.12f)
        val trackInactive = if (isLight) Color.Black.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.16f)
        val isEndOfTrack = sleepEndsAt != null && sleepEndsAt < 0L
        val isTimed = sleepEndsAt != null && sleepEndsAt > 0L && (remainingMs ?: 0L) > 0L
        val active = isEndOfTrack || isTimed

        ImmersiveSheetTitle(stringResource(R.string.context_menu_sleep_timer))

        // Live active countdown hero card
        if (active) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(accent.copy(alpha = 0.14f))
                    .border(0.75.dp, accent.copy(alpha = 0.32f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bedtime,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column {
                            Text(
                                text = if (isEndOfTrack) {
                                    stringResource(R.string.sleep_timer_end_of_track_short)
                                } else {
                                    formatSleepCountdown(remainingMs ?: 0L)
                                },
                                style = Immersive.Title.copy(
                                    color = ink,
                                    fontSize = if (isEndOfTrack) 17.sp else 24.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFeatureSettings = "tnum",
                                ),
                            )
                            Text(
                                text = if (isEndOfTrack) {
                                    stringResource(R.string.sleep_timer_stops_after_track)
                                } else {
                                    stringResource(R.string.sleep_timer_fade_note)
                                },
                                style = Immersive.Caption.copy(color = muted),
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isTimed) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(pillBg)
                                .clickable {
                                    Haptics.confirm()
                                    SongPlayer.extendSleepTimer(5)
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.sleep_timer_add_five),
                                color = ink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFFFF453A).copy(alpha = 0.16f))
                            .border(0.75.dp, Color(0xFFFF453A).copy(alpha = 0.36f), RoundedCornerShape(12.dp))
                            .clickable {
                                Haptics.toggle(false)
                                SongPlayer.setSleepTimer(null)
                                onDismiss()
                            }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.context_menu_sleep_timer_turn_off),
                            color = if (isLight) Color(0xFFD93025) else Color(0xFFFF6961),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        // Preset durations (5m, 10m, 15m, 30m, 45m, 1h, End of track)
        val presets = buildList {
            for (m in listOf(5, 10, 15, 30, 45)) add(stringResource(R.string.sleep_minutes, m) to m)
            add(stringResource(R.string.mute_chat_duration_one_hour) to 60)
            add(stringResource(R.string.context_menu_sleep_timer_end_of_track) to 0)
        }
        presets.forEach { (label, minutes) ->
            val selected = minutes == 0 && isEndOfTrack
            ImmersiveSheetOption(
                label = label,
                selected = selected,
            ) {
                Haptics.confirm()
                SongPlayer.setSleepTimer(minutes)
                onDismiss()
            }
        }

        Spacer(Modifier.height(10.dp))

        // Custom countdown duration card (1..120 minutes)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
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
                    text = stringResource(R.string.sleep_timer_custom_title),
                    color = ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TimerStepButton(Icons.Rounded.Remove, ink = ink, bg = pillBg) {
                        val next = (customMinutes - 5).coerceAtLeast(1)
                        if (next != customMinutes) {
                            customMinutes = next
                            Haptics.detent()
                        } else {
                            Haptics.boundary()
                        }
                    }
                    Text(
                        text = stringResource(R.string.sleep_minutes, customMinutes),
                        color = accent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    TimerStepButton(Icons.Rounded.Add, ink = ink, bg = pillBg) {
                        val next = (customMinutes + 5).coerceAtMost(120)
                        if (next != customMinutes) {
                            customMinutes = next
                            Haptics.detent()
                        } else {
                            Haptics.boundary()
                        }
                    }
                }
            }
            Slider(
                value = customMinutes.toFloat(),
                onValueChange = { raw ->
                    val next = raw.roundToInt().coerceIn(1, 120)
                    if (next != customMinutes) {
                        customMinutes = next
                        if (next == 1 || next == 120) Haptics.boundary() else Haptics.detent()
                    }
                },
                valueRange = 1f..120f,
                colors = SliderDefaults.colors(
                    thumbColor = if (isLight) accent else Color.White,
                    activeTrackColor = accent,
                    inactiveTrackColor = trackInactive,
                ),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.sleep_timer_fade_note),
                    color = muted,
                    fontSize = 11.5.sp,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(accent)
                        .clickable {
                            Haptics.confirm()
                            SongPlayer.setSleepTimer(customMinutes)
                            onDismiss()
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.sleep_timer_start),
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun TimerStepButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    ink: Color,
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
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
    }
}
