package com.tock

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

class TimerAlarmReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_TIMER_COMPLETE = "com.tock.action.TIMER_COMPLETE"
        const val ACTION_ALARM_TRIGGER = "com.tock.action.ALARM_TRIGGER"
        private const val CHANNEL_ID = "tock_alerts"
        private const val NOTIFICATION_ID_TIMER = 1001
        private const val NOTIFICATION_ID_ALARM = 1002
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_TIMER_COMPLETE -> {
                TimerAlarmRepository.markTimerCompleted(context)
                TockAudioPlayer.playHourChime(context)
                postNotification(
                    context = context,
                    notificationId = NOTIFICATION_ID_TIMER,
                    title = "Timer Complete",
                    text = "Your Tock timer has finished."
                )
            }
            ACTION_ALARM_TRIGGER -> {
                TimerAlarmRepository.onAlarmTriggered(context)
                TockAudioPlayer.playHourChime(context)
                postNotification(
                    context = context,
                    notificationId = NOTIFICATION_ID_ALARM,
                    title = "Alarm",
                    text = "Tock alarm is ringing."
                )
            }
        }
    }

    private fun postNotification(
        context: Context,
        notificationId: Int,
        title: String,
        text: String
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Timers & Alarms",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alerts when a Tock timer or alarm finishes"
            enableVibration(true)
        }
        nm.createNotificationChannel(channel)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            notificationId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        NotificationManagerCompat.from(context).notify(notificationId, notification)
    }
}
