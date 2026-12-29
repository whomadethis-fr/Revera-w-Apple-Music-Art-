/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/ui/components/IosMenu.kt.
 * Adapted for Revera / Myspoti, 2026.
 */
package com.music.spotui.ui.immersive.sheets

import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.ui.components.spotifyImageUrl
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.components.immersiveClickable
import com.music.spotui.ui.immersive.shell.LocalImmersiveBackdrop
import com.music.spotui.ui.immersive.shell.LocalImmersiveHaze
import com.music.spotui.ui.immersive.shell.immersiveGlassSurface
import com.music.spotui.ui.look.rememberReduceMotion
import kotlinx.coroutines.launch

private val PopoverShape = RoundedCornerShape(26.dp)
private val PopoverWidth = 256.dp
private val PopoverWashDecodeTransform: (com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable>) -> com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> = {
    it.dontAnimate()
        .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
        .override(96)
}

/** True inside an [ImmersivePopoverMenu]: the menu rows shared with the bottom sheets draw as popover rows. */
val LocalInPopover = staticCompositionLocalOf { false }

/** True when the active [ImmersivePopoverMenu] uses a light frosted glass surface (Immersive Light Mode without cover art). */
val LocalImmersivePopoverLight = staticCompositionLocalOf { false }

/**
 * Runs an exit animation that shrinks and fades the active [ImmersivePopoverMenu] smoothly back
 * into its anchor origin before invoking the given completion callback (e.g. `onDismiss` or opening a sheet).
 */
val LocalPopoverDismiss = compositionLocalOf<((() -> Unit) -> Unit)> { { after -> after() } }

private data class OriginGeometry(
    val x: Float,
    val y: Float,
    val pivotX: Float,
    val pivotY: Float,
    val openBelow: Boolean,
)

/**
 * Records the window bounds of the most recently tapped menu trigger so [ImmersivePopoverMenu]
 * can automatically bloom from and collapse back into the exact button that opened it.
 */
object PopoverOriginTracker {
    private var lastBounds: Rect? = null
    private var lastRecordedMs: Long = 0L

    fun record(bounds: Rect?) {
        if (bounds == null || bounds.isEmpty) return
        lastBounds = bounds
        lastRecordedMs = android.os.SystemClock.uptimeMillis()
    }

    fun consumeIfRecent(maxAgeMs: Long = 650L): Rect? {
        val b = lastBounds ?: return null
        val age = android.os.SystemClock.uptimeMillis() - lastRecordedMs
        lastBounds = null
        return if (age in 0..maxAgeMs) b else null
    }
}

