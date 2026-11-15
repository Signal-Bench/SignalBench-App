package com.example.myapplication3.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication3.v5.Protocol
import com.example.myapplication3.v5.UartInterface

enum class PinCategory(val label: String, val lightColor: Color, val darkColor: Color) {
    PROBE("Probes (P1-P8)", Color(0xFF1B5E20), Color(0xFF4CAF50)),
    I2C("I2C Bus", Color(0xFFE65100), Color(0xFFFFB300)),
    SPI("SPI Bus", Color(0xFF00838F), Color(0xFF00B0FF)),
    RS232("RS-232", Color(0xFF1565C0), Color(0xFF448AFF)),
    RS485("RS-485", Color(0xFFBF360C), Color(0xFFFF9100)),
    CAN("CAN Bus", Color(0xFFB71C1C), Color(0xFFFF5252)),
    GND("Ground", Color(0xFF37474F), Color(0xFFB0BEC5)),
    DEDICATED("Dedicated", Color(0xFF4A148C), Color(0xFFE040FB))
}

enum class ProtocolFilter(
    val label: String,
    val lightColor: Color,
    val darkColor: Color,
    val description: String
) {
    ALL("All Pins (16)", Color(0xFF006C4C), Color(0xFF6CDBAC), "Complete 16-pin connector map"),
    I2C("I2C", Color(0xFFE65100), Color(0xFFFFB300), "I2C SCL (P5), SDA (P8), GND (P11/P12)"),
    SPI("SPI", Color(0xFF00838F), Color(0xFF00B0FF), "SPI CLK (P5), MOSI (P8), MISO (P6), CS (P4), GND (P11/P12)"),
    CAN("CAN", Color(0xFFB71C1C), Color(0xFFFF5252), "CAN High (P16), CAN Low (P15), GND (P11/P12) [Dedicated CAN]"),
    RS232("RS-232", Color(0xFF1565C0), Color(0xFF448AFF), "RS232 TX (P9), RX (P10), GND (P11/P12) [Dedicated RS232]"),
    RS485("RS-485", Color(0xFFBF360C), Color(0xFFFF9100), "RS485 A/+ (P14), B/- (P13), GND (P11/P12) [Dedicated RS485]"),
    DIO("DIO Probes", Color(0xFF1B5E20), Color(0xFF4CAF50), "Logic Probes P1–P8 (P7 N/A), GND (P11/P12)"),
    DEDICATED("Dedicated Pins", Color(0xFF4A148C), Color(0xFFE040FB), "Hardware Transceivers: RS232 (P9/10), RS485 (P13/14), CAN (P15/16), GND (P11/12)")
}

data class SignalBenchPin(
    val pinNumber: Int,
    val signalName: String,
    val category: PinCategory,
    val description: String,
    val isWorking: Boolean = true,
    val isDedicated: Boolean = false
)

