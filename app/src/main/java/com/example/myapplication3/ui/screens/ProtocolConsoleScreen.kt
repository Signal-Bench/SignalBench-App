package com.example.myapplication3.ui.screens

import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.BatteryUnknown
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication3.data.datastore.TranslationMode
import com.example.myapplication3.data.model.ProtocolData
import com.example.myapplication3.ui.MainViewModel
import com.example.myapplication3.ui.components.LogicGraph
import com.example.myapplication3.ui.components.SignalData
import com.example.myapplication3.util.statusText
import com.example.myapplication3.util.toAsciiString
import com.example.myapplication3.util.toHexString
import com.example.myapplication3.util.translateModbus
import com.example.myapplication3.v5.BoardClock
import com.example.myapplication3.v5.Protocol
import java.text.SimpleDateFormat
import java.util.*

/** Lives as long as the screen's back-stack entry, so a pause survives a trip to the settings page. */
class ConsolePauseState : ViewModel() {
    val isPaused = mutableStateOf(false)
    val traffic = mutableStateOf<List<ProtocolData>?>(null)
    val logicSignals = mutableStateOf<List<SignalData>?>(null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProtocolConsoleScreen(
    title: String,
    protocolColor: Color,
    viewModel: MainViewModel,
    traffic: List<ProtocolData>,
    logicSignals: List<SignalData> = emptyList(),
    onOpenSettings: (String) -> Unit,
    onBack: () -> Unit
) {
    val listState = rememberLazyListState()
    val dateFormat = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()) }
    val snackbarHostState = remember { SnackbarHostState() }
    
    val isRecordingMap by viewModel.isRecording.collectAsState()
    val isRecording = isRecordingMap[title] ?: false
    
    val animationsEnabled by viewModel.animationsEnabled.collectAsStateWithLifecycle()
    val adaptiveAnimationsEnabled by viewModel.adaptiveAnimationsEnabled.collectAsStateWithLifecycle()
    
    // Remembered: getTranslationMode() builds a new Flow per call, and collecting a new Flow on every
    // recomposition (20+/s while streaming) re-subscribed DataStore and briefly reset the mode to
    // NORMAL, recomposing every table row twice per update.
    val translationModeFlow = remember(title) { viewModel.getTranslationMode(title) }
    val translationMode by translationModeFlow.collectAsState(TranslationMode.NORMAL)

    val batteryPercent by viewModel.batteryPercent.collectAsStateWithLifecycle()

    val allSettings by viewModel.settings.collectAsStateWithLifecycle()
    // RS-232 and TTL have separate RX and TX lines; RS-485 has one.
    val uartSplit = title == "UART" && allSettings.uart.iface.hasLinePicker

    var isGraphMaximized by rememberSaveable { mutableStateOf(false) }

    val pauseState: ConsolePauseState = viewModel()
    var isPaused by pauseState.isPaused
    var pausedTraffic by pauseState.traffic
    var pausedLogicSignals by pauseState.logicSignals

    var isFabExpanded by remember { mutableStateOf(false) }

