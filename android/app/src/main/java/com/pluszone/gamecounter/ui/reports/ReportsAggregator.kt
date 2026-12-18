package com.pluszone.gamecounter.ui.reports

import com.pluszone.gamecounter.core.billing.BillingEngine
import com.pluszone.gamecounter.core.domain.ReportRange
import com.pluszone.gamecounter.core.domain.SessionStatus
import com.pluszone.gamecounter.data.database.PaymentEntity
import com.pluszone.gamecounter.data.database.SessionEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class BreakdownRow(
    val label: String,
    val amountEtb: Double,
    val count: Int
)

data class ReportSummary(
    val totalRevenueEtb: Double,
    val cashCollectedEtb: Double,
    val digitalCollectedEtb: Double,
    val outstandingReceivablesEtb: Double,
    val refundsEtb: Double,
    val totalSessions: Int,
    val completedMatches: Int,
    val activeSessions: Int,
    val byStation: List<BreakdownRow>,
    val byGame: List<BreakdownRow>,
    val byWallet: List<BreakdownRow>,
    val byCustomer: List<BreakdownRow>,
    val receivablesLeaderboard: List<BreakdownRow>,
    val filteredSessions: List<SessionEntity>,
    val filteredPayments: List<PaymentEntity>
)

object ReportsAggregator {

    fun aggregate(
        sessions: List<SessionEntity>,
        payments: List<PaymentEntity>,
        range: ReportRange,
        customStartDate: LocalDate? = null,
        customEndDate: LocalDate? = null,
        zoneId: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zoneId)
    ): ReportSummary {
        val (startMs, endMs) = when (range) {
            ReportRange.TODAY -> {
                val s = today.atStartOfDay(zoneId).toInstant().toEpochMilli()
                val e = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1
                s to e
            }
            ReportRange.CUSTOM -> {
                val sDate = customStartDate ?: today
                val eDate = (customEndDate ?: sDate).let { if (it.isBefore(sDate)) sDate else it }
                val s = sDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
                val e = eDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1
                s to e
            }
            ReportRange.ALL_TIME -> Long.MIN_VALUE to Long.MAX_VALUE
        }

        val filteredSessions = sessions.filter { it.startedAtMs in startMs..endMs }
        val filteredPayments = payments.filter { it.paidAtMs in startMs..endMs }

        val closedSessions = filteredSessions.filter { !it.status.isActive }
        val activeSessionsCount = filteredSessions.count { it.status.isActive }

        val totalRevenue = BillingEngine.roundCurrency(closedSessions.sumOf { it.finalTotalEtb })
        val cashCollected = BillingEngine.roundCurrency(filteredPayments.filter { !it.isDigital }.sumOf { it.amountEtb })
        val digitalCollected = BillingEngine.roundCurrency(filteredPayments.filter { it.isDigital }.sumOf { it.amountEtb })
        val outstandingReceivables = BillingEngine.roundCurrency(
            closedSessions.filter { it.status == SessionStatus.UNPAID || it.status == SessionStatus.PARTIALLY_PAID }
                .sumOf { it.outstandingBalanceEtb }
        )
        val refunds = BillingEngine.roundCurrency(closedSessions.sumOf { it.refundEtb })
        val completedMatches = filteredSessions.sumOf { it.matchCount }

        val byStation = closedSessions.groupBy { it.stationNameSnapshot }.map { (k, list) ->
            BreakdownRow(k, BillingEngine.roundCurrency(list.sumOf { it.finalTotalEtb }), list.size)
        }.sortedByDescending { it.amountEtb }

        val byGame = closedSessions.groupBy { it.activityNameSnapshot }.map { (k, list) ->
            BreakdownRow(k, BillingEngine.roundCurrency(list.sumOf { it.finalTotalEtb }), list.size)
        }.sortedByDescending { it.amountEtb }

        val byWallet = filteredPayments.groupBy { it.walletNameSnapshot }.map { (k, list) ->
            BreakdownRow(k, BillingEngine.roundCurrency(list.sumOf { it.amountEtb }), list.size)
        }.sortedByDescending { it.amountEtb }

        val byCustomer = closedSessions.filter { !it.customerNameSnapshot.isNullOrBlank() }
            .groupBy { it.customerNameSnapshot!! }
            .map { (k, list) ->
                BreakdownRow(k, BillingEngine.roundCurrency(list.sumOf { it.finalTotalEtb }), list.size)
            }.sortedByDescending { it.amountEtb }

        val receivables = closedSessions
            .filter { !it.customerNameSnapshot.isNullOrBlank() && it.outstandingBalanceEtb > 0.009 }
            .groupBy { it.customerNameSnapshot!! }
            .map { (k, list) ->
                BreakdownRow(k, BillingEngine.roundCurrency(list.sumOf { it.outstandingBalanceEtb }), list.size)
            }.sortedByDescending { it.amountEtb }

        return ReportSummary(
            totalRevenueEtb = totalRevenue,
            cashCollectedEtb = cashCollected,
            digitalCollectedEtb = digitalCollected,
            outstandingReceivablesEtb = outstandingReceivables,
            refundsEtb = refunds,
            totalSessions = filteredSessions.size,
            completedMatches = completedMatches,
            activeSessions = activeSessionsCount,
            byStation = byStation,
            byGame = byGame,
            byWallet = byWallet,
            byCustomer = byCustomer,
            receivablesLeaderboard = receivables,
            filteredSessions = filteredSessions,
            filteredPayments = filteredPayments
        )
    }

    fun formatEpochDate(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        return Instant.ofEpochMilli(epochMs).atZone(zoneId).toLocalDate().toString()
    }
}
