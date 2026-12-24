package com.pluszone.gamecounter.services.alarm

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pluszone.gamecounter.app.MainActivity
import com.pluszone.gamecounter.app.PlusZoneApplication
import com.pluszone.gamecounter.core.billing.BillingEngine
import com.pluszone.gamecounter.core.domain.BillingMode
import com.pluszone.gamecounter.data.database.SettingsEntity
import com.pluszone.gamecounter.data.repository.OverlayVisibilityState
import kotlinx.coroutines.launch

class FullScreenAlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep the screen on across all API levels while the lock-screen alarm is visible.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        val sessionId = intent.getStringExtra(AlarmForegroundService.EXTRA_SESSION_ID).orEmpty()
        val fallbackStationName = intent.getStringExtra(AlarmForegroundService.EXTRA_STATION_NAME) ?: "Station"
        val fallbackActivityName = intent.getStringExtra(AlarmForegroundService.EXTRA_ACTIVITY_NAME) ?: "Prepaid Session"
        val fallbackSessionCode = intent.getStringExtra(AlarmForegroundService.EXTRA_SESSION_CODE).orEmpty()
        val repo = (application as PlusZoneApplication).container.repository

        setContent {
            val scope = rememberCoroutineScope()
            val activeSessions by repo.activeSessions.collectAsState(initial = emptyList())
            val settings by repo.settings.collectAsState(initial = SettingsEntity())
            val liveSession = activeSessions.firstOrNull { it.session.id == sessionId }?.session

            val stationName = liveSession?.stationNameSnapshot ?: fallbackStationName
            val activityName = liveSession?.activityNameSnapshot ?: fallbackActivityName
            val sessionCode = liveSession?.sessionCode ?: fallbackSessionCode
            val supportsTimedExtend = liveSession != null &&
                liveSession.allowedBillingMode != BillingMode.GAME &&
                liveSession.snapshotTimedPriceEtb > 0.0
            val extendAmount = liveSession?.snapshotTimedPriceEtb ?: 0.0
            val extendMinutes = liveSession?.snapshotIntervalMinutes ?: settings.timedIntervalMinutes
            val currency = settings.currency.ifBlank { "ETB" }

            val extendLabel = when {
                supportsTimedExtend ->
                    "EXTEND +${BillingEngine.formatEtb(extendAmount, currency)} (+${extendMinutes}m) & OPEN"
                liveSession != null -> "EXTEND +5m ALERT & OPEN"
                else -> "OPEN COUNTER"
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFFD9433B))
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.NotificationsActive,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(72.dp)
                    )
                    Text(
                        text = "TIME'S UP!",
                        color = Color.White,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "$stationName • $activityName",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    if (sessionCode.isNotBlank()) {
                        Text(
                            text = "Session $sessionCode",
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 15.sp
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                if (sessionId.isNotBlank()) {
                                    repo.stopAlarmKeepSession(sessionId, resumeImmediately = false)
                                } else if (AlarmForegroundService.isRunning) {
                                    runCatching {
                                        startService(
                                            Intent(this@FullScreenAlarmActivity, AlarmForegroundService::class.java).apply {
                                                action = AlarmForegroundService.ACTION_STOP_ALARM
                                            }
                                        )
                                    }
                                }
                                finish()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color(0xFFD9433B)
                        )
                    ) {
                        Icon(Icons.Default.AlarmOff, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("STOP ALARM (KEEP SESSION)", fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                if (liveSession != null) {
                                    if (supportsTimedExtend) {
                                        repo.addPrepaidDeposit(sessionId, extendAmount)
                                    } else {
                                        val baseMin = ((liveSession.prepaidLimitSeconds + 59L) / 60L).toInt()
                                        repo.setAlertAtMinutes(sessionId, baseMin + 5)
                                    }
                                }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    getSystemService(KeyguardManager::class.java)
                                        ?.requestDismissKeyguard(this@FullScreenAlarmActivity, null)
                                }
                                startActivity(
                                    Intent(this@FullScreenAlarmActivity, MainActivity::class.java).apply {
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                                    }
                                )
                                finish()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.85f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                    ) {
                        Text(extendLabel, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        OverlayVisibilityState.setAlarmUiVisible(true)
    }

    override fun onStop() {
        OverlayVisibilityState.setAlarmUiVisible(false)
        super.onStop()
    }
}
