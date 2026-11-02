package com.example.myapplication3.data.tlv

import com.example.myapplication3.data.model.ProtocolData

/**
 * Decoder for SignalBench protocol v3 BLE notifications on the data characteristic (0x0011),
 * docs/PROTOCOL_V3_CONTRACT.md section 4:
 *
 *   0-1  seq, u16 LE (one counter for every notification, reset to 0 on each connection)
 *   2    battery %, 0..100, 0xFF = unknown (101..254 also treated as unknown)
 *   3    FPGA error bits
 *   4    MCU error bits (0xFF = no protocol selected, whole-byte sentinel)
 *   5    protocol: 00 I2C, 01 SPI, 02 DIO, 03 CAN, 04 UART, FF none (heartbeat = FF with len 0)
 *   6    len = bytes after the header
 *   7..  TLVs (type u8, length u8, value)
 *
 * One notification = one packet = one protocol. Decoding is strict: a notification that breaks a
 * rule is rejected whole ([Result.Rejected] with the reason), never half-decoded. Rejected:
 * fewer than 7 or more than 244 bytes, len != size - 7, a TLV that overruns len, a known TLV with
 * the wrong fixed length, and a group member TLV outside its group (e.g. I2C data before the 0x14
 * segment start). Not rejected: battery 101..254 (reported as unknown, null) and protocol 05..FE
 * (header decoded, every TLV except overflow 0x03 returned as unknown).
 * Unknown TLV types, and types that belong to a different protocol than the header's, are
 * skipped and returned in [Packet.unknownTlvs] (FSR-APP-001).
 *
 * Stateless; [SbStreamDecoder] adds the sequence tracker and I2C address carry-over across
 * notifications. Pure Kotlin (no Android imports) so it can be unit-tested on the JVM.
 */
object SbPacketDecoder {
    const val HEADER_LEN = 7
    const val MAX_PACKET_LEN = 244
    const val BATTERY_UNKNOWN = 0xFF
    const val MCU_NO_PROTOCOL = 0xFF

    // Header protocol byte
    const val PROTOCOL_I2C = 0x00
    const val PROTOCOL_SPI = 0x01
    const val PROTOCOL_DIO = 0x02
    const val PROTOCOL_CAN = 0x03
    const val PROTOCOL_UART = 0x04
    const val PROTOCOL_NONE = 0xFF

    // TLV types
    const val T_OVERFLOW = 0x03
    const val T_I2C_ADDR = 0x10
    const val T_I2C_DATA = 0x11
    const val T_I2C_ACKS = 0x12
    const val T_I2C_STATUS = 0x13
    const val T_I2C_TS = 0x14
    const val T_SPI_MOSI = 0x20
    const val T_SPI_MISO = 0x21
    const val T_SPI_STATUS = 0x22
    const val T_SPI_TS = 0x23
    const val T_SPI_NBITS = 0x24
    const val T_DIO_SAMPLE = 0x30
    const val T_DIO_COUNTER = 0x31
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

    // I2C status (TLV 0x13)
    const val I2C_START = 0x01
    const val I2C_RSTART = 0x02
    const val I2C_STOP = 0x04
    const val I2C_TIMEOUT = 0x08
    const val I2C_CONT_NEXT = 0x10
    const val I2C_DROPPED = 0x20
    const val I2C_PARTIAL = 0x40
    const val I2C_CONT_PREV = 0x80

    // SPI status (TLV 0x22)
    const val SPI_CPHA = 0x01
    const val SPI_CPOL = 0x02
    const val SPI_CS_START = 0x04
    const val SPI_CS_END = 0x08
    const val SPI_CONT_NEXT = 0x10
    const val SPI_DROPPED = 0x20
    const val SPI_PARTIAL = 0x40
    const val SPI_CONT_PREV = 0x80

