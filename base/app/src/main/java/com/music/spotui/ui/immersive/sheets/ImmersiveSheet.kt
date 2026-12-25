/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/ui/components/SongActionsSheet.kt (TintedSheet, ActionRow,
 * SheetTrackHeader, SheetHeading, GroupSeparator) and ArtworkBackdrop.kt at edc1e6f.
 * Modified for Myspoti, 2026-10.
 */
package com.music.spotui.ui.immersive.sheets

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import com.music.spotui.ui.immersive.shell.immersiveGlassSurface
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.ui.components.spotifyImageUrl
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.components.ImmersiveCover
import com.music.spotui.ui.immersive.components.ImmersiveSongTitle
import com.music.spotui.ui.immersive.components.immersiveClickable
import com.music.spotui.ui.immersive.components.rememberImmersiveOverscrollFactory
import com.music.spotui.ui.immersive.motion.ImmersiveMotion
import com.music.spotui.ui.look.rememberArtworkColors
import com.music.spotui.ui.look.rememberReduceMotion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** The sheets' top corners (BitChord's `SHEET_SHAPE`). */
val ImmersiveSheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

/** The ground of a sheet that is not about one cover (BitChord's player drawer, without its blur). */
private val FlatSheetColor = Color(0xFF121212)
private val SheetWashDecodeTransform: (com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable>) -> com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> = {
    it.dontAnimate()
        .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
        .override(96)
}

/** What a sheet is painted in: [background] under everything, [accent] for values, ticks and highlights. */
@Immutable
data class ImmersiveSheetTint(val background: Color, val accent: Color)

/** The tint of the sheet being drawn, read by the rows so they take the cover's accent. */
val LocalImmersiveSheetTint = compositionLocalOf { ImmersiveSheetTint(FlatSheetColor, Immersive.Accent) }

/** How a row is drawn: the sheet's full-width list, or the compact rows of a held item's popup. */
enum class ImmersiveRowStyle { Sheet, Menu }

/** Set by whichever surface the rows are drawn on; see [ImmersiveHeldContextMenu]. */
val LocalImmersiveRowStyle = staticCompositionLocalOf { ImmersiveRowStyle.Sheet }

/** True when the active [ImmersiveSheet] uses a light surface (Immersive Light Mode outside Now Playing). */
val LocalImmersiveSheetLight = staticCompositionLocalOf { false }

/**
 * A cover's colours made into a sheet tint: a deep wash of its dominant colour for the ground
 * and a brightened version for the accent. Without a cover ([imageUrl] null) the flat ground and
 * Myspoti's own accent. The first sight of a cover warms in; a known one is right on the first
 * frame, and "reduce motion" turns the fade into a cut.
 */
@Composable
fun rememberImmersiveSheetTint(imageUrl: String?): ImmersiveSheetTint {
    val hasCover = !imageUrl.isNullOrBlank()
    val isLight = Immersive.isLight && !com.music.spotui.ui.navigation.PlayerSheet.open.value
    val currentAccent = Immersive.Accent
    val colors = rememberArtworkColors(if (hasCover) spotifyImageUrl(imageUrl) ?: imageUrl else null).colors
    val seed = colors.firstOrNull() ?: currentAccent
    val target = remember(seed, hasCover, isLight, currentAccent) {
        if (!hasCover) {
            return@remember ImmersiveSheetTint(if (isLight) Color(0xFFF7F7FA) else FlatSheetColor, currentAccent)
        }
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(seed.toArgb(), hsl)
        val ground = if (isLight) {
            floatArrayOf(hsl[0], hsl[1].coerceIn(0.16f, 0.38f), 0.93f)
        } else {
            floatArrayOf(hsl[0], hsl[1].coerceIn(0.25f, 0.6f), 0.14f)
        }
        val accent = if (isLight) {
            floatArrayOf(hsl[0], hsl[1].coerceIn(0.58f, 0.95f), 0.44f)
        } else {
            floatArrayOf(hsl[0], hsl[1].coerceIn(0.55f, 1f), 0.68f)
        }
        ImmersiveSheetTint(
            Color(ColorUtils.HSLToColor(ground)),
            Color(ColorUtils.HSLToColor(accent)),
        )
    }
    val spec = if (rememberReduceMotion()) snap<Color>() else tween(ImmersiveMotion.SHEET_TINT_MS)
    val background by animateColorAsState(target.background, spec, label = "sheetTintBackground")
    val accent by animateColorAsState(target.accent, spec, label = "sheetTintAccent")
    return ImmersiveSheetTint(background, accent)
}

