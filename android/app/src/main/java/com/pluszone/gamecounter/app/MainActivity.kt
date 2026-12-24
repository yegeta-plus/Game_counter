package com.pluszone.gamecounter.app

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.pluszone.gamecounter.data.repository.OverlayVisibilityState
import com.pluszone.gamecounter.services.overlay.FloatingBubbleService
import com.pluszone.gamecounter.ui.checkout.CheckoutSheet
import com.pluszone.gamecounter.ui.customers.CustomerDirectoryScreen
import com.pluszone.gamecounter.ui.history.HistoryScreen
import com.pluszone.gamecounter.ui.home.HomeScreen
import com.pluszone.gamecounter.ui.reports.ReportsScreen
import com.pluszone.gamecounter.ui.settings.SettingsScreen
import com.pluszone.gamecounter.ui.theme.PlusZoneColors
import com.pluszone.gamecounter.ui.theme.PlusZoneTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private enum class MainTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Default.SportsEsports),
    REPORTS("Reports", Icons.Default.BarChart),
    HISTORY("History", Icons.Default.History),
    SETTINGS("Settings", Icons.Default.Settings)
}

class MainActivity : ComponentActivity() {

    private var pendingCheckoutSessionId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)

        val app = application as PlusZoneApplication
        val container = app.container

        setContent {
            PlusZoneTheme {
                var currentTab by remember { mutableStateOf(MainTab.HOME) }
                var showCustomers by remember { mutableStateOf(false) }
                val snackbarHostState = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()

                Scaffold(
                    containerColor = PlusZoneColors.MintWhite,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        if (!showCustomers) {
                            NavigationBar(containerColor = PlusZoneColors.CardWhite) {
                                MainTab.entries.forEach { tab ->
                                    NavigationBarItem(
                                        selected = currentTab == tab,
                                        onClick = { currentTab = tab },
                                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                                        label = { Text(tab.label) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = PlusZoneColors.Emerald,
                                            selectedTextColor = PlusZoneColors.Emerald,
                                            indicatorColor = PlusZoneColors.EmeraldSoft
                                        )
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    if (showCustomers) {
                        CustomerDirectoryScreen(
                            repository = container.repository,
                            onBack = { showCustomers = false },
                            modifier = Modifier.padding(innerPadding)
                        )
                    } else {
                        when (currentTab) {
                            MainTab.HOME -> HomeScreen(
                                repository = container.repository,
                                onOpenCheckout = { sessionId -> pendingCheckoutSessionId = sessionId },
                                onOpenCustomers = { showCustomers = true },
                                modifier = Modifier.padding(innerPadding)
                            )
                            MainTab.REPORTS -> ReportsScreen(
                                repository = container.repository,
                                onOpenCustomers = { showCustomers = true },
                                modifier = Modifier.padding(innerPadding)
                            )
                            MainTab.HISTORY -> HistoryScreen(
                                repository = container.repository,
                                modifier = Modifier.padding(innerPadding)
                            )
                            MainTab.SETTINGS -> SettingsScreen(
                                repository = container.repository,
                                preferencesStore = container.preferencesStore,
                                backupManager = container.backupManager,
                                erpSyncManager = container.erpSyncManager,
                                onOpenCustomers = { showCustomers = true },
                                modifier = Modifier.padding(innerPadding)
                            )
                        }
                    }

                    pendingCheckoutSessionId?.let { sessionId ->
                        CheckoutSheet(
                            sessionId = sessionId,
                            repository = container.repository,
                            onDismiss = { pendingCheckoutSessionId = null },
                            onCompleted = { msg ->
                                pendingCheckoutSessionId = null
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val sessionId = intent?.getStringExtra(FloatingBubbleService.EXTRA_CHECKOUT_SESSION_ID)
        if (!sessionId.isNullOrBlank()) {
            pendingCheckoutSessionId = sessionId
        }
    }

    override fun onStart() {
        super.onStart()
        // Synchronously hide floating bubble before the first frame of MainActivity renders
        OverlayVisibilityState.setMainUiVisible(true)
    }

    override fun onResume() {
        super.onResume()
        OverlayVisibilityState.setMainUiVisible(true)
        val container = (application as PlusZoneApplication).container
        lifecycleScope.launch {
            container.preferencesStore.setMainUiVisible(true)
            val cfg = container.repository.getSettingsOnce()
            if (cfg.floatingBubbleEnabled && Settings.canDrawOverlays(this@MainActivity)) {
                ContextCompat.startForegroundService(
                    this@MainActivity,
                    Intent(this@MainActivity, FloatingBubbleService::class.java)
                )
            }
        }
    }

    override fun onStop() {
        // Reveal floating bubble only when MainActivity leaves the screen (e.g. user switches to another app)
        OverlayVisibilityState.setMainUiVisible(false)
        val container = (application as PlusZoneApplication).container
        lifecycleScope.launch {
            container.preferencesStore.setMainUiVisible(false)
        }
        super.onStop()
    }
}
