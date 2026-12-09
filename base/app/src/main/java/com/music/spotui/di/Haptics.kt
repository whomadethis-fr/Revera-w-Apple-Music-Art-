package com.music.spotui.di

import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import java.lang.ref.WeakReference

/**
 * Tactile, Apple Music-inspired haptics tuned for Android's modern haptic actuators.
 *
 * Uses crisp [VibrationEffect.Composition] primitives (`PRIMITIVE_LOW_TICK`, `PRIMITIVE_TICK`,
 * `PRIMITIVE_CLICK`, `PRIMITIVE_THUD`) on Android 11+ (API 30+) when supported by the device's
 * linear resonant actuator, falling back cleanly to system-native [View.performHapticFeedback].
 * Always respects the system touch-feedback setting and suppresses haptics when backgrounded.
 */
object Haptics {
    private var view: WeakReference<View>? = null
    @Volatile private var lastDetentAt = 0L

    fun attach(v: View) { view = WeakReference(v) }

    private fun activeView(): View? {
        val v = view?.get() ?: return null
        if (v.windowVisibility != View.VISIBLE || !v.hasWindowFocus()) return null
        return v
    }

    private fun hapticsEnabled(v: View): Boolean = runCatching {
        Settings.System.getInt(v.context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
    }.getOrDefault(true)

    private fun perform(constant: Int, fallback: Int = HapticFeedbackConstants.CONTEXT_CLICK) {
        val v = activeView() ?: return
        v.post { if (!v.performHapticFeedback(constant)) v.performHapticFeedback(fallback) }
    }

    private fun composePrimitives(
        fallbackConstant: Int,
        fallbackAlt: Int = HapticFeedbackConstants.CONTEXT_CLICK,
        vararg steps: Triple<Int, Float, Int>,
    ) {
        val v = activeView() ?: return
        if (!hapticsEnabled(v)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val vib = vibrator()
            if (vib != null && vib.hasVibrator()) {
                val ids = steps.map { it.first }.toIntArray()
                val supported = runCatching { vib.areAllPrimitivesSupported(*ids) }.getOrDefault(false)
                if (supported) {
                    val comp = VibrationEffect.startComposition()
                    for ((primitive, scale, delayMs) in steps) {
                        comp.addPrimitive(primitive, scale.coerceIn(0.05f, 1f), delayMs.coerceAtLeast(0))
                    }
                    if (runCatching { vib.vibrate(comp.compose()) }.isSuccess) return
                }
            }
        }
        perform(fallbackConstant, fallbackAlt)
    }

    /** Featherlight Taptic tap: opening mini-player, popover menus, lyric line tap, menu rows. */
    fun light() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            composePrimitives(
                fallbackConstant = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK,
                fallbackAlt = HapticFeedbackConstants.CLOCK_TICK,
                Triple(VibrationEffect.Composition.PRIMITIVE_TICK, 0.34f, 0),
            )
        } else {
            perform(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    /** Ultra-subtle navigation tab / sheet pill tick so tab switching feels effortless, never buzzy. */
    fun navTab() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            composePrimitives(
                fallbackConstant = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK,
                fallbackAlt = HapticFeedbackConstants.CLOCK_TICK,
                Triple(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.24f, 0),
            )
        } else {
            light()
        }
    }

