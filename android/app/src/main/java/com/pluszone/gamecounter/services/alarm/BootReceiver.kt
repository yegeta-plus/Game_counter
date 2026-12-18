package com.pluszone.gamecounter.services.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.pluszone.gamecounter.app.PlusZoneApplication
import com.pluszone.gamecounter.core.domain.SessionStatus
import com.pluszone.gamecounter.core.session.SessionStateMachine
import com.pluszone.gamecounter.services.overlay.FloatingBubbleService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (
            action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        val pendingResult = goAsync()
        val app = context.applicationContext as PlusZoneApplication
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = app.container.repository
                val settings = repo.getSettingsOnce()
                val activeList = repo.database.sessionDao().getActiveSessionsOnce()
                val nowMs = System.currentTimeMillis()

                activeList.forEach { wrapper ->
                    val s = wrapper.session
                    if (s.status == SessionStatus.RUNNING && s.prepaidLimitSeconds > 0L) {
                        val liveElapsed = SessionStateMachine.computeLiveActiveSeconds(
                            s.accumulatedActiveSeconds, s.status, s.runningSinceEpochMs, nowMs
                        )
                        if (liveElapsed >= s.prepaidLimitSeconds && s.alarmTriggeredForLimitSeconds < s.prepaidLimitSeconds) {
                            val marked = repo.markSessionAlarmDue(s.id, nowMs)
                            if (marked != null) {
                                val alarmIntent = Intent(context, AlarmForegroundService::class.java).apply {
                                    this.action = AlarmForegroundService.ACTION_START_ALARM
                                    putExtra(AlarmForegroundService.EXTRA_SESSION_ID, marked.id)
                                    putExtra(AlarmForegroundService.EXTRA_STATION_NAME, marked.stationNameSnapshot)
                                    putExtra(AlarmForegroundService.EXTRA_ACTIVITY_NAME, marked.activityNameSnapshot)
                                    putExtra(AlarmForegroundService.EXTRA_SESSION_CODE, marked.sessionCode)
                                }
                                ContextCompat.startForegroundService(context, alarmIntent)
                            }
                        } else {
                            app.container.alarmScheduler.syncSessionAlarm(s)
                        }
                    }
                }

                if (settings.floatingBubbleEnabled && Settings.canDrawOverlays(context)) {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, FloatingBubbleService::class.java)
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
