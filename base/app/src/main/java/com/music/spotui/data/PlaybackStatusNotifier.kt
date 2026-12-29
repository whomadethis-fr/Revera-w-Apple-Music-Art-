package com.music.spotui.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.myspoti.MainActivity
import app.myspoti.engine.R

/**
 * Quiet, once-per-incident notifications on a dedicated [CHANNEL] when playback falls back to the
 * standard player or switches to offline downloaded tracks.
 */
object PlaybackStatusNotifier {
    private const val CHANNEL = "playback_status"
    private const val ID_FALLBACK = 0x50425301
    private const val ID_OFFLINE = 0x50425302

    @Volatile private var fallbackNotified = false
    @Volatile private var offlineNotified = false

    fun resetFallback() {
        fallbackNotified = false
    }

    fun resetOffline() {
        offlineNotified = false
    }

    fun notifyFallbackOnce(context: Context) {
        if (fallbackNotified) return
        fallbackNotified = true
        postQuiet(
            context = context,
            id = ID_FALLBACK,
            title = "Switched to standard player",
            text = "Soloist was unavailable, so playback fell back to the standard player.",
            openRoute = null,
        )
    }

    fun notifyOfflineOnce(context: Context) {
        if (offlineNotified) return
        offlineNotified = true
        postQuiet(
            context = context,
            id = ID_OFFLINE,
            title = "Offline",
            text = "Playing downloaded songs available offline.",
            openRoute = com.music.spotui.ui.navigation.Routes.Downloads.route,
        )
    }

    private fun postQuiet(context: Context, id: Int, title: String, text: String, openRoute: String?) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Playback status", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                },
            )
        }
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply { if (openRoute != null) putExtra("open_route", openRoute) }
        val tap = PendingIntent.getActivity(
            context,
            id,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.msp_ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(tap)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(id, n) }
    }
}
