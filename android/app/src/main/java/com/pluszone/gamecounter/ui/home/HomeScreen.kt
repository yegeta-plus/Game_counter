package com.pluszone.gamecounter.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Intent
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.pluszone.gamecounter.R
import com.pluszone.gamecounter.core.billing.BillingEngine
import com.pluszone.gamecounter.core.domain.*
import com.pluszone.gamecounter.core.session.SessionStateMachine
import com.pluszone.gamecounter.data.database.*
import com.pluszone.gamecounter.data.repository.GameCounterRepository
import com.pluszone.gamecounter.services.alarm.AlarmForegroundService
import com.pluszone.gamecounter.ui.theme.PlusZoneColors
import com.pluszone.gamecounter.ui.theme.TabularAmountStyle
import com.pluszone.gamecounter.ui.theme.TabularClockStyle
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class HomeStationFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    IDLE("Idle")
}

@Composable
fun HomeScreen(
    repository: GameCounterRepository,
    onOpenCheckout: (String) -> Unit,
    onOpenCustomers: () -> Unit,
    modifier: Modifier = Modifier
) {
    val stations by repository.enabledStations.collectAsState(initial = emptyList())
    val activities by repository.activities.collectAsState(initial = emptyList())
    val activeSessions by repository.activeSessions.collectAsState(initial = emptyList())
    val payments by repository.payments.collectAsState(initial = emptyList())
    val settings by repository.settings.collectAsState(initial = SettingsEntity())
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val latestActiveSessions by rememberUpdatedState(activeSessions)
    var stationFilter by remember { mutableStateOf(HomeStationFilter.ALL) }
    val busyActionKeys = remember { mutableStateListOf<String>() }

    fun launchGuarded(key: String, block: suspend () -> Unit) {
        if (busyActionKeys.contains(key)) return
        busyActionKeys.add(key)
        scope.launch {
            try {
                block()
            } finally {
                busyActionKeys.remove(key)
            }
        }
    }

    fun showUndoSnackbar(message: String, onUndo: suspend () -> Unit) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = "Undo",
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                onUndo()
            }
        }
    }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            // Foreground safeguard: evaluate prepaid deadlines every second while Home is open
            latestActiveSessions.forEach { wrapper ->
                val s = wrapper.session
                if (s.status == SessionStatus.RUNNING && s.prepaidLimitSeconds > 0L) {
                    val liveElapsed = SessionStateMachine.computeLiveActiveSeconds(
                        s.accumulatedActiveSeconds, s.status, s.runningSinceEpochMs, nowMs
                    )
                    if (liveElapsed >= s.prepaidLimitSeconds && s.alarmTriggeredForLimitSeconds < s.prepaidLimitSeconds) {
                        val marked = repository.markSessionAlarmDue(s.id, nowMs)
                        if (marked != null) {
                            val alarmIntent = Intent(context, AlarmForegroundService::class.java).apply {
                                action = AlarmForegroundService.ACTION_START_ALARM
                                putExtra(AlarmForegroundService.EXTRA_SESSION_ID, marked.id)
                                putExtra(AlarmForegroundService.EXTRA_STATION_NAME, marked.stationNameSnapshot)
                                putExtra(AlarmForegroundService.EXTRA_ACTIVITY_NAME, marked.activityNameSnapshot)
                                putExtra(AlarmForegroundService.EXTRA_SESSION_CODE, marked.sessionCode)
                            }
                            runCatching { ContextCompat.startForegroundService(context, alarmIntent) }
                        }
                    }
                }
            }
            delay(1000L)
        }
    }

    val alarmSessions = activeSessions.filter { it.session.status == SessionStatus.ALARM_DUE }
    val todayDate = remember(nowMs / 60_000L) {
        Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault()).toLocalDate()
    }
    val todayCollectedEtb = remember(payments, todayDate) {
        BillingEngine.roundCurrency(
            payments.filter {
                Instant.ofEpochMilli(it.paidAtMs).atZone(ZoneId.systemDefault()).toLocalDate() == todayDate
            }.sumOf { it.amountEtb }
        )
    }
    val activeStationIds = remember(activeSessions) { activeSessions.map { it.session.stationId }.toSet() }
    val activeCount = stations.count { it.id in activeStationIds }
    val idleCount = (stations.size - activeCount).coerceAtLeast(0)
    val orderedStations = remember(stations, activeSessions, stationFilter) {
        val sessionsByStation = activeSessions.associateBy { it.session.stationId }
        val filtered = when (stationFilter) {
            HomeStationFilter.ALL -> stations
            HomeStationFilter.ACTIVE -> stations.filter { sessionsByStation.containsKey(it.id) }
            HomeStationFilter.IDLE -> stations.filter { !sessionsByStation.containsKey(it.id) }
        }
        if (stationFilter == HomeStationFilter.ALL) {
            filtered.sortedBy { st ->
                when (sessionsByStation[st.id]?.session?.status) {
                    SessionStatus.ALARM_DUE -> 0
                    SessionStatus.RUNNING, SessionStatus.PAUSED -> 1
                    else -> 2
                }
            }
        } else {
            filtered
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = PlusZoneColors.MintWhite,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Sticky Alarm Banner whenever any session expires
            AnimatedVisibility(visible = alarmSessions.isNotEmpty()) {
                StickyAlarmBanner(
                    alarmSessions = alarmSessions.map { it.session },
                    currency = settings.currency,
                    onStopAlarm = { sessionId ->
                        launchGuarded("alarm_stop_$sessionId") {
                            repository.stopAlarmKeepSession(sessionId, resumeImmediately = false)
                                .onFailure { snackbarHostState.showSnackbar(it.message ?: "Could not stop alarm") }
                        }
                    },
                    onExtendTimed = { sessionId, amountEtb ->
                        launchGuarded("alarm_ext_$sessionId") {
                            repository.addPrepaidDeposit(sessionId, amountEtb)
                                .onFailure { snackbarHostState.showSnackbar(it.message ?: "Could not extend session") }
                        }
                    },
                    onExtendAlertOnly = { sessionId, newAlertMins ->
                        launchGuarded("alarm_ext_$sessionId") {
                            repository.setAlertAtMinutes(sessionId, newAlertMins)
                                .onFailure { snackbarHostState.showSnackbar(it.message ?: "Could not extend alert") }
                        }
                    }
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_launcher_pluszone),
                                contentDescription = "PlusZone logo",
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                            )
                            Column {
                                Text(
                                    text = settings.businessName,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = PlusZoneColors.DeepInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${activeSessions.size} active • ${stations.size} stations ready",
                                    fontSize = 13.sp,
                                    color = PlusZoneColors.MutedInk
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onOpenCustomers,
                            modifier = Modifier.heightIn(min = 44.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.People, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Customers")
                        }
                    }
                }

                // Today's revenue summary + quick station filters
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = PlusZoneColors.EmeraldSoft,
                        border = BorderStroke(1.dp, PlusZoneColors.BorderMint)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Today collected",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PlusZoneColors.MutedInk
                                )
                                Text(
                                    text = BillingEngine.formatEtb(todayCollectedEtb, settings.currency),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = PlusZoneColors.Emerald
                                )
                            }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                HomeStationFilter.entries.forEach { filter ->
                                    val count = when (filter) {
                                        HomeStationFilter.ALL -> stations.size
                                        HomeStationFilter.ACTIVE -> activeCount
                                        HomeStationFilter.IDLE -> idleCount
                                    }
                                    FilterChip(
                                        selected = stationFilter == filter,
                                        onClick = { stationFilter = filter },
                                        modifier = Modifier.heightIn(min = 38.dp),
                                        label = { Text("${filter.label} ($count)") }
                                    )
                                }
                            }
                        }
                    }
                }

                // Collapsible Quick Add with all stations pinned at top
                item {
                    QuickAddCard(
                        stations = stations,
                        activities = activities,
                        activeSessions = activeSessions.map { it.session },
                        currency = settings.currency,
                        intervalMinutes = settings.timedIntervalMinutes,
                        nowMs = nowMs,
                        onQuickStart = { stationId, activityId, initialMatches, prepaid, mode ->
                            scope.launch {
                                val existing = activeSessions.find { it.session.stationId == stationId }
                                val res = if (existing != null) {
                                    if (!activityId.isNullOrBlank() && existing.session.activityId != activityId) {
                                        val switched = repository.changeSessionActivity(existing.session.id, activityId)
                                        if (switched.isSuccess && prepaid > 0.0) {
                                            repository.addPrepaidDeposit(
                                                sessionId = existing.session.id,
                                                addedDepositEtb = prepaid
                                            )
                                        } else {
                                            switched
                                        }
                                    } else {
                                        when {
                                            prepaid > 0.0 -> {
                                                repository.addPrepaidDeposit(
                                                    sessionId = existing.session.id,
                                                    addedDepositEtb = prepaid
                                                )
                                            }
                                            initialMatches > 0 -> {
                                                repository.adjustMatches(existing.session.id, initialMatches)
                                            }
                                            else -> {
                                                repository.toggleStartPause(existing.session.id)
                                            }
                                        }
                                    }
                                } else {
                                    repository.startSession(
                                        stationId = stationId,
                                        activityId = activityId,
                                        initialMatches = initialMatches,
                                        prepaidDepositEtb = prepaid,
                                        initialBillingMode = mode
                                    )
                                }
                                res.onFailure { err ->
                                    snackbarHostState.showSnackbar(err.message ?: "Action failed")
                                }
                            }
                        }
                    )
                }

                if (orderedStations.isEmpty()) {
                    item {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = PlusZoneColors.CardWhite),
                            border = BorderStroke(1.dp, PlusZoneColors.BorderMint)
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = when (stationFilter) {
                                        HomeStationFilter.ACTIVE -> "No active stations right now."
                                        HomeStationFilter.IDLE -> "All stations are currently running."
                                        HomeStationFilter.ALL -> "No enabled stations configured."
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = PlusZoneColors.MutedInk
                                )
                            }
                        }
                    }
                }

                // Station cards below Quick Add (active pinned to top in All view)
                items(orderedStations, key = { it.id }) { station ->
                    val wrapper = activeSessions.find { it.session.stationId == station.id }
                    val stationActivities = activities.filter { it.stationId == station.id && it.isEnabled }
                    val idleStations = stations.filter { candidate ->
                        candidate.id != station.id && activeSessions.none { it.session.stationId == candidate.id }
                    }

                    StationControlCard(
                        station = station,
                        stationActivities = stationActivities,
                        idleStations = idleStations,
                        sessionWithExtras = wrapper,
                        settings = settings,
                        nowMs = nowMs,
                        onValidationError = { msg ->
                            scope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar(msg)
                            }
                        },
                        onStartSession = { activityId, initialMatches, prepaid, backdatedMs, mode, initialElapsedSecs, alertAtMins ->
                            launchGuarded("start_${station.id}") {
                                repository.startSession(
                                    stationId = station.id,
                                    activityId = activityId,
                                    initialMatches = initialMatches,
                                    prepaidDepositEtb = prepaid,
                                    backdatedReferenceMs = backdatedMs,
                                    initialBillingMode = mode,
                                    initialElapsedSeconds = initialElapsedSecs,
                                    alertAtMinutes = alertAtMins
                                ).onFailure { snackbarHostState.showSnackbar(it.message ?: "Failed to start") }
                            }
                        },
                        onAdjustMatches = { sessionId, delta, backdatedMs ->
                            launchGuarded("match_$sessionId") {
                                repository.adjustMatches(sessionId, delta, backdatedMs)
                                    .onSuccess {
                                        val label = if (delta > 0) "+$delta game added (${station.name})" else "$delta game removed (${station.name})"
                                        showUndoSnackbar(label) {
                                            repository.adjustMatches(sessionId, -delta)
                                        }
                                    }
                                    .onFailure { snackbarHostState.showSnackbar(it.message ?: "Could not update matches") }
                            }
                        },
                        onToggleStartPause = { sessionId ->
                            launchGuarded("toggle_$sessionId") {
                                repository.toggleStartPause(sessionId)
                                    .onFailure { snackbarHostState.showSnackbar(it.message ?: "Could not update timer") }
                            }
                        },
                        onAdjustMinutes = { sessionId, deltaMins ->
                            launchGuarded("mins_$sessionId") {
                                repository.adjustMinutes(sessionId, deltaMins)
                                    .onFailure { snackbarHostState.showSnackbar(it.message ?: "Could not adjust time") }
                            }
                        },
                        onSwitchBillingMode = { sessionId, targetMode ->
                            launchGuarded("mode_$sessionId") {
                                repository.switchBillingMode(sessionId, targetMode)
                                    .onFailure { snackbarHostState.showSnackbar(it.message ?: "Could not switch mode") }
                            }
                        },
                        onChangeActivity = { sessionId, activityId ->
                            launchGuarded("act_$sessionId") {
                                repository.changeSessionActivity(sessionId, activityId)
                                    .onFailure { snackbarHostState.showSnackbar(it.message ?: "Could not change game") }
                            }
                        },
                        onMoveStation = { sessionId, targetStationId ->
                            launchGuarded("move_$sessionId") {
                                repository.moveSessionToStation(sessionId, targetStationId)
                                    .onFailure { snackbarHostState.showSnackbar(it.message ?: "Cannot move") }
                            }
                        },
                        onAddPrepaid = { sessionId, amount, customAlertMins ->
                            launchGuarded("prepaid_$sessionId") {
                                repository.addPrepaidDeposit(
                                    sessionId = sessionId,
                                    addedDepositEtb = amount,
                                    customAlertAtMinutes = customAlertMins
                                ).onFailure { snackbarHostState.showSnackbar(it.message ?: "Could not add deposit") }
                            }
                        },
                        onSetAlertAt = { sessionId, alertMins ->
                            launchGuarded("alert_$sessionId") {
                                repository.setAlertAtMinutes(sessionId, alertMins)
                                    .onFailure { snackbarHostState.showSnackbar(it.message ?: "Could not update alert") }
                            }
                        },
                        onStopAlarm = { sessionId ->
                            launchGuarded("stop_$sessionId") {
                                repository.stopAlarmKeepSession(sessionId, resumeImmediately = false)
                                    .onFailure { snackbarHostState.showSnackbar(it.message ?: "Could not stop alarm") }
                            }
                        },
                        onAddExtra = { sessionId, name, cat, qty, unitPrice ->
                            val extraId = UUID.randomUUID().toString()
                            val totalEtb = BillingEngine.roundCurrency(qty * unitPrice)
                            launchGuarded("extra_${sessionId}_${name}_$unitPrice") {
                                repository.addExtra(
                                    sessionId = sessionId,
                                    name = name,
                                    category = cat,
                                    quantity = qty,
                                    unitPriceEtb = unitPrice,
                                    extraId = extraId
                                ).onSuccess {
                                    showUndoSnackbar("+${formatCompactEtb(totalEtb)} ${settings.currency} added (${station.name})") {
                                        repository.removeExtra(extraId)
                                    }
                                }.onFailure { snackbarHostState.showSnackbar(it.message ?: "Could not add extra") }
                            }
                        },
                        onRemoveExtra = { extraId ->
                            launchGuarded("rm_extra_$extraId") {
                                repository.removeExtra(extraId)
                                    .onFailure { snackbarHostState.showSnackbar(it.message ?: "Could not remove extra") }
                            }
                        },
                        onUpdateVersus = { sessionId, pMode, loserTarget ->
                            scope.launch { repository.updateVersusAndPlayerMode(sessionId, pMode, loserTarget) }
                        },
                        onCheckout = onOpenCheckout
                    )
                }
            }
        }
    }
}

