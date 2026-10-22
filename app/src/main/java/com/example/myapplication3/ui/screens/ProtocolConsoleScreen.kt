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
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProtocolConsoleScreen(
    title: String,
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
                    IconButton(onClick = { showSettings = true }) {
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
        "I2C" -> listOf("Timestamp", "Addr", "Op", "ACK", "Data")
        "SPI" -> listOf("Timestamp", "CS", "Data")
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
                modifier = Modifier.weight(if (col == "Data" || col == "Payload" || col == "Timestamp") 2f else if (col == "#") 0.5f else 1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
fun DataTableRow(data: ProtocolData, dateFormat: SimpleDateFormat, mode: TranslationMode, animationsEnabled: Boolean = true) {
    val timeStr = remember(data.timestamp) { dateFormat.format(Date(data.timestamp)) }
    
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
                    TableCell(if (data.ack) "ACK" else "NACK", weight = 1f, color = if (data.ack) Color(0xFF43A047) else Color(0xFFE53935))
                    TableCell(data.data.toHexString(), weight = 2f, color = MaterialTheme.colorScheme.onSurface)
                }
                is ProtocolData.SPI -> {
                    TableCell(data.csPin.toString(), weight = 1f, color = MaterialTheme.colorScheme.onSurface)
                    TableCell("MOSI: ${data.mosi.toHexString()}", weight = 2f, color = MaterialTheme.colorScheme.onSurface)
                }
                is ProtocolData.CAN -> {
                    TableCell("0x%X".format(data.id), weight = 1f, color = Color(0xFFFFA000))
                    TableCell(data.dlc.toString(), weight = 1f, color = MaterialTheme.colorScheme.onSurface)
                    TableCell(data.data.toHexString(), weight = 2f, color = MaterialTheme.colorScheme.onSurface)
                }
                is ProtocolData.UART -> {
                    TableCell(data.direction, weight = 1f, color = if (data.direction == "TX") Color(0xFF43A047) else Color(0xFF1E88E5))
                    TableCell(data.data.toHexString(), weight = 2f, color = MaterialTheme.colorScheme.onSurface)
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