val signalBenchPins = listOf(
    SignalBenchPin(1,  "PROBE1", PinCategory.PROBE, "Logic Probe Channel 1 / TTL TX"),
    SignalBenchPin(2,  "PROBE2", PinCategory.PROBE, "Logic Probe Channel 2 / TTL RX"),
    SignalBenchPin(3,  "PROBE3", PinCategory.PROBE, "Logic Probe Channel 3"),
    SignalBenchPin(4,  "PROBE4 / SPI_CS", PinCategory.SPI, "Logic Probe Channel 4 / SPI Chip Select (CS)"),
    SignalBenchPin(5,  "PROBE5 / SCL / CLK", PinCategory.I2C, "Logic Probe Channel 5 / I2C Clock (SCL) & SPI Clock (CLK)"),
    SignalBenchPin(6,  "PROBE6 / SPI_MISO", PinCategory.SPI, "Logic Probe Channel 6 / SPI Master In Slave Out (MISO)"),
    SignalBenchPin(7,  "PROBE7", PinCategory.PROBE, "Logic Probe Channel 7 (Hardware Unavailable / Not Working)", isWorking = false),
    SignalBenchPin(8,  "PROBE8 / SDA / MOSI", PinCategory.I2C, "Logic Probe Channel 8 / I2C Data (SDA) & SPI Master Out (MOSI)"),
    SignalBenchPin(9,  "RS232_TX", PinCategory.RS232, "Dedicated RS232 Transmit Line", isDedicated = true),
    SignalBenchPin(10, "RS232_RX", PinCategory.RS232, "Dedicated RS232 Receive Line", isDedicated = true),
    SignalBenchPin(11, "GND", PinCategory.GND, "System Ground Reference", isDedicated = true),
    SignalBenchPin(12, "GND", PinCategory.GND, "System Ground Reference", isDedicated = true),
    SignalBenchPin(13, "RS485_B", PinCategory.RS485, "Dedicated RS485 Inverting Line (B/-)", isDedicated = true),
    SignalBenchPin(14, "RS485_A", PinCategory.RS485, "Dedicated RS485 Non-Inverting Line (A/+)", isDedicated = true),
    SignalBenchPin(15, "CANL", PinCategory.CAN, "Dedicated CAN Low Signal Line", isDedicated = true),
    SignalBenchPin(16, "CANH", PinCategory.CAN, "Dedicated CAN High Signal Line", isDedicated = true)
)

