// Adapted from Square (https://github.com/Lelonio/Square), GPL-3.0.
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import android.content.Context
import android.os.Build
import android.provider.Settings

/**
 * What this phone is called in Spotify's device list: the phone's own name followed by "(Revera)",
 * e.g. "Pixel 10 Pro (Revera)". Placeholder system names like "Searching..." are ignored.
 */
object SoloistNames {
    private fun String?.cleanDeviceName(): String? = this
        ?.trim()
        ?.takeIf {
            it.isNotEmpty() &&
                !it.contains("...") &&
                !it.contains("Searching", ignoreCase = true) &&
                !it.equals("unknown", ignoreCase = true)
        }

    fun phoneName(context: Context): String {
        val cr = context.contentResolver
        val fromGlobal = runCatching { Settings.Global.getString(cr, "device_name") }.getOrNull().cleanDeviceName()
        if (fromGlobal != null) return fromGlobal
        val fromBluetooth = runCatching {
            Settings.Global.getString(cr, "bluetooth_name").cleanDeviceName()
                ?: Settings.Secure.getString(cr, "bluetooth_name").cleanDeviceName()
        }.getOrNull()
        if (fromBluetooth != null) return fromBluetooth
        val model = Build.MODEL.cleanDeviceName()
        if (model != null) return model
        val manufacturer = Build.MANUFACTURER?.cleanDeviceName()?.replaceFirstChar { it.uppercase() }.orEmpty()
        return manufacturer.ifEmpty { "Android" }
    }

    fun connectName(context: Context): String = "${phoneName(context)} (Revera)"
}
