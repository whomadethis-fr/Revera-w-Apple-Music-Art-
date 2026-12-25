package com.music.spotui.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import app.myspoti.engine.R
import com.music.spotui.data.preferences.EqPreset
import com.music.spotui.data.preferences.EqualizerPref
import com.music.spotui.di.EqBands
import com.music.spotui.di.Spatial
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppBackground
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone

/** "+3", "0", "-1.5": a gain as both looks show it. */
internal fun dbText(db: Float): String {
    val v = Math.round(db * 2) / 2f
    val s = if (v == Math.floor(v.toDouble()).toFloat()) v.toInt().toString() else String.format(java.util.Locale.getDefault(), "%.1f", v)
    return if (v > 0) "+$s" else s
}

/** The spatial width in steps of 5 %. */
internal fun widthStep(width: Float): Float = Math.round(width * 20) / 20f

/** "160 %", "160%": the spatial width as a percentage, in the phone's language. */
internal fun widthText(width: Float): String =
    java.text.NumberFormat.getPercentInstance(java.util.Locale.getDefault()).format(widthStep(width).toDouble())

/** "1×", "1,25×" in the phone's language. */
internal fun speedText(speed: Float): String = com.music.spotui.ui.components.speedLabel(speed.toDouble()) + "×"

/** "31 Hz", "1 kHz", "16 kHz". */
@Composable
internal fun eqBandLabel(band: Int): String {
    val hz = EqBands.FREQUENCIES[band]
    return if (hz >= 1000f) stringResource(R.string.equalizer_khz, com.music.spotui.ui.components.speedLabel(hz / 1000.0))
    else stringResource(R.string.equalizer_hz, hz.toInt().toString())
}

internal fun eqPresetLabel(p: EqPreset): Int = when (p) {
    EqPreset.FLAT -> R.string.eq_preset_flat
    EqPreset.BASS_BOOST -> R.string.eq_preset_bass_boost
    EqPreset.BASS_CUT -> R.string.eq_preset_bass_cut
    EqPreset.TREBLE_BOOST -> R.string.eq_preset_treble_boost
    EqPreset.TREBLE_CUT -> R.string.eq_preset_treble_cut
    EqPreset.VOCAL -> R.string.eq_preset_vocal
    EqPreset.ROCK -> R.string.eq_preset_rock
    EqPreset.POP -> R.string.eq_preset_pop
    EqPreset.JAZZ -> R.string.eq_preset_jazz
    EqPreset.CLASSICAL -> R.string.eq_preset_classical
    EqPreset.ELECTRONIC -> R.string.eq_preset_electronic
    EqPreset.HIP_HOP -> R.string.eq_preset_hip_hop
    EqPreset.ACOUSTIC -> R.string.eq_preset_acoustic
    EqPreset.SPOKEN_WORD -> R.string.eq_preset_spoken_word
    EqPreset.CUSTOM -> R.string.eq_preset_custom
}
