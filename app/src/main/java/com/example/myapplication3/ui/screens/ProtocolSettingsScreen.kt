package com.example.myapplication3.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication3.data.datastore.TranslationMode
import com.example.myapplication3.ui.MainViewModel
import com.example.myapplication3.ui.components.ProtocolPinLayoutCard
import com.example.myapplication3.ui.theme.getProtocolColor
import com.example.myapplication3.v5.CanSettings
import com.example.myapplication3.v5.DioEdge
import com.example.myapplication3.v5.DioSettings
import com.example.myapplication3.v5.I2cSettings
import com.example.myapplication3.v5.Line
import com.example.myapplication3.v5.Protocol
import com.example.myapplication3.v5.ProtocolSettings
import com.example.myapplication3.v5.RecordFlow
import com.example.myapplication3.v5.SpiSettings
import com.example.myapplication3.v5.TriggerConfig
import com.example.myapplication3.v5.TriggerEncoder
import com.example.myapplication3.v5.UartInterface
import com.example.myapplication3.v5.UartParity
import com.example.myapplication3.v5.UartSettings
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull

/** The SPI and I2C rate registers are 24 bits wide. */
private const val MAX_RATE_HZ = 16_777_215

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProtocolSettingsScreen(title: String, viewModel: MainViewModel, onBack: () -> Unit) {
    val protocol = remember(title) { Protocol.fromLabel(title) } // null for Raw Data
    val protocolColor = getProtocolColor(title)
    val snackbarHostState = remember { SnackbarHostState() }
    var showHelpDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.lastCommandMessage.filterNotNull().collectLatest { message ->
            viewModel.clearCommandMessage()
            snackbarHostState.showSnackbar(message)
        }
    }
    LaunchedEffect(Unit) {
        viewModel.exportStatus.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("$title Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showHelpDialog = true }) {
                        Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = "Settings Help")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = protocolColor.copy(alpha = 0.15f),
                    titleContentColor = protocolColor,
                    navigationIconContentColor = protocolColor,
                    actionIconContentColor = protocolColor
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            PinLayoutSection(protocol, viewModel)
            if (protocol != null) {
                CaptureSection(protocol, viewModel, protocolColor)
                if (protocol != Protocol.DIO) SetupSection(protocol, viewModel, protocolColor)
                TriggerSection(protocol, viewModel, protocolColor)
                WarningsSection(viewModel, protocolColor)
            }
            DisplaySection(title, viewModel, protocolColor)
        }
    }

    if (showHelpDialog) {
        ProtocolSettingsHelpDialog(title = title, protocolColor = protocolColor, onDismiss = { showHelpDialog = false })
    }
}

@Composable
private fun PinLayoutSection(protocol: Protocol?, viewModel: MainViewModel) {
    val allSettings by viewModel.settings.collectAsStateWithLifecycle()
    val uartIface = if (protocol == Protocol.UART) allSettings.uart.iface else null

    ProtocolPinLayoutCard(
        protocol = protocol,
        uartInterface = uartIface
    )
}

@Composable
private fun CaptureSection(protocol: Protocol, viewModel: MainViewModel, protocolColor: Color) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val streaming by viewModel.streaming.collectAsStateWithLifecycle()
    val recordState by viewModel.recordState.collectAsStateWithLifecycle()
    val recordStatus by viewModel.recordStatusText.collectAsStateWithLifecycle()
    val estimate = remember(settings, protocol) { viewModel.estimateFor(protocol) }

    SettingsSection(title = "Capture", icon = Icons.Default.FiberManualRecord, tint = protocolColor) {
        if (estimate.streamAllowed) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(if (streaming) "Streaming" else "Stopped")
                if (streaming) {
                    OutlinedButton(onClick = { viewModel.stopStream() }) { Text("Stop") }
                } else {
                    Button(onClick = { viewModel.startStream() }, colors = ButtonDefaults.buttonColors(containerColor = protocolColor)) { Text("Start") }
                }
            }
        } else {
            estimate.reason?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            }
            Text(recordStatus)
            val busy = recordState == RecordFlow.State.Armed ||
                recordState == RecordFlow.State.Recording ||
                recordState is RecordFlow.State.Downloading
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { viewModel.armRecording() }, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = protocolColor)) { Text("Arm") }
                OutlinedButton(onClick = { viewModel.stopCapture() }, enabled = busy) { Text("Stop") }
                OutlinedButton(
                    onClick = { viewModel.downloadRecording() },
                    enabled = recordState is RecordFlow.State.Done
                ) { Text("Download") }
            }
        }
    }
}

