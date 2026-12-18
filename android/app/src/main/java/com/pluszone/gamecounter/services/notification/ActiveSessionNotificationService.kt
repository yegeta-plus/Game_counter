package com.pluszone.gamecounter.services.notification

import android.app.PendingIntent
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.pluszone.gamecounter.R
import com.pluszone.gamecounter.app.MainActivity
import com.pluszone.gamecounter.app.PlusZoneApplication
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class ActiveSessionNotificationService : LifecycleService() {

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensureCreated(this)
        startForeground(NOTIFICATION_ID, buildNotification(0, 0))

        val repo = (application as PlusZoneApplication).container.repository
        lifecycleScope.launch {
            repo.activeSessions.collectLatest { active ->
                val runningCount = active.count { it.session.status.name == "RUNNING" }
                val alarmCount = active.count { it.session.status.name == "ALARM_DUE" }
                val manager = getSystemService(android.app.NotificationManager::class.java)
                manager?.notify(NOTIFICATION_ID, buildNotification(runningCount, alarmCount))
            }
        }
    }

    private fun buildNotification(runningCount: Int, alarmCount: Int): android.app.Notification {
        val openPi = PendingIntent.getActivity(
            this,
            501,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = when {
            alarmCount > 0 -> "$alarmCount station(s) TIME'S UP • $runningCount running"
            runningCount > 0 -> "$runningCount active gaming session(s) running"
            else -> "Ready for gaming sessions"
        }
        return NotificationCompat.Builder(this, NotificationChannels.SESSION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_pluszone)
            .setContentTitle("PlusZone Game Counter")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openPi)
            .build()
    }

    companion object {
        const val NOTIFICATION_ID = 7002
    }
}
