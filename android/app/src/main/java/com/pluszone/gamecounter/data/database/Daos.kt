package com.pluszone.gamecounter.data.database

import androidx.room.*
import com.pluszone.gamecounter.core.domain.ErpSyncStatus
import com.pluszone.gamecounter.core.domain.SessionStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface StationDao {
    @Query("SELECT * FROM stations ORDER BY sortOrder ASC, name ASC")
    fun observeAll(): Flow<List<StationEntity>>

    @Query("SELECT * FROM stations WHERE isEnabled = 1 ORDER BY sortOrder ASC, name ASC")
    fun observeEnabled(): Flow<List<StationEntity>>

    @Query("SELECT * FROM stations ORDER BY sortOrder ASC")
    suspend fun getAllOnce(): List<StationEntity>

    @Query("SELECT * FROM stations WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): StationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<StationEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: StationEntity)

    @Delete
    suspend fun delete(item: StationEntity)
}

@Dao
interface ActivityDao {
    @Query("SELECT * FROM activities ORDER BY sortOrder ASC, name ASC")
    fun observeAll(): Flow<List<ActivityEntity>>

    @Query("SELECT * FROM activities WHERE stationId = :stationId AND isEnabled = 1 ORDER BY sortOrder ASC")
    suspend fun getEnabledForStation(stationId: String): List<ActivityEntity>

    @Query("SELECT * FROM activities ORDER BY sortOrder ASC")
    suspend fun getAllOnce(): List<ActivityEntity>

    @Query("SELECT * FROM activities WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ActivityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<ActivityEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ActivityEntity)

    @Delete
    suspend fun delete(item: ActivityEntity)
}

@Dao
interface SessionDao {
    @Transaction
    @Query("SELECT * FROM sessions WHERE status IN ('RUNNING', 'PAUSED', 'ALARM_DUE') ORDER BY startedAtMs ASC")
    fun observeActiveSessions(): Flow<List<SessionWithExtras>>

    @Transaction
    @Query("SELECT * FROM sessions WHERE status IN ('RUNNING', 'PAUSED', 'ALARM_DUE') ORDER BY startedAtMs ASC")
    suspend fun getActiveSessionsOnce(): List<SessionWithExtras>

    @Transaction
    @Query("SELECT * FROM sessions ORDER BY startedAtMs DESC")
    fun observeAllSessionsWithExtras(): Flow<List<SessionWithExtras>>

    @Query("SELECT * FROM sessions ORDER BY startedAtMs DESC")
    suspend fun getAllOnce(): List<SessionEntity>

    @Transaction
    @Query("SELECT * FROM sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getWithExtrasById(sessionId: String): SessionWithExtras?

    @Query("SELECT * FROM sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getById(sessionId: String): SessionEntity?

    @Query("SELECT * FROM sessions WHERE stationId = :stationId AND status IN ('RUNNING', 'PAUSED', 'ALARM_DUE') LIMIT 1")
    suspend fun getActiveForStation(stationId: String): SessionEntity?

    @Query("SELECT COUNT(*) FROM sessions WHERE dateKey = :dateKey")
    suspend fun countSessionsForDateKey(dateKey: String): Int

    @Query("SELECT * FROM sessions WHERE customerId = :customerId AND status IN ('UNPAID', 'PARTIALLY_PAID') ORDER BY startedAtMs ASC")
    suspend fun getUnpaidForCustomer(customerId: String): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE customerId = :customerId ORDER BY startedAtMs DESC")
    suspend fun getSessionsForCustomer(customerId: String): List<SessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(session: SessionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(sessions: List<SessionEntity>)

    @Query("UPDATE sessions SET status = :status, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateStatus(id: String, status: SessionStatus, updatedAtMs: Long)
}

@Dao
interface SessionExtraDao {
    @Query("SELECT * FROM session_extras ORDER BY createdAtMs ASC")
    suspend fun getAllOnce(): List<SessionExtraEntity>

    @Query("SELECT * FROM session_extras WHERE sessionId = :sessionId ORDER BY createdAtMs ASC")
    suspend fun getForSession(sessionId: String): List<SessionExtraEntity>

    @Query("SELECT COALESCE(SUM(totalEtb), 0.0) FROM session_extras WHERE sessionId = :sessionId")
    suspend fun sumForSession(sessionId: String): Double

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(extra: SessionExtraEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(extras: List<SessionExtraEntity>)

    @Delete
    suspend fun delete(extra: SessionExtraEntity)
}

@Dao
interface CustomerDao {
    @Query("""
        SELECT c.*,
        COALESCE((SELECT COUNT(*) FROM sessions s WHERE s.customerId = c.id AND s.status IN ('UNPAID', 'PARTIALLY_PAID') AND s.outstandingBalanceEtb > 0.009), 0) AS unpaidSessionCount,
        COALESCE((SELECT SUM(s.outstandingBalanceEtb) FROM sessions s WHERE s.customerId = c.id AND s.status IN ('UNPAID', 'PARTIALLY_PAID')), 0.0) AS outstandingBalanceEtb,
        COALESCE((SELECT SUM(p.amountEtb) FROM payments p WHERE p.customerId = c.id), 0.0) AS totalPaidEtb,
        COALESCE((SELECT COUNT(*) FROM sessions s WHERE s.customerId = c.id), 0) AS totalSessionsCount
        FROM customers c
        ORDER BY outstandingBalanceEtb DESC, c.name ASC
    """)
    fun observeCustomerSummaries(): Flow<List<CustomerSummaryRow>>

    @Query("SELECT * FROM customers ORDER BY name ASC")
    suspend fun getAllOnce(): List<CustomerEntity>

    @Query("SELECT * FROM customers WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CustomerEntity?

    @Query("SELECT * FROM customers WHERE normalizedPhone != '' AND normalizedPhone = :normalizedPhone LIMIT 1")
    suspend fun findByNormalizedPhone(normalizedPhone: String): CustomerEntity?

    @Query("SELECT * FROM customers WHERE normalizedName = :normalizedName LIMIT 1")
    suspend fun findByNormalizedName(normalizedName: String): CustomerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(customer: CustomerEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(customers: List<CustomerEntity>)
}

@Dao
interface WalletDao {
    @Query("SELECT * FROM wallets ORDER BY sortOrder ASC, name ASC")
    fun observeAll(): Flow<List<WalletEntity>>

    @Query("SELECT * FROM wallets WHERE isEnabled = 1 ORDER BY sortOrder ASC, name ASC")
    fun observeEnabled(): Flow<List<WalletEntity>>

    @Query("SELECT * FROM wallets ORDER BY sortOrder ASC")
    suspend fun getAllOnce(): List<WalletEntity>

    @Query("SELECT * FROM wallets WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): WalletEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(wallet: WalletEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(wallets: List<WalletEntity>)

    @Delete
    suspend fun delete(wallet: WalletEntity)
}

@Dao
interface PaymentDao {
    @Query("SELECT * FROM payments ORDER BY paidAtMs DESC")
    fun observeAll(): Flow<List<PaymentEntity>>

    @Query("SELECT * FROM payments ORDER BY paidAtMs DESC")
    suspend fun getAllOnce(): List<PaymentEntity>

    @Query("SELECT * FROM payments WHERE sessionId = :sessionId ORDER BY paidAtMs ASC")
    suspend fun getForSession(sessionId: String): List<PaymentEntity>

    @Query("SELECT * FROM payments WHERE customerId = :customerId ORDER BY paidAtMs DESC")
    suspend fun getForCustomer(customerId: String): List<PaymentEntity>

    @Query("SELECT * FROM payments WHERE idempotencyKey = :key LIMIT 1")
    suspend fun findByIdempotencyKey(key: String): PaymentEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(payment: PaymentEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(payments: List<PaymentEntity>)
}

@Dao
interface AuditLogDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestampMs DESC")
    fun observeAll(): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_logs WHERE sessionId = :sessionId ORDER BY timestampMs DESC")
    fun observeForSession(sessionId: String): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_logs ORDER BY timestampMs DESC")
    suspend fun getAllOnce(): List<AuditLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: AuditLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(logs: List<AuditLogEntity>)
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM settings WHERE id = 1 LIMIT 1")
    fun observe(): Flow<SettingsEntity?>

    @Query("SELECT * FROM settings WHERE id = 1 LIMIT 1")
    suspend fun getOnce(): SettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(settings: SettingsEntity)
}

@Dao
interface BackupMetadataDao {
    @Query("SELECT * FROM backup_metadata ORDER BY exportedAtMs DESC")
    fun observeAll(): Flow<List<BackupMetadataEntity>>

    @Query("SELECT * FROM backup_metadata ORDER BY exportedAtMs DESC")
    suspend fun getAllOnce(): List<BackupMetadataEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(meta: BackupMetadataEntity)
}

@Dao
interface ErpSyncQueueDao {
    @Query("SELECT * FROM erp_sync_queue ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<ErpSyncQueueEntity>>

    @Query("SELECT * FROM erp_sync_queue WHERE status IN ('PENDING', 'FAILED') ORDER BY createdAtMs ASC")
    suspend fun getPendingOrFailed(): List<ErpSyncQueueEntity>

    @Query("SELECT * FROM erp_sync_queue WHERE entityType = :entityType AND status IN ('PENDING', 'FAILED') ORDER BY createdAtMs ASC")
    suspend fun getPendingOrFailedByType(entityType: String): List<ErpSyncQueueEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(item: ErpSyncQueueEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ErpSyncQueueEntity)

    @Query("DELETE FROM erp_sync_queue")
    suspend fun clearAll()
}
