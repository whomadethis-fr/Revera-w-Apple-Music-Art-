package com.music.spotui.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Coordinates tapping "Playing from <context>" in the player with scrolling to and briefly
 * highlighting the currently playing track inside the target list (including paged lists).
 */
object ContextScrollTarget {
    var pendingContextUri by mutableStateOf<String?>(null)
        private set
    var pendingTrackId by mutableStateOf<String?>(null)
        private set

    fun request(contextUri: String?, trackId: String?) {
        val ctx = contextUri?.trim().orEmpty()
        val tid = trackId?.trim().orEmpty()
        if (ctx.isEmpty() || tid.isEmpty()) return
        pendingContextUri = ctx
        pendingTrackId = tid
    }

    fun matches(pageUri: String, pageType: String): Boolean {
        val ctx = pendingContextUri ?: return false
        if (ctx == pageUri) return true
        if ((pageType == "liked" || pageType == "liked-artist") && ctx.contains(":collection")) return true
        val ctxId = ctx.substringAfterLast(':')
        val pageId = pageUri.substringAfterLast(':')
        return ctxId.isNotBlank() && ctxId == pageId && ctx.substringBeforeLast(':') == pageUri.substringBeforeLast(':')
    }

    fun consume(): String? {
        val tid = pendingTrackId
        pendingContextUri = null
        pendingTrackId = null
        return tid
    }
}
