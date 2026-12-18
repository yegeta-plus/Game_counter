package com.pluszone.gamecounter.integrations.erp

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

object DailySummarySchedule {
    val zone: ZoneId = ZoneId.of("Africa/Addis_Ababa")
    private val closeTime = LocalTime.of(22, 30)

    fun runAt(date: LocalDate): Instant = date.atTime(closeTime).atZone(zone).toInstant()

    fun delayMillis(date: LocalDate, now: Instant): Long =
        Duration.between(now, runAt(date)).toMillis().coerceAtLeast(0L)
}
