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
        override val timestamp: Long = System.currentTimeMillis(),
        // Fields below are filled from protocol v3 notifications (SbPacketDecoder); mock data leaves the defaults.
        val addressByte: Int? = null,      // raw addr<<1 | R/W, null when the segment has no address (cont_prev)
        val acks: List<Boolean> = emptyList(), // per byte of the segment, address byte first; true = ACK
        val start: Boolean = false,
        val repeatedStart: Boolean = false,
        val stop: Boolean = false,
        val timeout: Boolean = false,
        val contNext: Boolean = false,     // transaction continues in a later segment
        val contPrev: Boolean = false,     // segment continues an earlier one
        val dropped: Boolean = false,
        val partial: Boolean = false,      // last byte incomplete (bits MSB-aligned)
        val fpgaTimestampUs: Long? = null, // µs of the segment's first event, wraps at 2^32
        val seq: Int? = null,               // notification sequence number
        val fpgaTimestampUnwrappedUs: Long? = null // fpgaTimestampUs unwrapped across 2^32 wraps (SbStreamDecoder)
    ) : ProtocolData()

    data class SPI(
        val csPin: Int,
        val mosi: ByteArray,
        val miso: ByteArray,
        val clkFreq: Int = 1000000,
        override val timestamp: Long = System.currentTimeMillis(),
        // Fields below are filled from protocol v3 notifications (SbPacketDecoder); mock data leaves the defaults.
        val cpha: Boolean = false,
        val cpol: Boolean = false,
        val csStart: Boolean = false,      // segment starts at CS falling
        val csEnd: Boolean = false,        // CS rose after the last byte
        val contNext: Boolean = false,
        val contPrev: Boolean = false,
        val dropped: Boolean = false,
        val partial: Boolean = false,
        val lastByteBits: Int = 8,         // valid bits in the last byte (1..7 when partial)
        val fpgaTimestampUs: Long? = null, // µs of the segment's first byte, wraps at 2^32
        val seq: Int? = null,
        val fpgaTimestampUnwrappedUs: Long? = null // fpgaTimestampUs unwrapped across 2^32 wraps (SbStreamDecoder)
    ) : ProtocolData() {
        /** SPI mode 0..3 = CPOL<<1 | CPHA. */
        val mode: Int get() = (if (cpol) 2 else 0) or (if (cpha) 1 else 0)
    }

    data class DigitalIO(
        val pin: Int,
        val state: Boolean, // true = High, false = Low
        override val timestamp: Long = System.currentTimeMillis(),
        // Fields below are filled from protocol v3 notifications (SbPacketDecoder); mock data leaves the defaults.
        // v3 emits one DigitalIO per affected probe (pin = probe number 1..8); every item also carries the
        // full 8-channel snapshot of the record it came from.
        val levels: Int? = null,           // bit i = PROBE(i+1), DIO-8 mode
        val changed: Int? = null,          // bits changed since the previous record
        val heartbeat: Boolean = false,    // periodic sample, no change
        val dropped: Boolean = false,
        val risingEdges: Long? = null,     // probe-mode-0 edge counter (TLV 0x31), wraps at 2^32
        val glitchCount: Int? = null,      // probe-mode-0 glitch counter (TLV 0x31)
        val fpgaTimestampUs: Long? = null,
        val seq: Int? = null,
        val fpgaTimestampUnwrappedUs: Long? = null // fpgaTimestampUs unwrapped across 2^32 wraps (SbStreamDecoder)
    ) : ProtocolData()

    data class CAN(
        val id: Int,
        val dlc: Int,
        val data: ByteArray,
        override val timestamp: Long = System.currentTimeMillis(),
        // Fields below are filled from SB frames / v3 notifications (SbPacketDecoder); mock TLVs leave the defaults.
        val extended: Boolean = false,
        val rtr: Boolean = false,
        val crcOk: Boolean = true,
        val ackOk: Boolean = true,
        val errorCode: Int = 0,          // 0 none, 1 stuff, 2 crc, 3 form, 4 ack, 5 unattributed, 6 stuck-dominant
        val dropped: Boolean = false,    // records were lost before this one
        val fpgaTimestamp: Long? = null, // FPGA bit-time counter (= µs at 1 Mbit/s), wraps at 2^32
        val seq: Int? = null,             // notification sequence number (protocol v3)
        val fpgaTimestampUnwrapped: Long? = null // fpgaTimestamp unwrapped across 2^32 wraps (SbStreamDecoder)
    ) : ProtocolData()

    data class UART(
        val direction: String, // "TX" or "RX" ("RS485" for SB channel 2)
        val data: ByteArray,
        override val timestamp: Long = System.currentTimeMillis(),
        // Fields below are filled from SB frames / v3 notifications (SbPacketDecoder); mock TLVs leave the defaults.
        val channel: Int = -1,           // 0 RS-232 RX (P1.7), 1 RS-232 TX (P1.8), 2 RS-485 (P1.3/4)
        val baud: Int = 0,
        val framingError: Boolean = false,
        val breakDetected: Boolean = false,
        val dropped: Boolean = false,
        val fpgaTimestampUs: Long? = null, // µs of the first byte in the run, wraps at 2^32
        val seq: Int? = null,               // notification sequence number (protocol v3)
        val fpgaTimestampUnwrappedUs: Long? = null // fpgaTimestampUs unwrapped across 2^32 wraps (SbStreamDecoder)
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