/**
 * BitChord / Apple Music floating frosted-glass three-dot menu popover.
 *
 * Floats anchored to the trigger button when [anchorBounds] (or a recent [PopoverOriginTracker]
 * tap) is known — otherwise right-aligned at top or bottom — grows out of its exact origin on a
 * spring, and smoothly collapses & fades back into that origin on dismissal or selection.
 */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun ImmersivePopoverMenu(
    onDismiss: () -> Unit,
    coverUrl: String? = null,
    anchorTop: Boolean = false,
    anchorBounds: Rect? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val resolvedAnchor = remember { anchorBounds ?: PopoverOriginTracker.consumeIfRecent() }
    val tint = rememberImmersiveSheetTint(coverUrl)
    val reduceMotion = rememberReduceMotion()
    val canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val overPlayer = com.music.spotui.ui.navigation.PlayerSheet.open.value
    val lightSurface = Immersive.isLight && coverUrl.isNullOrBlank() && !overPlayer
    val progress = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val scope = rememberCoroutineScope()
    var dismissing by remember { mutableStateOf(false) }
    var containerBounds by remember { mutableStateOf<Rect?>(null) }
    var menuSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current

    fun dismissWith(after: () -> Unit) {
        if (dismissing) return
        dismissing = true
        if (reduceMotion) {
            after()
            return
        }
        scope.launch {
            progress.animateTo(
                targetValue = 0f,
                animationSpec = com.music.spotui.ui.immersive.motion.ImmersiveMotion.fadeSpring(reduceMotion),
            )
            after()
        }
    }

    val dismissSmooth: () -> Unit = { dismissWith(onDismiss) }

    LaunchedEffect(Unit) {
        com.music.spotui.di.Haptics.light()
        if (!reduceMotion) {
            progress.animateTo(
                1f,
                com.music.spotui.ui.immersive.motion.ImmersiveMotion.bouncySpring(reduceMotion),
            )
        }
    }

    Dialog(
        onDismissRequest = dismissSmooth,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            dialogWindow?.let { w ->
                w.setDimAmount(0f)
                w.setWindowAnimations(0)
                w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            }
        }

        CompositionLocalProvider(
            LocalImmersiveSheetTint provides tint,
            LocalInPopover provides true,
            LocalPopoverDismiss provides ::dismissWith,
            LocalImmersivePopoverLight provides lightSurface,
        ) {
            val anchoredLayout = resolvedAnchor != null &&
                containerBounds != null &&
                menuSize.width > 0 &&
                menuSize.height > 0
            val c = containerBounds
            val (menuX, menuY, pivotX, pivotY, openBelow) = if (anchoredLayout && c != null && resolvedAnchor != null) {
                val cw = c.width
                val ch = c.height
                val mw = menuSize.width.toFloat()
                val mh = menuSize.height.toFloat()
                val aLeft = resolvedAnchor.left - c.left
                val aTop = resolvedAnchor.top - c.top
                val aRight = resolvedAnchor.right - c.left
                val aBottom = resolvedAnchor.bottom - c.top
                val aCenterX = (aLeft + aRight) * 0.5f
                val aCenterY = (aTop + aBottom) * 0.5f
                val rawX = if (aCenterX >= cw * 0.5f) aRight - mw else aLeft
                val x = rawX.coerceIn(0f, (cw - mw).coerceAtLeast(0f))
                val spaceBelow = ch - aBottom
                val spaceAbove = aTop
                val below = spaceBelow >= mh || (anchorTop && spaceBelow >= spaceAbove) || spaceBelow > spaceAbove
                val gapPx = with(density) { 6.dp.toPx() }
                val rawY = if (below) aBottom + gapPx else aTop - gapPx - mh
                val y = rawY.coerceIn(0f, (ch - mh).coerceAtLeast(0f))
                val px = ((aCenterX - x) / mw).coerceIn(0.06f, 0.94f)
                val py = ((aCenterY - y) / mh).coerceIn(0.04f, 0.96f)
                OriginGeometry(x, y, px, py, below)
            } else {
                OriginGeometry(0f, 0f, 0.92f, if (anchorTop) 0.04f else 0.92f, anchorTop)
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    // Only the dim fades here: the panel has its own smooth fade, avoiding double-dim frames.
                    .drawBehind {
                        val dimAlpha = if (lightSurface) 0.16f else 0.30f
                        drawRect(Color.Black.copy(alpha = dimAlpha * progress.value.coerceIn(0f, 1f)))
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = dismissSmooth,
                    )
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .onGloballyPositioned {
                        containerBounds = it.boundsInWindow()
                    },
                contentAlignment = if (resolvedAnchor != null) Alignment.TopStart
                else if (anchorTop) Alignment.TopEnd
                else Alignment.BottomEnd,
            ) {
                val liquidActive = !overPlayer &&
                    (LocalImmersiveBackdrop.current != null || LocalImmersiveHaze.current != null)
                val surfaceMod = if (liquidActive) {
                    Modifier.immersiveGlassSurface(PopoverShape)
                } else {
                    Modifier
                        .shadow(
                            elevation = if (lightSurface) 18.dp else 24.dp,
                            shape = PopoverShape,
                            ambientColor = Color.Black.copy(alpha = if (lightSurface) 0.16f else 0.40f),
                            spotColor = Color.Black.copy(alpha = if (lightSurface) 0.18f else 0.40f),
                        )
                        .clip(PopoverShape)
                        // Solid-backed base prevents live Canvas video or player controls from bleeding through.
                        .background(
                            if (lightSurface) Color(0xFFF7F7FA).copy(alpha = 0.97f)
                            else tint.background.copy(alpha = 0.96f),
                        )
                }
                Box(
                    modifier = Modifier
                        .then(
                            if (anchoredLayout) {
                                Modifier.offset {
                                    IntOffset(
                                        kotlin.math.round(menuX).toInt(),
                                        kotlin.math.round(menuY).toInt(),
                                    )
                                }
                            } else Modifier
                        )
                        .width(PopoverWidth)
                        .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.78f).dp)
                        .onSizeChanged { menuSize = it }
                        .graphicsLayer {
                            val ready = resolvedAnchor == null || anchoredLayout
                            val p = if (ready) progress.value.coerceIn(0f, 1f) else 0f
                            val smooth = p * p * (3f - 2f * p)
                            alpha = smooth
                            if (!reduceMotion) {
                                transformOrigin = TransformOrigin(pivotX, pivotY)
                                val scale = 0.80f + 0.20f * p
                                scaleX = scale
                                scaleY = scale
                                translationY = (if (openBelow) -8.dp else 8.dp).toPx() * (1f - p)
                            }
                            // Not an offscreen layer: that cut the shadow off in a hard rectangle.
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                        }
                        .then(surfaceMod)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                ) {
                    // Soft blurred static artwork wash (dark) or clean Apple frosted glaze (light).
                    val popoverScrim = remember(lightSurface, liquidActive) {
                        if (lightSurface) {
                            Brush.verticalGradient(
                                0f to Color.White.copy(alpha = if (liquidActive) 0.34f else 0.72f),
                                0.5f to Color(0xFFF6F6FA).copy(alpha = if (liquidActive) 0.44f else 0.82f),
                                1f to Color(0xFFEEEEF4).copy(alpha = if (liquidActive) 0.54f else 0.90f),
                            )
                        } else {
                            Brush.verticalGradient(
                                0f to Color(0xFF1C1C22).copy(alpha = if (liquidActive) 0.26f else 0.50f),
                                0.5f to Color(0xFF16161B).copy(alpha = if (liquidActive) 0.38f else 0.66f),
                                1f to Color(0xFF121216).copy(alpha = if (liquidActive) 0.48f else 0.78f),
                            )
                        }
                    }
                    val specularRim = remember(lightSurface) {
                        if (lightSurface) {
                            Brush.verticalGradient(
                                0f to Color.White.copy(alpha = 0.75f),
                                0.35f to Color.Black.copy(alpha = 0.08f),
                                1f to Color.Black.copy(alpha = 0.12f),
                            )
                        } else {
                            Brush.verticalGradient(
                                0f to Color.White.copy(alpha = 0.28f),
                                0.32f to Color.White.copy(alpha = 0.10f),
                                1f to Color.White.copy(alpha = 0.16f),
                            )
                        }
                    }
                    Box(Modifier.matchParentSize()) {
                        if (!lightSurface && canBlur && !coverUrl.isNullOrBlank()) {
                            GlideImage(
                                model = spotifyImageUrl(coverUrl) ?: coverUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = 1.35f
                                        scaleY = 1.35f
                                        alpha = if (liquidActive) 0.24f else 0.44f
                                    }
                                    .blur(24.dp, BlurredEdgeTreatment.Rectangle),
                                requestBuilderTransform = PopoverWashDecodeTransform,
                            )
                        }
                        Box(Modifier.fillMaxSize().background(popoverScrim))
                    }

                    // Menu rows with crisp specular liquid glass rim.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                0.85.dp,
                                specularRim,
                                PopoverShape,
                            )
                            .padding(vertical = 8.dp)
                            .verticalScroll(rememberScrollState()),
                        content = content,
                    )
                }
            }
        }
    }
}

