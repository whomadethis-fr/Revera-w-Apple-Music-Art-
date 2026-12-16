package com.music.spotui.data.preferences

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.music.spotui.di.Graph

/**
 * Custom display labels for the phone speaker and connected headphones / Bluetooth / USB audio
 * outputs, shown under the Now Playing bottom row and inside the Audio Output sheet.
 *
 * Leaving a label blank restores the system name (device model / Bluetooth product name).
 */
object OutputLabelPref {
    private const val PREFS = "revera_output_labels"
    private const val KEY_SPEAKER = "speaker_label"
    private const val KEY_HEADPHONES_PREFIX = "headphones_label_"
    private const val KEY_HEADPHONES_DEFAULT = "headphones_label_wired"

    /** Compose-observed bump counter so all labels update immediately on rename. */
    var revision by mutableIntStateOf(0)
        private set

    private fun prefs(context: Context = Graph.app) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun headphonesKey(rawName: String): String {
        val clean = rawName.trim().lowercase()
        return if (clean.isEmpty()) KEY_HEADPHONES_DEFAULT else KEY_HEADPHONES_PREFIX + clean
    }

    private fun cleanLabel(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val lower = trimmed.lowercase()
        if (lower == "..." || lower == "unknown" || lower.contains("searching")) return null
        return trimmed
    }

    /** Default speaker label when no custom label is saved (e.g. "Pixel 10 Pro" or fallback). */
    fun defaultSpeakerName(fallback: String): String {
        val named = cleanLabel(runCatching { com.music.spotui.soloist.SoloistNames.phoneName(Graph.app) }.getOrNull())
        if (named != null) return named
        val model = cleanLabel(Build.MODEL)
        return model ?: fallback
    }

    /** Resolved speaker label (custom if set, otherwise [fallback]). */
    fun speakerLabel(fallback: String): String {
        revision // subscribe Compose readers
        val saved = cleanLabel(runCatching { prefs().getString(KEY_SPEAKER, null) }.getOrNull())
        return saved ?: defaultSpeakerName(fallback)
    }

    /** Raw custom speaker label stored in prefs (empty if using default). */
    fun customSpeakerLabel(): String {
        revision
        return runCatching { prefs().getString(KEY_SPEAKER, "").orEmpty() }.getOrDefault("")
    }

    fun setSpeakerLabel(context: Context, label: String) {
        val trimmed = label.trim()
        val editor = prefs(context).edit()
        if (trimmed.isEmpty()) editor.remove(KEY_SPEAKER) else editor.putString(KEY_SPEAKER, trimmed)
        editor.apply()
        revision++
    }

    /** Resolved headphones / Bluetooth / USB label (custom if set, else system name / [fallback]). */
    fun headphonesLabel(rawDeviceName: String, fallback: String): String {
        revision // subscribe Compose readers
        val key = headphonesKey(rawDeviceName)
        val saved = cleanLabel(runCatching { prefs().getString(key, null) }.getOrNull())
        if (saved != null) return saved
        return cleanLabel(rawDeviceName) ?: fallback
    }

    /** Raw custom headphones label stored for [rawDeviceName] (empty if using default). */
    fun customHeadphonesLabel(rawDeviceName: String): String {
        revision
        return runCatching { prefs().getString(headphonesKey(rawDeviceName), "").orEmpty() }.getOrDefault("")
    }

    fun setHeadphonesLabel(context: Context, rawDeviceName: String, label: String) {
        val trimmed = label.trim()
        val key = headphonesKey(rawDeviceName)
        val editor = prefs(context).edit()
        if (trimmed.isEmpty()) editor.remove(key) else editor.putString(key, trimmed)
        editor.apply()
        revision++
    }
}
