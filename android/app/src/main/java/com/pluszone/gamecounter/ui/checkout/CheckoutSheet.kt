package com.pluszone.gamecounter.ui.checkout

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pluszone.gamecounter.core.billing.BillingEngine
import com.pluszone.gamecounter.core.domain.LoserPaysTarget
import com.pluszone.gamecounter.core.domain.SessionStatus
import com.pluszone.gamecounter.data.database.SettingsEntity
import com.pluszone.gamecounter.data.repository.GameCounterRepository
import com.pluszone.gamecounter.ui.theme.PlusZoneColors
import kotlinx.coroutines.launch
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CheckoutSheet(
    sessionId: String,
    repository: GameCounterRepository,
    onDismiss: () -> Unit,
    onCompleted: (String) -> Unit
) {
    val activeSessions by repository.activeSessions.collectAsState(initial = emptyList())
    val wallets by repository.enabledWallets.collectAsState(initial = emptyList())
    val customers by repository.customers.collectAsState(initial = emptyList())
    val settings by repository.settings.collectAsState(initial = SettingsEntity())

    val wrapper = activeSessions.find { it.session.id == sessionId } ?: return
    val session = wrapper.session
    val nowMs = remember(session.id) { System.currentTimeMillis() }
    val breakdown = remember(session, nowMs) { repository.calculateBreakdown(session, nowMs) }
    val scope = rememberCoroutineScope()

    var checkoutOption by remember { mutableStateOf(SessionStatus.PAID) }
    var selectedWalletId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(wallets) {
        if (selectedWalletId == null || wallets.none { it.id == selectedWalletId }) {
            selectedWalletId = wallets.firstOrNull()?.id
        }
    }
    var loserPaysTarget by remember(session.id) { mutableStateOf(session.loserPaysTarget) }
    var manualOverrideText by remember { mutableStateOf("") }
    var partialAmountText by remember { mutableStateOf("") }
    var selectedCustomerId by remember { mutableStateOf<String?>(session.customerId) }
    var customerName by remember { mutableStateOf(session.customerNameSnapshot.orEmpty()) }
    var customerPhone by remember { mutableStateOf(session.customerPhoneSnapshot.orEmpty()) }
    var notes by remember { mutableStateOf(session.notes) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }
    val checkoutIdempotencyKey = remember(session.id) { UUID.randomUUID().toString() }

    val overrideVal = manualOverrideText.toDoubleOrNull()?.coerceAtLeast(0.0)
    val effectiveTotal = overrideVal ?: breakdown.finalTotalEtb
    val effectiveRefund = BillingEngine.calculateRefund(session.prepaidDepositEtb, effectiveTotal)
    val effectiveNetDue = BillingEngine.roundCurrency((effectiveTotal - session.prepaidDepositEtb).coerceAtLeast(0.0))

    fun submitCheckout() {
        if (isSubmitting) return
        val payAmt = when (checkoutOption) {
            SessionStatus.PAID -> effectiveNetDue
            SessionStatus.UNPAID -> 0.0
            SessionStatus.PARTIALLY_PAID -> {
                val parsed = partialAmountText.toDoubleOrNull()
                if (parsed == null || parsed <= 0.0) {
                    errorMsg = "Enter a valid partial payment amount greater than 0."
                    return
                }
                if (parsed > effectiveNetDue) {
                    errorMsg = "Partial payment cannot exceed net payable (${BillingEngine.formatEtb(effectiveNetDue, settings.currency)})."
                    return
                }
                parsed
            }
            else -> 0.0
        }
        errorMsg = null
        isSubmitting = true
        scope.launch {
            repository.checkoutSession(
                sessionId = session.id,
                checkoutOption = checkoutOption,
                walletId = selectedWalletId,
                paymentAmountEtb = payAmt,
                customerId = selectedCustomerId,
                customerName = customerName,
                customerPhone = customerPhone,
                loserPaysTarget = loserPaysTarget,
                manualTotalOverrideEtb = overrideVal,
                idempotencyKey = checkoutIdempotencyKey,
                notes = notes
            ).onSuccess { completed ->
                isSubmitting = false
                onCompleted("Checked out ${completed.sessionCode} (${completed.status.label})")
            }.onFailure { err ->
                isSubmitting = false
                errorMsg = err.message ?: "Checkout failed"
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = PlusZoneColors.MintWhite) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Checkout • ${session.stationNameSnapshot} (${session.sessionCode})",
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                color = PlusZoneColors.DeepInk
            )

            // Financial Summary Card
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = PlusZoneColors.CardWhite,
                border = BorderStroke(1.dp, PlusZoneColors.BorderMint)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SummaryRow("Game Charge (${session.matchCount} matches)", BillingEngine.formatEtb(breakdown.gameChargeEtb, settings.currency))
                    SummaryRow("Timed Charge", BillingEngine.formatEtb(breakdown.timedChargeEtb, settings.currency))
                    if (breakdown.lockedSegmentChargeEtb > 0.0) {
                        SummaryRow("Previous Mode Segments", BillingEngine.formatEtb(breakdown.lockedSegmentChargeEtb, settings.currency))
                    }
                    SummaryRow("Extras (${wrapper.extras.size})", BillingEngine.formatEtb(breakdown.extrasChargeEtb, settings.currency))
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    SummaryRow("Total Bill", BillingEngine.formatEtb(effectiveTotal, settings.currency), bold = true)
                    if (session.prepaidDepositEtb > 0.0) {
                        SummaryRow("Prepaid Deposit", "-${BillingEngine.formatEtb(session.prepaidDepositEtb, settings.currency)}")
                    }
                    if (effectiveRefund > 0.0) {
                        SummaryRow("Customer Refund Due", BillingEngine.formatEtb(effectiveRefund, settings.currency), highlightColor = PlusZoneColors.Blue, bold = true)
                    } else {
                        SummaryRow("Net Payable", BillingEngine.formatEtb(effectiveNetDue, settings.currency), highlightColor = PlusZoneColors.Emerald, bold = true)
                    }
                }
            }

            // Manual override
            OutlinedTextField(
                value = manualOverrideText,
                onValueChange = { manualOverrideText = it },
                label = { Text("Manual Total Override (${settings.currency}, optional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submitCheckout() }),
                modifier = Modifier.fillMaxWidth()
            )

            // Versus / Loser-Pays
            Text("Loser-Pays Allocation", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = PlusZoneColors.DeepInk)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LoserPaysTarget.entries.forEach { target ->
                    FilterChip(
                        selected = loserPaysTarget == target,
                        onClick = { loserPaysTarget = target },
                        modifier = Modifier.heightIn(min = 44.dp),
                        label = { Text(target.label) }
                    )
                }
            }

            // Payment Status
            Text("Checkout Status", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = PlusZoneColors.DeepInk)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(SessionStatus.PAID, SessionStatus.PARTIALLY_PAID, SessionStatus.UNPAID).forEach { st ->
                    FilterChip(
                        selected = checkoutOption == st,
                        onClick = { checkoutOption = st },
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                        label = { Text(st.label, maxLines = 1) }
                    )
                }
            }

            if (checkoutOption == SessionStatus.PARTIALLY_PAID) {
                OutlinedTextField(
                    value = partialAmountText,
                    onValueChange = { partialAmountText = it },
                    label = { Text("Paid Now (${settings.currency}, max $effectiveNetDue)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (checkoutOption != SessionStatus.UNPAID && effectiveNetDue > 0.0) {
                Text("Payment Wallet", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = PlusZoneColors.DeepInk)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    wallets.forEach { wallet ->
                        FilterChip(
                            selected = selectedWalletId == wallet.id,
                            onClick = { selectedWalletId = wallet.id },
                            modifier = Modifier.heightIn(min = 44.dp),
                            label = { Text(wallet.name) }
                        )
                    }
                }
            }

            // One-tap customer directory chips
            if (customers.isNotEmpty()) {
                Text("Quick Select Customer", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = PlusZoneColors.DeepInk)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    customers.take(12).forEach { row ->
                        FilterChip(
                            selected = selectedCustomerId == row.customer.id,
                            onClick = {
                                selectedCustomerId = row.customer.id
                                customerName = row.customer.name
                                customerPhone = row.customer.phone
                            },
                            modifier = Modifier.heightIn(min = 44.dp),
                            label = {
                                Text(
                                    if (row.outstandingBalanceEtb > 0) "${row.customer.name} (${row.outstandingBalanceEtb.toInt()})"
                                    else row.customer.name
                                )
                            }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = customerName,
                onValueChange = {
                    customerName = it
                    selectedCustomerId = null
                },
                label = {
                    Text(
                        if (checkoutOption == SessionStatus.PAID) "Customer Name (optional)"
                        else "Customer Name (REQUIRED)"
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = customerPhone,
                onValueChange = { customerPhone = it },
                label = { Text("Phone Number (optional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Session Notes (optional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submitCheckout() }),
                modifier = Modifier.fillMaxWidth()
            )

            if (errorMsg != null) {
                Text(errorMsg!!, color = PlusZoneColors.Crimson, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }

            Button(
                onClick = { submitCheckout() },
                enabled = !isSubmitting,
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PlusZoneColors.Emerald),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(if (isSubmitting) "Processing..." else "Confirm Checkout", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SummaryRow(
    label: String,
    value: String,
    bold: Boolean = false,
    highlightColor: Color = PlusZoneColors.DeepInk
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            color = PlusZoneColors.DeepInk
        )
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = if (bold) FontWeight.ExtraBold else FontWeight.SemiBold,
            color = highlightColor
        )
    }
}
