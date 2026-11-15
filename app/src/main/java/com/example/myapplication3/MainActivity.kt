package com.example.myapplication3

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.myapplication3.data.datastore.AppTheme
import com.example.myapplication3.ui.MainViewModel
import com.example.myapplication3.ui.components.PermissionWrapper
import com.example.myapplication3.ui.components.SignalData
import com.example.myapplication3.ui.navigation.Screen
import com.example.myapplication3.ui.screens.BleScannerScreen
import com.example.myapplication3.ui.screens.DashboardScreen
import com.example.myapplication3.ui.screens.HelpScreen
import com.example.myapplication3.ui.screens.ProtocolConsoleScreen
import com.example.myapplication3.ui.screens.ProtocolSettingsScreen
import com.example.myapplication3.ui.screens.SettingsScreen
import com.example.myapplication3.ui.screens.SplashScreen
import com.example.myapplication3.ui.theme.MyApplication3Theme
import com.example.myapplication3.ui.theme.getProtocolColor

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: MainViewModel = viewModel()
            val themeMode by viewModel.themeState.collectAsStateWithLifecycle()
            
            val darkTheme = when (themeMode) {
                AppTheme.LIGHT -> false
                AppTheme.DARK -> true
                AppTheme.SYSTEM -> isSystemInDarkTheme()
            }

            MyApplication3Theme(darkTheme = darkTheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    PermissionWrapper {
                        AppNavigation(viewModel, darkTheme)
                    }
                }
            }
        }
    }
}

