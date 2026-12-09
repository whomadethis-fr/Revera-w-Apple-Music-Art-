package com.music.spotui.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R

/**
 * UI typeface: Manrope (SIL Open Font License 1.1, licenses/Manrope-OFL.txt), a free
 * geometric sans close to the official app's look. One variable font file, each weight
 * picked through its "wght" axis (200 to 800: the heaviest cut asks for 900 and gets 800).
 * It has Latin, Cyrillic and Greek glyphs. The Figtree it replaced had no Cyrillic, so Android
 * drew those letters with the system font and a Russian or Ukrainian interface jumped between
 * two typefaces (issue #62).
 */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun sans(weight: Int) = Font(
    R.font.app_sans,
    weight = FontWeight(weight),
    variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(
        androidx.compose.ui.text.font.FontVariation.weight(weight),
    ),
)

private val ownSans = FontFamily(sans(400), sans(500), sans(600), sans(700), sans(800), sans(900))
private val classicAppleSerif = FontFamily(
    Font(R.font.instrument_serif, FontWeight.Normal),
    Font(R.font.instrument_serif, FontWeight.Bold),
)

private fun resolveClassicFont(choice: com.music.spotui.data.preferences.ReveraFont): FontFamily = when (choice) {
    com.music.spotui.data.preferences.ReveraFont.DEFAULT -> ownSans
    com.music.spotui.data.preferences.ReveraFont.SYSTEM -> FontFamily.Default
    com.music.spotui.data.preferences.ReveraFont.APPLE_SERIF -> classicAppleSerif
    com.music.spotui.data.preferences.ReveraFont.CLEAN_SANS -> FontFamily.SansSerif
    com.music.spotui.data.preferences.ReveraFont.CLASSIC_SERIF -> FontFamily.Serif
    com.music.spotui.data.preferences.ReveraFont.MONOSPACE -> FontFamily.Monospace
}

/** The app's body font, read live from TypographyPref. */
val AppSans: FontFamily get() = resolveClassicFont(com.music.spotui.data.preferences.TypographyPref.bodyFont)
/** The app's header font, read live from TypographyPref. */
val AppHeaderFont: FontFamily get() = resolveClassicFont(com.music.spotui.data.preferences.TypographyPref.headerFont)

// Kept as an alias so existing references (Theme.kt etc.) don't break.
val Montserrat: FontFamily get() = AppSans

private fun typography(header: FontFamily, body: FontFamily): Typography {
    val base = TextStyle(fontFamily = body)
    val title = TextStyle(fontFamily = header, fontWeight = FontWeight.Bold)
    return Typography(
        displayLarge = title, displayMedium = title, displaySmall = title,
        headlineLarge = title, headlineMedium = title, headlineSmall = title,
        titleLarge = title,
        titleMedium = base.copy(fontWeight = FontWeight.Bold),
        titleSmall = base.copy(fontWeight = FontWeight.Bold),
        bodyLarge = base.copy(fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = base, bodySmall = base,
        labelLarge = base, labelMedium = base, labelSmall = base,
    )
}

@Volatile private var cachedPair: Triple<FontFamily, FontFamily, Typography>? = null
val Typography: Typography
    get() {
        val h = AppHeaderFont
        val b = AppSans
        return cachedPair?.takeIf { it.first === h && it.second === b }?.third
            ?: typography(h, b).also { cachedPair = Triple(h, b, it) }
    }