@Composable
private fun StickyAlarmBanner(
    alarmSessions: List<SessionEntity>,
    currency: String,
    onStopAlarm: (String) -> Unit,
    onExtendTimed: (String, Double) -> Unit,
    onExtendAlertOnly: (String, Int) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = PlusZoneColors.Crimson,
        shadowElevation = 6.dp
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = Color.White)
                Text(
                    text = "TIME'S UP: ${alarmSessions.joinToString(", ") { it.stationNameSnapshot }}",
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 15.sp
                )
            }
            alarmSessions.forEach { s ->
                val isTimedCapable = s.allowedBillingMode != BillingMode.GAME && s.snapshotTimedPriceEtb > 0.0
                val intervalPrice = s.snapshotTimedPriceEtb
                val intervalMins = s.snapshotIntervalMinutes.coerceAtLeast(1)
                val nextAlertMins = ((s.prepaidLimitSeconds / 60L).toInt().coerceAtLeast(0)) + 5
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${s.stationNameSnapshot} (${s.activityNameSnapshot})",
                        color = Color.White,
                        modifier = Modifier.weight(1f),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Button(
                        onClick = {
                            if (isTimedCapable) onExtendTimed(s.id, intervalPrice)
                            else onExtendAlertOnly(s.id, nextAlertMins)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = PlusZoneColors.Crimson),
                        modifier = Modifier.heightIn(min = 44.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Text(
                            if (isTimedCapable) "+${formatCompactEtb(intervalPrice)} $currency (+${intervalMins}m)"
                            else "+5m Alert"
                        )
                    }
                    Button(
                        onClick = { onStopAlarm(s.id) },
                        colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.DeepInk, contentColor = Color.White),
                        modifier = Modifier.heightIn(min = 44.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) { Text("Stop") }
                }
            }
        }
    }
}

