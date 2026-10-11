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
        override val timestamp: Long = System.currentTimeMillis(),
        // Fields below are filled from SB frames (SbFrameDecoder); legacy TLVs leave the defaults.
        val extended: Boolean = false,
        val rtr: Boolean = false,
        val crcOk: Boolean = true,
        val ackOk: Boolean = true,
        val errorCode: Int = 0,          // 0 none, 1 stuff, 2 crc, 3 form, 4 ack, 5 unattributed, 6 stuck-dominant
        val dropped: Boolean = false,    // records were lost before this one
        val fpgaTimestamp: Long? = null  // FPGA bit-time counter (= µs at 1 Mbit/s), wraps at 2^32
    ) : ProtocolData()

    data class UART(
        val direction: String, // "TX" or "RX" ("RS485" for SB channel 2)
        val data: ByteArray,
        override val timestamp: Long = System.currentTimeMillis(),
        // Fields below are filled from SB frames (SbFrameDecoder); legacy TLVs leave the defaults.
        val channel: Int = -1,           // 0 RS-232 RX (P1.7), 1 RS-232 TX (P1.8), 2 RS-485 (P1.3/4)
        val baud: Int = 0,
        val framingError: Boolean = false,
        val breakDetected: Boolean = false,
        val dropped: Boolean = false,
        val fpgaTimestampUs: Long? = null // µs of the first byte in the run, wraps at 2^32
    ) : ProtocolData()

    /** Battery status from the board's fuel gauge (SB transport 0x10, TLV 0xB0), every ~5 s. */
    data class Battery(
        val uptimeMs: Long,
        val voltageMv: Int,              // 0xFFFF = invalid
        val currentMa: Int,              // + = charging; 0x7FFF = invalid
        val socPercent: Int,             // 0xFF = invalid
        val remainingMah: Int,
        val fullChargeMah: Int,
        val gaugeFlags: Int,
        val state: Int,                  // 0 normal, 1 SOC1 low, 2 SOCF shutting down, 3 on USB, 0xFF gauge invalid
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
