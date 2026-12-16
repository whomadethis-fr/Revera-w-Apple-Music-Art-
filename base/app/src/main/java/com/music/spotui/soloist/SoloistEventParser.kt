// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure WebSocket payload parsing and skip-guard predicates for Soloist IPC events.
 * Uses only `org.json.JSONObject` so every parser edge case can be exercised in fast JVM unit tests.
 */
object SoloistEventParser {

    data class ParsedTrackItem(
        val uri: String?,
        val title: String?,
        val albumName: String?,
        val coverUrl: String?,
        val artists: String?,
        val durationMs: Long?,
    )

    data class ParsedStatePayload(
        val item: ParsedTrackItem,
        val rawStatus: String?,
        val hasIsActive: Boolean,
        val isActive: Boolean,
        val contextUri: String?,
        val nextUris: List<String>?,
        val positionMs: Long?,
        val shuffle: Boolean?,
        val repeat: String?,
    )

    private val POSITION_KEYS = listOf("position_ms", "position", "progress_ms")
    private val DURATION_KEYS = listOf("duration_ms", "duration", "durationMs")

    fun parseTrackItem(event: JSONObject): ParsedTrackItem {
        val item = event.optJSONObject("item")
        val uri = item?.optString("uri")?.takeIf(String::isNotEmpty)
        val title = item?.let { it.optString("name").ifBlank { it.optString("title") } }?.takeIf(String::isNotEmpty)
        val albumObj = item?.optJSONObject("album")
        val albumName = albumObj?.optString("name")?.takeIf(String::isNotEmpty)
        val coverUrl = listOfNotNull(
            item?.optString("cover_url")?.takeIf(String::isNotEmpty),
            item?.optString("image_url")?.takeIf(String::isNotEmpty),
            albumObj?.optJSONArray("images")?.optJSONObject(0)?.optString("url")?.takeIf(String::isNotEmpty),
        ).firstOrNull()
        val artistsStr = item?.optJSONArray("artists")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.optString("name")?.takeIf(String::isNotEmpty)
                    ?: arr.optString(i).takeIf(String::isNotEmpty)
            }.joinToString(", ").takeIf(String::isNotEmpty)
        }
        val durMs = parseDurationMs(event, item)
        return ParsedTrackItem(
            uri = uri,
            title = title,
            albumName = albumName,
            coverUrl = coverUrl,
            artists = artistsStr,
            durationMs = durMs,
        )
    }

    fun parseStatePayload(event: JSONObject): ParsedStatePayload {
        val options = event.optJSONObject("options")
        val rawStatus = if (event.has("status") && !event.isNull("status")) {
            event.optString("status").takeIf(String::isNotEmpty)
        } else null
        val shuffle = if (options != null && options.has("shuffle") && !options.isNull("shuffle")) {
            options.optBoolean("shuffle")
        } else null
        val repeat = if (options != null && options.has("repeat") && !options.isNull("repeat")) {
            options.optString("repeat").takeIf(String::isNotEmpty)
        } else null
        return ParsedStatePayload(
            item = parseTrackItem(event),
            rawStatus = rawStatus,
            hasIsActive = event.has("is_active") && !event.isNull("is_active"),
            isActive = event.optBoolean("is_active", false),
            contextUri = parseContextUri(event),
            nextUris = parseNextUris(event),
            positionMs = parsePositionMs(event),
            shuffle = shuffle,
            repeat = repeat,
        )
    }

    fun parsePositionMs(event: JSONObject): Long? = POSITION_KEYS.firstNotNullOfOrNull { k ->
        if (event.has(k) && !event.isNull(k)) event.optLong(k, -1L).takeIf { it >= 0L } else null
    }

    fun parseDurationMs(event: JSONObject, item: JSONObject? = event.optJSONObject("item")): Long? =
        DURATION_KEYS.firstNotNullOfOrNull { k ->
            item?.let { itObj -> if (itObj.has(k) && !itObj.isNull(k)) itObj.optLong(k, -1L).takeIf { it > 0L } else null }
                ?: item?.optJSONObject("metadata")?.let { m -> if (m.has(k) && !m.isNull(k)) m.optLong(k, -1L).takeIf { it > 0L } else null }
                ?: (if (event.has(k) && !event.isNull(k)) event.optLong(k, -1L).takeIf { it > 0L } else null)
        }

    fun parseContextUri(event: JSONObject): String? =
        event.optString("context_uri")
            .ifBlank { event.optJSONObject("context")?.optString("uri").orEmpty() }
            .takeIf(String::isNotEmpty)

    fun parseNextUris(event: JSONObject): List<String>? {
        val nextTracksArr: JSONArray = event.optJSONArray("next_tracks") ?: event.optJSONArray("queue") ?: return null
        return (0 until nextTracksArr.length()).mapNotNull { idx ->
            val obj = nextTracksArr.optJSONObject(idx)
            obj?.optString("uri")?.takeIf(String::isNotEmpty)
                ?: nextTracksArr.optString(idx).takeIf { it.startsWith("spotify:") }
        }
    }

    /**
     * Rejects stale out-of-order `track_changed` events that arrive while waiting for an explicit
     * target track to confirm within [pendingUntilMs].
     */
    fun shouldAcceptTrackChanged(
        incomingUri: String?,
        expectedTargetUri: String?,
        pendingUntilMs: Long,
        nowWallMs: Long,
    ): Boolean {
        if (expectedTargetUri == null) return true
        if (nowWallMs >= pendingUntilMs) return true
        if (incomingUri == null) return true
        return incomingUri == expectedTargetUri
    }

    /**
     * Returns true when a Previous tap intended to step back to the prior track landed in
     * Soloist's lookahead zone (>= 2.5s buffered in decoder) so Soloist only restarted the
     * current song near 0s and requires a follow-up `skip_prev`.
     */
    fun shouldDoubleStepPrevious(
        forcePreviousTrack: Boolean,
        trackBefore: String?,
        decoderPosBeforeMs: Long,
        currentTrackUri: String?,
        currentDecoderPosMs: Long,
        playGenBefore: Int,
        currentPlayGen: Int,
    ): Boolean = forcePreviousTrack &&
        trackBefore != null &&
        decoderPosBeforeMs >= 2_500L &&
        currentPlayGen == playGenBefore &&
        currentTrackUri == trackBefore &&
        currentDecoderPosMs < 2_500L
}