    /** A TLV this decoder did not interpret (unknown type or another protocol's type). */
    data class Tlv(val type: Int, val value: ByteArray) {
        override fun equals(other: Any?): Boolean =
            other is Tlv && type == other.type && value.contentEquals(other.value)
        override fun hashCode(): Int = 31 * type + value.contentHashCode()
    }

    data class Packet(
        val seq: Int,
        val batteryPercent: Int?,       // null when the board sends 0xFF (or reserved 101..254)
        val fpgaErrorBits: Int,
        val mcuErrorBits: Int,
        val protocol: Int,              // PROTOCOL_*
        val overflowCount: Int?,        // TLV 0x03 (records lost before framing), if present
        val items: List<ProtocolData>,  // every item carries [seq] and its FPGA timestamp
        val unknownTlvs: List<Tlv>,
        val payloadLen: Int
    ) {
        val isHeartbeat: Boolean get() = protocol == PROTOCOL_NONE && payloadLen == 0
        val noProtocolSelected: Boolean get() = mcuErrorBits == MCU_NO_PROTOCOL
        val fpgaErrors: List<String> get() = fpgaErrorNames(fpgaErrorBits)
        val mcuErrors: List<String> get() = mcuErrorNames(mcuErrorBits)
    }

    sealed class Result {
        data class Ok(val packet: Packet) : Result()
        data class Rejected(val reason: String) : Result()
    }

    // Bit meanings, index = bit number (contract section 4).
    private val FPGA_ERROR_NAMES = listOf(
        "Bad SPI-link sync",                                        // 01 SYNC
        "Invalid SPI-link length",                                  // 02 LENGTH
        "SPI-link CRC mismatch",                                    // 04 CRC
        "Control block rejected or probe config not confirmed",     // 08 CONTROL
        "FPGA dropped samples/records",                             // 10 DROPPED
        "Link resynchronization or stream discontinuity",           // 20 LINK_OTHER
        "Capture error (CAN error, UART framing error or break)",   // 40 CAPTURE
        "FPGA/link status unavailable"                              // 80 UNKNOWN
    )

    private val MCU_ERROR_NAMES = listOf(
        "ESP SPI-driver error",                                     // 01 SPI
        "Record parser resync or record queue error",               // 02 RECORDS
        "Records discarded by the ESP",                             // 04 DROPPED
        "BLE notification failure",                                 // 08 BLE
        "Battery gauge unavailable",                                // 10 GAUGE
        "Board expander unavailable or charger fault",              // 20 BOARD
        "Link frame loss",                                          // 40 FRAME_LOSS
        "Reserved MCU error bit 7"
    )

    fun fpgaErrorNames(mask: Int): List<String> = names(mask, FPGA_ERROR_NAMES)
    fun mcuErrorNames(mask: Int): List<String> =
        if (mask == MCU_NO_PROTOCOL) listOf("No protocol selected") else names(mask, MCU_ERROR_NAMES)

    private fun names(mask: Int, table: List<String>): List<String> =
        (0 until 8).filter { (mask shr it) and 1 != 0 }.map { table[it] }

    /** Decodes one notification; null if it is rejected (see [decodeResult] for the reason). */
    fun decode(bytes: ByteArray, now: Long = System.currentTimeMillis()): Packet? =
        (decodeResult(bytes, now) as? Result.Ok)?.packet

    fun decodeResult(bytes: ByteArray, now: Long = System.currentTimeMillis()): Result =
        try {
            Result.Ok(parse(bytes, now))
        } catch (e: Malformed) {
            Result.Rejected(e.message ?: "malformed")
        }

    private class Malformed(msg: String) : Exception(msg)

    private fun fail(msg: String): Nothing = throw Malformed(msg)

