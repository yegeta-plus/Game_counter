package com.pluszone.gamecounter.ui.customers

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Payments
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
import com.pluszone.gamecounter.data.database.*
import com.pluszone.gamecounter.data.repository.GameCounterRepository
import com.pluszone.gamecounter.ui.theme.PlusZoneColors
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

@Composable
fun CustomerDirectoryScreen(
    repository: GameCounterRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val customers by repository.customers.collectAsState(initial = emptyList())
    val wallets by repository.enabledWallets.collectAsState(initial = emptyList())
    val settings by repository.settings.collectAsState(initial = SettingsEntity())
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var searchQuery by remember { mutableStateOf("") }
    var editingCustomer by remember { mutableStateOf<CustomerEntity?>(null) }
    var detailCustomer by remember { mutableStateOf<CustomerSummaryRow?>(null) }

    val filtered = remember(customers, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) customers else customers.filter {
            it.customer.name.lowercase().contains(q) || it.customer.phone.lowercase().contains(q)
        }
    }

    Column(modifier = modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Customer Directory", fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, color = PlusZoneColors.DeepInk)
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            label = { Text("Search name or phone") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            modifier = Modifier.fillMaxWidth()
        )

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(filtered, key = { it.customer.id }) { row ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = PlusZoneColors.CardWhite,
                    border = BorderStroke(1.dp, PlusZoneColors.BorderMint),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(row.customer.name, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = PlusZoneColors.DeepInk)
                                Text(
                                    text = if (row.customer.phone.isNotBlank()) row.customer.phone else "No phone",
                                    fontSize = 12.sp,
                                    color = PlusZoneColors.MutedInk
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = BillingEngine.formatEtb(row.outstandingBalanceEtb, settings.currency),
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (row.outstandingBalanceEtb > 0.009) PlusZoneColors.Crimson else PlusZoneColors.Emerald
                                )
                                Text("${row.unpaidSessionCount} unpaid • ${row.totalSessionsCount} total", fontSize = 11.sp, color = PlusZoneColors.MutedInk)
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { editingCustomer = row.customer }, modifier = Modifier.heightIn(min = 44.dp)) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Edit")
                            }
                            Button(
                                onClick = { detailCustomer = row },
                                modifier = Modifier.heightIn(min = 44.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (row.outstandingBalanceEtb > 0.009) PlusZoneColors.Blue else PlusZoneColors.Emerald
                                )
                            ) {
                                Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (row.outstandingBalanceEtb > 0.009) "Settle & History" else "History")
                            }
                        }
                    }
                }
            }
        }
    }

    editingCustomer?.let { cust ->
        EditCustomerDialog(
            customer = cust,
            onDismiss = { editingCustomer = null },
            onSave = { newName, newPhone ->
                scope.launch {
                    repository.updateCustomer(cust.id, newName, newPhone)
                    editingCustomer = null
                }
            }
        )
    }

    detailCustomer?.let { row ->
        CustomerDetailAndSettleDialog(
            row = row,
            repository = repository,
            wallets = wallets,
            currency = settings.currency,
            onDismiss = { detailCustomer = null }
        )
    }
}

