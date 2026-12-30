/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/ui/components/LiquidGlass.kt at edc1e6f, itself adapted
 * from EchoMusicApp/Echo-Music's GlassEffectConfig / Modifier.liquidGlass (GPL-3.0).
 * Modified for Myspoti, 2026-10: the switch is LiquidGlassPref, the fallback is Myspoti's Haze
 * frost, the page is recorded per page (each page's list) instead of around the whole app, and
 * a glass drawn inside the page it samples falls back to a plain fill, one in another window (a
 * sheet) samples the page by screen position. 2026-10 (later): the window-blur gate is gone, the
 * blur, lens and tint follow the surface size, and a surface can react to a press.
 *
 * The rendering itself is Kyant0/backdrop (Apache-2.0), vendored in ./backdrop.
 */
package com.music.spotui.ui.immersive.shell
import app.myspoti.host.android.AppLog

import android.os.Build
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import android.os.PowerManager
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import com.music.spotui.data.preferences.GlassRefractionStyle
import com.music.spotui.data.preferences.GlassTintMode
import com.music.spotui.data.preferences.LiquidGlassPref
import com.music.spotui.data.preferences.LiquidGlassPreset
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.motion.ImmersiveMotion
import com.music.spotui.ui.immersive.shell.backdrop.Backdrop
import com.music.spotui.ui.immersive.shell.backdrop.backdrops.LayerBackdrop
import com.music.spotui.ui.immersive.shell.backdrop.backdrops.rememberLayerBackdrop
import com.music.spotui.ui.immersive.shell.backdrop.drawBackdrop
import com.music.spotui.ui.immersive.shell.backdrop.effects.blur
import com.music.spotui.ui.immersive.shell.backdrop.effects.colorControls
import com.music.spotui.ui.immersive.shell.backdrop.effects.lens
import com.music.spotui.ui.immersive.shell.backdrop.highlight.Highlight
import com.music.spotui.ui.immersive.shell.backdrop.shadow.Shadow
import com.music.spotui.ui.look.rememberReduceMotion

/** Whether Liquid Glass can run here, before the user's own switch is taken into account. */
enum class LiquidGlassAvailability {
    /** Android 12+ and no "remove animations": the switch decides. */
    AVAILABLE,

    /** The phone asks for no animation ("Remove animations") or Android Battery Saver is active. */
    REDUCED,

    /** Before Android 12 there is no RenderEffect to blur the page live: frosted, and the switch is greyed. */
    UNSUPPORTED,
}

/** Which glass the Immersive surfaces actually draw. */
enum class GlassPath {
    /** Android 13+: live blur of the page behind, lens refraction, chromatic aberration (AGSL). */
    LENS,

    /** Android 12/12L (or Lightweight / low-RAM / Battery Saver): live RenderEffect blur, no lens. */
    LIVE_BLUR,

    /** Haze frost: below Android 12, "Remove animations" on, or the switch off. */
    FROST,
}

@Composable
internal fun isBatterySaverActive(): Boolean {
    val ctx = LocalContext.current
    val energy by app.myspoti.power.EnergySettings.state.collectAsStateWithLifecycle()
    val pm = remember(ctx) { ctx.getSystemService(android.content.Context.POWER_SERVICE) as? PowerManager }
    return (pm?.isPowerSaveMode == true) || !energy.policy.preferHighRefresh
}

@Composable
fun liquidGlassAvailability(): LiquidGlassAvailability {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return LiquidGlassAvailability.UNSUPPORTED
    return if (rememberReduceMotion()) LiquidGlassAvailability.REDUCED else LiquidGlassAvailability.AVAILABLE
}

/** The path for these inputs; [rememberLiquidGlassActive] logs it. */
internal fun glassPathOf(
    switchOn: Boolean,
    availability: LiquidGlassAvailability,
    sdk: Int = Build.VERSION.SDK_INT,
    allowLens: Boolean = true,
): GlassPath = when {
    !switchOn || availability != LiquidGlassAvailability.AVAILABLE -> GlassPath.FROST
    sdk >= Build.VERSION_CODES.TIRAMISU && allowLens -> GlassPath.LENS
    else -> GlassPath.LIVE_BLUR
}

/** True when the Immersive surfaces should be Liquid Glass: the switch is on and [liquidGlassAvailability] allows it. */
@Composable
fun rememberLiquidGlassActive(): Boolean {
    val ctx = LocalContext.current
    val availability = liquidGlassAvailability()
    val on = LiquidGlassPref.on
    val lowPerf = remember(ctx) { LiquidGlassPref.isLowPerformanceDevice(ctx) }
    val powerSave = isBatterySaverActive()
    val wantLens = LiquidGlassPref.refractionStyle != GlassRefractionStyle.NONE &&
        LiquidGlassPref.refractionStrength > 0.02f &&
        LiquidGlassPref.preset != LiquidGlassPreset.LIGHTWEIGHT &&
        !lowPerf && !powerSave
    val path = glassPathOf(on, availability, allowLens = wantLens)
    LaunchedEffect(path, availability, on, lowPerf, powerSave) {
        val why = when {
            !on -> "the Liquid Glass switch is off (default)"
            availability == LiquidGlassAvailability.UNSUPPORTED -> "Android ${Build.VERSION.SDK_INT} is below 12, no RenderEffect"
            availability == LiquidGlassAvailability.REDUCED -> "Remove animations is on"
            lowPerf || powerSave -> "Adaptive fallback: low-RAM or Battery Saver limits refraction"
            path == GlassPath.LENS -> "Android ${Build.VERSION.SDK_INT}: RuntimeShader lens and live RenderEffect blur"
            else -> "Android ${Build.VERSION.SDK_INT}: live RenderEffect blur, refraction disabled"
        }
        AppLog.d("glass: $path ($why)")
    }
    return path != GlassPath.FROST
}

val LocalImmersiveBackdrop = compositionLocalOf<LayerBackdrop?> { null }

@Composable
fun rememberImmersiveBackdrop(): LayerBackdrop = rememberLayerBackdrop()

internal val LocalGlassExport = compositionLocalOf<LayerBackdrop?> { null }

private const val GLASS_RESOLUTION_SCALE = 0.26f
private const val THIN_DP = 56f
private const val LARGE_DP = 200f

internal val GlassTint = Color(0xFF1C1C22).copy(alpha = 0.42f)
private const val LARGE_TINT_ALPHA = 0.60f
private const val PRESS_BULGE = 0.35f

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

private fun resolveGlassTintBase(mode: GlassTintMode, fallback: Color, isLight: Boolean): Color = (
    if (isLight) {
        when (mode) {
            GlassTintMode.NEUTRAL -> Color(0xFFF6F6F9)
            GlassTintMode.CHARCOAL -> Color(0xFFECECF2)
            GlassTintMode.ADAPTIVE -> androidx.compose.ui.graphics.lerp(Color(0xFFF6F6F9), Immersive.Accent, 0.14f)
            GlassTintMode.COOL -> Color(0xFFEDF3FA)
            GlassTintMode.WARM -> Color(0xFFFAF2EC)
        }
    } else {
        when (mode) {
            GlassTintMode.NEUTRAL -> Color(0xFF1E1E22)
            GlassTintMode.CHARCOAL -> Color(0xFF16161C)
            GlassTintMode.ADAPTIVE -> androidx.compose.ui.graphics.lerp(Color(0xFF16161C), Immersive.Accent, 0.24f)
            GlassTintMode.COOL -> Color(0xFF16202C)
            GlassTintMode.WARM -> Color(0xFF261C18)
        }
    }
    ).takeIf { fallback == GlassTint } ?: fallback

/**
 * Square-inspired customizable Liquid Glass over [page]:
 * independent blur, frost transparency, lens refraction strength & style, tint, highlight,
 * reflection, and specular rim — with automatic low-RAM / Battery Saver throttling.
 */
@Composable
internal fun Modifier.immersiveLiquidGlass(
    shape: Shape,
    page: LayerBackdrop,
    tint: Color = GlassTint,
    lens: Boolean = true,
    rim: Boolean = true,
    press: (() -> Float)? = null,
): Modifier {
    val ctx = LocalContext.current
    val export = LocalGlassExport.current
    val backdrop = remember(page) { PageBackdrop(page) }
    val lowPerf = remember(ctx) { LiquidGlassPref.isLowPerformanceDevice(ctx) }
    val powerSave = isBatterySaverActive()
    val isLight = Immersive.isLight

    val blurAmt = if (powerSave) LiquidGlassPref.blurIntensity.coerceAtMost(0.45f) else LiquidGlassPref.blurIntensity
    val transparency = LiquidGlassPref.transparency
    val refStrength = if (lowPerf || powerSave) 0f else LiquidGlassPref.refractionStrength
    val refStyle = if (lowPerf || powerSave) GlassRefractionStyle.NONE else LiquidGlassPref.refractionStyle
    val tintMode = LiquidGlassPref.tintMode
    val tintStrength = LiquidGlassPref.tintStrength
    val highlightInt = LiquidGlassPref.highlightIntensity
    val reflectionInt = LiquidGlassPref.reflectionIntensity
    val rimInt = LiquidGlassPref.rimIntensity

    val chromeMinimized = LocalImmersiveChrome.current?.minimized == true
    val scale = when {
        lowPerf || powerSave || LiquidGlassPref.preset == LiquidGlassPreset.LIGHTWEIGHT -> 0.22f
        chromeMinimized -> 0.20f
        LiquidGlassPref.preset == LiquidGlassPreset.FULL -> 0.30f
        else -> GLASS_RESOLUTION_SCALE
    }

    val bend = lens &&
        shape is CornerBasedShape &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        refStyle != GlassRefractionStyle.NONE &&
        refStrength > 0.02f

    val adaptive = tint == GlassTint
    val resolvedTintBase = resolveGlassTintBase(tintMode, tint, isLight)

    val effects = remember(bend, press, blurAmt, refStrength, refStyle, highlightInt, scale, isLight) {
        val block: com.music.spotui.ui.immersive.shell.backdrop.BackdropEffectScope.() -> Unit = effects@{
            if (size.width <= 1f || size.height <= 1f) return@effects
            val k = scale
            val minDp = size.minDimension / k / density
            val depth = ((minDp - THIN_DP) / (LARGE_DP - THIN_DP)).coerceIn(0f, 1f)
            val sat = if (isLight) 1.0f + 0.35f * highlightInt else 1.0f + 0.72f * highlightInt
            val bright = if (isLight) 0.03f + 0.04f * highlightInt else -0.04f + 0.04f * highlightInt
            colorControls(brightness = bright, saturation = sat)
            val blurDp = mix(2.5f, 18f, depth) * (0.15f + 1.35f * blurAmt)
            if (blurDp > 0.5f) {
                blur(blurDp * density * k)
            }
            if (bend) {
                val bulge = 1f + PRESS_BULGE * (press?.invoke() ?: 0f)
                val styleMul = when (refStyle) {
                    GlassRefractionStyle.SUBTLE -> 0.55f
                    GlassRefractionStyle.LENS -> 1.0f
                    GlassRefractionStyle.PRISMATIC -> 1.25f
                    GlassRefractionStyle.NONE -> 0f
                }
                val strengthMul = (0.35f + 1.1f * refStrength) * styleMul
                val height = mix((minDp * 0.42f).coerceAtMost(24f), 32f, depth) * strengthMul
                val amount = height * mix(1.6f, 1.15f, depth) * bulge
                lens(
                    refractionHeight = height * density * k,
                    refractionAmount = amount * density * k,
                    depthEffect = refStyle != GlassRefractionStyle.SUBTLE,
                    chromaticAberration = refStyle == GlassRefractionStyle.PRISMATIC,
                )
            }
        }
        block
    }

    val sheenBrush = remember(reflectionInt, highlightInt, isLight) {
        val sheenAlpha = (0.14f * reflectionInt + 0.06f * highlightInt).coerceIn(0f, if (isLight) 0.32f else 0.24f)
        if (sheenAlpha > 0.01f) {
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = sheenAlpha),
                0.38f to Color.White.copy(alpha = sheenAlpha * 0.18f),
                1f to Color.Transparent,
            )
        } else {
            null
        }
    }

    val surface = remember(resolvedTintBase, adaptive, transparency, tintStrength, sheenBrush, isLight) {
        val block: DrawScope.() -> Unit = {
            val depth = ((size.minDimension / density - THIN_DP) / (LARGE_DP - THIN_DP)).coerceIn(0f, 1f)
            val baseAlpha = if (adaptive) {
                if (isLight) {
                    val thinAlpha = (0.86f - 0.36f * transparency).coerceIn(0.42f, 0.88f)
                    val largeAlpha = (thinAlpha + 0.08f).coerceAtMost(0.92f)
                    mix(thinAlpha, largeAlpha, depth) * (0.72f + 0.32f * tintStrength)
                } else {
                    val thinAlpha = (0.72f - 0.50f * transparency).coerceIn(0.14f, 0.78f)
                    val largeAlpha = (thinAlpha + 0.18f).coerceAtMost(0.86f)
                    mix(thinAlpha, largeAlpha, depth) * (0.55f + 0.65f * tintStrength)
                }
            } else {
                tint.alpha
            }
            drawRect(color = resolvedTintBase.copy(alpha = baseAlpha.coerceIn(0.08f, 0.92f)), size = size)
            if (sheenBrush != null) {
                drawRect(brush = sheenBrush, size = size)
            }
        }
        block
    }

    val layerBlock = remember(press) {
        press?.let { p ->
            val block: GraphicsLayerScope.() -> Unit = {
                val s = 1f - 0.04f * p()
                scaleX = s
                scaleY = s
            }
            block
        }
    }

    val customHighlight = remember(rimInt, highlightInt, isLight) {
        val alpha = (0.15f + 0.85f * rimInt * (0.6f + 0.4f * highlightInt)).coerceIn(0f, if (isLight) 0.72f else 1f)
        val width = (0.45f + 0.55f * rimInt).dp
        Highlight(width = width, alpha = alpha)
    }
    val customShadow = remember(rimInt, isLight) {
        Shadow(
            radius = (12f + 10f * rimInt).dp,
            color = Color.Black.copy(alpha = if (isLight) 0.06f + 0.07f * rimInt else 0.14f + 0.14f * rimInt),
        )
    }

    return drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = effects,
        highlight = if (rim && rimInt > 0.02f) ({ customHighlight }) else null,
        shadow = if (rim && rimInt > 0.02f) ({ customShadow }) else null,
        layerBlock = layerBlock,
        onDrawSurface = surface,
        exportedBackdrop = export,
        backdropScale = scale,
    )
}

