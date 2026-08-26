package dev.mhayden.autoclicker.service

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.mhayden.autoclicker.R

/**
 * The always-available way to stop a run.
 *
 * The floating bubble can end up under a dialog, off-screen, or made
 * untouchable to let a tap through; the notification cannot. It is posted for
 * the whole duration of every run.
 */
class RunNotifications(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    @SuppressLint("MissingPermission")
    fun showRunning() {
        ensureChannel()

        val stopIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_STOP,
            Intent(context, StopRunReceiver::class.java).setAction(StopRunReceiver.ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notification_running_title))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .addAction(0, context.getString(R.string.notification_stop), stopIntent)
            .build()

        // POST_NOTIFICATIONS may be denied. The run still stops from the bubble
        // and from the app, so a missing notification must not crash it.
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    fun clear() {
        runCatching { manager.cancel(NOTIFICATION_ID) }
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        context.getSystemService(NotificationManager::class.java)
            ?.createNotificationChannel(channel)
    }

    private companion object {
        const val CHANNEL_ID = "autoclicker_run"
        const val NOTIFICATION_ID = 1
        const val REQUEST_STOP = 1
    }
}
