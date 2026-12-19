package com.pluszone.gamecounter

import com.pluszone.gamecounter.core.billing.BillingEngine
import com.pluszone.gamecounter.core.domain.*
import com.pluszone.gamecounter.core.session.SessionCodeGenerator
import com.pluszone.gamecounter.core.session.SessionRuntimeSnapshot
import com.pluszone.gamecounter.core.session.SessionStateMachine
import com.pluszone.gamecounter.data.database.DefaultCatalog
import com.pluszone.gamecounter.data.database.PaymentEntity
import com.pluszone.gamecounter.data.database.SessionEntity
import com.pluszone.gamecounter.ui.reports.ReportsAggregator
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DefaultCatalogAndBillingTest {

    @Test
    fun `seven default stations and default prices match specification`() {
        val stations = DefaultCatalog.defaultStations()
        val activities = DefaultCatalog.defaultActivities()
        val wallets = DefaultCatalog.defaultWallets()

        assertEquals(7, stations.size)
        assertTrue(stations.all { it.isEnabled })
        assertTrue(stations.map { it.name }.containsAll(listOf("PS5 1", "PS5 2", "PS4 1", "PS4 2", "PS4 3", "VR")))

        val ps5Fc = activities.first { it.id == "ps5_1_fc27" }
        assertEquals(ActivityType.FC, ps5Fc.type)
        assertEquals(BillingMode.GAME, ps5Fc.billingMode)
        assertEquals(20.0, ps5Fc.pricePerGameEtb, 0.001)
        assertEquals(0.0, ps5Fc.timedPricePerIntervalEtb, 0.001)

        val ps4Fc = activities.first { it.id == "ps4_1_fc27" }
        assertEquals(BillingMode.GAME, ps4Fc.billingMode)
        assertEquals(15.0, ps4Fc.pricePerGameEtb, 0.001)
        assertEquals(0.0, ps4Fc.timedPricePerIntervalEtb, 0.001)

        val ps5Gta = activities.first { it.id == "ps5_1_gta6" }
        assertEquals(BillingMode.TIME, ps5Gta.billingMode)
        assertEquals(30.0, ps5Gta.timedPricePerIntervalEtb, 0.001)

        val ps4Gta = activities.first { it.id == "ps4_1_gta5" }
        assertEquals(BillingMode.TIME, ps4Gta.billingMode)
        assertEquals(15.0, ps4Gta.timedPricePerIntervalEtb, 0.001)

        val ps4Car = activities.first { it.id == "ps4_1_car" }
        assertEquals(ActivityType.CAR, ps4Car.type)
        assertEquals(BillingMode.BOTH, ps4Car.billingMode)
        assertEquals(20.0, ps4Car.pricePerGameEtb, 0.001)
        assertEquals(20.0, ps4Car.timedPricePerIntervalEtb, 0.001)

        // Only PS4 1 Car Simulator supports both per-game and timer billing
        assertEquals(listOf("ps4_1_car"), activities.filter { it.billingMode == BillingMode.BOTH }.map { it.id })

        val vr = activities.first { it.id == "vr_1_games" }
        assertEquals(ActivityType.VR, vr.type)
        assertEquals(BillingMode.GAME, vr.billingMode)
        assertEquals(30.0, vr.pricePerGameEtb, 0.001)

        assertEquals(listOf("Cash", "Telebirr", "CBE", "E-birr"), wallets.map { it.name })
    }

    @Test
    fun `timed billing rounding policies and paused time exclusion`() {
        // 11 minutes = 660s with 10m interval @ 20 ETB
        assertEquals(40.0, BillingEngine.calculateTimedCharge(660, 10, 20.0, RoundingPolicy.ROUND_UP), 0.001)
        assertEquals(20.0, BillingEngine.calculateTimedCharge(660, 10, 20.0, RoundingPolicy.ROUND_NEAREST), 0.001)
        assertEquals(20.0, BillingEngine.calculateTimedCharge(660, 10, 20.0, RoundingPolicy.FLOOR), 0.001)
        assertEquals(22.0, BillingEngine.calculateTimedCharge(660, 10, 20.0, RoundingPolicy.EXACT_PRO_RATA), 0.001)

        // Paused session never accrues time
        val paused = SessionStateMachine.computeLiveActiveSeconds(
            accumulatedActiveSeconds = 300L,
            status = SessionStatus.PAUSED,
            runningSinceEpochMs = 1000L,
            nowEpochMs = 999_000L
        )
        assertEquals(300L, paused)
    }

    @Test
    fun `billing mode switch preserves previous charges and elapsed time`() {
        val snap = SessionRuntimeSnapshot(
            status = SessionStatus.RUNNING,
            activeBillingMode = ActiveBillingMode.GAME,
            matchCount = 2,
            currentSegmentMatches = 2,
            accumulatedActiveSeconds = 600L,
            currentSegmentSeconds = 600L,
            runningSinceEpochMs = 1_000_000L,
            lockedSegmentChargeEtb = 0.0,
            prepaidDepositEtb = 0.0,
            prepaidLimitSeconds = 0L,
            alarmTriggeredForLimitSeconds = 0L
        )
        // Switch from GAME (2 matches @ 20 ETB = 40 ETB) to TIME at +300s later
        val switched = SessionStateMachine.switchBillingMode(
            snapshot = snap,
            allowedBillingMode = BillingMode.BOTH,
            targetMode = ActiveBillingMode.TIME,
            pricePerGameEtb = 20.0,
            timedPricePerIntervalEtb = 20.0,
            intervalMinutes = 10,
            roundingPolicy = RoundingPolicy.ROUND_UP,
            nowEpochMs = 1_300_000L
        )
        assertEquals(ActiveBillingMode.TIME, switched.activeBillingMode)
        assertEquals(40.0, switched.lockedSegmentChargeEtb, 0.001)
        assertEquals(2, switched.matchCount)
        assertEquals(900L, switched.accumulatedActiveSeconds)
        assertEquals(0L, switched.currentSegmentSeconds)
    }

    @Test
    fun `prepaid deposit conversion expiry refund and duplicate alarm prevention`() {
        // 40 ETB at 20 ETB/10m = 20 minutes = 1200 seconds
        val prepaidSecs = BillingEngine.calculatePrepaidSeconds(40.0, 20.0, 10)
        assertEquals(1200L, prepaidSecs)
        assertEquals(20.0, BillingEngine.calculatePrepaidMinutesPreview(40.0, 20.0, 10), 0.001)

        // Refund when session total is 25 ETB and deposit was 40 ETB
        assertEquals(15.0, BillingEngine.calculateRefund(40.0, 25.0), 0.001)

        val snap = SessionRuntimeSnapshot(
            status = SessionStatus.RUNNING,
            activeBillingMode = ActiveBillingMode.TIME,
            matchCount = 0,
            currentSegmentMatches = 0,
            accumulatedActiveSeconds = 1100L,
            currentSegmentSeconds = 1100L,
            runningSinceEpochMs = 1_000_000L,
            lockedSegmentChargeEtb = 0.0,
            prepaidDepositEtb = 40.0,
            prepaidLimitSeconds = 1200L,
            alarmTriggeredForLimitSeconds = 0L
        )
        assertFalse(SessionStateMachine.shouldTriggerPrepaidAlarm(snap, 1_050_000L))
        assertTrue(SessionStateMachine.shouldTriggerPrepaidAlarm(snap, 1_100_000L))

        val alarmDue = SessionStateMachine.markAlarmDue(snap, 1_100_000L)
        assertEquals(SessionStatus.ALARM_DUE, alarmDue.status)
        assertEquals(1200L, alarmDue.alarmTriggeredForLimitSeconds)

        // Stopping alarm keeps session paused without losing elapsed seconds
        val stopped = SessionStateMachine.stopAlarmKeepSession(alarmDue, resumeImmediately = false, nowEpochMs = 1_120_000L)
        assertEquals(SessionStatus.PAUSED, stopped.status)
        assertEquals(1200L, stopped.accumulatedActiveSeconds)
        assertFalse(SessionStateMachine.shouldTriggerPrepaidAlarm(stopped, 1_200_000L))
    }

    @Test
    fun `checkout overpayment prevention and sequential code format`() {
        val valid = SessionStateMachine.validatePaymentAmount(50.0, 50.0)
        assertTrue(valid.isSuccess)

        val overpay = SessionStateMachine.validatePaymentAmount(60.0, 50.0)
        assertTrue(overpay.isFailure)

        assertEquals(SessionStatus.PAID, SessionStateMachine.resolvePaymentStatus(100.0, 20.0, 80.0))
        assertEquals(SessionStatus.PARTIALLY_PAID, SessionStateMachine.resolvePaymentStatus(100.0, 0.0, 40.0))
        assertEquals(SessionStatus.UNPAID, SessionStateMachine.resolvePaymentStatus(100.0, 0.0, 0.0))

        val code = SessionCodeGenerator.formatCode(LocalDate.of(2026, 12, 18), 7)
        assertEquals("S20261218-007", code)
    }

    @Test
    fun `reports aggregator calculates kpis and breakdowns accurately`() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 18)
        val ts = today.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

        val s1 = SessionEntity(
            id = "s1", sessionCode = "S20261218-001", dateKey = "20261218",
            stationId = "ps5_1", stationNameSnapshot = "PS5 1", stationsUsedCsv = "PS5 1",
            activityId = "ps5_1_fc27", activityNameSnapshot = "FC27 Single Player",
            activityType = ActivityType.FC, allowedBillingMode = BillingMode.BOTH, activeBillingMode = ActiveBillingMode.GAME,
            status = SessionStatus.PAID, matchCount = 3, finalTotalEtb = 60.0, amountPaidEtb = 60.0,
            customerId = "c1", customerNameSnapshot = "Abebe", startedAtMs = ts, finishedAtMs = ts + 60_000L
        )
        val s2 = SessionEntity(
            id = "s2", sessionCode = "S20261218-002", dateKey = "20261218",
            stationId = "vr_1", stationNameSnapshot = "VR", stationsUsedCsv = "VR",
            activityId = "vr_1_games", activityNameSnapshot = "VR Games",
            activityType = ActivityType.VR, allowedBillingMode = BillingMode.GAME, activeBillingMode = ActiveBillingMode.GAME,
            status = SessionStatus.PARTIALLY_PAID, matchCount = 2, finalTotalEtb = 60.0, amountPaidEtb = 20.0,
            outstandingBalanceEtb = 40.0, customerId = "c2", customerNameSnapshot = "Dawit",
            startedAtMs = ts + 1000L, finishedAtMs = ts + 61_000L
        )
        val p1 = PaymentEntity("p1", "s1", "c1", "cash", "Cash", isDigital = false, amountEtb = 60.0, idempotencyKey = "k1", paidAtMs = ts)
        val p2 = PaymentEntity("p2", "s2", "c2", "telebirr", "Telebirr", isDigital = true, amountEtb = 20.0, idempotencyKey = "k2", paidAtMs = ts)

        val report = ReportsAggregator.aggregate(listOf(s1, s2), listOf(p1, p2), ReportRange.TODAY, zoneId = zone, today = today)
        assertEquals(120.0, report.totalRevenueEtb, 0.001)
        assertEquals(60.0, report.cashCollectedEtb, 0.001)
        assertEquals(20.0, report.digitalCollectedEtb, 0.001)
        assertEquals(40.0, report.outstandingReceivablesEtb, 0.001)
        assertEquals(5, report.completedMatches)
        assertEquals(2, report.totalSessions)
        assertEquals("Dawit", report.receivablesLeaderboard.first().label)
    }

    @Test
    fun `gta6 per 10 min pricing deposit conversion and add birr extras`() {
        val activities = DefaultCatalog.defaultActivities()
        val ps51Gta6 = activities.first { it.id == "ps5_1_gta6" }
        val ps52Gta6 = activities.first { it.id == "ps5_2_gta6" }
        assertEquals(30.0, ps51Gta6.timedPricePerIntervalEtb, 0.001)
        assertEquals(30.0, ps52Gta6.timedPricePerIntervalEtb, 0.001)
        assertEquals(BillingMode.TIME, ps51Gta6.billingMode)

        // 30 ETB @ 30 ETB/10m = 10 min (600s); 60 ETB = 20 min (1200s)
        assertEquals(600L, BillingEngine.calculatePrepaidSeconds(30.0, 30.0, 10))
        assertEquals(1200L, BillingEngine.calculatePrepaidSeconds(60.0, 30.0, 10))
        assertEquals(20.0, BillingEngine.calculatePrepaidMinutesPreview(60.0, 30.0, 10), 0.001)

        // 20 min GTA 6 + 50 ETB extra (add birr) - 60 ETB deposit = 50 ETB net due
        val breakdown = BillingEngine.calculateChargeBreakdown(
            activeBillingMode = ActiveBillingMode.TIME,
            currentSegmentMatches = 0,
            pricePerGameEtb = 0.0,
            currentSegmentSeconds = 1200L,
            intervalMinutes = 10,
            timedPricePerIntervalEtb = 30.0,
            roundingPolicy = RoundingPolicy.ROUND_UP,
            lockedSegmentChargeEtb = 0.0,
            extrasTotalEtb = 50.0,
            prepaidDepositEtb = 60.0
        )
        assertEquals(60.0, breakdown.timedChargeEtb, 0.001)
        assertEquals(50.0, breakdown.extrasChargeEtb, 0.001)
        assertEquals(110.0, breakdown.finalTotalEtb, 0.001)
        assertEquals(50.0, breakdown.netDueAfterPrepaidEtb, 0.001)
        assertEquals(0.0, breakdown.refundEtb, 0.001)
    }

    @Test
    fun `early start elapsed time and custom alert at remaining countdown`() {
        val earlyStartSeconds = 12L * 60L // started 12 min ago
        val customAlertLimitSeconds = 25L * 60L // alert at 25 min total
        val remainingSeconds = BillingEngine.calculateRemainingPrepaidSeconds(customAlertLimitSeconds, earlyStartSeconds)
        assertEquals(13L * 60L, remainingSeconds)

        val snap = SessionRuntimeSnapshot(
            status = SessionStatus.RUNNING,
            activeBillingMode = ActiveBillingMode.TIME,
            matchCount = 0,
            currentSegmentMatches = 0,
            accumulatedActiveSeconds = earlyStartSeconds,
            currentSegmentSeconds = earlyStartSeconds,
            runningSinceEpochMs = 1_000_000L,
            lockedSegmentChargeEtb = 0.0,
            prepaidDepositEtb = 0.0,
            prepaidLimitSeconds = customAlertLimitSeconds,
            alarmTriggeredForLimitSeconds = 0L
        )
        assertFalse(SessionStateMachine.shouldTriggerPrepaidAlarm(snap, 1_000_000L + 12 * 60_000L))
        assertTrue(SessionStateMachine.shouldTriggerPrepaidAlarm(snap, 1_000_000L + 13 * 60_000L))
    }
}
