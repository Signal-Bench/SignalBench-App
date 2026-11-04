package com.example.myapplication3.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication3.data.datastore.TranslationMode
import com.example.myapplication3.ui.MainViewModel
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
    val snackbarHostState = remember { SnackbarHostState() }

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
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            if (protocol != null) {
                CaptureSection(protocol, viewModel)
                if (protocol != Protocol.DIO) SetupSection(protocol, viewModel)
                TriggerSection(protocol, viewModel)
                WarningsSection(viewModel)
            }
            DisplaySection(title, viewModel)
        }
    }
}

@Composable
private fun CaptureSection(protocol: Protocol, viewModel: MainViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val streaming by viewModel.streaming.collectAsStateWithLifecycle()
    val recordState by viewModel.recordState.collectAsStateWithLifecycle()
    val recordStatus by viewModel.recordStatusText.collectAsStateWithLifecycle()
    val estimate = remember(settings, protocol) { viewModel.estimateFor(protocol) }

    SettingsSection(title = "Capture", icon = Icons.Default.FiberManualRecord) {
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
                    Button(onClick = { viewModel.startStream() }) { Text("Start") }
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
                Button(onClick = { viewModel.armRecording() }, enabled = !busy) { Text("Arm") }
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
private fun SetupSection(protocol: Protocol, viewModel: MainViewModel) {
    val all by viewModel.settings.collectAsStateWithLifecycle()
    val saved = all.forProtocol(protocol)
    var draft by remember(saved) { mutableStateOf(saved) }

    SettingsSection(title = "Setup", icon = Icons.Default.Tune) {
        when (val d = draft) {
            is I2cSettings -> NumberField("Bus speed (Hz)", d.clockHz) { draft = d.copy(clockHz = it) }
            is SpiSettings -> {
                ChipRow("Mode", listOf(0, 1, 2, 3), d.mode) { draft = d.copy(mode = it) }
                ChipRow("Bit order", listOf(false, true), d.lsbFirst, { if (it) "LSB" else "MSB" }) {
                    draft = d.copy(lsbFirst = it)
                }
                ChipRow("CS active", listOf(false, true), d.csActiveHigh, { if (it) "High" else "Low" }) {
                    draft = d.copy(csActiveHigh = it)
                }
                NumberField("Clock (Hz)", d.clockHz) { draft = d.copy(clockHz = it) }
            }
            is CanSettings -> ChipRow("Bitrate", CanSettings.BITRATES, d.bitrate, ::rateLabel) {
                draft = d.copy(bitrate = it)
            }
            is UartSettings -> {
                ChipRow("Interface", UartInterface.entries, d.iface, { it.label }) { draft = d.copy(iface = it) }
                NumberField("Baud", d.baud) { draft = d.copy(baud = it) }
                ChipRow("Data bits", UartSettings.DATA_BITS.toList(), d.dataBits) { draft = d.copy(dataBits = it) }
                ChipRow("Parity", UartParity.entries, d.parity, { it.name.lowercase().replaceFirstChar(Char::uppercase) }) {
                    draft = d.copy(parity = it)
                }
                ChipRow("Stop bits", listOf(1, 2), d.stopBits) { draft = d.copy(stopBits = it) }
            }
            DioSettings -> Unit
        }
        val error = setupError(draft)
        error?.let { ErrorText(it) }
        Button(onClick = { viewModel.updateSettings(draft) }, enabled = error == null && draft != saved) {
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
private fun TriggerSection(protocol: Protocol, viewModel: MainViewModel) {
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

    SettingsSection(title = "Trigger", icon = Icons.Default.Bolt) {
        when (protocol) {
            Protocol.DIO -> {
                DioSettings.CHANNEL_BITS.forEach { bit ->
                    DioEdgeRow(DioSettings.channelName(bit), edges[bit] ?: DioEdge.OFF) {
                        edges = edges + (bit to it)
                    }
                }
                Text(
                    "${DioSettings.channelName(DioSettings.UNAVAILABLE_BIT)} (pin 2): not available",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            Protocol.CAN -> {
                HexField("ID (hex), blank = off", text) { text = it }
                ChipRow("ID type", listOf(false, true), extended, { if (it) "Extended" else "Standard" }) {
                    extended = it
                }
            }
            Protocol.I2C -> HexField("Address (hex), blank = off", text) { text = it }
            Protocol.SPI -> {
                HexField("Bytes (hex), blank = off", text) { text = it }
                LineChips("MOSI", "MISO", line) { line = it }
            }
            Protocol.UART -> {
                HexField("Bytes (hex), blank = off", text) { text = it }
                if (all.uart.iface.hasLinePicker) LineChips("RX", "TX", line) { line = it }
            }
        }
        error?.let { ErrorText(it) }
        Button(
            onClick = { draft?.let { viewModel.updateTrigger(protocol, it) } },
            enabled = error == null && draft != saved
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
private fun LineChips(first: String, second: String, selected: Line, onSelect: (Line) -> Unit) {
    ChipRow("Line", listOf(Line.RX_OR_MOSI, Line.TX_OR_MISO), selected, { if (it == Line.RX_OR_MOSI) first else second }, onSelect)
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
private fun WarningsSection(viewModel: MainViewModel) {
    val fpgaErrors by viewModel.fpgaErrors.collectAsStateWithLifecycle()
    val mcuErrors by viewModel.mcuErrors.collectAsStateWithLifecycle()
    val warnings = fpgaErrors + mcuErrors
    if (warnings.isEmpty()) return

    SettingsSection(title = "Warnings", icon = Icons.Default.Warning) {
        warnings.forEach { ErrorText(it) }
    }
}

/** The settings the old popup held. */
@Composable
private fun DisplaySection(title: String, viewModel: MainViewModel) {
    val modeFlow = remember(title) { viewModel.getTranslationMode(title) }
    val patternFlow = remember(title) { viewModel.getTriggerPattern(title) }
    val mode by modeFlow.collectAsState(TranslationMode.NORMAL)
    val pattern by patternFlow.collectAsState("")
    var text by remember(pattern) { mutableStateOf(pattern) }

    SettingsSection(title = "Display", icon = Icons.Default.Visibility) {
        ChipRow("Translation", TranslationMode.entries, mode, { it.name }) {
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
        Button(onClick = { viewModel.setTriggerPattern(title, text) }, enabled = text != pattern) {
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
                    label = { Text(optionText(option)) }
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