@Composable
private fun EditCustomerDialog(
    customer: CustomerEntity,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit
) {
    var name by remember { mutableStateOf(customer.name) }
    var phone by remember { mutableStateOf(customer.phone) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Customer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Phone") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) onSave(name, phone) }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = { onSave(name, phone) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CustomerDetailAndSettleDialog(
    row: CustomerSummaryRow,
    repository: GameCounterRepository,
    wallets: List<WalletEntity>,
    currency: String,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var unpaidSessions by remember { mutableStateOf<List<SessionEntity>>(emptyList()) }
    var paymentHistory by remember { mutableStateOf<List<PaymentEntity>>(emptyList()) }
    var selectedSessionId by remember { mutableStateOf<String?>(null) }
    var selectedWalletId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(wallets) {
        if (selectedWalletId == null || wallets.none { it.id == selectedWalletId }) {
            selectedWalletId = wallets.firstOrNull()?.id
        }
    }
    var payAmountText by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }
    var refreshTrigger by remember { mutableIntStateOf(0) }

    val timeFormatter = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()) }

    LaunchedEffect(row.customer.id, refreshTrigger) {
        unpaidSessions = repository.database.sessionDao().getUnpaidForCustomer(row.customer.id)
        paymentHistory = repository.database.paymentDao().getForCustomer(row.customer.id)
        if (unpaidSessions.isEmpty()) {
            selectedSessionId = null
            payAmountText = ""
            errorMsg = null
        } else if (selectedSessionId == null || unpaidSessions.none { it.id == selectedSessionId }) {
            selectedSessionId = unpaidSessions.first().id
            payAmountText = unpaidSessions.first().outstandingBalanceEtb.toString()
        }
    }

    fun submitSettlement() {
        if (isSubmitting) return
        val targetId = selectedSessionId
        if (targetId == null) {
            errorMsg = "Select an unpaid session first."
            return
        }
        val walletId = selectedWalletId
        if (walletId == null) {
            errorMsg = "Please enable or select a payment wallet."
            return
        }
        val amount = payAmountText.toDoubleOrNull()
        if (amount == null || amount <= 0.0) {
            errorMsg = "Enter a valid settlement amount greater than 0."
            return
        }
        isSubmitting = true
        errorMsg = null
        scope.launch {
            repository.settleReceivableBalance(
                sessionId = targetId,
                walletId = walletId,
                amountEtb = amount,
                idempotencyKey = UUID.randomUUID().toString()
            ).onSuccess {
                isSubmitting = false
                errorMsg = null
                refreshTrigger++
            }.onFailure { err ->
                isSubmitting = false
                errorMsg = err.message ?: "Failed to record payment."
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${row.customer.name} • History & Settlement") },
        text = {
            Column(modifier = Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (unpaidSessions.isNotEmpty()) {
                    Text("Unpaid / Partial Sessions", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        unpaidSessions.forEach { s ->
                            FilterChip(
                                selected = selectedSessionId == s.id,
                                onClick = {
                                    selectedSessionId = s.id
                                    payAmountText = s.outstandingBalanceEtb.toString()
                                },
                                label = { Text("${s.sessionCode} (${s.outstandingBalanceEtb} $currency)") }
                            )
                        }
                    }

                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        wallets.forEach { w ->
                            FilterChip(selected = selectedWalletId == w.id, onClick = { selectedWalletId = w.id }, label = { Text(w.name) })
                        }
                    }

                    OutlinedTextField(
                        value = payAmountText,
                        onValueChange = { payAmountText = it },
                        label = { Text("Settlement Amount ($currency)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitSettlement() }),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (errorMsg != null) {
                        Text(errorMsg!!, color = PlusZoneColors.Crimson, fontSize = 12.sp)
                    }

                    Button(
                        onClick = { submitSettlement() },
                        enabled = !isSubmitting,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Emerald)
                    ) {
                        Text(if (isSubmitting) "Recording..." else "Record Payment")
                    }
                } else {
                    Text("No outstanding unpaid sessions.", color = PlusZoneColors.Emerald, fontWeight = FontWeight.SemiBold)
                }

                HorizontalDivider()
                Text("Previous Transactions (${paymentHistory.size})", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                LazyColumn(modifier = Modifier.heightIn(max = 160.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(paymentHistory, key = { it.id }) { p ->
                        Text(
                            text = "${timeFormatter.format(Instant.ofEpochMilli(p.paidAtMs))} • ${p.walletNameSnapshot}: ${BillingEngine.formatEtb(p.amountEtb, currency)}",
                            fontSize = 12.sp,
                            color = PlusZoneColors.DeepInk
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
