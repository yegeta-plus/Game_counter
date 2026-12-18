package com.pluszone.gamecounter

import com.pluszone.gamecounter.integrations.erp.DailySummarySchedule
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class DailySummaryScheduleTest {
    @Test
    fun schedulesAt1030PmEthiopiaTime() {
        val date = LocalDate.of(2026, 12, 18)
        assertEquals(
            Instant.parse("2026-12-18T19:30:00Z"),
            DailySummarySchedule.runAt(date)
        )
    }

    @Test
    fun overdueCloseRunsImmediately() {
        val date = LocalDate.of(2026, 12, 18)
        assertEquals(
            0L,
            DailySummarySchedule.delayMillis(date, Instant.parse("2026-12-18T19:45:00Z"))
        )
    }

    @Test
    fun beforeCloseWaitsUntil1030PmEthiopiaTime() {
        val date = LocalDate.of(2026, 12, 18)
        assertEquals(
            30 * 60 * 1000L,
            DailySummarySchedule.delayMillis(date, Instant.parse("2026-12-18T19:00:00Z"))
        )
    }
}
