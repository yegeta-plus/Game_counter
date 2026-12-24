package com.pluszone.gamecounter.services.overlay

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.pluszone.gamecounter.R
import com.pluszone.gamecounter.app.MainActivity
import com.pluszone.gamecounter.app.PlusZoneApplication
import com.pluszone.gamecounter.core.billing.BillingEngine
import com.pluszone.gamecounter.core.domain.ActiveBillingMode
import com.pluszone.gamecounter.core.domain.BillingMode
import com.pluszone.gamecounter.core.domain.SessionStatus
import com.pluszone.gamecounter.core.session.SessionStateMachine
import com.pluszone.gamecounter.data.database.ActivityEntity
import com.pluszone.gamecounter.data.database.SessionEntity
import com.pluszone.gamecounter.data.database.StationEntity
import com.pluszone.gamecounter.data.repository.OverlayVisibilityState
import com.pluszone.gamecounter.services.notification.NotificationChannels
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

class FloatingBubbleService : LifecycleService(), SavedStateRegistryOwner, ViewModelStoreOwner {

    private lateinit var windowManager: WindowManager
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedStateRegistryController.savedStateRegistry
    override val viewModelStore: ViewModelStore = ViewModelStore()

    private var dismissView: ComposeView? = null
    private var bubbleView: ComposeView? = null
    private var panelView: ComposeView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var holdJob: Job? = null

    private var isExpanded = mutableStateOf(false)
    private var isDraggingBubble = mutableStateOf(false)
    private var isOverDismissTarget = mutableStateOf(false)
    private var isMainUiVisible = true
    private var isAlarmUiVisible = false
    private var isBubbleEnabled = true

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(Bundle())
        NotificationChannels.ensureCreated(this)
        startForeground(NOTIFICATION_ID, buildForegroundNotification())
        windowManager = getSystemService(WindowManager::class.java)

        val app = application as PlusZoneApplication
        val repo = app.container.repository
        val prefs = app.container.preferencesStore

        lifecycleScope.launch {
            combine(
                prefs.overlayPreferences,
                OverlayVisibilityState.mainUiVisible,
                OverlayVisibilityState.alarmUiVisible,
                repo.settings
            ) { overlayPref, mainVisible, alarmVisible, settings ->
                arrayOf(overlayPref, mainVisible, alarmVisible, settings.floatingBubbleEnabled)
            }.collect { values ->
                val overlayPref = values[0] as com.pluszone.gamecounter.data.repository.OverlayPreferences
                val mainVisible = values[1] as Boolean
                val alarmVisible = values[2] as Boolean
                val bubbleEnabled = values[3] as Boolean

                isMainUiVisible = mainVisible
                isAlarmUiVisible = alarmVisible
                isBubbleEnabled = bubbleEnabled
                isExpanded.value = overlayPref.isExpanded

                if (!Settings.canDrawOverlays(this@FloatingBubbleService) || !bubbleEnabled) {
                    hideAllOverlays()
                    if (!bubbleEnabled) stopSelf()
                } else {
                    ensureOverlaysAttached(overlayPref.bubbleX, overlayPref.bubbleY)
                    updateOverlayVisibility()
                }
            }
        }
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun ensureOverlaysAttached(initialX: Int, initialY: Int) {
        val app = application as PlusZoneApplication
        val repo = app.container.repository
        val prefs = app.container.preferencesStore

        val density = resources.displayMetrics.density
        val dismissBottomMarginPx = (48f * density).toInt()
        val dismissRadiusPx = 66f * density
        val dismissHitRadiusPx = 96f * density

        // Attach dismiss target BEFORE bubble so the bubble renders on top while dragging over it.
        if (dismissView == null) {
            val dismissLp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = dismissBottomMarginPx
            }

            val view = ComposeView(this).apply {
                visibility = View.GONE
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setViewTreeLifecycleOwner(this@FloatingBubbleService)
                setViewTreeViewModelStoreOwner(this@FloatingBubbleService)
                setViewTreeSavedStateRegistryOwner(this@FloatingBubbleService)
                setContent {
                    DismissTargetUi(isHovered = isOverDismissTarget.value)
                }
            }
            dismissView = view
            runCatching { windowManager.addView(view, dismissLp) }
        }

