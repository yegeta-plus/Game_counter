package com.pluszone.gamecounter.services.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build

object NotificationChannels {
    const val ALARM_CHANNEL_ID = "pluszone_alarm_channel"
    const val SESSION_CHANNEL_ID = "pluszone_session_channel"

    fun ensureCreated(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val alarmSoundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

        val alarmChannel = NotificationChannel(
            ALARM_CHANNEL_ID,
            "Time's Up Alarms",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Urgent prepaid session expiry alarms"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 600, 300, 600)
            setBypassDnd(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            setSound(
                alarmSoundUri,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }

        val sessionChannel = NotificationChannel(
            SESSION_CHANNEL_ID,
            "Active Gaming Sessions",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Ongoing station timers and floating overlay service"
            setShowBadge(false)
        }

        manager.createNotificationChannel(alarmChannel)
        manager.createNotificationChannel(sessionChannel)
    }
}
