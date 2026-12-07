package com.music.spotui.ui.components

import android.content.SharedPreferences
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.data.preferences.Look
import com.music.spotui.data.preferences.LookPref
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText

data class LyricsAppearance(val percent: Int, val argb: Int) {
    val scale: Float get() = percent / 100f
    fun color(default: Color): Color = if (argb == 0) default else Color(argb)
}

@Composable
fun rememberLyricsAppearance(): LyricsAppearance {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("settings_prefs", 0) }
    fun read() = LyricsAppearance(prefs.getInt("lyrics_text_percent", 100).coerceIn(70, 140), prefs.getInt("lyrics_text_color", 0))
    var appearance by remember(prefs) { mutableStateOf(read()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "lyrics_text_percent" || key == "lyrics_text_color") appearance = read()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        appearance = read()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return appearance
}

@Composable
fun LyricsAppearanceControls() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("settings_prefs", 0) }
    val appearance = rememberLyricsAppearance()
    val immersive = LookPref.look == Look.IMMERSIVE
    val isLight = immersive && Immersive.isLight
    val ink = if (immersive) Immersive.Text else AppText
    val muted = if (immersive) Immersive.TextSecondary else AppMuted
    val accent = if (immersive) Immersive.Accent else MaterialTheme.colorScheme.primary
    val trackBg = if (isLight) Color.Black.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.08f)
    val swatchBorder = if (isLight) Color.Black.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.18f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.extension_detail_size),
                style = if (immersive) Immersive.Body else MaterialTheme.typography.bodyLarge,
                color = ink,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(trackBg)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                for (percent in listOf(70, 85, 100, 120, 140)) {
                    val chosen = appearance.percent == percent
                    val pillBg by animateColorAsState(
                        targetValue = if (chosen) accent else Color.Transparent,
                        animationSpec = tween(150),
                        label = "lyricsSizePill",
                    )
                    val labelColor by animateColorAsState(
                        targetValue = if (chosen) Color.White else muted,
                        animationSpec = tween(150),
                        label = "lyricsSizeLabel",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(pillBg)
                            .clickable(role = Role.Tab) {
                                prefs.edit().putInt("lyrics_text_percent", percent).apply()
                            }
                            .semantics { selected = chosen }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "$percent%",
                            color = labelColor,
                            fontSize = 13.sp,
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = stringResource(R.string.supporter_accent),
                style = if (immersive) Immersive.Body else MaterialTheme.typography.bodyLarge,
                color = ink,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val autoSelected = appearance.argb == 0
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (autoSelected) accent else trackBg)
                        .clickable(role = Role.RadioButton) {
                            prefs.edit().putInt("lyrics_text_color", 0).apply()
                        }
                        .semantics { selected = autoSelected }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.language_auto),
                        color = if (autoSelected) Color.White else ink,
                        fontSize = 13.sp,
                        fontWeight = if (autoSelected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
                for ((color, label) in listOf(
                    0xFF80CBC4.toInt() to R.string.color_green,
                    0xFF90CAF9.toInt() to R.string.color_blue,
                    0xFFF48FB1.toInt() to R.string.color_pink,
                )) {
                    val name = stringResource(label)
                    val chosen = appearance.argb == color
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(color))
                            .border(
                                width = if (chosen) 2.5.dp else 1.dp,
                                color = if (chosen) ink else swatchBorder,
                                shape = CircleShape,
                            )
                            .clickable(role = Role.RadioButton) {
                                prefs.edit().putInt("lyrics_text_color", color).apply()
                            }
                            .semantics {
                                contentDescription = name
                                selected = chosen
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (chosen) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = Color(0xFF111114),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
