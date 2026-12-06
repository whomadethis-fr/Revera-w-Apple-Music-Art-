/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.di

/**
 * Genuine vocal-stem isolation capability contract for Revera's Karaoke Mode.
 *
 * Revera never fakes vocal removal with equalizer cuts or mid-side phase tricks: unless a real
 * stem-separation backend is registered and supports the currently playing audio source, the
 * vocal-removal slider stays gracefully disabled with an accurate explanation.
 */
sealed class VocalIsolationCapability {
    data class Supported(val providerName: String) : VocalIsolationCapability()
    data class Unavailable(val reason: String) : VocalIsolationCapability()
}

interface VocalStemBackend {
    val name: String
    fun supportsCurrentTrack(): Boolean
    /** [reduction] is 0f (Original vocals) .. 1f (Instrumental / vocals removed). */
    fun setVocalReduction(reduction: Float)
}

object VocalIsolationEngine {
    @Volatile
    private var backend: VocalStemBackend? = null

    fun register(stemBackend: VocalStemBackend?) {
        backend = stemBackend
    }

    fun capability(): VocalIsolationCapability {
        val current = backend
        if (current != null && current.supportsCurrentTrack()) {
            return VocalIsolationCapability.Supported(current.name)
        }
        val usingLocal = LocalPlayer.active.value
        val usingSoloist = com.music.spotui.soloist.SoloistEngine.isHandlingPlayback
        return when {
            usingSoloist -> VocalIsolationCapability.Unavailable(
                "Real-time vocal stem separation is not available for Soloist streams.",
            )
            !usingLocal -> VocalIsolationCapability.Unavailable(
                "Spotify streams do not expose vocal stems for true vocal isolation.",
            )
            else -> VocalIsolationCapability.Unavailable(
                "No vocal stem-separation engine is active for this audio source.",
            )
        }
    }

    fun applyLevel(enabled: Boolean, reduction: Float) {
        val current = backend ?: return
        if (!current.supportsCurrentTrack()) return
        current.setVocalReduction(if (enabled) reduction.coerceIn(0f, 1f) else 0f)
    }
}
