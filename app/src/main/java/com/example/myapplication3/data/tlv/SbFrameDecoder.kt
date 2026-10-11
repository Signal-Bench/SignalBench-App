package com.example.myapplication3.data.tlv

import com.example.myapplication3.data.model.ProtocolData

/**
 * Decoder for "SB" frames, the format the SignalBench ESP32 firmware sends in each BLE
 * notification (Microcontroller repo, TRANSPORT_DECODING_REFERENCE.md, plus the CAN/UART/battery
 * additions from the board bring-up contract).
 *
 * Frame = 8-byte header + TLVs:
 *   0-1  0x53 0x42 ("SB")
 *   2    version (0x01)
 *   3    flags: bit0 overflow occurred, bit1 data dropped
 *   4-5  sequence number, little-endian (per transport)
 *   6-7  total length of all TLVs that follow, little-endian
 * TLV = type (1 byte), length (1 byte), value. Unknown types are skipped.
 *
 * One BLE notification carries exactly one whole frame, so frames are decoded per notification;
 * there is no stream reassembly here.
 *
 * Pure Kotlin (no Android imports) so it can be unit-tested on the JVM.
 */
object SbFrameDecoder {
    const val MAGIC0 = 0x53
    const val MAGIC1 = 0x42
    const val HEADER_LEN = 8

    // 0x01 Transport values
    const val TRANSPORT_I2C = 0x00
    const val TRANSPORT_SPI = 0x01
    const val TRANSPORT_DIO = 0x02
    const val TRANSPORT_CAN = 0x03
    const val TRANSPORT_UART = 0x04
    const val TRANSPORT_SYSTEM = 0x10

    // TLV types
    const val T_TRANSPORT = 0x01
    const val T_OVERFLOW = 0x03
    const val T_CAN_ID = 0x40
    const val T_CAN_DLC = 0x41
    const val T_CAN_DATA = 0x42
    const val T_CAN_STATUS = 0x43
    const val T_CAN_TIMESTAMP = 0x44
    const val T_UART_BAUD = 0x50
    const val T_UART_DATA = 0x51
    const val T_UART_CHANNEL = 0x52
    const val T_UART_STATUS = 0x53
    const val T_UART_TIMESTAMP = 0x54
    const val T_BATTERY = 0xB0

    /** A TLV this decoder did not turn into ProtocolData (other transports, unknown types). */
    data class Tlv(val type: Int, val value: ByteArray) {
        override fun equals(other: Any?): Boolean =
            other is Tlv && type == other.type && value.contentEquals(other.value)
        override fun hashCode(): Int = 31 * type + value.contentHashCode()
    }

    data class Frame(
        val version: Int,
        val flags: Int,
        val sequence: Int,
        val transport: Int?,          // null if the frame carried no 0x01 TLV
        val overflowCount: Int?,      // 0x03 value (records dropped), if present
        val items: List<ProtocolData>,
        val otherTlvs: List<Tlv>      // left for the caller (e.g. I2C/SPI/DIO frames)
    )

    /** True if [bytes] starts with an SB header. Cheap check used to route notifications. */
    fun isSbFrame(bytes: ByteArray): Boolean =
        bytes.size >= HEADER_LEN &&
            (bytes[0].toInt() and 0xFF) == MAGIC0 &&
            (bytes[1].toInt() and 0xFF) == MAGIC1

