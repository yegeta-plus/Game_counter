package com.pluszone.gamecounter

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pluszone.gamecounter.backup.BackupManager
import com.pluszone.gamecounter.core.domain.ExtraCategory
import com.pluszone.gamecounter.core.domain.LoserPaysTarget
import com.pluszone.gamecounter.core.domain.SessionStatus
import com.pluszone.gamecounter.data.database.AppDatabase
import com.pluszone.gamecounter.data.repository.GameCounterRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomDatabaseAndBackupInstrumentedTest {

    private lateinit var db: AppDatabase
    private lateinit var repo: GameCounterRepository
    private lateinit var backupManager: BackupManager

    @Before
    fun setup() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = GameCounterRepository(db)
        repo.ensureInitialized()
        backupManager = BackupManager(db)
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun fullSessionLifecycleMoveCustomerDedupAuditAndBackupRestore() = runTest {
        // 1. Single active session per station enforcement
        val started = repo.startSession("ps5_1", "ps5_1_fc27", initialMatches = 2).getOrThrow()
        val duplicateStart = repo.startSession("ps5_1", "ps5_1_fc27")
        assertTrue(duplicateStart.isFailure)

        // 2. Move station preserves matches and appends stationsUsedCsv
        val moved = repo.moveSessionToStation(started.id, "ps5_2").getOrThrow()
        assertEquals("ps5_2", moved.stationId)
        assertTrue(moved.stationsUsedCsv.contains("PS5 1"))
        assertTrue(moved.stationsUsedCsv.contains("PS5 2"))
        assertEquals(2, moved.matchCount)

        // 3. Extras + Versus checkout as partially paid (customer deduplication)
        repo.addExtra(moved.id, "Water", ExtraCategory.DRINK, 1, 20.0).getOrThrow()
        val checkedOut = repo.checkoutSession(
            sessionId = moved.id,
            checkoutOption = SessionStatus.PARTIALLY_PAID,
            walletId = "telebirr",
            paymentAmountEtb = 30.0,
            customerId = null,
            customerName = "Abebe Kebede",
            customerPhone = "0911223344",
            loserPaysTarget = LoserPaysTarget.PLAYER_B
        ).getOrThrow()
        assertEquals(SessionStatus.PARTIALLY_PAID, checkedOut.status)

        // Second settlement by phone deduplicates customer and prevents overpayment
        val overpay = repo.settleReceivableBalance(checkedOut.id, "cash", 500.0)
        assertTrue(overpay.isFailure)

        val settled = repo.settleReceivableBalance(checkedOut.id, "cash", checkedOut.outstandingBalanceEtb).getOrThrow()
        assertEquals(SessionStatus.PAID, settled.status)
        assertEquals(0.0, settled.outstandingBalanceEtb, 0.001)

        // 4. Post-finish correction writes immutable audit log
        repo.applyPostFinishCorrection(
            sessionId = settled.id,
            newMatchCount = 3,
            newActiveMinutes = 10,
            newExtrasTotalEtb = 20.0,
            newManualTotalEtb = null,
            newWalletId = "cash",
            newStatus = SessionStatus.PAID,
            reasonSummary = "Missed 1 match"
        ).getOrThrow()
        val audits = db.auditLogDao().getAllOnce()
        assertTrue(audits.any { it.action == "POST_FINISH_CORRECTION" && it.sessionCode == settled.sessionCode })

        // 5. JSON Backup export + checksum validation + duplicate-safe restore preview
        val (json, _) = backupManager.exportBackupJson().getOrThrow()
        val preview = backupManager.previewBackup(json).getOrThrow()
        assertTrue(preview.isChecksumValid)
        assertEquals(1, preview.duplicateSessionCodesCount)

        // Replace restore succeeds and preserves data
        val restoreResult = backupManager.restoreFromPreview(preview, replaceExistingConflicts = true)
        assertTrue(restoreResult.isSuccess)
        assertEquals(7, repo.stations.first().size)
    }
}