@Composable
private fun QuickAddCard(
    stations: List<StationEntity>,
    activities: List<ActivityEntity>,
    activeSessions: List<SessionEntity>,
    currency: String,
    intervalMinutes: Int,
    nowMs: Long,
    onQuickStart: (
        stationId: String,
        activityId: String?,
        initialMatches: Int,
        prepaidEtb: Double,
        mode: ActiveBillingMode?
    ) -> Unit
) {
    if (stations.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    var selectedStationId by remember(stations) { mutableStateOf(stations.first().id) }
    val stationActivities = activities.filter { it.stationId == selectedStationId && it.isEnabled }
    var selectedActivityId by remember(selectedStationId, stationActivities) {
        mutableStateOf(stationActivities.firstOrNull()?.id)
    }
    var prepaidText by remember { mutableStateOf("") }

    val selectedActivity = stationActivities.find { it.id == selectedActivityId } ?: stationActivities.firstOrNull()
    val existingSession = activeSessions.find { it.stationId == selectedStationId }
    val hasActive = existingSession != null
    val supportsTimer = if (existingSession != null && existingSession.activityId == selectedActivity?.id) {
        existingSession.allowedBillingMode != BillingMode.GAME && existingSession.snapshotTimedPriceEtb > 0.0
    } else {
        selectedActivity?.billingMode != BillingMode.GAME && (selectedActivity?.timedPricePerIntervalEtb ?: 0.0) > 0.0
    }
    val safeInterval = (existingSession?.snapshotIntervalMinutes ?: intervalMinutes).coerceAtLeast(1)
    val timedRate = if (existingSession != null && existingSession.activityId == selectedActivity?.id) {
        existingSession.snapshotTimedPriceEtb
    } else {
        selectedActivity?.timedPricePerIntervalEtb ?: 0.0
    }
    val parsedPrepaid = prepaidText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
    val previewMinutes = if (supportsTimer && parsedPrepaid > 0.0 && timedRate > 0.0) {
        BillingEngine.calculatePrepaidMinutesPreview(parsedPrepaid, timedRate, safeInterval)
    } else 0.0

    fun submitQuickStart(initialMatches: Int, mode: ActiveBillingMode?) {
        val prepaid = prepaidText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
        onQuickStart(
            selectedStationId,
            selectedActivity?.id,
            initialMatches,
            prepaid,
            mode
        )
        prepaidText = ""
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlusZoneColors.CardWhite),
        border = BorderStroke(1.dp, PlusZoneColors.BorderMint)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Quick Add",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp,
                        color = PlusZoneColors.DeepInk
                    )
                    Text(
                        text = existingSession?.let {
                            "${it.stationNameSnapshot} • ${formatLastAddedLabel(it.lastAddedAtMs ?: it.startedAtMs, nowMs)}"
                        } ?: "Tap a station to start or expand",
                        fontSize = 12.sp,
                        color = PlusZoneColors.MutedInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse Quick Add" else "Expand Quick Add",
                    tint = PlusZoneColors.MutedInk
                )
            }

            // All stations always visible at the top
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                stations.forEach { st ->
                    val session = activeSessions.find { it.stationId == st.id }
                    val isAlarm = session?.status == SessionStatus.ALARM_DUE
                    val isLive = session != null
                    val label = when {
                        isAlarm -> "${st.name} • Alarm"
                        isLive -> "${st.name} • Live"
                        else -> st.name
                    }
                    FilterChip(
                        selected = expanded && st.id == selectedStationId,
                        onClick = {
                            if (selectedStationId == st.id && expanded) {
                                expanded = false
                            } else {
                                selectedStationId = st.id
                                expanded = true
                            }
                        },
                        modifier = Modifier.heightIn(min = 42.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = when {
                                isAlarm -> PlusZoneColors.CrimsonSoft
                                isLive -> PlusZoneColors.EmeraldSoft
                                else -> PlusZoneColors.MintWhite
                            },
                            labelColor = if (isAlarm) PlusZoneColors.Crimson else PlusZoneColors.DeepInk,
                            selectedContainerColor = if (isAlarm) PlusZoneColors.Crimson else PlusZoneColors.Emerald,
                            selectedLabelColor = Color.White
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = expanded && st.id == selectedStationId,
                            borderColor = if (isAlarm) PlusZoneColors.Crimson else PlusZoneColors.BorderMint
                        ),
                        label = { Text(label, fontWeight = FontWeight.SemiBold) }
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (stationActivities.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            stationActivities.forEach { act ->
                                val chipLabel = when (act.billingMode) {
                                    BillingMode.TIME -> "${act.name} • Timer"
                                    BillingMode.BOTH -> "${act.name} • Both"
                                    BillingMode.GAME -> act.name
                                }
                                FilterChip(
                                    selected = act.id == selectedActivity?.id,
                                    onClick = { selectedActivityId = act.id },
                                    modifier = Modifier.heightIn(min = 44.dp),
                                    label = { Text(chipLabel) }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = prepaidText,
                        onValueChange = { prepaidText = it },
                        label = { Text("Deposit ($currency, optional)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (selectedActivity?.billingMode == BillingMode.TIME) {
                                    submitQuickStart(0, ActiveBillingMode.TIME)
                                } else {
                                    submitQuickStart(1, ActiveBillingMode.GAME)
                                }
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (previewMinutes > 0.0) {
                        Text(
                            text = "${BillingEngine.formatEtb(parsedPrepaid, currency)} = ${formatMinutesLabel(previewMinutes)} min",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = PlusZoneColors.Blue
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (selectedActivity?.billingMode != BillingMode.TIME) {
                            Button(
                                onClick = { submitQuickStart(1, ActiveBillingMode.GAME) },
                                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Emerald),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    when {
                                        hasActive && existingSession?.activityId != selectedActivity?.id -> "Switch Game"
                                        hasActive -> "+1 Game"
                                        else -> "Start + 1 Game"
                                    }
                                )
                            }
                        }
                        if (supportsTimer) {
                            Button(
                                onClick = { submitQuickStart(0, ActiveBillingMode.TIME) },
                                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Blue),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    when {
                                        hasActive && existingSession?.activityId != selectedActivity?.id -> "Switch to Timer"
                                        hasActive && parsedPrepaid > 0.0 -> "+ Deposit"
                                        hasActive -> "Start / Pause"
                                        else -> "Start Timed"
                                    }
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
private fun StationControlCard(
    station: StationEntity,
    stationActivities: List<ActivityEntity>,
    idleStations: List<StationEntity>,
    sessionWithExtras: SessionWithExtras?,
    settings: SettingsEntity,
    nowMs: Long,
    onValidationError: (String) -> Unit,
    onStartSession: (
        activityId: String?,
        initialMatches: Int,
        prepaidEtb: Double,
        backdatedMs: Long?,
        mode: ActiveBillingMode?,
        initialElapsedSeconds: Long,
        alertAtMinutes: Int?
    ) -> Unit,
    onAdjustMatches: (sessionId: String, delta: Int, backdatedMs: Long?) -> Unit,
    onToggleStartPause: (String) -> Unit,
    onAdjustMinutes: (String, Int) -> Unit,
    onSwitchBillingMode: (String, ActiveBillingMode) -> Unit,
    onChangeActivity: (String, String) -> Unit,
    onMoveStation: (String, String) -> Unit,
    onAddPrepaid: (String, Double, Int?) -> Unit,
    onSetAlertAt: (String, Int) -> Unit,
    onStopAlarm: (String) -> Unit,
    onAddExtra: (String, String, ExtraCategory, Int, Double) -> Unit,
    onRemoveExtra: (String) -> Unit,
    onUpdateVersus: (String, PlayerMode, LoserPaysTarget) -> Unit,
    onCheckout: (String) -> Unit
) {
    val session = sessionWithExtras?.session
    val isAlarm = session?.status == SessionStatus.ALARM_DUE

    var showPrepaidDialog by remember { mutableStateOf(false) }
    var showAlertDialog by remember { mutableStateOf(false) }
    var showTimeAdjustDialog by remember { mutableStateOf(false) }
    var showExtraDialog by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showActivityMenu by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isAlarm) PlusZoneColors.CrimsonSoft else PlusZoneColors.CardWhite
        ),
        border = BorderStroke(
            width = if (isAlarm) 2.dp else 1.dp,
            color = if (isAlarm) PlusZoneColors.Crimson else PlusZoneColors.BorderMint
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (session == null) {
                var chosenActId by remember(station.id, stationActivities) {
                    mutableStateOf(stationActivities.firstOrNull()?.id)
                }
                var depositText by remember(station.id) { mutableStateOf("") }
                var earlyStartMinutesText by remember(station.id) { mutableStateOf("") }
                var alertAtMinutesText by remember(station.id) { mutableStateOf("") }
                var showStartOptions by remember(station.id) { mutableStateOf(false) }

                val chosenAct = stationActivities.find { it.id == chosenActId } ?: stationActivities.firstOrNull()
                val supportsTimer = chosenAct?.billingMode != BillingMode.GAME &&
                    (chosenAct?.timedPricePerIntervalEtb ?: 0.0) > 0.0
                val safeInterval = settings.timedIntervalMinutes.coerceAtLeast(1)
                val timedRate = chosenAct?.timedPricePerIntervalEtb ?: 0.0
                val parsedDeposit = depositText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                val parsedEarlyMins = earlyStartMinutesText.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                val parsedAlertMins = alertAtMinutesText.toIntOrNull()?.takeIf { it > 0 }
                val hasAlertConflict = parsedAlertMins != null && parsedEarlyMins >= parsedAlertMins
                val previewMinutes = if (supportsTimer && parsedDeposit > 0.0 && timedRate > 0.0) {
                    BillingEngine.calculatePrepaidMinutesPreview(parsedDeposit, timedRate, safeInterval)
                } else 0.0

                val optionsSummary = buildList {
                    if (previewMinutes > 0.0) {
                        add("${BillingEngine.formatEtb(parsedDeposit, settings.currency)} = ${formatMinutesLabel(previewMinutes)} min")
                    } else if (parsedDeposit > 0.0) {
                        add(BillingEngine.formatEtb(parsedDeposit, settings.currency))
                    }
                    if (parsedEarlyMins > 0L) {
                        add("Early start: ${parsedEarlyMins}m ago")
                    }
                    if (parsedAlertMins != null) {
                        val remaining = parsedAlertMins - parsedEarlyMins
                        if (parsedEarlyMins > 0L && remaining > 0L) {
                            add("Alert at: ${parsedAlertMins}m (${remaining}m left)")
                        } else if (hasAlertConflict) {
                            add("Alert at: ${parsedAlertMins}m (must exceed early start)")
                        } else {
                            add("Alert at: ${parsedAlertMins}m")
                        }
                    }
                }

                fun launchSession(initialMatches: Int, mode: ActiveBillingMode) {
                    val deposit = depositText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                    val minsAgo = earlyStartMinutesText.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    val alertMins = alertAtMinutesText.toIntOrNull()?.takeIf { it > 0 }
                    if (alertMins != null && minsAgo >= alertMins) {
                        showStartOptions = true
                        onValidationError("Early start (${minsAgo}m) must be less than Alert at (${alertMins}m).")
                        return
                    }
                    val backdated = if (minsAgo > 0L) nowMs - (minsAgo * 60_000L) else null
                    val elapsedSecs = if (
                        minsAgo > 0L && (mode == ActiveBillingMode.TIME || (chosenAct?.billingMode == BillingMode.GAME && alertMins != null))
                    ) {
                        minsAgo * 60L
                    } else 0L
                    onStartSession(
                        chosenAct?.id,
                        initialMatches,
                        deposit,
                        backdated,
                        mode,
                        elapsedSecs,
                        alertMins
                    )
                    depositText = ""
                    earlyStartMinutesText = ""
                    alertAtMinutesText = ""
                    showStartOptions = false
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(station.name, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = PlusZoneColors.DeepInk)
                        Text("Idle • Select game to start", fontSize = 12.sp, color = PlusZoneColors.MutedInk)
                    }
                    Surface(
                        color = PlusZoneColors.MintWhite,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, PlusZoneColors.BorderMint)
                    ) {
                        Text(
                            text = "IDLE",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = PlusZoneColors.MutedInk
                        )
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    stationActivities.forEach { act ->
                        val rateLabel = when (act.billingMode) {
                            BillingMode.GAME -> "${act.pricePerGameEtb.toInt()} ${settings.currency}/g"
                            BillingMode.TIME -> "${act.timedPricePerIntervalEtb.toInt()} ${settings.currency}/${settings.timedIntervalMinutes}m"
                            BillingMode.BOTH -> "${act.pricePerGameEtb.toInt()}/g | ${act.timedPricePerIntervalEtb.toInt()}/${settings.timedIntervalMinutes}m"
                        }
                        FilterChip(
                            selected = act.id == chosenAct?.id,
                            onClick = { chosenActId = act.id },
                            modifier = Modifier.heightIn(min = 44.dp),
                            label = { Text("${act.name} ($rateLabel)") }
                        )
                    }
                }

                // Compact toggle keeps all 7 idle stations scannable while preserving full custom inputs per card
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (hasAlertConflict) PlusZoneColors.CrimsonSoft else PlusZoneColors.MintWhite,
                    border = BorderStroke(
                        1.dp,
                        if (hasAlertConflict) PlusZoneColors.Crimson else PlusZoneColors.BorderMint
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showStartOptions = !showStartOptions }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (hasAlertConflict) PlusZoneColors.Crimson else PlusZoneColors.Blue
                            )
                            Text(
                                text = if (optionsSummary.isNotEmpty()) {
                                    optionsSummary.joinToString(" • ")
                                } else {
                                    "Deposit • Early start • Alert"
                                },
                                fontSize = 12.sp,
                                fontWeight = if (optionsSummary.isNotEmpty()) FontWeight.Bold else FontWeight.SemiBold,
                                color = when {
                                    hasAlertConflict -> PlusZoneColors.Crimson
                                    optionsSummary.isNotEmpty() -> PlusZoneColors.Blue
                                    else -> PlusZoneColors.MutedInk
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = if (showStartOptions) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (showStartOptions) "Hide options" else "Show options",
                            tint = PlusZoneColors.MutedInk
                        )
                    }
                }

                AnimatedVisibility(visible = showStartOptions) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (supportsTimer && timedRate > 0.0) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Timer (${formatCompactEtb(timedRate)}/${safeInterval}m):",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PlusZoneColors.MutedInk
                                )
                                listOf(10, 20, 30, 60).forEach { mins ->
                                    val cost = BillingEngine.roundCurrency((mins.toDouble() / safeInterval.toDouble()) * timedRate)
                                    AssistChip(
                                        onClick = {
                                            depositText = formatCompactEtb(cost)
                                            alertAtMinutesText = mins.toString()
                                        },
                                        modifier = Modifier.heightIn(min = 38.dp),
                                        label = { Text("${mins}m (${formatCompactEtb(cost)})") }
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = depositText,
                            onValueChange = { depositText = it },
                            label = { Text("Deposit (${settings.currency}, optional)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedTextField(
                                    value = earlyStartMinutesText,
                                    onValueChange = { earlyStartMinutesText = it },
                                    label = { Text("Early start (min)") },
                                    singleLine = true,
                                    isError = hasAlertConflict,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    listOf(5, 10, 15).forEach { m ->
                                        AssistChip(
                                            onClick = { earlyStartMinutesText = m.toString() },
                                            modifier = Modifier.heightIn(min = 34.dp),
                                            label = { Text("${m}m", fontSize = 11.sp) }
                                        )
                                    }
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedTextField(
                                    value = alertAtMinutesText,
                                    onValueChange = { alertAtMinutesText = it },
                                    label = { Text("Alert at (min)") },
                                    singleLine = true,
                                    isError = hasAlertConflict,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            if (chosenAct?.billingMode == BillingMode.TIME) {
                                                launchSession(0, ActiveBillingMode.TIME)
                                            } else {
                                                launchSession(1, ActiveBillingMode.GAME)
                                            }
                                        }
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    listOf(10, 20, 30).forEach { m ->
                                        AssistChip(
                                            onClick = { alertAtMinutesText = m.toString() },
                                            modifier = Modifier.heightIn(min = 34.dp),
                                            label = { Text("${m}m", fontSize = 11.sp) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (chosenAct?.billingMode != BillingMode.TIME) {
                        Button(
                            onClick = { launchSession(1, ActiveBillingMode.GAME) },
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Emerald),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.SportsEsports, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Start + 1 Match")
                        }
                    }
                    if (chosenAct?.billingMode != BillingMode.GAME) {
                        Button(
                            onClick = { launchSession(0, ActiveBillingMode.TIME) },
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Blue),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Start Timer")
                        }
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

                // Header row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = station.name,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = PlusZoneColors.DeepInk
                            )
                            Surface(
                                color = when (session.status) {
                                    SessionStatus.RUNNING -> PlusZoneColors.EmeraldSoft
                                    SessionStatus.ALARM_DUE -> PlusZoneColors.Crimson
                                    else -> PlusZoneColors.AmberSoft
                                },
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = session.status.label.uppercase(),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = when (session.status) {
                                        SessionStatus.RUNNING -> PlusZoneColors.Emerald
                                        SessionStatus.ALARM_DUE -> Color.White
                                        else -> PlusZoneColors.Amber
                                    }
                                )
                            }
                        }
                        val activeRateLabel = when (session.activeBillingMode) {
                            ActiveBillingMode.GAME -> "${formatCompactEtb(session.snapshotPricePerGameEtb)} ${settings.currency}/game"
                            ActiveBillingMode.TIME -> "${formatCompactEtb(session.snapshotTimedPriceEtb)} ${settings.currency}/${session.snapshotIntervalMinutes}m"
                        }
                        Box {
                            Column {
                                Text(
                                    text = "${session.activityNameSnapshot} • ${session.sessionCode} ▾",
                                    fontSize = 12.sp,
                                    color = PlusZoneColors.Blue,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clickable { showActivityMenu = true }.padding(top = 4.dp)
                                )
                                Text(
                                    text = "Rate: $activeRateLabel • ${formatLastAddedLabel(session.lastAddedAtMs ?: session.startedAtMs, nowMs)}",
                                    fontSize = 11.sp,
                                    color = PlusZoneColors.MutedInk,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            DropdownMenu(expanded = showActivityMenu, onDismissRequest = { showActivityMenu = false }) {
                                stationActivities.forEach { act ->
                                    val modeHint = when (act.billingMode) {
                                        BillingMode.TIME -> "Timer"
                                        BillingMode.BOTH -> "Game / Timer"
                                        BillingMode.GAME -> "Per game"
                                    }
                                    DropdownMenuItem(
                                        text = { Text("${act.name} ($modeHint)") },
                                        onClick = {
                                            showActivityMenu = false
                                            onChangeActivity(session.id, act.id)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = BillingEngine.formatDuration(liveTotalSecs),
                            style = TabularClockStyle
                        )
                        Text(
                            text = BillingEngine.formatEtb(breakdown.finalTotalEtb, settings.currency),
                            style = TabularAmountStyle
                        )
                    }
                }

                // Prepaid / custom alert status bar
                if (session.prepaidLimitSeconds > 0L) {
                    val remainingSecs = BillingEngine.calculateRemainingPrepaidSeconds(
                        session.prepaidLimitSeconds, liveTotalSecs
                    )
                    val progress = (liveTotalSecs.toFloat() / session.prepaidLimitSeconds.toFloat()).coerceIn(0f, 1f)
                    val limitMins = (session.prepaidLimitSeconds / 60L).coerceAtLeast(1L)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PlusZoneColors.BlueSoft, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                text = if (session.prepaidDepositEtb > 0.0) {
                                    "Deposit: ${BillingEngine.formatEtb(session.prepaidDepositEtb, settings.currency)} • Alert: ${limitMins}m"
                                } else {
                                    "Alert at: ${limitMins} min"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = PlusZoneColors.Blue
                            )
                            Text(
                                text = if (remainingSecs > 0L) "Remaining: ${BillingEngine.formatDuration(remainingSecs)}" else "TIME'S UP!",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (remainingSecs > 0L) PlusZoneColors.Blue else PlusZoneColors.Crimson
                            )
                        }
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = if (remainingSecs > 0L) PlusZoneColors.Blue else PlusZoneColors.Crimson,
                            trackColor = Color.White
                        )
                    }
                }

                if (isAlarm) {
                    Button(
                        onClick = { onStopAlarm(session.id) },
                        colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Crimson),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.AlarmOff, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("STOP ALARM (KEEP SESSION)", fontWeight = FontWeight.Bold)
                    }
                }

                // Mode switcher if BOTH + Player / Versus chips
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (session.allowedBillingMode == BillingMode.BOTH) {
                        ActiveBillingMode.entries.forEach { mode ->
                            FilterChip(
                                selected = session.activeBillingMode == mode,
                                onClick = { onSwitchBillingMode(session.id, mode) },
                                modifier = Modifier.heightIn(min = 44.dp),
                                label = { Text(mode.label) }
                            )
                        }
                    }
                    FilterChip(
                        selected = session.playerMode == PlayerMode.MULTIPLAYER,
                        onClick = {
                            val next = if (session.playerMode == PlayerMode.SINGLE_PLAYER) PlayerMode.MULTIPLAYER else PlayerMode.SINGLE_PLAYER
                            onUpdateVersus(session.id, next, session.loserPaysTarget)
                        },
                        modifier = Modifier.heightIn(min = 44.dp),
                        label = { Text(if (session.playerMode == PlayerMode.MULTIPLAYER) "Multiplayer" else "1P") }
                    )
                    FilterChip(
                        selected = session.loserPaysTarget != LoserPaysTarget.NONE,
                        onClick = {
                            val entries = LoserPaysTarget.entries
                            val next = entries[(entries.indexOf(session.loserPaysTarget) + 1) % entries.size]
                            onUpdateVersus(session.id, session.playerMode, next)
                        },
                        modifier = Modifier.heightIn(min = 44.dp),
                        label = { Text(session.loserPaysTarget.label) }
                    )
                }

                // Mode-smart match counter & timer controls
                val showMatchControls = session.allowedBillingMode != BillingMode.TIME
                val showMinuteAdjustments = session.allowedBillingMode != BillingMode.GAME || session.prepaidLimitSeconds > 0L

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showMatchControls) {
                        OutlinedButton(
                            onClick = { onAdjustMatches(session.id, -1, null) },
                            modifier = Modifier.heightIn(min = 44.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) { Text("-1G", fontWeight = FontWeight.Bold) }

                        Surface(
                            color = PlusZoneColors.MintWhite,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, PlusZoneColors.BorderMint),
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
                                Text("${session.matchCount} Games", fontWeight = FontWeight.Bold, color = PlusZoneColors.DeepInk)
                            }
                        }

                        Button(
                            onClick = { onAdjustMatches(session.id, 1, null) },
                            modifier = Modifier.heightIn(min = 44.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Emerald),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) { Text("+1G", fontWeight = FontWeight.Bold) }

                        Spacer(Modifier.weight(1f))
                    }

                    Button(
                        onClick = { onToggleStartPause(session.id) },
                        modifier = if (showMatchControls) Modifier.heightIn(min = 44.dp) else Modifier.fillMaxWidth().heightIn(min = 44.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (session.status == SessionStatus.RUNNING) PlusZoneColors.Amber else PlusZoneColors.Blue
                        )
                    ) {
                        Icon(
                            if (session.status == SessionStatus.RUNNING) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            when {
                                !showMatchControls && session.status == SessionStatus.RUNNING -> "Pause Timer"
                                !showMatchControls -> "Start Timer"
                                session.status == SessionStatus.RUNNING -> "Pause"
                                else -> "Start"
                            }
                        )
                    }
                }

                // Minute adjustments (shown for timer/both games, or when an alert timer is active) + secondary actions
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (showMinuteAdjustments) {
                        OutlinedButton(onClick = { onAdjustMinutes(session.id, -1) }, modifier = Modifier.heightIn(min = 44.dp)) {
                            Text("-1m")
                        }
                        OutlinedButton(onClick = { onAdjustMinutes(session.id, 1) }, modifier = Modifier.heightIn(min = 44.dp)) {
                            Text("+1m")
                        }
                        OutlinedButton(onClick = { onAdjustMinutes(session.id, 5) }, modifier = Modifier.heightIn(min = 44.dp)) {
                            Text("+5m")
                        }
                        OutlinedButton(onClick = { onAdjustMinutes(session.id, 10) }, modifier = Modifier.heightIn(min = 44.dp)) {
                            Text("+10m")
                        }
                        OutlinedButton(onClick = { showTimeAdjustDialog = true }, modifier = Modifier.heightIn(min = 44.dp)) {
                            Text("Custom ±m")
                        }
                    }
                    OutlinedButton(onClick = { showPrepaidDialog = true }, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text("Deposit")
                    }
                    OutlinedButton(onClick = { showAlertDialog = true }, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text(
                            if (session.prepaidLimitSeconds > 0L) {
                                "Alert: ${(session.prepaidLimitSeconds / 60L).coerceAtLeast(1L)}m"
                            } else {
                                "Alert at"
                            }
                        )
                    }
                    OutlinedButton(onClick = { showExtraDialog = true }, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text("Extras (${sessionWithExtras.extras.size})")
                    }
                    if (idleStations.isNotEmpty()) {
                        OutlinedButton(onClick = { showMoveDialog = true }, modifier = Modifier.heightIn(min = 44.dp)) {
                            Text("Move")
                        }
                    }
                }

                // Quick extras strip (5, 10, 50, 100, 200 ETB)
                val quickExtras = remember(settings.quickExtraAmountsCsv) {
                    settings.quickExtraAmountsCsv.split(",").mapNotNull { it.trim().toDoubleOrNull() }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Add Birr:", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PlusZoneColors.MutedInk)
                    quickExtras.forEach { amt ->
                        val amtLabel = formatCompactEtb(amt)
                        AssistChip(
                            onClick = {
                                onAddExtra(session.id, "Quick Extra $amtLabel", ExtraCategory.EXTRA_FEE, 1, amt)
                            },
                            modifier = Modifier.heightIn(min = 44.dp),
                            label = { Text("+$amtLabel ${settings.currency}") }
                        )
                    }
                }

                if (sessionWithExtras.extras.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        sessionWithExtras.extras.forEach { extra ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${extra.quantity}x ${extra.name} (${extra.category.label})",
                                    fontSize = 12.sp,
                                    color = PlusZoneColors.DeepInk
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = BillingEngine.formatEtb(extra.totalEtb, settings.currency),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    IconButton(onClick = { onRemoveExtra(extra.id) }) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Remove extra", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = { onCheckout(session.id) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.DeepInk),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Finish & Checkout (${BillingEngine.formatEtb(breakdown.finalTotalEtb, settings.currency)})", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (session != null && showPrepaidDialog) {
        PrepaidDepositDialog(
            session = session,
            settings = settings,
            onDismiss = { showPrepaidDialog = false },
            onAddDeposit = { amount, customAlertMins ->
                onAddPrepaid(session.id, amount, customAlertMins)
                showPrepaidDialog = false
            },
            onSetAlertOnly = { alertMins ->
                onSetAlertAt(session.id, alertMins)
                showPrepaidDialog = false
            }
        )
    }

    if (session != null && showAlertDialog) {
        AlertAtDialog(
            session = session,
            nowMs = nowMs,
            onDismiss = { showAlertDialog = false },
            onSaveAlert = { alertMins ->
                onSetAlertAt(session.id, alertMins)
                showAlertDialog = false
            }
        )
    }

    if (session != null && showTimeAdjustDialog) {
        CustomTimeAdjustDialog(
            onDismiss = { showTimeAdjustDialog = false },
            onApply = { deltaMins ->
                onAdjustMinutes(session.id, deltaMins)
                showTimeAdjustDialog = false
            }
        )
    }

    if (session != null && showExtraDialog) {
        CustomExtraDialog(
            currency = settings.currency,
            onDismiss = { showExtraDialog = false },
            onAdd = { name, cat, qty, price ->
                onAddExtra(session.id, name, cat, qty, price)
                showExtraDialog = false
            }
        )
    }

    if (session != null && showMoveDialog) {
        AlertDialog(
            onDismissRequest = { showMoveDialog = false },
            title = { Text("Move ${station.name} Session") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Matches, elapsed time, and prepaid balance will be preserved.")
                    idleStations.forEach { target ->
                        Button(
                            onClick = {
                                onMoveStation(session.id, target.id)
                                showMoveDialog = false
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                        ) { Text("Move to ${target.name}") }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showMoveDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun PrepaidDepositDialog(
    session: SessionEntity,
    settings: SettingsEntity,
    onDismiss: () -> Unit,
    onAddDeposit: (Double, Int?) -> Unit,
    onSetAlertOnly: (Int) -> Unit
) {
    var amountText by remember { mutableStateOf("") }
    var alertAtText by remember {
        mutableStateOf(
            if (session.prepaidLimitSeconds > 0L) (session.prepaidLimitSeconds / 60L).toString() else ""
        )
    }
    val supportsTimed = session.allowedBillingMode != BillingMode.GAME && session.snapshotTimedPriceEtb > 0.0
    val rate = session.snapshotTimedPriceEtb
    val interval = session.snapshotIntervalMinutes.coerceAtLeast(1)
    val parsed = amountText.toDoubleOrNull() ?: 0.0
    val parsedAlertMins = alertAtText.trim().toIntOrNull()?.takeIf { it >= 0 }
    val previewMinutes = if (supportsTimed && parsed > 0.0) {
        BillingEngine.calculatePrepaidMinutesPreview(parsed, rate, interval)
    } else 0.0
    val quickDeposits = settings.quickDepositAmountsCsv.split(",").mapNotNull { it.trim().toDoubleOrNull() }.filter { it > 0.0 }
    val estimatedTotalDeposit = BillingEngine.roundCurrency(session.prepaidDepositEtb + parsed.coerceAtLeast(0.0))
    val estimatedRefund = BillingEngine.calculateRefund(estimatedTotalDeposit, session.finalTotalEtb)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Deposit & Alert • ${session.stationNameSnapshot}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (supportsTimed) {
                        "${session.activityNameSnapshot} • Rate: ${formatCompactEtb(rate)} ${settings.currency} / ${interval} min"
                    } else {
                        "${session.activityNameSnapshot} • Per-game credit (custom alert still supported)"
                    },
                    fontSize = 12.sp,
                    color = PlusZoneColors.MutedInk,
                    fontWeight = FontWeight.SemiBold
                )
                if (session.prepaidDepositEtb > 0.0) {
                    Text(
                        text = "Current deposit: ${BillingEngine.formatEtb(session.prepaidDepositEtb, settings.currency)}",
                        fontSize = 12.sp,
                        color = PlusZoneColors.Blue,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (supportsTimed) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(10, 20, 30, 60).forEach { mins ->
                            val exactEtb = BillingEngine.roundCurrency((mins.toDouble() / interval.toDouble()) * rate)
                            AssistChip(
                                onClick = {
                                    amountText = formatCompactEtb(exactEtb)
                                    val baseMins = (session.prepaidLimitSeconds / 60L).toInt()
                                    alertAtText = (baseMins + mins).toString()
                                },
                                modifier = Modifier.heightIn(min = 40.dp),
                                label = { Text("+${mins}m (${formatCompactEtb(exactEtb)})") }
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickDeposits.forEach { amt ->
                        val chipMins = if (supportsTimed) {
                            BillingEngine.calculatePrepaidMinutesPreview(amt, rate, interval)
                        } else 0.0
                        FilledTonalButton(onClick = { onAddDeposit(amt, null) }, modifier = Modifier.heightIn(min = 44.dp)) {
                            Text(
                                if (supportsTimed && chipMins > 0.0) {
                                    "${formatCompactEtb(amt)} (${formatMinutesLabel(chipMins)}m)"
                                } else {
                                    "${formatCompactEtb(amt)} ${settings.currency}"
                                }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Custom Deposit (${settings.currency})") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = alertAtText,
                    onValueChange = { alertAtText = it },
                    label = { Text("Custom Alert at (total min, 0 = off)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            when {
                                parsed > 0.0 -> onAddDeposit(parsed, parsedAlertMins?.takeIf { it > 0 })
                                parsedAlertMins != null -> onSetAlertOnly(parsedAlertMins)
                            }
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (parsed > 0.0) {
                    if (supportsTimed) {
                        Text(
                            text = "Live preview: ${BillingEngine.formatEtb(parsed, settings.currency)} = ${formatMinutesLabel(previewMinutes)} min",
                            color = PlusZoneColors.Blue,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    } else {
                        Text(
                            text = "Credit to bill: ${BillingEngine.formatEtb(parsed, settings.currency)}",
                            color = PlusZoneColors.Blue,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                    if (estimatedRefund > 0.0) {
                        Text(
                            text = "Est. refund if finished now: ${BillingEngine.formatEtb(estimatedRefund, settings.currency)}",
                            color = PlusZoneColors.Emerald,
                            fontSize = 11.sp
                        )
                    }
                }
                if (session.allowedBillingMode == BillingMode.BOTH && session.activeBillingMode == ActiveBillingMode.GAME) {
                    Text(
                        text = "Tip: Switch session to Timed mode to charge per $interval min.",
                        fontSize = 11.sp,
                        color = PlusZoneColors.Amber
                    )
                }
            }
        },
        confirmButton = {
            if (parsed > 0.0) {
                Button(onClick = { onAddDeposit(parsed, parsedAlertMins?.takeIf { it > 0 }) }) {
                    Text("Add Deposit")
                }
            } else {
                Button(
                    enabled = parsedAlertMins != null,
                    onClick = { parsedAlertMins?.let(onSetAlertOnly) }
                ) {
                    Text(if (parsedAlertMins == 0) "Clear Alert" else "Set Alert")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AlertAtDialog(
    session: SessionEntity,
    nowMs: Long,
    onDismiss: () -> Unit,
    onSaveAlert: (Int) -> Unit
) {
    val liveElapsedSecs = SessionStateMachine.computeLiveActiveSeconds(
        session.accumulatedActiveSeconds, session.status, session.runningSinceEpochMs, nowMs
    )
    val liveElapsedMins = (liveElapsedSecs / 60L).toInt()
    val currentLimitMins = (session.prepaidLimitSeconds / 60L).toInt()
    val baseMins = maxOf(currentLimitMins, liveElapsedMins)
    var alertAtText by remember(session.id) {
        mutableStateOf(if (currentLimitMins > 0) currentLimitMins.toString() else "")
    }
    val parsedAlert = alertAtText.trim().toIntOrNull()?.takeIf { it >= 0 }
    val remainingPreview = if (parsedAlert != null && parsedAlert > 0) parsedAlert - liveElapsedMins else null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Alert at • ${session.stationNameSnapshot}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (currentLimitMins > 0) {
                        "Elapsed: ${BillingEngine.formatDuration(liveElapsedSecs)} • Current alert: ${currentLimitMins}m"
                    } else {
                        "Elapsed: ${BillingEngine.formatDuration(liveElapsedSecs)} • No alert set"
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PlusZoneColors.MutedInk
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(10, 20, 30).forEach { addMins ->
                        val target = baseMins + addMins
                        AssistChip(
                            onClick = { onSaveAlert(target) },
                            modifier = Modifier.heightIn(min = 40.dp),
                            label = { Text("+${addMins}m (${target}m)") }
                        )
                    }
                }
                OutlinedTextField(
                    value = alertAtText,
                    onValueChange = { alertAtText = it },
                    label = { Text("Alert at (total min, 0 = off)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = { parsedAlert?.let(onSaveAlert) }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (remainingPreview != null) {
                    Text(
                        text = if (remainingPreview > 0) {
                            "Will ring in about $remainingPreview min"
                        } else {
                            "Alert time is already reached"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (remainingPreview > 0) PlusZoneColors.Blue else PlusZoneColors.Crimson
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = parsedAlert != null,
                onClick = { parsedAlert?.let(onSaveAlert) }
            ) {
                Text(if (parsedAlert == 0) "Clear Alert" else "Save Alert")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (currentLimitMins > 0) {
                    TextButton(onClick = { onSaveAlert(0) }) { Text("Off") }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun CustomTimeAdjustDialog(
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit
) {
    var minutesText by remember { mutableStateOf("") }
    val parsed = minutesText.trim().toIntOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom Time Adjustment") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(-10, -5, 5, 10, 20, 30).forEach { delta ->
                        AssistChip(
                            onClick = { onApply(delta) },
                            modifier = Modifier.heightIn(min = 40.dp),
                            label = { Text(if (delta > 0) "+${delta}m" else "${delta}m") }
                        )
                    }
                }
                OutlinedTextField(
                    value = minutesText,
                    onValueChange = { minutesText = it },
                    label = { Text("Signed minutes (e.g. +10 or -5)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (parsed != null && parsed != 0) onApply(parsed) }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(enabled = parsed != null && parsed != 0, onClick = { onApply(parsed!!) }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CustomExtraDialog(
    currency: String,
    onDismiss: () -> Unit,
    onAdd: (String, ExtraCategory, Int, Double) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(ExtraCategory.SNACK) }
    var qtyText by remember { mutableStateOf("1") }
    var priceText by remember { mutableStateOf("") }

    val parsedQty = qtyText.toIntOrNull() ?: 0
    val parsedPrice = priceText.toDoubleOrNull()
    val valid = name.isNotBlank() && parsedQty > 0 && parsedPrice != null && parsedPrice >= 0.0
    val previewTotal = if (valid) BillingEngine.roundCurrency(parsedQty * parsedPrice!!) else 0.0

    fun submit() {
        if (valid) {
            onAdd(name.trim(), category, parsedQty, parsedPrice!!)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Extra Item") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ExtraCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Item Name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = qtyText,
                        onValueChange = { qtyText = it },
                        label = { Text("Qty") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = { priceText = it },
                        label = { Text("Unit ($currency)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.weight(1.5f)
                    )
                }
                if (valid) {
                    Text(
                        text = "Total: ${BillingEngine.formatEtb(previewTotal, currency)}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = PlusZoneColors.Emerald
                    )
                }
            }
        },
        confirmButton = {
            Button(enabled = valid, onClick = { submit() }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

private fun formatCompactEtb(amount: Double): String {
    val rounded = BillingEngine.roundCurrency(amount)
    return if (rounded % 1.0 == 0.0) rounded.toLong().toString()
    else String.format(java.util.Locale.US, "%.2f", rounded)
}

private fun formatMinutesLabel(minutes: Double): String {
    val rounded = BillingEngine.roundCurrency(minutes)
    return if (rounded % 1.0 == 0.0) rounded.toLong().toString()
    else String.format(java.util.Locale.US, "%.1f", rounded)
}

private fun formatLastAddedLabel(lastAddedAtMs: Long, nowMs: Long): String {
    val minsAgo = ((nowMs - lastAddedAtMs).coerceAtLeast(0L)) / 60_000L
    return if (minsAgo < 1L) "Last added just now" else "Last added $minsAgo min ago"
}
