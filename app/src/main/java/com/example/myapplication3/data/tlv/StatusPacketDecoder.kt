package com.example.myapplication3.data.tlv

/**
 * Decoder for the status-prefix packets the SignalBench board sends on the data characteristic
 * (0x0011) since the ble-control firmware (firmware docs/STATUS_TLV_PACKET_FORMAT.md). It replaces
 * the "SB" envelope:
 *
 *   0    battery %, 0..100, 0xFF = unavailable
 *   1    FPGA/link error bitmask
 *   2    MCU/firmware error bitmask
 *   3-5  01 01 <transport>   (Transport TLV, always here, exactly once)
 *   6..  TLVs: type (1 byte), length (1 byte), value
 *
 * No magic, version or sequence; one notification carries exactly one packet. Decoding is strict
 * (anything that breaks the rules returns null), because a loose match could swallow old SB
 * frames or bare-TLV mock traffic.
 *
 * Pure Kotlin (no Android imports) so it can be unit-tested on the JVM.
 */
object StatusPacketDecoder {
    const val PREFIX_LEN = 3
    const val HEADER_LEN = 6        // prefix + Transport TLV
    const val MAX_PACKET_LEN = 244
    const val BATTERY_UNKNOWN = 0xFF
    const val T_TRANSPORT = 0x01
    const val MAX_TRANSPORT = 0x04  // I2C 0, SPI 1, DIO 2, CAN 3, UART 4

    data class Packet(
        val batteryPercent: Int?,   // null when the board sends 0xFF (gauge unavailable)
        val fpgaErrorBits: Int,
        val mcuErrorBits: Int,
        val transport: Int,
        val tlvs: List<SbFrameDecoder.Tlv>   // everything after the Transport TLV, in order, unknown types kept
    ) {
        val fpgaErrors: List<String> get() = fpgaErrorNames(fpgaErrorBits)
        val mcuErrors: List<String> get() = mcuErrorNames(mcuErrorBits)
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
    fun mcuErrorNames(mask: Int): List<String> = names(mask, MCU_ERROR_NAMES)

    private fun names(mask: Int, table: List<String>): List<String> =
        (0 until 8).filter { (mask shr it) and 1 != 0 }.map { table[it] }

    /**
     * Decodes one notification. Returns null if it is not a valid status packet: shorter than 6 or
     * longer than 244 bytes, battery above 100 (other than 0xFF), bytes 3-4 not `01 01`, transport
     * above 4, a second Transport TLV, or a truncated TLV header/value.
     */
    fun decode(bytes: ByteArray): Packet? {
        if (bytes.size < HEADER_LEN || bytes.size > MAX_PACKET_LEN) return null
        val battery = u8(bytes, 0)
        if (battery > 100 && battery != BATTERY_UNKNOWN) return null
        if (u8(bytes, 3) != T_TRANSPORT || u8(bytes, 4) != 1) return null
        val transport = u8(bytes, 5)
        if (transport > MAX_TRANSPORT) return null

        val tlvs = ArrayList<SbFrameDecoder.Tlv>()
        var i = HEADER_LEN
        while (i < bytes.size) {
            if (i + 2 > bytes.size) return null
            val type = u8(bytes, i)
            val len = u8(bytes, i + 1)
            if (i + 2 + len > bytes.size) return null
            if (type == T_TRANSPORT) return null // duplicate Transport TLV
            tlvs.add(SbFrameDecoder.Tlv(type, bytes.copyOfRange(i + 2, i + 2 + len)))
            i += 2 + len
        }

        return Packet(
            batteryPercent = if (battery == BATTERY_UNKNOWN) null else battery,
            fpgaErrorBits = u8(bytes, 1),
            mcuErrorBits = u8(bytes, 2),
            transport = transport,
            tlvs = tlvs
        )
    }

    /**
     * Runs the packet's TLVs through SbFrameDecoder, so CAN/UART record grouping and the existing
     * TLV mapping work exactly as they did for SB frames. The TLVs themselves did not change; only
     * the envelope did, so this wraps them in a synthetic SB header (version 1, flags 0, seq 0).
     */
    fun toSbFrame(bytes: ByteArray, now: Long = System.currentTimeMillis()): SbFrameDecoder.Frame? {
        if (decode(bytes) == null) return null
        val tlvLen = bytes.size - PREFIX_LEN
        val header = byteArrayOf(
            SbFrameDecoder.MAGIC0.toByte(), SbFrameDecoder.MAGIC1.toByte(), 1, 0, 0, 0,
            (tlvLen and 0xFF).toByte(), ((tlvLen shr 8) and 0xFF).toByte()
        )
        return SbFrameDecoder.decode(header + bytes.copyOfRange(PREFIX_LEN, bytes.size), now)
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
}
