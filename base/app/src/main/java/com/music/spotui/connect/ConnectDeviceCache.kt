// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.connect

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure-Kotlin friendly-name cache for Spotify Connect devices.
 *
 * Preserves friendly room/device names (e.g. `"Kaden's Room"`) once observed via the Spotify app
 * or Connect cluster so temporary generic hardware/model strings (e.g. `"Echo Dot"`, `"Speaker"`,
 * `"unknown"`) never overwrite the saved name, while also supporting explicit user aliases.
 */
class ConnectDeviceCacheCore(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    data class CachedDevice(
        val id: String,
        val friendlyName: String = "",
        val customName: String = "",
        val fallbackName: String = "",
        val type: String = "SPEAKER",
        val lastConnectedAtMs: Long = 0L,
        val lastSeenAtMs: Long = 0L,
    ) {
        fun displayName(rawName: String = ""): String =
            customName.trim().ifBlank { friendlyName.trim() }
                .ifBlank { cleanRawName(rawName).orEmpty() }
                .ifBlank { fallbackName.trim() }
                .ifBlank { friendlyTypeName(type) }

        val hasSavedLabel: Boolean
            get() = customName.isNotBlank() || friendlyName.isNotBlank()
    }

    private val lock = Any()
    private val byId = LinkedHashMap<String, CachedDevice>()

    fun loadFromJson(raw: String?): Boolean = synchronized(lock) {
        if (raw.isNullOrBlank()) return false
        return runCatching {
            val arr = JSONObject(raw).optJSONArray("devices") ?: return false
            byId.clear()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (id.isBlank()) continue
                byId[id] = CachedDevice(
                    id = id,
                    friendlyName = o.optString("friendly"),
                    customName = o.optString("custom"),
                    fallbackName = o.optString("fallback"),
                    type = o.optString("type", "SPEAKER").ifBlank { "SPEAKER" },
                    lastConnectedAtMs = o.optLong("connectedAt", 0L).coerceAtLeast(0L),
                    lastSeenAtMs = o.optLong("seenAt", 0L).coerceAtLeast(0L),
                )
            }
            trimLocked()
            true
        }.getOrDefault(false)
    }

    fun toJsonString(): String = synchronized(lock) {
        val arr = JSONArray()
        for (d in byId.values) {
            arr.put(
                JSONObject()
                    .put("id", d.id)
                    .put("friendly", d.friendlyName)
                    .put("custom", d.customName)
                    .put("fallback", d.fallbackName)
                    .put("type", d.type)
                    .put("connectedAt", d.lastConnectedAtMs)
                    .put("seenAt", d.lastSeenAtMs),
            )
        }
        JSONObject().put("version", 1).put("devices", arr).toString()
    }

    /**
     * Observes a Spotify Connect device report and returns the best resolved display name without
     * letting generic names like `"Echo Dot"` overwrite a previously cached friendly name like
     * `"Kaden's Room"`.
     */
    fun observeAndResolve(
        id: String,
        rawName: String,
        type: String,
        isActive: Boolean = false,
        isSelf: Boolean = false,
        brandModel: String? = null,
        nowMs: Long = System.currentTimeMillis(),
        throttleTimestamps: Boolean = true,
    ): String {
        val cleanId = id.trim()
        val cleanRaw = cleanRawName(rawName)
        if (cleanId.isBlank() || isSelf) {
            return cleanRaw ?: friendlyTypeName(type)
        }
        synchronized(lock) {
            val existing = byId[cleanId]
            val incomingFriendly = cleanRaw?.takeUnless { isGenericName(it, type, brandModel) }
            val savedFriendly = when {
                incomingFriendly != null -> incomingFriendly
                else -> existing?.friendlyName?.takeIf { it.isNotBlank() }.orEmpty()
            }
            val savedFallback = existing?.fallbackName?.takeIf { it.isNotBlank() }
                ?: cleanRaw.orEmpty()
            val prevConnected = existing?.lastConnectedAtMs ?: 0L
            val nextConnected = when {
                !isActive -> prevConnected
                throttleTimestamps && prevConnected > 0L && (nowMs - prevConnected) < SEEN_THROTTLE_MS -> prevConnected
                else -> maxOf(prevConnected, nowMs)
            }
            val prevSeen = existing?.lastSeenAtMs ?: 0L
            val nextSeen = when {
                throttleTimestamps && prevSeen > 0L && (nowMs - prevSeen) < SEEN_THROTTLE_MS -> prevSeen
                else -> maxOf(prevSeen, nowMs)
            }
            val updated = CachedDevice(
                id = cleanId,
                friendlyName = savedFriendly,
                customName = existing?.customName.orEmpty(),
                fallbackName = savedFallback,
                type = type.trim().ifBlank { existing?.type ?: "SPEAKER" },
                lastConnectedAtMs = nextConnected,
                lastSeenAtMs = nextSeen,
            )
            byId[cleanId] = updated
            trimLocked()
            return updated.displayName(cleanRaw.orEmpty())
        }
    }

    /** Records an explicit connection/transfer to [id] so its name and connection time persist. */
    fun recordConnected(
        id: String,
        name: String,
        type: String,
        isSelf: Boolean = false,
        brandModel: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): String = observeAndResolve(
        id = id,
        rawName = name,
        type = type,
        isActive = true,
        isSelf = isSelf,
        brandModel = brandModel,
        nowMs = nowMs,
        throttleTimestamps = false,
    )

    fun resolveName(
        id: String?,
        rawName: String?,
        type: String = "SPEAKER",
        brandModel: String? = null,
    ): String {
        val cleanRaw = cleanRawName(rawName)
        val cleanId = id?.trim().orEmpty()
        if (cleanId.isBlank()) return cleanRaw ?: friendlyTypeName(type)
        synchronized(lock) {
            val saved = byId[cleanId] ?: return cleanRaw ?: friendlyTypeName(type)
            val custom = saved.customName.trim().takeIf { it.isNotBlank() }
            if (custom != null) return custom
            val friendly = saved.friendlyName.trim().takeIf { it.isNotBlank() }
            if (friendly != null) return friendly
            if (cleanRaw != null && !isGenericName(cleanRaw, type, brandModel)) return cleanRaw
            val fallback = saved.fallbackName.trim().takeIf { it.isNotBlank() }
            return cleanRaw ?: fallback ?: friendlyTypeName(type)
        }
    }

    fun customName(id: String?): String {
        val cleanId = id?.trim().orEmpty()
        if (cleanId.isBlank()) return ""
        return synchronized(lock) { byId[cleanId]?.customName.orEmpty() }
    }

    fun detectedName(id: String?, rawFallback: String = ""): String {
        val cleanId = id?.trim().orEmpty()
        val cleanFallback = cleanRawName(rawFallback).orEmpty()
        if (cleanId.isBlank()) return cleanFallback
        return synchronized(lock) {
            val saved = byId[cleanId]
            saved?.friendlyName?.takeIf { it.isNotBlank() }
                ?: cleanFallback.takeIf { it.isNotBlank() }
                ?: saved?.fallbackName?.takeIf { it.isNotBlank() }
                ?: friendlyTypeName(saved?.type.orEmpty())
        }
    }

    fun setCustomName(
        id: String,
        customName: String,
        type: String = "SPEAKER",
        detectedName: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val cleanId = id.trim()
        if (cleanId.isBlank()) return false
        val trimmed = customName.trim()
        synchronized(lock) {
            val existing = byId[cleanId]
            val cleanDetected = cleanRawName(detectedName)
            val preservedFriendly = existing?.friendlyName?.takeIf { it.isNotBlank() }
                ?: cleanDetected?.takeUnless { isGenericName(it, type, null) }.orEmpty()
            val updated = CachedDevice(
                id = cleanId,
                friendlyName = preservedFriendly,
                customName = trimmed,
                fallbackName = existing?.fallbackName?.takeIf { it.isNotBlank() } ?: cleanDetected.orEmpty(),
                type = type.trim().ifBlank { existing?.type ?: "SPEAKER" },
                lastConnectedAtMs = existing?.lastConnectedAtMs ?: nowMs,
                lastSeenAtMs = maxOf(existing?.lastSeenAtMs ?: 0L, nowMs),
            )
            byId[cleanId] = updated
            trimLocked()
            return true
        }
    }

    fun get(id: String): CachedDevice? = synchronized(lock) { byId[id.trim()] }

    fun recentConnectedRemote(
        excludingIds: Set<String> = emptySet(),
        maxAgeMs: Long = RECENT_KEEP_MS,
        limit: Int = 5,
        nowMs: Long = System.currentTimeMillis(),
    ): List<CachedDevice> = synchronized(lock) {
        if (limit <= 0) return@synchronized emptyList()
        byId.values.asSequence()
            .filter { d ->
                d.id !in excludingIds &&
                    d.lastConnectedAtMs > 0L &&
                    (nowMs - d.lastConnectedAtMs) <= maxAgeMs &&
                    (d.hasSavedLabel || d.fallbackName.isNotBlank())
            }
            .sortedByDescending { it.lastConnectedAtMs }
            .take(limit)
            .toList()
    }

    private fun trimLocked() {
        if (byId.size <= maxEntries) return
        val keepIds = byId.values
            .sortedWith(
                compareByDescending<CachedDevice> { if (it.customName.isNotBlank()) 1 else 0 }
                    .thenByDescending { it.lastConnectedAtMs }
                    .thenByDescending { it.lastSeenAtMs },
            )
            .take(maxEntries)
            .mapTo(HashSet(maxEntries)) { it.id }
        val iter = byId.keys.iterator()
        while (iter.hasNext()) {
            if (iter.next() !in keepIds) iter.remove()
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 64
        const val RECENT_KEEP_MS = 30L * 86_400_000L
        const val SEEN_THROTTLE_MS = 60_000L

        private val GENERIC_EXACT_NAMES = setOf(
            "...",
            "unknown",
            "speaker",
            "computer",
            "phone",
            "smartphone",
            "tablet",
            "tv",
            "av receiver",
            "set-top box",
            "audio adapter",
            "game console",
            "cast device",
            "car audio",
            "spotify connect",
            "web player",
            "this phone",
            "echo",
            "echo dot",
            "echo show",
            "echo pop",
            "echo studio",
            "echo plus",
            "echo flex",
            "echo spot",
            "echo input",
            "echo auto",
            "amazon echo",
            "amazon echo dot",
            "amazon echo show",
            "amazon echo pop",
            "amazon echo studio",
            "alexa",
            "fire tv",
            "google home",
            "google home mini",
            "nest mini",
            "nest audio",
            "nest hub",
            "homepod",
            "homepod mini",
            "sonos",
        )

        fun cleanRawName(raw: String?): String? {
            val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val lower = trimmed.lowercase()
            if (lower == "..." || lower == "unknown" || lower.contains("searching")) return null
            return trimmed
        }

        fun isGenericName(raw: String?, type: String = "", brandModel: String? = null): Boolean {
            val cleaned = cleanRawName(raw) ?: return true
            val normalized = cleaned.lowercase().replace(Regex("\\s+"), " ")
            if (normalized in GENERIC_EXACT_NAMES) return true
            if (type.isNotBlank() && normalized == friendlyTypeName(type).lowercase()) return true
            val bm = cleanRawName(brandModel)?.lowercase()?.replace(Regex("\\s+"), " ")
            if (!bm.isNullOrBlank() && normalized == bm) return true
            return false
        }

        fun friendlyTypeName(rawType: String): String = when (rawType.uppercase()) {
            "COMPUTER" -> "Computer"
            "SPEAKER" -> "Speaker"
            "SMARTPHONE" -> "Phone"
            "TABLET" -> "Tablet"
            "TV" -> "TV"
            "AVR" -> "AV Receiver"
            "STB" -> "Set-Top Box"
            "AUDIO_DONGLE" -> "Audio Adapter"
            "GAME_CONSOLE" -> "Game Console"
            "CAST_VIDEO", "CAST_AUDIO" -> "Cast Device"
            "AUTOMOBILE" -> "Car Audio"
            else -> "Spotify Connect"
        }
    }
}