/** The 3-column tile row across the top of a BitChord popover menu (Like · Dislike · Share). */
@Composable
fun ImmersivePopoverQuickActions(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(66.dp)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** One quick-action tile inside [ImmersivePopoverQuickActions]: icon above a compact label. */
@Composable
fun RowScope.ImmersivePopoverQuickAction(
    icon: ImageVector,
    label: String,
    tint: Color? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val alpha = if (enabled) 1f else 0.38f
    val primaryInk = if (LocalImmersivePopoverLight.current) Color(0xFF111114) else Color.White
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(14.dp))
            .immersiveClickable(onClick = onClick, enabled = enabled, pressedScale = 0.94f)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = (tint ?: primaryInk).copy(alpha = alpha),
            modifier = Modifier.size(21.dp),
        )
        Text(
            text = label,
            style = Immersive.Caption.copy(
                color = (tint ?: primaryInk.copy(alpha = 0.86f)).copy(alpha = alpha),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** Hairline separator between logical groups in [ImmersivePopoverMenu]. */
@Composable
fun ImmersivePopoverSeparator() {
    val lineColor = if (LocalImmersivePopoverLight.current) Color.Black.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.11f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(15.dp)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.75.dp)
                .background(lineColor),
        )
    }
}

/**
 * One action line inside [ImmersivePopoverMenu]: crisp 20 dp icon on the left, 15.5 sp label
 * (and optional muted subtitle underneath, e.g. album or artist name, matching BitChord).
 */
@Composable
fun ImmersivePopoverRow(
    icon: ImageVector?,
    label: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    value: String? = null,
    tint: Color? = null,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    labelColor: Color? = null,
    onClick: () -> Unit,
) {
    val alpha = if (enabled) 1f else 0.38f
    val accent = LocalImmersiveSheetTint.current.accent
    val primaryInk = if (LocalImmersivePopoverLight.current) Color(0xFF111114) else Color.White
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .immersiveClickable(
                onClick = {
                    com.music.spotui.di.Haptics.light()
                    onClick()
                },
                enabled = enabled,
                pressedScale = 0.97f,
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            when {
                leading != null -> leading()
                icon != null -> Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = (tint ?: primaryInk.copy(alpha = 0.92f)).copy(alpha = alpha),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.width(13.dp))
        val stackValue = !value.isNullOrBlank() && value.length > 12
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = Immersive.Body.copy(
                    color = labelColor?.copy(alpha = alpha) ?: primaryInk.copy(alpha = 0.94f * alpha),
                    fontSize = 15.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Normal,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = Immersive.Caption.copy(
                        color = primaryInk.copy(alpha = 0.56f * alpha),
                        fontSize = 12.5.sp,
                        lineHeight = 16.sp,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (stackValue) {
                Text(
                    text = value!!,
                    style = Immersive.Caption.copy(
                        color = accent.copy(alpha = alpha),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!value.isNullOrBlank() && !stackValue) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = value,
                style = Immersive.Caption.copy(
                    color = accent.copy(alpha = alpha),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