    private fun parse(bytes: ByteArray, now: Long): Packet {
        if (bytes.size < HEADER_LEN) fail("shorter than the 7-byte header (${bytes.size})")
        if (bytes.size > MAX_PACKET_LEN) fail("longer than $MAX_PACKET_LEN bytes (${bytes.size})")
        val seq = u16le(bytes, 0)
        val battery = u8(bytes, 2)      // 101..254 (reserved) is reported as unknown, not rejected
        val protocol = u8(bytes, 5)     // 05..FE (reserved): header kept, every TLV left unknown
        val len = u8(bytes, 6)
        if (len != bytes.size - HEADER_LEN) fail("len $len != notification length - 7 (${bytes.size - HEADER_LEN})")

        // Pass 1: split into TLVs, validating bounds before building anything.
        val tlvs = ArrayList<Tlv>()
        var i = HEADER_LEN
        while (i < bytes.size) {
            if (i + 2 > bytes.size) fail("TLV header overruns len at offset $i")
            val type = u8(bytes, i)
            val l = u8(bytes, i + 1)
            if (i + 2 + l > bytes.size) fail("TLV 0x%02X overruns len at offset %d".format(type, i))
            tlvs.add(Tlv(type, bytes.copyOfRange(i + 2, i + 2 + l)))
            i += 2 + l
        }

        // Pass 2: interpret against the header's protocol.
        var overflow: Int? = null
        val unknown = ArrayList<Tlv>()
        val items = ArrayList<ProtocolData>()
        val groups: GroupParser = when (protocol) {
            PROTOCOL_I2C -> I2cParser(seq, now)
            PROTOCOL_SPI -> SpiParser(seq, now)
            PROTOCOL_DIO -> DioParser(seq, now)
            PROTOCOL_CAN -> CanParser(seq, now)
            PROTOCOL_UART -> UartParser(seq, now)
            else -> NoneParser
        }
        for (t in tlvs) {
            if (t.type == T_OVERFLOW) {
                expectLen(t, 2)
                overflow = (overflow ?: 0) + u16le(t.value, 0)
                continue
            }
            if (!groups.accept(t, items)) unknown.add(t)
        }
        groups.finish(items)

        return Packet(
            seq = seq,
            batteryPercent = if (battery > 100) null else battery,
            fpgaErrorBits = u8(bytes, 3),
            mcuErrorBits = u8(bytes, 4),
            protocol = protocol,
            overflowCount = overflow,
            items = items,
            unknownTlvs = unknown,
            payloadLen = len
        )
    }

    private fun expectLen(t: Tlv, n: Int) {
        if (t.value.size != n) fail("TLV 0x%02X length %d, expected %d".format(t.type, t.value.size, n))
    }

    /** Per-protocol TLV grouping. [accept] returns false for a type it does not know (skipped). */
    private interface GroupParser {
        fun accept(t: Tlv, out: MutableList<ProtocolData>): Boolean
        fun finish(out: MutableList<ProtocolData>)
    }

    private object NoneParser : GroupParser {
        override fun accept(t: Tlv, out: MutableList<ProtocolData>) = false
        override fun finish(out: MutableList<ProtocolData>) {}
    }

    // ---- I2C (protocol 00): 14 ts · [10 addr] · [11 data] · 12 acks · 13 status ----

    private class I2cSeg(val ts: Long) {
        var addr: Int? = null
        var data: ByteArray? = null
        var acks: ByteArray? = null
        var status: Int? = null
    }

    private class I2cParser(val seq: Int, val now: Long) : GroupParser {
        var seg: I2cSeg? = null

        override fun accept(t: Tlv, out: MutableList<ProtocolData>): Boolean {
            val v = t.value
            when (t.type) {
                T_I2C_TS -> { expectLen(t, 4); finish(out); seg = I2cSeg(u32le(v, 0)) }
                T_I2C_ADDR -> { expectLen(t, 1); val s = member(t); if (s.addr != null) dup(t); s.addr = u8(v, 0) }
                T_I2C_DATA -> { val s = member(t); if (s.data != null) dup(t); s.data = v }
                T_I2C_ACKS -> { val s = member(t); if (s.acks != null) dup(t); s.acks = v }
                T_I2C_STATUS -> { expectLen(t, 1); val s = member(t); if (s.status != null) dup(t); s.status = u8(v, 0) }
                else -> return false
            }
            return true
        }