/**
 * The bottom sheet of the Immersive look. A Material modal sheet, so it drags with the finger,
 * flings away with velocity and settles on the usual dismissal thresholds, but painted here:
 * with an [imageUrl] it wears that cover's colours (the cover blurred across the top, dissolving
 * into the tint, as BitChord's song sheet does), without one a flat ground.
 *
 * The rows scroll inside, capped at [maxHeightFraction] of the screen (or exactly that when
 * [expand] is set, for lists that bring their own scrolling), with the iOS rubber band.
 * [content] is a column; use [ImmersiveSheetRow] and friends for what goes in it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalGlideComposeApi::class)
@Composable
fun ImmersiveSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    imageUrl: String? = null,
    maxHeightFraction: Float = 0.85f,
    expand: Boolean = false,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val overPlayer = com.music.spotui.ui.navigation.PlayerSheet.open.value
    val sheetLight = Immersive.isLight && !overPlayer
    val tint = rememberImmersiveSheetTint(imageUrl)
    val maxHeight = LocalConfiguration.current.screenHeightDp.dp * maxHeightFraction
    val canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // The sheet paints its own ground, corners and handle: a transparent container has
        // nothing to clip or to hang a handle on, which is why they are drawn below.
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        CompositionLocalProvider(
            LocalImmersiveSheetTint provides tint,
            LocalImmersiveSheetLight provides sheetLight,
            LocalOverscrollFactory provides rememberImmersiveOverscrollFactory(),
        ) {
            val reduceMotion = rememberReduceMotion()
            val liquidActive = !overPlayer &&
                com.music.spotui.data.preferences.LiquidGlassPref.on &&
                com.music.spotui.ui.immersive.shell.LocalImmersiveBackdrop.current != null
            val entrance = remember { androidx.compose.animation.core.Animatable(if (reduceMotion) 1f else 0.96f) }
            val fadeIn = remember { androidx.compose.animation.core.Animatable(if (reduceMotion) 1f else 0f) }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                if (!reduceMotion) {
                    coroutineScope {
                        launch {
                            fadeIn.animateTo(1f, ImmersiveMotion.fadeSpring(reduceMotion))
                        }
                        launch {
                            entrance.animateTo(1f, ImmersiveMotion.bouncySpring(reduceMotion))
                        }
                    }
                }
            }
            val borderBrush = if (sheetLight) {
                Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.7f),
                    0.3f to Color.Black.copy(alpha = 0.08f),
                    1f to Color.Black.copy(alpha = 0.04f),
                )
            } else {
                Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.24f),
                    0.28f to Color.White.copy(alpha = 0.09f),
                    1f to Color.White.copy(alpha = 0.04f),
                )
            }
            val glassSurfaceMod = if (liquidActive) {
                Modifier.immersiveGlassSurface(ImmersiveSheetShape)
            } else {
                Modifier
                    .clip(ImmersiveSheetShape)
                    .background(tint.background.copy(alpha = 0.97f))
                    .border(0.85.dp, borderBrush, ImmersiveSheetShape)
            }
            val handleCol = if (sheetLight) Color(0xFF111114).copy(alpha = 0.28f) else Color.White.copy(alpha = 0.35f)
            Box(
                modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val s = entrance.value
                        alpha = fadeIn.value
                        scaleX = s
                        scaleY = s
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                    }
                    .then(glassSurfaceMod),
            ) {
                val washScrim = remember(tint.background, liquidActive) {
                    Brush.verticalGradient(
                        0f to tint.background.copy(alpha = if (liquidActive) 0.18f else 0.44f),
                        0.25f to tint.background.copy(alpha = if (liquidActive) 0.30f else 0.62f),
                        0.60f to tint.background.copy(alpha = if (liquidActive) 0.44f else 0.86f),
                        WASH_FRACTION to tint.background.copy(alpha = if (liquidActive) 0.56f else 0.97f),
                    )
                }
                Box(Modifier.matchParentSize()) {
                    if (canBlur && !imageUrl.isNullOrBlank()) {
                        GlideImage(
                            model = spotifyImageUrl(imageUrl) ?: imageUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(WASH_FRACTION)
                                .graphicsLayer {
                                    scaleX = 1.35f
                                    scaleY = 1.35f
                                    alpha = if (liquidActive) 0.32f else 0.56f
                                }
                                .blur(28.dp, BlurredEdgeTreatment.Rectangle),
                            requestBuilderTransform = SheetWashDecodeTransform,
                        )
                    }
                    Box(Modifier.fillMaxSize().background(washScrim))
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .then(if (expand) Modifier.height(maxHeight) else Modifier.heightIn(max = maxHeight)),
                ) {
                    // Drawn rather than taken from BottomSheetDefaults, whose handle carries 22 dp of
                    // padding each side. Outside the scrolling rows so it stays put as a grab target.
                    Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier
                                .size(width = 34.dp, height = 4.dp)
                                .clip(CircleShape)
                                .background(handleCol),
                        )
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = expand)
                            .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                            .navigationBarsPadding(),
                        content = content,
                    )
                }
            }
        }
    }
}

/** How far down a tinted sheet the blurred cover reaches. */
private const val WASH_FRACTION = 0.75f

