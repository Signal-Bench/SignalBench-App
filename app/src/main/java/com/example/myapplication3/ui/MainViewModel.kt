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
import com.example.myapplication3.util.statusText
import com.example.myapplication3.util.RowQueue
import com.example.myapplication3.util.toAsciiString
import com.example.myapplication3.util.toHexString
import com.example.myapplication3.util.translateModbus
import com.example.myapplication3.BuildConfig
import com.example.myapplication3.v5.AllSettings
import com.example.myapplication3.v5.AppTriggerMatcher
import com.example.myapplication3.v5.BoardClock
import com.example.myapplication3.v5.DioSettings
import com.example.myapplication3.v5.DioTrace
import com.example.myapplication3.v5.DioTraceBuffer
import com.example.myapplication3.v5.Protocol
import com.example.myapplication3.v5.ProtocolSettings
import com.example.myapplication3.v5.RecordFlow
import com.example.myapplication3.v5.Reg
import com.example.myapplication3.v5.StreamCutoff
import com.example.myapplication3.v5.TriggerConfig
import com.example.myapplication3.v5.TriggerEncoder
import com.example.myapplication3.v5.V5PacketDecoder
import com.example.myapplication3.v5.registerWrites
import com.example.myapplication3.v5.sim.SimulatedBoard
import com.example.myapplication3.v5.sim.SimulatedBoardLink
import com.example.myapplication3.v5.sim.VectorFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

    val adaptiveAnimationsEnabled: StateFlow<Boolean> = appPreferences.adaptiveAnimationsEnabled.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        true
    )

    val scannedDevices: StateFlow<List<BleDevice>> = bleManager.scannedDevices
    val isScanning: StateFlow<Boolean> = bleManager.isScanning

    // Debug-only simulated board (the emulator has no BLE). syncV5Vectors copies
    // ~/Documents/capstone/v5-vectors/mcu/*.txt into the debug assets when that folder has files.
    // Protocols with no vector file use generated packets.
    val simulatorAvailable: Boolean = BuildConfig.DEBUG
    private val simLink = SimulatedBoardLink(viewModelScope, { SimulatedBoard(loadSimVectors()) })
    val isSimulated: StateFlow<Boolean> = simLink.connected

    // BLE or simulated board, whichever is connected.
    val connectionState: StateFlow<Int> = combine(bleManager.connectionState, simLink.connected) { ble, sim ->
        if (sim) BluetoothProfile.STATE_CONNECTED else ble
    }.stateIn(viewModelScope, SharingStarted.Eagerly, BluetoothProfile.STATE_DISCONNECTED)
    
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
    // DIO table items waiting for the next graph tick, oldest first. A DIO record becomes one item
    // per pin, so publishing per item rebuilt the table ~900x/s on a fast clock and starved the UI.
    private val pendingDioTraffic = RowQueue<ProtocolData.DigitalIO>(TRAFFIC_ROWS)
    private var dioTableTicks = 0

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
    val hasControlChannel: StateFlow<Boolean> = combine(bleManager.hasControlChannel, simLink.connected) { a, b -> a || b }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // Commands to the board. The wrapper functions below are the easy way in; call this directly
    // when you need the typed result (see CommandResult).
    val benchController = BenchController(
        send = { if (simLink.connected.value) simLink.sendCommand(it) else bleManager.sendCommand(it) },
        replies = merge(bleManager.controlReplies, simLink.controlReplies),
        channelAvailable = { simLink.connected.value || bleManager.hasControlChannel.value }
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
    private val triggerPatterns = mutableMapOf<String, String>() // see cachedTriggerPattern
    private val _exportStatus = MutableSharedFlow<String>() 
    val exportStatus: SharedFlow<String> = _exportStatus

    // DIO graph: records on the board's µs time axis (see DioTrace). Main thread only.
    private val dioTraceBuffer = DioTraceBuffer()
    private var dioEndUs = 0L            // right edge of the graph window, board µs
    private var dioLastArrivalMs = 0L    // phone time the newest DIO record arrived
    private var dioTraceDirty = false
    private var dioLegacyLevels = 0      // mock/legacy per-pin DIO folded into one levels byte
    private var latestI2cScl = true
    private var latestI2cSda = true
    private var latestSpiClk = false
    private var latestSpiMosi = false
    private var latestSpiMiso = false
    private var graphTickerJob: Job? = null

    private val _i2cSclStates = MutableStateFlow<List<Boolean>>(List(MAX_GRAPH_POINTS) { true })
    val i2cSclStates: StateFlow<List<Boolean>> = _i2cSclStates
    private val _i2cSdaStates = MutableStateFlow<List<Boolean>>(List(MAX_GRAPH_POINTS) { true })
    val i2cSdaStates: StateFlow<List<Boolean>> = _i2cSdaStates

    private val _spiClkStates = MutableStateFlow<List<Boolean>>(List(MAX_GRAPH_POINTS) { false })
    val spiClkStates: StateFlow<List<Boolean>> = _spiClkStates
    private val _spiMosiStates = MutableStateFlow<List<Boolean>>(List(MAX_GRAPH_POINTS) { false })
    val spiMosiStates: StateFlow<List<Boolean>> = _spiMosiStates
    private val _spiMisoStates = MutableStateFlow<List<Boolean>>(List(MAX_GRAPH_POINTS) { false })
    val spiMisoStates: StateFlow<List<Boolean>> = _spiMisoStates

    private val _dioTrace = MutableStateFlow(DioTrace.EMPTY)
    val dioTrace: StateFlow<DioTrace> = _dioTrace

    // FPGA errors byte of the latest packet (merged bits, M9).
    private val _fpgaErrorBits = MutableStateFlow(0)
    val fpgaErrorBits: StateFlow<Int> = _fpgaErrorBits

    private val _selectedProtocol = MutableStateFlow<Protocol?>(null)
    val selectedProtocol: StateFlow<Protocol?> = _selectedProtocol

    private val _settings = MutableStateFlow(AllSettings())
    val settings: StateFlow<AllSettings> = _settings

    private val _triggers = MutableStateFlow<Map<Protocol, TriggerConfig>>(emptyMap())
    val triggers: StateFlow<Map<Protocol, TriggerConfig>> = _triggers
    private val appMatchers = mutableMapOf<Protocol, AppTriggerMatcher>()

    private val _streaming = MutableStateFlow(false)
    val streaming: StateFlow<Boolean> = _streaming

    private var recordFlow: RecordFlow? = null
    // Board µs timestamps (sent while streaming too) -> phone clock for the table and CSV.
    private val boardClock = BoardClock()

    // Phone time when the board last started counting for the current recording (Arm or a re-arm).
    private var armPhoneMs: Long? = null

    // Data packets from the board that processRawData has finished; main thread only.
    private var blePacketsProcessed = 0L
    private val _recordState = MutableStateFlow<RecordFlow.State>(RecordFlow.State.Idle)
    val recordState: StateFlow<RecordFlow.State> = _recordState
    private val _recordStatusText = MutableStateFlow("Idle")
    val recordStatusText: StateFlow<String> = _recordStatusText
    private var recordJob: Job? = null


    private var mockJob: Job? = null

    init {
        startGraphTicker()

        viewModelScope.launch {
            val lastAddress = appPreferences.lastDeviceAddress.first()
            if (lastAddress != null) {
                Log.d("MainViewModel", "Auto-connecting to $lastAddress")
                bleManager.connect(lastAddress)
            }
        }

        connectionState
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

        merge(bleManager.receivedData.map { it to true }, simLink.receivedData.map { it to false })
            .onEach { (data, fromBle) ->
                processRawData(data)
                if (fromBle) blePacketsProcessed++
            }
            .launchIn(viewModelScope)

        // Stream drops: packets that arrived but never get processed. "behind" also counts packets
        // still queued, so the loss is what remains once the numbers stop changing.
        viewModelScope.launch {
            var lastArrived = 0L
            var lastProcessed = 0L
            while (true) {
                delay(1000)
                val arrived = bleManager.dataPacketsArrived.get()
                val processed = blePacketsProcessed
                if (arrived != lastArrived || processed != lastProcessed) {
                    Log.i(LINK_LOG_TAG, "stream arrived=$arrived (+${arrived - lastArrived}/s) " +
                        "processed=$processed (+${processed - lastProcessed}/s) behind=${arrived - processed}")
                    lastArrived = arrived
                    lastProcessed = processed
                }
            }
        }

        // Control channel: read capabilities as soon as a board with the Reply characteristic connects.
        // The board drops back to "no protocol" (FF) on every connection, so re-send the last
        // protocol it accepted; commands are serialized, so this runs after GET_INFO.
        hasControlChannel
            .onEach { available ->
                if (available) {
                    refreshBoardInfo()
                    // The board drops back to "no protocol" on every connection: re-send protocol + settings.
                    _selectedProtocol.value?.let { applyProtocol(it) }
                }
            }
            .launchIn(viewModelScope)

        // Forget the previous board's status on disconnect.
        connectionState
            .filter { it == BluetoothProfile.STATE_DISCONNECTED }
            .onEach {
                _fpgaErrorBits.value = 0
                boardClock.reset()
                recordJob?.cancel()
                recordFlow?.reset()
                _recordState.value = RecordFlow.State.Idle
                _recordStatusText.value = "Idle"
                _streaming.value = false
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
        // V5: TLV groups per protocol (V5PacketDecoder), merged FPGA error bits (M7, M9).
        val v5 = if (fromBoard) V5PacketDecoder.decode(data) else null
        if (v5 != null) {
            applyPacketHeader(v5)
            if (v5.protocol == null) return
            val now = System.currentTimeMillis()
            if (v5.protocol == Protocol.DIO && (v5.overflowCount ?: 0) > 0) dioTraceBuffer.markGap()
            v5.records.map { boardClock.stamp(it, now) }.forEach { r ->
                // The graph takes the whole DIO record (one time-stamped levels byte); the table,
                // CSV and triggers take the per-pin items.
                if (r is ProtocolData.Dio) updateLogicGraphs(r, now)
                forDisplay(r).forEach { handleProtocolData(it, updateGraph = r !is ProtocolData.Dio) }
            }
            return
        }

        // SignalBench firmware sends exactly one complete SB frame ("SB" header + TLVs) per
        // notification, so it is decoded per notification with no accumulator.
        if (SbFrameDecoder.isSbFrame(data)) {
            val frame = SbFrameDecoder.decode(data) ?: return // corrupt/truncated: drop whole frame
            val now = System.currentTimeMillis()
            frame.items.forEach { handleProtocolData(boardClock.stamp(it, now)) }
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

    private fun applyPacketHeader(v5: V5PacketDecoder.Packet) {
        _batteryPercent.value = v5.batteryPercent
        _fpgaErrorBits.value = v5.fpgaErrorBits
        _fpgaErrors.value = v5.header.fpgaErrors
        _mcuErrors.value = v5.header.mcuErrors
    }

    private suspend fun handleProtocolData(protocolData: ProtocolData, updateGraph: Boolean = true) {
        val protocolName = getProtocolName(protocolData)

        _protocolEvents.emit(protocolData)
        updateTraffic(protocolData)
        if (updateGraph) updateLogicGraphs(protocolData)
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
            is ProtocolData.DigitalIO -> {
                pendingDioTraffic.add(data)
            }
            is ProtocolData.CAN -> _canTraffic.update { (listOf(data) + it).take(200) }
            is ProtocolData.UART -> _uartTraffic.update { (listOf(data) + it).take(200) }
            is ProtocolData.Battery -> _batteryStatus.value = data
            else -> {}
        }
    }

    private suspend fun checkTriggerAndRecord(protocol: String, data: ProtocolData) {
        val isManual = _isRecording.value[protocol] ?: false
        val v5Protocol = Protocol.fromLabel(protocol)
        if (v5Protocol != null && triggerFor(v5Protocol) != TriggerConfig.None) {
            // A4/A5: the protocol's trigger, run app-side on streamed records. Fires once, then
            // records from the matching record until the user presses Stop.
            if (!isManual && _recordState.value !is RecordFlow.State.Downloading) {
                val matcher = appMatchers.getOrPut(v5Protocol) {
                    AppTriggerMatcher(v5Protocol, triggerFor(v5Protocol), _settings.value.uart.iface)
                }
                if (matcher.offer(data)) {
                    toggleRecording(protocol, true)
                    _exportStatus.emit("Trigger: ${triggerFor(v5Protocol).describe(v5Protocol, _settings.value.uart.iface)}. Recording until you press Stop.")
                }
            }
            if (_isRecording.value[protocol] == true) {
                recordingBuffers.getOrPut(protocol) { mutableListOf() }.add(data)
            }
            return
        }
        if (!isManual) {
            val hexData = when(data) {
                is ProtocolData.I2C -> data.data.toHexString()
                is ProtocolData.SPI -> data.mosi.toHexString()
                is ProtocolData.CAN -> data.data.toHexString()
                is ProtocolData.UART -> data.data.toHexString()
                is ProtocolData.Raw -> data.data.toHexString()
                else -> ""
            }
            // DIO (and anything without bytes) has nothing to match; skip the lookup entirely.
            if (hexData.isNotEmpty()) {
                val pattern = cachedTriggerPattern(protocol)
                if (pattern.isNotEmpty() && hexData.contains(pattern, ignoreCase = true)) {
                    toggleRecording(protocol, true)
                }
            }
        }

        if (_isRecording.value[protocol] == true) {
            val buffer = recordingBuffers.getOrPut(protocol) { mutableListOf<ProtocolData>() }
            buffer.add(data)
        }
    }

    /**
     * The saved trigger pattern of [protocol], from memory. This runs for every streamed item, so it
     * must not suspend: reading DataStore here (one main-thread round trip per item, ~900/s on a
     * fast DIO clock) let the BLE queue overflow and drop packets. The first call subscribes to
     * the preference and returns "" until DataStore has loaded (a few ms).
     */
    private fun cachedTriggerPattern(protocol: String): String {
        triggerPatterns[protocol]?.let { return it }
        triggerPatterns[protocol] = ""
        appPreferences.getTriggerPattern(protocol)
            .onEach { triggerPatterns[protocol] = it }
            .launchIn(viewModelScope)
        return ""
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
            
            val grouped = dioBuffer.groupBy { BoardClock.timeText(it, dateFormat) }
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
            // RS-232 and TTL have separate RX and TX lines; RS-485 has one.
            val uartSplit = _settings.value.uart.iface.hasLinePicker
            when (protocol) {
                "UART" -> content.append(
                    if (uartSplit) "Timestamp,Protocol,RX,TX,TranslationMode,TranslatedData\n"
                    else "Timestamp,Protocol,Direction,Data,TranslationMode,TranslatedData\n"
                )
                "CAN" -> content.append("Timestamp,Protocol,ID,DLC,Data,TranslationMode,TranslatedData\n")
                "I2C" -> content.append("Timestamp,Protocol,Address,Operation,Status,Data,TranslationMode,TranslatedData\n")
                "SPI" -> content.append("Timestamp,Protocol,MOSI,MISO,TranslationMode,TranslatedData\n")
                else -> content.append("Timestamp,Protocol,Details,TranslationMode,TranslatedData\n")
            }
            
            buffer.forEach { data ->
                val time = BoardClock.timeText(data, dateFormat)
                content.append("$time,$protocol,")
                when(data) {
                    is ProtocolData.I2C -> {
                        val addrStr = if (data.address < 0) "--" else "0x%02X".format(data.address)
                        content.append("$addrStr,${data.operation},${data.statusText()},\"${data.data.toHexString()}\"")
                    }
                    is ProtocolData.SPI -> {
                        content.append("\"${data.mosi.toHexString()}\",\"${data.miso.toHexString()}\"")
                    }
                    is ProtocolData.UART -> {
                        val hex = "\"${data.data.toHexString()}\""
                        content.append(
                            if (!uartSplit) "${data.direction},$hex"
                            else if (data.direction == "TX") ",$hex"
                            else "$hex,"
                        )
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

    private fun startGraphTicker() {
        graphTickerJob?.cancel()
        graphTickerJob = viewModelScope.launch {
            while (currentCoroutineContext().isActive) {
                delay(GRAPH_TICK_MS)
                tickLogicGraphs()
            }
        }
    }

    private fun tickLogicGraphs() {
        tickDioTrace(System.currentTimeMillis())
        // The table is re-measured (and, with accessibility on, its semantics rebuilt) on every
        // update; 5/s is plenty for rows nobody can read at 20/s. The graph stays at 20/s.
        if (++dioTableTicks >= DIO_TABLE_EVERY_TICKS) {
            dioTableTicks = 0
            flushDioTraffic()
        }

        _i2cSclStates.update { (it + latestI2cScl).takeLast(MAX_GRAPH_POINTS) }
        _i2cSdaStates.update { (it + latestI2cSda).takeLast(MAX_GRAPH_POINTS) }

        _spiClkStates.update { (it + latestSpiClk).takeLast(MAX_GRAPH_POINTS) }
        _spiMosiStates.update { (it + latestSpiMosi).takeLast(MAX_GRAPH_POINTS) }
        _spiMisoStates.update { (it + latestSpiMiso).takeLast(MAX_GRAPH_POINTS) }
    }

    /**
     * Moves the DIO window's right edge and publishes a snapshot. DIO records are edge-triggered
     * (no record while nothing changes), so while data is live the edge follows the phone clock
     * from the newest record and the levels are held up to it. The edge never moves backwards.
     */
    private fun tickDioTrace(nowMs: Long) {
        val last = dioTraceBuffer.lastUs
        if (last == null) {
            if (_dioTrace.value.count != 0) _dioTrace.value = DioTrace.EMPTY
            dioTraceDirty = false
            return
        }
        val live = (_streaming.value && _selectedProtocol.value == Protocol.DIO) || mockJob?.isActive == true
        val target = if (live) last + (nowMs - dioLastArrivalMs).coerceAtLeast(0L) * 1000L else last
        val newEnd = maxOf(dioEndUs, target, last)
        if (newEnd == dioEndUs && !dioTraceDirty) return
        dioEndUs = newEnd
        _dioTrace.value = if (dioTraceDirty) dioTraceBuffer.snapshot(newEnd) else _dioTrace.value.withEnd(newEnd)
        dioTraceDirty = false
    }

    /** Publishes the DIO table items queued since the last tick, newest first. */
    private fun flushDioTraffic() {
        val batch = pendingDioTraffic.drainNewestFirst()
        if (batch.isEmpty()) return
        _digitalIoTraffic.update { (batch + it).take(TRAFFIC_ROWS) }
    }

    /** One DIO record into the graph trace; [nowMs] is when it arrived. */
    private fun addDioRecord(data: ProtocolData.Dio, nowMs: Long) {
        val before = dioTraceBuffer.lastUs
        val ts = data.fpgaTimestampUs
        val t = if (ts != null) dioTraceBuffer.add(ts, data.levels)
        else {
            dioTraceBuffer.addAbsolute(nowMs * 1000L, data.levels)
            nowMs * 1000L
        }
        // A restart cleared the history: the window starts over on the new time base.
        if (before == null || t < before) dioEndUs = t
        dioLastArrivalMs = nowMs
        dioTraceDirty = true
    }

    private fun resetDioTrace() {
        dioTraceBuffer.reset()
        dioEndUs = 0L
        dioLastArrivalMs = 0L
        dioLegacyLevels = 0
        dioTraceDirty = false
        _dioTrace.value = DioTrace.EMPTY
    }

    private fun updateLogicGraphs(data: ProtocolData, nowMs: Long = System.currentTimeMillis()) {
        when (data) {
            is ProtocolData.I2C -> {
                latestI2cScl = true
                latestI2cSda = true
                val transitions = List(8) { Random.nextBoolean() }
                val sdaBits = data.data.flatMap { byte -> 
                    (7 downTo 0).map { bit -> ((byte.toInt() shr bit) and 1) != 0 }
                }
                _i2cSclStates.update { (it + transitions).takeLast(MAX_GRAPH_POINTS) }
                _i2cSdaStates.update { (it + sdaBits).takeLast(MAX_GRAPH_POINTS) }
            }
            is ProtocolData.SPI -> {
                latestSpiClk = false
                latestSpiMosi = false
                latestSpiMiso = false
                val clkBits = List(16) { Random.nextBoolean() }
                val mosiBits = data.mosi.flatMap { byte ->
                    (7 downTo 0).map { bit -> ((byte.toInt() shr bit) and 1) != 0 }
                }
                val misoBits = data.miso.flatMap { byte ->
                    (7 downTo 0).map { bit -> ((byte.toInt() shr bit) and 1) != 0 }
                }
                _spiClkStates.update { (it + clkBits).takeLast(MAX_GRAPH_POINTS) }
                _spiMosiStates.update { (it + mosiBits).takeLast(MAX_GRAPH_POINTS) }
                _spiMisoStates.update { (it + misoBits).takeLast(MAX_GRAPH_POINTS) }
            }
            is ProtocolData.Dio -> addDioRecord(data, nowMs)
            is ProtocolData.DigitalIO -> {
                // Mock/legacy streams send one pin per item and no board time: fold the pins into
                // one levels byte and place it on the phone clock.
                if (data.pin !in 1..8) return
                val bit = 1 shl (data.pin - 1)
                dioLegacyLevels = if (data.state) dioLegacyLevels or bit else dioLegacyLevels and bit.inv()
                addDioRecord(ProtocolData.Dio(dioLegacyLevels, bit, null, data.timestamp), nowMs)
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
        if (simLink.connected.value) simLink.disconnect() else bleManager.disconnect()
    }

    /** Debug builds: connect to the simulated board instead of BLE. */
    fun connectSimulated() {
        if (!simulatorAvailable) return
        clearAllTraffic()
        bleManager.disconnect()
        simLink.connect()
    }

    private fun loadSimVectors(): Map<Protocol, List<ByteArray>> = try {
        val assets = getApplication<Application>().assets
        val dir = "v5-vectors/mcu"
        val files = assets.list(dir)?.filter { it in SIM_LOOP_FILES } ?: emptyList()
        VectorFile.dataByProtocol(files.map { name -> assets.open("$dir/$name").bufferedReader().use { it.readText() } })
    } catch (e: Exception) {
        Log.w("MainViewModel", "No simulator vectors: ${e.message}")
        emptyMap()
    }

    fun clearAllTraffic() {
        _i2cTraffic.value = emptyList()
        _spiTraffic.value = emptyList()
        _digitalIoTraffic.value = emptyList()
        pendingDioTraffic.clear()
        _canTraffic.value = emptyList()
        _uartTraffic.value = emptyList()
        _rawTraffic.value = emptyList()
        appMatchers.values.forEach { it.reset() }

        resetDioTrace()

        latestI2cScl = true
        latestI2cSda = true
        _i2cSclStates.value = List(MAX_GRAPH_POINTS) { true }
        _i2cSdaStates.value = List(MAX_GRAPH_POINTS) { true }

        latestSpiClk = false
        latestSpiMosi = false
        latestSpiMiso = false
        _spiClkStates.value = List(MAX_GRAPH_POINTS) { false }
        _spiMosiStates.value = List(MAX_GRAPH_POINTS) { false }
        _spiMisoStates.value = List(MAX_GRAPH_POINTS) { false }

        rawEntryIndex = 0
    }

    fun selectProtocol(protocolName: String) {
        val p = Protocol.fromLabel(protocolName)
        if (p == null) {
            Log.e("MainViewModel", "Unknown protocol name: $protocolName")
            return
        }
        if (_selectedProtocol.value != p) {
            recordJob?.cancel()
            _selectedProtocol.value = p
            boardClock.reset()
            recordFlow = RecordFlow(p)
            _recordState.value = RecordFlow.State.Idle
            _recordStatusText.value = "Idle"
        }
        applyProtocol(p)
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
        get() = connectionState.value == BluetoothProfile.STATE_CONNECTED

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
                latestI2cScl = true
                latestI2cSda = true
                _i2cSclStates.value = List(MAX_GRAPH_POINTS) { true }
                _i2cSdaStates.value = List(MAX_GRAPH_POINTS) { true }
            }
            "SPI" -> {
                _spiTraffic.value = emptyList()
                latestSpiClk = false
                latestSpiMosi = false
                latestSpiMiso = false
                _spiClkStates.value = List(MAX_GRAPH_POINTS) { false }
                _spiMosiStates.value = List(MAX_GRAPH_POINTS) { false }
                _spiMisoStates.value = List(MAX_GRAPH_POINTS) { false }
            }
            "Digital IO" -> {
                _digitalIoTraffic.value = emptyList()
        pendingDioTraffic.clear()
                resetDioTrace()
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
    fun setAdaptiveAnimationsEnabled(enabled: Boolean) = viewModelScope.launch { appPreferences.setAdaptiveAnimationsEnabled(enabled) }
    fun unlockDevMode() = viewModelScope.launch { appPreferences.setDevModeUnlocked(true) }
    fun setMockMode(enabled: Boolean) = viewModelScope.launch { appPreferences.setMockModeEnabled(enabled) }
    fun setBleBypass(enabled: Boolean) = viewModelScope.launch { appPreferences.setBleBypassEnabled(enabled) }
    fun setPreambleMode(enabled: Boolean) = viewModelScope.launch { appPreferences.setPreambleModeEnabled(enabled) }
    fun setPreambleEncoding(mode: TranslationMode) = viewModelScope.launch { appPreferences.setPreambleEncoding(mode) }
    fun setRunInBackground(enabled: Boolean) = viewModelScope.launch { appPreferences.setRunInBackground(enabled) }

    // =====================================================================================
    // V5: protocol settings, streaming cutoff, triggers, record mode (V5_MCU_APP_SPEC A1–A8)
    // =====================================================================================

    fun triggerFor(p: Protocol): TriggerConfig = _triggers.value[p] ?: TriggerConfig.None

    fun estimateFor(p: Protocol): StreamCutoff.Estimate = StreamCutoff.estimate(_settings.value.forProtocol(p))

    /** Stream allowed for this protocol's current settings (A3); otherwise record mode. */
    fun isStreamMode(p: Protocol): Boolean = estimateFor(p).streamAllowed

    private fun publishRecordState() {
        val f = recordFlow ?: return
        _recordState.value = f.state
        _recordStatusText.value = f.statusText
    }

    /** SET_MODE + every settings register of [p], then start streaming if allowed (else stop). */
    private fun applyProtocol(p: Protocol) = viewModelScope.launch {
        val mode = benchController.setMode(p.code)
        if (mode !is CommandResult.Ok) { postCommandMessage(mode.message); return@launch }
        lastBoardMode = p.code
        if (!writeSettings(_settings.value.forProtocol(p), null)) return@launch
        if (isStreamMode(p)) startStream() else if (_streaming.value) stopStream()
    }

    /** Sends the registers that differ from [old] (all when null). False if the board refused one. */
    private suspend fun writeSettings(new: ProtocolSettings, old: ProtocolSettings?): Boolean {
        val oldWrites = old?.registerWrites()?.toMap() ?: emptyMap()
        for ((reg, value) in new.registerWrites()) {
            if (oldWrites[reg] == value) continue
            val r = if (reg == Reg.UART_BAUD) benchController.setBaud(0, value)
                else benchController.setSetting(reg, value)
            if (r !is CommandResult.Ok) {
                postCommandMessage(r.message)
                return false
            }
        }
        return true
    }

    /**
     * A2: save new settings for one protocol. If it's the selected protocol the board restarts the
     * capture: the live view is cleared, a waiting recording is discarded, and stream/record mode is
     * re-evaluated (A3).
     */
    fun updateSettings(new: ProtocolSettings) {
        val p = new.protocol
        val old = _settings.value.forProtocol(p)
        if (old == new) return
        _settings.value = _settings.value.with(new)
        appMatchers.remove(p)
        if (_selectedProtocol.value != p) return
        clearTraffic(p.label)
        boardClock.reset()
        if (recordFlow?.onSettingsChanged() == true) {
            recordJob?.cancel()
            publishRecordState()
        }
        viewModelScope.launch {
            if (!writeSettings(new, old)) return@launch
            // A changed register re-arms the board, and its counter starts again.
            if (armedOrRecording() && new.registerWrites().toMap() != old.registerWrites().toMap()) {
                armPhoneMs = System.currentTimeMillis()
            }
            val wasStream = StreamCutoff.estimate(old).streamAllowed
            val nowStream = StreamCutoff.estimate(new).streamAllowed
            when {
                !nowStream && _streaming.value -> stopStream()
                nowStream && !wasStream -> startStream()
            }
            postCommandMessage("Settings applied; the capture restarted")
        }
    }

    /** A4: set the protocol's trigger. While armed on the board it is re-sent (the FPGA re-arms). */
    fun updateTrigger(p: Protocol, t: TriggerConfig) {
        val changed = triggerFor(p) != t
        _triggers.update { it + (p to t) }
        appMatchers.remove(p)
        if (armedOrRecording() && _selectedProtocol.value == p) viewModelScope.launch {
            // Only a changed trigger re-arms the board and restarts its counter.
            if (sendTrigger(p) && changed) armPhoneMs = System.currentTimeMillis()
        }
    }

    private fun armedOrRecording(): Boolean =
        _recordState.value == RecordFlow.State.Armed || _recordState.value == RecordFlow.State.Recording

    private suspend fun sendTrigger(p: Protocol): Boolean {
        val regs = TriggerEncoder.encode(p, triggerFor(p), _settings.value.uart.iface) ?: return true
        val r = benchController.setTrigger(regs.trigLen, regs.trigValue)
        if (r !is CommandResult.Ok) { postCommandMessage(r.message); return false }
        return true
    }

    fun startStream() = viewModelScope.launch {
        val r = benchController.setStreamEnabled(true)
        if (r is CommandResult.Ok) _streaming.value = true else postCommandMessage(r.message)
    }

    fun stopStream() = viewModelScope.launch {
        val r = benchController.setStreamEnabled(false)
        if (r is CommandResult.Ok) _streaming.value = false else postCommandMessage(r.message)
    }

    /** Record mode: send the trigger, ARM, then poll GET_CAPTURE_STATUS until DONE (M6). */
    fun armRecording() {
        val p = _selectedProtocol.value ?: return
        val flow = recordFlow ?: RecordFlow(p).also { recordFlow = it }
        recordJob?.cancel()
        recordJob = viewModelScope.launch {
            if (!sendTrigger(p)) return@launch
            val r = benchController.armRecord()
            if (r !is CommandResult.Ok) { postCommandMessage(r.message); return@launch }
            armPhoneMs = System.currentTimeMillis()
            _streaming.value = false
            flow.onArmed()
            publishRecordState()
            while (true) {
                delay(RECORD_POLL_MS)
                val st = benchController.getCaptureStatus()
                if (st is CommandResult.Ok) {
                    flow.onStatus(st.value)
                    publishRecordState()
                    if (flow.state !is RecordFlow.State.Armed && flow.state !is RecordFlow.State.Recording) break
                }
            }
        }
    }

    /** Record mode: read REC_BYTES, DOWNLOAD, store packets until they stop, decode, save the CSV. */
    fun downloadRecording() {
        val p = _selectedProtocol.value ?: return
        val flow = recordFlow ?: return
        recordJob?.cancel()
        recordJob = viewModelScope.launch {
            val st = benchController.getCaptureStatus()
            if (st !is CommandResult.Ok) { postCommandMessage(st.message); return@launch }
            flow.onStatus(st.value)
            val done = flow.state as? RecordFlow.State.Done
            if (done == null) { publishRecordState(); postCommandMessage("No finished recording to download"); return@launch }
            clearTraffic(p.label)
            val capture = if (simLink.connected.value) simLink.packetCapture else bleManager.packetCapture
            // Started before 0E: the first packets can arrive before its reply is handled.
            capture.start()
            try {
                val r = benchController.download()
                if (r !is CommandResult.Ok) { postCommandMessage(r.message); return@launch }
                flow.onDownloadStarted(done.recBytes, System.currentTimeMillis())
                publishRecordState()
                while (flow.state is RecordFlow.State.Downloading && !flow.isSilent(System.currentTimeMillis())) {
                    delay(200)
                    val progress = capture.progress()
                    flow.onPacketsStored(progress.packets, progress.lastPacketMs)
                    publishRecordState()
                }
                val packets = capture.stop()
                val decoded = withContext(Dispatchers.Default) { RecordFlow.decodeDownload(packets) }
                decoded.lastPacket?.let { applyPacketHeader(it) }
                showRawPackets(packets)
                flow.finishDownload(decoded.records)
                publishRecordState()
                val fin = flow.state as? RecordFlow.State.Finished ?: return@launch
                Log.i(LINK_LOG_TAG, "download packets=${packets.size} records=${fin.result.records.size} ${fin.result.summary}")
                if (fin.result.records.isNotEmpty()) saveRecording(p.label, fin.result.records)
                postCommandMessage(fin.result.summary)
            } finally {
                // Also reached on Stop, a settings change, a protocol change or a disconnect.
                capture.stop()
            }
        }
    }

    private fun showRawPackets(packets: List<ByteArray>) {
        val entries = packets.takeLast(500).map { ProtocolData.Raw(it, ++rawEntryIndex) }.reversed()
        _rawTraffic.update { (entries + it).take(500) }
    }

    /** 0C STOP: stops stream / armed / recording and discards a waiting recording. */
    fun stopCapture() {
        recordJob?.cancel()
        viewModelScope.launch {
            val r = benchController.stop()
            if (r is CommandResult.Ok) {
                _streaming.value = false
                recordFlow?.onStop()
                publishRecordState()
            }
            postCommandMessage(r.message)
        }
    }

    /** A downloaded recording goes through the same CSV export as an app recording. */
    private suspend fun saveRecording(protocol: String, records: List<ProtocolData>) {
        // Board time counts from Arm, so the phone time of Arm + board time is each record's time.
        val armMs = armPhoneMs ?: System.currentTimeMillis()
        val stamped = records.map { BoardClock.stampFromArm(it, armMs) }
        // The tables only keep the latest entries; the DIO graph keeps its own time window, so
        // it gets the whole recording on one time base and stops at the last record.
        val dio = stamped.filterIsInstance<ProtocolData.Dio>()
        if (dio.isNotEmpty()) {
            resetDioTrace()
            val nowMs = System.currentTimeMillis()
            dio.forEach { addDioRecord(it, nowMs) }
        }
        stamped.takeLast(200).forEach {
            updateTraffic(it)
            if (it !is ProtocolData.Dio) updateLogicGraphs(it)
        }
        recordingBuffers[protocol] = stamped.flatMap { forDisplay(it) }.toMutableList()
        exportData(protocol)
    }

    /**
     * V5 DIO groups carry all channel levels at once; the DIO screen, graph and CSV work per pin,
     * so one group becomes one DigitalIO per channel (pin = IDC number; IDC2 is never sampled).
     */
    private fun forDisplay(data: ProtocolData): List<ProtocolData> = when (data) {
        is ProtocolData.Dio -> DioSettings.CHANNEL_BITS.map { bit ->
            ProtocolData.DigitalIO(pin = bit + 1, state = data.level(bit), timestamp = data.timestamp,
                fpgaTimestampUs = data.fpgaTimestampUs)
        }
        else -> listOf(data)
    }

    companion object {
        const val RECORD_POLL_MS = 500L
        const val GRAPH_TICK_MS = 50L
        const val MAX_GRAPH_POINTS = 500
        const val TRAFFIC_ROWS = 200
        const val DIO_TABLE_EVERY_TICKS = 4 // DIO table refresh = 4 x GRAPH_TICK_MS = 200 ms
        const val LINK_LOG_TAG = "SbLink"
        val SIM_LOOP_FILES = setOf("can.txt", "uart.txt", "dio.txt", "i2c.txt", "spi.txt")
    }


    override fun onCleared() {
        super.onCleared()
        simLink.disconnect()
        if (!runInBackground.value) {
            bleManager.disconnect()
        }
    }
}
