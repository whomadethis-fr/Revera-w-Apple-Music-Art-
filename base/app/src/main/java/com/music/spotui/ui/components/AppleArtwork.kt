package com.music.spotui.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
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
    return key(album, artist, allowed, com.music.spotui.data.preferences.AppleArtworkPref.on) {
        val result by produceState(AppleLookup(!allowed)) {
            if (allowed) value = AppleLookup(true, withTimeoutOrNull(8000) { AppleCatalog.motionCover(context, album, artist) })
        }
        result
    }
}

/** Square (1:1) animated album cover lookup for framed square sleeves. */
@Composable
fun rememberSquareMotionCover(album: String, artist: String, allowed: Boolean): AppleLookup {
    val context = LocalContext.current.applicationContext
    return key(album, artist, allowed, com.music.spotui.data.preferences.AppleArtworkPref.on) {
        val result by produceState(AppleLookup(!allowed)) {
            if (allowed) value = AppleLookup(true, withTimeoutOrNull(8000) { AppleCatalog.squareMotionCover(context, album, artist) })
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