        if (bubbleView == null) {
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = initialX
                y = initialY
            }
            bubbleParams = lp

            var downRawX = 0f
            var downRawY = 0f
            var startX = 0
            var startY = 0
            var moved = false
            var pointerDown = false

            val view = ComposeView(this).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setViewTreeLifecycleOwner(this@FloatingBubbleService)
                setViewTreeViewModelStoreOwner(this@FloatingBubbleService)
                setViewTreeSavedStateRegistryOwner(this@FloatingBubbleService)

                setOnTouchListener { _, event ->
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            downRawX = event.rawX
                            downRawY = event.rawY
                            startX = lp.x
                            startY = lp.y
                            moved = false
                            pointerDown = true
                            isOverDismissTarget.value = false
                            holdJob?.cancel()
                            holdJob = lifecycleScope.launch {
                                delay(220L)
                                if (pointerDown && !isExpanded.value) {
                                    isDraggingBubble.value = true
                                    updateOverlayVisibility()
                                }
                            }
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (event.rawX - downRawX).toInt()
                            val dy = (event.rawY - downRawY).toInt()
                            if (abs(dx) > 8 || abs(dy) > 8) {
                                moved = true
                                if (!isDraggingBubble.value) {
                                    isDraggingBubble.value = true
                                    updateOverlayVisibility()
                                }
                            }

                            val (screenW, screenH) = screenSizePx()
                            val maxX = (screenW - width).coerceAtLeast(0)
                            val maxY = (screenH - height).coerceAtLeast(40)
                            lp.x = (startX + dx).coerceIn(0, maxX)
                            lp.y = (startY + dy).coerceIn(40, maxY)
                            runCatching { windowManager.updateViewLayout(this, lp) }

                            if (isDraggingBubble.value) {
                                val targetCenterX = screenW / 2f
                                val targetCenterY = screenH - dismissBottomMarginPx - dismissRadiusPx
                                val dist = hypot(event.rawX - targetCenterX, event.rawY - targetCenterY)
                                val inBottomCloseZone =
                                    event.rawY >= screenH - 180f * density && abs(event.rawX - targetCenterX) <= 130f * density
                                val nowHovered = dist <= dismissHitRadiusPx || inBottomCloseZone
                                if (nowHovered && !isOverDismissTarget.value) {
                                    triggerDismissTick()
                                }
                                isOverDismissTarget.value = nowHovered
                            }
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            pointerDown = false
                            holdJob?.cancel()
                            val shouldDismiss = isDraggingBubble.value && isOverDismissTarget.value
                            isDraggingBubble.value = false
                            isOverDismissTarget.value = false
                            updateOverlayVisibility()

                            when {
                                shouldDismiss -> {
                                    dismissBubble()
                                }
                                moved -> {
                                    lifecycleScope.launch { prefs.saveBubblePosition(lp.x, lp.y) }
                                }
                                else -> {
                                    lifecycleScope.launch { prefs.saveBubbleExpanded(true) }
                                }
                            }
                            true
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            pointerDown = false
                            holdJob?.cancel()
                            isDraggingBubble.value = false
                            isOverDismissTarget.value = false
                            updateOverlayVisibility()
                            true
                        }
                        else -> false
                    }
                }

                setContent {
                    val activeSessions by repo.activeSessions.collectAsState(initial = emptyList())
                    val alarmSessions = activeSessions.filter { it.session.status == SessionStatus.ALARM_DUE }
                    CollapsedBubbleUi(
                        activeCount = activeSessions.size,
                        alarmCount = alarmSessions.size,
                        alarmStationLabel = alarmSessions.firstOrNull()?.session?.stationNameSnapshot
                    )
                }
            }
            bubbleView = view
            runCatching { windowManager.addView(view, lp) }
        }

        if (panelView == null) {
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
            }
            panelParams = lp

            val view = ComposeView(this).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setViewTreeLifecycleOwner(this@FloatingBubbleService)
                setViewTreeViewModelStoreOwner(this@FloatingBubbleService)
                setViewTreeSavedStateRegistryOwner(this@FloatingBubbleService)
                setContent {
                    val stations by repo.enabledStations.collectAsState(initial = emptyList())
                    val activities by repo.activities.collectAsState(initial = emptyList())
                    val activeSessions by repo.activeSessions.collectAsState(initial = emptyList())
                    val settings by repo.settings.collectAsState(initial = com.pluszone.gamecounter.data.database.SettingsEntity())
                    val scope = rememberCoroutineScope()

                    OverlayQuickControlPanel(
                        stations = stations,
                        activities = activities,
                        activeSessions = activeSessions.map { it.session },
                        currency = settings.currency,
                        onCollapse = {
                            scope.launch { prefs.saveBubbleExpanded(false) }
                        },
                        onOpenFullApp = { finishSessionId ->
                            scope.launch { prefs.saveBubbleExpanded(false) }
                            val launchIntent = Intent(this@FloatingBubbleService, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                                if (finishSessionId != null) {
                                    putExtra(EXTRA_CHECKOUT_SESSION_ID, finishSessionId)
                                }
                            }
                            startActivity(launchIntent)
                        },
                        onStartStation = { stationId, activityId, initialMatches, mode ->
                            scope.launch {
                                repo.startSession(
                                    stationId = stationId,
                                    activityId = activityId,
                                    initialMatches = initialMatches,
                                    initialBillingMode = mode
                                )
                            }
                        },
                        onAdjustMatches = { sessionId, delta ->
                            scope.launch { repo.adjustMatches(sessionId, delta) }
                        },
                        onTogglePause = { sessionId ->
                            scope.launch { repo.toggleStartPause(sessionId) }
                        },
                        onAdjustMinutes = { sessionId, deltaMin ->
                            scope.launch { repo.adjustMinutes(sessionId, deltaMin) }
                        },
                        onChangeActivity = { sessionId, activityId ->
                            scope.launch { repo.changeSessionActivity(sessionId, activityId) }
                        },
                        onStopAlarm = { sessionId ->
                            scope.launch { repo.stopAlarmKeepSession(sessionId, resumeImmediately = false) }
                        }
                    )
                }
            }
            panelView = view
            runCatching { windowManager.addView(view, lp) }
        }
    }

    private fun updateOverlayVisibility() {
        val shouldShow = isBubbleEnabled &&
            !isMainUiVisible &&
            !isAlarmUiVisible &&
            Settings.canDrawOverlays(this)
        bubbleView?.visibility = if (shouldShow && !isExpanded.value) View.VISIBLE else View.GONE
        dismissView?.visibility = if (shouldShow && !isExpanded.value && isDraggingBubble.value) View.VISIBLE else View.GONE
        panelView?.visibility = if (shouldShow && isExpanded.value) View.VISIBLE else View.GONE
    }

    private fun hideAllOverlays() {
        isDraggingBubble.value = false
        isOverDismissTarget.value = false
        dismissView?.visibility = View.GONE
        bubbleView?.visibility = View.GONE
        panelView?.visibility = View.GONE
    }

    private fun dismissBubble() {
        val container = (application as PlusZoneApplication).container
        val repo = container.repository
        val prefs = container.preferencesStore
        hideAllOverlays()
        isBubbleEnabled = false
        lifecycleScope.launch {
            prefs.saveBubbleExpanded(false)
            val current = repo.getSettingsOnce()
            repo.updateSettings(current.copy(floatingBubbleEnabled = false))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun screenSizePx(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun triggerDismissTick() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.vibrate(VibrationEffect.createOneShot(25L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun buildForegroundNotification(): Notification {
        val openPi = PendingIntent.getActivity(
            this,
            801,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, NotificationChannels.SESSION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pluszone)
            .setContentTitle("PlusZone Floating Counter Active")
            .setContentText("Quick-control bubble appears only outside PlusZone.")
            .setOngoing(true)
            .setContentIntent(openPi)
            .build()
    }

    override fun onDestroy() {
        holdJob?.cancel()
        holdJob = null
        dismissView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        panelView?.let { runCatching { windowManager.removeView(it) } }
        dismissView = null
        bubbleView = null
        panelView = null
        viewModelStore.clear()
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_ID = 7003
        const val EXTRA_CHECKOUT_SESSION_ID = "extra_checkout_session_id"
    }
}

@Composable
private fun DismissTargetUi(isHovered: Boolean) {
    val scale by animateFloatAsState(
        targetValue = if (isHovered) 1.2f else 1f,
        label = "dismiss_target_scale"
    )
    Column(
        modifier = Modifier.padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            modifier = Modifier
                .size(64.dp)
                .scale(scale),
            shape = CircleShape,
            color = if (isHovered) Color(0xFFD9433B) else Color(0xFFD9433B).copy(alpha = 0.88f),
            shadowElevation = if (isHovered) 12.dp else 6.dp,
            border = BorderStroke(if (isHovered) 3.dp else 2.dp, Color.White)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Drop here to dismiss floating bubble",
                    tint = Color.White,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xFF22302A).copy(alpha = if (isHovered) 0.92f else 0.72f)
        ) {
            Text(
                text = if (isHovered) "Release to dismiss" else "Drop to dismiss",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun CollapsedBubbleUi(
    activeCount: Int,
    alarmCount: Int,
    alarmStationLabel: String?
) {
    Box(modifier = Modifier.padding(4.dp)) {
        Surface(
            shape = if (alarmCount > 0) RoundedCornerShape(24.dp) else CircleShape,
            color = if (alarmCount > 0) Color(0xFFD9433B) else Color(0xFF2E9E5B),
            shadowElevation = 8.dp,
            border = BorderStroke(2.dp, Color.White)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = if (alarmCount > 0) 14.dp else 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = if (alarmCount > 0) Icons.Default.NotificationsActive else Icons.Default.Add,
                    contentDescription = "PlusZone Quick Panel",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
                if (alarmCount > 0 && alarmStationLabel != null) {
                    Text(
                        text = alarmStationLabel,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        }
        if (activeCount > 0 || alarmCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(if (alarmCount > 0) Color(0xFF22302A) else Color(0xFF2F7FD8)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (alarmCount > 0) "$alarmCount" else "$activeCount",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun OverlayQuickControlPanel(
    stations: List<StationEntity>,
    activities: List<ActivityEntity>,
    activeSessions: List<SessionEntity>,
    currency: String,
    onCollapse: () -> Unit,
    onOpenFullApp: (finishSessionId: String?) -> Unit,
    onStartStation: (stationId: String, activityId: String?, initialMatches: Int, mode: ActiveBillingMode?) -> Unit,
    onAdjustMatches: (String, Int) -> Unit,
    onTogglePause: (String) -> Unit,
    onAdjustMinutes: (String, Int) -> Unit,
    onChangeActivity: (String, String) -> Unit,
    onStopAlarm: (String) -> Unit
) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var quickAddExpanded by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val latestAddedSession = remember(activeSessions) {
        activeSessions.maxByOrNull { it.lastAddedAtMs ?: it.startedAtMs }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp)
            .heightIn(max = 560.dp),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xFFF6FBF7),
        shadowElevation = 14.dp,
        border = BorderStroke(1.dp, Color(0xFFD5E3DA))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PlusZone Quick Panel",
                        color = Color(0xFF22302A),
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 17.sp
                    )
                    latestAddedSession?.let { sess ->
                        Text(
                            text = "${sess.stationNameSnapshot} • ${formatLastAddedOverlay(sess.lastAddedAtMs ?: sess.startedAtMs, nowMs)}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF5D6F66),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onOpenFullApp(null) }) {
                        Text("Open App", color = Color(0xFF2F7FD8), fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = onCollapse) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Collapse bubble", tint = Color(0xFF22302A))
                    }
                }
            }

            if (stations.isNotEmpty()) {
                OverlayQuickAddCard(
                    stations = stations,
                    activities = activities,
                    activeSessions = activeSessions,
                    nowMs = nowMs,
                    expanded = quickAddExpanded,
                    onToggleExpanded = { quickAddExpanded = !quickAddExpanded },
                    onQuickAction = { stationId, activityId, initialMatches, mode ->
                        val existing = activeSessions.find { it.stationId == stationId }
                        if (existing != null) {
                            if (!activityId.isNullOrBlank() && existing.activityId != activityId) {
                                onChangeActivity(existing.id, activityId)
                            } else {
                                when {
                                    initialMatches > 0 -> onAdjustMatches(existing.id, initialMatches)
                                    else -> onTogglePause(existing.id)
                                }
                            }
                        } else {
                            onStartStation(stationId, activityId, initialMatches, mode)
                        }
                    }
                )
            }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(stations, key = { it.id }) { station ->
                    val session = activeSessions.find { it.stationId == station.id }
                    val stationActivities = activities.filter { it.stationId == station.id && it.isEnabled }
                    OverlayStationRow(
                        station = station,
                        session = session,
                        stationActivities = stationActivities,
                        currency = currency,
                        nowMs = nowMs,
                        onStart = {
                            val firstAct = stationActivities.firstOrNull()
                            val mode = when (firstAct?.billingMode) {
                                BillingMode.TIME -> ActiveBillingMode.TIME
                                else -> ActiveBillingMode.GAME
                            }
                            val initialMatches = if (mode == ActiveBillingMode.GAME) 1 else 0
                            onStartStation(station.id, firstAct?.id, initialMatches, mode)
                        },
                        onAdjustMatches = onAdjustMatches,
                        onTogglePause = onTogglePause,
                        onAdjustMinutes = onAdjustMinutes,
                        onChangeActivity = onChangeActivity,
                        onFinish = { sessionId -> onOpenFullApp(sessionId) },
                        onStopAlarm = onStopAlarm
                    )
                }
            }
        }
    }
}

@Composable
private fun OverlayQuickAddCard(
    stations: List<StationEntity>,
    activities: List<ActivityEntity>,
    activeSessions: List<SessionEntity>,
    nowMs: Long,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onQuickAction: (stationId: String, activityId: String?, initialMatches: Int, mode: ActiveBillingMode) -> Unit
) {
    var selectedStationId by remember(stations) { mutableStateOf(stations.first().id) }
    val stationActivities = activities.filter { it.stationId == selectedStationId && it.isEnabled }
    var selectedActivityId by remember(selectedStationId, stationActivities) {
        mutableStateOf(stationActivities.firstOrNull()?.id)
    }
    val selectedActivity = stationActivities.find { it.id == selectedActivityId } ?: stationActivities.firstOrNull()
    val existingSession = activeSessions.find { it.stationId == selectedStationId }
    val hasActive = existingSession != null
    val isTimeOnly = if (existingSession != null && existingSession.activityId == selectedActivity?.id) {
        existingSession.allowedBillingMode == BillingMode.TIME
    } else {
        selectedActivity?.billingMode == BillingMode.TIME
    }
    val supportsTimer = if (existingSession != null && existingSession.activityId == selectedActivity?.id) {
        existingSession.allowedBillingMode != BillingMode.GAME && existingSession.snapshotTimedPriceEtb > 0.0
    } else {
        selectedActivity?.billingMode != BillingMode.GAME && (selectedActivity?.timedPricePerIntervalEtb ?: 0.0) > 0.0
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Color(0xFFD5E3DA))
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleExpanded() },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Quick Add",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp,
                        color = Color(0xFF22302A)
                    )
                    Text(
                        text = existingSession?.let {
                            "${it.stationNameSnapshot} • ${formatLastAddedOverlay(it.lastAddedAtMs ?: it.startedAtMs, nowMs)}"
                        } ?: "Tap to add game or start timer",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF5D6F66),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse Quick Add" else "Expand Quick Add",
                    tint = Color(0xFF5D6F66)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        stations.forEach { st ->
                            val busy = activeSessions.any { it.stationId == st.id }
                            FilterChip(
                                selected = st.id == selectedStationId,
                                onClick = { selectedStationId = st.id },
                                modifier = Modifier.heightIn(min = 38.dp),
                                label = { Text(if (busy) "${st.name} • Live" else st.name, fontSize = 12.sp) }
                            )
                        }
                    }

                    if (stationActivities.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            stationActivities.forEach { act ->
                                val label = when (act.billingMode) {
                                    BillingMode.TIME -> "${act.name} • Timer"
                                    BillingMode.BOTH -> "${act.name} • Both"
                                    BillingMode.GAME -> act.name
                                }
                                FilterChip(
                                    selected = act.id == selectedActivity?.id,
                                    onClick = { selectedActivityId = act.id },
                                    modifier = Modifier.heightIn(min = 38.dp),
                                    label = { Text(label, fontSize = 12.sp) }
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!isTimeOnly) {
                            Button(
                                onClick = { onQuickAction(selectedStationId, selectedActivity?.id, 1, ActiveBillingMode.GAME) },
                                modifier = Modifier.weight(1f).height(42.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E9E5B)),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (hasActive) "+1 Game" else "Start + 1G", fontSize = 12.sp)
                            }
                        }
                        if (supportsTimer) {
                            Button(
                                onClick = { onQuickAction(selectedStationId, selectedActivity?.id, 0, ActiveBillingMode.TIME) },
                                modifier = Modifier.weight(1f).height(42.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2F7FD8)),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    when {
                                        hasActive && existingSession?.status == SessionStatus.RUNNING -> "Pause Timer"
                                        hasActive -> "Resume Timer"
                                        else -> "Start Timer"
                                    },
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OverlayStationRow(
    station: StationEntity,
    session: SessionEntity?,
    stationActivities: List<ActivityEntity>,
    currency: String,
    nowMs: Long,
    onStart: () -> Unit,
    onAdjustMatches: (String, Int) -> Unit,
    onTogglePause: (String) -> Unit,
    onAdjustMinutes: (String, Int) -> Unit,
    onChangeActivity: (String, String) -> Unit,
    onFinish: (String) -> Unit,
    onStopAlarm: (String) -> Unit
) {
    var showActivityMenu by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color.White,
        border = BorderStroke(
            width = if (session?.status == SessionStatus.ALARM_DUE) 2.dp else 1.dp,
            color = if (session?.status == SessionStatus.ALARM_DUE) Color(0xFFD9433B) else Color(0xFFE0EAE3)
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (session == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(station.name, fontWeight = FontWeight.Bold, color = Color(0xFF22302A))
                        Text(
                            stationActivities.firstOrNull()?.name ?: "Idle",
                            fontSize = 12.sp,
                            color = Color(0xFF5D6F66)
                        )
                    }
                    Button(
                        onClick = onStart,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E9E5B)),
                        modifier = Modifier.height(44.dp)
                    ) {
                        Text("Start")
                    }
                }
            } else {
                val liveTotalSecs = SessionStateMachine.computeLiveActiveSeconds(
                    session.accumulatedActiveSeconds, session.status, session.runningSinceEpochMs, nowMs
                )
                val liveSegSecs = SessionStateMachine.computeLiveSegmentSeconds(
                    session.currentSegmentSeconds, session.status, session.runningSinceEpochMs, nowMs
                )
                val breakdown = BillingEngine.calculateChargeBreakdown(
                    activeBillingMode = session.activeBillingMode,
                    currentSegmentMatches = session.currentSegmentMatches,
                    pricePerGameEtb = session.snapshotPricePerGameEtb,
                    currentSegmentSeconds = liveSegSecs,
                    intervalMinutes = session.snapshotIntervalMinutes,
                    timedPricePerIntervalEtb = session.snapshotTimedPriceEtb,
                    roundingPolicy = session.roundingPolicy,
                    lockedSegmentChargeEtb = session.lockedSegmentChargeEtb,
                    extrasTotalEtb = session.extrasTotalEtb,
                    prepaidDepositEtb = session.prepaidDepositEtb,
                    manualTotalOverrideEtb = session.manualTotalOverrideEtb
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${station.name} • ${session.status.label}", fontWeight = FontWeight.Bold, color = Color(0xFF22302A))
                        Box {
                            Text(
                                text = "${session.activityNameSnapshot} ▾",
                                fontSize = 12.sp,
                                color = Color(0xFF2F7FD8),
                                modifier = Modifier.clickable { showActivityMenu = true }
                            )
                            DropdownMenu(expanded = showActivityMenu, onDismissRequest = { showActivityMenu = false }) {
                                stationActivities.forEach { act ->
                                    DropdownMenuItem(
                                        text = {
                                            val hint = when (act.billingMode) {
                                                BillingMode.TIME -> "Timer"
                                                BillingMode.BOTH -> "Game / Timer"
                                                BillingMode.GAME -> "Per game"
                                            }
                                            Text("${act.name} ($hint)")
                                        },
                                        onClick = {
                                            showActivityMenu = false
                                            onChangeActivity(session.id, act.id)
                                        }
                                    )
                                }
                            }
                        }
                        Text(
                            text = formatLastAddedOverlay(session.lastAddedAtMs ?: session.startedAtMs, nowMs),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF5D6F66)
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = BillingEngine.formatDuration(liveTotalSecs),
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF22302A)
                        )
                        Text(
                            text = if (session.allowedBillingMode == BillingMode.TIME) {
                                BillingEngine.formatEtb(breakdown.finalTotalEtb, currency)
                            } else {
                                "${session.matchCount}g • ${BillingEngine.formatEtb(breakdown.finalTotalEtb, currency)}"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF2E9E5B)
                        )
                    }
                }

                if (session.status == SessionStatus.ALARM_DUE) {
                    Button(
                        onClick = { onStopAlarm(session.id) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD9433B)),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Icon(Icons.Default.AlarmOff, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("STOP ALARM")
                    }
                }

                val showMatchControls = session.allowedBillingMode != BillingMode.TIME
                val showMinuteControls = session.allowedBillingMode != BillingMode.GAME || session.prepaidLimitSeconds > 0L

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (showMatchControls) {
                        OutlinedButton(
                            onClick = { onAdjustMatches(session.id, -1) },
                            modifier = Modifier.weight(1f).height(44.dp),
                            contentPadding = PaddingValues(0.dp)
                        ) { Text("-1G") }
                        Button(
                            onClick = { onAdjustMatches(session.id, 1) },
                            modifier = Modifier.weight(1f).height(44.dp),
                            contentPadding = PaddingValues(0.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E9E5B))
                        ) { Text("+1G") }
                    }
                    OutlinedButton(
                        onClick = { onTogglePause(session.id) },
                        modifier = Modifier.weight(1.2f).height(44.dp),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Text(if (session.status == SessionStatus.RUNNING) "Pause" else "Start")
                    }
                    if (showMinuteControls) {
                        OutlinedButton(
                            onClick = { onAdjustMinutes(session.id, -1) },
                            modifier = Modifier.weight(1f).height(44.dp),
                            contentPadding = PaddingValues(0.dp)
                        ) { Text("-1m") }
                        OutlinedButton(
                            onClick = { onAdjustMinutes(session.id, 1) },
                            modifier = Modifier.weight(1f).height(44.dp),
                            contentPadding = PaddingValues(0.dp)
                        ) { Text("+1m") }
                    }
                    Button(
                        onClick = { onFinish(session.id) },
                        modifier = Modifier.weight(1.2f).height(44.dp),
                        contentPadding = PaddingValues(0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2F7FD8))
                    ) { Text("Finish") }
                }
            }
        }
    }
}

private fun formatLastAddedOverlay(lastAddedAtMs: Long, nowMs: Long): String {
    val minsAgo = ((nowMs - lastAddedAtMs).coerceAtLeast(0L)) / 60_000L
    return if (minsAgo < 1L) "Last added just now" else "Last added $minsAgo min ago"
}
