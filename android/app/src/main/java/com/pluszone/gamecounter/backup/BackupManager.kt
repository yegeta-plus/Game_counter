package com.pluszone.gamecounter.backup

import androidx.room.withTransaction
import com.pluszone.gamecounter.data.database.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

@Serializable
data class BackupPayload(
    val stations: List<StationEntity>,
    val activities: List<ActivityEntity>,
    val sessions: List<SessionEntity>,
    val sessionExtras: List<SessionExtraEntity>,
    val customers: List<CustomerEntity>,
    val wallets: List<WalletEntity>,
    val payments: List<PaymentEntity>,
    val auditLogs: List<AuditLogEntity>,
    val settings: SettingsEntity
)

@Serializable
data class BackupEnvelope(
    val schemaVersion: Int = 2,
    val exportDateIso: String,
    val exportedAtMs: Long,
    val checksumSha256: String,
    val payload: BackupPayload
)

data class BackupPreview(
    val envelope: BackupEnvelope,
    val isChecksumValid: Boolean,
    val isSchemaCompatible: Boolean,
    val stationCount: Int,
    val activityCount: Int,
    val sessionCount: Int,
    val customerCount: Int,
    val paymentCount: Int,
    val auditLogCount: Int,
    val duplicateSessionCodesCount: Int
)

class BackupManager(
    private val database: AppDatabase,
    private val json: Json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
) {
    private val canonicalJson = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun exportBackupJson(nowMs: Long = System.currentTimeMillis()): Result<Pair<String, BackupMetadataEntity>> {
        return runCatching {
            val payload = BackupPayload(
                stations = database.stationDao().getAllOnce(),
                activities = database.activityDao().getAllOnce(),
                sessions = database.sessionDao().getAllOnce(),
                sessionExtras = database.sessionExtraDao().getAllOnce(),
                customers = database.customerDao().getAllOnce(),
                wallets = database.walletDao().getAllOnce(),
                payments = database.paymentDao().getAllOnce(),
                auditLogs = database.auditLogDao().getAllOnce(),
                settings = database.settingsDao().getOnce() ?: SettingsEntity()
            )
            val checksum = computeSha256(canonicalJson.encodeToString(payload))
            val envelope = BackupEnvelope(
                schemaVersion = CURRENT_SCHEMA_VERSION,
                exportDateIso = Instant.ofEpochMilli(nowMs).toString(),
                exportedAtMs = nowMs,
                checksumSha256 = checksum,
                payload = payload
            )
            val rawJson = json.encodeToString(envelope)
            val totalRecords = payload.stations.size + payload.activities.size + payload.sessions.size +
                payload.customers.size + payload.payments.size + payload.auditLogs.size
            val meta = BackupMetadataEntity(
                id = UUID.randomUUID().toString(),
                schemaVersion = envelope.schemaVersion,
                exportedAtMs = nowMs,
                checksumSha256 = checksum,
                recordCount = totalRecords,
                summary = "Exported ${payload.sessions.size} sessions, ${payload.customers.size} customers, ${payload.payments.size} payments"
            )
            database.backupMetadataDao().insert(meta)
            database.settingsDao().upsert(payload.settings.copy(id = 1, lastBackupAtMs = nowMs, updatedAtMs = nowMs))
            rawJson to meta
        }
    }

    suspend fun previewBackup(rawJson: String): Result<BackupPreview> {
        return runCatching {
            val envelope = json.decodeFromString<BackupEnvelope>(rawJson)
            val recomputed = computeSha256(canonicalJson.encodeToString(envelope.payload))
            val existingCodes = database.sessionDao().getAllOnce().map { it.sessionCode }.toSet()
            val duplicateCount = envelope.payload.sessions.count { it.sessionCode in existingCodes }

            BackupPreview(
                envelope = envelope,
                isChecksumValid = recomputed.equals(envelope.checksumSha256, ignoreCase = true),
                isSchemaCompatible = envelope.schemaVersion in 1..CURRENT_SCHEMA_VERSION,
                stationCount = envelope.payload.stations.size,
                activityCount = envelope.payload.activities.size,
                sessionCount = envelope.payload.sessions.size,
                customerCount = envelope.payload.customers.size,
                paymentCount = envelope.payload.payments.size,
                auditLogCount = envelope.payload.auditLogs.size,
                duplicateSessionCodesCount = duplicateCount
            )
        }
    }

    suspend fun restoreFromPreview(
        preview: BackupPreview,
        replaceExistingConflicts: Boolean
    ): Result<String> {
        if (!preview.isChecksumValid) {
            return Result.failure(IllegalArgumentException("Backup checksum verification failed. File may be corrupted or modified."))
        }
        if (!preview.isSchemaCompatible) {
            return Result.failure(IllegalArgumentException("Unsupported backup schema version: ${preview.envelope.schemaVersion}"))
        }
        val payload = preview.envelope.payload

        return runCatching {
            var importedCount = 0
            database.withTransaction {
                if (replaceExistingConflicts) {
                    database.clearAllTables()
                }

                val existingSessionIds = if (replaceExistingConflicts) emptySet() else {
                    database.sessionDao().getAllOnce().map { it.id }.toSet()
                }
                val existingSessionCodes = if (replaceExistingConflicts) emptySet() else {
                    database.sessionDao().getAllOnce().map { it.sessionCode }.toSet()
                }

                database.settingsDao().upsert(payload.settings.copy(id = 1))
                database.walletDao().upsertAll(payload.wallets)
                database.stationDao().upsertAll(payload.stations)
                database.activityDao().upsertAll(payload.activities)
                database.customerDao().upsertAll(payload.customers)

                val sessionsToImport = payload.sessions.filter {
                    it.id !in existingSessionIds && it.sessionCode !in existingSessionCodes
                }
                importedCount = sessionsToImport.size
                val importedSessionIds = sessionsToImport.map { it.id }.toSet()

                database.sessionDao().upsertAll(sessionsToImport)
                database.sessionExtraDao().upsertAll(payload.sessionExtras.filter { it.sessionId in importedSessionIds })

                payload.payments.filter { it.sessionId in importedSessionIds }.forEach { payment ->
                    database.paymentDao().insertIgnore(payment)
                }
                database.auditLogDao().insertAll(payload.auditLogs.filter { it.sessionId in importedSessionIds })
            }
            "Restored $importedCount session(s) and ${payload.customers.size} customer(s) cleanly."
        }
    }

    fun computeSha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 4
    }
}
