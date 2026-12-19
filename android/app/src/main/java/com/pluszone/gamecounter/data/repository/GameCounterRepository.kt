package com.pluszone.gamecounter.data.repository

import androidx.room.withTransaction
import com.pluszone.gamecounter.core.billing.BillingEngine
import com.pluszone.gamecounter.core.billing.ChargeBreakdown
import com.pluszone.gamecounter.core.domain.*
import com.pluszone.gamecounter.core.session.SessionCodeGenerator
import com.pluszone.gamecounter.core.session.SessionRuntimeSnapshot
import com.pluszone.gamecounter.core.session.SessionStateMachine
import com.pluszone.gamecounter.data.database.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

interface AlarmSyncHook {
    suspend fun syncSessionAlarm(session: SessionEntity)
    suspend fun cancelSessionAlarm(sessionId: String)
    suspend fun stopRingingForSession(sessionId: String)
}

class NoOpAlarmSyncHook : AlarmSyncHook {
    override suspend fun syncSessionAlarm(session: SessionEntity) {}
    override suspend fun cancelSessionAlarm(sessionId: String) {}
    override suspend fun stopRingingForSession(sessionId: String) {}
}

class GameCounterRepository(
    val database: AppDatabase,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
) {
    var alarmHook: AlarmSyncHook = NoOpAlarmSyncHook()

    private val stationDao = database.stationDao()
    private val activityDao = database.activityDao()
    private val sessionDao = database.sessionDao()
    private val extraDao = database.sessionExtraDao()
    private val customerDao = database.customerDao()
    private val walletDao = database.walletDao()
    private val paymentDao = database.paymentDao()
    private val auditLogDao = database.auditLogDao()
    private val settingsDao = database.settingsDao()
    private val backupMetaDao = database.backupMetadataDao()
    private val erpQueueDao = database.erpSyncQueueDao()

    val stations: Flow<List<StationEntity>> = stationDao.observeAll()
    val enabledStations: Flow<List<StationEntity>> = stationDao.observeEnabled()
    val activities: Flow<List<ActivityEntity>> = activityDao.observeAll()
    val activeSessions: Flow<List<SessionWithExtras>> = sessionDao.observeActiveSessions()
    val allSessions: Flow<List<SessionWithExtras>> = sessionDao.observeAllSessionsWithExtras()
    val customers: Flow<List<CustomerSummaryRow>> = customerDao.observeCustomerSummaries()
    val wallets: Flow<List<WalletEntity>> = walletDao.observeAll()
    val enabledWallets: Flow<List<WalletEntity>> = walletDao.observeEnabled()
    val payments: Flow<List<PaymentEntity>> = paymentDao.observeAll()
    val auditLogs: Flow<List<AuditLogEntity>> = auditLogDao.observeAll()
    val backupHistory: Flow<List<BackupMetadataEntity>> = backupMetaDao.observeAll()
    val erpQueue: Flow<List<ErpSyncQueueEntity>> = erpQueueDao.observeAll()

    val settings: Flow<SettingsEntity> = settingsDao.observe().map { it ?: SettingsEntity() }

    suspend fun ensureInitialized() {
        AppDatabase.seedDefaultsIfEmpty(database)
    }

    suspend fun getSettingsOnce(): SettingsEntity {
        ensureInitialized()
        return settingsDao.getOnce() ?: SettingsEntity()
    }

    suspend fun updateSettings(updated: SettingsEntity) {
        settingsDao.upsert(updated.copy(id = 1, updatedAtMs = System.currentTimeMillis()))
    }

    suspend fun saveStation(station: StationEntity) {
        stationDao.upsert(station)
    }

    suspend fun saveActivity(activity: ActivityEntity) {
        activityDao.upsert(activity)
    }

    suspend fun deleteActivity(activity: ActivityEntity) {
        activityDao.delete(activity)
    }

    suspend fun saveWallet(wallet: WalletEntity) {
        walletDao.upsert(wallet)
    }

    suspend fun startSession(
        stationId: String,
        activityId: String? = null,
        initialMatches: Int = 0,
        prepaidDepositEtb: Double = 0.0,
        playerMode: PlayerMode = PlayerMode.SINGLE_PLAYER,
        startRunningImmediately: Boolean? = null,
        backdatedReferenceMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
        initialBillingMode: ActiveBillingMode? = null,
        initialElapsedSeconds: Long = 0L,
        alertAtMinutes: Int? = null
    ): Result<SessionEntity> {
        val result = database.withTransaction {
            val existing = sessionDao.getActiveForStation(stationId)
            if (!SessionStateMachine.canStartOnStation(existing != null)) {
                return@withTransaction Result.failure(
                    IllegalStateException("Station already has an active session (${existing?.sessionCode}). Finish or move it first.")
                )
            }
            val station = stationDao.getById(stationId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Station not found."))
            val stationActivities = activityDao.getEnabledForStation(stationId)
            val activity = if (activityId != null) {
                activityDao.getById(activityId)
            } else {
                stationActivities.firstOrNull()
            } ?: return@withTransaction Result.failure(IllegalArgumentException("No enabled activity configured for ${station.name}."))

            val cfg = settingsDao.getOnce() ?: SettingsEntity()
            val initialActiveMode = when (activity.billingMode) {
                BillingMode.TIME -> ActiveBillingMode.TIME
                BillingMode.GAME -> ActiveBillingMode.GAME
                BillingMode.BOTH -> initialBillingMode ?: ActiveBillingMode.GAME
            }
            val shouldRun = startRunningImmediately ?: (
                cfg.autoStartTimerOnFirstAdd || initialActiveMode == ActiveBillingMode.TIME
            )

            val refTime = backdatedReferenceMs ?: nowMs
            val dateKey = SessionCodeGenerator.dateKeyFromEpoch(refTime)
            val seq = sessionDao.countSessionsForDateKey(dateKey) + 1
            val localDate = Instant.ofEpochMilli(refTime).atZone(ZoneId.systemDefault()).toLocalDate()
            val code = SessionCodeGenerator.formatCode(localDate, seq)

            val prepaidSeconds = if (alertAtMinutes != null && alertAtMinutes > 0) {
                alertAtMinutes * 60L
            } else if (
                prepaidDepositEtb > 0.0 &&
                activity.billingMode != BillingMode.GAME &&
                activity.timedPricePerIntervalEtb > 0.0
            ) {
                BillingEngine.calculatePrepaidSeconds(
                    prepaidDepositEtb,
                    activity.timedPricePerIntervalEtb,
                    cfg.timedIntervalMinutes
                )
            } else 0L

            val safeElapsed = initialElapsedSeconds.coerceAtLeast(0L)
            val lastAdded = if (initialMatches > 0 || prepaidDepositEtb > 0.0 || safeElapsed > 0L) {
                backdatedReferenceMs ?: nowMs
            } else nowMs
            val session = SessionEntity(
                id = UUID.randomUUID().toString(),
                sessionCode = code,
                dateKey = dateKey,
                stationId = station.id,
                stationNameSnapshot = station.name,
                stationsUsedCsv = station.name,
                activityId = activity.id,
                activityNameSnapshot = activity.name,
                activityType = activity.type,
                allowedBillingMode = activity.billingMode,
                activeBillingMode = initialActiveMode,
                playerMode = playerMode,
                status = if (shouldRun) SessionStatus.RUNNING else SessionStatus.PAUSED,
                matchCount = initialMatches.coerceAtLeast(0),
                currentSegmentMatches = initialMatches.coerceAtLeast(0),
                accumulatedActiveSeconds = safeElapsed,
                currentSegmentSeconds = safeElapsed,
                runningSinceEpochMs = if (shouldRun) nowMs else null,
                snapshotPricePerGameEtb = activity.pricePerGameEtb,
                snapshotTimedPriceEtb = activity.timedPricePerIntervalEtb,
                snapshotIntervalMinutes = cfg.timedIntervalMinutes,
                roundingPolicy = cfg.roundingPolicy,
                prepaidDepositEtb = BillingEngine.roundCurrency(prepaidDepositEtb),
                prepaidLimitSeconds = prepaidSeconds,
                startedAtMs = nowMs,
                backdatedReferenceMs = backdatedReferenceMs,
                lastAddedAtMs = lastAdded,
                updatedAtMs = nowMs
            ).let { recalculateAndStamp(it, nowMs) }

            sessionDao.upsert(session)
            Result.success(session)
        }
        result.getOrNull()?.let { alarmHook.syncSessionAlarm(it) }
        return result
    }

    suspend fun adjustMatches(
        sessionId: String,
        delta: Int,
        backdatedReferenceMs: Long? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Result<SessionEntity> {
        val result = database.withTransaction {
            val session = sessionDao.getById(sessionId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Session not found"))
            if (!session.status.isActive) {
                return@withTransaction Result.failure(IllegalStateException("Session is closed"))
            }
            val cfg = settingsDao.getOnce() ?: SettingsEntity()
            val nextTotalMatches = (session.matchCount + delta).coerceAtLeast(0)
            val nextSegmentMatches = (session.currentSegmentMatches + delta).coerceAtLeast(0)
            val autoStart = cfg.autoStartTimerOnFirstAdd &&
                session.matchCount == 0 && delta > 0 && session.status == SessionStatus.PAUSED

            val updated = session.copy(
                matchCount = nextTotalMatches,
                currentSegmentMatches = nextSegmentMatches,
                status = if (autoStart) SessionStatus.RUNNING else session.status,
                runningSinceEpochMs = if (autoStart) nowMs else session.runningSinceEpochMs,
                backdatedReferenceMs = backdatedReferenceMs ?: session.backdatedReferenceMs,
                lastAddedAtMs = if (delta > 0) (backdatedReferenceMs ?: nowMs) else session.lastAddedAtMs,
                updatedAtMs = nowMs
            ).let { recalculateAndStamp(it, nowMs) }

            sessionDao.upsert(updated)
            if (backdatedReferenceMs != null) {
                auditLogDao.insert(
                    AuditLogEntity(
                        id = UUID.randomUUID().toString(),
                        sessionId = updated.id,
                        sessionCode = updated.sessionCode,
                        timestampMs = nowMs,
                        action = "BACKDATE_MATCH",
                        previousValue = "${session.matchCount} matches",
                        newValue = "${updated.matchCount} matches",
                        summary = "Backdated completed match entry"
                    )
                )
            }
            Result.success(updated)
        }
        result.getOrNull()?.let { alarmHook.syncSessionAlarm(it) }
        return result
    }

    suspend fun toggleStartPause(
        sessionId: String,
        nowMs: Long = System.currentTimeMillis()
    ): Result<SessionEntity> {
        val result = database.withTransaction {
            val session = sessionDao.getById(sessionId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Session not found"))
            if (!session.status.isActive) {
                return@withTransaction Result.failure(IllegalStateException("Session is closed"))
            }
            val snapshot = session.toSnapshot()
            val nextSnap = if (session.status == SessionStatus.RUNNING) {
                SessionStateMachine.pause(snapshot, nowMs)
            } else {
                SessionStateMachine.startOrResume(snapshot, nowMs)
            }
            val updated = session.applySnapshot(nextSnap, nowMs).let { recalculateAndStamp(it, nowMs) }
            sessionDao.upsert(updated)
            Result.success(updated)
        }
        result.getOrNull()?.let {
            if (it.status == SessionStatus.RUNNING) {
                alarmHook.syncSessionAlarm(it)
            } else {
                alarmHook.cancelSessionAlarm(it.id)
            }
        }
        return result
    }

    suspend fun adjustMinutes(
        sessionId: String,
        deltaMinutes: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Result<SessionEntity> {
        val result = database.withTransaction {
            val session = sessionDao.getById(sessionId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Session not found"))
            if (!session.status.isActive) {
                return@withTransaction Result.failure(IllegalStateException("Session is closed"))
            }
            val nextSnap = SessionStateMachine.adjustMinutes(session.toSnapshot(), deltaMinutes, nowMs)
            val updated = session.applySnapshot(nextSnap, nowMs).let { recalculateAndStamp(it, nowMs) }
            sessionDao.upsert(updated)
            Result.success(updated)
        }
        result.getOrNull()?.let { alarmHook.syncSessionAlarm(it) }
        return result
    }

    suspend fun switchBillingMode(
        sessionId: String,
        targetMode: ActiveBillingMode,
        nowMs: Long = System.currentTimeMillis()
    ): Result<SessionEntity> {
        val result = database.withTransaction {
            val session = sessionDao.getById(sessionId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Session not found"))
            val nextSnap = SessionStateMachine.switchBillingMode(
                snapshot = session.toSnapshot(),
                allowedBillingMode = session.allowedBillingMode,
                targetMode = targetMode,
                pricePerGameEtb = session.snapshotPricePerGameEtb,
                timedPricePerIntervalEtb = session.snapshotTimedPriceEtb,
                intervalMinutes = session.snapshotIntervalMinutes,
                roundingPolicy = session.roundingPolicy,
                nowEpochMs = nowMs
            )
            val updated = session.applySnapshot(nextSnap, nowMs).let { recalculateAndStamp(it, nowMs) }
            sessionDao.upsert(updated)
            Result.success(updated)
        }
        result.getOrNull()?.let { alarmHook.syncSessionAlarm(it) }
        return result
    }

    suspend fun changeSessionActivity(
        sessionId: String,
        newActivityId: String,
        nowMs: Long = System.currentTimeMillis()
    ): Result<SessionEntity> {
        val result = database.withTransaction {
            val session = sessionDao.getById(sessionId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Session not found"))
            val activity = activityDao.getById(newActivityId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Activity not found"))

            // Lock any accrued charge from previous activity before switching rate
            val breakdown = calculateBreakdown(session, nowMs)
            val lockedWithoutExtras = BillingEngine.roundCurrency(
                breakdown.lockedSegmentChargeEtb + breakdown.gameChargeEtb + breakdown.timedChargeEtb
            )
            val nextActiveMode = when (activity.billingMode) {
                BillingMode.TIME -> ActiveBillingMode.TIME
                BillingMode.GAME -> ActiveBillingMode.GAME
                BillingMode.BOTH -> if (session.activeBillingMode == ActiveBillingMode.TIME) {
                    ActiveBillingMode.TIME
                } else ActiveBillingMode.GAME
            }
            val nextStatus = if (
                activity.billingMode == BillingMode.TIME &&
                session.status != SessionStatus.ALARM_DUE
            ) {
                SessionStatus.RUNNING
            } else {
                session.status
            }
            val liveTotalSecs = SessionStateMachine.computeLiveActiveSeconds(
                session.accumulatedActiveSeconds, session.status, session.runningSinceEpochMs, nowMs
            )
            val nextPrepaidLimitSecs = if (
                nextActiveMode == ActiveBillingMode.TIME &&
                session.prepaidLimitSeconds == 0L &&
                session.prepaidDepositEtb > 0.0 &&
                activity.timedPricePerIntervalEtb > 0.0
            ) {
                BillingEngine.calculatePrepaidSeconds(
                    session.prepaidDepositEtb,
                    activity.timedPricePerIntervalEtb,
                    session.snapshotIntervalMinutes
                )
            } else {
                session.prepaidLimitSeconds
            }
            val updated = session.copy(
                activityId = activity.id,
                activityNameSnapshot = activity.name,
                activityType = activity.type,
                allowedBillingMode = activity.billingMode,
                activeBillingMode = nextActiveMode,
                status = nextStatus,
                accumulatedActiveSeconds = liveTotalSecs,
                currentSegmentSeconds = 0L,
                currentSegmentMatches = 0,
                runningSinceEpochMs = if (nextStatus == SessionStatus.RUNNING) nowMs else null,
                lockedSegmentChargeEtb = lockedWithoutExtras,
                prepaidLimitSeconds = nextPrepaidLimitSecs,
                snapshotPricePerGameEtb = activity.pricePerGameEtb,
                snapshotTimedPriceEtb = activity.timedPricePerIntervalEtb,
                updatedAtMs = nowMs
            ).let { recalculateAndStamp(it, nowMs) }
            sessionDao.upsert(updated)
            Result.success(updated)
        }
        result.getOrNull()?.let { alarmHook.syncSessionAlarm(it) }
        return result
    }

    suspend fun moveSessionToStation(
        sessionId: String,
        targetStationId: String,
        nowMs: Long = System.currentTimeMillis()
    ): Result<SessionEntity> {
        val result = database.withTransaction {
            val session = sessionDao.getById(sessionId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Session not found"))
            if (!session.status.isActive) {
                return@withTransaction Result.failure(IllegalStateException("Only active sessions can be moved"))
            }
            val targetBusy = sessionDao.getActiveForStation(targetStationId) != null
            if (!SessionStateMachine.canMoveToStation(targetBusy)) {
                return@withTransaction Result.failure(IllegalStateException("Target station already has an active session"))
            }
            val targetStation = stationDao.getById(targetStationId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Target station not found"))

            val existingList = session.stationsUsedCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
            if (!existingList.contains(targetStation.name)) {
                existingList.add(targetStation.name)
            }
            val updated = session.copy(
                stationId = targetStation.id,
                stationNameSnapshot = targetStation.name,
                stationsUsedCsv = existingList.joinToString(", "),
                updatedAtMs = nowMs
            )
            sessionDao.upsert(updated)
            Result.success(updated)
        }
        return result
    }

    suspend fun addPrepaidDeposit(
        sessionId: String,
        addedDepositEtb: Double,
        nowMs: Long = System.currentTimeMillis(),
        customAlertAtMinutes: Int? = null
    ): Result<SessionEntity> {
        if (addedDepositEtb <= 0.0) {
            return Result.failure(IllegalArgumentException("Deposit must be positive"))
        }
        val result = database.withTransaction {
            val session = sessionDao.getById(sessionId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Session not found"))
            val supportsTimedPrepaid = session.allowedBillingMode != BillingMode.GAME && session.snapshotTimedPriceEtb > 0.0
            val addedSecs = if (supportsTimedPrepaid) {
                BillingEngine.calculatePrepaidSeconds(addedDepositEtb, session.snapshotTimedPriceEtb, session.snapshotIntervalMinutes)
            } else 0L
            val liveElapsed = SessionStateMachine.computeLiveActiveSeconds(
                session.accumulatedActiveSeconds, session.status, session.runningSinceEpochMs, nowMs
            )
            val baseLimit = maxOf(session.prepaidLimitSeconds, liveElapsed)
            val newDeposit = BillingEngine.roundCurrency(session.prepaidDepositEtb + addedDepositEtb)
            val newLimit = when {
                customAlertAtMinutes != null && customAlertAtMinutes > 0 -> customAlertAtMinutes * 60L
                addedSecs > 0L -> baseLimit + addedSecs
                else -> session.prepaidLimitSeconds
            }
            val resetTrigger = if (newLimit <= session.alarmTriggeredForLimitSeconds && newLimit > liveElapsed) 0L
                else session.alarmTriggeredForLimitSeconds
            val wasAlarmDue = session.status == SessionStatus.ALARM_DUE && newLimit > liveElapsed
            val updated = session.copy(
                prepaidDepositEtb = newDeposit,
                prepaidLimitSeconds = newLimit,
                alarmTriggeredForLimitSeconds = resetTrigger,
                status = if (wasAlarmDue) SessionStatus.RUNNING else session.status,
                runningSinceEpochMs = if (wasAlarmDue) nowMs else session.runningSinceEpochMs,
                lastAddedAtMs = nowMs,
                updatedAtMs = nowMs
            ).let { recalculateAndStamp(it, nowMs) }
            sessionDao.upsert(updated)
            Result.success(updated)
        }
        result.getOrNull()?.let {
            alarmHook.stopRingingForSession(it.id)
            alarmHook.syncSessionAlarm(it)
        }
        return result
    }

    suspend fun setAlertAtMinutes(
        sessionId: String,
        alertAtMinutes: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Result<SessionEntity> {
        if (alertAtMinutes < 0) {
            return Result.failure(IllegalArgumentException("Alert time must be 0 or more minutes"))
        }
        val result = database.withTransaction {
            val session = sessionDao.getById(sessionId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Session not found"))
            if (!session.status.isActive) {
                return@withTransaction Result.failure(IllegalStateException("Session is closed"))
            }
            val liveElapsed = SessionStateMachine.computeLiveActiveSeconds(
                session.accumulatedActiveSeconds, session.status, session.runningSinceEpochMs, nowMs
            )
            val newLimit = alertAtMinutes * 60L
            val resetTrigger = if (newLimit == 0L || newLimit <= session.alarmTriggeredForLimitSeconds) 0L
                else session.alarmTriggeredForLimitSeconds
            val resumeFromAlarm = session.status == SessionStatus.ALARM_DUE && (newLimit == 0L || newLimit > liveElapsed)
            val updated = session.copy(
                prepaidLimitSeconds = newLimit,
                alarmTriggeredForLimitSeconds = resetTrigger,
                status = if (resumeFromAlarm) SessionStatus.RUNNING else session.status,
                runningSinceEpochMs = if (resumeFromAlarm) nowMs else session.runningSinceEpochMs,
                updatedAtMs = nowMs
            ).let { recalculateAndStamp(it, nowMs) }
            sessionDao.upsert(updated)
            Result.success(updated)
        }
        result.getOrNull()?.let {
            alarmHook.stopRingingForSession(it.id)
            if (it.prepaidLimitSeconds > 0L) alarmHook.syncSessionAlarm(it)
            else alarmHook.cancelSessionAlarm(it.id)
        }
        return result
    }

    suspend fun markSessionAlarmDue(
        sessionId: String,
        nowMs: Long = System.currentTimeMillis()
    ): SessionEntity? {
        val updated = database.withTransaction {
            val session = sessionDao.getById(sessionId) ?: return@withTransaction null
            val snap = session.toSnapshot()
            if (
                session.status != SessionStatus.RUNNING ||
                snap.prepaidLimitSeconds <= 0L ||
                snap.alarmTriggeredForLimitSeconds >= snap.prepaidLimitSeconds
            ) {
                return@withTransaction null
            }
            val nextSnap = SessionStateMachine.markAlarmDue(snap, nowMs)
            val entity = session.applySnapshot(nextSnap, nowMs).let { recalculateAndStamp(it, nowMs) }
            sessionDao.upsert(entity)
            entity
        }
        return updated
    }

    suspend fun stopAlarmKeepSession(
        sessionId: String,
        resumeImmediately: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Result<SessionEntity> {
        val result = database.withTransaction {
            val session = sessionDao.getById(sessionId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Session not found"))
            val nextSnap = SessionStateMachine.stopAlarmKeepSession(session.toSnapshot(), resumeImmediately, nowMs)
            val updated = session.applySnapshot(nextSnap, nowMs).let { recalculateAndStamp(it, nowMs) }
            sessionDao.upsert(updated)
            Result.success(updated)
        }
        alarmHook.stopRingingForSession(sessionId)
        result.getOrNull()?.let { alarmHook.syncSessionAlarm(it) }
        return result
    }

    suspend fun addExtra(
        sessionId: String,
        name: String,
        category: ExtraCategory,
        quantity: Int,
        unitPriceEtb: Double,
        nowMs: Long = System.currentTimeMillis(),
        extraId: String = UUID.randomUUID().toString()
    ): Result<SessionEntity> {
        if (name.isBlank() || quantity <= 0 || unitPriceEtb < 0.0) {
            return Result.failure(IllegalArgumentException("Valid item name, quantity, and price required"))
        }
        return database.withTransaction {
            val session = sessionDao.getById(sessionId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Session not found"))
            val total = BillingEngine.roundCurrency(quantity * unitPriceEtb)
            val extra = SessionExtraEntity(
                id = extraId,
                sessionId = sessionId,
                name = name.trim(),
                category = category,
                quantity = quantity,
                unitPriceEtb = BillingEngine.roundCurrency(unitPriceEtb),
                totalEtb = total,
                createdAtMs = nowMs
            )
            extraDao.upsert(extra)
            val newExtrasTotal = extraDao.sumForSession(sessionId)
            val updated = session.copy(
                extrasTotalEtb = BillingEngine.roundCurrency(newExtrasTotal),
                lastAddedAtMs = nowMs,
                updatedAtMs = nowMs
            ).let { recalculateAndStamp(it, nowMs) }
            sessionDao.upsert(updated)
            Result.success(updated)
        }
    }

    suspend fun removeExtra(extraId: String, nowMs: Long = System.currentTimeMillis()): Result<Unit> {
        return database.withTransaction {
            val allExtras = extraDao.getAllOnce()
            val target = allExtras.find { it.id == extraId }
                ?: return@withTransaction Result.failure(IllegalArgumentException("Extra not found"))
            extraDao.delete(target)
            val session = sessionDao.getById(target.sessionId)
            if (session != null) {
                val sum = extraDao.sumForSession(session.id)
                val updated = session.copy(extrasTotalEtb = BillingEngine.roundCurrency(sum), updatedAtMs = nowMs)
                    .let { recalculateAndStamp(it, nowMs) }
                sessionDao.upsert(updated)
            }
            Result.success(Unit)
        }
    }

    suspend fun updateVersusAndPlayerMode(
        sessionId: String,
        playerMode: PlayerMode,
        loserPaysTarget: LoserPaysTarget,
        nowMs: Long = System.currentTimeMillis()
    ) {
        database.withTransaction {
            val session = sessionDao.getById(sessionId) ?: return@withTransaction
            sessionDao.upsert(
                session.copy(
                    playerMode = playerMode,
                    loserPaysTarget = loserPaysTarget,
                    updatedAtMs = nowMs
                )
            )
        }
    }

    suspend fun findOrCreateCustomer(
        name: String,
        phone: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): CustomerEntity {
        val cleanName = name.trim()
        val normName = cleanName.lowercase()
        val cleanPhone = phone.trim()
        val normPhone = cleanPhone.filter { it.isDigit() || it == '+' }

        if (normPhone.isNotEmpty()) {
            customerDao.findByNormalizedPhone(normPhone)?.let { existing ->
                return existing
            }
        }
        customerDao.findByNormalizedName(normName)?.let { existing ->
            if (normPhone.isNotEmpty() && existing.normalizedPhone.isEmpty()) {
                val updated = existing.copy(phone = cleanPhone, normalizedPhone = normPhone, updatedAtMs = nowMs)
                customerDao.upsert(updated)
                return updated
            }
            return existing
        }

        val created = CustomerEntity(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            normalizedName = normName,
            phone = cleanPhone,
            normalizedPhone = normPhone,
            createdAtMs = nowMs,
            updatedAtMs = nowMs
        )
        customerDao.upsert(created)
        return created
    }

    suspend fun updateCustomer(customerId: String, newName: String, newPhone: String) {
        database.withTransaction {
            val existing = customerDao.getById(customerId) ?: return@withTransaction
            val cleanName = newName.trim()
            val cleanPhone = newPhone.trim()
            customerDao.upsert(
                existing.copy(
                    name = cleanName,
                    normalizedName = cleanName.lowercase(),
                    phone = cleanPhone,
                    normalizedPhone = cleanPhone.filter { it.isDigit() || it == '+' },
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun checkoutSession(
        sessionId: String,
        checkoutOption: SessionStatus, // PAID, PARTIALLY_PAID, UNPAID, or FINISHED (if zero due)
        walletId: String?,
        paymentAmountEtb: Double,
        customerId: String?,
        customerName: String?,
        customerPhone: String?,
        loserPaysTarget: LoserPaysTarget,
        manualTotalOverrideEtb: Double? = null,
        idempotencyKey: String = UUID.randomUUID().toString(),
        notes: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): Result<SessionEntity> {
        val result = database.withTransaction {
            val session = sessionDao.getById(sessionId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Session not found"))
            if (!session.status.isActive && session.status != SessionStatus.FINISHED) {
                return@withTransaction Result.failure(IllegalStateException("Session already checked out (${session.status.label})"))
            }

            // Freeze live timer if running
            val frozenSnap = if (session.status == SessionStatus.RUNNING) {
                SessionStateMachine.pause(session.toSnapshot(), nowMs)
            } else {
                session.toSnapshot()
            }
            val frozenSession = session.applySnapshot(frozenSnap, nowMs).copy(
                loserPaysTarget = loserPaysTarget,
                manualTotalOverrideEtb = manualTotalOverrideEtb,
                notes = notes
            ).let { recalculateAndStamp(it, nowMs) }

            val netDue = BillingEngine.roundCurrency(
                (frozenSession.finalTotalEtb - frozenSession.prepaidDepositEtb).coerceAtLeast(0.0)
            )

            val requiresCustomer = checkoutOption == SessionStatus.UNPAID || checkoutOption == SessionStatus.PARTIALLY_PAID
            if (requiresCustomer && customerName.isNullOrBlank() && customerId.isNullOrBlank()) {
                return@withTransaction Result.failure(
                    IllegalArgumentException("Customer name is mandatory for unpaid or partially paid sessions.")
                )
            }

            val resolvedCustomer: CustomerEntity? = when {
                !customerId.isNullOrBlank() -> customerDao.getById(customerId)
                !customerName.isNullOrBlank() -> findOrCreateCustomer(customerName, customerPhone.orEmpty(), nowMs)
                else -> null
            }

            val effectivePayment = when (checkoutOption) {
                SessionStatus.PAID -> netDue
                SessionStatus.UNPAID -> 0.0
                SessionStatus.PARTIALLY_PAID -> paymentAmountEtb
                else -> paymentAmountEtb
            }

            if (checkoutOption == SessionStatus.PARTIALLY_PAID && (effectivePayment.isNaN() || effectivePayment <= 0.0)) {
                return@withTransaction Result.failure(
                    IllegalArgumentException("Enter a valid partial payment amount greater than 0.")
                )
            }

            if (effectivePayment > 0.0) {
                val valid = SessionStateMachine.validatePaymentAmount(effectivePayment, netDue)
                if (valid.isFailure) {
                    return@withTransaction Result.failure(valid.exceptionOrNull()!!)
                }
                val wallet = walletId?.let { walletDao.getById(it) }
                    ?: return@withTransaction Result.failure(IllegalArgumentException("Please select a payment wallet."))

                val existingKey = paymentDao.findByIdempotencyKey(idempotencyKey)
                if (existingKey != null) {
                    return@withTransaction Result.failure(IllegalStateException("Duplicate checkout submission prevented."))
                }

                paymentDao.insertIgnore(
                    PaymentEntity(
                        id = UUID.randomUUID().toString(),
                        sessionId = frozenSession.id,
                        customerId = resolvedCustomer?.id,
                        walletId = wallet.id,
                        walletNameSnapshot = wallet.name,
                        isDigital = wallet.isDigital,
                        amountEtb = valid.getOrThrow(),
                        idempotencyKey = idempotencyKey,
                        paidAtMs = nowMs,
                        note = "Checkout payment"
                    )
                )
            }

            val allPaidForSession = paymentDao.getForSession(frozenSession.id).sumOf { it.amountEtb }
            val resolvedStatus = SessionStateMachine.resolvePaymentStatus(
                finalTotalEtb = frozenSession.finalTotalEtb,
                prepaidDepositEtb = frozenSession.prepaidDepositEtb,
                totalPaidEtb = allPaidForSession
            )
            val outstanding = BillingEngine.roundCurrency((netDue - allPaidForSession).coerceAtLeast(0.0))

            val finalSession = frozenSession.copy(
                status = resolvedStatus,
                amountPaidEtb = BillingEngine.roundCurrency(allPaidForSession),
                outstandingBalanceEtb = outstanding,
                customerId = resolvedCustomer?.id,
                customerNameSnapshot = resolvedCustomer?.name,
                customerPhoneSnapshot = resolvedCustomer?.phone,
                primaryWalletId = if (effectivePayment > 0.0) walletId else null,
                finishedAtMs = frozenSession.finishedAtMs ?: nowMs,
                updatedAtMs = nowMs
            )
            sessionDao.upsert(finalSession)
            enqueueErpSyncIfEnabled(finalSession, nowMs)
            Result.success(finalSession)
        }

        alarmHook.stopRingingForSession(sessionId)
        alarmHook.cancelSessionAlarm(sessionId)
        return result
    }

    suspend fun settleReceivableBalance(
        sessionId: String,
        walletId: String,
        amountEtb: Double,
        idempotencyKey: String = UUID.randomUUID().toString(),
        note: String = "Debt settlement",
        nowMs: Long = System.currentTimeMillis()
    ): Result<SessionEntity> {
        return database.withTransaction {
            val session = sessionDao.getById(sessionId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Session not found"))
            val wallet = walletDao.getById(walletId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Wallet not found"))
            if (paymentDao.findByIdempotencyKey(idempotencyKey) != null) {
                return@withTransaction Result.failure(IllegalStateException("Duplicate settlement prevented"))
            }

            val valid = SessionStateMachine.validatePaymentAmount(amountEtb, session.outstandingBalanceEtb)
            if (valid.isFailure) {
                return@withTransaction Result.failure(valid.exceptionOrNull()!!)
            }
            val payAmount = valid.getOrThrow()

            paymentDao.insertIgnore(
                PaymentEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = session.id,
                    customerId = session.customerId,
                    walletId = wallet.id,
                    walletNameSnapshot = wallet.name,
                    isDigital = wallet.isDigital,
                    amountEtb = payAmount,
                    idempotencyKey = idempotencyKey,
                    paidAtMs = nowMs,
                    note = note
                )
            )

            val totalPaid = paymentDao.getForSession(session.id).sumOf { it.amountEtb }
            val netPayable = (session.finalTotalEtb - session.prepaidDepositEtb).coerceAtLeast(0.0)
            val newStatus = SessionStateMachine.resolvePaymentStatus(
                session.finalTotalEtb, session.prepaidDepositEtb, totalPaid
            )
            val newOutstanding = BillingEngine.roundCurrency((netPayable - totalPaid).coerceAtLeast(0.0))

            val updated = session.copy(
                status = newStatus,
                amountPaidEtb = BillingEngine.roundCurrency(totalPaid),
                outstandingBalanceEtb = newOutstanding,
                primaryWalletId = session.primaryWalletId ?: wallet.id,
                updatedAtMs = nowMs
            )
            sessionDao.upsert(updated)
            auditLogDao.insert(
                AuditLogEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = session.id,
                    sessionCode = session.sessionCode,
                    timestampMs = nowMs,
                    action = "SETTLEMENT_PAYMENT",
                    previousValue = "Paid ${session.amountPaidEtb}, Due ${session.outstandingBalanceEtb}",
                    newValue = "Paid ${updated.amountPaidEtb}, Due ${updated.outstandingBalanceEtb} via ${wallet.name}",
                    summary = "Recorded ${BillingEngine.formatEtb(payAmount)} settlement via ${wallet.name}"
                )
            )
            enqueueErpSyncIfEnabled(updated, nowMs)
            Result.success(updated)
        }
    }

    suspend fun applyPostFinishCorrection(
        sessionId: String,
        newMatchCount: Int,
        newActiveMinutes: Long,
        newExtrasTotalEtb: Double,
        newManualTotalEtb: Double?,
        newWalletId: String?,
        newStatus: SessionStatus,
        reasonSummary: String,
        nowMs: Long = System.currentTimeMillis()
    ): Result<SessionEntity> {
        return database.withTransaction {
            val prev = sessionDao.getById(sessionId)
                ?: return@withTransaction Result.failure(IllegalArgumentException("Session not found"))
            if (prev.status.isActive) {
                return@withTransaction Result.failure(IllegalStateException("Finish session before post-finish corrections"))
            }

            val nextSeconds = (newActiveMinutes * 60L).coerceAtLeast(0L)
            val draft = prev.copy(
                matchCount = newMatchCount.coerceAtLeast(0),
                currentSegmentMatches = newMatchCount.coerceAtLeast(0),
                accumulatedActiveSeconds = nextSeconds,
                currentSegmentSeconds = nextSeconds,
                lockedSegmentChargeEtb = if (newManualTotalEtb != null) 0.0 else prev.lockedSegmentChargeEtb,
                extrasTotalEtb = BillingEngine.roundCurrency(newExtrasTotalEtb.coerceAtLeast(0.0)),
                manualTotalOverrideEtb = newManualTotalEtb?.let { BillingEngine.roundCurrency(it.coerceAtLeast(0.0)) },
                primaryWalletId = newWalletId,
                status = newStatus,
                updatedAtMs = nowMs
            ).let { recalculateAndStamp(it, nowMs) }

            val netPayable = (draft.finalTotalEtb - draft.prepaidDepositEtb).coerceAtLeast(0.0)
            val updatedOutstanding = when (newStatus) {
                SessionStatus.PAID -> 0.0
                SessionStatus.UNPAID -> netPayable
                else -> BillingEngine.roundCurrency((netPayable - draft.amountPaidEtb).coerceAtLeast(0.0))
            }
            val finalEntity = draft.copy(outstandingBalanceEtb = updatedOutstanding)
            sessionDao.upsert(finalEntity)

            val diffs = buildList {
                if (prev.matchCount != finalEntity.matchCount) add("Matches: ${prev.matchCount} -> ${finalEntity.matchCount}")
                if (prev.accumulatedActiveSeconds != finalEntity.accumulatedActiveSeconds) {
                    add("Minutes: ${prev.accumulatedActiveSeconds / 60} -> ${finalEntity.accumulatedActiveSeconds / 60}")
                }
                if (prev.extrasTotalEtb != finalEntity.extrasTotalEtb) add("Extras: ${prev.extrasTotalEtb} -> ${finalEntity.extrasTotalEtb}")
                if (prev.finalTotalEtb != finalEntity.finalTotalEtb) add("Total: ${prev.finalTotalEtb} -> ${finalEntity.finalTotalEtb}")
                if (prev.primaryWalletId != finalEntity.primaryWalletId) add("Wallet: ${prev.primaryWalletId} -> ${finalEntity.primaryWalletId}")
                if (prev.status != finalEntity.status) add("Status: ${prev.status.label} -> ${finalEntity.status.label}")
            }

            auditLogDao.insert(
                AuditLogEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = finalEntity.id,
                    sessionCode = finalEntity.sessionCode,
                    timestampMs = nowMs,
                    action = "POST_FINISH_CORRECTION",
                    previousValue = "Total=${prev.finalTotalEtb}, Matches=${prev.matchCount}, Mins=${prev.accumulatedActiveSeconds / 60}, Status=${prev.status.label}",
                    newValue = "Total=${finalEntity.finalTotalEtb}, Matches=${finalEntity.matchCount}, Mins=${finalEntity.accumulatedActiveSeconds / 60}, Status=${finalEntity.status.label}",
                    summary = if (reasonSummary.isNotBlank()) "$reasonSummary (${diffs.joinToString("; ")})" else diffs.joinToString("; ")
                )
            )
            enqueueErpSyncIfEnabled(finalEntity, nowMs)
            Result.success(finalEntity)
        }
    }

    fun calculateBreakdown(session: SessionEntity, nowMs: Long = System.currentTimeMillis()): ChargeBreakdown {
        val liveSegmentSecs = SessionStateMachine.computeLiveSegmentSeconds(
            session.currentSegmentSeconds, session.status, session.runningSinceEpochMs, nowMs
        )
        return BillingEngine.calculateChargeBreakdown(
            activeBillingMode = session.activeBillingMode,
            currentSegmentMatches = session.currentSegmentMatches,
            pricePerGameEtb = session.snapshotPricePerGameEtb,
            currentSegmentSeconds = liveSegmentSecs,
            intervalMinutes = session.snapshotIntervalMinutes,
            timedPricePerIntervalEtb = session.snapshotTimedPriceEtb,
            roundingPolicy = session.roundingPolicy,
            lockedSegmentChargeEtb = session.lockedSegmentChargeEtb,
            extrasTotalEtb = session.extrasTotalEtb,
            prepaidDepositEtb = session.prepaidDepositEtb,
            manualTotalOverrideEtb = session.manualTotalOverrideEtb
        )
    }

    private fun recalculateAndStamp(session: SessionEntity, nowMs: Long): SessionEntity {
        val breakdown = calculateBreakdown(session, nowMs)
        return session.copy(
            finalTotalEtb = breakdown.finalTotalEtb,
            refundEtb = breakdown.refundEtb,
            outstandingBalanceEtb = if (session.status.isActive) breakdown.netDueAfterPrepaidEtb else {
                BillingEngine.roundCurrency((breakdown.netDueAfterPrepaidEtb - session.amountPaidEtb).coerceAtLeast(0.0))
            }
        )
    }

    private suspend fun enqueueErpSyncIfEnabled(session: SessionEntity, nowMs: Long) {
        val cfg = settingsDao.getOnce() ?: return
        if (!cfg.erpEnabled || cfg.erpBaseUrl.isBlank()) return
        val txId = "TX-${session.sessionCode}-${session.updatedAtMs}"
        val payload = json.encodeToString(session)
        erpQueueDao.insertIgnore(
            ErpSyncQueueEntity(
                transactionId = txId,
                entityType = "SESSION_FINANCIAL",
                entityId = session.id,
                payloadJson = payload,
                status = ErpSyncStatus.PENDING,
                createdAtMs = nowMs,
                updatedAtMs = nowMs
            )
        )
    }

    private fun SessionEntity.toSnapshot() = SessionRuntimeSnapshot(
        status = status,
        activeBillingMode = activeBillingMode,
        matchCount = matchCount,
        currentSegmentMatches = currentSegmentMatches,
        accumulatedActiveSeconds = accumulatedActiveSeconds,
        currentSegmentSeconds = currentSegmentSeconds,
        runningSinceEpochMs = runningSinceEpochMs,
        lockedSegmentChargeEtb = lockedSegmentChargeEtb,
        prepaidDepositEtb = prepaidDepositEtb,
        prepaidLimitSeconds = prepaidLimitSeconds,
        alarmTriggeredForLimitSeconds = alarmTriggeredForLimitSeconds
    )

    private fun SessionEntity.applySnapshot(snap: SessionRuntimeSnapshot, nowMs: Long) = copy(
        status = snap.status,
        activeBillingMode = snap.activeBillingMode,
        matchCount = snap.matchCount,
        currentSegmentMatches = snap.currentSegmentMatches,
        accumulatedActiveSeconds = snap.accumulatedActiveSeconds,
        currentSegmentSeconds = snap.currentSegmentSeconds,
        runningSinceEpochMs = snap.runningSinceEpochMs,
        lockedSegmentChargeEtb = snap.lockedSegmentChargeEtb,
        prepaidDepositEtb = snap.prepaidDepositEtb,
        prepaidLimitSeconds = snap.prepaidLimitSeconds,
        alarmTriggeredForLimitSeconds = snap.alarmTriggeredForLimitSeconds,
        updatedAtMs = nowMs
    )
}
