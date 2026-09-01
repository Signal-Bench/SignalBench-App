package com.example.myapplication3.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.myapplication3.ui.MainViewModel
import com.example.myapplication3.ui.navigation.Screen

data class ProtocolCard(
    val name: String,
    val icon: ImageVector,
    val route: String,
    val color: androidx.compose.ui.graphics.Color
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(viewModel: MainViewModel, onNavigate: (String) -> Unit) {
    var showDisconnectDialog by remember { mutableStateOf(false) }

    val protocols = listOf(
        ProtocolCard("I2C", Icons.Default.SettingsInputComponent, Screen.I2C.route, MaterialTheme.colorScheme.primary),
        ProtocolCard("SPI", Icons.Default.Memory, Screen.SPI.route, MaterialTheme.colorScheme.secondary),
        ProtocolCard("Digital IO", Icons.Default.ToggleOn, Screen.DigitalIO.route, MaterialTheme.colorScheme.tertiary),
        ProtocolCard("CAN", Icons.Default.DirectionsCar, Screen.CAN.route, MaterialTheme.colorScheme.error),
        ProtocolCard("UART", Icons.Default.Terminal, Screen.UART.route, MaterialTheme.colorScheme.primary),
        ProtocolCard("Raw Data", Icons.Default.DataObject, Screen.RawData.route, MaterialTheme.colorScheme.outline)
    )

    // Handle system back button
    BackHandler {
        showDisconnectDialog = true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SignalBench", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { onNavigate(Screen.Settings.route) }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { innerPadding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier.padding(innerPadding),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items(protocols) { protocol ->
                ProtocolItem(protocol = protocol, onClick = { onNavigate(protocol.route) })
            }
        }
    }

    if (showDisconnectDialog) {
        AlertDialog(
            onDismissRequest = { showDisconnectDialog = false },
            title = { Text("Disconnect Device?") },
            text = { Text("Are you sure you want to return to the scan screen? All unsaved data from the current sniffing session will be lost, and the SignalBench device will be disconnected.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDisconnectDialog = false
                        viewModel.disconnect()
                    }
                ) {
                    Text("Yes, Disconnect")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisconnectDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun ProtocolItem(protocol: ProtocolCard, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clickable { onClick() },
        colors = CardDefaults.cardColors(
            containerColor = protocol.color.copy(alpha = 0.1f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = protocol.icon,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = protocol.color
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = protocol.name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = protocol.color
            )
        }
    }
}
