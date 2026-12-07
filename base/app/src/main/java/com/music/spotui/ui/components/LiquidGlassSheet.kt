// Adapted from Square's customizable glass system (https://github.com/Lelonio/Square), GPL-3.0.
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.ui.components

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.data.preferences.GlassRefractionStyle
import com.music.spotui.data.preferences.GlassTintMode
import com.music.spotui.data.preferences.LiquidGlassPref
import com.music.spotui.data.preferences.LiquidGlassPreset
import com.music.spotui.di.Haptics
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.shell.LiquidGlassAvailability
import com.music.spotui.ui.immersive.shell.liquidGlassAvailability
import com.music.spotui.ui.navigation.isImmersive
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone

/**
 * Streamlined Liquid Glass customization sheet with equal-width segmented controls,
 * Light/Dark-adaptive live preview, and collapsible fine-tune sliders.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiquidGlassSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val immersive = isImmersive()
    val isLight = immersive && Immersive.isLight
    val availability = liquidGlassAvailability()
    val unsupported = availability == LiquidGlassAvailability.UNSUPPORTED
    val lowPerf = remember(ctx) { LiquidGlassPref.isLowPerformanceDevice(ctx) }

    val ink = if (immersive) Immersive.Text else AppText
    val muted = if (immersive) Immersive.TextSecondary else AppMuted
    val accent = if (immersive) Immersive.Accent else AppAccent
    val sheetBg = if (immersive) (if (isLight) Color(0xFFF7F7FA) else Color(0xFF141418)) else tone(0xFF1C1C1E)
    val cardBg = when {
        !immersive -> tone(0xFF282828)
        isLight -> Color.Black.copy(alpha = 0.045f)
        else -> Color.White.copy(alpha = 0.065f)
    }
    val cardBorder = if (isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.08f)
    val dividerCol = if (isLight) Color.Black.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.08f)
    val segmentTrack = if (isLight) Color.Black.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.08f)
    val sliderTrack = if (isLight) Color.Black.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.15f)

    var showFineTune by remember { mutableStateOf(LiquidGlassPref.preset == LiquidGlassPreset.CUSTOM) }
    LaunchedEffect(LiquidGlassPref.preset) {
        if (LiquidGlassPref.preset == LiquidGlassPreset.CUSTOM) showFineTune = true
    }

    val controlsEnabled = LiquidGlassPref.on && !unsupported
    val statusLine = when {
        unsupported -> stringResource(R.string.settings_liquid_glass_unsupported)
        availability == LiquidGlassAvailability.REDUCED -> stringResource(R.string.settings_liquid_glass_reduced)
        !LiquidGlassPref.on -> stringResource(R.string.lg_enable_detail)
        lowPerf -> stringResource(R.string.lg_low_perf_note)
        else -> when (LiquidGlassPref.preset) {
            LiquidGlassPreset.LIGHTWEIGHT -> stringResource(R.string.lg_preset_lightweight_desc)
            LiquidGlassPreset.BALANCED -> stringResource(R.string.lg_preset_balanced_desc)
            LiquidGlassPreset.FULL -> stringResource(R.string.lg_preset_full_desc)
            LiquidGlassPreset.CUSTOM -> stringResource(R.string.lg_preset_custom_desc)
        }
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
            // ── Compact Header with Master Switch ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.lg_settings_title),
                        color = ink,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = statusLine,
                        color = muted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(
                    checked = LiquidGlassPref.on && !unsupported,
                    enabled = !unsupported,
                    onCheckedChange = {
                        Haptics.tick()
                        LiquidGlassPref.set(ctx, it)
                    },
                    colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = Color.White),
                )
            }

            // ── Light/Dark-Adaptive Live Glass Preview ──
            LiquidGlassPreviewCard(accent = accent, isLight = isLight)

            // ── 4-Segment Equal-Width Preset Bar ──
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (controlsEnabled) 1f else 0.45f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(16.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.lg_preset_title),
                    color = ink,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(segmentTrack)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    val presets = listOf(
                        LiquidGlassPreset.LIGHTWEIGHT to "Light",
                        LiquidGlassPreset.BALANCED to "Balanced",
                        LiquidGlassPreset.FULL to "Full",
                        LiquidGlassPreset.CUSTOM to "Custom",
                    )
                    presets.forEach { (preset, label) ->
                        val selected = LiquidGlassPref.preset == preset
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) accent else Color.Transparent)
                                .clickable(enabled = controlsEnabled) {
                                    Haptics.tick()
                                    LiquidGlassPref.applyPreset(ctx, preset)
                                    if (preset == LiquidGlassPreset.CUSTOM) showFineTune = true
                                }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (selected) Color.White else ink.copy(alpha = 0.80f),
                                fontSize = 12.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            // ── Grouped Style Card (Refraction + Tint) ──
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (controlsEnabled) 1f else 0.45f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(16.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Refraction 4-segment bar
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.lg_refraction_style_title),
                        color = ink,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(11.dp))
                            .background(segmentTrack)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val styles = listOf(
                            GlassRefractionStyle.NONE to "None",
                            GlassRefractionStyle.SUBTLE to "Subtle",
                            GlassRefractionStyle.LENS to "Lens",
                            GlassRefractionStyle.PRISMATIC to "Prism",
                        )
                        styles.forEach { (style, label) ->
                            val selected = LiquidGlassPref.refractionStyle == style
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) accent else Color.Transparent)
                                    .clickable(enabled = controlsEnabled && !lowPerf) {
                                        Haptics.tick()
                                        LiquidGlassPref.setRefractionStyle(ctx, style)
                                    }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) Color.White else ink.copy(alpha = 0.80f),
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                Box(Modifier.fillMaxWidth().height(0.75.dp).background(dividerCol))

                // Tint 5-swatch equal-width row
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.lg_tint_title),
                        color = ink,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val tints = listOf(
                            Triple(GlassTintMode.CHARCOAL, "Dark", Color(0xFF2B2B36)),
                            Triple(GlassTintMode.NEUTRAL, "Clear", Color(0xFF8E8E98)),
                            Triple(GlassTintMode.ADAPTIVE, "Auto", accent),
                            Triple(GlassTintMode.COOL, "Cool", Color(0xFF4A90D9)),
                            Triple(GlassTintMode.WARM, "Warm", Color(0xFFD98B5F)),
                        )
                        tints.forEach { (mode, label, swatch) ->
                            val selected = LiquidGlassPref.tintMode == mode
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(if (selected) accent.copy(alpha = if (isLight) 0.14f else 0.22f) else segmentTrack)
                                    .border(
                                        width = if (selected) 1.dp else 0.75.dp,
                                        color = if (selected) accent.copy(alpha = 0.75f) else cardBorder,
                                        shape = RoundedCornerShape(11.dp),
                                    )
                                    .clickable(enabled = controlsEnabled) {
                                        Haptics.tick()
                                        LiquidGlassPref.setTintMode(ctx, mode)
                                    }
                                    .padding(vertical = 7.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                        .border(0.75.dp, Color.White.copy(alpha = 0.45f), CircleShape),
                                )
                                Text(
                                    text = label,
                                    color = if (selected) accent else ink.copy(alpha = 0.84f),
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            // ── Collapsible Fine-Tune Sliders Card ──
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (controlsEnabled) 1f else 0.45f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(16.dp)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = controlsEnabled) {
                            Haptics.tick()
                            showFineTune = !showFineTune
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Rounded.Tune, null, tint = accent, modifier = Modifier.size(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Fine-Tune Controls", color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Blur ${(LiquidGlassPref.blurIntensity * 100).toInt()}% · Frost ${(LiquidGlassPref.transparency * 100).toInt()}% · Rim ${(LiquidGlassPref.rimIntensity * 100).toInt()}%",
                            color = muted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = if (showFineTune) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = muted,
                        modifier = Modifier.size(20.dp),
                    )
                }

                AnimatedVisibility(
                    visible = showFineTune,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.fillMaxWidth().height(0.75.dp).background(dividerCol))
                        Spacer(Modifier.height(2.dp))
                        GlassSliderRow(
                            label = stringResource(R.string.lg_slider_blur),
                            value = LiquidGlassPref.blurIntensity,
                            enabled = controlsEnabled,
                            accent = accent,
                            ink = ink,
                            muted = muted,
                            trackInactive = sliderTrack,
                            isLight = isLight,
                            onChange = { LiquidGlassPref.setBlur(ctx, it) },
                        )
                        GlassSliderRow(
                            label = stringResource(R.string.lg_slider_transparency),
                            value = LiquidGlassPref.transparency,
                            enabled = controlsEnabled,
                            accent = accent,
                            ink = ink,
                            muted = muted,
                            trackInactive = sliderTrack,
                            isLight = isLight,
                            onChange = { LiquidGlassPref.setTransparency(ctx, it) },
                        )
                        GlassSliderRow(
                            label = stringResource(R.string.lg_slider_refraction),
                            value = if (lowPerf) 0f else LiquidGlassPref.refractionStrength,
                            enabled = controlsEnabled && !lowPerf && LiquidGlassPref.refractionStyle != GlassRefractionStyle.NONE,
                            accent = accent,
                            ink = ink,
                            muted = muted,
                            trackInactive = sliderTrack,
                            isLight = isLight,
                            onChange = { LiquidGlassPref.setRefraction(ctx, it) },
                        )
                        GlassSliderRow(
                            label = stringResource(R.string.lg_slider_tint_strength),
                            value = LiquidGlassPref.tintStrength,
                            enabled = controlsEnabled,
                            accent = accent,
                            ink = ink,
                            muted = muted,
                            trackInactive = sliderTrack,
                            isLight = isLight,
                            onChange = { LiquidGlassPref.setTintStrength(ctx, it) },
                        )
                        GlassSliderRow(
                            label = stringResource(R.string.lg_slider_highlight),
                            value = LiquidGlassPref.highlightIntensity,
                            enabled = controlsEnabled,
                            accent = accent,
                            ink = ink,
                            muted = muted,
                            trackInactive = sliderTrack,
                            isLight = isLight,
                            onChange = { LiquidGlassPref.setHighlight(ctx, it) },
                        )
                        GlassSliderRow(
                            label = stringResource(R.string.lg_slider_reflection),
                            value = LiquidGlassPref.reflectionIntensity,
                            enabled = controlsEnabled,
                            accent = accent,
                            ink = ink,
                            muted = muted,
                            trackInactive = sliderTrack,
                            isLight = isLight,
                            onChange = { LiquidGlassPref.setReflection(ctx, it) },
                        )
                        GlassSliderRow(
                            label = stringResource(R.string.lg_slider_rim),
                            value = LiquidGlassPref.rimIntensity,
                            enabled = controlsEnabled,
                            accent = accent,
                            ink = ink,
                            muted = muted,
                            trackInactive = sliderTrack,
                            isLight = isLight,
                            onChange = { LiquidGlassPref.setRim(ctx, it) },
                        )
                        Row(
                            modifier = Modifier
                                .align(Alignment.End)
                                .clip(RoundedCornerShape(10.dp))
                                .background(segmentTrack)
                                .clickable(enabled = controlsEnabled) {
                                    Haptics.tick()
                                    LiquidGlassPref.applyPreset(ctx, LiquidGlassPreset.BALANCED)
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Rounded.RestartAlt, null, tint = ink, modifier = Modifier.size(14.dp))
                            Text("Reset to Balanced", color = ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun LiquidGlassPreviewCard(accent: Color, isLight: Boolean) {
    val active = LiquidGlassPref.on
    val fillAlpha = if (active) {
        if (isLight) (0.84f - 0.34f * LiquidGlassPref.transparency).coerceIn(0.46f, 0.88f)
        else (0.70f - 0.45f * LiquidGlassPref.transparency).coerceIn(0.18f, 0.78f)
    } else 0.88f
    val rimAlpha = if (active) (0.14f + 0.48f * LiquidGlassPref.rimIntensity).coerceIn(0.10f, 0.65f) else 0.12f
    val sheenAlpha = if (active) (0.20f * LiquidGlassPref.reflectionIntensity).coerceIn(0f, 0.28f) else 0f
    val tintColor = if (isLight) {
        when (LiquidGlassPref.tintMode) {
            GlassTintMode.NEUTRAL -> Color(0xFFF6F6F9)
            GlassTintMode.CHARCOAL -> Color(0xFFEAEAF0)
            GlassTintMode.ADAPTIVE -> androidx.compose.ui.graphics.lerp(Color(0xFFF6F6F9), accent, 0.16f)
            GlassTintMode.COOL -> Color(0xFFEAF2FA)
            GlassTintMode.WARM -> Color(0xFFFAF0E8)
        }
    } else {
        when (LiquidGlassPref.tintMode) {
            GlassTintMode.NEUTRAL -> Color(0xFF1F1F24)
            GlassTintMode.CHARCOAL -> Color(0xFF14141A)
            GlassTintMode.ADAPTIVE -> androidx.compose.ui.graphics.lerp(Color(0xFF16161C), accent, 0.26f)
            GlassTintMode.COOL -> Color(0xFF16202C)
            GlassTintMode.WARM -> Color(0xFF281D18)
        }
    }
    val previewInk = if (isLight) Color(0xFF111114) else Color.White
    val previewMuted = previewInk.copy(alpha = 0.62f)
    val backdropColors = if (isLight) {
        listOf(accent.copy(alpha = 0.42f), Color(0xFF8CA6DB), Color(0xFFD8D6EC))
    } else {
        listOf(accent.copy(alpha = 0.55f), Color(0xFF3A2D6E), Color(0xFF0E1A2B))
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(74.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(backdropColors))
            .padding(horizontal = 12.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(tintColor.copy(alpha = fillAlpha))
                .background(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = sheenAlpha),
                        0.45f to Color.Transparent,
                    ),
                )
                .border(
                    width = if (active) (0.5f + 0.55f * LiquidGlassPref.rimIntensity).dp else 0.5.dp,
                    color = (if (isLight) Color.White else Color.White).copy(alpha = rimAlpha),
                    shape = RoundedCornerShape(24.dp),
                )
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (active) "Liquid Glass · ${LiquidGlassPref.preset.name.lowercase().replaceFirstChar { it.uppercase() }}" else "Liquid Glass Off",
                    color = previewInk,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (active) "${(LiquidGlassPref.blurIntensity * 100).toInt()}% blur" else "Standard",
                    color = previewMuted,
                    fontSize = 11.5.sp,
                )
            }
        }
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
    trackInactive: Color,
    isLight: Boolean,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text("${(value * 100).toInt()}%", color = muted, fontSize = 11.5.sp)
        }
        Box(Modifier.fillMaxWidth().height(32.dp), contentAlignment = Alignment.Center) {
            Slider(
                value = value,
                onValueChange = onChange,
                enabled = enabled,
                colors = SliderDefaults.colors(
                    thumbColor = if (isLight) accent else Color.White,
                    activeTrackColor = accent,
                    inactiveTrackColor = trackInactive,
                ),
            )
        }
    }
}
