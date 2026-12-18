package com.pluszone.gamecounter.core.session

import com.pluszone.gamecounter.core.billing.BillingEngine
import com.pluszone.gamecounter.core.domain.ActiveBillingMode
import com.pluszone.gamecounter.core.domain.BillingMode
import com.pluszone.gamecounter.core.domain.SessionStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SessionRuntimeSnapshot(
    val status: SessionStatus,
    val activeBillingMode: ActiveBillingMode,
    val matchCount: Int,
    val currentSegmentMatches: Int,
    val accumulatedActiveSeconds: Long,
    val currentSegmentSeconds: Long,
    val runningSinceEpochMs: Long?,
    val lockedSegmentChargeEtb: Double,
    val prepaidDepositEtb: Double,
    val prepaidLimitSeconds: Long,
    val alarmTriggeredForLimitSeconds: Long
)

object SessionStateMachine {

    fun computeLiveActiveSeconds(
        accumulatedActiveSeconds: Long,
        status: SessionStatus,
        runningSinceEpochMs: Long?,
        nowEpochMs: Long
    ): Long {
        if (status != SessionStatus.RUNNING || runningSinceEpochMs == null) {
            return accumulatedActiveSeconds.coerceAtLeast(0L)
        }
        val deltaSeconds = ((nowEpochMs - runningSinceEpochMs) / 1000L).coerceAtLeast(0L)
        return (accumulatedActiveSeconds + deltaSeconds).coerceAtLeast(0L)
    }

    fun computeLiveSegmentSeconds(
        currentSegmentSeconds: Long,
        status: SessionStatus,
        runningSinceEpochMs: Long?,
        nowEpochMs: Long
    ): Long {
        if (status != SessionStatus.RUNNING || runningSinceEpochMs == null) {
            return currentSegmentSeconds.coerceAtLeast(0L)
        }
        val deltaSeconds = ((nowEpochMs - runningSinceEpochMs) / 1000L).coerceAtLeast(0L)
        return (currentSegmentSeconds + deltaSeconds).coerceAtLeast(0L)
    }

    fun canStartOnStation(hasExistingActiveSessionOnStation: Boolean): Boolean {
        return !hasExistingActiveSessionOnStation
    }

    fun canMoveToStation(targetHasExistingActiveSession: Boolean): Boolean {
        return !targetHasExistingActiveSession
    }

    fun startOrResume(
        snapshot: SessionRuntimeSnapshot,
        nowEpochMs: Long
    ): SessionRuntimeSnapshot {
        if (!snapshot.status.isActive && snapshot.status != SessionStatus.IDLE) {
            return snapshot
        }
        if (snapshot.status == SessionStatus.RUNNING) {
            return snapshot
        }
        return snapshot.copy(
            status = SessionStatus.RUNNING,
            runningSinceEpochMs = nowEpochMs
        )
    }

    fun pause(
        snapshot: SessionRuntimeSnapshot,
        nowEpochMs: Long
    ): SessionRuntimeSnapshot {
        if (snapshot.status != SessionStatus.RUNNING) {
            return snapshot
        }
        val liveTotal = computeLiveActiveSeconds(
            snapshot.accumulatedActiveSeconds,
            snapshot.status,
            snapshot.runningSinceEpochMs,
            nowEpochMs
        )
        val liveSegment = computeLiveSegmentSeconds(
            snapshot.currentSegmentSeconds,
            snapshot.status,
            snapshot.runningSinceEpochMs,
            nowEpochMs
        )
        return snapshot.copy(
            status = SessionStatus.PAUSED,
            accumulatedActiveSeconds = liveTotal,
            currentSegmentSeconds = liveSegment,
            runningSinceEpochMs = null
        )
    }

    fun adjustMinutes(
        snapshot: SessionRuntimeSnapshot,
        deltaMinutes: Int,
        nowEpochMs: Long
    ): SessionRuntimeSnapshot {
        val pausedOrSynced = if (snapshot.status == SessionStatus.RUNNING && snapshot.runningSinceEpochMs != null) {
            val liveTotal = computeLiveActiveSeconds(
                snapshot.accumulatedActiveSeconds,
                snapshot.status,
                snapshot.runningSinceEpochMs,
                nowEpochMs
            )
            val liveSegment = computeLiveSegmentSeconds(
                snapshot.currentSegmentSeconds,
                snapshot.status,
                snapshot.runningSinceEpochMs,
                nowEpochMs
            )
            snapshot.copy(
                accumulatedActiveSeconds = liveTotal,
                currentSegmentSeconds = liveSegment,
                runningSinceEpochMs = nowEpochMs
            )
        } else snapshot

        val deltaSeconds = deltaMinutes * 60L
        val nextTotal = (pausedOrSynced.accumulatedActiveSeconds + deltaSeconds).coerceAtLeast(0L)
        val nextSegment = (pausedOrSynced.currentSegmentSeconds + deltaSeconds).coerceAtLeast(0L)
        return pausedOrSynced.copy(
            accumulatedActiveSeconds = nextTotal,
            currentSegmentSeconds = nextSegment
        )
    }

