package com.pluszone.gamecounter.services.alarm

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.*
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
import kotlinx.coroutines.launch

class FullScreenAlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }

        val sessionId = intent.getStringExtra(AlarmForegroundService.EXTRA_SESSION_ID).orEmpty()
        val stationName = intent.getStringExtra(AlarmForegroundService.EXTRA_STATION_NAME) ?: "Station"
        val activityName = intent.getStringExtra(AlarmForegroundService.EXTRA_ACTIVITY_NAME) ?: "Prepaid Session"
        val sessionCode = intent.getStringExtra(AlarmForegroundService.EXTRA_SESSION_CODE).orEmpty()
        val repo = (application as PlusZoneApplication).container.repository

        setContent {
            val scope = rememberCoroutineScope()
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
                                        startService(Intent(this@FullScreenAlarmActivity, AlarmForegroundService::class.java).apply {
                                            action = AlarmForegroundService.ACTION_STOP_ALARM
                                        })
                                    }
                                }
                                finish()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFFD9433B))
                    ) {
                        Icon(Icons.Default.AlarmOff, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("STOP ALARM (KEEP SESSION)", fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                if (sessionId.isNotBlank()) {
                                    repo.addPrepaidDeposit(sessionId, 20.0)
                                }
                                startActivity(Intent(this@FullScreenAlarmActivity, MainActivity::class.java).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                                })
                                finish()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                    ) {
                        Text("EXTEND +20 ETB & OPEN COUNTER", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