        private fun member(t: Tlv) = seg ?: fail("I2C TLV 0x%02X outside a 0x14 segment".format(t.type))

        override fun finish(out: MutableList<ProtocolData>) {
            val s = seg ?: return
            seg = null
            val status = s.status ?: fail("I2C segment without 0x13 status")
            val data = s.data ?: ByteArray(0)
            val nBytes = (if (s.addr != null) 1 else 0) + data.size
            val bitmap = s.acks ?: if (nBytes == 0) ByteArray(0) else fail("I2C segment without 0x12 ack bitmap")
            if (bitmap.size != (nBytes + 7) / 8) fail("I2C ack bitmap ${bitmap.size} bytes for $nBytes bytes")
            val acks = List(nBytes) { i -> (u8(bitmap, i / 8) shr (i % 8)) and 1 != 0 }
            val addr = s.addr
            out.add(
                ProtocolData.I2C(
                    address = addr?.let { it ushr 1 } ?: -1,
                    operation = when { addr == null -> "Data"; addr and 1 != 0 -> "Read"; else -> "Write" },
                    data = data,
                    ack = acks.all { it },
                    timestamp = now,
                    addressByte = addr,
                    acks = acks,
                    start = status and I2C_START != 0,
                    repeatedStart = status and I2C_RSTART != 0,
                    stop = status and I2C_STOP != 0,
                    timeout = status and I2C_TIMEOUT != 0,
                    contNext = status and I2C_CONT_NEXT != 0,
                    contPrev = status and I2C_CONT_PREV != 0,
                    dropped = status and I2C_DROPPED != 0,
                    partial = status and I2C_PARTIAL != 0,
                    fpgaTimestampUs = s.ts,
                    seq = seq
                )
            )
        }
    }

    // ---- SPI (protocol 01): 23 ts · 20 MOSI · 21 MISO · 22 status · [24 nbits] ----

    private class SpiSeg(val ts: Long) {
        var mosi: ByteArray? = null
        var miso: ByteArray? = null
        var status: Int? = null
        var nbits: Int? = null
    }

    private class SpiParser(val seq: Int, val now: Long) : GroupParser {
        var seg: SpiSeg? = null

        override fun accept(t: Tlv, out: MutableList<ProtocolData>): Boolean {
            val v = t.value
            when (t.type) {
                T_SPI_TS -> { expectLen(t, 4); finish(out); seg = SpiSeg(u32le(v, 0)) }
                T_SPI_MOSI -> { val s = member(t); if (s.mosi != null) dup(t); s.mosi = v }
                T_SPI_MISO -> { val s = member(t); if (s.miso != null) dup(t); s.miso = v }
                T_SPI_STATUS -> { expectLen(t, 1); val s = member(t); if (s.status != null) dup(t); s.status = u8(v, 0) }
                T_SPI_NBITS -> { expectLen(t, 1); val s = member(t); if (s.nbits != null) dup(t); s.nbits = u8(v, 0) }
                else -> return false
            }
            return true
        }

        private fun member(t: Tlv) = seg ?: fail("SPI TLV 0x%02X outside a 0x23 segment".format(t.type))

