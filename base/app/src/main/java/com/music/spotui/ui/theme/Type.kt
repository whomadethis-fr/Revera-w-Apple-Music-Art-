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

private val ownSans = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)
private val ownDisplay = FontFamily(
    Font(R.font.inter_display_semibold, FontWeight.Normal),
    Font(R.font.inter_display_semibold, FontWeight.Medium),
    Font(R.font.inter_display_semibold, FontWeight.SemiBold),
    Font(R.font.inter_display_bold, FontWeight.Bold),
    Font(R.font.inter_display_bold, FontWeight.ExtraBold),
)
private val classicAppleSerif = FontFamily(
    Font(R.font.instrument_serif, FontWeight.Normal),
    Font(R.font.instrument_serif, FontWeight.Bold),
)

private fun resolveClassicFont(choice: com.music.spotui.data.preferences.ReveraFont, defaultFamily: FontFamily): FontFamily = when (choice) {
    com.music.spotui.data.preferences.ReveraFont.DEFAULT -> defaultFamily
    com.music.spotui.data.preferences.ReveraFont.SYSTEM -> FontFamily.Default
    com.music.spotui.data.preferences.ReveraFont.APPLE_SERIF -> classicAppleSerif
    com.music.spotui.data.preferences.ReveraFont.CLEAN_SANS -> FontFamily.SansSerif
    com.music.spotui.data.preferences.ReveraFont.CLASSIC_SERIF -> FontFamily.Serif
    com.music.spotui.data.preferences.ReveraFont.MONOSPACE -> FontFamily.Monospace
}

/** The app's body font, read live from TypographyPref. */
val AppSans: FontFamily get() = resolveClassicFont(com.music.spotui.data.preferences.TypographyPref.bodyFont, ownSans)
/** The app's header font, read live from TypographyPref. */
val AppHeaderFont: FontFamily get() = resolveClassicFont(com.music.spotui.data.preferences.TypographyPref.headerFont, ownDisplay)

// Kept as an alias so existing references (Theme.kt etc.) don't break.
val Montserrat: FontFamily get() = AppSans

private fun typography(header: FontFamily, body: FontFamily): Typography {
    val base = TextStyle(fontFamily = body, fontSize = 16.sp, lineHeight = 21.sp)
    val caption = TextStyle(fontFamily = body, fontSize = 13.sp, lineHeight = 17.sp)
    val title = TextStyle(fontFamily = header, fontWeight = FontWeight.Bold)
    return Typography(
        displayLarge = title.copy(fontSize = 34.sp, lineHeight = 40.sp),
        displayMedium = title.copy(fontSize = 28.sp, lineHeight = 34.sp),
        displaySmall = title.copy(fontSize = 24.sp, lineHeight = 30.sp),
        headlineLarge = title.copy(fontSize = 34.sp, lineHeight = 40.sp),
        headlineMedium = title.copy(fontSize = 22.sp, lineHeight = 28.sp),
        headlineSmall = title.copy(fontSize = 20.sp, lineHeight = 25.sp),
        titleLarge = title.copy(fontSize = 22.sp, lineHeight = 28.sp),
        titleMedium = base.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
        titleSmall = caption.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = base,
        bodyMedium = base.copy(fontSize = 15.sp, lineHeight = 20.sp),
        bodySmall = caption,
        labelLarge = base.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
        labelMedium = caption.copy(fontWeight = FontWeight.Medium),
        labelSmall = caption.copy(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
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
