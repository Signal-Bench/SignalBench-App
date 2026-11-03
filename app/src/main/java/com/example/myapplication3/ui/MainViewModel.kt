package com.example.myapplication3.ui

import android.app.Application
import android.bluetooth.BluetoothProfile
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication3.data.ble.BenchControlProtocol
import com.example.myapplication3.data.ble.BenchController
import com.example.myapplication3.data.ble.BleManager
import com.example.myapplication3.data.ble.CommandResult
import com.example.myapplication3.data.ble.MockBleEngine
import com.example.myapplication3.data.datastore.AppPreferences
import com.example.myapplication3.data.datastore.AppTheme
import com.example.myapplication3.data.datastore.TranslationMode
import com.example.myapplication3.data.model.BleDevice
import com.example.myapplication3.data.model.ProtocolData
import com.example.myapplication3.data.tlv.SbFrameDecoder
import com.example.myapplication3.data.tlv.StatusPacketDecoder
import com.example.myapplication3.data.tlv.TlvDecoder
import com.example.myapplication3.data.tlv.TlvPacket
import com.example.myapplication3.service.BackgroundBleService
import com.example.myapplication3.util.toAsciiString
import com.example.myapplication3.util.toHexString
import com.example.myapplication3.util.translateModbus
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlin.random.Random

