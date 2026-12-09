package com.music.spotui.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.data.preferences.ReveraFont
import com.music.spotui.data.preferences.TypographyPref
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.navigation.isImmersive
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone

/**
 * Independent Header & Body font customization sheet with live preview.
 * Preserves custom Apple Music artist logos while letting users style headings and body text separately.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TypographySettingsSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val immersive = isImmersive()
    val ink = if (immersive) Immersive.Text else AppText
    val muted = if (immersive) Immersive.TextSecondary else AppMuted
    val accent = if (immersive) Immersive.Accent else AppAccent
    val cardBg = if (immersive) Immersive.Raised.copy(alpha = 0.85f) else tone(0xFF282828)

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Header Font, 1 = Body Font
    val headerFont = TypographyPref.headerFont
    val bodyFont = TypographyPref.bodyFont
    val activeChoice = if (selectedTab == 0) headerFont else bodyFont

    val serifSample = remember {
        FontFamily(
            Font(R.font.instrument_serif, FontWeight.Normal),
            Font(R.font.instrument_serif, FontWeight.Bold),
        )
    }

    fun previewFamily(font: ReveraFont): FontFamily = when (font) {
        ReveraFont.DEFAULT -> FontFamily.SansSerif
        ReveraFont.SYSTEM -> FontFamily.Default
        ReveraFont.APPLE_SERIF -> serifSample
        ReveraFont.CLEAN_SANS -> FontFamily.SansSerif
        ReveraFont.CLASSIC_SERIF -> FontFamily.Serif
        ReveraFont.MONOSPACE -> FontFamily.Monospace
    }

    LookSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = tone(0xFF1C1C1E),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.typo_title),
                        color = ink,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = stringResource(R.string.typo_subtitle),
                        color = muted,
                        fontSize = 12.sp,
                    )
                }
                Text(
                    text = stringResource(R.string.lyrics_sources_reset),
                    color = accent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { TypographyPref.reset(ctx) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            // Live side-by-side preview of Header + Body font
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(cardBg)
                    .border(0.75.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.typo_preview_album),
                    color = ink,
                    fontFamily = previewFamily(headerFont),
                    fontSize = 24.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.typo_preview_artist),
                    color = accent,
                    fontFamily = previewFamily(headerFont),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.typo_preview_body),
                    color = muted,
                    fontFamily = previewFamily(bodyFont),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }

            // Segmented Header / Body selector
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(cardBg)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    0 to R.string.typo_header_tab,
                    1 to R.string.typo_body_tab,
                ).forEach { (idx, labelRes) ->
                    val on = selectedTab == idx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) accent.copy(alpha = 0.22f) else Color.Transparent)
                            .clickable { selectedTab = idx }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            color = if (on) accent else ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            Text(
                text = stringResource(
                    if (selectedTab == 0) R.string.typo_header_scope else R.string.typo_body_scope,
                ),
                color = muted,
                fontSize = 12.sp,
            )

            // Font options with live typography samples
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg),
            ) {
                val options = listOf(
                    Triple(ReveraFont.DEFAULT, R.string.typo_font_default, R.string.typo_font_default_desc),
                    Triple(ReveraFont.SYSTEM, R.string.typo_font_system, R.string.typo_font_system_desc),
                    Triple(ReveraFont.APPLE_SERIF, R.string.typo_font_apple_serif, R.string.typo_font_apple_serif_desc),
                    Triple(ReveraFont.CLEAN_SANS, R.string.typo_font_clean_sans, R.string.typo_font_clean_sans_desc),
                    Triple(ReveraFont.CLASSIC_SERIF, R.string.typo_font_classic_serif, R.string.typo_font_classic_serif_desc),
                    Triple(ReveraFont.MONOSPACE, R.string.typo_font_mono, R.string.typo_font_mono_desc),
                )
                options.forEachIndexed { idx, (font, nameRes, descRes) ->
                    val selected = activeChoice == font
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (selectedTab == 0) TypographyPref.setHeader(ctx, font)
                                else TypographyPref.setBody(ctx, font)
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(nameRes),
                                color = if (selected) accent else ink,
                                fontFamily = previewFamily(font),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(descRes),
                                color = muted,
                                fontSize = 12.sp,
                            )
                        }
                        if (selected) {
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.Rounded.Check, null, tint = accent, modifier = Modifier.size(20.dp))
                        }
                    }
                    if (idx < options.lastIndex) {
                        Box(
                            Modifier
                                .padding(start = 16.dp)
                                .fillMaxWidth()
                                .height(0.5.dp)
                                .background(Color.White.copy(alpha = 0.08f)),
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}