/**
 * Persistent Spotify Connect device friendly-name cache backed by `SharedPreferences`.
 *
 * Ensures room/friendly names (e.g. `"Kaden's Room"`) learned when connecting via Spotify Connect or
 * the Spotify app remain saved across polls and app restarts instead of reverting to generic
 * hardware model names (e.g. `"Echo Dot"`).
 */
object ConnectDeviceCache {
    private const val PREFS = "revera_connect_devices"
    private const val KEY_JSON = "devices_json_v1"

    private val core = ConnectDeviceCacheCore()
    private val initLock = Any()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    @Volatile private var loaded = false

    /** Compose-observed bump counter so device labels refresh immediately on save/observe. */
    var revision by mutableIntStateOf(0)
        private set

    private fun bumpRevision() {
        // Always post so callers inside Compose composition or background threads never mutate snapshot state mid-pass.
        mainHandler.post { revision++ }
    }

    fun init(context: Context) {
        if (loaded) return
        synchronized(initLock) {
            if (loaded) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val restored = core.loadFromJson(prefs.getString(KEY_JSON, null))
            loaded = true
            if (restored) bumpRevision()
        }
    }

    private fun persist(context: Context) {
        val appCtx = context.applicationContext
        val payload = core.toJsonString()
        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_JSON, payload)
            .apply()
    }

    fun observeAndResolve(
        context: Context,
        id: String,
        rawName: String,
        type: String,
        isActive: Boolean = false,
        isSelf: Boolean = false,
        brandModel: String? = null,
    ): String {
        init(context)
        val before = core.get(id)
        val resolved = core.observeAndResolve(
            id = id,
            rawName = rawName,
            type = type,
            isActive = isActive,
            isSelf = isSelf,
            brandModel = brandModel,
        )
        val after = core.get(id)
        if (after != before) {
            persist(context)
            val uiChanged = after != null && (
                before == null ||
                    before.friendlyName != after.friendlyName ||
                    before.customName != after.customName ||
                    before.fallbackName != after.fallbackName ||
                    before.type != after.type ||
                    (before.lastConnectedAtMs == 0L) != (after.lastConnectedAtMs == 0L)
                )
            if (uiChanged) bumpRevision()
        }
        return resolved
    }

    fun recordConnected(
        context: Context,
        id: String,
        name: String,
        type: String,
        isSelf: Boolean = false,
        brandModel: String? = null,
    ): String {
        init(context)
        val before = core.get(id)
        val resolved = core.recordConnected(
            id = id,
            name = name,
            type = type,
            isSelf = isSelf,
            brandModel = brandModel,
        )
        val after = core.get(id)
        if (after != before) {
            persist(context)
            bumpRevision()
        }
        return resolved
    }

    fun resolveName(
        context: Context,
        id: String?,
        rawName: String?,
        type: String = "SPEAKER",
        brandModel: String? = null,
    ): String {
        init(context)
        revision
        return core.resolveName(id = id, rawName = rawName, type = type, brandModel = brandModel)
    }

    fun customName(context: Context, id: String?): String {
        init(context)
        revision
        return core.customName(id)
    }

    fun detectedName(context: Context, id: String?, rawFallback: String = ""): String {
        init(context)
        revision
        return core.detectedName(id, rawFallback)
    }

    fun setCustomName(
        context: Context,
        id: String,
        customName: String,
        type: String = "SPEAKER",
        detectedName: String = "",
    ) {
        init(context)
        if (core.setCustomName(id = id, customName = customName, type = type, detectedName = detectedName)) {
            persist(context)
            bumpRevision()
        }
    }

    fun recentConnectedRemote(
        context: Context,
        excludingIds: Set<String> = emptySet(),
        limit: Int = 5,
    ): List<ConnectDeviceCacheCore.CachedDevice> {
        init(context)
        revision
        return core.recentConnectedRemote(excludingIds = excludingIds, limit = limit)
    }
}
