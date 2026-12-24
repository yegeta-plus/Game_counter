package com.pluszone.gamecounter.ui.settings

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.pluszone.gamecounter.backup.BackupManager
import com.pluszone.gamecounter.backup.BackupPreview
import com.pluszone.gamecounter.core.domain.*
import com.pluszone.gamecounter.data.database.*
import com.pluszone.gamecounter.data.repository.GameCounterRepository
import com.pluszone.gamecounter.data.repository.PreferencesStore
import com.pluszone.gamecounter.integrations.erp.ErpSyncManager
import com.pluszone.gamecounter.services.overlay.FloatingBubbleService
import com.pluszone.gamecounter.ui.theme.PlusZoneColors
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun SettingsScreen(
    repository: GameCounterRepository,
    preferencesStore: PreferencesStore,
    backupManager: BackupManager,
    erpSyncManager: ErpSyncManager,
    onOpenCustomers: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by repository.settings.collectAsState(initial = SettingsEntity())
    val stations by repository.stations.collectAsState(initial = emptyList())
    val activities by repository.activities.collectAsState(initial = emptyList())
    val wallets by repository.wallets.collectAsState(initial = emptyList())
    val erpQueue by repository.erpQueue.collectAsState(initial = emptyList())
    val savedApiKey by preferencesStore.erpApiKey.collectAsState(initial = "")

    var businessName by remember(settings.businessName) { mutableStateOf(settings.businessName) }
    var currency by remember(settings.currency) { mutableStateOf(settings.currency) }
    var intervalText by remember(settings.timedIntervalMinutes) { mutableStateOf(settings.timedIntervalMinutes.toString()) }
    var quickExtrasCsv by remember(settings.quickExtraAmountsCsv) { mutableStateOf(settings.quickExtraAmountsCsv) }
    var quickDepositsCsv by remember(settings.quickDepositAmountsCsv) { mutableStateOf(settings.quickDepositAmountsCsv) }

    var erpUrl by remember(settings.erpBaseUrl) { mutableStateOf(settings.erpBaseUrl) }
    var erpToken by remember(savedApiKey) { mutableStateOf(savedApiKey) }

    var editingActivity by remember { mutableStateOf<ActivityEntity?>(null) }
    var addingActivityForStationId by remember { mutableStateOf<String?>(null) }
    var addingStation by remember { mutableStateOf(false) }
    var addingWallet by remember { mutableStateOf(false) }
    var restorePreview by remember { mutableStateOf<BackupPreview?>(null) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }

    val createBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val jsonContent = pendingExportJson ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            scope.launch {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(jsonContent.toByteArray(Charsets.UTF_8))
                    }
                }.onSuccess {
                    snackbarHostState.showSnackbar("Backup JSON saved.")
                }.onFailure {
                    snackbarHostState.showSnackbar("Failed to save backup: ${it.message}")
                }
            }
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val raw = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                if (raw.isNullOrBlank()) {
                    snackbarHostState.showSnackbar("Could not read backup file.")
                } else {
                    backupManager.previewBackup(raw)
                        .onSuccess { restorePreview = it }
                        .onFailure { snackbarHostState.showSnackbar("Invalid backup JSON: ${it.message}") }
                }
            }
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        scope.launch {
            snackbarHostState.showSnackbar(
                if (granted) "Notifications granted." else "Notifications denied — enable in Android Settings."
            )
        }
    }

    fun saveBusinessConfig() {
        val parsedInterval = intervalText.toIntOrNull()
        if (parsedInterval == null || parsedInterval !in 1..180) {
            scope.launch { snackbarHostState.showSnackbar("Timed interval must be between 1 and 180 minutes.") }
            return
        }
        scope.launch {
            repository.updateSettings(
                settings.copy(
                    businessName = businessName.ifBlank { "PlusZone" },
                    currency = currency.ifBlank { "ETB" },
                    timedIntervalMinutes = parsedInterval,
                    quickExtraAmountsCsv = quickExtrasCsv,
                    quickDepositAmountsCsv = quickDepositsCsv
                )
            )
            snackbarHostState.showSnackbar("Business settings saved.")
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = PlusZoneColors.MintWhite,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = PlusZoneColors.DeepInk)
                    OutlinedButton(onClick = onOpenCustomers, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text("Customer Directory")
                    }
                }
            }

            // 1. Business Config
            item {
                SectionCard("Business & Billing Rules") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = businessName,
                            onValueChange = { businessName = it },
                            label = { Text("Business Name") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1.4f)
                        )
                        OutlinedTextField(
                            value = currency,
                            onValueChange = { currency = it },
                            label = { Text("Currency") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            modifier = Modifier.weight(0.8f)
                        )
                    }
                    OutlinedTextField(
                        value = intervalText,
                        onValueChange = { intervalText = it },
                        label = { Text("Timed Interval (minutes)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = quickExtrasCsv,
                        onValueChange = { quickExtrasCsv = it },
                        label = { Text("Quick Extra Amounts (CSV)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = quickDepositsCsv,
                        onValueChange = { quickDepositsCsv = it },
                        label = { Text("Quick Prepaid Amounts (CSV)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { saveBusinessConfig() }),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text("Rounding Policy", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = PlusZoneColors.DeepInk)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RoundingPolicy.entries.forEach { policy ->
                            FilterChip(
                                selected = settings.roundingPolicy == policy,
                                onClick = { scope.launch { repository.updateSettings(settings.copy(roundingPolicy = policy)) } },
                                modifier = Modifier.heightIn(min = 44.dp),
                                label = { Text(policy.label) }
                            )
                        }
                    }
                    Text(settings.roundingPolicy.description, fontSize = 12.sp, color = PlusZoneColors.MutedInk)

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Auto-start timer on first add", modifier = Modifier.weight(1f), fontSize = 14.sp)
                        Switch(
                            checked = settings.autoStartTimerOnFirstAdd,
                            onCheckedChange = { checked ->
                                scope.launch { repository.updateSettings(settings.copy(autoStartTimerOnFirstAdd = checked)) }
                            }
                        )
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Floating Bubble Overlay", modifier = Modifier.weight(1f), fontSize = 14.sp)
                        Switch(
                            checked = settings.floatingBubbleEnabled,
                            onCheckedChange = { checked ->
                                scope.launch {
                                    repository.updateSettings(settings.copy(floatingBubbleEnabled = checked))
                                    val svcIntent = Intent(context, FloatingBubbleService::class.java)
                                    if (checked) {
                                        if (Settings.canDrawOverlays(context)) {
                                            runCatching { ContextCompat.startForegroundService(context, svcIntent) }
                                        } else {
                                            snackbarHostState.showSnackbar("Enable 'Display Over Other Apps' below to show the bubble.")
                                        }
                                    } else {
                                        runCatching { context.stopService(svcIntent) }
                                    }
                                }
                            }
                        )
                    }

                    Button(
                        onClick = { saveBusinessConfig() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Emerald)
                    ) { Text("Save Business Settings") }
                }
            }

            // 2. Stations & Pricing
            item {
                SectionCard("Stations, Activities & Pricing") {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("${stations.size} Stations Configured", fontSize = 13.sp, color = PlusZoneColors.MutedInk)
                        OutlinedButton(onClick = { addingStation = true }, modifier = Modifier.heightIn(min = 44.dp)) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add Station")
                        }
                    }

                    stations.forEach { st ->
                        val stActivities = activities.filter { it.stationId == st.id }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = PlusZoneColors.MintWhite,
                            border = BorderStroke(1.dp, PlusZoneColors.BorderMint),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(st.name, fontWeight = FontWeight.ExtraBold, color = PlusZoneColors.DeepInk)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TextButton(onClick = { addingActivityForStationId = st.id }) { Text("+ Game") }
                                        Switch(
                                            checked = st.isEnabled,
                                            onCheckedChange = { enabled -> scope.launch { repository.saveStation(st.copy(isEnabled = enabled)) } }
                                        )
                                    }
                                }
                                stActivities.forEach { act ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${act.name} (${act.type.label} • ${act.billingMode.label})", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                "Game: ${act.pricePerGameEtb} ${settings.currency} | Timed: ${act.timedPricePerIntervalEtb} ${settings.currency}/${settings.timedIntervalMinutes}m",
                                                fontSize = 11.sp,
                                                color = PlusZoneColors.MutedInk
                                            )
                                        }
                                        IconButton(onClick = { editingActivity = act }) {
                                            Icon(Icons.Default.Edit, contentDescription = "Edit Activity", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Payment Wallets
            item {
                SectionCard("Payment Wallets") {
                    wallets.forEach { w ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                Text(w.name, fontWeight = FontWeight.Bold)
                                Text(
                                    "${if (w.isDigital) "Digital" else "Cash"}${if (w.isErpConnected) " • ERP" else ""}",
                                    fontSize = 12.sp,
                                    color = PlusZoneColors.MutedInk
                                )
                            }
                            Switch(
                                checked = w.isEnabled,
                                onCheckedChange = { enabled -> scope.launch { repository.saveWallet(w.copy(isEnabled = enabled)) } }
                            )
                        }
                    }
                    OutlinedButton(onClick = { addingWallet = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)) {
                        Text("+ Add Custom / ERP Wallet")
                    }
                }
            }

            // 4. Native Permissions & Background Alarm Guide
            item {
                val hasOverlay = Settings.canDrawOverlays(context)
                val hasNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                } else true
                val hasExactAlarm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
                } else true
                val hasFullScreenIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true
                } else true
                val isBatteryExempt = context.getSystemService(PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(context.packageName) == true

                SectionCard("Permissions & Background Reliability") {
                    PermissionRow("Display Over Other Apps (Outside-App Bubble)", hasOverlay) {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                            )
                        }.onFailure {
                            scope.launch { snackbarHostState.showSnackbar("Open Android Settings to allow overlay permission.") }
                        }
                    }
                    PermissionRow("Notifications & Alerts", hasNotifications) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifications) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                )
                            }.onFailure {
                                scope.launch { snackbarHostState.showSnackbar("Open Android Settings to manage notifications.") }
                            }
                        }
                    }
                    PermissionRow("Lock-Screen Alarms (Full-Screen Display)", hasFullScreenIntent) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                            }.onFailure {
                                scope.launch { snackbarHostState.showSnackbar("Open Android Settings → Special app access → Full-screen intents.") }
                            }
                        } else {
                            scope.launch { snackbarHostState.showSnackbar("Lock-screen full-screen alarms are enabled automatically on this Android version.") }
                        }
                    }
                    PermissionRow("Exact Alarms (Prepaid Time's Up)", hasExactAlarm) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
                                )
                            }.onFailure {
                                scope.launch { snackbarHostState.showSnackbar("Open Android Settings to allow exact alarms.") }
                            }
                        } else {
                            scope.launch { snackbarHostState.showSnackbar("Exact alarms are enabled automatically on this Android version.") }
                        }
                    }
                    PermissionRow("Battery Optimization Exemption", isBatteryExempt) {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                            )
                        }.onFailure {
                            scope.launch { snackbarHostState.showSnackbar("Open Android Battery Settings to set Unrestricted.") }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                                val ringtone = uri?.let { RingtoneManager.getRingtone(context, it) }
                                if (ringtone == null) {
                                    scope.launch { snackbarHostState.showSnackbar("No default alarm sound configured on device.") }
                                } else {
                                    ringtone.play()
                                    scope.launch {
                                        kotlinx.coroutines.delay(2000L)
                                        runCatching { ringtone.stop() }
                                    }
                                }
                            }.onFailure {
                                scope.launch { snackbarHostState.showSnackbar("Could not preview alarm sound.") }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                    ) {
                        Icon(Icons.Default.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Test Alarm Sound (2s)")
                    }
                    Text(
                        text = "Note: Some OEM skins (Xiaomi MIUI, Huawei EMUI, Oppo/Vivo, Samsung OneUI) aggressively freeze background services unless Autostart / Unrestricted Battery is enabled manually in device settings.",
                        fontSize = 11.sp,
                        color = PlusZoneColors.MutedInk
                    )
                }
            }

            // 5. JSON Backup & Restore
            item {
                SectionCard("Backup & Restore (JSON)") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                scope.launch {
                                    backupManager.exportBackupJson().onSuccess { (rawJson, meta) ->
                                        pendingExportJson = rawJson
                                        createBackupLauncher.launch("pluszone_backup_${meta.exportedAtMs}.json")
                                    }.onFailure {
                                        snackbarHostState.showSnackbar("Export failed: ${it.message}")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Blue)
                        ) { Text("Export JSON") }
                        OutlinedButton(
                            onClick = { openBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                        ) { Text("Import JSON") }
                    }
                }
            }

            // 6. Optional Plus Game Zone ERP (Disconnected by default)
            item {
                SectionCard("Plus Game Zone ERP (Optional)") {
                    Text(
                        text = if (settings.erpEnabled) "Status: Connected (${erpQueue.count { it.status == ErpSyncStatus.PENDING }} pending)" else "Status: Disconnected (Offline-first active)",
                        fontWeight = FontWeight.Bold,
                        color = if (settings.erpEnabled) PlusZoneColors.Emerald else PlusZoneColors.MutedInk,
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = erpUrl,
                        onValueChange = { erpUrl = it },
                        label = { Text("ERP Base URL (e.g. https://erp.pluszone.et)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = erpToken,
                        onValueChange = { erpToken = it },
                        label = { Text("Runtime API Token (stored locally)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            val clean = erpUrl.trim()
                            if (!clean.startsWith("https://") && !clean.startsWith("http://")) {
                                scope.launch { snackbarHostState.showSnackbar("Enter a valid http(s) ERP URL first.") }
                            } else {
                                scope.launch {
                                    preferencesStore.saveErpApiKey(erpToken)
                                    repository.updateSettings(settings.copy(erpEnabled = true, erpBaseUrl = clean))
                                    snackbarHostState.showSnackbar("ERP settings saved & connected.")
                                }
                            }
                        }),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                val clean = erpUrl.trim()
                                if (!clean.startsWith("https://") && !clean.startsWith("http://")) {
                                    scope.launch { snackbarHostState.showSnackbar("Enter a valid http(s) ERP URL first.") }
                                } else {
                                    scope.launch {
                                        preferencesStore.saveErpApiKey(erpToken)
                                        repository.updateSettings(settings.copy(erpEnabled = true, erpBaseUrl = clean))
                                        snackbarHostState.showSnackbar("ERP connected. Conflict policy: Local DB Authoritative.")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Emerald)
                        ) { Text("Connect") }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    erpSyncManager.testConnection(erpUrl, erpToken)
                                        .onSuccess { snackbarHostState.showSnackbar(it) }
                                        .onFailure { snackbarHostState.showSnackbar("Connection error: ${it.message}") }
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                        ) { Text("Test") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                scope.launch {
                                    val res = erpSyncManager.sendNow()
                                    snackbarHostState.showSnackbar(res.message)
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Blue)
                        ) { Text("Send Now") }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    repository.updateSettings(settings.copy(erpEnabled = false))
                                    snackbarHostState.showSnackbar("ERP disconnected.")
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                        ) { Text("Disconnect") }
                    }
                }
            }
        }
    }

    if (addingStation) {
        AddStationDialog(
            nextOrder = stations.size + 1,
            onDismiss = { addingStation = false },
            onSave = { name ->
                scope.launch {
                    repository.saveStation(StationEntity(id = "st_${UUID.randomUUID().toString().take(8)}", name = name, sortOrder = stations.size + 1))
                    addingStation = false
                }
            }
        )
    }

    editingActivity?.let { act ->
        ActivityEditorDialog(
            initial = act,
            currency = settings.currency,
            onDismiss = { editingActivity = null },
            onSave = { updated ->
                scope.launch {
                    repository.saveActivity(updated)
                    editingActivity = null
                }
            },
            onDelete = {
                scope.launch {
                    val remaining = activities.count { it.stationId == act.stationId && it.id != act.id && it.isEnabled }
                    if (remaining == 0) {
                        snackbarHostState.showSnackbar("Keep at least 1 enabled activity on this station.")
                    } else {
                        repository.deleteActivity(act)
                        editingActivity = null
                    }
                }
            }
        )
    }

    addingActivityForStationId?.let { stId ->
        ActivityEditorDialog(
            initial = ActivityEntity(
                id = "act_${UUID.randomUUID().toString().take(8)}",
                stationId = stId,
                name = "",
                type = ActivityType.CUSTOM,
                billingMode = BillingMode.BOTH,
                pricePerGameEtb = 20.0,
                timedPricePerIntervalEtb = 20.0
            ),
            currency = settings.currency,
            onDismiss = { addingActivityForStationId = null },
            onSave = { created ->
                scope.launch {
                    repository.saveActivity(created)
                    addingActivityForStationId = null
                }
            },
            onDelete = null
        )
    }

    if (addingWallet) {
        AddWalletDialog(
            nextOrder = wallets.size + 1,
            onDismiss = { addingWallet = false },
            onSave = { wallet ->
                scope.launch {
                    repository.saveWallet(wallet)
                    addingWallet = false
                }
            }
        )
    }

    restorePreview?.let { preview ->
        RestorePreviewDialog(
            preview = preview,
            onDismiss = { restorePreview = null },
            onConfirmRestore = { replaceExisting ->
                scope.launch {
                    backupManager.restoreFromPreview(preview, replaceExisting)
                        .onSuccess { msg ->
                            restorePreview = null
                            snackbarHostState.showSnackbar(msg)
                        }
                        .onFailure { err ->
                            snackbarHostState.showSnackbar(err.message ?: "Restore failed")
                        }
                }
            }
        )
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = PlusZoneColors.CardWhite,
        border = BorderStroke(1.dp, PlusZoneColors.BorderMint),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = PlusZoneColors.DeepInk)
            content()
        }
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onConfigure: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PlusZoneColors.DeepInk)
            Text(
                text = if (granted) "Granted" else "Action needed",
                fontSize = 11.sp,
                color = if (granted) PlusZoneColors.Emerald else PlusZoneColors.Crimson,
                fontWeight = FontWeight.Bold
            )
        }
        OutlinedButton(onClick = onConfigure, modifier = Modifier.heightIn(min = 44.dp)) {
            Text(if (granted) "Review" else "Enable")
        }
    }
}

