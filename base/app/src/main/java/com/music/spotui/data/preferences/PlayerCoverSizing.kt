package com.music.spotui.data.preferences

/** Contained square cover scaling (52%–100%) and full-screen edge-to-edge expansion. */
internal object PlayerCoverSizing {
    const val MIN_SQUARE_SCALE = 0.52f
    const val MAX_SQUARE_SCALE = 1.00f
    const val MAX_EXPANSION = 0.45f

    /** Edge-to-edge full-screen cover expansion: 1f only when Full-screen cover is enabled on compact screens. */
    fun expansion(size: Float, fullScreen: Boolean, largeWindow: Boolean): Float = when {
        largeWindow -> 0f
        fullScreen -> 1f
        else -> 0f
    }

    /** Scale multiplier for the contained square cover (52% to 100% of available cover width). */
    fun squareScale(size: Float): Float =
        MIN_SQUARE_SCALE + (MAX_SQUARE_SCALE - MIN_SQUARE_SCALE) * size.coerceIn(0f, 1f)

    fun migrateSize(oldExpansion: Float): Float = (oldExpansion / MAX_EXPANSION).coerceIn(0f, 1f)
}
