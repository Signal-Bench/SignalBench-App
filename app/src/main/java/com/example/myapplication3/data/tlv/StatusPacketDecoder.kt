package com.example.myapplication3.data.tlv

import com.example.myapplication3.data.model.ProtocolData

/**
 * Decoder for the status-prefix packets the SignalBench board sends on the data characteristic
 * (0x0011) since the ble-control firmware (firmware docs/STATUS_TLV_PACKET_FORMAT.md). It replaces
 * the "SB" envelope:
 *
 *   0    battery %, 0..100, 0xFF = unavailable
 *   1    FPGA/link error bitmask
 *   2    MCU/firmware error bitmask
 *   3    Payload Data Type (00 I2C, 01 SPI, 02 DIO, 03 CAN, 04 UART, FF none selected yet)
 *   4    Payload Length (bytes)
 *   5..  Payload Data
 *
 * Until the app sends SET_MODE (and again after every reconnect) the board labels packets FF:
 * a 1/s header-only heartbeat plus opaque payloads. Those still carry battery and error status,
 * so they decode; their payload is never interpreted.
 *
 * No magic, version or sequence; one notification carries exactly one packet. Decoding is strict
 * (anything that breaks the rules returns null), because a loose match could swallow old SB
 * frames or bare-TLV mock traffic.
 *
 * Pure Kotlin (no Android imports) so it can be unit-tested on the JVM.
 */
object StatusPacketDecoder {
    const val HEADER_LEN = 5
    const val MAX_PACKET_LEN = 244
    const val BATTERY_UNKNOWN = 0xFF
    const val MAX_TRANSPORT = 0x04  // I2C 0, SPI 1, DIO 2, CAN 3, UART 4
    const val TRANSPORT_NONE = 0xFF // no protocol selected yet; payload is opaque
    const val MCU_NO_PROTOCOL = 0xFF // whole-byte MCU error code, not eight error bits

    // DIO payload: one byte per sample, one bit per probe.
    private val DIO_PROBE_BITS = mapOf(
        1 to 0x01, // PROBE1
        2 to 0x02, // PROBE2
        3 to 0x04, // PROBE3
        4 to 0x08, // PROBE4
        5 to 0x10, // PROBE5
        6 to 0x20, // PROBE6
        7 to 0x40, // PROBE7
        8 to 0x80  // PROBE8
    )

    data class Packet(
        val batteryPercent: Int?,   // null when the board sends 0xFF (gauge unavailable)
        val fpgaErrorBits: Int,
        val mcuErrorBits: Int,
        val transport: Int,
        val payload: ByteArray
    ) {
        val fpgaErrors: List<String> get() = fpgaErrorNames(fpgaErrorBits)
        val mcuErrors: List<String> get() = mcuErrorNames(mcuErrorBits)

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false
            other as Packet
            if (batteryPercent != other.batteryPercent) return false
            if (fpgaErrorBits != other.fpgaErrorBits) return false
            if (mcuErrorBits != other.mcuErrorBits) return false
            if (transport != other.transport) return false
            return payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int {
            var result = batteryPercent ?: 0
            result = 31 * result + fpgaErrorBits
            result = 31 * result + mcuErrorBits
            result = 31 * result + transport
            result = 31 * result + payload.contentHashCode()
            return result
        }
    }

    // FPGA errors byte, V5 merged bits (V5_MCU_APP_SPEC.md M9). Index = bit number.
    const val FPGA_ERR_LINK_FRAME = 0x01  // bad link frame: sync, length or CRC (was 01 + 02 + 04)
    const val FPGA_ERR_RATE = 0x02        // RATE_ERR: SPI/I2C bus faster than the rate set in the app
    const val FPGA_ERR_BUS_STUCK = 0x04   // line held low >= 10 ms (unplugged probe)
    const val FPGA_ERR_CONTROL = 0x08     // bad control block or rejected ack
    const val FPGA_ERR_DROPPED = 0x10     // FPGA dropped samples/records
    const val FPGA_ERR_RESYNC = 0x20      // link resync or stream discontinuity
    const val FPGA_ERR_CAPTURE = 0x40     // CAN error, UART framing/break/parity
    const val FPGA_ERR_UNAVAILABLE = 0x80 // FPGA/link status unavailable

    private val FPGA_ERROR_NAMES = listOf(
        "Bad link frame (sync, length or CRC)",
        "Bus is faster than the rate set in the app",
        "Bus stuck low (probe unplugged?)",
        "Bad control block or rejected acknowledgement",
        "FPGA dropped samples/records",
        "Link resynchronization or stream discontinuity",
        "Capture error (CAN error, UART framing, break or parity)",
        "FPGA/link status unavailable"
    )