data class DisplayPinInfo(
    val pinNumber: Int,
    val primaryName: String,
    val roleLabel: String,
    val isWorking: Boolean,
    val isHighlighted: Boolean,
    val categoryColor: Color,
    val description: String,
    val isDedicated: Boolean
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DevicePinoutVisual(
    modifier: Modifier = Modifier
) {
    var selectedPinNumber by remember { mutableStateOf<Int?>(null) }
    var selectedFilter by remember { mutableStateOf(ProtocolFilter.ALL) }
    val isDark = isSystemInDarkTheme()

    val displayPins = remember(selectedFilter, isDark) {
        signalBenchPins.map { pin ->
            val (isHighlighted, roleLabel, customColor) = when (selectedFilter) {
                ProtocolFilter.ALL -> Triple(
                    true,
                    when (pin.pinNumber) {
                        4 -> "CS"
                        5 -> "SCL/CLK"
                        6 -> "MISO"
                        8 -> "SDA/MOSI"
                        else -> pin.signalName
                    },
                    if (isDark) pin.category.darkColor else pin.category.lightColor
                )
                ProtocolFilter.I2C -> Triple(
                    pin.pinNumber in setOf(5, 8, 11, 12),
                    when (pin.pinNumber) {
                        5 -> "SCL"
                        8 -> "SDA"
                        11, 12 -> "GND"
                        else -> pin.signalName
                    },
                    if (isDark) PinCategory.I2C.darkColor else PinCategory.I2C.lightColor
                )
                ProtocolFilter.SPI -> Triple(
                    pin.pinNumber in setOf(4, 5, 6, 8, 11, 12),
                    when (pin.pinNumber) {
                        5 -> "CLK"
                        8 -> "MOSI"
                        6 -> "MISO"
                        4 -> "CS"
                        11, 12 -> "GND"
                        else -> pin.signalName
                    },
                    if (isDark) PinCategory.SPI.darkColor else PinCategory.SPI.lightColor
                )
                ProtocolFilter.CAN -> Triple(
                    pin.pinNumber in setOf(15, 16, 11, 12),
                    when (pin.pinNumber) {
                        16 -> "CANH"
                        15 -> "CANL"
                        11, 12 -> "GND"
                        else -> pin.signalName
                    },
                    if (isDark) PinCategory.CAN.darkColor else PinCategory.CAN.lightColor
                )
                ProtocolFilter.RS232 -> Triple(
                    pin.pinNumber in setOf(9, 10, 11, 12),
                    when (pin.pinNumber) {
                        9 -> "RS232_TX"
                        10 -> "RS232_RX"
                        11, 12 -> "GND"
                        else -> pin.signalName
                    },
                    if (isDark) PinCategory.RS232.darkColor else PinCategory.RS232.lightColor
                )
                ProtocolFilter.RS485 -> Triple(
                    pin.pinNumber in setOf(13, 14, 11, 12),
                    when (pin.pinNumber) {
                        14 -> "RS485_A"
                        13 -> "RS485_B"
                        11, 12 -> "GND"
                        else -> pin.signalName
                    },
                    if (isDark) PinCategory.RS485.darkColor else PinCategory.RS485.lightColor
                )
                ProtocolFilter.DIO -> Triple(
                    pin.pinNumber in 1..8 || pin.pinNumber in setOf(11, 12),
                    when (pin.pinNumber) {
                        5 -> "P5 (SCL/CLK)"
                        8 -> "P8 (SDA/MOSI)"
                        6 -> "P6 (MISO)"
                        4 -> "P4 (CS)"
                        11, 12 -> "GND"
                        else -> "P${pin.pinNumber}"
                    },
                    if (isDark) PinCategory.PROBE.darkColor else PinCategory.PROBE.lightColor
                )
                ProtocolFilter.DEDICATED -> Triple(
                    pin.isDedicated,
                    pin.signalName,
                    if (isDark) PinCategory.DEDICATED.darkColor else PinCategory.DEDICATED.lightColor
                )
            }

            DisplayPinInfo(
                pinNumber = pin.pinNumber,
                primaryName = pin.signalName,
                roleLabel = roleLabel,
                isWorking = pin.isWorking,
                isHighlighted = isHighlighted,
                categoryColor = customColor,
                description = pin.description,
                isDedicated = pin.isDedicated
            )
        }
    }

    val selectedPin = remember(selectedPinNumber, displayPins) {
        displayPins.find { it.pinNumber == selectedPinNumber }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        ),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Memory,
                    contentDescription = "Pinout Layout",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SignalBench Hardware Pinout",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "16-Pin Connector (Facing pins left → right: Pin 1 to Pin 16)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Protocol & Transceiver Filter Chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                ProtocolFilter.entries.forEach { filter ->
                    val isSelected = selectedFilter == filter
                    val filterColor = if (isDark) filter.darkColor else filter.lightColor
                    FilterChip(
                        selected = isSelected,
                        onClick = { selectedFilter = filter },
                        label = { Text(filter.label, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal) },
                        leadingIcon = {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(filterColor)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = filterColor.copy(alpha = 0.3f),
                            selectedLabelColor = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }
            }

            // Filter Description Banner
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = selectedFilter.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            // Visual Hardware Connector Box (Pins 1 -> 16)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = if (isDark) Color(0xFF1E242B) else Color(0xFF263238),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Header orientation tag
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "◄ LEFT (P1: Probes)",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF81D4FA),
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "FRONT CONNECTOR VIEW",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.LightGray,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "RIGHT (P16: CANH) ►",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF81D4FA),
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Scrollable Horizontal Pin Strip
                    val scrollState = rememberScrollState()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(scrollState)
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        displayPins.forEach { pin ->
                            val isSelectedPin = (selectedPinNumber == pin.pinNumber)
                            val pinColor = if (!pin.isWorking) Color(0xFF757575) else pin.categoryColor
                            val alpha = if (!pin.isWorking) 0.35f else (if (pin.isHighlighted) 1f else 0.25f)

                            Column(
                                modifier = Modifier
                                    .width(62.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (isSelectedPin) pinColor.copy(alpha = 0.45f)
                                        else if (pin.isHighlighted) pinColor.copy(alpha = 0.15f)
                                        else Color(0xFF101418)
                                    )
                                    .border(
                                        width = if (isSelectedPin) 2.dp else (if (pin.isHighlighted) 1.5.dp else 0.5.dp),
                                        color = if (!pin.isWorking) Color(0xFFE53935).copy(alpha = 0.7f)
                                                else (if (pin.isHighlighted) pinColor else Color(0xFF37474F)),
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        selectedPinNumber = if (selectedPinNumber == pin.pinNumber) null else pin.pinNumber
                                    }
                                    .padding(vertical = 6.dp, horizontal = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                // Pin Number
                                Text(
                                    text = "P${pin.pinNumber}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelectedPin || pin.isHighlighted) Color.White else (if (!pin.isWorking) Color(0xFFEF5350) else Color(0xFFB0BEC5)),
                                    fontWeight = if (pin.isHighlighted) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 11.sp
                                )

                                Spacer(modifier = Modifier.height(4.dp))

                                // Physical Pin Terminal Graphic Dot
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(pinColor.copy(alpha = alpha))
                                        .border(
                                            width = if (pin.isHighlighted) 1.5.dp else 1.dp,
                                            color = if (!pin.isWorking) Color(0xFFEF5350) else (if (pin.isHighlighted) Color.White else Color.Gray.copy(alpha = 0.5f)),
                                            shape = CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (!pin.isWorking) {
                                        Text("✕", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    }
                                }

                                Spacer(modifier = Modifier.height(4.dp))

                                // Signal / Role Name
                                Text(
                                    text = pin.roleLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelectedPin || pin.isHighlighted) Color.White else (if (!pin.isWorking) Color(0xFFEF5350) else Color(0xFFECEFF1).copy(alpha = alpha)),
                                    fontWeight = if (pin.isHighlighted) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 9.sp,
                                    maxLines = 1,
                                    textAlign = TextAlign.Center,
                                    textDecoration = if (!pin.isWorking) TextDecoration.LineThrough else TextDecoration.None
                                )
                            }
                        }
                    }
                }
            }

            // Pin Selection Info Box
            AnimatedVisibility(visible = selectedPin != null) {
                selectedPin?.let { pin ->
                    val pinColor = if (!pin.isWorking) Color(0xFFEF5350) else pin.categoryColor
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = pinColor.copy(alpha = 0.15f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, pinColor.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (!pin.isWorking) Icons.Default.Warning else Icons.Default.Info,
                                contentDescription = null,
                                tint = pinColor,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Pin ${pin.pinNumber}: ${pin.primaryName} [${pin.roleLabel}]" +
                                            if (pin.isDedicated) " (Dedicated Transceiver)" else " (Logic Probe)" +
                                            if (!pin.isWorking) " — NOT WORKING" else "",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (!pin.isWorking) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = pin.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Pin Reference Table
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Active Pin References (${selectedFilter.label})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp)
                )

                val filteredDisplayPins = remember(displayPins, selectedFilter) {
                    if (selectedFilter == ProtocolFilter.ALL) displayPins
                    else displayPins.filter { it.isHighlighted }
                }

                filteredDisplayPins.chunked(2).forEach { rowPins ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowPins.forEach { pin ->
                            val pinColor = if (!pin.isWorking) Color(0xFF757575) else pin.categoryColor
                            val isSelected = (selectedPinNumber == pin.pinNumber)

                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        selectedPinNumber = if (selectedPinNumber == pin.pinNumber) null else pin.pinNumber
                                    },
                                color = if (isSelected) pinColor.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(
                                    width = if (isSelected) 1.5.dp else 0.5.dp,
                                    color = if (!pin.isWorking) Color(0xFFE53935).copy(alpha = 0.5f)
                                            else (if (isSelected) pinColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        color = if (!pin.isWorking) Color(0xFFD32F2F) else pinColor,
                                        shape = RoundedCornerShape(4.dp)
                                    ) {
                                        Text(
                                            text = "P${pin.pinNumber}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                            fontSize = 10.sp
                                        )
                                    }

                                    Spacer(modifier = Modifier.width(6.dp))

                                    Column {
                                        Text(
                                            text = pin.roleLabel + if (!pin.isWorking) " (N/A)" else "",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (!pin.isWorking) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                            fontSize = 11.sp,
                                            textDecoration = if (!pin.isWorking) TextDecoration.LineThrough else TextDecoration.None
                                        )
                                        Text(
                                            text = if (pin.isDedicated) "Dedicated" else "Probe",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 9.sp
                                        )
                                    }
                                }
                            }
                        }
                        if (rowPins.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

data class ProtocolPinMapping(
    val pinNumber: Int,
    val signalName: String,
    val roleLabel: String,
    val description: String,
    val category: PinCategory,
    val isWorking: Boolean = true
)

@Composable
fun ProtocolPinLayoutCard(
    protocol: Protocol?,
    modifier: Modifier = Modifier,
    uartInterface: UartInterface? = null
) {
    val isDark = isSystemInDarkTheme()

    val titleText = remember(protocol, uartInterface) {
        when (protocol) {
            Protocol.CAN -> "CAN Bus Pin Layout"
            Protocol.I2C -> "I2C Bus Pin Layout"
            Protocol.SPI -> "SPI Bus Pin Layout"
            Protocol.UART -> when (uartInterface) {
                UartInterface.RS485 -> "RS-485 Serial Pin Layout"
                UartInterface.TTL -> "TTL UART Serial Pin Layout"
                else -> "RS-232 Serial Pin Layout"
            }
            Protocol.DIO -> "Digital IO Pin Layout"
            null -> "Raw Capture Pin Layout"
        }
    }

    val wiringNote = remember(protocol, uartInterface) {
        when (protocol) {
            Protocol.CAN -> "Connect CAN High to Pin 16 (CANH), CAN Low to Pin 15 (CANL), and Ground to Pin 11 or 12."
            Protocol.I2C -> "Connect SCL (Clock) to Pin 5 (PROBE5), SDA (Data) to Pin 8 (PROBE8), and Ground to Pin 11 or 12."
            Protocol.SPI -> "Connect CLK to Pin 5 (PROBE5), MOSI to Pin 8 (PROBE8), MISO to Pin 6 (PROBE6), CS to Pin 4 (PROBE4), and Ground to Pin 11 or 12."
            Protocol.UART -> when (uartInterface) {
                UartInterface.RS485 -> "Connect RS-485 A (+) to Pin 14 (RS485_A), B (-) to Pin 13 (RS485_B), and Ground to Pin 11 or 12."
                UartInterface.TTL -> "Connect TTL TX to Pin 1 (PROBE1), RX to Pin 2 (PROBE2), and Ground to Pin 11 or 12."
                else -> "Connect RS-232 TX to Pin 9 (RS232_TX), RX to Pin 10 (RS232_RX), and Ground to Pin 11 or 12."
            }
            Protocol.DIO -> "Channels D1–D8 map to Logic Probes 1–8 (Pins 1–8). Pin 5 is SCL/CLK, Pin 8 is SDA/MOSI, Pin 6 is MISO. Note: Pin 7 (PROBE7) is unavailable on hardware. Connect Ground to Pin 11 or 12."
            null -> "Raw capture monitors all hardware logic channels and interface lines (Pins 1–16)."
        }
    }

    val pinMappings = remember(protocol, uartInterface) {
        when (protocol) {
            Protocol.CAN -> listOf(
                ProtocolPinMapping(16, "CANH", "CAN High", "Dedicated CAN High signal line", PinCategory.CAN),
                ProtocolPinMapping(15, "CANL", "CAN Low", "Dedicated CAN Low signal line", PinCategory.CAN),
                ProtocolPinMapping(11, "GND", "Ground", "System ground reference", PinCategory.GND),
                ProtocolPinMapping(12, "GND", "Ground", "System ground reference", PinCategory.GND)
            )
            Protocol.I2C -> listOf(
                ProtocolPinMapping(5, "PROBE5", "SCL (Clock)", "I2C Serial Clock Line", PinCategory.I2C),
                ProtocolPinMapping(8, "PROBE8", "SDA (Data)", "I2C Serial Data Line", PinCategory.I2C),
                ProtocolPinMapping(11, "GND", "Ground", "System ground reference", PinCategory.GND),
                ProtocolPinMapping(12, "GND", "Ground", "System ground reference", PinCategory.GND)
            )
            Protocol.SPI -> listOf(
                ProtocolPinMapping(5, "PROBE5", "CLK (Clock)", "SPI Serial Clock Line (Shared with I2C SCL)", PinCategory.SPI),
                ProtocolPinMapping(8, "PROBE8", "MOSI", "Master Out Slave In Line (Shared with I2C SDA)", PinCategory.SPI),
                ProtocolPinMapping(6, "PROBE6", "MISO", "Master In Slave Out Data Line", PinCategory.SPI),
                ProtocolPinMapping(4, "PROBE4", "CS (Select)", "Chip Select Line", PinCategory.SPI),
                ProtocolPinMapping(11, "GND", "Ground", "System ground reference", PinCategory.GND),
                ProtocolPinMapping(12, "GND", "Ground", "System ground reference", PinCategory.GND)
            )
            Protocol.UART -> when (uartInterface) {
                UartInterface.RS485 -> listOf(
                    ProtocolPinMapping(14, "RS485_A", "A (+)", "Dedicated RS-485 Non-inverting line", PinCategory.RS485),
                    ProtocolPinMapping(13, "RS485_B", "B (-)", "Dedicated RS-485 Inverting line", PinCategory.RS485),
                    ProtocolPinMapping(11, "GND", "Ground", "System ground reference", PinCategory.GND),
                    ProtocolPinMapping(12, "GND", "Ground", "System ground reference", PinCategory.GND)
                )
                UartInterface.TTL -> listOf(
                    ProtocolPinMapping(1, "PROBE1", "TX (Transmit)", "TTL Serial Transmit Data", PinCategory.PROBE),
                    ProtocolPinMapping(2, "PROBE2", "RX (Receive)", "TTL Serial Receive Data", PinCategory.PROBE),
                    ProtocolPinMapping(11, "GND", "Ground", "System ground reference", PinCategory.GND),
                    ProtocolPinMapping(12, "GND", "Ground", "System ground reference", PinCategory.GND)
                )
                else -> listOf(
                    ProtocolPinMapping(9, "RS232_TX", "TX (Transmit)", "Dedicated RS-232 Transmit Data", PinCategory.RS232),
                    ProtocolPinMapping(10, "RS232_RX", "RX (Receive)", "Dedicated RS-232 Receive Data", PinCategory.RS232),
                    ProtocolPinMapping(11, "GND", "Ground", "System ground reference", PinCategory.GND),
                    ProtocolPinMapping(12, "GND", "Ground", "System ground reference", PinCategory.GND)
                )
            }
            Protocol.DIO -> listOf(
                ProtocolPinMapping(1, "PROBE1", "P1 Channel", "Digital Input/Output 1 (Pin P1)", PinCategory.PROBE),
                ProtocolPinMapping(2, "PROBE2", "P2 Channel", "Digital Input/Output 2 (Pin P2)", PinCategory.PROBE),
                ProtocolPinMapping(3, "PROBE3", "P3 Channel", "Digital Input/Output 3 (Pin P3)", PinCategory.PROBE),
                ProtocolPinMapping(4, "PROBE4", "P4 / SPI CS", "Digital Input/Output 4 (Pin P4 / SPI CS)", PinCategory.PROBE),
                ProtocolPinMapping(5, "PROBE5", "P5 / SCL / CLK", "Digital Input/Output 5 (Pin P5 / I2C SCL / SPI CLK)", PinCategory.I2C),
                ProtocolPinMapping(6, "PROBE6", "P6 / SPI MISO", "Digital Input/Output 6 (Pin P6 / SPI MISO)", PinCategory.SPI),
                ProtocolPinMapping(7, "PROBE7", "P7 Channel", "Digital Input/Output 7 (Pin P7 - Hardware Unavailable)", PinCategory.PROBE, isWorking = false),
                ProtocolPinMapping(8, "PROBE8", "P8 / SDA / MOSI", "Digital Input/Output 8 (Pin P8 / I2C SDA / SPI MOSI)", PinCategory.I2C),
                ProtocolPinMapping(11, "GND", "Ground", "System ground reference", PinCategory.GND),
                ProtocolPinMapping(12, "GND", "Ground", "System ground reference", PinCategory.GND)
            )
            null -> signalBenchPins.map { 
                ProtocolPinMapping(it.pinNumber, it.signalName, it.signalName, it.description, it.category, it.isWorking) 
            }
        }
    }

    val activePinNumbers = remember(pinMappings) {
        pinMappings.map { it.pinNumber }.toSet()
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        ),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header Title
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Memory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // Visual Pin Connector Housing
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = if (isDark) Color(0xFF1E242B) else Color(0xFF263238),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Orientation header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "◄ LEFT (P1)",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF81D4FA),
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        )
                        Text(
                            text = "PIN CONNECTOR VIEW",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.LightGray,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp
                        )
                        Text(
                            text = "RIGHT (P16) ►",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF81D4FA),
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        )
                    }

                    // Horizontal pin strip
                    val scrollState = rememberScrollState()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(scrollState),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        signalBenchPins.forEach { pin ->
                            val isActive = pin.pinNumber in activePinNumbers
                            val mapping = pinMappings.find { it.pinNumber == pin.pinNumber }
                            val catColor = if (!pin.isWorking) Color(0xFF757575) 
                                           else (mapping?.category?.let { if (isDark) it.darkColor else it.lightColor }
                                                 ?: if (isDark) pin.category.darkColor else pin.category.lightColor)

                            Column(
                                modifier = Modifier
                                    .width(60.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (isActive) catColor.copy(alpha = 0.35f)
                                        else Color(0xFF12161A)
                                    )
                                    .border(
                                        width = if (isActive) 1.5.dp else 0.5.dp,
                                        color = if (!pin.isWorking) Color(0xFFE53935).copy(alpha = 0.5f)
                                                else (if (isActive) catColor else Color(0xFF37474F).copy(alpha = 0.5f)),
                                        shape = RoundedCornerShape(6.dp)
                                    )
                                    .padding(vertical = 6.dp, horizontal = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "P${pin.pinNumber}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isActive) Color.White else (if (!pin.isWorking) Color(0xFFEF5350) else Color.Gray),
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 10.sp
                                )

                                Spacer(modifier = Modifier.height(3.dp))

                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(if (isActive) catColor else Color(0xFF37474F))
                                        .border(
                                            1.dp,
                                            if (isActive) Color.White else Color.Transparent,
                                            CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (!pin.isWorking) {
                                        Text("✕", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                    }
                                }

                                Spacer(modifier = Modifier.height(3.dp))

                                Text(
                                    text = mapping?.roleLabel ?: pin.signalName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isActive) Color.White else Color.Gray.copy(alpha = 0.5f),
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 9.sp,
                                    maxLines = 1,
                                    textAlign = TextAlign.Center,
                                    textDecoration = if (!pin.isWorking) TextDecoration.LineThrough else TextDecoration.None
                                )
                            }
                        }
                    }
                }
            }

            // Pin List
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                pinMappings.forEach { mapping ->
                    val catColor = if (!mapping.isWorking) Color(0xFF757575) else (if (isDark) mapping.category.darkColor else mapping.category.lightColor)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(0.5.dp, if (!mapping.isWorking) Color(0xFFE53935).copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = if (!mapping.isWorking) Color(0xFFD32F2F) else catColor,
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "Pin ${mapping.pinNumber}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                    fontSize = 10.sp
                                )
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = mapping.signalName + if (!mapping.isWorking) " (N/A)" else "",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (!mapping.isWorking) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                        textDecoration = if (!mapping.isWorking) TextDecoration.LineThrough else TextDecoration.None
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "(${mapping.roleLabel})",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = mapping.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }

            // Wiring Note Banner
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = wiringNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}