/**
 * Haze's frost drawn from the page recording ([LocalImmersiveFrostPage]) instead of Haze: a
 * [blur] (dp) under [tint], nothing else. It follows a page or tab transition frame by frame like
 * the Liquid Glass does. Clip it to its shape before this.
 */
@Composable
internal fun Modifier.immersivePageFrost(page: LayerBackdrop, tint: Color, blur: Float): Modifier {
    val backdrop = remember(page) { PageBackdrop(page) }
    val effects = remember(blur) {
        val block: com.music.spotui.ui.immersive.shell.backdrop.BackdropEffectScope.() -> Unit = {
            blur(blur * density * GLASS_RESOLUTION_SCALE)
        }
        block
    }
    val surface = remember(tint) {
        val block: DrawScope.() -> Unit = { drawRect(color = tint, size = size) }
        block
    }
    return drawBackdrop(
        backdrop = backdrop,
        shape = { androidx.compose.ui.graphics.RectangleShape },
        effects = effects,
        highlight = null,
        shadow = null,
        onDrawSurface = surface,
        backdropScale = GLASS_RESOLUTION_SCALE,
    )
}

/**
 * The 0..1 press of a glass surface for [source], on the Immersive press spring (a touch of
 * overshoot on release). Constant 0 under "reduce motion". Read it in the draw phase.
 */
