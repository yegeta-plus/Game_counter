package com.pluszone.gamecounter.integrations.erp

import com.pluszone.gamecounter.core.domain.ErpSyncStatus
import com.pluszone.gamecounter.data.database.AppDatabase
import com.pluszone.gamecounter.data.repository.PreferencesStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class ErpSyncSummary(
    val attempted: Int,
    val succeeded: Int,
    val failed: Int,
    val message: String
)

class ErpSyncManager(
    private val database: AppDatabase,
    private val preferencesStore: PreferencesStore
) {
    private val queueDao = database.erpSyncQueueDao()
    private val settingsDao = database.settingsDao()

    suspend fun testConnection(baseUrl: String, apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        if (cleanUrl.isEmpty() || !cleanUrl.startsWith("https://", ignoreCase = true)) {
            return@withContext Result.failure(IllegalArgumentException("Enter a valid HTTPS Firebase Functions URL"))
        }
        runCatching {
            val conn = (URL("$cleanUrl/submitGameCounterDailySummary").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 6000
                if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }
            val code = conn.responseCode
            conn.disconnect()
            if (code in 200..299) {
                "Connected to Plus Game Zone ERP (HTTP $code)"
            } else {
                error("ERP responded with HTTP $code")
            }
        }
    }

    suspend fun sendNow(): ErpSyncSummary = withContext(Dispatchers.IO) {
        val settings = settingsDao.getOnce()
        if (settings == null || !settings.erpEnabled || settings.erpBaseUrl.isBlank()) {
            return@withContext ErpSyncSummary(0, 0, 0, "Plus Game Zone ERP is disconnected.")
        }
        val pending = queueDao.getPendingOrFailed()
        syncPending(
            settings.erpBaseUrl,
            preferencesStore.erpApiKey.first(),
            pending,
            "/api/game-counter/transactions",
            conflictPolicy = settings.erpConflictPolicy.name
        )
    }

    suspend fun sendDailySummaries(): ErpSyncSummary = withContext(Dispatchers.IO) {
        val settings = settingsDao.getOnce()
        if (settings == null || !settings.erpEnabled || settings.erpBaseUrl.isBlank()) {
            return@withContext ErpSyncSummary(0, 0, 0, "Plus Game Zone ERP is disconnected.")
        }
        val pending = queueDao.getPendingOrFailedByType("DAILY_SUMMARY")
        syncPending(
            settings.erpBaseUrl,
            preferencesStore.erpApiKey.first(),
            pending,
            "/submitGameCounterDailySummary",
            requireHttps = true
        )
    }

    private suspend fun syncPending(
        baseUrl: String,
        apiKey: String,
        pending: List<com.pluszone.gamecounter.data.database.ErpSyncQueueEntity>,
        endpointPath: String,
        requireHttps: Boolean = false,
        conflictPolicy: String? = null
    ): ErpSyncSummary {
        if (pending.isEmpty()) {
            return ErpSyncSummary(0, 0, 0, "All queued summaries are already synchronized.")
        }
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (requireHttps && !cleanBase.startsWith("https://", ignoreCase = true)) {
            return ErpSyncSummary(pending.size, 0, pending.size, "Daily summary endpoint must use HTTPS.")
        }
        var successCount = 0
        var failCount = 0

        for (item in pending) {
            val nowMs = System.currentTimeMillis()
            val result = runCatching {
                val conn = (URL("$cleanBase$endpointPath").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("X-Idempotency-Key", item.transactionId)
                    if (conflictPolicy != null) {
                        setRequestProperty("X-Conflict-Policy", conflictPolicy)
                    }
                    if (apiKey.isNotBlank()) {
                        setRequestProperty("Authorization", "Bearer $apiKey")
                    }
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(item.payloadJson)
                }
                val code = conn.responseCode
                conn.disconnect()
                if (code !in 200..299) {
                    error("HTTP $code")
                }
            }

            if (result.isSuccess) {
                successCount++
                queueDao.upsert(
                    item.copy(
                        status = ErpSyncStatus.SYNCED,
                        attemptCount = item.attemptCount + 1,
                        lastError = null,
                        updatedAtMs = nowMs
                    )
                )
            } else {
                failCount++
                queueDao.upsert(
                    item.copy(
                        status = ErpSyncStatus.FAILED,
                        attemptCount = item.attemptCount + 1,
                        lastError = result.exceptionOrNull()?.message ?: "Network error",
                        updatedAtMs = nowMs
                    )
                )
            }
        }

        return ErpSyncSummary(
            attempted = pending.size,
            succeeded = successCount,
            failed = failCount,
            message = "Synced $successCount/${pending.size} queued daily summary/summaries."
        )
    }
}
