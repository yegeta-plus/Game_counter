package com.pluszone.gamecounter.integrations.erp

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.pluszone.gamecounter.app.PlusZoneApplication
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class DailySummaryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val dateKey = DailySummaryScheduler.dateKey(inputData)
            ?: return Result.failure()
        val date = runCatching {
            LocalDate.parse(dateKey, DateTimeFormatter.BASIC_ISO_DATE)
        }.getOrElse {
            Log.e(TAG, "Invalid daily summary date key: $dateKey", it)
            return Result.failure()
        }
        val app = applicationContext as? PlusZoneApplication
            ?: return Result.failure()

        return try {
            app.container.repository.enqueueDailySummary(dateKey)
            val sync = app.container.erpSyncManager.sendDailySummaries()
            if (sync.failed > 0) {
                Result.retry()
            } else {
                DailySummaryScheduler.scheduleForDate(applicationContext, date.plusDays(1))
                Result.success()
            }
        } catch (error: Exception) {
            Log.e(TAG, "Daily summary sync failed for $dateKey", error)
            Result.retry()
        }
    }

    private companion object {
        const val TAG = "DailySummaryWorker"
    }
}
