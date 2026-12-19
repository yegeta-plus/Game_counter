package com.pluszone.gamecounter.ui.history

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pluszone.gamecounter.core.billing.BillingEngine
import com.pluszone.gamecounter.core.domain.SessionStatus
import com.pluszone.gamecounter.data.database.AuditLogEntity
import com.pluszone.gamecounter.data.database.SessionEntity
import com.pluszone.gamecounter.data.database.SettingsEntity
import com.pluszone.gamecounter.data.database.WalletEntity
import com.pluszone.gamecounter.data.repository.GameCounterRepository
import com.pluszone.gamecounter.ui.theme.PlusZoneColors
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun HistoryScreen(
    repository: GameCounterRepository,
    modifier: Modifier = Modifier
) {
    val sessions by repository.allSessions.collectAsState(initial = emptyList())
    val auditLogs by repository.auditLogs.collectAsState(initial = emptyList())
    val wallets by repository.wallets.collectAsState(initial = emptyList())
    val settings by repository.settings.collectAsState(initial = SettingsEntity())
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    var searchQuery by remember { mutableStateOf("") }
    var dateFilter by remember { mutableStateOf("") } // yyyyMMdd or yyyy-MM-dd
    var stationFilter by remember { mutableStateOf<String?>(null) }
    var activityFilter by remember { mutableStateOf<String?>(null) }
    var customerFilter by remember { mutableStateOf<String?>(null) }
    var statusFilter by remember { mutableStateOf<SessionStatus?>(null) }
    val hasAnyFilter = searchQuery.isNotBlank() || dateFilter.isNotBlank() ||
        stationFilter != null || activityFilter != null || customerFilter != null || statusFilter != null

    var editingSession by remember { mutableStateOf<SessionEntity?>(null) }
    var viewingAuditSessionId by remember { mutableStateOf<String?>(null) }

    val uniqueStations = remember(sessions) { sessions.map { it.session.stationNameSnapshot }.distinct() }
    val uniqueActivities = remember(sessions) { sessions.map { it.session.activityNameSnapshot }.distinct() }
    val uniqueCustomers = remember(sessions) { sessions.mapNotNull { it.session.customerNameSnapshot }.filter { it.isNotBlank() }.distinct() }

    val normalizedDate = dateFilter.replace("-", "").trim()
    val filtered = remember(sessions, searchQuery, normalizedDate, stationFilter, activityFilter, customerFilter, statusFilter) {
        sessions.filter { wrapper ->
            val s = wrapper.session
            val q = searchQuery.trim().lowercase()
            val matchesQuery = q.isEmpty() ||
                s.sessionCode.lowercase().contains(q) ||
                s.stationNameSnapshot.lowercase().contains(q) ||
                s.activityNameSnapshot.lowercase().contains(q) ||
                (s.customerNameSnapshot?.lowercase()?.contains(q) == true)
            val matchesDate = normalizedDate.isEmpty() || s.dateKey.contains(normalizedDate)
            val matchesStation = stationFilter == null || s.stationNameSnapshot == stationFilter
            val matchesActivity = activityFilter == null || s.activityNameSnapshot == activityFilter
            val matchesCustomer = customerFilter == null || s.customerNameSnapshot == customerFilter
            val matchesStatus = statusFilter == null || s.status == statusFilter
            matchesQuery && matchesDate && matchesStation && matchesActivity && matchesCustomer && matchesStatus
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = PlusZoneColors.MintWhite,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("History & Audit", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = PlusZoneColors.DeepInk)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (hasAnyFilter) {
                        TextButton(onClick = {
                            searchQuery = ""
                            dateFilter = ""
                            stationFilter = null
                            activityFilter = null
                            customerFilter = null
                            statusFilter = null
                        }) { Text("Clear", color = PlusZoneColors.Crimson) }
                    }
                    TextButton(onClick = { viewingAuditSessionId = "ALL" }) {
                        Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("All Audit (${auditLogs.size})")
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Search code, game, customer") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                        modifier = Modifier.weight(1.4f)
                    )
                    OutlinedTextField(
                        value = dateFilter,
                        onValueChange = { dateFilter = it },
                        label = { Text("Date YYYYMMDD") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        modifier = Modifier.weight(1f)
                    )
                }

                // Status chips
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = statusFilter == null, onClick = { statusFilter = null }, label = { Text("All Status") })
                    listOf(
                        SessionStatus.PAID,
                        SessionStatus.PARTIALLY_PAID,
                        SessionStatus.UNPAID,
                        SessionStatus.RUNNING,
                        SessionStatus.PAUSED
                    ).forEach { st ->
                        FilterChip(selected = statusFilter == st, onClick = { statusFilter = if (statusFilter == st) null else st }, label = { Text(st.label) })
                    }
                }

                // Station, Activity, Customer chips
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    uniqueStations.forEach { st ->
                        FilterChip(selected = stationFilter == st, onClick = { stationFilter = if (stationFilter == st) null else st }, label = { Text(st) })
                    }
                    uniqueActivities.forEach { act ->
                        FilterChip(selected = activityFilter == act, onClick = { activityFilter = if (activityFilter == act) null else act }, label = { Text(act) })
                    }
                    uniqueCustomers.forEach { cust ->
                        FilterChip(selected = customerFilter == cust, onClick = { customerFilter = if (customerFilter == cust) null else cust }, label = { Text(cust) })
                    }
                }
            }
        }

        items(filtered, key = { it.session.id }) { wrapper ->
            val s = wrapper.session
            val sessionAudits = auditLogs.filter { it.sessionId == s.id }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = PlusZoneColors.CardWhite,
                border = BorderStroke(1.dp, PlusZoneColors.BorderMint),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${s.sessionCode} • ${s.stationNameSnapshot}", fontWeight = FontWeight.ExtraBold, color = PlusZoneColors.DeepInk)
                            Text("${s.activityNameSnapshot} • Stations: ${s.stationsUsedCsv}", fontSize = 12.sp, color = PlusZoneColors.MutedInk)
                        }
                        Surface(
                            color = when (s.status) {
                                SessionStatus.PAID -> PlusZoneColors.EmeraldSoft
                                SessionStatus.UNPAID, SessionStatus.ALARM_DUE -> PlusZoneColors.CrimsonSoft
                                else -> PlusZoneColors.AmberSoft
                            },
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = s.status.label,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = when (s.status) {
                                    SessionStatus.PAID -> PlusZoneColors.Emerald
                                    SessionStatus.UNPAID, SessionStatus.ALARM_DUE -> PlusZoneColors.Crimson
                                    else -> PlusZoneColors.Amber
                                }
                            )
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "${s.matchCount} games • ${BillingEngine.formatDuration(s.accumulatedActiveSeconds)} • ${s.loserPaysTarget.label}",
                            fontSize = 12.sp,
                            color = PlusZoneColors.DeepInk
                        )
                        Text(
                            text = BillingEngine.formatEtb(s.finalTotalEtb, settings.currency),
                            fontWeight = FontWeight.ExtraBold,
                            color = PlusZoneColors.Emerald
                        )
                    }

                    if (!s.customerNameSnapshot.isNullOrBlank() || s.outstandingBalanceEtb > 0.009) {
                        Text(
                            text = "Customer: ${s.customerNameSnapshot ?: "—"} • Paid: ${BillingEngine.formatEtb(s.amountPaidEtb, settings.currency)} • Due: ${BillingEngine.formatEtb(s.outstandingBalanceEtb, settings.currency)}",
                            fontSize = 12.sp,
                            color = if (s.outstandingBalanceEtb > 0.009) PlusZoneColors.Crimson else PlusZoneColors.MutedInk
                        )
                    }

                    if (!s.status.isActive) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { editingSession = s },
                                modifier = Modifier.heightIn(min = 44.dp)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Correct Session")
                            }
                            if (sessionAudits.isNotEmpty()) {
                                TextButton(
                                    onClick = { viewingAuditSessionId = s.id },
                                    modifier = Modifier.heightIn(min = 44.dp)
                                ) {
                                    Text("Audit (${sessionAudits.size})", color = PlusZoneColors.Blue)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }

    editingSession?.let { s ->
        PostFinishCorrectionDialog(
            session = s,
            wallets = wallets,
            currency = settings.currency,
            onDismiss = { editingSession = null },
            onSave = { matches, mins, extras, totalOverride, walletId, status, reason ->
                scope.launch {
                    repository.applyPostFinishCorrection(
                        sessionId = s.id,
                        newMatchCount = matches,
                        newActiveMinutes = mins,
                        newExtrasTotalEtb = extras,
                        newManualTotalEtb = totalOverride,
                        newWalletId = walletId,
                        newStatus = status,
                        reasonSummary = reason
                    ).onSuccess {
                        editingSession = null
                        snackbarHostState.showSnackbar("Correction saved & logged.")
                    }.onFailure { err ->
                        snackbarHostState.showSnackbar(err.message ?: "Correction failed.")
                    }
                }
            }
        )
    }

    viewingAuditSessionId?.let { filterId ->
        val logs = if (filterId == "ALL") auditLogs else auditLogs.filter { it.sessionId == filterId }
        AuditLogDialog(logs = logs, onDismiss = { viewingAuditSessionId = null })
    }
}

