package com.music.spotui.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.music.spotui.data.AppleCatalog
import kotlinx.coroutines.withTimeoutOrNull

/** Apple Music's photo of the artist, else [fallback]; blank while Apple is being asked. */
@Composable
fun rememberArtistPhoto(name: String, fallback: String): String {
    val context = LocalContext.current.applicationContext
    val apple = key(name, com.music.spotui.data.preferences.AppleArtworkPref.on) {
        val result by produceState(AppleLookup(false)) {
            value = AppleLookup(true, withTimeoutOrNull(8000) { AppleCatalog.artistPhoto(context, name) })
        }
        result
    }
    return if (!apple.done) "" else apple.url ?: fallback
}