@Composable
internal fun rememberGlassPress(source: androidx.compose.foundation.interaction.InteractionSource?): (() -> Float)? {
    if (source == null || rememberReduceMotion()) return null
    val pressed by source.collectIsPressedAsState()
    val progress = animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = if (pressed) ImmersiveMotion.pressSpring<Float>() else ImmersiveMotion.releaseSpring<Float>(),
        label = "glassPress",
    )
    return remember(progress) { { progress.value } }
}

/**
 * The page under the glass, laid on the page colour so the blur never runs into transparency
 * (where it does, the sharp page shows through the glass). Draws nothing but [Immersive.GlassFill]
 * when it cannot sample the page: the glass is inside the recorded page itself (it would draw the
 * page into itself). A glass in another window (a sheet) samples the page by screen position.
 */
internal class PageBackdrop(private val page: LayerBackdrop) : Backdrop {
    override val isCoordinatesDependent: Boolean = true

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
    ) {
        val source = page.layerCoordinates
        page.moves // read: a page sliding or arriving redraws this glass on every frame
        val attached = coordinates != null && source != null && source.isAttached && coordinates.isAttached &&
            !page.isInsideSource(coordinates)
        val sameWindow = attached && source!!.findRoot() === coordinates!!.findRoot()
        // Another window (the sheet's dialog): each recorded layer is drawn at the surface's
        // position on the screen, which is what both windows share.
        val usable = attached && (sameWindow || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        report(usable, source, coordinates, attached, sameWindow, page)
        drawRect(if (usable) Immersive.Page else Immersive.GlassFill, topLeft = FAR_TOP_LEFT, size = FAR_SIZE)
        if (!usable) return
        if (sameWindow) {
            with(page) { drawBackdrop(density, coordinates, layerBlock) }
        } else {
            val surface = coordinates!!.positionOnScreen()
            with(page) { drawSources { src -> surface - src.positionOnScreen() } }
        }
    }

    /**
     * One Logcat line per change of state (at most a handful per run): whether the shared page
     * recording is attached and non-empty, which a diagnostic report then proves or disproves.
     */
    private fun report(
        usable: Boolean,
        source: LayoutCoordinates?,
        coordinates: LayoutCoordinates?,
        attached: Boolean,
        sameWindow: Boolean,
        page: LayerBackdrop,
    ) {
        if (reports >= 14) return
        val recorded = page.recordedSize()
        val line = buildString {
            append("glass: ")
            append(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) "LENS" else "LIVE_BLUR")
            if (recorded.width > 0 && recorded.height > 0) append(" backdrop recorded ${recorded.width}x${recorded.height}")
            else append(" backdrop empty (0x0)")
            append(if (usable) ", sampled" else ", NOT sampled")
            if (coordinates != null && coordinates.isAttached) append(" for a ${coordinates.size.width}x${coordinates.size.height} surface")
            if (!usable) {
                append(" [page coordinates ").append(if (source == null) "null" else if (source.isAttached) "attached" else "detached")
                append(", surface ").append(if (coordinates == null) "null" else if (coordinates.isAttached) "attached" else "detached")
                append(", same window ").append(sameWindow)
                append(", surface inside page ").append(attached.not() && coordinates != null && page.isInsideSource(coordinates))
                append("]")
            }
        }
        if (line == lastReport || reports >= 14) return
        lastReport = line
        reports++
        AppLog.d(line)
    }

    private companion object {
        @Volatile var lastReport: String? = null
        @Volatile var reports = 0

        // Past every edge, whatever the scale and padding of the recording.
        val FAR_TOP_LEFT = Offset(-20_000f, -20_000f)
        val FAR_SIZE = Size(40_000f, 40_000f)
    }
}

private fun LayoutCoordinates.findRoot(): LayoutCoordinates {
    var c = this
    while (true) c = c.parentCoordinates ?: return c
}