    private val MCU_ERROR_NAMES = listOf(
        "ESP SPI-driver error",
        "Record parser resync or record queue error",
        "Records discarded by the ESP",
        "BLE notification failure",
        "Battery gauge unavailable",
        "Board expander unavailable or charger fault",
        "Stream overflow / dropped data",
        "Reserved MCU error bit 7"
    )

    fun fpgaErrorNames(mask: Int): List<String> = names(mask, FPGA_ERROR_NAMES)
    fun mcuErrorNames(mask: Int): List<String> = if (mask == MCU_NO_PROTOCOL) listOf("No protocol selected") else names(mask, MCU_ERROR_NAMES)

    private fun names(mask: Int, table: List<String>): List<String> =
        (0 until 8).filter { (mask shr it) and 1 != 0 }.map { table[it] }

    /**
     * Decodes one notification. Returns null if it is not a valid status packet: shorter than 5 or
     * longer than 244 bytes, battery above 100 (other than 0xFF), wrong length byte, or transport
     * above 4 other than FF (none selected).
     */
    fun decode(bytes: ByteArray): Packet? {
        if (bytes.size < HEADER_LEN || bytes.size > MAX_PACKET_LEN) return null
        val battery = u8(bytes, 0)
        if (battery > 100 && battery != BATTERY_UNKNOWN) return null
        val payloadLen = u8(bytes, 4)
        if (payloadLen != bytes.size - HEADER_LEN) return null
        val transport = u8(bytes, 3)
        if (transport > MAX_TRANSPORT && transport != TRANSPORT_NONE) return null

        val payload = bytes.copyOfRange(HEADER_LEN, bytes.size)

        return Packet(
            batteryPercent = if (battery == BATTERY_UNKNOWN) null else battery,
            fpgaErrorBits = u8(bytes, 1),
            mcuErrorBits = u8(bytes, 2),
            transport = transport,
            payload = payload
        )
    }

    /**
     * Runs the packet's payload through SbFrameDecoder for CAN/UART, so record grouping and the existing
     * TLV mapping work exactly as they did for SB frames. I2C/SPI/DIO payloads are bare captured
     * bytes with no inner tags, so they are decoded here straight into [SbFrameDecoder.Frame.items].
     * Returns null for FF (nothing selected: status only) and for anything [decode] rejects.
     */
    fun toSbFrame(bytes: ByteArray, now: Long = System.currentTimeMillis()): SbFrameDecoder.Frame? {
        val packet = decode(bytes) ?: return null
        if (packet.transport == TRANSPORT_NONE) return null

        if (packet.transport == 3 || packet.transport == 4) {
            // SbFrameDecoder expects a Transport TLV (01 01 <transport>) to populate frame.transport.
            val tlvLen = packet.payload.size + 3
            val header = byteArrayOf(
                SbFrameDecoder.MAGIC0.toByte(), SbFrameDecoder.MAGIC1.toByte(), 1, 0, 0, 0,
                (tlvLen and 0xFF).toByte(), ((tlvLen shr 8) and 0xFF).toByte(),
                0x01, 0x01, packet.transport.toByte() // Synthetic Transport TLV
            )
            return SbFrameDecoder.decode(header + packet.payload, now)
        } else {
            return SbFrameDecoder.Frame(
                version = 1,
                flags = 0,
                sequence = 0,
                transport = packet.transport,
                overflowCount = null,
                items = valuesToItems(packet.transport, packet.payload, now),
                otherTlvs = emptyList()
            )
        }
    }

    /**
     * I2C/SPI/DIO captured values (no inner tags; firmware STATUS_TLV_PACKET_FORMAT.md):
     *   I2C  data bytes only; the board consumes START/address/STOP, so address is -1 (unknown)
     *   SPI  raw sample bytes; direction is not reported, so they go in the displayed MOSI column
     *   DIO  one byte per sample, one bit per probe -> one DigitalIO per known probe per sample
     */
    private fun valuesToItems(transport: Int, payload: ByteArray, now: Long): List<ProtocolData> {
        if (payload.isEmpty()) return emptyList()
        return when (transport) {
            0 -> listOf(ProtocolData.I2C(address = -1, operation = "Data", data = payload, timestamp = now))
            1 -> listOf(ProtocolData.SPI(csPin = 0, mosi = payload, miso = ByteArray(0), timestamp = now))
            2 -> payload.flatMap { sample ->
                DIO_PROBE_BITS.map { (probe, bit) ->
                    ProtocolData.DigitalIO(pin = probe, state = (sample.toInt() and bit) != 0, timestamp = now)
                }
            }
            else -> emptyList()
        }
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
}