    /**
     * Decodes one SB frame. Returns null if the header is wrong, the length field does not match
     * the bytes received, or a TLV runs past the end (a corrupt or truncated notification is
     * dropped whole rather than half-decoded).
     */
    fun decode(bytes: ByteArray, now: Long = System.currentTimeMillis()): Frame? {
        if (!isSbFrame(bytes)) return null
        val version = u8(bytes, 2)
        val flags = u8(bytes, 3)
        val sequence = u16le(bytes, 4)
        val tlvLen = u16le(bytes, 6)
        if (HEADER_LEN + tlvLen != bytes.size) return null

        // Pass 1: split into TLVs, validating bounds before building anything.
        val tlvs = ArrayList<Tlv>()
        var i = HEADER_LEN
        while (i < bytes.size) {
            if (i + 2 > bytes.size) return null
            val type = u8(bytes, i)
            val len = u8(bytes, i + 1)
            if (i + 2 + len > bytes.size) return null
            tlvs.add(Tlv(type, bytes.copyOfRange(i + 2, i + 2 + len)))
            i += 2 + len
        }

        // Pass 2: interpret. The transport TLV may appear anywhere in the frame.
        val transport = tlvs.firstOrNull { it.type == T_TRANSPORT && it.value.size == 1 }
            ?.let { it.value[0].toInt() and 0xFF }
        var overflow: Int? = null
        val items = ArrayList<ProtocolData>()
        val other = ArrayList<Tlv>()
        var can: CanBuilder? = null
        var uart: UartBuilder? = null
        var topLevelBaud = 0

        fun flushCan() { can?.build(now)?.let { items.add(it) }; can = null }
        fun flushUart() { uart?.build(now)?.let { items.add(it) }; uart = null }

        for (t in tlvs) {
            val v = t.value
            when (t.type) {
                T_TRANSPORT -> {}
                T_OVERFLOW -> if (v.size == 2) overflow = u16le(v, 0)

                // CAN record group: starts at 0x40, runs until the next 0x40 or the end.
                T_CAN_ID -> if (v.size == 4) { flushCan(); can = CanBuilder(u32le(v, 0)) }
                T_CAN_DLC -> if (v.size == 1) can?.dlc = u8(v, 0)
                T_CAN_DATA -> if (can != null) can!!.data = v else other.add(t) // CAN data only inside a 0x40 group
                T_CAN_STATUS -> if (v.size == 2) { can?.status0 = u8(v, 0); can?.status1 = u8(v, 1) }
                T_CAN_TIMESTAMP -> if (v.size == 4) can?.ts = u32le(v, 0)

                // UART run group: starts at 0x52.
                T_UART_CHANNEL -> if (v.size == 1) { flushUart(); uart = UartBuilder(u8(v, 0), topLevelBaud) }
                T_UART_BAUD -> if (v.size == 4) {
                    val b = u32le(v, 0).toInt()
                    if (uart != null) uart!!.baud = b else topLevelBaud = b
                }
                T_UART_TIMESTAMP -> if (v.size == 4) uart?.ts = u32le(v, 0)
                T_UART_DATA -> {
                    // Older partner frames send 0x51 with no 0x52 group: treat as an unchannelled run.
                    if (uart == null) uart = UartBuilder(-1, topLevelBaud)
                    if (uart!!.data != null) { flushUart(); uart = UartBuilder(-1, topLevelBaud) }
                    uart!!.data = v
                }
                T_UART_STATUS -> if (v.size == 1) uart?.status = u8(v, 0)

                T_BATTERY -> if (v.size == 16) items.add(battery(v, now))

                else -> other.add(t)
            }
        }
        flushCan()
        flushUart()
        return Frame(version, flags, sequence, transport, overflow, items, other)
    }

    private class CanBuilder(val rawId: Long) {
        var dlc = 0
        var data: ByteArray = ByteArray(0)
        var status0 = 0x18 // ack_ok | crc_ok when the frame has no 0x43 (older partner frames)
        var status1 = 0
        var ts: Long? = null

        fun build(now: Long): ProtocolData.CAN = ProtocolData.CAN(
            id = (rawId and 0x1FFFFFFFL).toInt(),
            dlc = dlc,
            data = data,
            timestamp = now,
            extended = (status0 and 0x80) != 0 || rawId > 0x7FF,
            rtr = (status0 and 0x40) != 0,
            ackOk = (status0 and 0x10) != 0,
            crcOk = (status0 and 0x08) != 0,
            errorCode = status0 and 0x07,
            dropped = (status1 and 0x03) != 0,
            fpgaTimestamp = ts
        )
    }

    private class UartBuilder(val channel: Int, var baud: Int) {
        var data: ByteArray? = null
        var status = 0
        var ts: Long? = null

        fun build(now: Long): ProtocolData.UART? {
            val d = data ?: return null // a run without data is malformed; drop it
            return ProtocolData.UART(
                direction = when (channel) { 0 -> "RX"; 1 -> "TX"; 2 -> "RS485"; else -> "RX" },
                data = d,
                timestamp = now,
                channel = channel,
                baud = baud,
                framingError = (status and 0x01) != 0,
                breakDetected = (status and 0x02) != 0,
                dropped = (status and 0x04) != 0,
                fpgaTimestampUs = ts
            )
        }
    }

    private fun battery(v: ByteArray, now: Long) = ProtocolData.Battery(
        uptimeMs = u32le(v, 0),
        voltageMv = u16le(v, 4),
        currentMa = s16le(v, 6),
        socPercent = u8(v, 8),
        remainingMah = u16le(v, 9),
        fullChargeMah = u16le(v, 11),
        gaugeFlags = u16le(v, 13),
        state = u8(v, 15),
        timestamp = now
    )

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun u16le(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun s16le(b: ByteArray, i: Int) = u16le(b, i).toShort().toInt()
    private fun u32le(b: ByteArray, i: Int): Long =
        (u8(b, i).toLong()) or (u8(b, i + 1).toLong() shl 8) or
            (u8(b, i + 2).toLong() shl 16) or (u8(b, i + 3).toLong() shl 24)
}
