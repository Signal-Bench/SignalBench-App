package com.example.myapplication3.data.model

import java.util.concurrent.atomic.AtomicLong

private val idGenerator = AtomicLong(0)

sealed class ProtocolData {
    abstract val timestamp: Long
    open val stableId: Long = idGenerator.getAndIncrement()

    data class I2C(
        val address: Int,
        val operation: String, // "Read" or "Write"
        val data: ByteArray,
        val ack: Boolean = true,
        override val timestamp: Long = System.currentTimeMillis(),
        // V5 fields (TLV group 20-24); legacy decoders leave the defaults.
        val addressAck: Boolean? = null,   // null = not reported
        val dataAcks: List<Boolean>? = null, // one per data byte, true = ACK; null = not reported
        val repeatedStart: Boolean = false,
        val stopSeen: Boolean = false,
        val timeout: Boolean = false,
        val dropped: Boolean = false,
        val cont: Boolean = false,         // continues a transaction split at 8 bytes
        val fpgaTimestampUs: Long? = null
    ) : ProtocolData() {
        val isRead: Boolean get() = operation == "Read"
        /** ACK (true) / NACK (false) of data byte [i], or null when not reported. */
        fun dataAck(i: Int): Boolean? = dataAcks?.getOrNull(i)
    }

    data class SPI(
        val csPin: Int,
        val mosi: ByteArray,
        val miso: ByteArray,
        val clkFreq: Int = 1000000,
        override val timestamp: Long = System.currentTimeMillis(),
        // V5 fields (TLV group 60-63)
        val csEnded: Boolean = false,      // transaction complete (CS released)
        val cont: Boolean = false,         // continues a transfer split at 8 bytes
        val dropped: Boolean = false,
        val fpgaTimestampUs: Long? = null
    ) : ProtocolData()

    /**
     * V5 DIO group (TLV 30-32): levels of all channels, which channels changed, FPGA µs timestamp.
     * Bit n = IDC(n+1); bit 1 (IDC2) is always 0. edgeMask 0 = starting snapshot.
     */
    data class Dio(
        val levels: Int,
        val edgeMask: Int,
        val fpgaTimestampUs: Long?,
        override val timestamp: Long = System.currentTimeMillis(),
        override val stableId: Long = idGenerator.getAndIncrement()
    ) : ProtocolData() {
        fun level(bit: Int): Boolean = (levels shr bit) and 1 == 1
        fun changed(bit: Int): Boolean = (edgeMask shr bit) and 1 == 1
        val isSnapshot: Boolean get() = edgeMask == 0
    }

    data class DigitalIO(
        val pin: Int,
        val state: Boolean, // true = High, false = Low
        override val timestamp: Long = System.currentTimeMillis(),
        val fpgaTimestampUs: Long? = null // V5: board µs time of the DIO group this pin came from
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
        val fpgaTimestamp: Long? = null  // V5: FPGA µs counter (reset at capture start), wraps at 2^32
    ) : ProtocolData()

    data class UART(
        val direction: String, // "TX" or "RX" ("RS485" for SB channel 2)
        val data: ByteArray,
        override val timestamp: Long = System.currentTimeMillis(),
        // Fields below are filled from SB frames (SbFrameDecoder); legacy TLVs leave the defaults.
        val channel: Int = -1,           // V5: TLV 52 line, 0 RX, 1 TX (interface comes from UART_SRC)
        val baud: Int = 0,
        val framingError: Boolean = false,
        val breakDetected: Boolean = false,
        val dropped: Boolean = false,
        val fpgaTimestampUs: Long? = null, // µs of the first byte in the run, wraps at 2^32
        val parityError: Boolean = false,  // V5: TLV 53 bit 3
        /** TLV 55: byte k/8, bit k%8 is data bit 8 of byte k. Empty when the run is 8-bit. */
        val ninthBits: List<Int> = emptyList()
    ) : ProtocolData() {
        /** 0 RX, 1 TX (V5 channel TLV); -1 when unknown. */
        val line: Int get() = channel

        /** Data bit 8 of byte [index], from TLV 55. False when the mask doesn't cover it. */
        fun ninthBit(index: Int): Boolean {
            if (index < 0) return false
            val byte = ninthBits.getOrNull(index / 8) ?: return false
            return (byte shr (index % 8)) and 1 == 1
        }
    }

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
