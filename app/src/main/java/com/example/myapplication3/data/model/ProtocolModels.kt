package com.example.myapplication3.data.model

import java.util.concurrent.atomic.AtomicLong

private val idGenerator = AtomicLong(0)

sealed class ProtocolData {
    abstract val timestamp: Long
    val stableId: Long = idGenerator.getAndIncrement()

    data class I2C(
        val address: Int,
        val operation: String, // "Read" or "Write"
        val data: ByteArray,
        val ack: Boolean = true,
        override val timestamp: Long = System.currentTimeMillis()
    ) : ProtocolData()

    data class SPI(
        val csPin: Int,
        val mosi: ByteArray,
        val miso: ByteArray,
        val clkFreq: Int = 1000000,
        override val timestamp: Long = System.currentTimeMillis()
    ) : ProtocolData()

    data class DigitalIO(
        val pin: Int,
        val state: Boolean, // true = High, false = Low
        override val timestamp: Long = System.currentTimeMillis()
    ) : ProtocolData()

    data class CAN(
        val id: Int,
        val dlc: Int,
        val data: ByteArray,
        override val timestamp: Long = System.currentTimeMillis()
    ) : ProtocolData()

    data class UART(
        val direction: String, // "TX" or "RX"
        val data: ByteArray,
        override val timestamp: Long = System.currentTimeMillis()
    ) : ProtocolData()

    data class Raw(
        val data: ByteArray,
        val index: Int,
        override val timestamp: Long = System.currentTimeMillis()
    ) : ProtocolData()

    data class Unknown(
        val type: Int, 
        val rawData: ByteArray,
        override val timestamp: Long = System.currentTimeMillis()
    ) : ProtocolData()
}