/** The sheet's heading: [title] in the page-title face, an optional quiet [subtitle] under it. */
@Composable
fun ImmersiveSheetTitle(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleColor: Color = Color.Unspecified,
    trailing: (@Composable () -> Unit)? = null,
) {
    val ink = if (LocalImmersiveSheetLight.current) Color(0xFF111114) else Color.White
    val resolvedSubtitleColor = if (subtitleColor == Color.Unspecified) ink.copy(alpha = 0.60f) else subtitleColor
    Row(
        modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Immersive.Title.copy(color = ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = Immersive.Subhead.copy(color = resolvedSubtitleColor), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing?.invoke()
    }
}

/**
 * What a sheet is about, at its head: a 52 dp cover, the [title] (with the explicit badge) and a
 * [subtitle]. BitChord's `SheetTrackHeader`; the cover is a rounded square, or a circle for artists.
 */
@Composable
fun ImmersiveSheetHeader(
    title: String,
    subtitle: String?,
    coverUrl: String?,
    modifier: Modifier = Modifier,
    explicit: Boolean = false,
    round: Boolean = false,
) {
    val ink = if (LocalImmersiveSheetLight.current) Color(0xFF111114) else Color.White
    Row(
        modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ImmersiveCover(coverUrl, Modifier.size(52.dp), if (round) CircleShape else RoundedCornerShape(8.dp), decodeSize = 52.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            ImmersiveSongTitle(title, explicit, Immersive.BodyStrong, ink)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = Immersive.Subhead.copy(color = ink.copy(alpha = 0.60f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The hairline under a header. */
@Composable
fun ImmersiveSheetDivider(modifier: Modifier = Modifier) {
    if (LocalInPopover.current) ImmersivePopoverSeparator()
    else {
        val sep = if (LocalImmersiveSheetLight.current) Color.Black.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.10f)
        HorizontalDivider(modifier, thickness = 0.5.dp, color = sep)
    }
}

/**
 * One line of a sheet's menu (BitChord's `ActionRow`): glyph, [label] and an optional [value] on
 * the right in the sheet's accent. [tint] is for rows whose glyph carries state (a filled heart);
 * [leading] replaces the glyph (a download badge). In the popup of a held item the label leads and
 * the glyph sits at the far edge, as in context menus. Press shrinks it, no ripple.
 */
@Composable
fun ImmersiveSheetRow(
    icon: ImageVector?,
    label: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    tint: Color? = null,
    accent: Color = LocalImmersiveSheetTint.current.accent,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    if (LocalInPopover.current) {
        ImmersivePopoverRow(icon, label, modifier, value = value, tint = tint, enabled = enabled, leading = leading, onClick = onClick)
        return
    }
    val menu = LocalImmersiveRowStyle.current == ImmersiveRowStyle.Menu
    val alpha = if (enabled) 1f else 0.4f
    val ink = if (LocalImmersiveSheetLight.current) Color(0xFF111114) else Color.White
    Row(
        modifier = modifier
            .fillMaxWidth()
            .immersiveClickable(onClick = onClick, enabled = enabled, pressedScale = 0.98f)
            .then(
                if (menu) Modifier.heightIn(min = 46.dp).padding(horizontal = 18.dp, vertical = 11.dp)
                else Modifier.padding(horizontal = 22.dp, vertical = 15.dp),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!menu) {
            SheetRowGlyph(icon = icon, leading = leading, menu = false, tint = tint, ink = ink, alpha = alpha)
            Spacer(Modifier.width(18.dp))
        }
        Text(
            text = label,
            style = Immersive.Body.copy(color = ink.copy(alpha = alpha)),
            maxLines = if (menu) 2 else Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Spacer(Modifier.width(12.dp))
            Text(value, style = Immersive.Body.copy(color = accent.copy(alpha = alpha)), maxLines = 1)
        }
        if (menu) {
            Spacer(Modifier.width(14.dp))
            SheetRowGlyph(icon = icon, leading = leading, menu = true, tint = tint, ink = ink, alpha = alpha)
        }
    }
}

@Composable
private fun SheetRowGlyph(
    icon: ImageVector?,
    leading: (@Composable () -> Unit)?,
    menu: Boolean,
    tint: Color?,
    ink: Color,
    alpha: Float,
) {
    Box(Modifier.size(if (menu) 20.dp else 24.dp), contentAlignment = Alignment.Center) {
        when {
            leading != null -> leading()
            icon != null -> Icon(
                icon, contentDescription = null,
                tint = (tint ?: ink).copy(alpha = alpha),
                modifier = Modifier.size(if (menu) 20.dp else 22.dp),
            )
        }
    }
}

/**
 * A choice in a list: [label] (and an optional [detail]) with a tick in the sheet's accent when
 * [selected]. For the sleep timer, sort orders, quality pickers.
 */
@Composable
fun ImmersiveSheetOption(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    detail: String? = null,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val accent = LocalImmersiveSheetTint.current.accent
    val ink = if (LocalImmersiveSheetLight.current) Color(0xFF111114) else Color.White
    Row(
        modifier = modifier
            .fillMaxWidth()
            .immersiveClickable(onClick = onClick, pressedScale = 0.98f)
            .padding(horizontal = 22.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = Immersive.Body.copy(color = if (danger) Immersive.Accent else ink))
            if (!detail.isNullOrBlank()) Text(detail, style = Immersive.Subhead.copy(color = ink.copy(alpha = 0.60f)))
        }
        if (selected) {
            Spacer(Modifier.width(12.dp))
            Icon(Icons.Rounded.Check, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
        }
    }
}

/** A grey line of explanation or an empty state inside a sheet. */
@Composable
fun ImmersiveSheetNote(text: String, modifier: Modifier = Modifier, style: TextStyle = Immersive.Subhead) {
    val ink = if (LocalImmersiveSheetLight.current) Color(0xFF111114) else Color.White
    Text(text, style = style.copy(color = ink.copy(alpha = 0.60f)), modifier = modifier.padding(horizontal = 22.dp, vertical = 14.dp))
}
