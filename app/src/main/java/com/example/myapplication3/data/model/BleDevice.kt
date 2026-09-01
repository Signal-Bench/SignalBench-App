package com.example.myapplication3.data.model

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice

data class BleDevice(
    val name: String?,
    val address: String,
    val device: BluetoothDevice
)

@SuppressLint("MissingPermission")
fun BluetoothDevice.toBleDevice() = BleDevice(
    name = name,
    address = address,
    device = this
)
