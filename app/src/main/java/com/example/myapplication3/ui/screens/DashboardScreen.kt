package com.example.myapplication3.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication3.ui.MainViewModel
import com.example.myapplication3.ui.navigation.Screen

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
    var showDisconnectDialog by remember { mutableStateOf(false) }

    val protocols = listOf(
        ProtocolCard("I2C", "Inter-Integrated Circuit. A synchronous, multi-master, multi-slave, packet switched, single-ended, serial communication bus.", Icons.Default.SettingsInputComponent, Screen.I2C.route, MaterialTheme.colorScheme.primary),
        ProtocolCard("SPI", "Serial Peripheral Interface. A synchronous serial communication interface specification used for short-distance communication, primarily in embedded systems.", Icons.Default.Memory, Screen.SPI.route, MaterialTheme.colorScheme.secondary),
        ProtocolCard("Digital IO", "Digital Input/Output. Monitor general purpose high and low digital signal levels.", Icons.Default.ToggleOn, Screen.DigitalIO.route, MaterialTheme.colorScheme.tertiary),
        ProtocolCard("CAN", "Controller Area Network. A robust vehicle bus standard designed to allow microcontrollers and devices to communicate with each other's applications.", Icons.Default.DirectionsCar, Screen.CAN.route, MaterialTheme.colorScheme.error),
        ProtocolCard("UART", "Universal Asynchronous Receiver-Transmitter. A hardware device for asynchronous serial communication in which the data format and transmission speeds are configurable.", Icons.Default.Terminal, Screen.UART.route, MaterialTheme.colorScheme.primary),
        ProtocolCard("Raw Data", "Direct hex dump of incoming bytes from the connected SignalBench hardware.", Icons.Default.DataObject, Screen.RawData.route, MaterialTheme.colorScheme.outline)
    )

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
            FloatingActionButton(
                onClick = { onNavigate(Screen.Settings.route) },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            ) {
                Icon(Icons.Default.Settings, contentDescription = "Settings")
            }
        },
        floatingActionButtonPosition = FabPosition.End
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding()) // Respect navigation bar
        ) {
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
                    val color = if (actualCurrentPage == iteration) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
                    val width = if (actualCurrentPage == iteration) 24.dp else 8.dp
                    
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .clip(CircleShape)
                            .background(color)
                            .size(width = width, height = 8.dp)
                    )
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

    Box(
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = protocol.icon,
                contentDescription = null,
                modifier = Modifier.size(120.dp),
                tint = protocol.color
            )
            Spacer(modifier = Modifier.height(32.dp))
            Text(
                text = protocol.name,
                style = MaterialTheme.typography.displayLarge,
                fontWeight = FontWeight.Bold,
                color = protocol.color
            )
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = protocol.description,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }

        // Swipe up indicator
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 48.dp)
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
