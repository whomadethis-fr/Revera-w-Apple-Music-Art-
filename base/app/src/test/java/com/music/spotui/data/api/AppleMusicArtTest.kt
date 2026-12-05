package com.music.spotui.data.api

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppleMusicArtTest {
    private val real = AppleMusicArt.get

    @After fun restore() { AppleMusicArt.get = real; AppleMusicArt.reset() }

    private fun jwt(): String {
        fun part(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        return part("""{"kid":"WebPlayKid"}""") + "." + part("""{"exp":4102444800}""") + ".sig"
    }

    private fun serve(search: String, album: String = "{}") {
        AppleMusicArt.reset()
        AppleMusicArt.get = { url, _ ->
            val body = when {
                url.endsWith("/us/browse") -> """<script src="/assets/index~abc123.js"></script>"""
                url.endsWith(".js") -> "const t=\"${jwt()}\""
                "/search?" in url -> search
                else -> album
            }
            AppleMusicArt.Reply(200, body)
        }
    }

    private fun song(name: String, artist: String) =
        """{"results":{"songs":{"data":[{"attributes":{"name":"$name","artistName":"$artist","albumName":"Rec",
           "url":"https://music.apple.com/us/album/rec/123?i=9"}}]}}}"""

    private val record = """{"data":[{"attributes":{"name":"Rec","editorialVideo":{
        "motionDetailSquare":{"video":"https://v.test/square.m3u8"},
        "motionDetailTall":{"video":"https://v.test/tall.m3u8"}}}}]}"""

    @Test fun theTallClipOfTheSongsAlbum() {
        serve(song("Song", "Beyoncé & Jay"), record)
        assertEquals("https://v.test/tall.m3u8", AppleMusicArt.find("Song", "Beyonce, Jay", "Rec", "US"))
    }

    @Test fun anotherArtistOrAnotherSongIsRefused() {
        serve(song("Song", "Someone Else"), record)
        assertNull(AppleMusicArt.find("Song", "Beyonce", "Rec", "US"))
        serve(song("Different", "Beyonce"), record)
        assertNull(AppleMusicArt.find("Song", "Beyonce", null, "US"))
    }

    @Test fun titlesInOtherScriptsDoNotMatchEachOther() {
        serve(song("さくら", "A"), record)
        assertNull(AppleMusicArt.find("ひまわり", "A", null, "US"))
    }
}