@Composable
private fun AddStationDialog(nextOrder: Int, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Gaming Station #$nextOrder") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Station Name (e.g. PS5 3)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) onSave(name.trim()) }),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = { Button(enabled = name.isNotBlank(), onClick = { onSave(name.trim()) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun ActivityEditorDialog(
    initial: ActivityEntity,
    currency: String,
    onDismiss: () -> Unit,
    onSave: (ActivityEntity) -> Unit,
    onDelete: (() -> Unit)?
) {
    var name by remember { mutableStateOf(initial.name) }
    var type by remember { mutableStateOf(initial.type) }
    var billingMode by remember { mutableStateOf(initial.billingMode) }
    var gamePriceText by remember { mutableStateOf(initial.pricePerGameEtb.toString()) }
    var timedPriceText by remember { mutableStateOf(initial.timedPricePerIntervalEtb.toString()) }

    fun submit() {
        if (name.isBlank()) return
        onSave(
            initial.copy(
                name = name.trim(),
                type = type,
                billingMode = billingMode,
                pricePerGameEtb = gamePriceText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0,
                timedPricePerIntervalEtb = timedPriceText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
            )
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.name.isBlank()) "New Activity" else "Edit ${initial.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Activity Name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ActivityType.entries.forEach { t ->
                        FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.label) })
                    }
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BillingMode.entries.forEach { m ->
                        FilterChip(selected = billingMode == m, onClick = { billingMode = m }, label = { Text(m.label) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = gamePriceText,
                        onValueChange = { gamePriceText = it },
                        enabled = billingMode != BillingMode.TIME,
                        label = { Text("Per Game ($currency)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = timedPriceText,
                        onValueChange = { timedPriceText = it },
                        enabled = billingMode != BillingMode.GAME,
                        label = { Text("Timed ($currency)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        },
        confirmButton = { Button(enabled = name.isNotBlank(), onClick = { submit() }) { Text("Save") } },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text("Delete", color = PlusZoneColors.Crimson) }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun AddWalletDialog(nextOrder: Int, onDismiss: () -> Unit, onSave: (WalletEntity) -> Unit) {
    var name by remember { mutableStateOf("") }
    var isDigital by remember { mutableStateOf(true) }
    var isErp by remember { mutableStateOf(true) }

    fun submit() {
        if (name.isBlank()) return
        onSave(
            WalletEntity(
                id = "wallet_${UUID.randomUUID().toString().take(8)}",
                name = name.trim(),
                isDigital = isDigital,
                isErpConnected = isErp,
                sortOrder = nextOrder
            )
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Payment Wallet") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Wallet Name (e.g. M-Pesa / ERP Wallet)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Digital Wallet")
                    Switch(checked = isDigital, onCheckedChange = { isDigital = it })
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("ERP Connected")
                    Switch(checked = isErp, onCheckedChange = { isErp = it })
                }
            }
        },
        confirmButton = { Button(enabled = name.isNotBlank(), onClick = { submit() }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun RestorePreviewDialog(
    preview: BackupPreview,
    onDismiss: () -> Unit,
    onConfirmRestore: (replaceExisting: Boolean) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Backup Restore Preview") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Export Date: ${preview.envelope.exportDateIso}", fontSize = 12.sp)
                Text("Schema Version: ${preview.envelope.schemaVersion}", fontSize = 12.sp)
                Text(
                    text = if (preview.isChecksumValid) "Checksum: VALID (SHA-256 verified)" else "Checksum: INVALID — file corrupted!",
                    color = if (preview.isChecksumValid) PlusZoneColors.Emerald else PlusZoneColors.Crimson,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
                Text("Stations: ${preview.stationCount} • Activities: ${preview.activityCount}", fontSize = 12.sp)
                Text("Sessions: ${preview.sessionCount} • Customers: ${preview.customerCount}", fontSize = 12.sp)
                Text("Payments: ${preview.paymentCount} • Audit Logs: ${preview.auditLogCount}", fontSize = 12.sp)
                if (preview.duplicateSessionCodesCount > 0) {
                    Text(
                        text = "${preview.duplicateSessionCodesCount} session(s) already exist locally and will be skipped in Safe Merge mode.",
                        color = PlusZoneColors.Amber,
                        fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = preview.isChecksumValid && preview.isSchemaCompatible,
                onClick = { onConfirmRestore(false) }
            ) { Text("Safe Merge") }
        },
        dismissButton = {
            Row {
                if (preview.isChecksumValid && preview.isSchemaCompatible) {
                    TextButton(onClick = { onConfirmRestore(true) }) {
                        Text("Replace All", color = PlusZoneColors.Crimson)
                    }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
