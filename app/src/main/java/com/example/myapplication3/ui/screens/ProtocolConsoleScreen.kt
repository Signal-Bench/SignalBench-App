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
import com.example.myapplication3.v5.BoardClock
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProtocolConsoleScreen(
    title: String,
    protocolColor: Color,
    viewModel: MainViewModel,
    traffic: List<ProtocolData>,
    logicSignals: List<SignalData> = emptyList(),
    onBack: () -> Unit
) {
    val listState = rememberLazyListState()
    val dateFormat = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()) }
    val snackbarHostState = remember { SnackbarHostState() }
    
    val isRecordingMap by viewModel.isRecording.collectAsState()
    val isRecording = isRecordingMap[title] ?: false
    
    val animationsEnabled by viewModel.animationsEnabled.collectAsStateWithLifecycle()
    
    val translationMode by viewModel.getTranslationMode(title).collectAsState(TranslationMode.NORMAL)
    val triggerPattern by viewModel.getTriggerPattern(title).collectAsState("")
    
    val batteryPercent by viewModel.batteryPercent.collectAsStateWithLifecycle()

    var showSettings by remember { mutableStateOf(false) }
    var isGraphMaximized by remember { mutableStateOf(false) }

    var isPaused by remember { mutableStateOf(false) }
    var pausedTraffic by remember { mutableStateOf<List<ProtocolData>?>(null) }
    var pausedLogicSignals by remember { mutableStateOf<List<SignalData>?>(null) }
    
    var isFabExpanded by remember { mutableStateOf(false) }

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
                                showSettings = true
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
                        DataTableHeader(title)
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
                                DataTableRow(item, dateFormat, translationMode, animationsEnabled)
                            }
                        }
                    }
                }
            } // closes AnimatedVisibility
            } // closes Column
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
                Text("Triggering will record 1KB of data and auto-save.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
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
fun DataTableHeader(protocol: String) {
    val columns = when (protocol) {
        "I2C" -> listOf("Timestamp", "Addr", "Op", "Status", "Data")
        "SPI" -> listOf("Timestamp", "MOSI", "MISO")
        "CAN" -> listOf("Timestamp", "ID", "DLC", "Data")
        "UART" -> listOf("Timestamp", "Dir", "Data")
        "Digital IO" -> listOf("Timestamp", "Pin", "State")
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

private val WIDE_COLUMNS = setOf("Data", "Payload", "Timestamp", "MOSI", "MISO")

private val ERROR_RED = Color(0xFFE53935)

/** Plain-words result of an I2C transaction. A NACK on the last byte of a read is normal. */
private fun i2cStatus(d: ProtocolData.I2C): String = when {
    d.addressAck == false -> "No reply"
    d.timeout -> "Timed out"
    !d.isRead && d.dataAcks?.any { !it } == true -> "Refused"
    d.addressAck == null && !d.ack -> "NACK"
    d.dropped -> "Data lost"
    else -> "OK"
}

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
fun DataTableRow(data: ProtocolData, dateFormat: SimpleDateFormat, mode: TranslationMode, animationsEnabled: Boolean = true) {
    val timeStr = remember(data) { BoardClock.timeText(data, dateFormat) }
    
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
                    TableCell(if (data.address < 0) "--" else "0x%02X".format(data.address), weight = 1f, color = MaterialTheme.colorScheme.onSurface)
                    TableCell(data.operation, weight = 1f, color = if (data.operation == "Write") Color(0xFFFFA000) else Color(0xFF00ACC1))
                    val status = i2cStatus(data)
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
                    TableCell(data.direction, weight = 1f, color = if (data.direction == "TX") Color(0xFF43A047) else Color(0xFF1E88E5))
                    val problem = uartProblem(data)
                    TableCell(withProblem(data.data.toHexString(), problem), weight = 2f,
                        color = if (problem != null) ERROR_RED else MaterialTheme.colorScheme.onSurface)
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
