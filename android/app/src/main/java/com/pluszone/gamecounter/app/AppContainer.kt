package com.pluszone.gamecounter.app

import android.app.Application
import android.content.Context
import com.pluszone.gamecounter.backup.BackupManager
import com.pluszone.gamecounter.data.database.AppDatabase
import com.pluszone.gamecounter.data.repository.GameCounterRepository
import com.pluszone.gamecounter.data.repository.PreferencesStore
import com.pluszone.gamecounter.integrations.erp.ErpSyncManager
import com.pluszone.gamecounter.integrations.erp.DailySummaryScheduler
import com.pluszone.gamecounter.services.alarm.SessionAlarmScheduler
import com.pluszone.gamecounter.services.notification.NotificationChannels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    val database: AppDatabase = AppDatabase.build(context)
    val preferencesStore: PreferencesStore = PreferencesStore(context)
    val alarmScheduler: SessionAlarmScheduler = SessionAlarmScheduler(context)
    val repository: GameCounterRepository = GameCounterRepository(database).apply {
        alarmHook = alarmScheduler
    }
    val backupManager: BackupManager = BackupManager(database)
    val erpSyncManager: ErpSyncManager = ErpSyncManager(database, preferencesStore)
}

class PlusZoneApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensureCreated(this)
        container = AppContainer(this)
        appScope.launch {
            container.repository.ensureInitialized()
        }
        DailySummaryScheduler.scheduleToday(this)
    }
}