@Composable
private fun SetupSection(protocol: Protocol, viewModel: MainViewModel, protocolColor: Color) {
    val all by viewModel.settings.collectAsStateWithLifecycle()
    val saved = all.forProtocol(protocol)
    var draft by remember(saved) { mutableStateOf(saved) }

    SettingsSection(title = "Setup", icon = Icons.Default.Tune, tint = protocolColor) {
        when (val d = draft) {
            is I2cSettings -> NumberField("Bus speed (Hz)", d.clockHz) { draft = d.copy(clockHz = it) }
            is SpiSettings -> {
                ChipRow("Mode", listOf(0, 1, 2, 3), d.mode, protocolColor = protocolColor) { draft = d.copy(mode = it) }
                ChipRow("Bit order", listOf(false, true), d.lsbFirst, protocolColor = protocolColor, optionText = { if (it) "LSB" else "MSB" }) {
                    draft = d.copy(lsbFirst = it)
                }
                ChipRow("CS active", listOf(false, true), d.csActiveHigh, protocolColor = protocolColor, optionText = { if (it) "High" else "Low" }) {
                    draft = d.copy(csActiveHigh = it)
                }
                NumberField("Clock (Hz)", d.clockHz) { draft = d.copy(clockHz = it) }
            }
            is CanSettings -> ChipRow("Bitrate", CanSettings.BITRATES, d.bitrate, protocolColor = protocolColor, optionText = ::rateLabel) {
                draft = d.copy(bitrate = it)
            }
            is UartSettings -> {
                ChipRow("Interface", UartInterface.entries, d.iface, protocolColor = protocolColor, optionText = { it.label }) { draft = d.copy(iface = it) }
                NumberField("Baud", d.baud) { draft = d.copy(baud = it) }
                ChipRow("Data bits", UartSettings.DATA_BITS.toList(), d.dataBits, protocolColor = protocolColor) { draft = d.copy(dataBits = it) }
                ChipRow("Parity", UartParity.entries, d.parity, protocolColor = protocolColor, optionText = { it.name.lowercase().replaceFirstChar(Char::uppercase) }) {
                    draft = d.copy(parity = it)
                }
                ChipRow("Stop bits", listOf(1, 2), d.stopBits, protocolColor = protocolColor) { draft = d.copy(stopBits = it) }
            }
            DioSettings -> Unit
        }
        val error = setupError(draft)
        error?.let { ErrorText(it) }
        Button(onClick = { viewModel.updateSettings(draft) }, enabled = error == null && draft != saved, colors = ButtonDefaults.buttonColors(containerColor = protocolColor)) {
            Text("Apply")
        }
    }
}

private fun setupError(s: ProtocolSettings): String? = when (s) {
    is I2cSettings -> s.validate() ?: rateError(s.clockHz)
    is SpiSettings -> s.validate() ?: rateError(s.clockHz)
    is CanSettings -> s.validate()
    is UartSettings -> s.validate()
    DioSettings -> null
}

private fun rateError(hz: Int): String? = if (hz > MAX_RATE_HZ) "Max $MAX_RATE_HZ Hz" else null

private fun rateLabel(bitrate: Int): String =
    if (bitrate >= 1_000_000) "${bitrate / 1_000_000}M" else "${bitrate / 1000}k"

