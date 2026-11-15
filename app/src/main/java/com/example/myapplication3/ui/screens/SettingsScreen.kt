package com.example.myapplication3.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication3.data.datastore.AppTheme
import com.example.myapplication3.data.datastore.TranslationMode
import com.example.myapplication3.ui.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: MainViewModel, onBack: () -> Unit, onNavigateToHelp: () -> Unit) {
    val currentTheme by viewModel.themeState.collectAsStateWithLifecycle()
    val animationsEnabled by viewModel.animationsEnabled.collectAsStateWithLifecycle()
    val adaptiveAnimationsEnabled by viewModel.adaptiveAnimationsEnabled.collectAsStateWithLifecycle()
    val isDevModeUnlocked by viewModel.isDevModeUnlocked.collectAsStateWithLifecycle()
    val isMockModeEnabled by viewModel.isMockModeEnabled.collectAsStateWithLifecycle()
    val isBleBypassEnabled by viewModel.isBleBypassEnabled.collectAsStateWithLifecycle()
    val isPreambleModeEnabled by viewModel.isPreambleModeEnabled.collectAsStateWithLifecycle()
    val preambleEncoding by viewModel.preambleEncoding.collectAsStateWithLifecycle()
    
    val exportPath by viewModel.exportPath.collectAsStateWithLifecycle()
    val filenameFormat by viewModel.filenameFormat.collectAsStateWithLifecycle()
    
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    
    var showThemeDialog by remember { mutableStateOf(false) }
    var tempFilename by remember { mutableStateOf(filenameFormat) }
    var showEncodingMenu by remember { mutableStateOf(false) }

    val dirLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val takeFlags: Int = (Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            context.contentResolver.takePersistableUriPermission(uri, takeFlags)
            viewModel.setExportPath(uri.toString())
        }
    }

    LaunchedEffect(filenameFormat) {
        tempFilename = filenameFormat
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
                title = { Text("Settings") },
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
            // Appearance Section
            SettingsSection(title = "Appearance", icon = Icons.Default.Palette) {
                ListItem(
                    headlineContent = { Text("App Theme") },
                    supportingContent = { Text(currentTheme.name.lowercase().replaceFirstChar { it.uppercase() }) },
                    trailingContent = {
                        TextButton(onClick = { showThemeDialog = true }) {
                            Text("Change")
                        }
                    }
                )
                ListItem(
                    headlineContent = { Text("Enable Animations") },
                    supportingContent = { Text("Toggle UI animations across the app.") },
                    trailingContent = {
                        Switch(
                            checked = animationsEnabled,
                            onCheckedChange = { viewModel.setAnimationsEnabled(it) }
                        )
                    }
                )
                if (animationsEnabled) {
                    ListItem(
                        headlineContent = { Text("Adaptive Animation") },
                        supportingContent = { Text("Automatically speed up pop-in animations when data is received quickly.") },
                        trailingContent = {
                            Switch(
                                checked = adaptiveAnimationsEnabled,
                                onCheckedChange = { viewModel.setAdaptiveAnimationsEnabled(it) }
                            )
                        },
                        modifier = Modifier.padding(start = 16.dp)
                    )
                }
            }

            // Logging & Export Section
            SettingsSection(title = "Logging & Export", icon = Icons.Default.Save) {
                ListItem(
                    headlineContent = { Text("Export Location") },
                    supportingContent = { 
                        val displayPath = if (exportPath == null) {
                            "Internal/Documents/SignalBench/logs"
                        } else {
                            Uri.parse(exportPath!!).path?.substringAfterLast(":") ?: "Custom Folder"
                        }
                        Text(displayPath)
                    },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (exportPath != null) {
                                IconButton(onClick = { viewModel.setExportPath(null) }) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Reset to Default")
                                }
                            }
                            TextButton(onClick = { dirLauncher.launch(null) }) {
                                Text("Select")
                            }
                        }
                    }
                )
                
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Text("Filename Format", style = MaterialTheme.typography.labelMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedTextField(
                        value = tempFilename,
                        onValueChange = { tempFilename = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("e.g. SignalBench_{protocol}_{timestamp}") },
                        trailingIcon = {
                            if (tempFilename != filenameFormat) {
                                IconButton(onClick = { viewModel.setFilenameFormat(tempFilename) }) {
                                    Icon(Icons.Default.Check, contentDescription = "Save Filename", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Available placeholders: {protocol}, {timestamp}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )
                }
            }

            // Developer Mode Section (Hidden)
            if (isDevModeUnlocked) {
                SettingsSection(title = "Developer Mode", icon = Icons.Default.BugReport) {
                    ListItem(
                        headlineContent = { Text("Mock Data Simulation") },
                        supportingContent = { Text("Generate synthetic TLV traffic for testing.") },
                        trailingContent = {
                            Switch(
                                checked = isMockModeEnabled,
                                onCheckedChange = { viewModel.setMockMode(it) }
                            )
                        }
                    )
                    
                    if (isMockModeEnabled) {
                        ListItem(
                            headlineContent = { Text("Preamble Mode") },
                            supportingContent = { Text("Recite the US Preamble via TLV.") },
                            trailingContent = {
                                Switch(
                                    checked = isPreambleModeEnabled,
                                    onCheckedChange = { viewModel.setPreambleMode(it) }
                                )
                            }
                        )

                        if (isPreambleModeEnabled) {
                            ListItem(
                                headlineContent = { Text("Preamble Encoding") },
                                trailingContent = {
                                    Box {
                                        TextButton(onClick = { showEncodingMenu = true }) {
                                            Text(preambleEncoding.name)
                                        }
                                        DropdownMenu(
                                            expanded = showEncodingMenu,
                                            onDismissRequest = { showEncodingMenu = false }
                                        ) {
                                            listOf(TranslationMode.ASCII, TranslationMode.MODBUS).forEach { mode ->
                                                DropdownMenuItem(
                                                    text = { Text(mode.name) },
                                                    onClick = {
                                                        viewModel.setPreambleEncoding(mode)
                                                        showEncodingMenu = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    }

                    ListItem(
                        headlineContent = { Text("BLE Connection Bypass") },
                        supportingContent = { Text("Enter dashboards without physical hardware.") },
                        trailingContent = {
                            Switch(
                                checked = isBleBypassEnabled,
                                onCheckedChange = { viewModel.setBleBypass(it) }
                            )
                        }
                    )
                    
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    
                    var manualBytes by remember { mutableStateOf("") }
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text("Manual Byte Sender (Hex)", style = MaterialTheme.typography.labelMedium)
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = manualBytes,
                                onValueChange = { manualBytes = it },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("e.g. 12 or 42FF") },
                                singleLine = true
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = { 
                                    viewModel.sendRawBytes(manualBytes) 
                                    manualBytes = ""
                                },
                                enabled = manualBytes.isNotEmpty()
                            ) {
                                Text("Send")
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "Send arbitrary hex bytes directly to the connected ESP32's RX characteristic.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.Gray
                        )
                    }
                }
            }

            // About Section
            SettingsSection(title = "About", icon = Icons.Default.Info) {
                Text(
                    text = "SignalBench is a powerful and easy to use Protocol Sniffer designed for embedded systems engineers. It allows real-time monitoring and decoding of common communication protocols directly on your mobile device.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(text = "Version: 0.3.0", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }

            // Help & Troubleshooting
            SettingsSection(title = "Help & Troubleshooting", icon = Icons.AutoMirrored.Filled.HelpOutline) {
                ListItem(
                    headlineContent = { Text("View Help & FAQs") },
                    supportingContent = { Text("Find answers to common questions and issues.") },
                    modifier = Modifier.clickable { onNavigateToHelp() },
                    trailingContent = {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Open Help")
                    }
                )
            }
        }
    }

    if (showThemeDialog) {
        ThemeSelectionDialog(
            currentTheme = currentTheme,
            onDismiss = { showThemeDialog = false },
            onSelect = {
                viewModel.setTheme(it)
                showThemeDialog = false
            }
        )
    }
}

@Composable
fun SettingsSection(
    title: String,
    icon: ImageVector,
    tint: Color = MaterialTheme.colorScheme.primary,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = tint)
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                content()
            }
        }
    }
}

@Composable
fun ThemeSelectionDialog(currentTheme: AppTheme, onDismiss: () -> Unit, onSelect: (AppTheme) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select Theme") },
        text = {
            Column {
                AppTheme.entries.forEach { theme ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(theme) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = theme == currentTheme, onClick = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = theme.name.lowercase().replaceFirstChar { it.uppercase() })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
