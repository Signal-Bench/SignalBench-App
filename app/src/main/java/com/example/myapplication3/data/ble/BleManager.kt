package com.example.myapplication3.data.ble

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import android.util.Log
import com.example.myapplication3.data.model.BleDevice
import com.example.myapplication3.data.model.toBleDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.util.*
import java.util.concurrent.ConcurrentLinkedQueue

@SuppressLint("MissingPermission")
class BleManager private constructor(private val context: Context) {

    private val bluetoothManager: BluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager.adapter

    private var bluetoothGatt: BluetoothGatt? = null

    private val _scannedDevices = MutableStateFlow<List<BleDevice>>(emptyList())
    val scannedDevices: StateFlow<List<BleDevice>> = _scannedDevices

    private val _connectionState = MutableStateFlow(BluetoothProfile.STATE_DISCONNECTED)
    val connectionState: StateFlow<Int> = _connectionState

    /**
     * Incremented when a GATT connection is established, before connectionState shows it and
     * before any notification of that connection can arrive (those need service discovery and a
     * CCCD write first). SbStreamDecoder compares it per notification to reset its seq tracker on
     * connect, in the same order as the packets (protocol v3 contract section 4).
     */
    @Volatile
    var connectionGeneration: Long = 0L
        private set

    private val _receivedData = MutableSharedFlow<ByteArray>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val receivedData: SharedFlow<ByteArray> = _receivedData

    // BLE control channel (docs/BLE_CONTROL_PROTOCOL.md): command replies arrive on their own
    // characteristic (0x0013) and never reach receivedData. Consumed by BenchController.
    private val _controlReplies = MutableSharedFlow<ByteArray>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val controlReplies: SharedFlow<ByteArray> = _controlReplies

    // True once the connected board has shown a Reply characteristic (new firmware); false on old firmware.
    private val _hasControlChannel = MutableStateFlow(false)
    val hasControlChannel: StateFlow<Boolean> = _hasControlChannel

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning

    private val scope = CoroutineScope(Dispatchers.IO)
    private var scanJob: Job? = null

    // GATT Operation Queue to serialize requests and avoid Busy (201) errors
    private val gattQueue = ConcurrentLinkedQueue<() -> Boolean>()
    @Volatile private var isGattBusy = false

    private fun enqueueOperation(operation: () -> Boolean) {
        gattQueue.add(operation)
        if (!isGattBusy) {
            processNextOperation()
        }
    }

    private fun processNextOperation() {
        if (gattQueue.isEmpty()) {
            isGattBusy = false
            return
        }
        isGattBusy = true
        val operation = gattQueue.poll()
        if (operation != null) {
            val success = operation()
            if (!success) {
                // If the operation failed to initiate, it won't trigger a callback, so complete immediately
                Log.w("BleManager", "GATT operation failed to start, advancing queue.")
                completeOperation()
            }
        } else {
            isGattBusy = false
        }
    }

    private fun completeOperation() {
        isGattBusy = false
        processNextOperation()
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (result.rssi < MIN_RSSI_FOR_DISCOVERY) return
            
            val device = result.device.toBleDevice(result.rssi)
            val currentMap = _scannedDevices.value.associateBy { it.address }.toMutableMap()
            currentMap[device.address] = device
            
            _scannedDevices.value = currentMap.values
                .sortedByDescending { it.rssi }
                .take(10)
        }

