package com.music.spotui.ui.components

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer

/** An Apple Music motion cover (remote or saved offline), as opposed to a Spotify Canvas. */
fun isAppleMotion(url: String): Boolean =
    url.substringAfter("://").substringBefore('/').endsWith(".apple.com") ||
        url.contains("/apple_tall_") ||
        url.contains("/apple_square_")

/**
 * Apple's own layout: the 3:4 video across the top at its own shape (not zoomed to fill the
 * screen), its foot fading into whatever is behind it.
 */
fun Modifier.appleBlend(): Modifier = this
    .fillMaxWidth()
    .aspectRatio(3f / 4f)
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.verticalGradient(
                0.60f to Color.Black,
                0.80f to Color.Black.copy(alpha = 0.55f),
                1f to Color.Transparent,
            ),
            blendMode = BlendMode.DstIn,
        )
    }
