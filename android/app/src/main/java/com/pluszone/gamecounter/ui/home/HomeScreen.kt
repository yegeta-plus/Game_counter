package com.pluszone.gamecounter.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pluszone.gamecounter.core.billing.BillingEngine
import com.pluszone.gamecounter.core.domain.*
import com.pluszone.gamecounter.core.session.SessionStateMachine
import com.pluszone.gamecounter.data.database.*
import com.pluszone.gamecounter.data.repository.GameCounterRepository
import com.pluszone.gamecounter.ui.theme.PlusZoneColors
import com.pluszone.gamecounter.ui.theme.TabularAmountStyle
import com.pluszone.gamecounter.ui.theme.TabularClockStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    val settings by repository.settings.collectAsState(initial = SettingsEntity())
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            // Foreground safeguard: evaluate prepaid deadlines every second while Home is open
            activeSessions.forEach { wrapper ->
                val s = wrapper.session
                if (s.status == SessionStatus.RUNNING && s.prepaidLimitSeconds > 0L) {
                    val liveElapsed = SessionStateMachine.computeLiveActiveSeconds(
                        s.accumulatedActiveSeconds, s.status, s.runningSinceEpochMs, nowMs
                    )
                    if (liveElapsed >= s.prepaidLimitSeconds && s.alarmTriggeredForLimitSeconds < s.prepaidLimitSeconds) {
                        repository.markSessionAlarmDue(s.id, nowMs)
                    }
                }
            }
            delay(1000L)
        }
    }

    val alarmSessions = activeSessions.filter { it.session.status == SessionStatus.ALARM_DUE }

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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .background(PlusZoneColors.CardWhite)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier.size(24.dp),
                    shape = RoundedCornerShape(6.dp),
                    color = PlusZoneColors.Emerald
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Text(
                    settings.businessName,
                    modifier = Modifier.weight(1f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = PlusZoneColors.DeepInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${activeSessions.size} active",
                    fontSize = 11.sp,
                    color = PlusZoneColors.MutedInk
                )
                IconButton(onClick = onOpenCustomers, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Default.People,
                        contentDescription = "Customers",
                        tint = PlusZoneColors.Emerald,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Sticky Alarm Banner whenever any session expires
            AnimatedVisibility(visible = alarmSessions.isNotEmpty()) {
                StickyAlarmBanner(
                    alarmSessions = alarmSessions.map { it.session },
                    onStopAlarm = { sessionId ->
                        scope.launch { repository.stopAlarmKeepSession(sessionId, resumeImmediately = false) }
                    },
                    onExtend = { sessionId ->
                        scope.launch { repository.addPrepaidDeposit(sessionId, 20.0) }
                    }
                )
            }

            QuickAddCard(
                stations = stations,
                activities = activities,
                activeSessions = activeSessions.map { it.session },
                currency = settings.currency,
                nowMs = nowMs,
                onQuickStart = { stationId, activityId, initialMatches, prepaid, backdatedMs ->
                    scope.launch {
                        val existing = activeSessions.find { it.session.stationId == stationId }
                        val res = if (existing != null && initialMatches > 0) {
                            repository.adjustMatches(existing.session.id, initialMatches, backdatedReferenceMs = backdatedMs)
                        } else {
                            repository.startSession(
                                stationId = stationId,
                                activityId = activityId,
                                initialMatches = initialMatches,
                                prepaidDepositEtb = prepaid,
                                backdatedReferenceMs = backdatedMs
                            )
                        }
                        res.onFailure { err ->
                            snackbarHostState.showSnackbar(err.message ?: "Action failed")
                        }
                    }
                },
                onAdjustMatches = { sessionId, delta ->
                    scope.launch { repository.adjustMatches(sessionId, delta) }
                },
                onAdjustMinutes = { sessionId, delta ->
                    scope.launch { repository.adjustMinutes(sessionId, delta) }
                },
                onChangeActivity = { sessionId, activityId ->
                    scope.launch { repository.changeSessionActivity(sessionId, activityId) }
                }
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(stations, key = { it.id }) { station ->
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
                        onStartSession = { activityId, initialMatches, prepaid ->
                            scope.launch {
                                repository.startSession(
                                    stationId = station.id,
                                    activityId = activityId,
                                    initialMatches = initialMatches,
                                    prepaidDepositEtb = prepaid
                                ).onFailure { snackbarHostState.showSnackbar(it.message ?: "Failed to start") }
                            }
                        },
                        onAdjustMatches = { sessionId, delta, backdatedMs ->
                            scope.launch { repository.adjustMatches(sessionId, delta, backdatedMs) }
                        },
                        onToggleStartPause = { sessionId ->
                            scope.launch { repository.toggleStartPause(sessionId) }
                        },
                        onAdjustMinutes = { sessionId, deltaMins ->
                            scope.launch { repository.adjustMinutes(sessionId, deltaMins) }
                        },
                        onSwitchBillingMode = { sessionId, targetMode ->
                            scope.launch { repository.switchBillingMode(sessionId, targetMode) }
                        },
                        onChangeActivity = { sessionId, activityId ->
                            scope.launch { repository.changeSessionActivity(sessionId, activityId) }
                        },
                        onMoveStation = { sessionId, targetStationId ->
                            scope.launch {
                                repository.moveSessionToStation(sessionId, targetStationId)
                                    .onFailure { snackbarHostState.showSnackbar(it.message ?: "Cannot move") }
                            }
                        },
                        onAddPrepaid = { sessionId, amount ->
                            scope.launch { repository.addPrepaidDeposit(sessionId, amount) }
                        },
                        onStopAlarm = { sessionId ->
                            scope.launch { repository.stopAlarmKeepSession(sessionId, resumeImmediately = false) }
                        },
                        onAddExtra = { sessionId, name, cat, qty, unitPrice ->
                            scope.launch { repository.addExtra(sessionId, name, cat, qty, unitPrice) }
                        },
                        onRemoveExtra = { extraId ->
                            scope.launch { repository.removeExtra(extraId) }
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
    onStopAlarm: (String) -> Unit,
    onExtend: (String) -> Unit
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${s.stationNameSnapshot} (${s.activityNameSnapshot})",
                        color = Color.White,
                        modifier = Modifier.weight(1f),
                        fontSize = 13.sp
                    )
                    Button(
                        onClick = { onExtend(s.id) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = PlusZoneColors.Crimson),
                        modifier = Modifier.heightIn(min = 44.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) { Text("+20 ETB") }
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
    nowMs: Long,
    onQuickStart: (stationId: String, activityId: String?, initialMatches: Int, prepaidEtb: Double, backdatedMs: Long?) -> Unit,
    onAdjustMatches: (sessionId: String, delta: Int) -> Unit,
    onAdjustMinutes: (sessionId: String, delta: Int) -> Unit,
    onChangeActivity: (sessionId: String, activityId: String) -> Unit
) {
    if (stations.isEmpty()) return
    val selectedActivityIds = remember { mutableStateMapOf<String, String>() }
    var prepaidText by remember { mutableStateOf("") }
    var backdateMinutesAgo by remember { mutableStateOf("") }
    var showOptions by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(true) }

    fun submitQuickStart(stationId: String, activityId: String?, initialMatches: Int) {
        val prepaid = prepaidText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
        val minsAgo = backdateMinutesAgo.toLongOrNull()?.coerceAtLeast(0L)
        val backdated = if (minsAgo != null && minsAgo > 0L) System.currentTimeMillis() - (minsAgo * 60_000L) else null
        onQuickStart(stationId, activityId, initialMatches, prepaid, backdated)
        prepaidText = ""
        backdateMinutesAgo = ""
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp),
        colors = CardDefaults.cardColors(containerColor = PlusZoneColors.CardWhite),
        border = BorderStroke(1.dp, PlusZoneColors.BorderMint)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Quick add", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = PlusZoneColors.DeepInk)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showOptions = !showOptions }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text(if (showOptions) "Options ▴" else "Options ▾", fontSize = 12.sp)
                    }
                    TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text(if (expanded) "Hide ▴" else "Show ▾", fontSize = 12.sp)
                    }
                }
            }

            if (expanded) {
                stations.chunked(3).forEach { rowStations ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        rowStations.forEach { station ->
                            val stationActivities = activities.filter { it.stationId == station.id && it.isEnabled }
                            val active = activeSessions.find { it.stationId == station.id }
                            val currentActivity = stationActivities.firstOrNull { it.id == active?.activityId }
                                ?: stationActivities.firstOrNull { it.id == selectedActivityIds[station.id] }
                                ?: stationActivities.firstOrNull()
                            val isTimed = active?.activeBillingMode == ActiveBillingMode.TIME ||
                                (active == null && currentActivity?.billingMode == BillingMode.TIME)
                            val stateColor = when (active?.status) {
                                SessionStatus.ALARM_DUE -> PlusZoneColors.Crimson
                                SessionStatus.PAUSED -> PlusZoneColors.Blue
                                SessionStatus.RUNNING -> if (active.activeBillingMode == ActiveBillingMode.TIME) PlusZoneColors.Amber else PlusZoneColors.Emerald
                                else -> PlusZoneColors.Emerald
                            }
                            val liveSeconds = active?.let {
                                SessionStateMachine.computeLiveActiveSeconds(
                                    it.accumulatedActiveSeconds,
                                    it.status,
                                    it.runningSinceEpochMs,
                                    nowMs
                                )
                            } ?: 0L

                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                color = if (active?.status == SessionStatus.ALARM_DUE) PlusZoneColors.CrimsonSoft else PlusZoneColors.CardWhite,
                                border = BorderStroke(1.dp, PlusZoneColors.BorderMint)
                            ) {
                                Row(modifier = Modifier.heightIn(min = 82.dp)) {
                                    Box(Modifier.width(4.dp).height(82.dp).background(stateColor))
                                    Column(
                                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 5.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Text(
                                            station.name,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = PlusZoneColors.DeepInk,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = currentActivity?.name ?: "No game",
                                            modifier = Modifier.clickable {
                                                if (stationActivities.isNotEmpty()) {
                                                    val next = (stationActivities.indexOf(currentActivity) + 1) % stationActivities.size
                                                    val nextActivity = stationActivities[next]
                                                    if (active != null) onChangeActivity(active.id, nextActivity.id)
                                                    else selectedActivityIds[station.id] = nextActivity.id
                                                }
                                            },
                                            fontSize = 9.sp,
                                            color = PlusZoneColors.MutedInk,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Icon(
                                                Icons.Default.Remove,
                                                contentDescription = "Decrease ${station.name}",
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .clickable(
                                                        enabled = active != null && (isTimed || active.matchCount > 0)
                                                    ) {
                                                        if (active != null) {
                                                            if (isTimed) onAdjustMinutes(active.id, -1)
                                                            else onAdjustMatches(active.id, -1)
                                                        }
                                                    }
                                            )
                                            Text(
                                                text = if (active == null) "0" else if (isTimed) {
                                                    BillingEngine.formatDuration(liveSeconds)
                                                } else {
                                                    active.matchCount.toString()
                                                },
                                                modifier = Modifier.clickable(enabled = active == null) {
                                                    if (currentActivity != null) {
                                                        submitQuickStart(
                                                            station.id,
                                                            currentActivity.id,
                                                            if (currentActivity.billingMode == BillingMode.TIME) 0 else 1
                                                        )
                                                    }
                                                },
                                                fontSize = if (isTimed && active != null) 10.sp else 14.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = if (active?.status == SessionStatus.ALARM_DUE) PlusZoneColors.Crimson else stateColor,
                                                maxLines = 1
                                            )
                                            Icon(
                                                Icons.Default.Add,
                                                contentDescription = "Increase ${station.name}",
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .clickable {
                                                        if (active != null) {
                                                            if (isTimed) onAdjustMinutes(active.id, 1)
                                                            else onAdjustMatches(active.id, 1)
                                                        } else if (currentActivity != null) {
                                                            submitQuickStart(
                                                                station.id,
                                                                currentActivity.id,
                                                                if (currentActivity.billingMode == BillingMode.TIME) 0 else 1
                                                            )
                                                        }
                                                    }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        repeat(3 - rowStations.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }

            if (showOptions) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = prepaidText,
                        onValueChange = { prepaidText = it },
                        label = { Text("Prepaid ($currency)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = backdateMinutesAgo,
                        onValueChange = { backdateMinutesAgo = it },
                        label = { Text("Started earlier (min)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        modifier = Modifier.weight(1f)
                    )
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
    onStartSession: (activityId: String?, initialMatches: Int, prepaidEtb: Double) -> Unit,
    onAdjustMatches: (sessionId: String, delta: Int, backdatedMs: Long?) -> Unit,
    onToggleStartPause: (String) -> Unit,
    onAdjustMinutes: (String, Int) -> Unit,
    onSwitchBillingMode: (String, ActiveBillingMode) -> Unit,
    onChangeActivity: (String, String) -> Unit,
    onMoveStation: (String, String) -> Unit,
    onAddPrepaid: (String, Double) -> Unit,
    onStopAlarm: (String) -> Unit,
    onAddExtra: (String, String, ExtraCategory, Int, Double) -> Unit,
    onRemoveExtra: (String) -> Unit,
    onUpdateVersus: (String, PlayerMode, LoserPaysTarget) -> Unit,
    onCheckout: (String) -> Unit
) {
    val session = sessionWithExtras?.session
    val isAlarm = session?.status == SessionStatus.ALARM_DUE
    val cardAccent = when (session?.status) {
        SessionStatus.ALARM_DUE -> PlusZoneColors.Crimson
        SessionStatus.PAUSED -> PlusZoneColors.Blue
        SessionStatus.RUNNING -> if (session.activeBillingMode == ActiveBillingMode.TIME) PlusZoneColors.Amber else PlusZoneColors.Emerald
        else -> PlusZoneColors.Emerald
    }

    var showPrepaidDialog by remember { mutableStateOf(false) }
    var showTimeAdjustDialog by remember { mutableStateOf(false) }
    var showExtraDialog by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showActivityMenu by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .drawWithContent {
                drawContent()
                drawLine(
                    color = cardAccent,
                    start = Offset(2.5.dp.toPx(), 12.dp.toPx()),
                    end = Offset(2.5.dp.toPx(), size.height - 12.dp.toPx()),
                    strokeWidth = 5.dp.toPx()
                )
            },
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
                val chosenAct = stationActivities.find { it.id == chosenActId } ?: stationActivities.firstOrNull()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(station.name, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = PlusZoneColors.DeepInk)
                        Text("Free • Select game to start", fontSize = 12.sp, color = PlusZoneColors.MutedInk)
                    }
                    Surface(
                        color = PlusZoneColors.EmeraldSoft,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, PlusZoneColors.BorderMint)
                    ) {
                        Text(
                            text = "FREE",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = PlusZoneColors.Emerald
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

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (chosenAct?.billingMode != BillingMode.TIME) {
                        Button(
                            onClick = { onStartSession(chosenAct?.id, 1, 0.0) },
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Emerald),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.SportsEsports, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Start + 1 Match")
                        }
                    }
                    Button(
                        onClick = { onStartSession(chosenAct?.id, 0, 0.0) },
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Blue),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Start Timer")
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
                                    SessionStatus.RUNNING -> if (session.activeBillingMode == ActiveBillingMode.TIME) PlusZoneColors.AmberSoft else PlusZoneColors.EmeraldSoft
                                    SessionStatus.PAUSED -> PlusZoneColors.BlueSoft
                                    SessionStatus.ALARM_DUE -> PlusZoneColors.Crimson
                                    else -> PlusZoneColors.AmberSoft
                                },
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = when (session.status) {
                                        SessionStatus.RUNNING -> "IN USE"
                                        SessionStatus.PAUSED -> "PAUSED"
                                        SessionStatus.ALARM_DUE -> "TIME'S UP"
                                        else -> session.status.label.uppercase()
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = when (session.status) {
                                        SessionStatus.RUNNING -> if (session.activeBillingMode == ActiveBillingMode.TIME) PlusZoneColors.Amber else PlusZoneColors.Emerald
                                        SessionStatus.PAUSED -> PlusZoneColors.Blue
                                        SessionStatus.ALARM_DUE -> Color.White
                                        else -> PlusZoneColors.Amber
                                    }
                                )
                            }
                        }
                        Box {
                            Text(
                                text = "${session.activityNameSnapshot} • ${session.sessionCode} ▾",
                                fontSize = 12.sp,
                                color = PlusZoneColors.Blue,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { showActivityMenu = true }.padding(vertical = 4.dp)
                            )
                            DropdownMenu(expanded = showActivityMenu, onDismissRequest = { showActivityMenu = false }) {
                                stationActivities.forEach { act ->
                                    DropdownMenuItem(
                                        text = { Text(act.name) },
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

                // Prepaid status bar
                if (session.prepaidLimitSeconds > 0L) {
                    val remainingSecs = BillingEngine.calculateRemainingPrepaidSeconds(
                        session.prepaidLimitSeconds, liveTotalSecs
                    )
                    val progress = (liveTotalSecs.toFloat() / session.prepaidLimitSeconds.toFloat()).coerceIn(0f, 1f)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PlusZoneColors.BlueSoft, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                text = "Prepaid: ${BillingEngine.formatEtb(session.prepaidDepositEtb, settings.currency)}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = PlusZoneColors.Blue
                            )
                            Text(
                                text = if (remainingSecs > 0L) "Remaining: ${BillingEngine.formatDuration(remainingSecs)}" else "PREPAID EXPIRED!",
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

                // Match counter & timer controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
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

                    Button(
                        onClick = { onToggleStartPause(session.id) },
                        modifier = Modifier.heightIn(min = 44.dp),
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
                        Text(if (session.status == SessionStatus.RUNNING) "Pause" else "Start")
                    }
                }

                // Minute adjustments + secondary actions
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(onClick = { onAdjustMinutes(session.id, -1) }, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text("-1m")
                    }
                    OutlinedButton(onClick = { onAdjustMinutes(session.id, 1) }, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text("+1m")
                    }
                    OutlinedButton(onClick = { onAdjustMinutes(session.id, 5) }, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text("+5m")
                    }
                    OutlinedButton(onClick = { showTimeAdjustDialog = true }, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text("Custom ±m")
                    }
                    OutlinedButton(onClick = { showPrepaidDialog = true }, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text("Prepaid")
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
                    Text("Quick Extra:", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PlusZoneColors.MutedInk)
                    quickExtras.forEach { amt ->
                        AssistChip(
                            onClick = {
                                onAddExtra(session.id, "Quick Extra ${amt.toInt()}", ExtraCategory.EXTRA_FEE, 1, amt)
                            },
                            modifier = Modifier.heightIn(min = 44.dp),
                            label = { Text("+${amt.toInt()} ${settings.currency}") }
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
            onAddDeposit = { amount ->
                onAddPrepaid(session.id, amount)
                showPrepaidDialog = false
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
    onAddDeposit: (Double) -> Unit
) {
    var amountText by remember { mutableStateOf("") }
    val rate = if (session.snapshotTimedPriceEtb > 0.0) session.snapshotTimedPriceEtb else session.snapshotPricePerGameEtb
    val parsed = amountText.toDoubleOrNull() ?: 0.0
    val previewMinutes = BillingEngine.calculatePrepaidMinutesPreview(parsed, rate, session.snapshotIntervalMinutes)
    val quickDeposits = settings.quickDepositAmountsCsv.split(",").mapNotNull { it.trim().toDoubleOrNull() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Prepaid Deposit • ${session.stationNameSnapshot}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickDeposits.forEach { amt ->
                        FilledTonalButton(onClick = { onAddDeposit(amt) }, modifier = Modifier.heightIn(min = 44.dp)) {
                            Text("${amt.toInt()} ${settings.currency}")
                        }
                    }
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Custom Deposit (${settings.currency})") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (parsed > 0.0) onAddDeposit(parsed) }),
                    modifier = Modifier.fillMaxWidth()
                )
                if (parsed > 0.0) {
                    Text(
                        text = "Live preview: ${BillingEngine.formatEtb(parsed, settings.currency)} = $previewMinutes minutes",
                        color = PlusZoneColors.Blue,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        confirmButton = {
            Button(enabled = parsed > 0.0, onClick = { onAddDeposit(parsed) }) { Text("Add Deposit") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CustomTimeAdjustDialog(
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit
) {
    var minutesText by remember { mutableStateOf("") }
    val parsed = minutesText.toIntOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom Time Adjustment") },
        text = {
            OutlinedTextField(
                value = minutesText,
                onValueChange = { minutesText = it },
                label = { Text("Signed minutes (e.g. +10 or -5)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (parsed != null && parsed != 0) onApply(parsed) }),
                modifier = Modifier.fillMaxWidth()
            )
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

    fun submit() {
        val qty = qtyText.toIntOrNull() ?: 1
        val price = priceText.toDoubleOrNull() ?: return
        if (name.isNotBlank() && qty > 0 && price >= 0.0) {
            onAdd(name, category, qty, price)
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
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank() && (priceText.toDoubleOrNull() ?: -1.0) >= 0.0,
                onClick = { submit() }
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
