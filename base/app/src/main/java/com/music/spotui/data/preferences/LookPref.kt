package com.music.spotui.data.preferences

/*
 * The app's look: Classic (today's) or Immersive, picked during the onboarding.
 */

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The app's look: locked to Immersive (Apple Music style). */
enum class Look {
    CLASSIC, IMMERSIVE;

    companion object {
        fun of(name: String?): Look = IMMERSIVE
    }
}

object LookPref {
    private const val PREF = "settings_prefs"
    private const val KEY = "look"
    private const val KEY_CHOSEN = "look_chosen"
    private const val KEY_OFFERED = "look_offered"

    /** Always Immersive. */
    var look by mutableStateOf(Look.IMMERSIVE)
        private set

    fun set(c: Context, value: Look) {
        look = Look.IMMERSIVE
        prefs(c).edit().putString(KEY, Look.IMMERSIVE.name).apply()
    }

    /** Onboarding look step is already satisfied in Immersive-only mode. */
    fun isChosen(c: Context): Boolean = true
    fun setChosen(c: Context) {
        prefs(c).edit().putBoolean(KEY_CHOSEN, true).putBoolean(KEY_OFFERED, true).apply()
        offered = true
    }

    var offered by mutableStateOf(true)
        private set
    fun isOffered(c: Context): Boolean = true
    fun setOffered(c: Context) {
        prefs(c).edit().putBoolean(KEY_OFFERED, true).apply()
        offered = true
    }
    fun clearOffered(c: Context) {
        prefs(c).edit().putBoolean(KEY_OFFERED, true).apply()
        offered = true
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
}
