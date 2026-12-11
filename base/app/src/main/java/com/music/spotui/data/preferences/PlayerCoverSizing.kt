package com.music.spotui.data.preferences

/** Upper end of the contained cover range, rounded to 45% of the former full-screen range. */
internal object PlayerCoverSizing {
    const val MAX_EXPANSION = 0.45f
    fun expansion(size: Float, fullScreen: Boolean, largeWindow: Boolean): Float = when {
        largeWindow -> 0f
        fullScreen -> 1f
        else -> 0f
    }
    fun squareScale(size: Float): Float = 0.52f + 0.48f * size.coerceIn(0f, 1f)
    fun migrateSize(oldExpansion: Float): Float = (oldExpansion / MAX_EXPANSION).coerceIn(0f, 1f)
}