@Composable
private fun TriggerSection(protocol: Protocol, viewModel: MainViewModel, protocolColor: Color) {
    val triggers by viewModel.triggers.collectAsStateWithLifecycle()
    val all by viewModel.settings.collectAsStateWithLifecycle()
    val saved = triggers[protocol] ?: TriggerConfig.None

    var text by remember(saved) { mutableStateOf(triggerText(saved)) }
    var extended by remember(saved) { mutableStateOf((saved as? TriggerConfig.Can)?.extended ?: false) }
    var line by remember(saved) { mutableStateOf((saved as? TriggerConfig.Bytes)?.line ?: Line.RX_OR_MOSI) }
    var edges by remember(saved) { mutableStateOf((saved as? TriggerConfig.Dio)?.edges ?: emptyMap()) }

    // A blank field means no trigger. Null means the text isn't valid hex.
    val draft: TriggerConfig? = when {
        protocol == Protocol.DIO ->
            if (edges.values.all { it == DioEdge.OFF }) TriggerConfig.None else TriggerConfig.Dio(edges)
        text.isBlank() -> TriggerConfig.None
        protocol == Protocol.CAN -> TriggerEncoder.parseHex(text)?.let { TriggerConfig.Can(it, extended) }
        protocol == Protocol.I2C -> TriggerEncoder.parseHex(text)?.let { TriggerConfig.I2c(it.toInt()) }
        else -> TriggerEncoder.parseHexBytes(text)?.let { TriggerConfig.Bytes(it, line) }
    }
    val error = if (draft == null) "Not valid hex" else TriggerEncoder.validate(protocol, draft)

    SettingsSection(title = "Trigger", icon = Icons.Default.Bolt, tint = protocolColor) {
        when (protocol) {
            Protocol.DIO -> {
                DioSettings.CHANNEL_BITS.sortedDescending().forEach { bit ->
                    val pNumber = 8 - bit
                    DioEdgeRow("P$pNumber", edges[bit] ?: DioEdge.OFF) {
                        edges = edges + (bit to it)
                    }
                }
                Text(
                    "PROBE7 / P7 (pin 7): not available",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            Protocol.CAN -> {
                HexField("ID (hex), blank = off", text) { text = it }
                ChipRow("ID type", listOf(false, true), extended, protocolColor = protocolColor, optionText = { if (it) "Extended" else "Standard" }) {
                    extended = it
                }
            }
            Protocol.I2C -> HexField("Address (hex), blank = off", text) { text = it }
            Protocol.SPI -> {
                HexField("Bytes (hex), blank = off", text) { text = it }
                LineChips("MOSI", "MISO", line, protocolColor = protocolColor) { line = it }
            }
            Protocol.UART -> {
                HexField("Bytes (hex), blank = off", text) { text = it }
                if (all.uart.iface.hasLinePicker) LineChips("RX", "TX", line, protocolColor = protocolColor) { line = it }
            }
        }
        error?.let { ErrorText(it) }
        Button(
            onClick = { draft?.let { viewModel.updateTrigger(protocol, it) } },
            enabled = error == null && draft != saved,
            colors = ButtonDefaults.buttonColors(containerColor = protocolColor)
        ) { Text("Save") }
    }
}

private fun triggerText(t: TriggerConfig): String = when (t) {
    is TriggerConfig.Can -> "%X".format(t.id)
    is TriggerConfig.I2c -> "%02X".format(t.address)
    is TriggerConfig.Bytes -> t.pattern.joinToString(" ") { "%02X".format(it) }
    else -> ""
}

@Composable
private fun LineChips(first: String, second: String, selected: Line, protocolColor: Color = MaterialTheme.colorScheme.primary, onSelect: (Line) -> Unit) {
    ChipRow("Line", listOf(Line.RX_OR_MOSI, Line.TX_OR_MISO), selected, protocolColor = protocolColor, optionText = { if (it == Line.RX_OR_MOSI) first else second }, onSelect = onSelect)
}

@Composable
private fun DioEdgeRow(name: String, edge: DioEdge, onSelect: (DioEdge) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(name)
        Box {
            TextButton(onClick = { expanded = true }) { Text(edge.label) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DioEdge.entries.forEach {
                    DropdownMenuItem(text = { Text(it.label) }, onClick = {
                        onSelect(it)
                        expanded = false
                    })
                }
            }
        }
    }
}

@Composable
private fun WarningsSection(viewModel: MainViewModel, protocolColor: Color) {
    val fpgaErrors by viewModel.fpgaErrors.collectAsStateWithLifecycle()
    val mcuErrors by viewModel.mcuErrors.collectAsStateWithLifecycle()
    val warnings = fpgaErrors + mcuErrors
    if (warnings.isEmpty()) return

    SettingsSection(title = "Warnings", icon = Icons.Default.Warning, tint = protocolColor) {
        warnings.forEach { ErrorText(it) }
    }
}

/** The settings the old popup held. */
@Composable
private fun DisplaySection(title: String, viewModel: MainViewModel, protocolColor: Color) {
    val modeFlow = remember(title) { viewModel.getTranslationMode(title) }
    val patternFlow = remember(title) { viewModel.getTriggerPattern(title) }
    val mode by modeFlow.collectAsState(TranslationMode.NORMAL)
    val pattern by patternFlow.collectAsState("")
    var text by remember(pattern) { mutableStateOf(pattern) }

    SettingsSection(title = "Display", icon = Icons.Default.Visibility, tint = protocolColor) {
        val translationModes = if (title == "Digital IO") {
            listOf(TranslationMode.NORMAL, TranslationMode.BINARY_MSB, TranslationMode.BINARY_LSB)
        } else {
            listOf(TranslationMode.NORMAL, TranslationMode.ASCII, TranslationMode.MODBUS)
        }
        ChipRow("Translation", translationModes, mode, protocolColor = protocolColor, optionText = { if (it.name.startsWith("BINARY")) it.name.replace("_", " ") else it.name }) {
            viewModel.setTranslationMode(title, it)
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Auto-record pattern (hex)") },
            placeholder = { Text("DE AD BE EF") },
            supportingText = { Text("Records 1 KB and auto-saves") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = { viewModel.setTriggerPattern(title, text) },
            enabled = text != pattern,
            colors = ButtonDefaults.buttonColors(containerColor = protocolColor)
        ) {
            Text("Save")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChipRow(
    label: String,
    options: List<T>,
    selected: T,
    protocolColor: Color = MaterialTheme.colorScheme.primary,
    optionText: (T) -> String = { it.toString() },
    onSelect: (T) -> Unit
) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                FilterChip(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    label = { Text(optionText(option)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = protocolColor.copy(alpha = 0.25f),
                        selectedLabelColor = protocolColor
                    )
                )
            }
        }
    }
}

@Composable
private fun NumberField(label: String, value: Int, onValue: (Int) -> Unit) {
    OutlinedTextField(
        value = if (value > 0) value.toString() else "",
        onValueChange = { typed -> onValue(typed.filter(Char::isDigit).take(9).toIntOrNull() ?: 0) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun HexField(label: String, value: String, onValue: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ErrorText(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun ProtocolSettingsHelpDialog(title: String, protocolColor: Color, onDismiss: () -> Unit) {
    val protocol = remember(title) { Protocol.fromLabel(title) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$title Settings Guide") },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                HelpSection(title = "Setup Settings", tint = protocolColor) {
                    when (protocol) {
                        Protocol.SPI -> {
                            HelpItem("Mode 0 (CPOL=0, CPHA=0)", "Clock idles LOW; data sampled on leading rising edge.")
                            HelpItem("Mode 1 (CPOL=0, CPHA=1)", "Clock idles LOW; data sampled on trailing falling edge.")
                            HelpItem("Mode 2 (CPOL=1, CPHA=0)", "Clock idles HIGH; data sampled on leading falling edge.")
                            HelpItem("Mode 3 (CPOL=1, CPHA=1)", "Clock idles HIGH; data sampled on trailing rising edge.")
                            HelpItem("Bit Order (MSB / LSB)", "MSB sends most-significant bit first (standard). LSB sends least-significant bit first.")
                            HelpItem("CS Active (Low / High)", "Active Low pulls Chip Select LOW during transfers (standard). Active High pulls CS HIGH.")
                            HelpItem("Clock (Hz)", "SPI bus clock frequency in Hz (up to 16.77 MHz).")
                        }
                        Protocol.I2C -> {
                            HelpItem("Bus Speed (Hz)", "SCL clock rate. Standard Mode is 100,000 Hz (100 kHz). Fast Mode is 400,000 Hz (400 kHz).")
                        }
                        Protocol.CAN -> {
                            HelpItem("Bitrate", "CAN bus speed (125k, 250k, 500k, 1M bps). Must match connected CAN bus network.")
                        }
                        Protocol.UART -> {
                            HelpItem("Interface", "Physical standard: RS-232, RS-485 (single line), or TTL (logic level).")
                            HelpItem("Baud", "Baud rate in bits per second (e.g., 9600, 115200).")
                            HelpItem("Data Bits", "Number of data bits per character frame (typically 8 bits).")
                            HelpItem("Parity", "Error check mode: None, Even, Odd, Mark, or Space.")
                            HelpItem("Stop Bits", "Number of stop bits ending a character frame (1 or 2).")
                        }
                        Protocol.DIO -> {
                            HelpItem("Digital Channels", "Channels map to hardware pins IDC1 to IDC8 (pin 2 is unavailable).")
                        }
                        null -> {
                            HelpItem("Raw Capture", "Monitors raw line logic levels directly from SignalBench hardware probes.")
                        }
                    }
                }

                HelpSection(title = "Capture Modes", tint = protocolColor) {
                    HelpItem("Streaming", "Live continuous data stream over BLE for rates within Bluetooth bandwidth limits.")
                    HelpItem("Arm / Record", "Hardware buffer recording. Captures high-speed traffic directly to buffer memory for download.")
                }

                HelpSection(title = "Hardware Triggers", tint = protocolColor) {
                    when (protocol) {
                        Protocol.SPI -> {
                            HelpItem("Bytes (hex) & Line", "Hex byte pattern on MOSI or MISO line that auto-starts hardware buffer recording.")
                        }
                        Protocol.I2C -> {
                            HelpItem("Address (hex)", "Target I2C slave address (7-bit or 8-bit hex) to trigger buffer recording.")
                        }
                        Protocol.CAN -> {
                            HelpItem("ID (hex) & Type", "CAN frame ID (Hex) and frame type (Standard 11-bit or Extended 29-bit) to trigger capture.")
                        }
                        Protocol.UART -> {
                            HelpItem("Bytes (hex) & Line", "Hex byte sequence on RX or TX line that triggers recording.")
                        }
                        Protocol.DIO -> {
                            HelpItem("Pin Edges", "Configures edge detection (Rising, Falling, or Both) per pin to auto-trigger recording.")
                        }
                        null -> {
                            HelpItem("Raw Triggers", "Triggers are handled via protocol-specific channels.")
                        }
                    }
                }

                HelpSection(title = "Display & Auto-Record", tint = protocolColor) {
                    HelpItem("Translation View", "Decodes hex byte payloads into ASCII text strings or MODBUS frame fields.")
                    HelpItem("Auto-record pattern", "Software pattern watcher. Automatically triggers and saves a 1 KB log when matched.")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun HelpSection(title: String, tint: Color = MaterialTheme.colorScheme.primary, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = tint
        )
        content()
    }
}

@Composable
private fun HelpItem(label: String, description: String) {
    Column(modifier = Modifier.padding(start = 4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
