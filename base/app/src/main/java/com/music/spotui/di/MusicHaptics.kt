package com.music.spotui.di

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Music Haptics: the phone taps along with the music, as Apple Music's does on the iPhone.
 *
 * [MusicHapticsProcessor] listens to what the players are about to play, finds the hits of the bass
 * and calls [pulse]; this object plays each as one of the phone's own haptic primitives (a deep
 * thud for a strong hit, a soft tick for a light one), a little later than the processor saw it,
 * so the tap lands with the sound rather than before it. Off by default.
 */
object MusicHaptics {
    private const val PREFS = "music_haptics"

    /**
     * How long after the processor sees a hit the tap is made (ms): the audio sink holds a short
     * buffer between the two. Taps that feel early want a larger value.
     */
    const val LEAD_MS = 140L

    /** The setting, observable by the settings rows and read on the audio thread. */
    var enabled by mutableStateOf(Graph.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", false))
        private set

    fun setEnabled(context: Context, on: Boolean) {
        enabled = on
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        if (!on) cancel()
    }

    private val handler by lazy { Handler(HandlerThread("music-haptics").apply { start() }.looper) }

    private val vibrator: Vibrator? by lazy {
        val app = Graph.app
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) app.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") (app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)
    }

    private val primitives: Boolean by lazy {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD, VibrationEffect.Composition.PRIMITIVE_LOW_TICK) == true
    }

    private val attributes: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()

    /** Whether this phone has a vibrator at all. */
    fun supported(): Boolean = vibrator?.hasVibrator() == true

    /** One tap of [strength] (0..1), [afterMs] from now. */
    fun pulse(strength: Float, afterMs: Long = LEAD_MS) {
        if (!enabled) return
        val s = strength.coerceIn(0.2f, 1f)
        handler.postDelayed({
            val v = vibrator ?: return@postDelayed
            if (!enabled) return@postDelayed
            runCatching {
                @Suppress("DEPRECATION")
                v.vibrate(effect(v, s), attributes)
            }
        }, afterMs)
    }

    /** Drops the taps still waiting (the song stopped, or jumped). */
    fun cancel() {
        handler.removeCallbacksAndMessages(null)
        runCatching { vibrator?.cancel() }
    }

    private fun effect(v: Vibrator, s: Float): VibrationEffect =
        if (primitives && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            VibrationEffect.startComposition()
                .addPrimitive(if (s > 0.6f) VibrationEffect.Composition.PRIMITIVE_THUD else VibrationEffect.Composition.PRIMITIVE_LOW_TICK, s)
                .compose()
        } else if (v.hasAmplitudeControl()) {
            VibrationEffect.createOneShot(18L, (60 + s * 195).toInt().coerceIn(1, 255))
        } else {
            VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE)
        }
}
