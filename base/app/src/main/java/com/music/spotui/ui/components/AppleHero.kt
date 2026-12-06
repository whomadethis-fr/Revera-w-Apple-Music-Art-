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

/** An album's tall moving cover, edge to edge, fading into [page] at its foot. */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun AlbumMotionHero(url: String, still: String, page: Color, overlay: @Composable BoxScope.() -> Unit = {}) {
    Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
        GlideImage(model = still, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        MotionVideo(url, Modifier.matchParentSize())
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.35f),
                    0.18f to Color.Transparent,
                    0.70f to Color.Transparent,
                    1f to page,
                ),
            ),
        )
        overlay()
    }
}