        override fun onBatchScanResults(results: List<ScanResult>) {
            val nearbyResults = results.filter { it.rssi >= MIN_RSSI_FOR_DISCOVERY }
            if (nearbyResults.isEmpty()) return
            
            val currentMap = _scannedDevices.value.associateBy { it.address }.toMutableMap()
            
            nearbyResults.forEach { result ->
                val device = result.device.toBleDevice(result.rssi)
                currentMap[device.address] = device
            }
            
            _scannedDevices.value = currentMap.values
                .sortedByDescending { it.rssi }
                .take(10)
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e("BleManager", "Scan failed with error: $errorCode")
            _isScanning.value = false
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) connectionGeneration++
            _connectionState.value = newState
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.d("BleManager", "Connected to GATT server. Discovering services...")
                gattQueue.clear()
                isGattBusy = false
                enqueueOperation { gatt.discoverServices() }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.d("BleManager", "Disconnected from GATT server.")
                gattQueue.clear()
                isGattBusy = false
                bluetoothGatt = null
                _hasControlChannel.value = false
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            Log.d("BleManager", "MTU changed to: $mtu, status: $status")
            completeOperation()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            completeOperation()
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.d("BleManager", "Services discovered. Queuing MTU request and Notifications.")
                enqueueOperation { gatt.requestMtu(512) }
                enableNotifications(gatt)
            } else {
                Log.w("BleManager", "onServicesDiscovered received: $status")
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            Log.d("BleManager", "Descriptor write completed with status: $status")
            // Commands are enabled only once the Reply CCCD write has really succeeded.
            if (descriptor.characteristic.uuid == CONTROL_REPLY_UUID && status == BluetoothGatt.GATT_SUCCESS) {
                _hasControlChannel.value = true
            }
            completeOperation()
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            Log.d("BleManager", "Characteristic write completed with status: $status")
            completeOperation()
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            val data = characteristic.value
            if (data != null) {
                routeNotification(characteristic, data)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            routeNotification(characteristic, value)
        }
    }

    // Control replies (0x0013) go to controlReplies; everything else to receivedData as before.
    private fun routeNotification(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        if (characteristic.uuid == CONTROL_REPLY_UUID) {
            scope.launch { _controlReplies.emit(value) }
        } else {
            scope.launch { _receivedData.emit(value) }
        }
    }

    fun startScan() {
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled) return
        _scannedDevices.value = emptyList()
        _isScanning.value = true
        bluetoothAdapter.bluetoothLeScanner?.startScan(scanCallback)
        
        scanJob?.cancel()
        scanJob = scope.launch {
            delay(2000)
            stopScan()
        }
    }

    fun stopScan() {
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled) return
        bluetoothAdapter.bluetoothLeScanner?.stopScan(scanCallback)
        _isScanning.value = false
        scanJob?.cancel()
        scanJob = null
    }

    fun connect(address: String) {
        val device = bluetoothAdapter?.getRemoteDevice(address) ?: return
        // Use TRANSPORT_LE for faster/reliable connection on newer Android versions
        bluetoothGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    fun disconnect() {
        bluetoothGatt?.disconnect()
        bluetoothGatt?.close()
        bluetoothGatt = null
        _hasControlChannel.value = false
        _connectionState.value = BluetoothProfile.STATE_DISCONNECTED
    }

    private fun enableNotifications(gatt: BluetoothGatt) {
        val serviceUuid = UUID.fromString(UART_SERVICE_UUID)
        val txCharUuid = UUID.fromString(UART_TX_CHAR_UUID)

        val service = gatt.getService(serviceUuid)
        if (service == null) {
            Log.e("BleManager", "TARGET Service NOT found! Discovered services:")
            gatt.services.forEach { Log.d("BleManager", " - Service: ${it.uuid}") }
            return
        }

        Log.d("BleManager", "Found Target Service: $serviceUuid")
        val characteristic = service.getCharacteristic(txCharUuid)

        if (characteristic == null) {
            Log.e("BleManager", "TX Characteristic ($txCharUuid) NOT found!")
            Log.d("BleManager", "Available characteristics for this service:")
            service.characteristics.forEach {
                Log.d("BleManager", " - Char UUID: ${it.uuid} [Properties: ${it.properties}]")
            }
            return
        }

        Log.d("BleManager", "Enabling notifications for ${characteristic.uuid}")
        gatt.setCharacteristicNotification(characteristic, true)
        
        val descriptor = characteristic.getDescriptor(
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        )
        if (descriptor != null) {
            enqueueOperation {
                // Check if characteristic supports Notify or Indicate
                val properties = characteristic.properties
                if ((properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                } else if ((properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) {
                    descriptor.value = BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                }
                
                val success = gatt.writeDescriptor(descriptor)
                Log.d("BleManager", "Descriptor write enqueued and initiated: $success")
                success
            }
        } else {
            Log.e("BleManager", "CCCD Descriptor (2902) not found!")
        }

        enableControlReplyNotifications(gatt, service)
    }

    // Second CCCD write, for the control Reply characteristic. Old firmware has no 0x0013: log and carry on.
    private fun enableControlReplyNotifications(gatt: BluetoothGatt, service: BluetoothGattService) {
        val replyChar = service.getCharacteristic(CONTROL_REPLY_UUID)
        if (replyChar == null) {
            Log.i("BleManager", "No control Reply characteristic (older firmware); board commands disabled.")
            return
        }
        gatt.setCharacteristicNotification(replyChar, true)
        val descriptor = replyChar.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
        if (descriptor == null) {
            Log.e("BleManager", "Reply characteristic has no CCCD (2902); board commands disabled.")
            return
        }
        enqueueOperation {
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            val success = gatt.writeDescriptor(descriptor)
            Log.d("BleManager", "Reply CCCD write initiated: $success")
            success
        }
        // _hasControlChannel goes true in onDescriptorWrite once this write succeeds.
    }

    fun sendData(data: ByteArray) {
        val gatt = bluetoothGatt ?: return
        val rxCharUuid1 = UUID.fromString(UART_RX_CHAR_UUID)
        val rxCharUuid2 = UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb") // Fallback for ESP32 0xFFF1

        var characteristic: BluetoothGattCharacteristic? = null
        for (service in gatt.services) {
            characteristic = service.getCharacteristic(rxCharUuid1) ?: service.getCharacteristic(rxCharUuid2)
            if (characteristic != null) {
                break
            }
        }

        if (characteristic == null) {
            Log.e("BleManager", "RX Characteristic not found for sending data. Available characteristics:")
            gatt.services.forEach { s ->
                s.characteristics.forEach { c ->
                    Log.e("BleManager", " - ${c.uuid} (Properties: ${c.properties})")
                }
            }
            return
        }

        val writeType = if ((characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

        enqueueOperation {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val success = gatt.writeCharacteristic(characteristic, data, writeType)
                if (success != BluetoothStatusCodes.SUCCESS) {
                    if (success == BluetoothStatusCodes.ERROR_GATT_WRITE_REQUEST_BUSY) {
                        Log.w("BleManager", "GATT Write Request Busy (Code: 201), attempting to send anyway via legacy method as fallback")
                        @Suppress("DEPRECATION")
                        characteristic.value = data
                        characteristic.writeType = writeType
                        @Suppress("DEPRECATION")
                        gatt.writeCharacteristic(characteristic)
                    } else {
                        Log.e("BleManager", "Failed to initiate characteristic write (API 33+), code: $success")
                        false
                    }
                } else {
                    Log.d("BleManager", "Characteristic write successfully initiated (API 33+)")
                    true
                }
            } else {
                @Suppress("DEPRECATION")
                characteristic.value = data
                characteristic.writeType = writeType
                @Suppress("DEPRECATION")
                val success = gatt.writeCharacteristic(characteristic)
                if (!success) {
                    Log.e("BleManager", "Failed to initiate characteristic write (Legacy)")
                    false
                } else {
                    Log.d("BleManager", "Characteristic write successfully initiated (Legacy)")
                    true
                }
            }
        }
    }

    /**
     * Sends one control-channel command to the Command characteristic (0x0012). Returns false if
     * not connected or the board has no 0x0012 (then nothing is sent). Used by BenchController.
     */
    fun sendCommand(command: ByteArray): Boolean {
        val gatt = bluetoothGatt ?: return false
        val rxCharUuid = UUID.fromString(UART_RX_CHAR_UUID)
        if (gatt.services.none { it.getCharacteristic(rxCharUuid) != null }) {
            Log.e("BleManager", "Command characteristic ($rxCharUuid) not found; command not sent.")
            return false
        }
        sendData(command) // finds 0x0012 first, same GATT queue and write type as before
        return true
    }

    companion object {
        private const val MIN_RSSI_FOR_DISCOVERY = -60 // Minimum signal strength in dBm to consider a device "nearby"

        @Volatile
        private var instance: BleManager? = null

        fun getInstance(context: Context): BleManager {
            return instance ?: synchronized(this) {
                instance ?: BleManager(context.applicationContext).also { instance = it }
            }
        }

        const val UART_SERVICE_UUID = "00000010-5f88-1eb5-3d4a-427c9f2bd15a"
        const val UART_TX_CHAR_UUID = "00000011-5f88-1eb5-3d4a-427c9f2bd15a"
        const val UART_RX_CHAR_UUID = "00000012-5f88-1eb5-3d4a-427c9f2bd15a"
        const val CONTROL_REPLY_CHAR_UUID = "00000013-5f88-1eb5-3d4a-427c9f2bd15a"
        private val CONTROL_REPLY_UUID: UUID = UUID.fromString(CONTROL_REPLY_CHAR_UUID)
    }
}
