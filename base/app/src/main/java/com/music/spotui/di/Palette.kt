package com.music.spotui.di

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.palette.graphics.Palette
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition

/**
 * Side of the cover decode for colours and the mesh gradient. Glide keys its decodes on the size,
 * so one size means the cover is decoded once for both.
 */
const val COVER_DECODE_PX = 128

class Palette {
    companion object {
        /** The tint when a cover gives none (none loaded). */
        val NEUTRAL = Color(0xFF2A2A2A)
        // Cover colours already computed (process-wide): a screen opening on a known
        // cover gets its colour in the first frame instead of popping in afterwards.
        private val colors = java.util.Collections.synchronizedMap(object : java.util.LinkedHashMap<String, Color>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Color>?) = size > 200
        })
        fun cachedSecond(imageUrl: String): Color? = colors["2|$imageUrl"]
        fun cachedFirst(imageUrl: String): Color? = colors["1|$imageUrl"]

        private val prewarmInFlight = java.util.Collections.newSetFromMap(
            java.util.concurrent.ConcurrentHashMap<String, Boolean>(),
        )
        private val prewarmExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "revera-palette-prewarm").apply { isDaemon = true }
        }

        /**
         * Best-effort background prewarm for both `"1|$imageUrl"` and `"2|$imageUrl"` so mini-player
         * and player tints appear on the first frame after skip or auto-advance. Safe from any thread.
         */
        fun prewarm(context: Context, imageUrl: String?) {
            if (imageUrl.isNullOrBlank()) return
            val key1 = "1|$imageUrl"
            val key2 = "2|$imageUrl"
            if (colors[key1] != null && colors[key2] != null) return
            if (!prewarmInFlight.add(imageUrl)) return
            val appContext = context.applicationContext
            prewarmExecutor.execute {
                try {
                    val future = Glide.with(appContext)
                        .asBitmap()
                        .load(imageUrl)
                        .disallowHardwareConfig()
                        .submit(COVER_DECODE_PX, COVER_DECODE_PX)
                    try {
                        val resource = future.get()
                        if (colors[key1] == null) {
                            val p1 = Palette.from(resource).generate()
                            val dominant = (p1.darkVibrantSwatch ?: p1.darkMutedSwatch ?: p1.dominantSwatch ?: p1.vibrantSwatch)?.rgb
                            if (dominant != null) {
                                colors[key1] = readableUnderWhite(Color(dominant or (0xFF shl 24)))
                            }
                        }
                        if (colors[key2] == null) {
                            val scaled = Bitmap.createScaledBitmap(resource, 50, 50, true)
                            try {
                                val p2 = Palette.from(scaled).generate()
                                val secondary = (p2.mutedSwatch ?: p2.darkMutedSwatch ?: p2.dominantSwatch ?: p2.vibrantSwatch)?.rgb
                                if (secondary != null) {
                                    colors[key2] = Color(secondary or (0xFF shl 24))
                                }
                            } finally {
                                if (scaled !== resource && !scaled.isRecycled) scaled.recycle()
                            }
                        }
                    } finally {
                        runCatching { Glide.with(appContext).clear(future) }
                    }
                } catch (_: Throwable) {
                    // Best-effort prewarm only.
                } finally {
                    prewarmInFlight.remove(imageUrl)
                }
            }
        }

        /**
         * The first colour carries white text and icons (the mini player, the player's gradient). A
         * cover with no dark swatch gave its dominant colour, a pale yellow or pink the white text
         * vanished on: darkened, same hue, until white reads on it.
         */
        internal fun readableUnderWhite(c: Color): Color {
            var out = c
            var t = 0f
            while (out.luminance() > MAX_TINT_LUMINANCE && t < 0.8f) {
                t += 0.05f
                out = androidx.compose.ui.graphics.lerp(c, Color.Black, t)
            }
            return out
        }

        /** White on a colour of this luminance has a contrast ratio of about 5.5:1. */
        private const val MAX_TINT_LUMINANCE = 0.14f
    }

    fun extractFirstColorFromImageUrl(context: Context, imageUrl: String, onColorExtracted: (Color) -> Unit) {
        val key = "1|$imageUrl"
        colors[key]?.let { onColorExtracted(it); return }
        Glide.with(context)
            .asBitmap()
            .load(imageUrl)
            .override(COVER_DECODE_PX, COVER_DECODE_PX)
            .disallowHardwareConfig()
            .into(object : CustomTarget<Bitmap>() {
                override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                    Palette.from(resource).generate { palette ->
                        // Not every cover has a dark vibrant swatch: without one the colour of the song
                        // before stayed (reported: the tint "doesn't change" between some songs).
                        val dominantColor = palette?.let { it.darkVibrantSwatch ?: it.darkMutedSwatch ?: it.dominantSwatch ?: it.vibrantSwatch }?.rgb
                        dominantColor?.let {
                            val argbColor = readableUnderWhite(Color(it or (0xFF shl 24)))
                            colors[key] = argbColor; onColorExtracted(argbColor)
                        }
                    }
                }

                override fun onLoadCleared(placeholder: Drawable?) {}

                // No cover (failed load): a neutral tint, never the song before's.
                override fun onLoadFailed(errorDrawable: Drawable?) { onColorExtracted(NEUTRAL) }
            })
    }
    fun extractSecondColorFromCoverUrl(context: Context, imageUrl: String, onColorExtracted: (Color) -> Unit) {
        val key = "2|$imageUrl"
        colors[key]?.let { onColorExtracted(it); return }
        Glide.with(context)
            .asBitmap()
            .load(imageUrl)
            .override(COVER_DECODE_PX, COVER_DECODE_PX)
            .disallowHardwareConfig()
            .into(object : CustomTarget<Bitmap>() {
                override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                    // A palette needs no detail: 50 px keeps the scaling (and its allocation) small.
                    val scaledBitmap = Bitmap.createScaledBitmap(resource, 50, 50, true)

                    Palette
                        .from(scaledBitmap)
                        .generate { palette ->
                        val lightVibrantColor = palette?.let { it.mutedSwatch ?: it.darkMutedSwatch ?: it.dominantSwatch ?: it.vibrantSwatch }?.rgb
                        lightVibrantColor?.let {
                            val argbColor = Color(it or (0xFF shl 24))
                            colors[key] = argbColor; onColorExtracted(argbColor)
                        }
                    }
                }

                override fun onLoadCleared(placeholder: Drawable?) {}

                // No cover (failed load): a neutral tint, never the song before's.
                override fun onLoadFailed(errorDrawable: Drawable?) { onColorExtracted(NEUTRAL) }
            })
    }
}