    val displayTraffic = if (isPaused) pausedTraffic ?: traffic else traffic
    val groupedTraffic = remember(displayTraffic) {
        if (title == "Digital IO") {
            displayTraffic.filterIsInstance<ProtocolData.DigitalIO>()
                .groupBy { it.fpgaTimestampUs ?: it.timestamp }
                .map { (_, items) ->
                    var levels = 0
                    items.forEach { item ->
                        if (item.state) {
                            levels = levels or (1 shl (item.pin - 1))
                        }
                    }
                    ProtocolData.Dio(
                        levels = levels,
                        edgeMask = 0,
                        fpgaTimestampUs = items.first().fpgaTimestampUs,
                        timestamp = items.first().timestamp,
                        stableId = items.first().stableId
                    )
                }
        } else {
            displayTraffic
        }
    }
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(end = 16.dp)
                    ) {
                        if (batteryPercent == null) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.BatteryUnknown,
                                contentDescription = "Battery Unknown",
                                tint = protocolColor
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "--%",
                                color = protocolColor,
                                style = MaterialTheme.typography.labelLarge
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.BatteryFull,
                                contentDescription = "Battery $batteryPercent%",
                                tint = protocolColor
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "$batteryPercent%",
                                color = protocolColor,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = protocolColor.copy(alpha = 0.15f),
                    titleContentColor = protocolColor,
                    navigationIconContentColor = protocolColor,
                    actionIconContentColor = protocolColor
                )
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End) {
                AnimatedVisibility(
                    visible = isFabExpanded,
                    enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
                    exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom)
                ) {
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.padding(bottom = 16.dp)
                    ) {
                        SmallFloatingActionButton(
                            onClick = {
                                isFabExpanded = false
                                viewModel.clearTraffic(title)
                            },
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "Clear")
                        }
                        
                        SmallFloatingActionButton(
                            onClick = {
                                isFabExpanded = false
                                onOpenSettings(title)
                            },
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        ) {
                            Icon(Icons.Default.Settings, contentDescription = "Protocol Settings")
                        }

                        SmallFloatingActionButton(
                            onClick = {
                                isFabExpanded = false
                                if (isPaused) {
                                    isPaused = false
                                    pausedTraffic = null
                                    pausedLogicSignals = null
                                } else {
                                    isPaused = true
                                    pausedTraffic = traffic
                                    pausedLogicSignals = logicSignals
                                }
                            },
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        ) {
                            Icon(
                                imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = if (isPaused) "Resume" else "Pause"
                            )
                        }

                        SmallFloatingActionButton(
                            onClick = {
                                isFabExpanded = false
                                viewModel.toggleRecording(title, !isRecording)
                            },
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        ) {
                            val tint = if (animationsEnabled) {
                                animateColorAsState(if (isRecording) Color.Red else MaterialTheme.colorScheme.onSecondaryContainer, label = "recordColor").value
                            } else {
                                if (isRecording) Color.Red else MaterialTheme.colorScheme.onSecondaryContainer
                            }
                            Icon(
                                imageVector = if (isRecording) Icons.Default.Stop else Icons.Default.FiberManualRecord,
                                contentDescription = "Record",
                                tint = tint
                            )
                        }
                    }
                }

                FloatingActionButton(
                    onClick = { isFabExpanded = !isFabExpanded },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ) {
                    Icon(
                        imageVector = if (isFabExpanded) Icons.Default.Close else Icons.Default.Menu,
                        contentDescription = "Menu"
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(MaterialTheme.colorScheme.background)
            ) {
                val protocol = remember(title) { Protocol.fromLabel(title) }
                val estimate = remember(protocol, allSettings) { protocol?.let { viewModel.estimateFor(it) } }
                val streamAllowed = estimate?.streamAllowed ?: true
                val streamReason = estimate?.reason
                
                if (!streamAllowed && streamReason != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenSettings(title) }
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.Warning, 
                                contentDescription = "Warning", 
                                modifier = Modifier.padding(end = 16.dp)
                            )
                            Column {
                                Text(
                                    "Live Data Unavailable", 
                                    fontWeight = FontWeight.Bold, 
                                    style = MaterialTheme.typography.titleSmall
                                )
                                val actionText = if (isRecording) {
                                    "Recording armed/in progress."
                                } else {
                                    "Tap here to arm the recording in settings to capture data."
                                }
                                Text(
                                    "$streamReason. $actionText", 
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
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
                    val packetRateHz = remember(displayTraffic) {
                        if (displayTraffic.size < 2) 0f
                        else {
                            val sampleSize = minOf(10, displayTraffic.size)
                            val newestTs = displayTraffic[0].timestamp
                            val oldestTs = displayTraffic[sampleSize - 1].timestamp
                            val dtMs = newestTs - oldestTs
                            if (dtMs > 0) (sampleSize - 1) * 1000f / dtMs else 100f
                        }
                    }

                    Column {
                        DataTableHeader(title, uartSplit, translationMode)
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 16.dp)
                        ) {
                            items(
                                items = groupedTraffic, 
                                key = { it.stableId },
                                contentType = { it::class }
                            ) { item ->
                                DataTableRow(
                                    data = item,
                                    dateFormat = dateFormat,
                                    mode = translationMode,
                                    animationsEnabled = animationsEnabled,
                                    adaptiveAnimationsEnabled = adaptiveAnimationsEnabled,
                                    packetRateHz = packetRateHz,
                                    uartSplit = uartSplit
                                )
                            }
                        }
                    }
                }
            } // closes AnimatedVisibility
            } // closes Column
        }
    }
}

