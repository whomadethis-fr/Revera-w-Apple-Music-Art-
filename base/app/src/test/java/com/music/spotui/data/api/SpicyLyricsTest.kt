package com.music.spotui.data.api

import com.music.spotui.data.entity.LyricsCredit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpicyLyricsTest {
    @Test fun onlyPublishableKeys() {
        assertTrue(SpicyLyrics.usableKey("sl_pk_abc"))
        assertFalse(SpicyLyrics.usableKey("sl_sk_abc"))
        assertFalse(SpicyLyrics.usableKey("sl_pk_"))
        assertFalse(SpicyLyrics.usableKey(""))
    }

    @Test fun onlySpotifyIds() {
        assertTrue(SpicyLyrics.url("4uLU6hMCjMI75M1A2tKUQC") != null)
        assertNull(SpicyLyrics.url(""))
        assertNull(SpicyLyrics.url("dQw4w9WgXcQ"))
    }

    @Test fun syllablesBackingDuetAndCredits() {
        val l = SpicyLyrics.parse(JSONObject("""{"Body":{"Type":"Syllable","source":"spicy_lyrics",
            "UploadAttribution":{"Maker":{"username":"mia","url":"https://x.test/mia"},"Uploader":{"username":"uli"}},
            "Content":[{"Lead":{"StartTime":1.0,"Syllables":[
                {"Text":"Hel","StartTime":1.0,"EndTime":1.2,"IsPartOfWord":true},
                {"Text":"lo","StartTime":1.2,"EndTime":1.5,"IsPartOfWord":false},
                {"Text":"you","StartTime":1.6,"EndTime":2.0,"IsPartOfWord":false}]},
              "Background":[{"Syllables":[{"Text":"(oh)","StartTime":2.0,"EndTime":2.2}]}]},
             {"OppositeAligned":true,"Lead":{"Syllables":[{"Text":"Hi","StartTime":3.0,"EndTime":3.5}]}}]}}"""))!!
        assertEquals("Hello you", l.lines[0].text)
        assertEquals(listOf("Hel", "lo ", "you"), l.lines[0].words!!.map { it.text })
        assertEquals("oh", l.lines[0].background)
        assertEquals(1, l.lines[0].voice)
        assertEquals(2, l.lines[1].voice)
        assertEquals(3000L, l.lines[1].timeMs)
        assertTrue(l.wordSynced)
        assertEquals(listOf(LyricsCredit.Role.MAKER, LyricsCredit.Role.UPLOADER), l.credits.map { it.role })
        assertNull(l.credits[1].url)
        assertTrue(SpicyLyrics.isFrom(l))
    }

    @Test fun lineAndStaticAndNothing() {
        val line = SpicyLyrics.parse(JSONObject("""{"Body":{"Type":"Line","source":"apple_music","Content":[{"Text":"a","StartTime":2.5}]}}"""))!!
        assertEquals(2500L, line.lines[0].timeMs)
        assertTrue(line.credits.isEmpty())
        val plain = SpicyLyrics.parse(JSONObject("""{"Body":{"Type":"Static","Lines":[{"Text":"a"}]}}"""))!!
        assertFalse(plain.synced)
        assertNull(SpicyLyrics.parse(JSONObject("""{"Body":{"error":"not_found"}}""")))
    }
}
