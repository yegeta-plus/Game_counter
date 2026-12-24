package com.pluszone.gamecounter.services.alarm

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.pluszone.gamecounter.R
import com.pluszone.gamecounter.app.MainActivity
import com.pluszone.gamecounter.app.PlusZoneApplication
import com.pluszone.gamecounter.services.notification.NotificationChannels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AlarmForegroundService : Service() {

    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val activeAlarmSessions = linkedMapOf<String, String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        NotificationChannels.ensureCreated(this)

        when (intent?.action) {
            ACTION_STOP_ALARM -> {
                val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)
                if (sessionId != null) {
                    activeAlarmSessions.remove(sessionId)
                    val app = applicationContext as PlusZoneApplication
                    CoroutineScope(Dispatchers.IO).launch {
                        app.container.repository.stopAlarmKeepSession(sessionId, resumeImmediately = false)
                    }
                } else {
                    activeAlarmSessions.clear()
                }
                if (activeAlarmSessions.isEmpty()) {
                    isRunning = false
                    stopAlarmHardware()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    startForeground(NOTIFICATION_ID, buildAlarmNotification(
                        sessionId = activeAlarmSessions.keys.first(),
                        stationName = activeAlarmSessions.values.joinToString(", "),
                        activityName = "Prepaid time expired",
                        sessionCode = ""
                    ))
                }
            }

            ACTION_START_ALARM -> {
                val sessionId = intent.getStringExtra(EXTRA_SESSION_ID) ?: return START_NOT_STICKY
                val stationName = intent.getStringExtra(EXTRA_STATION_NAME) ?: "Station"
                val activityName = intent.getStringExtra(EXTRA_ACTIVITY_NAME) ?: "Session"
                val sessionCode = intent.getStringExtra(EXTRA_SESSION_CODE) ?: ""

                activeAlarmSessions[sessionId] = stationName
                isRunning = true
                val notification = buildAlarmNotification(
                    sessionId = sessionId,
                    stationName = activeAlarmSessions.values.joinToString(", "),
                    activityName = activityName,
                    sessionCode = sessionCode
                )
                startForeground(NOTIFICATION_ID, notification)
                startAlarmHardware()
            }
        }
        return START_STICKY
    }

    private fun startAlarmHardware() {
        if (wakeLock?.isHeld != true) {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PlusZone:AlarmServiceLock")?.apply {
                acquire(10 * 60 * 1000L)
            }
        }

        if (mediaPlayer == null) {
            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

            if (alarmUri != null) {
                try {
                    mediaPlayer = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        setDataSource(applicationContext, alarmUri)
                        isLooping = true
                        prepare()
                        start()
                    }
                } catch (_: Exception) {
                    mediaPlayer = null
                }
            }
        }

        if (vibrator == null) {
            vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as? Vibrator
            }
            val pattern = longArrayOf(0, 700, 350, 700, 500)
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
        }
    }

    private fun stopAlarmHardware() {
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {}
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null

        vibrator?.cancel()
        vibrator = null

        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        wakeLock = null
    }

    private fun buildAlarmNotification(
        sessionId: String,
        stationName: String,
        activityName: String,
        sessionCode: String
    ): Notification {
        val fullScreenIntent = Intent(this, FullScreenAlarmActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_SESSION_ID, sessionId)
            putExtra(EXTRA_STATION_NAME, stationName)
            putExtra(EXTRA_ACTIVITY_NAME, activityName)
            putExtra(EXTRA_SESSION_CODE, sessionCode)
        }
        val fullScreenPi = PendingIntent.getActivity(
            this,
            901,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openAppPi = PendingIntent.getActivity(
            this,
            902,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, AlarmForegroundService::class.java).apply {
            action = ACTION_STOP_ALARM
            putExtra(EXTRA_SESSION_ID, sessionId)
        }
        val stopPi = PendingIntent.getService(
            this,
            903,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, NotificationChannels.ALARM_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pluszone)
            .setContentTitle("TIME'S UP — $stationName")
            .setContentText("$activityName prepaid time has expired. Tap to manage or stop alarm.")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setDefaults(NotificationCompat.DEFAULT_LIGHTS)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(openAppPi)
            .setFullScreenIntent(fullScreenPi, true)
            .addAction(0, getString(R.string.stop_alarm), stopPi)
            .build()
    }

    override fun onDestroy() {
        isRunning = false
        stopAlarmHardware()
        super.onDestroy()
    }

    companion object {
        @Volatile
        var isRunning: Boolean = false

        const val ACTION_START_ALARM = "com.pluszone.gamecounter.START_ALARM"
        const val ACTION_STOP_ALARM = "com.pluszone.gamecounter.STOP_ALARM"
        const val EXTRA_SESSION_ID = "extra_session_id"
        const val EXTRA_STATION_NAME = "extra_station_name"
        const val EXTRA_ACTIVITY_NAME = "extra_activity_name"
        const val EXTRA_SESSION_CODE = "extra_session_code"
        const val NOTIFICATION_ID = 7001
    }
}
