package com.example.myapplication3.v5

import com.example.myapplication3.data.model.ProtocolData
import com.example.myapplication3.data.tlv.StatusPacketDecoder

/**
 * V5 BLE data packet decoder (notes/V5_MCU_APP_SPEC.md M7, M9).
 *
 * Packet = 5-byte header ([battery %][FPGA errors][MCU errors][protocol][payload len]) + payload.
 * The header is validated by [StatusPacketDecoder.decode]. The payload is a run of TLV groups,
 * one group per FPGA record; the protocol byte says which tag set applies:
 *
 *   CAN  (03)  40 ID LE32 (starts) · 41 DLC · 42 data · 43 status (2) · 44 timestamp µs LE32
 *   UART (04)  52 line 0 RX / 1 TX (starts) · 50 baud LE32 · 54 timestamp µs LE32 · 51 data ·
 *              [55 bit8 mask: bit k = data bit 8 of byte k, only when any is set] ·
 *              [53 status]: bit0 framing, bit1 break, bit2 prior loss, bit3 parity error
 *   DIO  (02)  30 levels (starts) · 31 edge mask · 32 timestamp µs LE32. 12 B/group.
 *              A notification payload is at most 239 B, so 19 groups (228 B).
 *   I2C  (00)  20 (addr<<1)|R/W (starts; bit 0 = read; this is the only R/W) · [21 data] ·
 *              22 ACK LE16 (bit 8 = address ACK, bit k = data byte k, 1 = ACK) ·
 *              23 status (bit6 rep. START, bit5 STOP, bit4 timeout, bit3 prior loss, bit2 CONT;
 *              bit 7 is not R/W) · 24 timestamp µs LE32
 *   SPI  (01)  60 MOSI (starts, length may be 0) · 61 MISO · 62 status
 *              (bit7 CS ended, bit6 CONT, bit3 prior loss) · 63 timestamp µs LE32
 *   any        03 overflow: dropped-record count LE16, before the groups
 *
 * Unknown tags are skipped. A TLV that runs past the end makes the whole packet invalid (null):
 * a truncated notification is dropped rather than half-decoded. Groups without their starting tag
 * are ignored, except UART 51 without 52 (older firmware), decoded as an unknown line (-1).
 *
 * Pure Kotlin (no Android imports).
 */
object V5PacketDecoder {
    // Tags
    const val T_OVERFLOW = 0x03
    const val T_I2C_ADDR = 0x20
    const val T_I2C_DATA = 0x21
    const val T_I2C_ACK = 0x22
    const val T_I2C_STATUS = 0x23
    const val T_I2C_TS = 0x24
    const val T_DIO_LEVELS = 0x30
    const val T_DIO_EDGES = 0x31
    const val T_DIO_TS = 0x32
    const val T_CAN_ID = 0x40
    const val T_CAN_DLC = 0x41
    const val T_CAN_DATA = 0x42
    const val T_CAN_STATUS = 0x43
    const val T_CAN_TS = 0x44
    const val T_UART_BAUD = 0x50
    const val T_UART_DATA = 0x51
    const val T_UART_LINE = 0x52
    const val T_UART_STATUS = 0x53
    const val T_UART_TS = 0x54
    const val T_UART_BIT8 = 0x55
    const val T_SPI_MOSI = 0x60
    const val T_SPI_MISO = 0x61
    const val T_SPI_STATUS = 0x62
    const val T_SPI_TS = 0x63

    // I2C status (TLV 23). R/W lives in TLV 20, not here (MCU strips FPGA bit 7).
    const val I2C_F_RSTART = 0x40
    const val I2C_F_STOP = 0x20
    const val I2C_F_TIMEOUT = 0x10
    const val I2C_F_DROPPED = 0x08
    const val I2C_F_CONT = 0x04

    // SPI status (FPGA SPI record flags byte)
    const val SPI_F_CS_ENDED = 0x80
    const val SPI_F_CONT = 0x40
    const val SPI_F_DROPPED = 0x08

