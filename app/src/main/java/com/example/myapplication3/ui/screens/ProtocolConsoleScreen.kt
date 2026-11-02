package com.example.myapplication3.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication3.data.datastore.TranslationMode
import com.example.myapplication3.data.model.ProtocolData
import com.example.myapplication3.ui.MainViewModel
import com.example.myapplication3.ui.components.LogicGraph
import com.example.myapplication3.ui.components.SignalData
import com.example.myapplication3.util.toAsciiString
import com.example.myapplication3.util.toHexString
import com.example.myapplication3.util.translateModbus
import com.example.myapplication3.ui.components.BatteryChip
import com.example.myapplication3.ui.components.FpgaErrorBanner
import com.example.myapplication3.v5.Protocol
import com.example.myapplication3.v5.RecordFlow
import com.example.myapplication3.v5.StreamCutoff
import com.example.myapplication3.v5.UartInterface
import com.example.myapplication3.v5.UartSettings
import androidx.compose.ui.platform.testTag
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProtocolConsoleScreen(
    title: String,
    viewModel: MainViewModel,
    traffic: List<ProtocolData>,
    logicSignals: List<SignalData> = emptyList(),
    onBack: () -> Unit,
    onOpenSetup: (() -> Unit)? = null,
    graph: (@Composable () -> Unit)? = null
) {
    val protocol = Protocol.fromLabel(title)
    val battery by viewModel.batteryPercent.collectAsStateWithLifecycle()
    val fpgaBits by viewModel.fpgaErrorBits.collectAsStateWithLifecycle()
    val streaming by viewModel.streaming.collectAsStateWithLifecycle()
    val allSettings by viewModel.settings.collectAsStateWithLifecycle()
    val uartIface = allSettings.uart.iface
    val commandMessage by viewModel.lastCommandMessage.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val dateFormat = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()) }
    val snackbarHostState = remember { SnackbarHostState() }
    
    val isRecordingMap by viewModel.isRecording.collectAsState()
    val isRecording = isRecordingMap[title] ?: false
    
    val animationsEnabled by viewModel.animationsEnabled.collectAsStateWithLifecycle()
    
    val translationMode by viewModel.getTranslationMode(title).collectAsState(TranslationMode.NORMAL)
    val triggerPattern by viewModel.getTriggerPattern(title).collectAsState("")
    
    var showSettings by remember { mutableStateOf(false) }
    var isGraphMaximized by remember { mutableStateOf(false) }

    var isPaused by remember { mutableStateOf(false) }
    var pausedTraffic by remember { mutableStateOf<List<ProtocolData>?>(null) }
    var pausedLogicSignals by remember { mutableStateOf<List<SignalData>?>(null) }

    val displayTraffic = if (isPaused) pausedTraffic ?: traffic else traffic
    val displayLogicSignals = if (isPaused) pausedLogicSignals ?: logicSignals else logicSignals

    LaunchedEffect(displayTraffic) {
        if (!isPaused && displayTraffic.isNotEmpty()) {
            listState.scrollToItem(0)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.exportStatus.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }
    LaunchedEffect(commandMessage) {
        commandMessage?.let {
            viewModel.clearCommandMessage()
            snackbarHostState.showSnackbar(it)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("$title Sniffer") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    BatteryChip(battery)
                    IconButton(onClick = {
                        if (isPaused) {
                            isPaused = false
                            pausedTraffic = null
                            pausedLogicSignals = null
                        } else {
                            isPaused = true
                            pausedTraffic = traffic
                            pausedLogicSignals = logicSignals
                        }
                    }) {
                        Icon(
                            imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = if (isPaused) "Resume" else "Pause"
                        )
                    }
                    IconButton(onClick = { viewModel.toggleRecording(title, !isRecording) }) {
                        val tint = if (animationsEnabled) {
                            animateColorAsState(if (isRecording) Color.Red else MaterialTheme.colorScheme.onSurface, label = "recordColor").value
                        } else {
                            if (isRecording) Color.Red else MaterialTheme.colorScheme.onSurface
                        }
                        
                        val scale = if (animationsEnabled) {
                            animateFloatAsState(
                                targetValue = if (isRecording) 1.2f else 1.0f,
                                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
                                label = "recordScale"
                            ).value
                        } else {
                            if (isRecording) 1.2f else 1.0f
                        }
                        Icon(
                            imageVector = if (isRecording) Icons.Default.Stop else Icons.Default.FiberManualRecord,
                            contentDescription = "Record",
                            tint = tint,
                            modifier = Modifier.scale(scale)
                        )
                    }
                    IconButton(onClick = { if (onOpenSetup != null) onOpenSetup() else showSettings = true }, modifier = Modifier.testTag("open_setup")) {
                        Icon(Icons.Default.Settings, contentDescription = "Protocol Settings")
                    }
                    IconButton(onClick = { viewModel.clearTraffic(title) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Clear")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    titleContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            if (protocol != null) {
                FpgaErrorBanner(fpgaBits, streaming, !viewModel.isStreamMode(protocol))
                CapturePanel(protocol, viewModel, isRecording, onOpenSetup)
            }
            if (graph != null && !isGraphMaximized) {
                graph()
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            // Real-time Logic Graph Section
            if (displayLogicSignals.isNotEmpty()) {
                val graphModifier = if (isGraphMaximized) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier.fillMaxWidth().height(180.dp)
                }
                
                Box(
                    modifier = graphModifier.background(Color.Black) // Graphs are technical, keep black background
                ) {
                    LogicGraph(
                        signals = displayLogicSignals,
                        isMaximized = isGraphMaximized,
                        onToggleMaximize = { isGraphMaximized = !isGraphMaximized }
                    )
                }
                
                if (!isGraphMaximized) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }

            // If graph is maximized, we hide the table to focus on the graph
            AnimatedVisibility(
                visible = !isGraphMaximized,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                if (displayTraffic.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("WAITING FOR DATA...", color = MaterialTheme.colorScheme.outline, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Column {
                        DataTableHeader(title, uartIface)
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 16.dp)
                        ) {
                            items(
                                items = displayTraffic, 
                                key = { it.stableId },
                                contentType = { it::class }
                            ) { item ->
                                DataTableRow(item, dateFormat, translationMode, animationsEnabled, uartIface)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSettings) {
        ProtocolSettingsDialog(
            protocol = title,
            currentMode = translationMode,
            currentTrigger = triggerPattern,
            onDismiss = { showSettings = false },
            onSaveMode = { viewModel.setTranslationMode(title, it) },
            onSaveTrigger = { viewModel.setTriggerPattern(title, it) }
        )
    }
}

@Composable
fun ProtocolSettingsDialog(
    protocol: String,
    currentMode: TranslationMode,
    currentTrigger: String,
    onDismiss: () -> Unit,
    onSaveMode: (TranslationMode) -> Unit,
    onSaveTrigger: (String) -> Unit
) {
    var triggerText by remember { mutableStateOf(currentTrigger) }
    
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$protocol Settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Translation View", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TranslationMode.entries.forEach { mode ->
                        FilterChip(
                            selected = mode == currentMode,
                            onClick = { onSaveMode(mode) },
                            label = { Text(mode.name) }
                        )
                    }
                }
                
                TextField(
                    value = triggerText,
                    onValueChange = { triggerText = it },
                    label = { Text("Auto-Record Trigger (Hex Pattern)") },
                    placeholder = { Text("e.g. DE AD BE EF") },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("A match starts recording; it runs until you press Stop, then the CSV is saved.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            }
        },
        confirmButton = {
            Button(onClick = {
                onSaveTrigger(triggerText)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun DataTableHeader(protocol: String, uartIface: UartInterface = UartInterface.RS232) {
    val columns = when (protocol) {
        "I2C" -> listOf("Timestamp", "Addr", "Op", "ACK", "Data")
        "SPI" -> listOf("Timestamp", "MOSI", "MISO")
        "CAN" -> listOf("Timestamp", "ID", "DLC", "Data")
        "UART" -> if (uartIface.lines == 2) listOf("Timestamp", "RX", "TX") else listOf("Timestamp", "RS-485", "Data")
        "Digital IO" -> listOf("Timestamp", "Levels", "Edges")
        "Raw Data" -> listOf("#", "Timestamp", "Payload")
        else -> listOf("Timestamp", "Data")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(vertical = 4.dp, horizontal = 8.dp)
    ) {
        columns.forEach { col ->
            Text(
                text = col,
                modifier = Modifier.weight(if (col in WIDE_COLUMNS) 2f else if (col == "#") 0.5f else 1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

private val WIDE_COLUMNS = setOf("Data", "Payload", "Timestamp", "MOSI", "MISO", "RX", "TX", "Levels", "Edges")

/** FPGA µs timestamp as seconds (shown instead of phone time when the record has one). */
private fun fpgaTime(data: ProtocolData): Long? = when (data) {
    is ProtocolData.CAN -> data.fpgaTimestamp
    is ProtocolData.UART -> data.fpgaTimestampUs
    is ProtocolData.I2C -> data.fpgaTimestampUs
    is ProtocolData.SPI -> data.fpgaTimestampUs
    is ProtocolData.Dio -> data.fpgaTimestampUs
    else -> null
}

private fun dioBits(mask: Int): String = com.example.myapplication3.v5.DioSettings.CHANNEL_BITS
    .filter { (mask shr it) and 1 == 1 }.joinToString(" ") { "IDC${it + 1}" }.ifEmpty { "-" }

@Composable
fun DataTableRow(data: ProtocolData, dateFormat: SimpleDateFormat, mode: TranslationMode, animationsEnabled: Boolean = true,
                 uartIface: UartInterface = UartInterface.RS232) {
    val timeStr = remember(data.timestamp) {
        fpgaTime(data)?.let { "%.6f s".format(it / 1e6) } ?: dateFormat.format(Date(data.timestamp))
    }
    
    var isVisible by remember { mutableStateOf(!animationsEnabled) }
    LaunchedEffect(animationsEnabled) {
        if(animationsEnabled) isVisible = true
    }
    
    val alpha = if (animationsEnabled) {
        animateFloatAsState(
            targetValue = if (isVisible) 1f else 0f,
            animationSpec = spring(stiffness = Spring.StiffnessLow),
            label = "rowAlpha"
        ).value
    } else 1f
    
    val scale = if (animationsEnabled) {
        animateFloatAsState(
            targetValue = if (isVisible) 1f else 0.95f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
            label = "rowScale"
        ).value
    } else 1f

    Column(modifier = Modifier.alpha(alpha).scale(scale)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp, horizontal = 8.dp)
        ) {
            if (data is ProtocolData.Raw) TableCell(data.index.toString(), weight = 0.5f, color = MaterialTheme.colorScheme.outline)
            TableCell(timeStr, weight = 2f, color = MaterialTheme.colorScheme.primary)

            when (data) {
                is ProtocolData.I2C -> {
                    val flags = listOfNotNull(if (data.repeatedStart) "Sr" else null, if (data.stopSeen) "P" else null,
                        if (data.timeout) "TO" else null, if (data.dropped) "LOST" else null).joinToString(" ")
                    TableCell(if (data.address < 0) "--" else "0x%02X".format(data.address), weight = 1f, color = MaterialTheme.colorScheme.onSurface)
                    TableCell(if (data.isRead) "Read" else "Write", weight = 1f, color = if (!data.isRead) Color(0xFFFFA000) else Color(0xFF00ACC1))
                    val ackText = when {
                        data.addressAck == false -> "NACK addr"
                        data.dataAcks?.any { !it } == true -> "NACK@" + data.dataAcks.indexOfFirst { !it }
                        else -> if (data.ack) "ACK" else "NACK"
                    }
                    TableCell(ackText, weight = 1f, color = if (ackText == "ACK") Color(0xFF43A047) else Color(0xFFE53935))
                    TableCell(data.data.toHexString() + if (flags.isNotEmpty()) "  [$flags]" else "", weight = 2f, color = MaterialTheme.colorScheme.onSurface)
                }
                is ProtocolData.SPI -> {
                    TableCell(data.mosi.toHexString(), weight = 2f, color = Color(0xFFFFA000))
                    TableCell(data.miso.toHexString() + if (data.dropped) " [LOST]" else "", weight = 2f, color = Color(0xFF00ACC1))
                }
                is ProtocolData.CAN -> {
                    val flags = listOfNotNull(if (data.rtr) "RTR" else null, if (!data.crcOk) "CRC!" else null,
                        if (data.errorCode != 0) "ERR${data.errorCode}" else null, if (data.dropped) "LOST" else null).joinToString(" ")
                    TableCell(if (data.extended) "0x%08X x".format(data.id) else "0x%03X".format(data.id), weight = 1f, color = Color(0xFFFFA000))
                    TableCell(data.dlc.toString(), weight = 1f, color = MaterialTheme.colorScheme.onSurface)
                    TableCell(data.data.toHexString() + if (flags.isNotEmpty()) "  [$flags]" else "", weight = 2f, color = MaterialTheme.colorScheme.onSurface)
                }
                is ProtocolData.UART -> {
                    val flags = listOfNotNull(if (data.framingError) "FRAMING" else null, if (data.breakDetected) "BREAK" else null,
                        if (data.parityError) "PARITY" else null, if (data.dropped) "LOST" else null).joinToString(" ")
                    val text = data.data.toHexString() + if (flags.isNotEmpty()) "  [$flags]" else ""
                    val errColor = if (flags.isNotEmpty()) Color(0xFFE53935) else MaterialTheme.colorScheme.onSurface
                    if (uartIface.lines == 2) {
                        // Two lanes: RX left, TX right (A2: display according to the interface).
                        TableCell(if (data.line != 1) text else "", weight = 2f, color = if (flags.isNotEmpty()) errColor else Color(0xFF1E88E5))
                        TableCell(if (data.line == 1) text else "", weight = 2f, color = if (flags.isNotEmpty()) errColor else Color(0xFF43A047))
                    } else {
                        TableCell("RS-485", weight = 2f, color = Color(0xFF1E88E5))
                        TableCell(text, weight = 2f, color = errColor)
                    }
                }
                is ProtocolData.Dio -> {
                    TableCell(com.example.myapplication3.v5.DioSettings.CHANNEL_BITS.joinToString("") { if (data.level(it)) "1" else "0" } + " (1,3-8)",
                        weight = 2f, color = MaterialTheme.colorScheme.onSurface)
                    TableCell(if (data.isSnapshot) "snapshot" else dioBits(data.edgeMask), weight = 2f, color = Color(0xFF43A047))
                }
                is ProtocolData.DigitalIO -> {
                    TableCell(data.pin.toString(), weight = 1f, color = MaterialTheme.colorScheme.onSurface)
                    TableCell(if (data.state) "HIGH" else "LOW", weight = 1f, color = if (data.state) Color(0xFF43A047) else Color(0xFFE53935))
                }
                is ProtocolData.Raw -> {
                    TableCell(data.data.toHexString(), weight = 2f, color = MaterialTheme.colorScheme.onSurface)
                }
                else -> {}
            }
        }
        
        // Translation Row
        if (mode != TranslationMode.NORMAL) {
            val rawData = when(data) {
                is ProtocolData.I2C -> data.data
                is ProtocolData.SPI -> data.mosi
                is ProtocolData.CAN -> data.data
                is ProtocolData.UART -> data.data
                is ProtocolData.Raw -> data.data
                else -> byteArrayOf()
            }
            if (rawData.isNotEmpty()) {
                val translated = if (mode == TranslationMode.ASCII) {
                    rawData.toAsciiString()
                } else {
                    translateModbus(rawData)
                }
                Row(modifier = Modifier.padding(start = 16.dp, bottom = 4.dp)) {
                    Text(
                        text = "↳ $mode: $translated",
                        color = MaterialTheme.colorScheme.secondary,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

@Composable
fun RowScope.TableCell(text: String, weight: Float, color: Color) {
    Text(
        text = text,
        modifier = Modifier.weight(weight),
        color = color,
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
    )
}

/**
 * A3/A4 capture panel: line summary, stream vs record mode with its reason and capacity, the
 * trigger, and the controls for that mode (stream start/stop; or arm / stop / download).
 */
@Composable
fun CapturePanel(protocol: Protocol, viewModel: MainViewModel, appRecording: Boolean, onOpenSetup: (() -> Unit)?) {
    val all by viewModel.settings.collectAsStateWithLifecycle()
    val triggers by viewModel.triggers.collectAsStateWithLifecycle()
    val streaming by viewModel.streaming.collectAsStateWithLifecycle()
    val recState by viewModel.recordState.collectAsStateWithLifecycle()
    val recText by viewModel.recordStatusText.collectAsStateWithLifecycle()
    val settings = all.forProtocol(protocol)
    val estimate = StreamCutoff.estimate(settings)
    val trigger = triggers[protocol] ?: com.example.myapplication3.v5.TriggerConfig.None
    val summary = when (val st = settings) {
        is UartSettings -> "${st.iface.label} · ${"%,d".format(st.baud)} ${st.formatName}"
        is com.example.myapplication3.v5.CanSettings -> "Classic CAN · ${if (st.bitrate >= 1_000_000) "1M" else "${st.bitrate / 1000}k"} · SP 75 %"
        is com.example.myapplication3.v5.SpiSettings -> "Mode ${st.mode} · ${if (st.lsbFirst) "LSB" else "MSB"} first · CS active ${if (st.csActiveHigh) "high" else "low"} · ${hz(st.clockHz)}"
        is com.example.myapplication3.v5.I2cSettings -> "I2C · ${hz(st.clockHz)}"
        else -> "7 channels (IDC1, IDC3–IDC8) · IDC2 unavailable"
    }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), modifier = Modifier.fillMaxWidth().testTag("capture_panel")) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(summary, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (onOpenSetup != null) TextButton(onClick = onOpenSetup, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Setup") }
            }
            Text("Trigger: " + trigger.describe(protocol, all.uart.iface), style = MaterialTheme.typography.bodySmall)
            if (estimate.streamAllowed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (if (streaming) "Streaming live" else "Stream paused") +
                            if (appRecording) " · recording (app)" else if (trigger != com.example.myapplication3.v5.TriggerConfig.None) " · waiting for trigger" else "",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
                    )
                    if (streaming) OutlinedButton(onClick = { viewModel.stopStream() }, modifier = Modifier.testTag("stream_stop")) { Text("Stop stream") }
                    else Button(onClick = { viewModel.startStream() }, modifier = Modifier.testTag("stream_start")) { Text("Stream") }
                }
            } else {
                estimate.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
                Text(StreamCutoff.recordCapacity(settings).text, style = MaterialTheme.typography.bodySmall)
                Text("Board: $recText", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("record_status"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val busy = recState is RecordFlow.State.Armed || recState is RecordFlow.State.Recording
                    Button(onClick = { viewModel.armRecording() }, enabled = !busy && recState !is RecordFlow.State.Downloading,
                        modifier = Modifier.testTag("arm")) { Text("Arm record") }
                    OutlinedButton(onClick = { viewModel.stopCapture() }, modifier = Modifier.testTag("stop")) { Text("Stop") }
                    Button(onClick = { viewModel.downloadRecording() }, enabled = recState is RecordFlow.State.Done,
                        modifier = Modifier.testTag("download")) { Text("Download") }
                }
            }
        }
    }
}
