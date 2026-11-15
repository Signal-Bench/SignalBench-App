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
import com.example.myapplication3.ui.components.DevicePinoutVisual

data class FaqItem(val question: String, val answer: String)

val faqs = listOf(
    FaqItem("How do I connect to my SignalBench?", "Ensure your SignalBench is powered on (Hold the power button until the button glows red) and not connected to any other bluetooth devices. Use the Scanner screen to find and select your device to connect."),
    FaqItem("What protocols are supported?", "Currently, SignalBench supports I2C, SPI, Digital IO, CAN, and UART. You can also view raw hex data."),
    FaqItem("How does auto-recording work?", "Set a Hex Pattern in the Protocol Settings (gear icon on the Protocol Console). The app will automatically start recording data once that pattern is detected."),
    FaqItem("Where are my logs saved?", "By default, logs are in the app's internal documents storage. You can change this to any folder on your device in the Logging & Export settings. You can view them by pressing the folder icon on the Dashboard."),
    FaqItem("How do I translate ASCII or MODBUS?", "When in a protocol console, tap the Settings (gear) icon and change the 'Translation View' to ASCII or MODBUS. The app will attempt to translate the hex payload into readable data below each row."),
    FaqItem("Why is my battery showing a question mark?", "This means the fuel gauge on the SignalBench device is currently unavailable or disconnected. Ensure the battery is properly seated."),
    FaqItem("My device is disconnecting randomly.", "Ensure you are within range of the SignalBench device (usually 10-30 feet). Low battery on the SignalBench can also cause unstable BLE connections."),
    FaqItem("How do I change devices?", "Pressing the 'Back' button while on the Main Screen will return you to the Scanner screen."),
    FaqItem(
        "Which pins do I use? (SignalBench Device Pinout)",
        "Facing directly at the pins from left to right (Pin 1 to Pin 16):\n\n" +
        "Pin 1: PROBE1           | Pin 2: PROBE2          | Pin 3: PROBE3        | Pin 4: PROBE4 (SPI CS)\n" +
        "Pin 5: PROBE5 (SCL/CLK) | Pin 6: PROBE6 (MISO)   | Pin 7: PROBE7 (N/A)  | Pin 8: PROBE8 (SDA/MOSI)\n" +
        "Pin 9: RS232_TX         | Pin 10: RS232_RX       | Pin 11: GND          | Pin 12: GND\n" +
        "Pin 13: RS485_B         | Pin 14: RS485_A        | Pin 15: CANL         | Pin 16: CANH\n\n" +
        "Note: Pin 5 is I2C/SPI SCL/CLK, Pin 8 is I2C/SPI SDA/MOSI, Pin 6 is SPI MISO, Pin 4 is SPI CS. Pin 7 (PROBE7) is unavailable on hardware."
    )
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

    val showPinoutCard = remember(searchQuery) {
        searchQuery.isBlank() || 
        listOf("pin", "pinout", "probe", "can", "rs232", "rs485", "gnd", "layout", "hardware").any { 
            searchQuery.contains(it, ignoreCase = true) 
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

            if (filteredFaqs.isEmpty() && !showPinoutCard) {
                Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text("No results found for \"$searchQuery\"", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 16.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (showPinoutCard) {
                        item {
                            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                DevicePinoutVisual()
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.padding(top = 8.dp))
                        }
                    }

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
            Column(modifier = Modifier.padding(top = 8.dp)) {
                Text(
                    text = faq.answer,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (faq.question.contains("pin", ignoreCase = true)) {
                    Spacer(modifier = Modifier.height(12.dp))
                    DevicePinoutVisual()
                }
            }
        }
    }
}