        override fun finish(out: MutableList<ProtocolData>) {
            val s = seg ?: return
            seg = null
            val mosi = s.mosi ?: fail("SPI segment without 0x20 MOSI")
            val miso = s.miso ?: fail("SPI segment without 0x21 MISO")
            if (mosi.size != miso.size) fail("SPI MOSI ${mosi.size} bytes != MISO ${miso.size} bytes")
            val status = s.status ?: fail("SPI segment without 0x22 status")
            val partial = status and SPI_PARTIAL != 0
            val nbits = s.nbits
            if (partial && (nbits == null || nbits !in 1..7)) fail("SPI partial segment needs 0x24 nbits 1..7")
            if (!partial && nbits != null) fail("SPI 0x24 nbits on a segment not marked partial")
            out.add(
                ProtocolData.SPI(
                    csPin = 0,
                    mosi = mosi,
                    miso = miso,
                    timestamp = now,
                    cpha = status and SPI_CPHA != 0,
                    cpol = status and SPI_CPOL != 0,
                    csStart = status and SPI_CS_START != 0,
                    csEnd = status and SPI_CS_END != 0,
                    contNext = status and SPI_CONT_NEXT != 0,
                    contPrev = status and SPI_CONT_PREV != 0,
                    dropped = status and SPI_DROPPED != 0,
                    partial = partial,
                    lastByteBits = nbits ?: 8,
                    fpgaTimestampUs = s.ts,
                    seq = seq
                )
            )
        }
    }

    // ---- DIO (protocol 02): 30 07 flags levels changed ts32 | 31 0A flags glitch rise32 ts32 ----

    /** Probe number of the mode-0 edge counter (P1.10 = PROBE2). */
    const val COUNTER_PROBE = 2

    private class DioParser(val seq: Int, val now: Long) : GroupParser {
        override fun accept(t: Tlv, out: MutableList<ProtocolData>): Boolean {
            val v = t.value
            when (t.type) {
                T_DIO_SAMPLE -> {
                    expectLen(t, 7)
                    val flags = u8(v, 0)
                    val levels = u8(v, 1)
                    val changed = u8(v, 2)
                    val ts = u32le(v, 3)
                    val heartbeat = flags and 0x01 != 0
                    // Changed probes get one item each; a heartbeat (or a record with no change bits)
                    // is a snapshot, so every probe gets an item.
                    val mask = if (heartbeat || changed == 0) 0xFF else changed
                    for (bit in 0 until 8) {
                        if (mask and (1 shl bit) == 0) continue
                        out.add(
                            ProtocolData.DigitalIO(
                                pin = bit + 1,
                                state = levels and (1 shl bit) != 0,
                                timestamp = now,
                                levels = levels,
                                changed = changed,
                                heartbeat = heartbeat,
                                dropped = flags and 0x02 != 0,
                                fpgaTimestampUs = ts,
                                seq = seq
                            )
                        )
                    }
                }
                T_DIO_COUNTER -> {
                    expectLen(t, 10)
                    val flags = u8(v, 0)
                    out.add(
                        ProtocolData.DigitalIO(
                            pin = COUNTER_PROBE,
                            state = flags and 0x01 != 0,
                            timestamp = now,
                            dropped = flags and 0x02 != 0,
                            glitchCount = u8(v, 1),
                            risingEdges = u32le(v, 2),
                            fpgaTimestampUs = u32le(v, 6),
                            seq = seq
                        )
                    )
                }
                else -> return false
            }
            return true
        }

        override fun finish(out: MutableList<ProtocolData>) {}
    }

    // ---- CAN (protocol 03): 40 id · 41 dlc · [42 data] · 43 status · 44 ts ----

    private class CanFrame(val rawId: Long) {
        var dlc: Int? = null
        var data: ByteArray? = null
        var status0 = 0x18 // ack_ok | crc_ok when the group has no 0x43
        var status1 = 0
        var hasStatus = false
        var ts: Long? = null
    }

    private class CanParser(val seq: Int, val now: Long) : GroupParser {
        var f: CanFrame? = null

