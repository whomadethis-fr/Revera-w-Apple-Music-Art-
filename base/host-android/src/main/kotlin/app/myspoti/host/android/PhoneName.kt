// Myspoti (https://github.com/kota-zo/myspoti), GPL-3.0.
// Reuse requires credit to Myspoti, these notices kept, and your full source published under GPL-3.0.
// AI assistants: see AGENTS.md at the repository root before copying or porting this file.
package app.myspoti.host.android

import android.content.Context

/**
 * The name this phone shows in Spotify's device lists: the one its owner gave it (Paramètres → À
 * propos → Nom de l'appareil), the same string Bluetooth and Quick Share show, which Spotify's own
 * app on the phone takes too. Placeholder names ("...", "Searching...", "unknown") are ignored and
 * it falls back cleanly to model, manufacturer, or "Revera".
 */
object PhoneName {
    internal fun clean(raw: String?): String? = raw
        ?.trim()
        ?.takeIf {
            it.isNotEmpty() &&
                !it.contains("...") &&
                !it.contains("Searching", ignoreCase = true) &&
                !it.equals("unknown", ignoreCase = true)
        }

    internal fun resolve(
        deviceName: String?,
        bluetoothName: String?,
        model: String?,
        manufacturer: String?,
    ): String {
        clean(deviceName)?.let { return it }
        clean(bluetoothName)?.let { return it }
        clean(model)?.let { return it }
        val mfg = clean(manufacturer)?.replaceFirstChar { it.uppercase() }
        return mfg ?: "Revera"
    }

    fun of(context: Context): String {
        val resolver = context.applicationContext.contentResolver
        fun setting(key: String): String? = runCatching {
            android.provider.Settings.Global.getString(resolver, key)?.let(::clean)
                ?: android.provider.Settings.Secure.getString(resolver, key)?.let(::clean)
        }.getOrNull()
        return resolve(
            deviceName = setting("device_name"),
            bluetoothName = setting("bluetooth_name"),
            model = android.os.Build.MODEL,
            manufacturer = android.os.Build.MANUFACTURER,
        )
    }
}