    fun switchBillingMode(
        snapshot: SessionRuntimeSnapshot,
        allowedBillingMode: BillingMode,
        targetMode: ActiveBillingMode,
        pricePerGameEtb: Double,
        timedPricePerIntervalEtb: Double,
        intervalMinutes: Int,
        roundingPolicy: com.pluszone.gamecounter.core.domain.RoundingPolicy,
        nowEpochMs: Long
    ): SessionRuntimeSnapshot {
        if (allowedBillingMode != BillingMode.BOTH || snapshot.activeBillingMode == targetMode) {
            return snapshot
        }
        val liveTotal = computeLiveActiveSeconds(
            snapshot.accumulatedActiveSeconds,
            snapshot.status,
            snapshot.runningSinceEpochMs,
            nowEpochMs
        )
        val liveSegment = computeLiveSegmentSeconds(
            snapshot.currentSegmentSeconds,
            snapshot.status,
            snapshot.runningSinceEpochMs,
            nowEpochMs
        )
        val currentChargeToLock = if (snapshot.activeBillingMode == ActiveBillingMode.GAME) {
            BillingEngine.calculateGameCharge(snapshot.currentSegmentMatches, pricePerGameEtb)
        } else {
            BillingEngine.calculateTimedCharge(
                elapsedActiveSeconds = liveSegment,
                intervalMinutes = intervalMinutes,
                pricePerIntervalEtb = timedPricePerIntervalEtb,
                roundingPolicy = roundingPolicy
            )
        }
        return snapshot.copy(
            activeBillingMode = targetMode,
            accumulatedActiveSeconds = liveTotal,
            currentSegmentSeconds = 0L,
            currentSegmentMatches = 0,
            runningSinceEpochMs = if (snapshot.status == SessionStatus.RUNNING) nowEpochMs else null,
            lockedSegmentChargeEtb = BillingEngine.roundCurrency(
                snapshot.lockedSegmentChargeEtb + currentChargeToLock
            )
        )
    }

    fun shouldTriggerPrepaidAlarm(
        snapshot: SessionRuntimeSnapshot,
        nowEpochMs: Long
    ): Boolean {
        if (snapshot.prepaidLimitSeconds <= 0L) return false
        if (snapshot.status != SessionStatus.RUNNING) return false
        if (snapshot.alarmTriggeredForLimitSeconds >= snapshot.prepaidLimitSeconds) return false
        val liveElapsed = computeLiveActiveSeconds(
            snapshot.accumulatedActiveSeconds,
            snapshot.status,
            snapshot.runningSinceEpochMs,
            nowEpochMs
        )
        return liveElapsed >= snapshot.prepaidLimitSeconds
    }

    fun markAlarmDue(
        snapshot: SessionRuntimeSnapshot,
        nowEpochMs: Long
    ): SessionRuntimeSnapshot {
        val liveTotal = computeLiveActiveSeconds(
            snapshot.accumulatedActiveSeconds,
            snapshot.status,
            snapshot.runningSinceEpochMs,
            nowEpochMs
        )
        val liveSegment = computeLiveSegmentSeconds(
            snapshot.currentSegmentSeconds,
            snapshot.status,
            snapshot.runningSinceEpochMs,
            nowEpochMs
        )
        return snapshot.copy(
            status = SessionStatus.ALARM_DUE,
            accumulatedActiveSeconds = liveTotal,
            currentSegmentSeconds = liveSegment,
            runningSinceEpochMs = null,
            alarmTriggeredForLimitSeconds = snapshot.prepaidLimitSeconds
        )
    }

    fun stopAlarmKeepSession(
        snapshot: SessionRuntimeSnapshot,
        resumeImmediately: Boolean,
        nowEpochMs: Long
    ): SessionRuntimeSnapshot {
        if (snapshot.status != SessionStatus.ALARM_DUE) return snapshot
        return snapshot.copy(
            status = if (resumeImmediately) SessionStatus.RUNNING else SessionStatus.PAUSED,
            runningSinceEpochMs = if (resumeImmediately) nowEpochMs else null
        )
    }

    fun resolvePaymentStatus(
        finalTotalEtb: Double,
        prepaidDepositEtb: Double,
        totalPaidEtb: Double
    ): SessionStatus {
        val netPayable = (finalTotalEtb - prepaidDepositEtb).coerceAtLeast(0.0)
        return when {
            totalPaidEtb >= netPayable - 0.009 -> SessionStatus.PAID
            totalPaidEtb > 0.009 -> SessionStatus.PARTIALLY_PAID
            else -> SessionStatus.UNPAID
        }
    }

    fun validatePaymentAmount(
        paymentAmountEtb: Double,
        remainingBalanceEtb: Double
    ): Result<Double> {
        val roundedPayment = BillingEngine.roundCurrency(paymentAmountEtb)
        val roundedRemaining = BillingEngine.roundCurrency(remainingBalanceEtb)
        if (roundedPayment <= 0.0) {
            return Result.failure(IllegalArgumentException("Payment amount must be greater than zero."))
        }
        if (roundedPayment > roundedRemaining + 0.009) {
            return Result.failure(
                IllegalArgumentException("Overpayment prevented: maximum due is $roundedRemaining ETB.")
            )
        }
        return Result.success(roundedPayment.coerceAtMost(roundedRemaining))
    }
}

object SessionCodeGenerator {
    private val dateFormatter = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US)

    fun formatCode(date: LocalDate, dailySequence: Int): String {
        val seq = dailySequence.coerceAtLeast(1)
        return String.format(Locale.US, "S%s-%03d", date.format(dateFormatter), seq)
    }

    fun dateKeyFromEpoch(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        val date = Instant.ofEpochMilli(epochMs).atZone(zoneId).toLocalDate()
        return date.format(dateFormatter)
    }
}
