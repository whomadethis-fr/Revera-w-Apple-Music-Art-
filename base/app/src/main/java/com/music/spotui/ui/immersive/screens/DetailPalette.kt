/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/theme/ArtworkPalette.kt (dark palette).
 * Modified for Revera / Myspoti, 2026-12.
 */
package com.music.spotui.ui.immersive.screens

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.look.rememberReduceMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/** The colours an album or playlist page paints itself in, all taken from its cover. */
@Immutable
internal data class DetailPalette(
    val background: Color,
    val elevated: Color,
    val accent: Color,
    val secondary: Color,
    val divider: Color,
)

/** What the cover is mostly made of, and its brightest note. */
internal data class DetailSeed(val dominant: Color, val vibrant: Color)

private val seeds = object : LinkedHashMap<String, DetailSeed>(0, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DetailSeed>?) = size > 128
}

/**
 * The page palette of the cover at [imageUrl], or of [fixed] for a page with a drawn sleeve
 * (Liked Songs). A cover seen before is right on the first frame; a new one fades in.
 */
@Composable
internal fun rememberDetailPalette(imageUrl: String?, fixed: DetailSeed? = null): DetailPalette {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val url = imageUrl?.takeIf { it.isNotBlank() && fixed == null }
    var decoded by remember(url) { mutableStateOf(url?.let { seeds[it] }) }
    DisposableEffect(url) {
        var job: kotlinx.coroutines.Job? = null
        val target = if (url == null || decoded != null) null else object : CustomTarget<Bitmap>() {
            override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                // A copy of its own: Glide may recycle its bitmap once the target is cleared.
                val copy = resource.copy(Bitmap.Config.ARGB_8888, false) ?: return
                job = scope.launch {
                    val seed = withContext(Dispatchers.Default) { detailSeedOf(copy) } ?: return@launch
                    seeds[url] = seed
                    decoded = seed
                }
            }
            override fun onLoadCleared(placeholder: Drawable?) = Unit
        }.also {
            Glide.with(context.applicationContext).asBitmap().load(url).override(128, 128).disallowHardwareConfig().into(it)
        }
        onDispose {
            job?.cancel()
            target?.let { Glide.with(context.applicationContext).clear(it) }
        }
    }
    val target = (fixed ?: decoded)?.toPalette() ?: DetailPalette(
        background = Immersive.Page,
        elevated = Immersive.Raised,
        accent = Immersive.Accent,
        secondary = Immersive.TextSecondary,
        divider = Immersive.Separator,
    )
    val spec: AnimationSpec<Color> = if (rememberReduceMotion()) snap() else tween(260)
    val background by animateColorAsState(target.background, spec, label = "detailBackground")
    val elevated by animateColorAsState(target.elevated, spec, label = "detailElevated")
    val accent by animateColorAsState(target.accent, spec, label = "detailAccent")
    val secondary by animateColorAsState(target.secondary, spec, label = "detailSecondary")
    return DetailPalette(background, elevated, accent, secondary, target.divider)
}

private fun detailSeedOf(bitmap: Bitmap): DetailSeed? {
    // Unfiltered: the default filter drops near-black and near-white, which is the wrong answer
    // to "what colour is this cover mostly made of?".
    val all = Palette.from(bitmap).maximumColorCount(24).clearFilters().generate().swatches
    if (all.isEmpty()) return null
    val accents = Palette.from(bitmap).maximumColorCount(24).generate().swatches.ifEmpty { all }
    val dominant = all.maxByOrNull { it.population } ?: return null
    // Saturation against the square root of the population: a cover that is mostly black sky
    // must not accent in black.
    val vibrant = accents.maxByOrNull { it.hsl[1] * sqrt(it.population.toFloat()) } ?: dominant
    return DetailSeed(Color(dominant.rgb), Color(vibrant.rgb))
}

private fun DetailSeed.toPalette() = DetailPalette(
    background = dominant.withHsl(0.20f, 0.62f) { 0.13f },
    elevated = dominant.withHsl(0.20f, 0.62f) { 0.22f },
    accent = vibrant.withHsl(0.55f, 1f) { it.coerceIn(0.62f, 0.78f) },
    secondary = dominant.withHsl(0.22f, 0.50f) { 0.80f },
    divider = Color.White.copy(alpha = 0.12f),
)

/** A grey cover stays grey: raising the saturation of a grey invents a red. */
private fun Color.withHsl(minSaturation: Float, maxSaturation: Float, lightness: (Float) -> Float): Color {
    val hsl = FloatArray(3).also { ColorUtils.colorToHSL(toArgb(), it) }
    if (hsl[1] >= 0.12f) hsl[1] = hsl[1].coerceIn(minSaturation, maxSaturation)
    hsl[2] = lightness(hsl[2])
    return Color(ColorUtils.HSLToColor(hsl))
}
