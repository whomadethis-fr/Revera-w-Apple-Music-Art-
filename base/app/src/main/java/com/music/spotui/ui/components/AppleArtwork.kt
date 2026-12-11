package com.music.spotui.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import app.myspoti.engine.R
import com.music.spotui.data.AppleCatalog
import kotlinx.coroutines.withTimeoutOrNull

/** SIL Open Font License; see base/licenses/InstrumentSerif-OFL.txt. */
val InstrumentSerif = FontFamily(Font(R.font.instrument_serif, weight = FontWeight.Normal))

/** [done] false while Apple is still being asked; then [url], or null when it has nothing. */
data class AppleLookup(val done: Boolean, val url: String? = null)

@Composable
fun rememberArtistLogo(name: String): AppleLookup {
    val context = LocalContext.current.applicationContext
    return key(name, com.music.spotui.data.preferences.AppleArtworkPref.on) {
        val result by produceState(AppleLookup(false)) {
            value = AppleLookup(true, withTimeoutOrNull(8000) { AppleCatalog.artistLogo(context, name) })
        }
        result
    }
}

/** With [allowed] false nothing is asked, and the answer is "nothing". */
@Composable
fun rememberMotionCover(album: String, artist: String, allowed: Boolean): AppleLookup {
    val context = LocalContext.current.applicationContext
    val local = remember(album, artist) {
        com.music.spotui.data.offline.OfflineVisuals.localTallMotionUri(album, artist)
    }
    if (allowed && local != null) return AppleLookup(true, local)
    val initial = remember(album, artist, allowed, com.music.spotui.data.preferences.AppleArtworkPref.on) {
        if (!allowed) AppleLookup(true, null)
        else {
            val (hit, url) = AppleCatalog.peekMotionCover(album, artist)
            AppleLookup(hit, url)
        }
    }
    return key(album, artist, allowed, com.music.spotui.data.preferences.AppleArtworkPref.on) {
        val result by produceState(initial) {
            if (allowed && !initial.done) {
                value = AppleLookup(true, withTimeoutOrNull(4500) { AppleCatalog.motionCover(context, album, artist) })
            }
        }
        result
    }
}

/** Square (1:1) animated album cover lookup for framed square sleeves. */
@Composable
fun rememberSquareMotionCover(album: String, artist: String, allowed: Boolean): AppleLookup {
    val context = LocalContext.current.applicationContext
    val local = remember(album, artist) {
        com.music.spotui.data.offline.OfflineVisuals.localSquareMotionUri(album, artist)
    }
    if (allowed && local != null) return AppleLookup(true, local)
    val initial = remember(album, artist, allowed, com.music.spotui.data.preferences.AppleArtworkPref.on) {
        if (!allowed) AppleLookup(true, null)
        else {
            val (hit, url) = AppleCatalog.peekSquareMotionCover(album, artist)
            AppleLookup(hit, url)
        }
    }
    return key(album, artist, allowed, com.music.spotui.data.preferences.AppleArtworkPref.on) {
        val result by produceState(initial) {
            if (allowed && !initial.done) {
                value = AppleLookup(true, withTimeoutOrNull(4500) { AppleCatalog.squareMotionCover(context, album, artist) })
            }
        }
        result
    }
}

/** Apple Music's editorial bio for an album, or null when unavailable. */
@Composable
fun rememberAlbumBio(album: String, artist: String): String? {
    val context = LocalContext.current.applicationContext
    return key(album, artist, com.music.spotui.data.preferences.AppleArtworkPref.on) {
        val result by produceState<String?>(null) {
            value = withTimeoutOrNull(8000) { AppleCatalog.albumBio(context, album, artist) }
        }
        result
    }
}
