package com.music.spotui.connect

import android.content.Context
import com.music.spotui.di.Graph
import org.json.JSONObject

/**
 * The names Spotify gives the account's Connect devices ("Kaydens room"), remembered by device id.
 * A speaker found on the Wi-Fi that Spotify has no live entry for (asleep, not logged in yet) says
 * little or nothing of its own: it is shown under the name Spotify last called it.
 */
object DeviceNameCache {
    private const val FILE = "myspoti_connect_names"
    private const val KEY = "names"
    private const val MAX = 200
    private fun prefs() = Graph.app.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @Volatile private var names: Map<String, String>? = null

    private fun load(): Map<String, String> = names ?: synchronized(this) {
        names ?: runCatching {
            val j = JSONObject(prefs().getString(KEY, null) ?: "{}")
            j.keys().asSequence().associateWith { j.optString(it) }.filterValues { it.isNotBlank() }
        }.getOrDefault(emptyMap()).also { names = it }
    }

    fun get(deviceId: String): String? = if (deviceId.isBlank()) null else load()[deviceId]

    /** Remembers the (id, name) pairs of the account's device list; only a change is written. */
    fun remember(devices: Iterable<Pair<String, String>>) {
        val current = load()
        val merged = LinkedHashMap(current)
        devices.forEach { (id, name) -> if (id.isNotBlank() && name.isNotBlank()) { merged.remove(id); merged[id] = name } }
        while (merged.size > MAX) merged.remove(merged.keys.first())
        if (merged == current) return
        names = merged
        runCatching { prefs().edit().putString(KEY, JSONObject(merged as Map<*, *>).toString()).apply() }
    }
}
