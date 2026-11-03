package com.example.myapplication3.adv

/**
 * app-adversary: byte helpers. Every expected packet in the adv tests is built
 * by hand here from V5_MCU_APP_SPEC (M7, M9) and STATUS_TLV_PACKET_FORMAT.md.
 * Nothing in this file calls app code.
 */
object AdvBytes {
    fun hex(s: String): ByteArray {
        val clean = s.replace(" ", "").replace("\n", "")
        require(clean.length % 2 == 0) { "odd hex: $s" }
        return ByteArray(clean.length / 2) { i -> clean.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
    }

    fun toHex(b: ByteArray): String = b.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

    fun u8(v: Int): ByteArray = byteArrayOf((v and 0xFF).toByte())
    fun le16(v: Int): ByteArray = byteArrayOf((v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte())
    fun le32(v: Long): ByteArray = ByteArray(4) { i -> ((v ushr (8 * i)) and 0xFF).toByte() }

    fun cat(vararg parts: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }

    /** One TLV: [tag][len][value]. */
    fun tlv(tag: Int, value: ByteArray): ByteArray = cat(u8(tag), u8(value.size), value)

    /** 5-byte header + payload, length byte computed from the payload. */
    fun packet(battery: Int, fpgaErr: Int, mcuErr: Int, proto: Int, payload: ByteArray): ByteArray =
        cat(u8(battery), u8(fpgaErr), u8(mcuErr), u8(proto), u8(payload.size), payload)

    /** Header with an explicit (possibly wrong) length byte. */
    fun packetRawLen(battery: Int, fpgaErr: Int, mcuErr: Int, proto: Int, len: Int, payload: ByteArray): ByteArray =
        cat(u8(battery), u8(fpgaErr), u8(mcuErr), u8(proto), u8(len), payload)

    // ---- protocol codes (header byte 3) ----
    const val P_I2C = 0x00
    const val P_SPI = 0x01
    const val P_DIO = 0x02
    const val P_CAN = 0x03
    const val P_UART = 0x04
    const val P_NONE = 0xFF

    // ---- CAN group (40-44) ----
    /** CAN 43 status byte 0: bit7 IDE, bit6 RTR, bit5 overload, bit4 ACK OK, bit3 CRC OK, bits2:0 err code. */
    fun canFlags(ide: Boolean, rtr: Boolean = false, ackOk: Boolean = true, crcOk: Boolean = true, err: Int = 0, overload: Boolean = false): Int =
        (if (ide) 0x80 else 0) or (if (rtr) 0x40 else 0) or (if (overload) 0x20 else 0) or
            (if (ackOk) 0x10 else 0) or (if (crcOk) 0x08 else 0) or (err and 0x07)

    fun canGroup(id: Long, dlc: Int, data: ByteArray, flags0: Int, flags1: Int = 0, tsUs: Long): ByteArray {
        val parts = mutableListOf(tlv(0x40, le32(id)), tlv(0x41, u8(dlc)))
        if (data.isNotEmpty()) parts.add(tlv(0x42, data))
        parts.add(tlv(0x43, byteArrayOf(flags0.toByte(), flags1.toByte())))
        parts.add(tlv(0x44, le32(tsUs)))
        return cat(*parts.toTypedArray())
    }

    // ---- UART run (52, 50, 54, 51, 53) ----
    fun uartRun(line: Int, baud: Long, tsUs: Long, data: ByteArray, status: Int? = null): ByteArray {
        val parts = mutableListOf(tlv(0x52, u8(line)), tlv(0x50, le32(baud)), tlv(0x54, le32(tsUs)), tlv(0x51, data))
        if (status != null) parts.add(tlv(0x53, u8(status)))
        return cat(*parts.toTypedArray())
    }

    // ---- DIO group (30 levels, 31 edge mask, 32 ts LE32 us) ----
    fun dioGroup(levels: Int, edges: Int, tsUs: Long): ByteArray =
        cat(tlv(0x30, u8(levels)), tlv(0x31, u8(edges)), tlv(0x32, le32(tsUs)))

    /** DIO bit for IDC n (n = 1..8): bit n-1. IDC2 (bit 1) is never valid. */
    fun idcBit(n: Int): Int = 1 shl (n - 1)
    val DIO_CHANNELS = listOf(1, 3, 4, 5, 6, 7, 8)
}
