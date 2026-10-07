package com.example.myapplication3.data.ble

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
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

    private val _receivedData = MutableSharedFlow<ByteArray>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val receivedData: SharedFlow<ByteArray> = _receivedData

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning

    private val scope = CoroutineScope(Dispatchers.IO)
    private var scanJob: Job? = null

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
            _connectionState.value = newState
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.d("BleManager", "Connected to GATT server. Requesting MTU...")
                gatt.requestMtu(512)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.d("BleManager", "Disconnected from GATT server.")
                bluetoothGatt = null
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            Log.d("BleManager", "MTU changed to: $mtu, status: $status")
            gatt.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.d("BleManager", "Services discovered.")
                enableNotifications(gatt)
            } else {
                Log.w("BleManager", "onServicesDiscovered received: $status")
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            val data = characteristic.value
            if (data != null) {
                scope.launch { _receivedData.emit(data) }
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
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
            // Check if characteristic supports Notify or Indicate
            val properties = characteristic.properties
            if ((properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else if ((properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) {
                descriptor.value = BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            }
            val success = gatt.writeDescriptor(descriptor)
            Log.d("BleManager", "Descriptor write initiated: $success")
        } else {
            Log.e("BleManager", "CCCD Descriptor (2902) not found!")
        }
    }

    fun sendData(data: ByteArray) {
        val gatt = bluetoothGatt ?: return
        val serviceUuid = UUID.fromString(UART_SERVICE_UUID)
        val rxCharUuid = UUID.fromString(UART_RX_CHAR_UUID)

        val service = gatt.getService(serviceUuid)
        if (service == null) {
            Log.e("BleManager", "Service not found for sending data")
            return
        }

        val characteristic = service.getCharacteristic(rxCharUuid)
        if (characteristic == null) {
            Log.e("BleManager", "RX Characteristic not found for sending data")
            return
        }

        characteristic.value = data
        val success = gatt.writeCharacteristic(characteristic)
        if (!success) {
            Log.e("BleManager", "Failed to initiate characteristic write")
        }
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
    }
}
