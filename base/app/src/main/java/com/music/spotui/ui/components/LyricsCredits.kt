package com.music.spotui.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.data.entity.LyricsCredit

/** Who made and who uploaded a community sync, each linked to their page (Spicy Lyrics' terms). */
@Composable
fun LyricsCreditLines(credits: List<LyricsCredit>, color: Color, modifier: Modifier = Modifier) {
    if (credits.isEmpty()) return
    val links = LocalUriHandler.current
    Column(modifier) {
        credits.forEach { c ->
            val label = if (c.role == LyricsCredit.Role.MAKER) R.string.lyrics_credit_maker else R.string.lyrics_credit_uploader
            val url = c.url
            Text(
                stringResource(label, c.name),
                color = color,
                fontSize = 12.sp,
                textDecoration = if (url != null) TextDecoration.Underline else null,
                modifier = Modifier
                    .then(if (url != null) Modifier.clickable { runCatching { links.openUri(url) } } else Modifier)
                    .padding(vertical = 4.dp),
            )
        }
    }
}
