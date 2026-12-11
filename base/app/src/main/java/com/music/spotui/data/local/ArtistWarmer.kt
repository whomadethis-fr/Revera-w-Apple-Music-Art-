package com.music.spotui.data.local

import android.content.Context
import com.music.spotui.data.DataSaver
import com.music.spotui.data.api.Response
import com.music.spotui.di.Graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Loads the pages of the artists this user opens most ([ArtistAffinity]) a little after the app
 * starts, so they open from memory: text, tracks and the header picture are already there. Only on
 * a connection that does not cost data, never with the data saver on, a few at a time and slowly,
 * and the page's discography is left to when the page is opened.
 */
object ArtistWarmer {
    private const val START_DELAY_MS = 12_000L
    private const val GAP_MS = 600L
    private const val COUNT = 8
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var started = false

    fun scheduleAfterLaunch(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch {
            delay(START_DELAY_MS)
            runCatching { warmTop(app) }
        }
    }

    private suspend fun warmTop(app: Context) {
        if (DataSaver.enabled || DataSaver.metered) return
        for (a in ArtistAffinity.top(COUNT)) {
            if (DataSaver.enabled || DataSaver.metered) return
            var model: com.music.spotui.data.entity.ArtistOverviewModel? = null
            runCatching {
                Graph.repository.provideArtistOverview(a.name, a.id, warmOnly = true).collect { r ->
                    if (r is Response.Success) model = r.data
                }
            }
            model?.let { m ->
                listOf(m.headerImage, m.avatarImage).filter { it.isNotBlank() }.forEach { url ->
                    runCatching { com.bumptech.glide.Glide.with(app).load(url).preload() }
                }
            }
            delay(GAP_MS)
        }
    }
}
