package com.pluszone.gamecounter.ui.reports

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pluszone.gamecounter.core.billing.BillingEngine
import com.pluszone.gamecounter.core.domain.ReportRange
import com.pluszone.gamecounter.data.database.SettingsEntity
import com.pluszone.gamecounter.data.repository.GameCounterRepository
import com.pluszone.gamecounter.ui.theme.PlusZoneColors
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun ReportsScreen(
    repository: GameCounterRepository,
    onOpenCustomers: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sessions by repository.allSessions.collectAsState(initial = emptyList())
    val payments by repository.payments.collectAsState(initial = emptyList())
    val settings by repository.settings.collectAsState(initial = SettingsEntity())
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedRange by remember { mutableStateOf(ReportRange.TODAY) }
    var startDateInput by remember { mutableStateOf(LocalDate.now().minusDays(7).toString()) }
    var endDateInput by remember { mutableStateOf(LocalDate.now().toString()) }

    val parsedStart = runCatching { LocalDate.parse(startDateInput.trim()) }.getOrNull()
    val parsedEnd = runCatching { LocalDate.parse(endDateInput.trim()) }.getOrNull()

    val summary = remember(sessions, payments, selectedRange, parsedStart, parsedEnd) {
        ReportsAggregator.aggregate(
            sessions = sessions.map { it.session },
            payments = payments,
            range = selectedRange,
            customStartDate = parsedStart,
            customEndDate = parsedEnd
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = PlusZoneColors.MintWhite,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Reports & Dashboard", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = PlusZoneColors.DeepInk)
                TextButton(onClick = onOpenCustomers) {
                    Text("Receivables", color = PlusZoneColors.Blue, fontWeight = FontWeight.Bold)
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                ReportRange.entries.forEach { range ->
                    FilterChip(
                        selected = selectedRange == range,
                        onClick = { selectedRange = range },
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                        label = { Text(range.label, maxLines = 1) }
                    )
                }
            }
        }

        if (selectedRange == ReportRange.CUSTOM) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = startDateInput,
                            onValueChange = { startDateInput = it },
                            label = { Text("Start (YYYY-MM-DD)") },
                            isError = parsedStart == null,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = endDateInput,
                            onValueChange = { endDateInput = it },
                            label = { Text("End (YYYY-MM-DD)") },
                            isError = parsedEnd == null,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (parsedStart == null || parsedEnd == null) {
                        Text(
                            "Use YYYY-MM-DD format (e.g. 2026-12-19).",
                            fontSize = 11.sp,
                            color = PlusZoneColors.Crimson
                        )
                    }
                }
            }
        }

        // Export buttons
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        runCatching {
                            val file = PdfCsvExporter.exportPdf(context, summary, settings.currency, selectedRange.label)
                            PdfCsvExporter.shareFile(context, file, "application/pdf")
                        }.onFailure { err ->
                            scope.launch { snackbarHostState.showSnackbar("PDF export failed: ${err.message}") }
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Crimson)
                ) {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Export PDF")
                }
                Button(
                    onClick = {
                        runCatching {
                            val file = PdfCsvExporter.exportCsv(context, summary, settings.currency, selectedRange.label)
                            PdfCsvExporter.shareFile(context, file, "text/csv")
                        }.onFailure { err ->
                            scope.launch { snackbarHostState.showSnackbar("CSV export failed: ${err.message}") }
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Emerald)
                ) {
                    Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Export CSV")
                }
            }
        }

        // 8 KPIs in 2-column grid rows
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KpiCard("Total Revenue", BillingEngine.formatEtb(summary.totalRevenueEtb, settings.currency), PlusZoneColors.Emerald, Modifier.weight(1f))
                    KpiCard("Cash Collected", BillingEngine.formatEtb(summary.cashCollectedEtb, settings.currency), PlusZoneColors.DeepInk, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KpiCard("Digital Collected", BillingEngine.formatEtb(summary.digitalCollectedEtb, settings.currency), PlusZoneColors.Blue, Modifier.weight(1f))
                    KpiCard("Receivables", BillingEngine.formatEtb(summary.outstandingReceivablesEtb, settings.currency), PlusZoneColors.Crimson, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KpiCard("Refunds", BillingEngine.formatEtb(summary.refundsEtb, settings.currency), PlusZoneColors.Amber, Modifier.weight(1f))
                    KpiCard("Total Sessions", "${summary.totalSessions}", PlusZoneColors.DeepInk, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KpiCard("Completed Matches", "${summary.completedMatches}", PlusZoneColors.Emerald, Modifier.weight(1f))
                    KpiCard("Active Sessions", "${summary.activeSessions}", PlusZoneColors.Blue, Modifier.weight(1f))
                }
            }
        }

        item { BreakdownCard("Income by Station", summary.byStation, settings.currency, PlusZoneColors.Emerald) }
        item { BreakdownCard("Income by Game", summary.byGame, settings.currency, PlusZoneColors.Blue) }
        item { BreakdownCard("Income by Wallet", summary.byWallet, settings.currency, PlusZoneColors.DeepInk) }
        item { BreakdownCard("Income by Customer", summary.byCustomer, settings.currency, PlusZoneColors.Emerald) }
        item { BreakdownCard("Receivables Leaderboard", summary.receivablesLeaderboard, settings.currency, PlusZoneColors.Crimson) }
    }
    }
}

@Composable
private fun KpiCard(title: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = PlusZoneColors.CardWhite,
        border = BorderStroke(1.dp, PlusZoneColors.BorderMint)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontSize = 12.sp, color = PlusZoneColors.MutedInk, fontWeight = FontWeight.SemiBold)
            Text(value, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = accent)
        }
    }
}

@Composable
private fun BreakdownCard(title: String, rows: List<BreakdownRow>, currency: String, accent: Color) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = PlusZoneColors.CardWhite,
        border = BorderStroke(1.dp, PlusZoneColors.BorderMint),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = PlusZoneColors.DeepInk)
            if (rows.isEmpty()) {
                Text("No records for selected period.", fontSize = 13.sp, color = PlusZoneColors.MutedInk)
            } else {
                rows.forEach { r ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${r.label} (${r.count})", fontSize = 13.sp, color = PlusZoneColors.DeepInk)
                        Text(BillingEngine.formatEtb(r.amountEtb, currency), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = accent)
                    }
                }
            }
        }
    }
}
