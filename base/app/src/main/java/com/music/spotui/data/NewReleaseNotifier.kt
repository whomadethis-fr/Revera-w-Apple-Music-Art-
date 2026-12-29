/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data
import app.myspoti.host.android.AppLog

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.myspoti.api.WhatsNewContent
import app.myspoti.api.WhatsNewItem
import app.myspoti.engine.R
import app.myspoti.host.android.MyspotiRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Notifications when a followed artist releases music or a followed podcast publishes an episode:
 * Spotify's "What's New" feed is polled while the app runs, at most every [GAP_MS], and unseen
 * items are posted (up to [MAX_SHOWN] per check) on separate channels for music and podcasts.
 */
object NewReleaseNotifier {
    private const val PREFS = "new_releases"
    private const val KEY_ON = "on"
    private const val KEY_SEEN = "seen"
    private const val KEY_AT = "checked_at"
    private const val CHANNEL_RELEASES = "new_releases"
    private const val CHANNEL_EPISODES = "new_episodes"
    private const val GROUP = "app.myspoti.new_releases"
    private const val GAP_MS = 6 * 3_600_000L
    private const val MAX_SHOWN = 5
    private const val SEEN_KEPT = 300

    /** The notifications are wanted (a setting, on by default). */
    var on by mutableStateOf(true)
        private set

    fun setOn(context: Context, value: Boolean) {
        on = value
        context.getSharedPreferences(PREFS, 0).edit().putBoolean(KEY_ON, value).apply()
    }

    /** Started once with the app: waits for the session, then looks every hour whether a read is due. */
    fun start(context: Context) {
        val app = context.applicationContext
        on = app.getSharedPreferences(PREFS, 0).getBoolean(KEY_ON, true)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            MyspotiRuntime.api.ready.first { it }
            while (true) {
                if (on && signedIn(app)) runCatching { checkIfDue(app) }.onFailure { AppLog.d("new releases: not read (${it.javaClass.simpleName})") }
                delay(3_600_000L)
            }
        }
    }

    private fun signedIn(context: Context) = context.getSharedPreferences("myspoti_prefs", Context.MODE_PRIVATE).getBoolean("LoggedIn", false)

    private suspend fun checkIfDue(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, 0)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(KEY_AT, 0L) in 0 until GAP_MS) return
        val feed = MyspotiRuntime.api.home.whatsNewFeed(0, 30, WhatsNewContent.ALL).items
        val seen = prefs.getString(KEY_SEEN, null)?.split('\n')?.filter { it.isNotBlank() }
        val fresh = if (seen == null) emptyList() else feed.filter { it.uri !in seen }
        prefs.edit()
            .putString(KEY_SEEN, (feed.map { it.uri } + seen.orEmpty()).distinct().take(SEEN_KEPT).joinToString("\n"))
            .putLong(KEY_AT, now).apply()
        AppLog.d("new releases: ${feed.size} in the feed, ${fresh.size} new${if (seen == null) " (first read, nothing said)" else ""}")
        if (fresh.isNotEmpty()) show(context, fresh.take(MAX_SHOWN))
    }

    private fun show(context: Context, items: List<WhatsNewItem>) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_RELEASES) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_RELEASES, context.getString(R.string.notify_releases_channel), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        if (manager.getNotificationChannel(CHANNEL_EPISODES) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_EPISODES, "New episodes", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val compat = NotificationManagerCompat.from(context)
        items.forEach { item ->
            val ep = item.episode
            val alb = item.album
            val (channel, title, itemName, description, linkUri) = when {
                ep != null -> {
                    val id = ep.uri.substringAfterLast(':')
                    val showId = ep.show?.uri?.substringAfterLast(':')?.takeIf { it.isNotBlank() }
                    val url = if (showId != null) "https://open.spotify.com/show/$showId" else "https://open.spotify.com/episode/$id"
                    ReleaseParts(
                        channel = CHANNEL_EPISODES,
                        from = ep.show?.name?.takeIf { it.isNotBlank() } ?: ep.name,
                        name = ep.name,
                        description = ep.description?.trim()?.takeIf { it.isNotEmpty() },
                        url = url,
                    )
                }
                alb != null -> {
                    val id = alb.uri.substringAfterLast(':')
                    ReleaseParts(
                        channel = CHANNEL_RELEASES,
                        from = alb.artists.joinToString { it.name }.ifBlank { alb.name },
                        name = alb.name,
                        description = null,
                        url = "https://open.spotify.com/album/$id",
                    )
                }
                else -> return@forEach
            }
            val open = Intent(Intent.ACTION_VIEW, Uri.parse(linkUri)).setClassName(context, "app.myspoti.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val reqCode = item.uri.hashCode()
            val tap = PendingIntent.getActivity(context, reqCode, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val builder = NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.msp_ic_notification)
                .setContentTitle(title)
                .setContentText(itemName)
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setGroup(GROUP)
            if (description != null) {
                builder.setStyle(NotificationCompat.BigTextStyle().bigText("$itemName\n$description"))
            }
            runCatching { compat.notify(reqCode, builder.build()) }
        }
    }

    private data class ReleaseParts(
        val channel: String,
        val from: String,
        val name: String,
        val description: String?,
        val url: String,
    )
}