    /** Delicate tactile pop when jumping to a lyrics line. */
    fun lyricTap() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            composePrimitives(
                fallbackConstant = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK,
                fallbackAlt = HapticFeedbackConstants.CLOCK_TICK,
                Triple(VibrationEffect.Composition.PRIMITIVE_TICK, 0.30f, 0),
            )
        } else {
            perform(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    /** Subtle crisp feedback when opening contextual 3-dot menus and sheets. */
    fun menuOpen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            composePrimitives(
                fallbackConstant = HapticFeedbackConstants.CONTEXT_CLICK,
                fallbackAlt = HapticFeedbackConstants.CLOCK_TICK,
                Triple(VibrationEffect.Composition.PRIMITIVE_TICK, 0.42f, 0),
            )
        } else {
            perform(HapticFeedbackConstants.CONTEXT_CLICK)
        }
    }

    /** Crisp, intentional play/pause feedback: slightly firmer on play, softer release on pause. */
    fun playPause(willPlay: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (willPlay) {
                composePrimitives(
                    fallbackConstant = HapticFeedbackConstants.CONTEXT_CLICK,
                    fallbackAlt = HapticFeedbackConstants.CLOCK_TICK,
                    Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.56f, 0),
                )
            } else {
                composePrimitives(
                    fallbackConstant = HapticFeedbackConstants.CLOCK_TICK,
                    fallbackAlt = HapticFeedbackConstants.CLOCK_TICK,
                    Triple(VibrationEffect.Composition.PRIMITIVE_TICK, 0.40f, 0),
                )
            }
        } else {
            perform(HapticFeedbackConstants.CONTEXT_CLICK)
        }
    }

    /** Crisp, confident transport tap: play/pause, skip next/previous, primary pills. */
    fun medium() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            composePrimitives(
                fallbackConstant = HapticFeedbackConstants.CONTEXT_CLICK,
                fallbackAlt = HapticFeedbackConstants.CLOCK_TICK,
                Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.54f, 0),
            )
        } else {
            perform(HapticFeedbackConstants.CONTEXT_CLICK)
        }
    }

    /** Standard buttons (kept for compatibility across screens). */
    fun click() = medium()

    /** Subtle throttled micro-detent for precision scrubbing, volume notches, and timer steppers. */
    fun detent() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastDetentAt < 28L) return
        lastDetentAt = now
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            composePrimitives(
                fallbackConstant = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK,
                fallbackAlt = HapticFeedbackConstants.CLOCK_TICK,
                Triple(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.28f, 0),
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            composePrimitives(
                fallbackConstant = HapticFeedbackConstants.CLOCK_TICK,
                fallbackAlt = HapticFeedbackConstants.CLOCK_TICK,
                Triple(VibrationEffect.Composition.PRIMITIVE_TICK, 0.24f, 0),
            )
        } else {
            perform(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    /** Soft physical boundary stop when hitting slider 0%/100% or pull-to-dismiss threshold. */
    fun boundary() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            composePrimitives(
                fallbackConstant = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.CONTEXT_CLICK,
                fallbackAlt = HapticFeedbackConstants.CONTEXT_CLICK,
                Triple(VibrationEffect.Composition.PRIMITIVE_THUD, 0.65f, 0),
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            composePrimitives(
                fallbackConstant = HapticFeedbackConstants.CONTEXT_CLICK,
                fallbackAlt = HapticFeedbackConstants.CLOCK_TICK,
                Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.72f, 0),
            )
        } else {
            perform(HapticFeedbackConstants.CONTEXT_CLICK)
        }
    }

    /** A held queue row taking another place: a faint tick. */
    fun tick() = detent()

    /** Toggles: shuffle, repeat, switches (distinct crisp rise on ON, soft release on OFF). */
    fun toggle(on: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (on) {
                composePrimitives(
                    fallbackConstant = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.CONTEXT_CLICK,
                    fallbackAlt = HapticFeedbackConstants.CLOCK_TICK,
                    Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.56f, 0),
                )
            } else {
                val prim = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    VibrationEffect.Composition.PRIMITIVE_LOW_TICK
                } else {
                    VibrationEffect.Composition.PRIMITIVE_TICK
                }
                composePrimitives(
                    fallbackConstant = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.TOGGLE_OFF else HapticFeedbackConstants.CLOCK_TICK,
                    fallbackAlt = HapticFeedbackConstants.CLOCK_TICK,
                    Triple(prim, 0.34f, 0),
                )
            }
        } else {
            perform(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    /**
     * Apple Music signature double-pulse Star / Favorite haptic:
     * Starring fires a crisp light-then-solid double tap; unstarring gives a soft single release.
     */
    fun favorite(liked: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (liked) {
                composePrimitives(
                    fallbackConstant = HapticFeedbackConstants.CONFIRM,
                    fallbackAlt = HapticFeedbackConstants.CONTEXT_CLICK,
                    Triple(VibrationEffect.Composition.PRIMITIVE_TICK, 0.44f, 0),
                    Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.84f, 52),
                )
            } else {
                val prim = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    VibrationEffect.Composition.PRIMITIVE_LOW_TICK
                } else {
                    VibrationEffect.Composition.PRIMITIVE_TICK
                }
                composePrimitives(
                    fallbackConstant = HapticFeedbackConstants.CLOCK_TICK,
                    fallbackAlt = HapticFeedbackConstants.CLOCK_TICK,
                    Triple(prim, 0.40f, 0),
                )
            }
        } else {
            perform(if (liked) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    /**
     * One tick of a rising buzz, [level] 0..1 (the debug button while it is held): stronger
     * as the hold goes on, so the finger feels it is getting somewhere.
     */
    fun ramp(level: Float) {
        val vibrator = vibrator() ?: return
        val l = level.coerceIn(0.05f, 1f)
        // A plain pulse, not the TICK primitive: some phones (Samsung) play that one too
        // faintly to feel at the start of the hold.
        runCatching {
            if (vibrator.hasAmplitudeControl()) {
                vibrator.vibrate(VibrationEffect.createOneShot((10 + 15 * l).toLong(), (60 + 195 * l).toInt().coerceIn(1, 255)))
            } else {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            }
        }
    }

    /** A strong, unmistakable buzz: the debug button held to the end. */
    fun thud() {
        val vibrator = vibrator() ?: return
        runCatching { vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)) }
    }

    private fun vibrator(): android.os.Vibrator? {
        val v = view?.get() ?: return null
        return if (Build.VERSION.SDK_INT >= 31)
            v.context.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") v.context.getSystemService(android.os.Vibrator::class.java)
    }

    /** A completed action (sleep timer armed, queued, removed, transferred): crisp double-click. */
    fun confirm() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            composePrimitives(
                fallbackConstant = HapticFeedbackConstants.CONFIRM,
                fallbackAlt = HapticFeedbackConstants.CONTEXT_CLICK,
                Triple(VibrationEffect.Composition.PRIMITIVE_TICK, 0.40f, 0),
                Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.72f, 44),
            )
        } else {
            perform(HapticFeedbackConstants.CONFIRM)
        }
    }
}