    // UART status
    const val UART_S_FRAMING = 0x01
    const val UART_S_BREAK = 0x02
    const val UART_S_LOSS = 0x04
    const val UART_S_PARITY = 0x08

    data class Tlv(val type: Int, val value: ByteArray)

    data class Packet(
        val header: StatusPacketDecoder.Packet,
        val protocol: Protocol?,            // null when the header says FF (none selected)
        val records: List<ProtocolData>,
        val overflowCount: Int?
    ) {
        val batteryPercent: Int? get() = header.batteryPercent
        val fpgaErrorBits: Int get() = header.fpgaErrorBits
        val mcuErrorBits: Int get() = header.mcuErrorBits
    }

    /** Decodes one notification. Null when the header or TLV framing is invalid. */
    fun decode(bytes: ByteArray, now: Long = System.currentTimeMillis()): Packet? {
        val header = StatusPacketDecoder.decode(bytes) ?: return null
        val protocol = Protocol.fromCode(header.transport)
        if (protocol == null) return Packet(header, null, emptyList(), null) // FF: payload is opaque
        val tlvs = splitTlvs(header.payload) ?: return null
        var overflow: Int? = null
        val records = ArrayList<ProtocolData>()
        tlvs.filter { it.type == T_OVERFLOW && it.value.size == 2 }.forEach { overflow = u16le(it.value, 0) }
        when (protocol) {
            Protocol.CAN -> decodeCan(tlvs, now, records)
            Protocol.UART -> decodeUart(tlvs, now, records)
            Protocol.DIO -> decodeDio(tlvs, now, records)
            Protocol.I2C -> decodeI2c(tlvs, now, records)
            Protocol.SPI -> decodeSpi(tlvs, now, records)
        }
        return Packet(header, protocol, joinContinuations(records), overflow)
    }

    /**
     * I2C/SPI transactions longer than 8 bytes arrive as several groups, the later ones flagged
     * CONT. Within one packet, a CONT group is appended to the group before it (data, ACKs, flags
     * of the last part; timestamp of the first). A CONT group with nothing before it in this packet
     * is kept as it is (still flagged [cont]).
     */
    fun joinContinuations(records: List<ProtocolData>): List<ProtocolData> {
        val out = ArrayList<ProtocolData>(records.size)
        for (r in records) {
            val prev = out.lastOrNull()
            when {
                r is ProtocolData.I2C && r.cont && prev is ProtocolData.I2C && prev.address == r.address && !prev.stopSeen -> {
                    val acks = if (prev.dataAcks != null || r.dataAcks != null)
                        (prev.dataAcks ?: List(prev.data.size) { true }) + (r.dataAcks ?: List(r.data.size) { true }) else null
                    out[out.size - 1] = prev.copy(
                        data = prev.data + r.data, dataAcks = acks,
                        ack = prev.ack && r.ack, stopSeen = r.stopSeen, timeout = prev.timeout || r.timeout,
                        dropped = prev.dropped || r.dropped
                    )
                }
                r is ProtocolData.SPI && r.cont && prev is ProtocolData.SPI && !prev.csEnded -> {
                    out[out.size - 1] = prev.copy(
                        mosi = prev.mosi + r.mosi, miso = prev.miso + r.miso,
                        csEnded = r.csEnded, dropped = prev.dropped || r.dropped
                    )
                }
                else -> out.add(r)
            }
        }
        return out
    }

    /** Splits a payload into TLVs; null if one runs past the end. */
    fun splitTlvs(payload: ByteArray): List<Tlv>? {
        val out = ArrayList<Tlv>()
        var i = 0
        while (i < payload.size) {
            if (i + 2 > payload.size) return null
            val type = u8(payload, i)
            val len = u8(payload, i + 1)
            if (i + 2 + len > payload.size) return null
            out.add(Tlv(type, payload.copyOfRange(i + 2, i + 2 + len)))
            i += 2 + len
        }
        return out
    }

