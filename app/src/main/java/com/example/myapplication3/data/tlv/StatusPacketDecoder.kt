package com.example.myapplication3.data.tlv

/**
 * Decoder for the status-prefix packets the SignalBench board sends on the data characteristic
 * (0x0011) since the ble-control firmware (firmware docs/STATUS_TLV_PACKET_FORMAT.md). It replaces
 * the "SB" envelope:
 *
 *   0    battery %, 0..100, 0xFF = unavailable
 *   1    FPGA/link error bitmask
 *   2    MCU/firmware error bitmask
 *   3    Payload Data Type (00 I2C, 01 SPI, 02 DIO, 03 CAN, 04 UART)
 *   4    Payload Length (bytes)
 *   5..  Payload Data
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

    // Bit meanings, index = bit number (STATUS_TLV_PACKET_FORMAT.md "Error indicators").
    private val FPGA_ERROR_NAMES = listOf(
        "Bad SPI-link sync",
        "Invalid SPI-link length",
        "SPI-link CRC mismatch",
        "Bad control block or rejected acknowledgement",
        "FPGA dropped samples/records",
        "Link resynchronization or stream discontinuity",
        "Capture error (CAN error, UART framing error or break)",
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
    fun mcuErrorNames(mask: Int): List<String> = if (mask == 0xFF) listOf("No protocol selected") else names(mask, MCU_ERROR_NAMES)

    private fun names(mask: Int, table: List<String>): List<String> =
        (0 until 8).filter { (mask shr it) and 1 != 0 }.map { table[it] }

    /**
     * Decodes one notification. Returns null if it is not a valid status packet: shorter than 5 or
     * longer than 244 bytes, battery above 100 (other than 0xFF), wrong length byte, or transport
     * above 4.
     */
    fun decode(bytes: ByteArray): Packet? {
        if (bytes.size < HEADER_LEN || bytes.size > MAX_PACKET_LEN) return null
        val battery = u8(bytes, 0)
        if (battery > 100 && battery != BATTERY_UNKNOWN) return null
        val payloadLen = u8(bytes, 4)
        if (payloadLen != bytes.size - HEADER_LEN) return null
        val transport = u8(bytes, 3)
        if (transport > MAX_TRANSPORT) return null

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
     * TLV mapping work exactly as they did for SB frames. For other transports, wraps the payload in a single TLV.
     */
    fun toSbFrame(bytes: ByteArray, now: Long = System.currentTimeMillis()): SbFrameDecoder.Frame? {
        val packet = decode(bytes) ?: return null
        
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
            // I2C, SPI, DIO mapped to their respective TLV types for TlvDecoder
            val type = when (packet.transport) {
                0 -> 0x12 // TYPE_I2C
                1 -> 0x22 // TYPE_SPI
                2 -> 0x32 // TYPE_DIGITAL_IO
                else -> return null
            }
            return SbFrameDecoder.Frame(
                version = 1,
                flags = 0,
                sequence = 0,
                transport = packet.transport,
                overflowCount = null,
                items = emptyList(),
                otherTlvs = listOf(SbFrameDecoder.Tlv(type, packet.payload))
            )
        }
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
}
