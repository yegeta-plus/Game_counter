package com.pluszone.gamecounter.services.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.pluszone.gamecounter.app.PlusZoneApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sessionId = intent.getStringExtra(AlarmForegroundService.EXTRA_SESSION_ID) ?: return
        val stationName = intent.getStringExtra(AlarmForegroundService.EXTRA_STATION_NAME) ?: "Station"

        val pm = context.getSystemService(PowerManager::class.java)
        val wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PlusZone:AlarmReceiverLock")
        wakeLock?.acquire(15_000L)

        val pendingResult = goAsync()
        val app = context.applicationContext as PlusZoneApplication
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val marked = app.container.repository.markSessionAlarmDue(sessionId)
                if (marked != null) {
                    val serviceIntent = Intent(context, AlarmForegroundService::class.java).apply {
                        action = AlarmForegroundService.ACTION_START_ALARM
                        putExtra(AlarmForegroundService.EXTRA_SESSION_ID, marked.id)
                        putExtra(AlarmForegroundService.EXTRA_STATION_NAME, marked.stationNameSnapshot)
                        putExtra(AlarmForegroundService.EXTRA_ACTIVITY_NAME, marked.activityNameSnapshot)
                        putExtra(AlarmForegroundService.EXTRA_SESSION_CODE, marked.sessionCode)
                    }
                    ContextCompat.startForegroundService(context, serviceIntent)
                }
            } finally {
                if (wakeLock?.isHeld == true) {
                    wakeLock.release()
                }
                pendingResult.finish()
            }
        }
    }
}