    private fun decodeCan(tlvs: List<Tlv>, now: Long, out: MutableList<ProtocolData>) {
        var id: Long? = null
        var dlc = 0
        var data = ByteArray(0)
        var s0 = 0x18
        var s1 = 0
        var ts: Long? = null
        fun flush() {
            val raw = id ?: return
            out.add(
                ProtocolData.CAN(
                    id = (raw and 0x1FFFFFFFL).toInt(), dlc = dlc, data = data, timestamp = now,
                    extended = (s0 and 0x80) != 0 || raw > 0x7FF, rtr = (s0 and 0x40) != 0,
                    ackOk = (s0 and 0x10) != 0, crcOk = (s0 and 0x08) != 0, errorCode = s0 and 0x07,
                    dropped = (s1 and 0x03) != 0, fpgaTimestamp = ts
                )
            )
            id = null
        }
        for (t in tlvs) {
            val v = t.value
            when (t.type) {
                T_CAN_ID -> if (v.size == 4) { flush(); id = u32le(v, 0); dlc = 0; data = ByteArray(0); s0 = 0x18; s1 = 0; ts = null }
                T_CAN_DLC -> if (v.size == 1 && id != null) dlc = u8(v, 0).coerceAtMost(8)
                T_CAN_DATA -> if (id != null) data = if (v.size > 8) v.copyOf(8) else v
                T_CAN_STATUS -> if (v.size == 2 && id != null) { s0 = u8(v, 0); s1 = u8(v, 1) }
                T_CAN_TS -> if (v.size == 4 && id != null) ts = u32le(v, 0)
            }
        }
        flush()
    }

    private fun decodeUart(tlvs: List<Tlv>, now: Long, out: MutableList<ProtocolData>) {
        var open = false
        var line = -1
        var baud = 0
        var topBaud = 0
        var data: ByteArray? = null
        var status = 0
        var ts: Long? = null
        var bit8 = ByteArray(0)
        fun flush() {
            if (open) data?.let { d ->
                out.add(
                    ProtocolData.UART(
                        direction = when (line) { 0 -> "RX"; 1 -> "TX"; else -> "RX" },
                        data = d, timestamp = now, channel = line, baud = baud,
                        framingError = status and UART_S_FRAMING != 0,
                        breakDetected = status and UART_S_BREAK != 0,
                        dropped = status and UART_S_LOSS != 0,
                        fpgaTimestampUs = ts,
                        parityError = status and UART_S_PARITY != 0,
                        ninthBits = bit8.map { it.toInt() and 0xFF }
                    )
                )
            }
            open = false
        }
        fun start(l: Int) { flush(); open = true; line = l; baud = topBaud; data = null; status = 0; ts = null; bit8 = ByteArray(0) }
        for (t in tlvs) {
            val v = t.value
            when (t.type) {
                T_UART_LINE -> if (v.size == 1) start(u8(v, 0))
                T_UART_BAUD -> if (v.size == 4) { val b = u32le(v, 0).toInt(); if (open) baud = b else topBaud = b }
                T_UART_TS -> if (v.size == 4 && open) ts = u32le(v, 0)
                T_UART_DATA -> {
                    if (!open || data != null) start(if (open) line else -1)
                    data = v
                }
                T_UART_STATUS -> if (v.size == 1 && open) status = u8(v, 0)
                T_UART_BIT8 -> if (open) bit8 = v
            }
        }
        flush()
    }

    private fun decodeDio(tlvs: List<Tlv>, now: Long, out: MutableList<ProtocolData>) {
        var levels: Int? = null
        var edges = 0
        var ts: Long? = null
        fun flush() {
            val l = levels ?: return
            out.add(ProtocolData.Dio(levels = l and 0xFD, edgeMask = edges and 0xFD, fpgaTimestampUs = ts, timestamp = now))
            levels = null
        }
        for (t in tlvs) {
            val v = t.value
            when (t.type) {
                T_DIO_LEVELS -> if (v.size == 1) { flush(); levels = u8(v, 0); edges = 0; ts = null }
                T_DIO_EDGES -> if (v.size == 1 && levels != null) edges = u8(v, 0)
                T_DIO_TS -> if (v.size == 4 && levels != null) ts = u32le(v, 0)
            }
        }
        flush()
    }

