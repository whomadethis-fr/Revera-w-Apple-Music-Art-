package com.music.spotui.ui.screens

import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RotateLeft
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import app.myspoti.engine.R
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.DevicesSheet
import com.music.spotui.ui.components.EpisodeOptionsSheet
import com.music.spotui.ui.components.PodcastSpeedSheet
import com.music.spotui.ui.components.QueueSheet
import com.music.spotui.ui.components.SleepTimerSheet
import com.music.spotui.ui.components.episodeClock
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.components.pullToDismiss
import com.music.spotui.ui.components.speedLabel
import com.music.spotui.ui.components.titleMarquee
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppBackground
import kotlinx.coroutines.launch

/** The show / book id carried by the played context, "" when there is none. */
internal fun episodeShowId(contextUri: String): String = when {
    contextUri.startsWith("spotify:show:") -> contextUri.removePrefix("spotify:show:")
    contextUri.startsWith("spotify:audiobook:") -> contextUri.removePrefix("spotify:audiobook:")
    else -> ""
}

/**
 * Opens the page of the show the playing episode [episodeUri] belongs to, with its episodes: the
 * context's when it was played from the show, else read from the episode itself (played from Home,
 * a search, a playlist: tapping the show's name did nothing then; reported).
 */
internal fun openEpisodeShow(navController: androidx.navigation.NavController, contextUri: String, episodeUri: String, showName: String) {
    val known = episodeShowId(contextUri)
    if (known.isNotBlank()) { navController.navigate(com.music.spotui.ui.navigation.showRoute(contextUri, showName)); return }
    if (!episodeUri.startsWith("spotify:episode:") && !episodeUri.startsWith("spotify:chapter:")) return
    kotlinx.coroutines.MainScope().launch {
        val show = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { app.myspoti.host.android.MyspotiRuntime.api.podcasts.episode(episodeUri).show }.getOrNull()
        } ?: return@launch
        if (show.uri.substringAfterLast(':').isBlank()) return@launch
        runCatching { navController.navigate(com.music.spotui.ui.navigation.showRoute(show.uri, show.name.ifBlank { showName })) }
    }
}
