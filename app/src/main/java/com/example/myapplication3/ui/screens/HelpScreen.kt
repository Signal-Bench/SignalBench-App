package com.example.myapplication3.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

data class FaqItem(val question: String, val answer: String)

val faqs = listOf(
    FaqItem("How do I connect to my SignalBench?", "Ensure your SignalBench is powered on and not connected to any other bluetooth devices. Use the Scanner screen to find and select your device to connect."),
    FaqItem("How does auto-recording work?", "Set a Hex Pattern in the Protocol Settings (gear icon on the Protocol Console). The app will automatically start recording data once that pattern is detected."),
    FaqItem("Where are my logs saved?", "By default, logs are in the app's internal documents storage. You can change this to any folder on your device in the Logging & Export settings. You can view them by pressing the folder icon on the Dashboard."),
    FaqItem("Why is my battery showing a question mark?", "This means the fuel gauge on the SignalBench device is currently unavailable or disconnected. Ensure the battery is properly seated."),
    FaqItem("What protocols are supported?", "Currently, SignalBench supports I2C, SPI, Digital IO, CAN, and UART. You can also view raw hex data."),
    FaqItem("How do I translate ASCII or MODBUS?", "When in a protocol console, tap the Settings (gear) icon and change the 'Translation View' to ASCII or MODBUS. The app will attempt to translate the hex payload into readable data below each row."),
    FaqItem("My device is disconnecting randomly.", "Ensure you are within range of the SignalBench device (usually 10-30 feet). Low battery on the SignalBench can also cause unstable BLE connections."),
    FaqItem("What are the Logic Graphs?", "The Protocol Console screens include real-time logic graphs that display the high/low states of pins (like SCL/SDA for I2C, or TX/RX for UART) as they are received."),
    FaqItem("Can I bypass the BLE connection for testing?", "Yes, if Developer Mode is unlocked, you can enable 'BLE Connection Bypass' in Settings to enter the dashboards without physical hardware. You can unlock Developer Mode by long-pressing the app logo on the Splash Screen (if implemented) or manually enabling it in settings."),
    FaqItem("How do I send manual bytes to the board?", "If Developer Mode is enabled, you can use the 'Manual Byte Sender' in the Settings screen to send arbitrary hex bytes directly to the connected ESP32's RX characteristic.")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(onBack: () -> Unit) {
    var searchQuery by remember { mutableStateOf("") }
    
    val filteredFaqs = remember(searchQuery) {
        if (searchQuery.isBlank()) {
            faqs
        } else {
            faqs.filter { 
                it.question.contains(searchQuery, ignoreCase = true) || 
                it.answer.contains(searchQuery, ignoreCase = true) 
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Help & Troubleshooting") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                placeholder = { Text("Search help topics...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search") },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true
            )

            if (filteredFaqs.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text("No results found for \"$searchQuery\"", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 16.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(filteredFaqs) { faq ->
                        ExpandableFaqItem(faq)
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
fun ExpandableFaqItem(faq: FaqItem) {
    var expanded by remember { mutableStateOf(false) }
    val rotationState by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "arrowRotation"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
            .padding(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = faq.question,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Default.ArrowDropDown,
                contentDescription = if (expanded) "Collapse" else "Expand",
                modifier = Modifier.rotate(rotationState)
            )
        }
        
        AnimatedVisibility(visible = expanded) {
            Text(
                text = faq.answer,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}
