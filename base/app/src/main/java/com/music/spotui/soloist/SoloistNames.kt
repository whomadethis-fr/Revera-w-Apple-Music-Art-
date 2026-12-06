package com.music.spotui.soloist

import android.content.Context

/** What this phone is called in Spotify's device list: its own name, then "(Revera)". */
object SoloistNames {
    fun connectName(context: Context): String {
        val phone = runCatching {
            android.provider.Settings.Global.getString(context.contentResolver, "device_name")
        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() && !it.contains("...") && !it.contains("Searching", ignoreCase = true) }
            ?: listOfNotNull(android.os.Build.MANUFACTURER?.replaceFirstChar { it.uppercase() }, android.os.Build.MODEL)
                .joinToString(" ").trim().ifEmpty { "Android" }
        return "$phone (Revera)"
    }
}