data class FileInfo(
    val name: String,
    val lastModified: Long,
    val size: Long,
    val uri: Uri
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val bleManager = BleManager.getInstance(application)
    val appPreferences = AppPreferences(application)

    val themeState: StateFlow<AppTheme> = appPreferences.themeFlow.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        AppTheme.SYSTEM
    )

    val isDevModeUnlocked: StateFlow<Boolean> = appPreferences.isDevModeUnlocked.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        false
    )

    val isMockModeEnabled: StateFlow<Boolean> = appPreferences.isMockModeEnabled.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        false
    )

    val isBleBypassEnabled: StateFlow<Boolean> = appPreferences.isBleBypassEnabled.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        false
    )

    val isPreambleModeEnabled: StateFlow<Boolean> = appPreferences.isPreambleModeEnabled.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        false
    )

    val preambleEncoding: StateFlow<TranslationMode> = appPreferences.preambleEncoding.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        TranslationMode.ASCII
    )

    val runInBackground: StateFlow<Boolean> = appPreferences.runInBackground.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        false
    )

    val exportPath: StateFlow<String?> = appPreferences.exportPath.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        null
    )

    val filenameFormat: StateFlow<String> = appPreferences.filenameFormat.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        "SignalBench_{protocol}_{timestamp}"
    )

    val animationsEnabled: StateFlow<Boolean> = appPreferences.animationsEnabled.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        true
    )

    val scannedDevices: StateFlow<List<BleDevice>> = bleManager.scannedDevices
    val isScanning: StateFlow<Boolean> = bleManager.isScanning
    val connectionState: StateFlow<Int> = bleManager.connectionState
    
    private val _navigationEvents = MutableSharedFlow<String>()
    val navigationEvents: SharedFlow<String> = _navigationEvents.asSharedFlow()

    private val _protocolEvents = MutableSharedFlow<ProtocolData>()
    val protocolEvents: SharedFlow<ProtocolData> = _protocolEvents

    private val _i2cTraffic = MutableStateFlow<List<ProtocolData.I2C>>(emptyList())
    val i2cTraffic: StateFlow<List<ProtocolData.I2C>> = _i2cTraffic

    private val _spiTraffic = MutableStateFlow<List<ProtocolData.SPI>>(emptyList())
    val spiTraffic: StateFlow<List<ProtocolData.SPI>> = _spiTraffic

    private val _digitalIoTraffic = MutableStateFlow<List<ProtocolData.DigitalIO>>(emptyList())
    val digitalIoTraffic: StateFlow<List<ProtocolData.DigitalIO>> = _digitalIoTraffic

    private val _canTraffic = MutableStateFlow<List<ProtocolData.CAN>>(emptyList())
    val canTraffic: StateFlow<List<ProtocolData.CAN>> = _canTraffic

    private val _uartTraffic = MutableStateFlow<List<ProtocolData.UART>>(emptyList())
    val uartTraffic: StateFlow<List<ProtocolData.UART>> = _uartTraffic

    private val _rawTraffic = MutableStateFlow<List<ProtocolData.Raw>>(emptyList())
    val rawTraffic: StateFlow<List<ProtocolData.Raw>> = _rawTraffic

    // Latest fuel-gauge report from the SignalBench board (SB frame, TLV 0xB0), null until one arrives.
    private val _batteryStatus = MutableStateFlow<ProtocolData.Battery?>(null)
    val batteryStatus: StateFlow<ProtocolData.Battery?> = _batteryStatus

    // ---- Board status + BLE control channel (docs/BLE_CONTROL_APP_GUIDE.md) ----

    // From the 3-byte prefix on every data packet. null = unknown (no packet yet, or gauge unavailable).
    private val _batteryPercent = MutableStateFlow<Int?>(null)
    val batteryPercent: StateFlow<Int?> = _batteryPercent

    // Human-readable names of the error bits currently set; empty list = no errors.
    private val _fpgaErrors = MutableStateFlow<List<String>>(emptyList())
    val fpgaErrors: StateFlow<List<String>> = _fpgaErrors
    private val _mcuErrors = MutableStateFlow<List<String>>(emptyList())
    val mcuErrors: StateFlow<List<String>> = _mcuErrors

    // True when the connected board's firmware accepts commands (has the Reply characteristic).
    val hasControlChannel: StateFlow<Boolean> = bleManager.hasControlChannel

    // Commands to the board. The wrapper functions below are the easy way in; call this directly
    // when you need the typed result (see CommandResult).
    val benchController = BenchController(
        send = { bleManager.sendCommand(it) },
        replies = bleManager.controlReplies,
        channelAvailable = { bleManager.hasControlChannel.value }
    )

    // GET_INFO result (capability bits say which controls to show). Fetched automatically on connect.
    private val _deviceInfo = MutableStateFlow<BenchControlProtocol.DeviceInfo?>(null)
    val deviceInfo: StateFlow<BenchControlProtocol.DeviceInfo?> = _deviceInfo

    // Last GET_STATUS result, set by refreshBoardStatus().
    private val _boardStatus = MutableStateFlow<BenchControlProtocol.BoardStatus?>(null)
    val boardStatus: StateFlow<BenchControlProtocol.BoardStatus?> = _boardStatus

    // Outcome of the last command, for a snackbar/toast. Call clearCommandMessage() once shown.
    private val _lastCommandMessage = MutableStateFlow<String?>(null)
    val lastCommandMessage: StateFlow<String?> = _lastCommandMessage

    private var rawEntryIndex = 0
    private var bleAccumulator = byteArrayOf()

    private val _isRecording = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val isRecording: StateFlow<Map<String, Boolean>> = _isRecording

    private val recordingBuffers = mutableMapOf<String, MutableList<ProtocolData>>()
    private val _exportStatus = MutableSharedFlow<String>() 
    val exportStatus: SharedFlow<String> = _exportStatus

    private val _i2cSclStates = MutableStateFlow<List<Boolean>>(List(200) { true })
    val i2cSclStates: StateFlow<List<Boolean>> = _i2cSclStates
    private val _i2cSdaStates = MutableStateFlow<List<Boolean>>(List(200) { true })
    val i2cSdaStates: StateFlow<List<Boolean>> = _i2cSdaStates

    private val _spiClkStates = MutableStateFlow<List<Boolean>>(List(200) { false })
    val spiClkStates: StateFlow<List<Boolean>> = _spiClkStates
    private val _spiMosiStates = MutableStateFlow<List<Boolean>>(List(200) { false })
    val spiMosiStates: StateFlow<List<Boolean>> = _spiMosiStates
    private val _spiMisoStates = MutableStateFlow<List<Boolean>>(List(200) { false })
    val spiMisoStates: StateFlow<List<Boolean>> = _spiMisoStates

    private val _dioStates = MutableStateFlow<Map<Int, List<Boolean>>>(emptyMap())
    val dioStates: StateFlow<Map<Int, List<Boolean>>> = _dioStates

    private var mockJob: Job? = null

    init {
        viewModelScope.launch {
            val lastAddress = appPreferences.lastDeviceAddress.first()
            if (lastAddress != null) {
                Log.d("MainViewModel", "Auto-connecting to $lastAddress")
                bleManager.connect(lastAddress)
            }
        }

        bleManager.connectionState
            .drop(1)
            .onEach { state ->
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        _navigationEvents.emit("dashboard")
                        updateBackgroundService()
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        clearAllTraffic()
                        _navigationEvents.emit("scanner")
                        updateBackgroundService()
                    }
                }
            }
            .launchIn(viewModelScope)

        bleManager.receivedData
            .onEach { processRawData(it) }
            .launchIn(viewModelScope)

        // Control channel: read capabilities as soon as a board with the Reply characteristic connects.
        // The board drops back to "no protocol" (FF) on every connection, so re-send the last
        // protocol it accepted; commands are serialized, so this runs after GET_INFO.
        bleManager.hasControlChannel
            .onEach { available ->
                if (available) {
                    refreshBoardInfo()
                    lastBoardMode?.let { setBoardMode(it) }
                }
            }
            .launchIn(viewModelScope)

        // Forget the previous board's status on disconnect.
        bleManager.connectionState
            .filter { it == BluetoothProfile.STATE_DISCONNECTED }
            .onEach {
                _batteryPercent.value = null
                _fpgaErrors.value = emptyList()
                _mcuErrors.value = emptyList()
                _deviceInfo.value = null
                _boardStatus.value = null
                _lastCommandMessage.value = null
            }
            .launchIn(viewModelScope)

        combine(isMockModeEnabled, isPreambleModeEnabled, preambleEncoding) { mock, preamble, encoding ->
            Triple(mock, preamble, encoding)
        }.onEach { (mock, preamble, encoding) ->
            if (mock) startMockTraffic(preamble, encoding) else stopMockTraffic()
        }.launchIn(viewModelScope)

        runInBackground.onEach {
            updateBackgroundService()
        }.launchIn(viewModelScope)
    }

    private fun updateBackgroundService() {
        val intent = Intent(getApplication(), BackgroundBleService::class.java)
        val isConnected = bleManager.connectionState.value == BluetoothProfile.STATE_CONNECTED
        
        if (runInBackground.value && isConnected) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                getApplication<Application>().startForegroundService(intent)
            } else {
                getApplication<Application>().startService(intent)
            }
        } else {
            getApplication<Application>().stopService(intent)
        }
    }

    private fun startMockTraffic(preambleMode: Boolean = false, encoding: TranslationMode = TranslationMode.ASCII) {
        mockJob?.cancel()
        mockJob = viewModelScope.launch {
            MockBleEngine.generateMockTraffic(preambleMode, encoding).collect { processRawData(it, fromBoard = false) }
        }
    }

    private fun stopMockTraffic() {
        mockJob?.cancel()
        mockJob = null
    }

    // fromBoard = false for mock traffic, which must never reach StatusPacketDecoder (random mock
    // bytes can pass its checks and would show a fake battery % / error banner).
    private suspend fun processRawData(data: ByteArray, fromBoard: Boolean = true) {
        val rawEntry = ProtocolData.Raw(data, ++rawEntryIndex)
        _rawTraffic.update { (listOf(rawEntry) + it).take(500) }
        
        checkTriggerAndRecord("Raw Data", rawEntry)

        // Current firmware: [battery %][FPGA errors][MCU errors][protocol][length] + payload, one packet
        // per notification. Decoded strictly; anything that doesn't fit falls through to the older
        // SB-frame path below, and other board data is dropped (bare TLVs are mock traffic only).
        val statusPacket = if (fromBoard) StatusPacketDecoder.decode(data) else null
        if (statusPacket != null) {
            _batteryPercent.value = statusPacket.batteryPercent
            _fpgaErrors.value = statusPacket.fpgaErrors
            _mcuErrors.value = statusPacket.mcuErrors
            // Same TLVs as inside SB frames, so they go through the same mapping as the SB branch.
            val frame = StatusPacketDecoder.toSbFrame(data) ?: return
            frame.items.forEach { handleProtocolData(it) }
            frame.otherTlvs.forEach { tlv ->
                handleProtocolData(TlvDecoder.parseProtocolData(TlvPacket(tlv.type, tlv.value.size, tlv.value)))
            }
            return
        }

        // SignalBench firmware sends exactly one complete SB frame ("SB" header + TLVs) per
        // notification, so it is decoded per notification with no accumulator.
        if (SbFrameDecoder.isSbFrame(data)) {
            val frame = SbFrameDecoder.decode(data) ?: return // corrupt/truncated: drop whole frame
            frame.items.forEach { handleProtocolData(it) }
            // Transports this decoder doesn't model (I2C/SPI/DIO) keep the existing TLV mapping.
            frame.otherTlvs.forEach { tlv ->
                handleProtocolData(TlvDecoder.parseProtocolData(TlvPacket(tlv.type, tlv.value.size, tlv.value)))
            }
            return
        }

        if (fromBoard) {
            // Live board data must parse as StatusPacket or SbFrame; drop unrecognized packets.
            return
        }

        // Bare TLV stream (mock mode): accumulate to handle fragmentation
        bleAccumulator += data
        val (packets, remainder) = TlvDecoder.decodeWithRemainder(bleAccumulator)
        bleAccumulator = remainder

        packets.forEach { packet ->
            handleProtocolData(TlvDecoder.parseProtocolData(packet))
        }
    }

    private suspend fun handleProtocolData(protocolData: ProtocolData) {
        val protocolName = getProtocolName(protocolData)

        _protocolEvents.emit(protocolData)
        updateTraffic(protocolData)
        updateLogicGraphs(protocolData)
        checkTriggerAndRecord(protocolName, protocolData)
    }

    private fun getProtocolName(data: ProtocolData): String = when(data) {
        is ProtocolData.I2C -> "I2C"
        is ProtocolData.SPI -> "SPI"
        is ProtocolData.DigitalIO -> "Digital IO"
        is ProtocolData.CAN -> "CAN"
        is ProtocolData.UART -> "UART"
        is ProtocolData.Raw -> "Raw Data"
        is ProtocolData.Battery -> "Battery"
        else -> "Unknown"
    }

    private fun updateTraffic(data: ProtocolData) {
        when (data) {
            is ProtocolData.I2C -> _i2cTraffic.update { (listOf(data) + it).take(200) }
            is ProtocolData.SPI -> _spiTraffic.update { (listOf(data) + it).take(200) }
            is ProtocolData.DigitalIO -> _digitalIoTraffic.update { (listOf(data) + it).take(200) }
            is ProtocolData.CAN -> _canTraffic.update { (listOf(data) + it).take(200) }
            is ProtocolData.UART -> _uartTraffic.update { (listOf(data) + it).take(200) }
            is ProtocolData.Battery -> _batteryStatus.value = data
            else -> {}
        }
    }

    private suspend fun checkTriggerAndRecord(protocol: String, data: ProtocolData) {
        val pattern = appPreferences.getTriggerPattern(protocol).first()
        val isManual = _isRecording.value[protocol] ?: false
        
        if (!isManual && pattern.isNotEmpty()) {
            val hexData = when(data) {
                is ProtocolData.I2C -> data.data.toHexString()
                is ProtocolData.SPI -> data.mosi.toHexString()
                is ProtocolData.CAN -> data.data.toHexString()
                is ProtocolData.UART -> data.data.toHexString()
                is ProtocolData.Raw -> data.data.toHexString()
                else -> ""
            }
            if (hexData.contains(pattern, ignoreCase = true)) {
                toggleRecording(protocol, true)
            }
        }

        if (_isRecording.value[protocol] == true) {
            val buffer = recordingBuffers.getOrPut(protocol) { mutableListOf<ProtocolData>() }
            buffer.add(data)
        }
    }

    fun toggleRecording(protocol: String, start: Boolean) {
        val wasRecording = _isRecording.value[protocol] ?: false
        _isRecording.update { it + (protocol to start) }
        
        if (start) {
            recordingBuffers[protocol] = mutableListOf<ProtocolData>()
        } else if (wasRecording) {
            viewModelScope.launch { exportData(protocol) }
        }
    }

    suspend fun exportData(protocol: String) {
        val buffer = recordingBuffers[protocol] ?: return
        if (buffer.isEmpty()) return

        val translationMode = appPreferences.getTranslationMode(protocol).first()
        val now = Date()
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
        val fileTimestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(now)
        
        val content = StringBuilder()
        
        if (protocol == "Digital IO") {
            val dioBuffer = buffer.filterIsInstance<ProtocolData.DigitalIO>()
            val allPins = dioBuffer.map { it.pin }.distinct().sorted()
            content.append("Timestamp,Protocol")
            allPins.forEach { pin -> content.append(",Pin $pin") }
            content.append("\n")
            
            val grouped = dioBuffer.groupBy { dateFormat.format(Date(it.timestamp)) }
            val currentState = mutableMapOf<Int, Boolean>()
            
            grouped.forEach { (time, entries) ->
                entries.forEach { currentState[it.pin] = it.state }
                content.append("$time,$protocol")
                allPins.forEach { pin ->
                    val stateStr = currentState[pin]?.let { if (it) "High" else "Low" } ?: ""
                    content.append(",$stateStr")
                }
                content.append("\n")
            }
        } else {
            when (protocol) {
                "UART" -> content.append("Timestamp,Protocol,Direction,Data,TranslationMode,TranslatedData\n")
                "CAN" -> content.append("Timestamp,Protocol,ID,DLC,Data,TranslationMode,TranslatedData\n")
                "I2C" -> content.append("Timestamp,Protocol,Address,Operation,Data,TranslationMode,TranslatedData\n")
                "SPI" -> content.append("Timestamp,Protocol,MOSI,MISO,TranslationMode,TranslatedData\n")
                else -> content.append("Timestamp,Protocol,Details,TranslationMode,TranslatedData\n")
            }
            
            buffer.forEach { data ->
                val time = dateFormat.format(Date(data.timestamp))
                content.append("$time,$protocol,")
                when(data) {
                    is ProtocolData.I2C -> {
                        val addrStr = if (data.address < 0) "--" else "0x%02X".format(data.address)
                        content.append("$addrStr,${data.operation},\"${data.data.toHexString()}\"")
                    }
                    is ProtocolData.SPI -> {
                        content.append("\"${data.mosi.toHexString()}\",\"${data.miso.toHexString()}\"")
                    }
                    is ProtocolData.UART -> {
                        content.append("${data.direction},\"${data.data.toHexString()}\"")
                    }
                    is ProtocolData.CAN -> {
                        content.append("0x%X,${data.dlc},\"${data.data.toHexString()}\"".format(data.id))
                    }
                    is ProtocolData.Raw -> {
                        content.append("\"${data.data.toHexString()}\"")
                    }
                    else -> content.append("\"$data\"")
                }

                if (translationMode != TranslationMode.NORMAL) {
                    val rawData = when(data) {
                        is ProtocolData.I2C -> data.data
                        is ProtocolData.SPI -> data.mosi
                        is ProtocolData.CAN -> data.data
                        is ProtocolData.UART -> data.data
                        is ProtocolData.Raw -> data.data
                        else -> byteArrayOf()
                    }
                    if (rawData.isNotEmpty()) {
                        val translated = if (translationMode == TranslationMode.ASCII) {
                            rawData.toAsciiString()
                        } else {
                            translateModbus(rawData)
                        }
                        content.append(",$translationMode,\"$translated\"")
                    } else {
                        content.append(",,")
                    }
                } else {
                    content.append(",,")
                }
                content.append("\n")
            }
        }

        val fileName = filenameFormat.value
            .replace("{protocol}", protocol.replace(" ", "_"))
            .replace("{timestamp}", fileTimestamp) + ".csv"

        saveToFile(fileName, content.toString())
        recordingBuffers[protocol] = mutableListOf<ProtocolData>()
    }

    private fun saveToFile(fileName: String, content: String) {
        val path = exportPath.value
        viewModelScope.launch {
            try {
                if (path == null) {
                    val baseDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                    val logsDir = File(baseDir, "SignalBench/logs")
                    if (!logsDir.exists()) logsDir.mkdirs()
                    val file = File(logsDir, fileName)
                    file.writeText(content)
                    _exportStatus.emit("Saved to Documents/SignalBench/logs/: $fileName")
                } else {
                    val directoryUri = Uri.parse(path)
                    val dir = DocumentFile.fromTreeUri(getApplication(), directoryUri)
                    val file = dir?.createFile("text/plain", fileName)
                    if (file != null) {
                        getApplication<Application>().contentResolver.openOutputStream(file.uri)?.use { 
                            it.write(content.toByteArray())
                        }
                        _exportStatus.emit("Saved to: $fileName")
                    } else {
                        _exportStatus.emit("Failed to create file in custom folder.")
                    }
                }
            } catch (e: Exception) {
                _exportStatus.emit("Error saving file: ${e.message}")
            }
        }
    }

    fun setExportPath(path: String?) {
        viewModelScope.launch { appPreferences.setExportPath(path) }
    }

    fun setFilenameFormat(format: String) {
        viewModelScope.launch { appPreferences.setFilenameFormat(format) }
    }

    fun getTranslationMode(protocol: String) = appPreferences.getTranslationMode(protocol)
    fun getTriggerPattern(protocol: String) = appPreferences.getTriggerPattern(protocol)

    fun getSavedFiles(): List<FileInfo> {
        val path = exportPath.value
        val filesList = mutableListOf<FileInfo>()
        
        try {
            if (path == null) {
                val baseDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                val logsDir = File(baseDir, "SignalBench/logs")
                if (logsDir.exists() && logsDir.isDirectory) {
                    logsDir.listFiles()?.forEach { file ->
                        if (file.isFile && file.name.endsWith(".csv")) {
                            filesList.add(
                                FileInfo(
                                    name = file.name,
                                    lastModified = file.lastModified(),
                                    size = file.length(),
                                    uri = FileProvider.getUriForFile(
                                        getApplication(),
                                        "${getApplication<Application>().packageName}.fileprovider",
                                        file
                                    )
                                )
                            )
                        }
                    }
                }
            } else {
                val directoryUri = Uri.parse(path)
                val dir = DocumentFile.fromTreeUri(getApplication(), directoryUri)
                dir?.listFiles()?.forEach { file ->
                    if (file.isFile && file.name?.endsWith(".csv") == true) {
                        filesList.add(
                            FileInfo(
                                name = file.name ?: "Unknown",
                                lastModified = file.lastModified(),
                                size = file.length(),
                                uri = file.uri
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("MainViewModel", "Error fetching files: ${e.message}")
        }
        
        return filesList.sortedByDescending { it.lastModified }
    }

    fun setTranslationMode(protocol: String, mode: TranslationMode) {
        viewModelScope.launch { appPreferences.setTranslationMode(protocol, mode) }
    }

    fun setTriggerPattern(protocol: String, pattern: String) {
        viewModelScope.launch { appPreferences.setTriggerPattern(protocol, pattern) }
    }

    private fun updateLogicGraphs(data: ProtocolData) {
        when (data) {
            is ProtocolData.I2C -> {
                val transitions = List(8) { Random.nextBoolean() }
                _i2cSclStates.update { (it + transitions).takeLast(200) }
                _i2cSdaStates.update { (it + data.data.flatMap { byte -> 
                    (7 downTo 0).map { bit -> ((byte.toInt() shr bit) and 1) != 0 }
                }).takeLast(200) }
            }
            is ProtocolData.SPI -> {
                _spiClkStates.update { (it + List(16) { Random.nextBoolean() }).takeLast(200) }
                _spiMosiStates.update { (it + data.mosi.flatMap { byte ->
                    (7 downTo 0).map { bit -> ((byte.toInt() shr bit) and 1) != 0 }
                }).takeLast(200) }
                _spiMisoStates.update { (it + data.miso.flatMap { byte ->
                    (7 downTo 0).map { bit -> ((byte.toInt() shr bit) and 1) != 0 }
                }).takeLast(200) }
            }
            is ProtocolData.DigitalIO -> {
                _dioStates.update { current ->
                    // Initialize pins if not present
                    val updated = current.toMutableMap()
                    if (!updated.containsKey(data.pin)) {
                        updated[data.pin] = List(200) { false }
                    }
                    val history = updated[data.pin]!!
                    updated[data.pin] = (history + data.state).takeLast(200)
                    updated
                }
            }
            else -> {}
        }
    }

    fun startScan() = bleManager.startScan()
    fun stopScan() = bleManager.stopScan()
    
    fun connect(device: BleDevice) {
        clearAllTraffic()
        viewModelScope.launch {
            appPreferences.setLastDeviceAddress(device.address)
        }
        bleManager.connect(device.address)
    }
    
    fun disconnect() {
        bleManager.disconnect()
    }

    fun clearAllTraffic() {
        _i2cTraffic.value = emptyList()
        _spiTraffic.value = emptyList()
        _digitalIoTraffic.value = emptyList()
        _canTraffic.value = emptyList()
        _uartTraffic.value = emptyList()
        _rawTraffic.value = emptyList()
        _dioStates.value = emptyMap()

        _i2cSclStates.value = List(200) { true }
        _i2cSdaStates.value = List(200) { true }
        _spiClkStates.value = List(200) { false }
        _spiMosiStates.value = List(200) { false }
        _spiMisoStates.value = List(200) { false }

        rawEntryIndex = 0
    }

    fun selectProtocol(protocolName: String) {
        val mode = when (protocolName) {
            "I2C" -> 0x00
            "SPI" -> 0x01
            "Digital IO" -> 0x02
            "CAN" -> 0x03
            "UART" -> 0x04
            else -> null
        }
        if (mode != null) {
            setBoardMode(mode)
        } else {
            Log.e("MainViewModel", "Unknown protocol name: $protocolName")
        }
    }

    fun sendRawBytes(hexString: String) {
        try {
            val bytes = hexString.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            bleManager.sendData(bytes)
            Log.d("MainViewModel", "Manually sent ${bytes.size} bytes: $hexString")
        } catch (e: Exception) {
            Log.e("MainViewModel", "Invalid hex string: $hexString", e)
        }
    }

    // ---- Board commands (BLE control channel). Each posts its outcome to lastCommandMessage. ----

    // A command can finish after the link dropped (e.g. its 2 s timeout); its result is then stale.
    private val isConnected: Boolean
        get() = bleManager.connectionState.value == BluetoothProfile.STATE_CONNECTED

    private fun postCommandMessage(message: String) {
        if (isConnected) _lastCommandMessage.value = message
    }

    fun refreshBoardInfo() = viewModelScope.launch {
        val result = benchController.getInfo()
        if (!isConnected) return@launch
        if (result is CommandResult.Ok) _deviceInfo.value = result.value
        else postCommandMessage(result.message)
    }

    fun refreshBoardStatus() = viewModelScope.launch {
        val result = benchController.getStatus()
        if (!isConnected) return@launch
        if (result is CommandResult.Ok) _boardStatus.value = result.value
        postCommandMessage(result.message)
    }

    /** Ask for confirmation in the UI first. On battery the BLE link drops 1-2 s later (expected). */
    fun powerOffBoard() = viewModelScope.launch {
        postCommandMessage(benchController.powerOff().message)
    }

    /** channel 0..3, baud 300..1000000. Current FPGA builds answer "can't do that yet". */
    fun setUartBaud(channel: Int, baud: Long) = viewModelScope.launch {
        postCommandMessage(benchController.setBaud(channel, baud).message)
    }

    // Last SET_MODE the board accepted; re-sent after a reconnect. Kept across disconnects.
    private var lastBoardMode: Int? = null

    /**
     * 0 I2C, 1 SPI, 2 DIO, 3 CAN, 4 UART, or BenchControlProtocol.TRANSPORT_ALL to show everything
     * again (sniffer build only; the raw build answers BAD_ARGUMENT to ALL). Called by the
     * dashboard protocol picker through [selectProtocol].
     */
    fun setBoardMode(transport: Int) = viewModelScope.launch {
        val result = benchController.setMode(transport)
        if (result is CommandResult.Ok) lastBoardMode = transport
        postCommandMessage(result.message)
    }

    fun setStreamEnabled(enabled: Boolean) = viewModelScope.launch {
        postCommandMessage(benchController.setStreamEnabled(enabled).message)
    }

    fun clearCommandMessage() {
        _lastCommandMessage.value = null
    }

    fun clearTraffic(type: String) {
        when (type) {
            "I2C" -> {
                _i2cTraffic.value = emptyList()
                _i2cSclStates.value = List(200) { true }
                _i2cSdaStates.value = List(200) { true }
            }
            "SPI" -> {
                _spiTraffic.value = emptyList()
                _spiClkStates.value = List(200) { false }
                _spiMosiStates.value = List(200) { false }
                _spiMisoStates.value = List(200) { false }
            }
            "Digital IO" -> {
                _digitalIoTraffic.value = emptyList()
                _dioStates.value = emptyMap()
            }
            "CAN" -> _canTraffic.value = emptyList()
            "UART" -> _uartTraffic.value = emptyList()
            "Raw Data" -> {
                _rawTraffic.value = emptyList()
                rawEntryIndex = 0
            }
        }
    }

    fun setTheme(theme: AppTheme) = viewModelScope.launch { appPreferences.saveTheme(theme) }
    fun setAnimationsEnabled(enabled: Boolean) = viewModelScope.launch { appPreferences.setAnimationsEnabled(enabled) }
    fun unlockDevMode() = viewModelScope.launch { appPreferences.setDevModeUnlocked(true) }
    fun setMockMode(enabled: Boolean) = viewModelScope.launch { appPreferences.setMockModeEnabled(enabled) }
    fun setBleBypass(enabled: Boolean) = viewModelScope.launch { appPreferences.setBleBypassEnabled(enabled) }
    fun setPreambleMode(enabled: Boolean) = viewModelScope.launch { appPreferences.setPreambleModeEnabled(enabled) }
    fun setPreambleEncoding(mode: TranslationMode) = viewModelScope.launch { appPreferences.setPreambleEncoding(mode) }
    fun setRunInBackground(enabled: Boolean) = viewModelScope.launch { appPreferences.setRunInBackground(enabled) }

    override fun onCleared() {
        super.onCleared()
        if (!runInBackground.value) {
            bleManager.disconnect()
        }
    }
}
