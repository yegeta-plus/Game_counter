package com.pluszone.gamecounter.integrations.erp

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

object DailySummaryScheduler {
    private const val WORK_PREFIX = "game-counter-daily-summary-"
    private const val DATE_KEY = "summary_date_key"

    fun scheduleToday(context: Context) {
        scheduleForDate(context, LocalDate.now(DailySummarySchedule.zone))
    }

    fun scheduleForDate(context: Context, date: LocalDate) {
        val dateKey = date.format(DateTimeFormatter.BASIC_ISO_DATE)
        val request = OneTimeWorkRequestBuilder<DailySummaryWorker>()
            .setInputData(workDataOf(DATE_KEY to dateKey))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setInitialDelay(
                DailySummarySchedule.delayMillis(date, Instant.now()),
                TimeUnit.MILLISECONDS
            )
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_PREFIX + dateKey,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    internal fun dateKey(inputData: androidx.work.Data): String? = inputData.getString(DATE_KEY)
}
