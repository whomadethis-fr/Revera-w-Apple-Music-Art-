package com.music.spotui.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage

/**
 * An album's tall moving cover, edge to edge, seamlessly feathered into pure black [page] at its
 * lower edge so there is never a harsh cutoff between artwork and the black album page.
 */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun AlbumMotionHero(url: String, still: String, page: Color, overlay: @Composable BoxScope.() -> Unit = {}) {
    Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
        GlideImage(
            model = still,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
        )
        MotionVideo(url, Modifier.matchParentSize())
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0.00f to Color.Black.copy(alpha = 0.28f),
                    0.16f to Color.Transparent,
                    0.52f to Color.Transparent,
                    0.68f to page.copy(alpha = 0.24f),
                    0.82f to page.copy(alpha = 0.68f),
                    0.93f to page.copy(alpha = 0.94f),
                    1.00f to page,
                ),
            ),
        )
        overlay()
    }
}