        override fun accept(t: Tlv, out: MutableList<ProtocolData>): Boolean {
            val v = t.value
            when (t.type) {
                T_CAN_ID -> { expectLen(t, 4); finish(out); f = CanFrame(u32le(v, 0)) }
                T_CAN_DLC -> { expectLen(t, 1); val c = member(t); if (c.dlc != null) dup(t); c.dlc = u8(v, 0) }
                T_CAN_DATA -> { val c = member(t); if (c.data != null) dup(t); c.data = v }
                T_CAN_STATUS -> {
                    expectLen(t, 2); val c = member(t); if (c.hasStatus) dup(t)
                    c.hasStatus = true; c.status0 = u8(v, 0); c.status1 = u8(v, 1)
                }
                T_CAN_TIMESTAMP -> { expectLen(t, 4); val c = member(t); if (c.ts != null) dup(t); c.ts = u32le(v, 0) }
                else -> return false
            }
            return true
        }

        private fun member(t: Tlv) = f ?: fail("CAN TLV 0x%02X outside a 0x40 group".format(t.type))

        override fun finish(out: MutableList<ProtocolData>) {
            val c = f ?: return
            f = null
            out.add(
                ProtocolData.CAN(
                    id = (c.rawId and 0x1FFFFFFFL).toInt(),
                    dlc = c.dlc ?: 0,
                    data = c.data ?: ByteArray(0),
                    timestamp = now,
                    extended = (c.status0 and 0x80) != 0 || c.rawId > 0x7FF,
                    rtr = (c.status0 and 0x40) != 0,
                    ackOk = (c.status0 and 0x10) != 0,
                    crcOk = (c.status0 and 0x08) != 0,
                    errorCode = c.status0 and 0x07,
                    dropped = (c.status1 and 0x03) != 0,
                    fpgaTimestamp = c.ts,
                    seq = seq
                )
            )
        }
    }

    // ---- UART (protocol 04): 52 chan · 50 baud · 54 ts · 51 bytes · [53 status] ----

    private class UartRun(val channel: Int) {
        var baud: Int? = null
        var ts: Long? = null
        var data: ByteArray? = null
        var status: Int? = null
    }

    private class UartParser(val seq: Int, val now: Long) : GroupParser {
        var r: UartRun? = null

        override fun accept(t: Tlv, out: MutableList<ProtocolData>): Boolean {
            val v = t.value
            when (t.type) {
                T_UART_CHANNEL -> { expectLen(t, 1); finish(out); r = UartRun(u8(v, 0)) }
                T_UART_BAUD -> { expectLen(t, 4); val u = member(t); if (u.baud != null) dup(t); u.baud = u32le(v, 0).toInt() }
                T_UART_TIMESTAMP -> { expectLen(t, 4); val u = member(t); if (u.ts != null) dup(t); u.ts = u32le(v, 0) }
                T_UART_DATA -> { val u = member(t); if (u.data != null) dup(t); u.data = v }
                T_UART_STATUS -> { expectLen(t, 1); val u = member(t); if (u.status != null) dup(t); u.status = u8(v, 0) }
                else -> return false
            }
            return true
        }

        private fun member(t: Tlv) = r ?: fail("UART TLV 0x%02X outside a 0x52 run".format(t.type))

        override fun finish(out: MutableList<ProtocolData>) {
            val u = r ?: return
            r = null
            val d = u.data ?: fail("UART run without 0x51 data")
            val status = u.status ?: 0
            out.add(
                ProtocolData.UART(
                    direction = when (u.channel) { 0 -> "RX"; 1 -> "TX"; 2 -> "RS485"; else -> "RX" },
                    data = d,
                    timestamp = now,
                    channel = u.channel,
                    baud = u.baud ?: 0,
                    framingError = (status and 0x01) != 0,
                    breakDetected = (status and 0x02) != 0,
                    dropped = (status and 0x04) != 0,
                    fpgaTimestampUs = u.ts,
                    seq = seq
                )
            )
        }
    }

    private fun dup(t: Tlv): Nothing = fail("duplicate TLV 0x%02X in one group".format(t.type))

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun u16le(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun u32le(b: ByteArray, i: Int): Long =
        (u8(b, i).toLong()) or (u8(b, i + 1).toLong() shl 8) or
            (u8(b, i + 2).toLong() shl 16) or (u8(b, i + 3).toLong() shl 24)
}
