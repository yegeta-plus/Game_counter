package com.pluszone.gamecounter.core.billing

import com.pluszone.gamecounter.core.domain.ActiveBillingMode
import com.pluszone.gamecounter.core.domain.RoundingPolicy
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.round

data class ChargeBreakdown(
    val gameChargeEtb: Double,
    val timedChargeEtb: Double,
    val lockedSegmentChargeEtb: Double,
    val extrasChargeEtb: Double,
    val calculatedTotalEtb: Double,
    val finalTotalEtb: Double,
    val prepaidDepositEtb: Double,
    val refundEtb: Double,
    val netDueAfterPrepaidEtb: Double
)

object BillingEngine {

    fun roundCurrency(value: Double): Double {
        if (value.isNaN() || value.isInfinite()) return 0.0
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toDouble()
    }

    fun calculateGameCharge(matchCount: Int, pricePerGameEtb: Double): Double {
        val safeMatches = max(0, matchCount)
        return roundCurrency(safeMatches * max(0.0, pricePerGameEtb))
    }

    fun calculateTimedCharge(
        elapsedActiveSeconds: Long,
        intervalMinutes: Int,
        pricePerIntervalEtb: Double,
        roundingPolicy: RoundingPolicy
    ): Double {
        if (elapsedActiveSeconds <= 0L || intervalMinutes <= 0 || pricePerIntervalEtb <= 0.0) {
            return 0.0
        }
        val intervalSeconds = intervalMinutes * 60.0
        val exactIntervals = elapsedActiveSeconds.toDouble() / intervalSeconds
        val raw = when (roundingPolicy) {
            RoundingPolicy.ROUND_UP -> ceil(exactIntervals) * pricePerIntervalEtb
            RoundingPolicy.ROUND_NEAREST -> round(exactIntervals) * pricePerIntervalEtb
            RoundingPolicy.FLOOR -> floor(exactIntervals) * pricePerIntervalEtb
            RoundingPolicy.EXACT_PRO_RATA -> exactIntervals * pricePerIntervalEtb
        }
        return roundCurrency(raw)
    }

    fun calculatePrepaidSeconds(
        depositEtb: Double,
        timedPricePerIntervalEtb: Double,
        intervalMinutes: Int
    ): Long {
        if (depositEtb <= 0.0 || timedPricePerIntervalEtb <= 0.0 || intervalMinutes <= 0) {
            return 0L
        }
        val intervals = depositEtb / timedPricePerIntervalEtb
        return round(intervals * intervalMinutes * 60.0).toLong().coerceAtLeast(0L)
    }

    fun calculatePrepaidMinutesPreview(
        depositEtb: Double,
        timedPricePerIntervalEtb: Double,
        intervalMinutes: Int
    ): Double {
        val seconds = calculatePrepaidSeconds(depositEtb, timedPricePerIntervalEtb, intervalMinutes)
        return roundCurrency(seconds / 60.0)
    }

    fun calculateRemainingPrepaidSeconds(
        prepaidLimitSeconds: Long,
        elapsedActiveSeconds: Long
    ): Long {
        if (prepaidLimitSeconds <= 0L) return 0L
        return (prepaidLimitSeconds - elapsedActiveSeconds).coerceAtLeast(0L)
    }

    fun calculateRefund(prepaidDepositEtb: Double, finalTotalEtb: Double): Double {
        if (prepaidDepositEtb <= 0.0) return 0.0
        return roundCurrency((prepaidDepositEtb - finalTotalEtb).coerceAtLeast(0.0))
    }

    fun calculateChargeBreakdown(
        activeBillingMode: ActiveBillingMode,
        currentSegmentMatches: Int,
        pricePerGameEtb: Double,
        currentSegmentSeconds: Long,
        intervalMinutes: Int,
        timedPricePerIntervalEtb: Double,
        roundingPolicy: RoundingPolicy,
        lockedSegmentChargeEtb: Double,
        extrasTotalEtb: Double,
        prepaidDepositEtb: Double,
        manualTotalOverrideEtb: Double? = null
    ): ChargeBreakdown {
        val activeGameCharge = if (activeBillingMode == ActiveBillingMode.GAME) {
            calculateGameCharge(currentSegmentMatches, pricePerGameEtb)
        } else 0.0

        val activeTimedCharge = if (activeBillingMode == ActiveBillingMode.TIME) {
            calculateTimedCharge(
                elapsedActiveSeconds = currentSegmentSeconds,
                intervalMinutes = intervalMinutes,
                pricePerIntervalEtb = timedPricePerIntervalEtb,
                roundingPolicy = roundingPolicy
            )
        } else 0.0

        val calculatedTotal = roundCurrency(
            lockedSegmentChargeEtb + activeGameCharge + activeTimedCharge + extrasTotalEtb
        )
        val finalTotal = roundCurrency(manualTotalOverrideEtb ?: calculatedTotal)
        val refund = calculateRefund(prepaidDepositEtb, finalTotal)
        val netDue = roundCurrency((finalTotal - prepaidDepositEtb).coerceAtLeast(0.0))

        return ChargeBreakdown(
            gameChargeEtb = activeGameCharge,
            timedChargeEtb = activeTimedCharge,
            lockedSegmentChargeEtb = roundCurrency(lockedSegmentChargeEtb),
            extrasChargeEtb = roundCurrency(extrasTotalEtb),
            calculatedTotalEtb = calculatedTotal,
            finalTotalEtb = finalTotal,
            prepaidDepositEtb = roundCurrency(prepaidDepositEtb),
            refundEtb = refund,
            netDueAfterPrepaidEtb = netDue
        )
    }

    fun formatEtb(amount: Double, currency: String = "ETB"): String {
        val rounded = roundCurrency(amount)
        return if (rounded % 1.0 == 0.0) {
            "${rounded.toLong()} $currency"
        } else {
            String.format(java.util.Locale.US, "%.2f %s", rounded, currency)
        }
    }

    fun formatDuration(totalSeconds: Long): String {
        val safe = totalSeconds.coerceAtLeast(0L)
        val hours = safe / 3600
        val minutes = (safe % 3600) / 60
        val seconds = safe % 60
        return if (hours > 0) {
            String.format(java.util.Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
        }
    }
}
