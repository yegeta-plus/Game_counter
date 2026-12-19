package com.pluszone.gamecounter.services.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.pluszone.gamecounter.app.MainActivity
import com.pluszone.gamecounter.core.domain.SessionStatus
import com.pluszone.gamecounter.core.session.SessionStateMachine
import com.pluszone.gamecounter.data.database.SessionEntity
import com.pluszone.gamecounter.data.repository.AlarmSyncHook

class SessionAlarmScheduler(private val context: Context) : AlarmSyncHook {

    private val alarmManager: AlarmManager?
        get() = context.getSystemService(AlarmManager::class.java)

    override suspend fun syncSessionAlarm(session: SessionEntity) {
        if (session.prepaidLimitSeconds <= 0L || session.status != SessionStatus.RUNNING) {
            cancelSessionAlarm(session.id)
            return
        }
        val nowMs = System.currentTimeMillis()
        val liveElapsed = SessionStateMachine.computeLiveActiveSeconds(
            session.accumulatedActiveSeconds,
            session.status,
            session.runningSinceEpochMs,
            nowMs
        )
        val remainingSeconds = (session.prepaidLimitSeconds - liveElapsed).coerceAtLeast(0L)
        if (remainingSeconds == 0L) {
            if (session.alarmTriggeredForLimitSeconds < session.prepaidLimitSeconds) {
                triggerImmediateAlarmBroadcast(session.id, session.stationNameSnapshot)
            }
            return
        }

        val triggerAtMs = nowMs + (remainingSeconds * 1000L)
        scheduleExactOrFallback(session.id, session.stationNameSnapshot, triggerAtMs)
    }

    override suspend fun cancelSessionAlarm(sessionId: String) {
        val pi = buildAlarmPendingIntent(sessionId, "", PendingIntent.FLAG_NO_CREATE)
        if (pi != null) {
            alarmManager?.cancel(pi)
            pi.cancel()
        }
    }

    override suspend fun stopRingingForSession(sessionId: String) {
        if (!AlarmForegroundService.isRunning) return
        val intent = Intent(context, AlarmForegroundService::class.java).apply {
            action = AlarmForegroundService.ACTION_STOP_ALARM
            putExtra(AlarmForegroundService.EXTRA_SESSION_ID, sessionId)
        }
        runCatching { context.startService(intent) }
    }

    fun scheduleExactOrFallback(sessionId: String, stationName: String, triggerAtMs: Long) {
        val manager = alarmManager ?: return
        val operation = buildAlarmPendingIntent(sessionId, stationName, PendingIntent.FLAG_UPDATE_CURRENT)!!

        val canUseExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            manager.canScheduleExactAlarms()
        } else true

        if (canUseExact) {
            val showIntent = PendingIntent.getActivity(
                context,
                sessionId.hashCode(),
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            try {
                manager.setAlarmClock(
                    AlarmManager.AlarmClockInfo(triggerAtMs, showIntent),
                    operation
                )
            } catch (_: SecurityException) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, operation)
            }
        } else {
            // Legitimate fallback when exact alarm permission is revoked by user
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, operation)
        }
    }

    private fun triggerImmediateAlarmBroadcast(sessionId: String, stationName: String) {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra(AlarmForegroundService.EXTRA_SESSION_ID, sessionId)
            putExtra(AlarmForegroundService.EXTRA_STATION_NAME, stationName)
        }
        context.sendBroadcast(intent)
    }

    private fun buildAlarmPendingIntent(
        sessionId: String,
        stationName: String,
        flags: Int
    ): PendingIntent? {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = "com.pluszone.gamecounter.ACTION_PREPAID_ALARM"
            putExtra(AlarmForegroundService.EXTRA_SESSION_ID, sessionId)
            putExtra(AlarmForegroundService.EXTRA_STATION_NAME, stationName)
        }
        return PendingIntent.getBroadcast(
            context,
            sessionId.hashCode(),
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