@Composable
fun AppNavigation(viewModel: MainViewModel, darkTheme: Boolean) {
    val navController = rememberNavController()

    // Observe navigation events from ViewModel to handle connection changes
    LaunchedEffect(navController) {
        viewModel.navigationEvents.collect { event ->
            when (event) {
                "dashboard" -> {
                    navController.navigate(Screen.Dashboard.route) {
                        popUpTo(Screen.Scanner.route) { inclusive = true }
                        launchSingleTop = true
                    }
                }
                "scanner" -> {
                    // Navigate back to scanner and clear the backstack
                    navController.navigate(Screen.Scanner.route) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            }
        }
    }

    // High contrast colors for Light Mode
    val signalColors = if (darkTheme) {
        mapOf(
            "cyan" to Color(0xFF00E5FF),
            "yellow" to Color(0xFFFFFF00),
            "purple" to Color(0xFFE040FB),
            "green" to Color(0xFF4CAF50),
            "orange" to Color(0xFFFF9100)
        )
    } else {
        mapOf(
            "cyan" to Color(0xFF00838F),
            "yellow" to Color(0xFFF57F17), // Deep Yellow/Orange
            "purple" to Color(0xFF7B1FA2),
            "green" to Color(0xFF2E7D32),
            "orange" to Color(0xFFE65100)
        )
    }

    val openProtocolSettings: (String) -> Unit = { title ->
        navController.navigate(Screen.ProtocolSettings.createRoute(title)) { launchSingleTop = true }
    }

    NavHost(navController = navController, startDestination = Screen.Splash.route) {
        composable(Screen.ProtocolSettings.route) { entry ->
            ProtocolSettingsScreen(
                title = entry.arguments?.getString(Screen.ProtocolSettings.ARG_TITLE).orEmpty(),
                viewModel = viewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.Splash.route) {
            val lastAddress by viewModel.appPreferences.lastDeviceAddress.collectAsStateWithLifecycle(initialValue = null)
            val isReconnecting = lastAddress != null
            
            SplashScreen(
                isReconnecting = isReconnecting,
                onSplashComplete = {
                    navController.navigate(Screen.Scanner.route) {
                        popUpTo(Screen.Splash.route) { inclusive = true }
                    }
                }
            )
        }
        composable(Screen.Scanner.route) {
            BleScannerScreen(
                viewModel = viewModel,
                onNavigateToSettings = { navController.navigate(Screen.Settings.route) },
                onNavigateToDashboard = { navController.navigate(Screen.Dashboard.route) }
            )
        }
        composable(Screen.Dashboard.route) {
            DashboardScreen(
                viewModel = viewModel,
                onNavigate = { route -> navController.navigate(route) }
            )
        }
        composable(Screen.Settings.route) {
            SettingsScreen(
                viewModel = viewModel, 
                onBack = { navController.popBackStack() },
                onNavigateToHelp = { navController.navigate(Screen.Help.route) }
            )
        }
        composable(Screen.Help.route) {
            HelpScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.I2C.route) {
            val traffic by viewModel.i2cTraffic.collectAsStateWithLifecycle()
            val sclStates by viewModel.i2cSclStates.collectAsStateWithLifecycle()
            val sdaStates by viewModel.i2cSdaStates.collectAsStateWithLifecycle()
            
            ProtocolConsoleScreen(
                title = "I2C",
                protocolColor = getProtocolColor("I2C"),
                viewModel = viewModel,
                traffic = traffic,
                logicSignals = listOf(
                    SignalData("SCL", signalColors["cyan"]!!, sclStates),
                    SignalData("SDA", signalColors["yellow"]!!, sdaStates)
                ),
                onOpenSettings = openProtocolSettings,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.SPI.route) {
            val traffic by viewModel.spiTraffic.collectAsStateWithLifecycle()
            val clkStates by viewModel.spiClkStates.collectAsStateWithLifecycle()
            val mosiStates by viewModel.spiMosiStates.collectAsStateWithLifecycle()
            val misoStates by viewModel.spiMisoStates.collectAsStateWithLifecycle()

            ProtocolConsoleScreen(
                title = "SPI",
                protocolColor = getProtocolColor("SPI"),
                viewModel = viewModel,
                traffic = traffic,
                logicSignals = listOf(
                    SignalData("CLK", signalColors["cyan"]!!, clkStates),
                    SignalData("MOSI", signalColors["yellow"]!!, mosiStates),
                    SignalData("MISO", signalColors["purple"]!!, misoStates)
                ),
                onOpenSettings = openProtocolSettings,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.DigitalIO.route) {
            val traffic by viewModel.digitalIoTraffic.collectAsStateWithLifecycle()
            val dioTrace by viewModel.dioTrace.collectAsStateWithLifecycle()

            // One lane per pin (bit = pin - 1), all on the same board-time axis.
            val signals = (8 downTo 1).map { pin ->
                val pNumber = 9 - pin
                SignalData("P$pNumber", signalColors["green"]!!, trace = dioTrace, bit = pin - 1)
            }

            ProtocolConsoleScreen(
                title = "Digital IO",
                protocolColor = getProtocolColor("Digital IO"),
                viewModel = viewModel,
                traffic = traffic,
                logicSignals = signals,
                onOpenSettings = openProtocolSettings,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.CAN.route) {
            val traffic by viewModel.canTraffic.collectAsStateWithLifecycle()
            ProtocolConsoleScreen(
                title = "CAN",
                protocolColor = getProtocolColor("CAN"),
                viewModel = viewModel,
                traffic = traffic,
                onOpenSettings = openProtocolSettings,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UART.route) {
            val traffic by viewModel.uartTraffic.collectAsStateWithLifecycle()
            ProtocolConsoleScreen(
                title = "UART",
                protocolColor = getProtocolColor("UART"),
                viewModel = viewModel,
                traffic = traffic,
                onOpenSettings = openProtocolSettings,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.RawData.route) {
            val traffic by viewModel.rawTraffic.collectAsStateWithLifecycle()
            ProtocolConsoleScreen(
                title = "Raw Data",
                protocolColor = getProtocolColor("Raw Data"),
                viewModel = viewModel,
                traffic = traffic,
                onOpenSettings = openProtocolSettings,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
