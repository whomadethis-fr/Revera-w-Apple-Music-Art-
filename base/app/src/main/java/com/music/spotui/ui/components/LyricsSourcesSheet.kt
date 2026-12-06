package com.music.spotui.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.myspoti.engine.R
import com.music.spotui.data.preferences.Look
import com.music.spotui.data.preferences.LookPref
import com.music.spotui.data.preferences.LyricsSourceOrderPref
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.sheets.ImmersiveGlassSheet
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppSurface
import com.music.spotui.ui.theme.AppText
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * Bottom sheet for ordering and toggling Revera's 9 built-in lyrics sources (tiers 1–9).
 * Supports both drag-and-drop handles and single-tap up/down reordering.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsSourcesSheet(onDismiss: () -> Unit) {
    if (LookPref.look == Look.IMMERSIVE) {
        ImmersiveGlassSheet(onDismiss) {
            LyricsSourcesContent(immersive = true)
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = AppSurface,
            contentColor = AppText,
        ) {
            LyricsSourcesContent(immersive = false)
        }
    }
}

@Composable
private fun LyricsSourcesContent(immersive: Boolean) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val order = LyricsSourceOrderPref.order
    val disabled = LyricsSourceOrderPref.disabled
    val prioritizeWordSync = LyricsSourceOrderPref.prioritizeWordSync
    val enabledCount = order.count { it !in disabled }

    val primary = if (immersive) Immersive.Text else AppText
    val secondary = if (immersive) Immersive.TextSecondary else AppMuted
    val accent = if (immersive) Immersive.Accent else AppAccent
    val cardBg = if (immersive) Immersive.Raised.copy(alpha = 0.76f) else Color.White.copy(alpha = 0.06f)
    val cardBgDragged = if (immersive) Immersive.Raised else Color.White.copy(alpha = 0.14f)

    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        LyricsSourceOrderPref.move(ctx, from.index, to.index)
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(top = 4.dp, bottom = 16.dp),
    ) {
        // Title & Reset button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.lyrics_sources_tier_title),
                    color = primary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.lyrics_sources_tier_hint),
                    color = secondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.lyrics_sources_reset),
                color = accent,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        LyricsSourceOrderPref.reset(ctx)
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }

        Spacer(Modifier.height(14.dp))

        // Word-sync priority toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(cardBg)
                .clickable { LyricsSourceOrderPref.setPrioritizeWordSync(ctx, !prioritizeWordSync) }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.lyrics_sources_prioritize_word_title),
                    color = primary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.lyrics_sources_prioritize_word_detail),
                    color = secondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
            Spacer(Modifier.width(10.dp))
            Switch(
                checked = prioritizeWordSync,
                onCheckedChange = { LyricsSourceOrderPref.setPrioritizeWordSync(ctx, it) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = accent,
                ),
            )
        }

        Spacer(Modifier.height(12.dp))

        // 1–9 Reorderable Tier List (only the 9 sources live in LazyColumn so indices map 1:1)
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp),
        ) {
            itemsIndexed(order, key = { _, id -> id }) { index, id ->
                val enabled = id !in disabled
                val canDisable = enabled && enabledCount > 1
                ReorderableItem(reorderState, key = id) { dragging ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(if (dragging) 1f else 0f)
                            .graphicsLayer {
                                if (dragging) {
                                    scaleX = 1.02f
                                    scaleY = 1.02f
                                    shadowElevation = 12f
                                }
                            }
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (dragging) cardBgDragged else cardBg)
                            .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Numbered 1–9 tier badge
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(
                                    if (enabled) accent.copy(alpha = 0.22f)
                                    else Color.White.copy(alpha = 0.08f),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${index + 1}",
                                color = if (enabled) accent else secondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }

                        Spacer(Modifier.width(12.dp))

                        // Source name & sync tier subtitle
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .alpha(if (enabled) 1f else 0.45f),
                        ) {
                            Text(
                                text = LyricsSourceOrderPref.displayName(id),
                                color = primary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(sourceCapabilityRes(id)),
                                color = secondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        // Quick up/down nudge buttons
                        IconButton(
                            onClick = { LyricsSourceOrderPref.move(ctx, index, index - 1) },
                            enabled = index > 0,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                Icons.Rounded.KeyboardArrowUp,
                                contentDescription = stringResource(R.string.lyrics_sources_move_up),
                                tint = if (index > 0) secondary else secondary.copy(alpha = 0.22f),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(
                            onClick = { LyricsSourceOrderPref.move(ctx, index, index + 1) },
                            enabled = index < order.lastIndex,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                Icons.Rounded.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.lyrics_sources_move_down),
                                tint = if (index < order.lastIndex) secondary else secondary.copy(alpha = 0.22f),
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        // Enable/disable switch
                        Switch(
                            checked = enabled,
                            onCheckedChange = { checked ->
                                if (checked || canDisable) {
                                    LyricsSourceOrderPref.setEnabled(ctx, id, checked)
                                }
                            },
                            enabled = !enabled || canDisable,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = accent,
                            ),
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )

                        // Drag handle
                        Icon(
                            imageVector = Icons.Rounded.DragHandle,
                            contentDescription = stringResource(R.string.lyrics_sources_drag_handle),
                            tint = secondary,
                            modifier = Modifier
                                .draggableHandle(
                                    onDragStarted = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                )
                                .padding(horizontal = 6.dp, vertical = 6.dp)
                                .size(22.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun sourceCapabilityRes(id: String): Int = when (id) {
    "spotify" -> R.string.lyrics_source_desc_spotify
    "amll" -> R.string.lyrics_source_desc_amll
    "betterlyrics" -> R.string.lyrics_source_desc_betterlyrics
    "lyricsplus" -> R.string.lyrics_source_desc_lyricsplus
    "lrcred" -> R.string.lyrics_source_desc_lrcred
    "kugou" -> R.string.lyrics_source_desc_kugou
    "lrclib" -> R.string.lyrics_source_desc_lrclib
    "netease" -> R.string.lyrics_source_desc_netease
    "genius" -> R.string.lyrics_source_desc_genius
    else -> R.string.lyrics_source_desc_lrclib
}