@Composable
private fun PostFinishCorrectionDialog(
    session: SessionEntity,
    wallets: List<WalletEntity>,
    currency: String,
    onDismiss: () -> Unit,
    onSave: (Int, Long, Double, Double?, String?, SessionStatus, String) -> Unit
) {
    var matchesText by remember { mutableStateOf(session.matchCount.toString()) }
    var minutesText by remember { mutableStateOf((session.accumulatedActiveSeconds / 60).toString()) }
    var extrasText by remember { mutableStateOf(session.extrasTotalEtb.toString()) }
    var totalOverrideText by remember { mutableStateOf(session.manualTotalOverrideEtb?.toString().orEmpty()) }
    var selectedWalletId by remember { mutableStateOf(session.primaryWalletId) }
    var selectedStatus by remember { mutableStateOf(session.status) }
    var reason by remember { mutableStateOf("") }

    fun submit() {
        val matches = matchesText.toIntOrNull() ?: session.matchCount
        val mins = minutesText.toLongOrNull() ?: (session.accumulatedActiveSeconds / 60)
        val extras = extrasText.toDoubleOrNull() ?: session.extrasTotalEtb
        val override = totalOverrideText.toDoubleOrNull()
        onSave(matches, mins, extras, override, selectedWalletId, selectedStatus, reason)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Correct ${session.sessionCode}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Every change creates an immutable audit log entry.", fontSize = 12.sp, color = PlusZoneColors.MutedInk)
                if (session.lockedSegmentChargeEtb > 0.0) {
                    Text(
                        "Prior mode-switch charge (${BillingEngine.formatEtb(session.lockedSegmentChargeEtb, currency)}) is preserved unless Total Override is set.",
                        fontSize = 11.sp,
                        color = PlusZoneColors.Blue
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = matchesText,
                        onValueChange = { matchesText = it },
                        label = { Text("Matches") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = minutesText,
                        onValueChange = { minutesText = it },
                        label = { Text("Minutes") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = extrasText,
                        onValueChange = { extrasText = it },
                        label = { Text("Extras ($currency)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = totalOverrideText,
                        onValueChange = { totalOverrideText = it },
                        label = { Text("Total Override") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    wallets.forEach { w ->
                        FilterChip(selected = selectedWalletId == w.id, onClick = { selectedWalletId = w.id }, label = { Text(w.name) })
                    }
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(SessionStatus.PAID, SessionStatus.PARTIALLY_PAID, SessionStatus.UNPAID).forEach { st ->
                        FilterChip(selected = selectedStatus == st, onClick = { selectedStatus = st }, label = { Text(st.label) })
                    }
                }
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Correction Reason") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = { Button(onClick = { submit() }) { Text("Save Correction") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AuditLogDialog(logs: List<AuditLogEntity>, onDismiss: () -> Unit) {
    val formatter = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Immutable Audit Log") },
        text = {
            if (logs.isEmpty()) {
                Text("No audit entries recorded.")
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(logs, key = { it.id }) { log ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = PlusZoneColors.MintWhite,
                            border = BorderStroke(1.dp, PlusZoneColors.BorderMint)
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("${log.sessionCode} • ${log.action}", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = PlusZoneColors.DeepInk)
                                Text(formatter.format(Instant.ofEpochMilli(log.timestampMs)), fontSize = 11.sp, color = PlusZoneColors.MutedInk)
                                Text("Before: ${log.previousValue}", fontSize = 11.sp, color = PlusZoneColors.Crimson)
                                Text("After: ${log.newValue}", fontSize = 11.sp, color = PlusZoneColors.Emerald)
                                Text(log.summary, fontSize = 12.sp, color = PlusZoneColors.DeepInk)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