    private fun decodeI2c(tlvs: List<Tlv>, now: Long, out: MutableList<ProtocolData>) {
        var addrByte: Int? = null
        var rwFromAddr = false
        var data = ByteArray(0)
        var ack: Int? = null
        var flags = 0
        var ts: Long? = null
        fun flush() {
            val a = addrByte ?: return
            val read = rwFromAddr // TLV 20 bit 0. TLV 23 does not carry R/W.
            out.add(
                ProtocolData.I2C(
                    address = a, operation = if (read) "Read" else "Write", data = data,
                    ack = ack?.let { bits -> (0 until data.size).all { (bits shr it) and 1 == 1 } && (bits shr 8) and 1 == 1 } ?: true,
                    timestamp = now,
                    addressAck = ack?.let { (it shr 8) and 1 == 1 },
                    dataAcks = ack?.let { bits -> List(data.size.coerceAtMost(8)) { (bits shr it) and 1 == 1 } },
                    repeatedStart = flags and I2C_F_RSTART != 0, stopSeen = flags and I2C_F_STOP != 0,
                    timeout = flags and I2C_F_TIMEOUT != 0, dropped = flags and I2C_F_DROPPED != 0,
                    cont = flags and I2C_F_CONT != 0, fpgaTimestampUs = ts
                )
            )
            addrByte = null
        }
        fun start(addr: Int, rw: Boolean) {
            flush(); addrByte = addr; rwFromAddr = rw
            data = ByteArray(0); ack = null; flags = 0; ts = null
        }
        for (t in tlvs) {
            val v = t.value
            when (t.type) {
                T_I2C_ADDR -> when (v.size) {
                    1 -> start(u8(v, 0) shr 1, u8(v, 0) and 1 == 1)
                    2 -> start(u8(v, 0) and 0x7F, u8(v, 1) and 1 == 1)
                }
                T_I2C_DATA -> if (addrByte != null) data = v
                // Canonical: LE16, bit 8 = address ACK, bit k = data byte k. A 1-byte value is data ACKs only.
                T_I2C_ACK -> if (addrByte != null) ack = when (v.size) { 2 -> u16le(v, 0) and 0x1FF; 1 -> u8(v, 0) or 0x100; else -> ack }
                T_I2C_STATUS -> if (v.size == 1 && addrByte != null) flags = u8(v, 0)
                T_I2C_TS -> if (v.size == 4 && addrByte != null) ts = u32le(v, 0)
            }
        }
        flush()
    }


    private fun decodeSpi(tlvs: List<Tlv>, now: Long, out: MutableList<ProtocolData>) {
        var open = false
        var mosi = ByteArray(0)
        var miso = ByteArray(0)
        var flags = 0
        var ts: Long? = null
        fun flush() {
            if (!open) return
            out.add(
                ProtocolData.SPI(
                    csPin = 0, mosi = mosi, miso = miso, timestamp = now,
                    csEnded = flags and SPI_F_CS_ENDED != 0, cont = flags and SPI_F_CONT != 0,
                    dropped = flags and SPI_F_DROPPED != 0, fpgaTimestampUs = ts
                )
            )
            open = false
        }
        for (t in tlvs) {
            val v = t.value
            when (t.type) {
                T_SPI_MOSI -> { flush(); open = true; mosi = v; miso = ByteArray(0); flags = 0; ts = null }
                T_SPI_MISO -> if (open) miso = v
                T_SPI_STATUS -> if (v.size == 1 && open) flags = u8(v, 0)
                T_SPI_TS -> if (v.size == 4 && open) ts = u32le(v, 0)
            }
        }
        flush()
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun u16le(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun u32le(b: ByteArray, i: Int): Long =
        (u8(b, i).toLong()) or (u8(b, i + 1).toLong() shl 8) or
            (u8(b, i + 2).toLong() shl 16) or (u8(b, i + 3).toLong() shl 24)
}
