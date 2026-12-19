package com.pluszone.gamecounter.data.database

import androidx.room.*
import com.pluszone.gamecounter.core.domain.*
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "stations")
data class StationEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sortOrder: Int,
    val isEnabled: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "activities",
    foreignKeys = [
        ForeignKey(
            entity = StationEntity::class,
            parentColumns = ["id"],
            childColumns = ["stationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("stationId")]
)
data class ActivityEntity(
    @PrimaryKey val id: String,
    val stationId: String,
    val name: String,
    val type: ActivityType,
    val billingMode: BillingMode,
    val pricePerGameEtb: Double,
    val timedPricePerIntervalEtb: Double,
    val sortOrder: Int = 0,
    val isEnabled: Boolean = true
)

@Serializable
@Entity(
    tableName = "sessions",
    indices = [
        Index(value = ["sessionCode"], unique = true),
        Index(value = ["stationId"]),
        Index(value = ["status"]),
        Index(value = ["customerId"]),
        Index(value = ["dateKey"])
    ]
)
data class SessionEntity(
    @PrimaryKey val id: String,
    val sessionCode: String,
    val dateKey: String,
    val stationId: String,
    val stationNameSnapshot: String,
    val stationsUsedCsv: String,
    val activityId: String,
    val activityNameSnapshot: String,
    val activityType: ActivityType,
    val allowedBillingMode: BillingMode,
    val activeBillingMode: ActiveBillingMode,
    val playerMode: PlayerMode = PlayerMode.SINGLE_PLAYER,
    val loserPaysTarget: LoserPaysTarget = LoserPaysTarget.NONE,
    val status: SessionStatus,
    val matchCount: Int = 0,
    val currentSegmentMatches: Int = 0,
    val accumulatedActiveSeconds: Long = 0L,
    val currentSegmentSeconds: Long = 0L,
    val runningSinceEpochMs: Long? = null,
    val lockedSegmentChargeEtb: Double = 0.0,
    val snapshotPricePerGameEtb: Double = 0.0,
    val snapshotTimedPriceEtb: Double = 0.0,
    val snapshotIntervalMinutes: Int = 10,
    val roundingPolicy: RoundingPolicy = RoundingPolicy.ROUND_UP,
    val prepaidDepositEtb: Double = 0.0,
    val prepaidLimitSeconds: Long = 0L,
    val alarmTriggeredForLimitSeconds: Long = 0L,
    val extrasTotalEtb: Double = 0.0,
    val manualTotalOverrideEtb: Double? = null,
    val finalTotalEtb: Double = 0.0,
    val refundEtb: Double = 0.0,
    val amountPaidEtb: Double = 0.0,
    val outstandingBalanceEtb: Double = 0.0,
    val customerId: String? = null,
    val customerNameSnapshot: String? = null,
    val customerPhoneSnapshot: String? = null,
    val primaryWalletId: String? = null,
    val startedAtMs: Long,
    val finishedAtMs: Long? = null,
    val backdatedReferenceMs: Long? = null,
    val lastAddedAtMs: Long? = null,
    val notes: String = "",
    val updatedAtMs: Long = startedAtMs
)

@Serializable
@Entity(
    tableName = "session_extras",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("sessionId")]
)
data class SessionExtraEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val name: String,
    val category: ExtraCategory,
    val quantity: Int,
    val unitPriceEtb: Double,
    val totalEtb: Double,
    val createdAtMs: Long
)

@Serializable
@Entity(
    tableName = "customers",
    indices = [
        Index(value = ["normalizedName"]),
        Index(value = ["normalizedPhone"])
    ]
)
data class CustomerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val normalizedName: String,
    val phone: String = "",
    val normalizedPhone: String = "",
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
@Entity(
    tableName = "wallets"
)
data class WalletEntity(
    @PrimaryKey val id: String,
    val name: String,
    val isDigital: Boolean,
    val isErpConnected: Boolean = false,
    val isEnabled: Boolean = true,
    val sortOrder: Int = 0
)

@Serializable
@Entity(
    tableName = "payments",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("sessionId"),
        Index("customerId"),
        Index(value = ["idempotencyKey"], unique = true)
    ]
)
data class PaymentEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val customerId: String? = null,
    val walletId: String,
    val walletNameSnapshot: String,
    val isDigital: Boolean,
    val amountEtb: Double,
    val idempotencyKey: String,
    val paidAtMs: Long,
    val note: String = ""
)

@Serializable
@Entity(
    tableName = "audit_logs",
    indices = [Index("sessionId"), Index("timestampMs")]
)
data class AuditLogEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val sessionCode: String,
    val timestampMs: Long,
    val action: String,
    val previousValue: String,
    val newValue: String,
    val summary: String
)

@Serializable
@Entity(tableName = "settings")
data class SettingsEntity(
    @PrimaryKey val id: Int = 1,
    val businessName: String = "PlusZone",
    val currency: String = "ETB",
    val timedIntervalMinutes: Int = 10,
    val roundingPolicy: RoundingPolicy = RoundingPolicy.ROUND_UP,
    val autoStartTimerOnFirstAdd: Boolean = true,
    val floatingBubbleEnabled: Boolean = true,
    val quickExtraAmountsCsv: String = "5,10,50,100,200",
    val quickDepositAmountsCsv: String = "20,40,50,100,200",
    val erpEnabled: Boolean = false,
    val erpBaseUrl: String = "",
    val erpConflictPolicy: ErpConflictPolicy = ErpConflictPolicy.LOCAL_AUTHORITATIVE,
    val lastBackupAtMs: Long? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "backup_metadata")
data class BackupMetadataEntity(
    @PrimaryKey val id: String,
    val schemaVersion: Int,
    val exportedAtMs: Long,
    val checksumSha256: String,
    val recordCount: Int,
    val summary: String
)

@Serializable
@Entity(
    tableName = "erp_sync_queue",
    indices = [Index("status"), Index("createdAtMs")]
)
data class ErpSyncQueueEntity(
    @PrimaryKey val transactionId: String,
    val entityType: String,
    val entityId: String,
    val payloadJson: String,
    val status: ErpSyncStatus,
    val attemptCount: Int = 0,
    val lastError: String? = null,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

data class SessionWithExtras(
    @Embedded val session: SessionEntity,
    @Relation(parentColumn = "id", entityColumn = "sessionId")
    val extras: List<SessionExtraEntity>,
    @Relation(parentColumn = "id", entityColumn = "sessionId")
    val payments: List<PaymentEntity>
)

data class CustomerSummaryRow(
    @Embedded val customer: CustomerEntity,
    val unpaidSessionCount: Int,
    val outstandingBalanceEtb: Double,
    val totalPaidEtb: Double,
    val totalSessionsCount: Int
)