@Composable
fun DataTableHeader(protocol: String, uartSplit: Boolean = false, mode: TranslationMode = TranslationMode.NORMAL) {
    val columns = when (protocol) {
        "I2C" -> listOf("Timestamp", "Addr", "Op", "Status", "Data")
        "SPI" -> listOf("Timestamp", "MOSI", "MISO")
        "CAN" -> listOf("Timestamp", "ID", "DLC", "Data")
        "UART" -> if (uartSplit) listOf("Timestamp", "RX", "TX") else listOf("Timestamp", "Dir", "Data")
        "Digital IO" -> {
            if (mode == TranslationMode.BINARY_MSB) {
                listOf("Time", "8", "7", "6", "5", "4", "3", "2", "1")
            } else {
                listOf("Time", "1", "2", "3", "4", "5", "6", "7", "8")
            }
        }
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
                modifier = Modifier
                    .weight(if (col in WIDE_COLUMNS) 2f else if (col == "#") 0.5f else if (protocol == "Digital IO" && col != "Time") 0.5f else 1f)
                    .padding(end = 4.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

private val WIDE_COLUMNS = setOf("Data", "Payload", "Timestamp", "Time", "MOSI", "MISO", "RX", "TX")

private val ERROR_RED = Color(0xFFE53935)

private fun canProblem(d: ProtocolData.CAN): String? = when {
    !d.crcOk || d.errorCode == 2 -> "Bad CRC"
    d.errorCode == 4 || !d.ackOk -> "Not acknowledged"
    d.errorCode == 6 -> "Bus stuck"
    d.errorCode != 0 -> "Bus error"
    d.dropped -> "Data lost"
    else -> null
}

private fun uartProblem(d: ProtocolData.UART): String? = when {
    d.breakDetected -> "Break"
    d.framingError -> "Framing error"
    d.parityError -> "Parity error"
    d.dropped -> "Data lost"
    else -> null
}

/** Data text with an optional problem after it, e.g. "48 65 · Parity error". */
private fun withProblem(data: String, problem: String?): String =
    if (problem == null) data else if (data.isEmpty()) problem else "$data · $problem"

@Composable
fun DataTableRow(
    data: ProtocolData,
    dateFormat: SimpleDateFormat,
    mode: TranslationMode,
    animationsEnabled: Boolean = true,
    adaptiveAnimationsEnabled: Boolean = true,
    packetRateHz: Float = 0f,
    uartSplit: Boolean = false
) {
    val timeStr = remember(data) { BoardClock.timeText(data, dateFormat) }
    
    val startsVisible = !animationsEnabled || (adaptiveAnimationsEnabled && packetRateHz > 15f)
    var isVisible by remember { mutableStateOf(startsVisible) }
    
    LaunchedEffect(animationsEnabled) {
        if (animationsEnabled) isVisible = true
    }
    
    val stiffness = remember(animationsEnabled, adaptiveAnimationsEnabled, packetRateHz) {
        if (!adaptiveAnimationsEnabled) {
            Spring.StiffnessLow
        } else when {
            packetRateHz > 12f -> 50000f
            packetRateHz > 5f -> Spring.StiffnessHigh
            packetRateHz > 2f -> Spring.StiffnessMedium
            else -> Spring.StiffnessLow
        }
    }
    
    val alpha = if (animationsEnabled) {
        if (adaptiveAnimationsEnabled && packetRateHz > 20f) {
            1f
        } else {
            animateFloatAsState(
                targetValue = if (isVisible) 1f else 0f,
                animationSpec = spring(stiffness = stiffness),
                label = "rowAlpha"
            ).value
        }
    } else 1f
    
    val scale = if (animationsEnabled) {
        if (adaptiveAnimationsEnabled && packetRateHz > 20f) {
            1f
        } else {
            animateFloatAsState(
                targetValue = if (isVisible) 1f else 0.95f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = stiffness),
                label = "rowScale"
            ).value
        }
    } else 1f

    // alpha()/scale() always add a graphics layer, even at 1f; only add them while animating.
    val rowAnim = if (alpha != 1f || scale != 1f) Modifier.alpha(alpha).scale(scale) else Modifier
    // A DIO row is one record: expose it to accessibility as one node, not nine Texts. With any
    // accessibility service on (TalkBack, autofill, auto-clickers), Compose rebuilds its semantics
    // tree on every table update, and nine nodes per row made that most of the frame time.
    val rowSemantics = if (data is ProtocolData.Dio) {
        val order = if (mode == TranslationMode.BINARY_MSB) (7 downTo 0) else (0..7)
        val desc = timeStr + ": " + order.joinToString(", ") { bit ->
            "${bit + 1} " + if (data.level(bit)) "high" else "low"
        }
        Modifier.clearAndSetSemantics { contentDescription = desc }
    } else Modifier
    Column(modifier = rowAnim.then(rowSemantics)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp, horizontal = 8.dp)
        ) {
            if (data is ProtocolData.Raw) TableCell(data.index.toString(), weight = 0.5f, color = MaterialTheme.colorScheme.outline)
            TableCell(timeStr, weight = 2f, color = MaterialTheme.colorScheme.primary)

            when (data) {
                is ProtocolData.I2C -> {
                    TableCell(if (data.address < 0) "--" else "0x%02X".format(data.address), weight = 1f, color = MaterialTheme.colorScheme.onSurface)
                    TableCell(data.operation, weight = 1f, color = if (data.operation == "Write") Color(0xFFFFA000) else Color(0xFF00ACC1))
                    val status = data.statusText()
                    TableCell(status, weight = 1f, color = if (status == "OK") Color(0xFF43A047) else ERROR_RED)
                    TableCell(data.data.toHexString(), weight = 2f, color = MaterialTheme.colorScheme.onSurface)
                }
                is ProtocolData.SPI -> {
                    TableCell(data.mosi.toHexString(), weight = 2f, color = MaterialTheme.colorScheme.onSurface)
                    TableCell(withProblem(data.miso.toHexString(), if (data.dropped) "Data lost" else null), weight = 2f,
                        color = if (data.dropped) ERROR_RED else MaterialTheme.colorScheme.onSurface)
                }
                is ProtocolData.CAN -> {
                    TableCell(if (data.extended) "0x%08X".format(data.id) else "0x%03X".format(data.id), weight = 1f, color = Color(0xFFFFA000))
                    TableCell(data.dlc.toString(), weight = 1f, color = MaterialTheme.colorScheme.onSurface)
                    val problem = canProblem(data)
                    TableCell(withProblem(if (data.rtr) "Remote request" else data.data.toHexString(), problem), weight = 2f,
                        color = if (problem != null) ERROR_RED else MaterialTheme.colorScheme.onSurface)
                }
                is ProtocolData.UART -> {
                    val problem = uartProblem(data)
                    val text = withProblem(data.data.toHexString(), problem)
                    val textColor = if (problem != null) ERROR_RED else MaterialTheme.colorScheme.onSurface
                    if (uartSplit) {
                        val isTx = data.direction == "TX"
                        TableCell(if (isTx) "" else text, weight = 2f, color = textColor)
                        TableCell(if (isTx) text else "", weight = 2f, color = textColor)
                    } else {
                        TableCell(data.direction, weight = 1f, color = if (data.direction == "TX") Color(0xFF43A047) else Color(0xFF1E88E5))
                        TableCell(text, weight = 2f, color = textColor)
                    }
                }
                is ProtocolData.Dio -> {
                    val order = if (mode == TranslationMode.BINARY_MSB) (7 downTo 0) else (0..7)
                    order.forEach { bit ->
                        val state = data.level(bit)
                        val text = if (mode == TranslationMode.NORMAL) {
                            if (state) "H" else "L"
                        } else {
                            if (state) "1" else "0"
                        }
                        val color = if (state) Color(0xFF43A047) else Color(0xFFE53935)
                        TableCell(text, weight = 0.5f, color = color)
                    }
                }
                is ProtocolData.DigitalIO -> {
                    val pNumber = if (data.pin in 1..8) 9 - data.pin else data.pin
                    TableCell("P$pNumber", weight = 1f, color = MaterialTheme.colorScheme.onSurface)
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
fun RowScope.TableCell(
    text: String,
    weight: Float,
    color: Color,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        modifier = modifier
            .weight(weight)
            .padding(end = 4.dp),
        color = color,
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
    )
}
