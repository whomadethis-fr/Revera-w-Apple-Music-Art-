// Adapted from Square's customizable glass system (https://github.com/Lelonio/Square), GPL-3.0.
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.data.preferences.GlassRefractionStyle
import com.music.spotui.data.preferences.GlassTintMode
import com.music.spotui.data.preferences.LiquidGlassPref
import com.music.spotui.data.preferences.LiquidGlassPreset
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.shell.LiquidGlassAvailability
import com.music.spotui.ui.immersive.shell.liquidGlassAvailability
import com.music.spotui.ui.navigation.isImmersive
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone

/**
 * Dedicated Liquid Glass settings sheet inspired by Square's customizable glass system.
 * Disabled by default; includes Lightweight, Balanced, Full Liquid Glass, and Custom presets
 * plus independent controls for blur, frost transparency, refraction strength/style, tint,
 * highlight, reflection, and edge/rim intensity.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiquidGlassSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val immersive = isImmersive()
    val availability = liquidGlassAvailability()
    val unsupported = availability == LiquidGlassAvailability.UNSUPPORTED
    val lowPerf = remember(ctx) { LiquidGlassPref.isLowPerformanceDevice(ctx) }

    val ink = if (immersive) Immersive.Text else AppText
    val muted = if (immersive) Immersive.TextSecondary else AppMuted
    val accent = if (immersive) Immersive.Accent else AppAccent
    val cardBg = if (immersive) Immersive.Raised.copy(alpha = 0.85f) else tone(0xFF282828)

    LookSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = tone(0xFF1C1C1E),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.lg_settings_title),
                color = ink,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
            )

            // Live glass preview pill
            LiquidGlassPreviewCard(accent = accent, ink = ink, muted = muted)

            // Master switch (OFF by default)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .clickable(enabled = !unsupported) { LiquidGlassPref.set(ctx, !LiquidGlassPref.on) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(stringResource(R.string.lg_enable_title), color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = when {
                            unsupported -> stringResource(R.string.settings_liquid_glass_unsupported)
                            availability == LiquidGlassAvailability.REDUCED -> stringResource(R.string.settings_liquid_glass_reduced)
                            lowPerf -> stringResource(R.string.lg_low_perf_note)
                            else -> stringResource(R.string.lg_enable_detail)
                        },
                        color = muted,
                        fontSize = 12.sp,
                    )
                }
                Switch(
                    checked = LiquidGlassPref.on && !unsupported,
                    enabled = !unsupported,
                    onCheckedChange = { LiquidGlassPref.set(ctx, it) },
                    colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = Color.White),
                )
            }

            val controlsEnabled = LiquidGlassPref.on && !unsupported

            // Quality Presets
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (controlsEnabled) 1f else 0.45f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.lg_preset_title), color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val presets = listOf(
                        LiquidGlassPreset.LIGHTWEIGHT to R.string.lg_preset_lightweight,
                        LiquidGlassPreset.BALANCED to R.string.lg_preset_balanced,
                        LiquidGlassPreset.FULL to R.string.lg_preset_full,
                        LiquidGlassPreset.CUSTOM to R.string.lg_preset_custom,
                    )
                    presets.forEach { (preset, labelRes) ->
                        GlassOptionChip(
                            label = stringResource(labelRes),
                            selected = LiquidGlassPref.preset == preset,
                            accent = accent,
                            ink = ink,
                            enabled = controlsEnabled,
                            onClick = { LiquidGlassPref.applyPreset(ctx, preset) },
                        )
                    }
                }
                Text(
                    text = when (LiquidGlassPref.preset) {
                        LiquidGlassPreset.LIGHTWEIGHT -> stringResource(R.string.lg_preset_lightweight_desc)
                        LiquidGlassPreset.BALANCED -> stringResource(R.string.lg_preset_balanced_desc)
                        LiquidGlassPreset.FULL -> stringResource(R.string.lg_preset_full_desc)
                        LiquidGlassPreset.CUSTOM -> stringResource(R.string.lg_preset_custom_desc)
                    },
                    color = muted,
                    fontSize = 12.sp,
                )
            }

            // Refraction style & tint mode
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (controlsEnabled) 1f else 0.45f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.lg_refraction_style_title), color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        GlassRefractionStyle.NONE to R.string.lg_ref_none,
                        GlassRefractionStyle.SUBTLE to R.string.lg_ref_subtle,
                        GlassRefractionStyle.LENS to R.string.lg_ref_lens,
                        GlassRefractionStyle.PRISMATIC to R.string.lg_ref_prismatic,
                    ).forEach { (style, res) ->
                        GlassOptionChip(
                            label = stringResource(res),
                            selected = LiquidGlassPref.refractionStyle == style,
                            accent = accent,
                            ink = ink,
                            enabled = controlsEnabled && !lowPerf,
                            onClick = { LiquidGlassPref.setRefractionStyle(ctx, style) },
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.lg_tint_title), color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        GlassTintMode.CHARCOAL to R.string.lg_tint_charcoal,
                        GlassTintMode.NEUTRAL to R.string.lg_tint_neutral,
                        GlassTintMode.ADAPTIVE to R.string.lg_tint_adaptive,
                        GlassTintMode.COOL to R.string.lg_tint_cool,
                        GlassTintMode.WARM to R.string.lg_tint_warm,
                    ).forEach { (mode, res) ->
                        GlassOptionChip(
                            label = stringResource(res),
                            selected = LiquidGlassPref.tintMode == mode,
                            accent = accent,
                            ink = ink,
                            enabled = controlsEnabled,
                            onClick = { LiquidGlassPref.setTintMode(ctx, mode) },
                        )
                    }
                }
            }

            // Independent fine-tuning sliders
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (controlsEnabled) 1f else 0.45f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassSliderRow(
                    label = stringResource(R.string.lg_slider_blur),
                    value = LiquidGlassPref.blurIntensity,
                    enabled = controlsEnabled,
                    accent = accent,
                    ink = ink,
                    muted = muted,
                    onChange = { LiquidGlassPref.setBlur(ctx, it) },
                )
                GlassSliderRow(
                    label = stringResource(R.string.lg_slider_transparency),
                    value = LiquidGlassPref.transparency,
                    enabled = controlsEnabled,
                    accent = accent,
                    ink = ink,
                    muted = muted,
                    onChange = { LiquidGlassPref.setTransparency(ctx, it) },
                )
                GlassSliderRow(
                    label = stringResource(R.string.lg_slider_refraction),
                    value = if (lowPerf) 0f else LiquidGlassPref.refractionStrength,
                    enabled = controlsEnabled && !lowPerf && LiquidGlassPref.refractionStyle != GlassRefractionStyle.NONE,
                    accent = accent,
                    ink = ink,
                    muted = muted,
                    onChange = { LiquidGlassPref.setRefraction(ctx, it) },
                )
                GlassSliderRow(
                    label = stringResource(R.string.lg_slider_tint_strength),
                    value = LiquidGlassPref.tintStrength,
                    enabled = controlsEnabled,
                    accent = accent,
                    ink = ink,
                    muted = muted,
                    onChange = { LiquidGlassPref.setTintStrength(ctx, it) },
                )
                GlassSliderRow(
                    label = stringResource(R.string.lg_slider_highlight),
                    value = LiquidGlassPref.highlightIntensity,
                    enabled = controlsEnabled,
                    accent = accent,
                    ink = ink,
                    muted = muted,
                    onChange = { LiquidGlassPref.setHighlight(ctx, it) },
                )
                GlassSliderRow(
                    label = stringResource(R.string.lg_slider_reflection),
                    value = LiquidGlassPref.reflectionIntensity,
                    enabled = controlsEnabled,
                    accent = accent,
                    ink = ink,
                    muted = muted,
                    onChange = { LiquidGlassPref.setReflection(ctx, it) },
                )
                GlassSliderRow(
                    label = stringResource(R.string.lg_slider_rim),
                    value = LiquidGlassPref.rimIntensity,
                    enabled = controlsEnabled,
                    accent = accent,
                    ink = ink,
                    muted = muted,
                    onChange = { LiquidGlassPref.setRim(ctx, it) },
                )
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun LiquidGlassPreviewCard(accent: Color, ink: Color, muted: Color) {
    val active = LiquidGlassPref.on
    val fillAlpha = if (active) (0.70f - 0.45f * LiquidGlassPref.transparency).coerceIn(0.18f, 0.78f) else 0.88f
    val rimAlpha = if (active) (0.12f + 0.50f * LiquidGlassPref.rimIntensity).coerceIn(0.08f, 0.65f) else 0.10f
    val sheenAlpha = if (active) (0.18f * LiquidGlassPref.reflectionIntensity).coerceIn(0f, 0.24f) else 0f
    val tintColor = when (LiquidGlassPref.tintMode) {
        GlassTintMode.NEUTRAL -> Color(0xFF1F1F24)
        GlassTintMode.CHARCOAL -> Color(0xFF14141A)
        GlassTintMode.ADAPTIVE -> androidx.compose.ui.graphics.lerp(Color(0xFF16161C), accent, 0.26f)
        GlassTintMode.COOL -> Color(0xFF16202C)
        GlassTintMode.WARM -> Color(0xFF281D18)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(82.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        accent.copy(alpha = 0.55f),
                        Color(0xFF3A2D6E),
                        Color(0xFF0E1A2B),
                    ),
                ),
            )
            .padding(14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .clip(RoundedCornerShape(25.dp))
                .background(tintColor.copy(alpha = fillAlpha))
                .background(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = sheenAlpha),
                        0.45f to Color.Transparent,
                    ),
                )
                .border(
                    width = if (active) (0.5f + 0.6f * LiquidGlassPref.rimIntensity).dp else 0.5.dp,
                    color = Color.White.copy(alpha = rimAlpha),
                    shape = RoundedCornerShape(25.dp),
                )
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (active) "Liquid Glass · ${LiquidGlassPref.preset.name.lowercase().replaceFirstChar { it.uppercase() }}" else "Liquid Glass Off",
                    color = ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (active) "${(LiquidGlassPref.blurIntensity * 100).toInt()}% blur" else "Standard",
                    color = muted,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun GlassOptionChip(
    label: String,
    selected: Boolean,
    accent: Color,
    ink: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f))
            .border(
                width = 1.dp,
                color = if (selected) accent.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.10f),
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            color = if (selected) accent else ink,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun GlassSliderRow(
    label: String,
    value: Float,
    enabled: Boolean,
    accent: Color,
    ink: Color,
    muted: Color,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text("${(value * 100).toInt()}%", color = muted, fontSize = 12.sp)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = accent,
                inactiveTrackColor = Color.White.copy(alpha = 0.14f),
            ),
        )
    }
}
