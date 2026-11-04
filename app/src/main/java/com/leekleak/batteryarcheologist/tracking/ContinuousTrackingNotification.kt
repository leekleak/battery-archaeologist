package com.leekleak.batteryarcheologist.tracking

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.leekleak.batteryarcheologist.MainActivity
import com.leekleak.batteryarcheologist.R

/** Ongoing foreground notification for a continuous session. */
object ContinuousTrackingNotification {
    const val CHANNEL_ID = "continuous_tracking"
    const val NOTIFICATION_ID = 4101

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.tracking_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.tracking_notification_channel_description)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    fun build(context: Context, status: TrackingStatus): Notification {
        val stopIntent = PendingIntent.getService(
            context,
            1,
            Intent(context, ContinuousTrackingService::class.java)
                .setAction(ContinuousTrackingService.ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_tracking)
            .setContentTitle(context.getString(R.string.tracking_notification_title))
            .setContentText(textFor(context, status))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                0,
                context.getString(R.string.tracking_notification_stop),
                stopIntent,
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder.build()
    }

    fun update(context: Context, status: TrackingStatus) {
        runCatching {
            NotificationManagerCompat.from(context).notify(
                NOTIFICATION_ID,
                build(context, status),
            )
        }
    }

    private fun textFor(context: Context, status: TrackingStatus): String = when (status) {
        is TrackingStatus.Active -> {
            val last = status.lastSampleAt
            if (last == null) {
                context.getString(R.string.tracking_notification_waiting)
            } else {
                val resources = context.resources
                val samples = resources.getQuantityString(
                    R.plurals.tracking_sample_count,
                    status.sampleCount,
                    status.sampleCount,
                )
                val resets = resources.getQuantityString(
                    R.plurals.tracking_reset_count,
                    status.resetCount,
                    status.resetCount,
                )
                context.getString(
                    R.string.tracking_notification_active,
                    status.batteryLevel?.let { "$it%" }
                        ?: context.getString(R.string.label_unknown),
                    samples,
                    resets,
                )
            }
        }

        is TrackingStatus.Interrupted ->
            context.getString(R.string.tracking_notification_interrupted)

        is TrackingStatus.Starting ->
            context.getString(R.string.tracking_notification_starting)

        is TrackingStatus.Stopping ->
            context.getString(R.string.tracking_notification_stopping)

        is TrackingStatus.Failed -> status.message

        TrackingStatus.Idle -> context.getString(R.string.tracking_notification_idle)
    }
}
