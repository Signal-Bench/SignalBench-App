package com.example.myapplication3.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.automirrored.filled.BatteryUnknown
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.example.myapplication3.ui.theme.getProtocolColor
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication3.ui.FileInfo
import com.example.myapplication3.ui.MainViewModel
import com.example.myapplication3.ui.navigation.Screen
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ProtocolCard(
    val name: String,
    val description: String,
    val icon: ImageVector,
    val route: String,
    val color: Color
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(viewModel: MainViewModel, onNavigate: (String) -> Unit) {
    val animationsEnabled by viewModel.animationsEnabled.collectAsStateWithLifecycle()
    val exportPath by viewModel.exportPath.collectAsStateWithLifecycle()
    val batteryPercent by viewModel.batteryPercent.collectAsStateWithLifecycle()
    val isDevModeUnlocked by viewModel.isDevModeUnlocked.collectAsStateWithLifecycle()
    
    var showDisconnectDialog by remember { mutableStateOf(false) }
    var showFiles by remember { mutableStateOf(false) }
    var filesList by remember { mutableStateOf(emptyList<FileInfo>()) }
    val context = LocalContext.current
    
    LaunchedEffect(showFiles) {
        if (showFiles) {
            filesList = viewModel.getSavedFiles()
        }
    }

    val i2cColor = getProtocolColor("I2C")
    val spiColor = getProtocolColor("SPI")
    val dioColor = getProtocolColor("Digital IO")
    val canColor = getProtocolColor("CAN")
    val uartColor = getProtocolColor("UART")
    val rawColor = getProtocolColor("Raw Data")

    val allProtocols = remember(i2cColor, spiColor, dioColor, canColor, uartColor, rawColor) {
        listOf(
            ProtocolCard("I2C", "Inter-Integrated Circuit. A synchronous, multi-master, multi-slave, packet switched, single-ended, serial communication bus.", Icons.Default.SettingsInputComponent, Screen.I2C.route, i2cColor),
            ProtocolCard("SPI", "Serial Peripheral Interface. A synchronous serial communication interface specification used for short-distance communication, primarily in embedded systems.", Icons.Default.Memory, Screen.SPI.route, spiColor),
            ProtocolCard("Digital IO", "Digital Input/Output. Monitor general purpose high and low digital signal levels.", Icons.Default.ToggleOn, Screen.DigitalIO.route, dioColor),
            ProtocolCard("CAN", "Controller Area Network. A robust vehicle bus standard designed to allow microcontrollers and devices to communicate with each other's applications.", Icons.Default.DirectionsCar, Screen.CAN.route, canColor),
            ProtocolCard("UART", "Universal Asynchronous Receiver-Transmitter. A hardware device for asynchronous serial communication in which the data format and transmission speeds are configurable.", Icons.Default.Terminal, Screen.UART.route, uartColor),
            ProtocolCard("Raw Data", "Direct hex dump of incoming bytes from the connected SignalBench hardware.", Icons.Default.DataObject, Screen.RawData.route, rawColor)
        )
    }

    val protocols = remember(isDevModeUnlocked, allProtocols) {
        if (isDevModeUnlocked) allProtocols else allProtocols.filter { it.name != "Raw Data" }
    }

    val pagerState = rememberPagerState(
        initialPage = protocols.size * 1000,
        pageCount = { Int.MAX_VALUE }
    )

    // Handle system back button
    BackHandler {
        showDisconnectDialog = true
    }

    Scaffold(
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FloatingActionButton(
                    onClick = { showFiles = !showFiles },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(bottom = 16.dp)
                ) {
                    Icon(
                        if (showFiles) Icons.Default.Memory else Icons.Default.Folder,
                        contentDescription = if (showFiles) "Protocols" else "Files"
                    )
                }
                FloatingActionButton(
                    onClick = { onNavigate(Screen.Settings.route) },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Icon(Icons.Default.Settings, contentDescription = "Settings")
                }
            }
        },
        floatingActionButtonPosition = FabPosition.End
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding()) // Respect navigation bar
        ) {
            if (showFiles) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Text(
                        text = "Saved Logs",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 16.dp, top = 32.dp, bottom = 16.dp)
                    )
                    if (filesList.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("No saved files found", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        var expandedMenuFile by remember { mutableStateOf<FileInfo?>(null) }
                        LazyColumn(
                            contentPadding = PaddingValues(bottom = 80.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(filesList) { file ->
                                Box {
                                    FileItem(
                                        file = file,
                                        onClick = {
                                            try {
                                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                                    setDataAndType(file.uri, "text/csv")
                                                    flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                                                }
                                                context.startActivity(Intent.createChooser(intent, "Open with"))
                                            } catch (e: Exception) {
                                                // Ignore or show toast
                                            }
                                        },
                                        onLongClick = {
                                            expandedMenuFile = file
                                        }
                                    )
                                    DropdownMenu(
                                        expanded = expandedMenuFile == file,
                                        onDismissRequest = { expandedMenuFile = null }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Share") },
                                            onClick = {
                                                expandedMenuFile = null
                                                try {
                                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                                        type = "text/csv"
                                                        putExtra(Intent.EXTRA_STREAM, file.uri)
                                                        flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                                                    }
                                                    context.startActivity(Intent.createChooser(intent, "Share File"))
                                                } catch (e: Exception) {
                                                    // ignore
                                                }
                                            },
                                            leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Open file location") },
                                            onClick = {
                                                expandedMenuFile = null
                                                try {
                                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                                        setDataAndType(file.uri, "resource/folder")
                                                    }
                                                    if (intent.resolveActivity(context.packageManager) != null) {
                                                        context.startActivity(intent)
                                                    } else {
                                                        val dirUri = if (exportPath != null) {
                                                            val treeUri = Uri.parse(exportPath)
                                                            DocumentsContract.buildDocumentUriUsingTree(
                                                                treeUri,
                                                                DocumentsContract.getTreeDocumentId(treeUri)
                                                            )
                                                        } else {
                                                            Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADocuments%2FSignalBench%2Flogs")
                                                        }
                                                        val fallbackIntent = Intent(Intent.ACTION_VIEW).apply {
                                                            setDataAndType(dirUri, "vnd.android.document/directory")
                                                        }
                                                        context.startActivity(fallbackIntent)
                                                    }
                                                } catch (e: Exception) {
                                                    // ignore
                                                }
                                            },
                                            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    val actualPage = page % protocols.size
                    val protocol = protocols[actualPage]
                    
                    ProtocolPage(
                        protocol = protocol,
                        animationsEnabled = animationsEnabled,
                        onNavigate = { route -> 
                            viewModel.selectProtocol(protocol.name)
                            onNavigate(route)
                        }
                    )
                }
                
                // Home-screen style page indicators at the top
                Row(
                    Modifier
                        .statusBarsPadding()
                        .padding(top = 16.dp)
                        .height(32.dp)
                        .fillMaxWidth()
                        .align(Alignment.TopCenter),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val actualCurrentPage = pagerState.currentPage % protocols.size
                    repeat(protocols.size) { iteration ->
                        val isSelected = actualCurrentPage == iteration
                        val defaultColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
                        val color by if (animationsEnabled) {
                            animateColorAsState(
                                targetValue = if (isSelected) protocols[iteration].color else defaultColor,
                                animationSpec = tween(durationMillis = 300),
                                label = "dotColor"
                            )
                        } else {
                            remember(isSelected) { mutableStateOf(if (isSelected) protocols[iteration].color else defaultColor) }
                        }
                        
                        val width by if (animationsEnabled) {
                            animateDpAsState(
                                targetValue = if (isSelected) 24.dp else 8.dp,
                                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
                                label = "dotWidth"
                            )
                        } else {
                            remember(isSelected) { mutableStateOf(if (isSelected) 24.dp else 8.dp) }
                        }
                        
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .clip(CircleShape)
                                .background(color)
                                .size(width = width, height = 8.dp)
                        )
                    }
                }
                
                // Battery Indicator
                Row(
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(top = 16.dp, end = 16.dp)
                        .align(Alignment.TopEnd),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val actualCurrentPage = pagerState.currentPage % protocols.size
                    val color = protocols[actualCurrentPage].color
                    
                    if (batteryPercent == null) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.BatteryUnknown,
                            contentDescription = "Battery Unknown",
                            tint = color
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "--%",
                            color = color,
                            style = MaterialTheme.typography.labelLarge
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.BatteryFull,
                            contentDescription = "Battery $batteryPercent%",
                            tint = color
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "$batteryPercent%",
                            color = color,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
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
fun ProtocolPage(
    protocol: ProtocolCard,
    animationsEnabled: Boolean,
    onNavigate: (String) -> Unit
) {
    // Bounce animation for the "Swipe Up" arrow
    val infiniteTransition = rememberInfiniteTransition(label = "bounce")
    val idleOffsetY by if (animationsEnabled) {
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = -20f,
            animationSpec = infiniteRepeatable(
                animation = tween(1000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "bounce"
        )
    } else {
        remember { mutableStateOf(0f) }
    }

    var isNavigating by remember { mutableStateOf(false) }
    var dragOffset by remember { mutableStateOf(0f) }
    val animatedDragOffset by animateFloatAsState(
        targetValue = dragOffset,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "dragOffset"
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        protocol.color.copy(alpha = 0.15f),
                        MaterialTheme.colorScheme.background,
                        protocol.color.copy(alpha = 0.05f)
                    )
                )
            )
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { dragOffset = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        // Only allow dragging upwards (negative dragAmount)
                        if (dragAmount < 0 || dragOffset < 0) {
                            dragOffset += dragAmount
                            // Cap the upward drag so it doesn't go offscreen too far before triggering
                            if (dragOffset < -300f && !isNavigating) { 
                                isNavigating = true
                                onNavigate(protocol.route)
                            }
                        }
                    },
                    onDragEnd = {
                        if (!isNavigating) {
                            // Snap back to original position if released early
                            dragOffset = 0f 
                        }
                    },
                    onDragCancel = {
                        dragOffset = 0f
                    }
                )
            }
    ) {
        val isCompactHeight = maxHeight < 500.dp
        
        val iconSize = if (isCompactHeight) 72.dp else 120.dp
        val nameStyle = if (isCompactHeight) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayLarge
        val topSpacer = if (isCompactHeight) 12.dp else 32.dp
        val midSpacer = if (isCompactHeight) 12.dp else 24.dp
        val bottomIndicatorPadding = if (isCompactHeight) 16.dp else 48.dp
        val contentPadding = if (isCompactHeight) 16.dp else 32.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .padding(bottom = if (isCompactHeight) 48.dp else 0.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.weight(1f))
            
            Icon(
                imageVector = protocol.icon,
                contentDescription = null,
                modifier = Modifier.size(iconSize),
                tint = protocol.color
            )
            Spacer(modifier = Modifier.height(topSpacer))
            Text(
                text = protocol.name,
                style = nameStyle,
                fontWeight = FontWeight.Bold,
                color = protocol.color
            )
            
            Spacer(modifier = Modifier.height(midSpacer))
            
            Box(
                modifier = Modifier.height(if (isCompactHeight) 80.dp else 120.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                Text(
                    text = protocol.description,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            
            Spacer(modifier = Modifier.weight(1f))
        }

        // Swipe up indicator
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = bottomIndicatorPadding)
        ) {
            Column(
                modifier = Modifier
                    .clickable { 
                        if (!isNavigating) {
                            isNavigating = true
                            onNavigate(protocol.route) 
                        }
                    } // fallback tap
                    .graphicsLayer { 
                        translationY = if (dragOffset < 0) animatedDragOffset else idleOffsetY 
                    },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardDoubleArrowUp,
                    contentDescription = "Swipe up to open",
                    tint = protocol.color,
                    modifier = Modifier.size(36.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "SWIPE UP TO START",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = protocol.color,
                    letterSpacing = 2.sp
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileItem(file: FileInfo, onClick: () -> Unit, onLongClick: () -> Unit) {
    val dateFormat = SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault())
    val formattedDate = dateFormat.format(Date(file.lastModified))
    
    // Attempt to extract protocol from standard format "SignalBench_{protocol}_{timestamp}.csv"
    val protocolMatch = Regex("SignalBench_([^_]+)_").find(file.name)
    val protocol = protocolMatch?.groupValues?.get(1)?.replace("_", " ") ?: "CSV Data"

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = protocol,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = formattedDate,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                text = "${file.size / 1024} KB",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
