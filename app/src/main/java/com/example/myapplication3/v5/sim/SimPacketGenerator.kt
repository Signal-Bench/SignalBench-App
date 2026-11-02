package com.example.myapplication3.v5.sim

import com.example.myapplication3.v5.Protocol
import kotlin.random.Random

/**
 * Generates realistic V5 BLE data notifications from the spec (V5_MCU_APP_SPEC M7; layouts as in
 * notes/v5team/app-builder.md "Assumptions"), for protocols that have no replay vectors yet.
 * Pure Kotlin; deterministic for a given [seed].
 */
class SimPacketGenerator(seed: Int = 5) {
    private val rnd = Random(seed)
    private var n = 0
    private var dioLevels = 0
    private var dioStarted = false

    fun resetDio() {
        dioStarted = false
    }

    /**
     * One packet for [p]. [tUs] = µs since the capture started (timestamps). [uartLines] 2 = RX+TX
     * (RS-232/TTL), 1 = RS-485.
     */
    fun packet(p: Protocol, battery: Int, tUs: Long, uartLines: Int = 2): ByteArray {
        n++
        val payload = when (p) {
            Protocol.CAN -> can(tUs)
            Protocol.UART -> uart(tUs, uartLines)
            Protocol.DIO -> dio(tUs)
            Protocol.I2C -> i2c(tUs)
            Protocol.SPI -> spi(tUs)
        }
        return byteArrayOf(battery.toByte(), 0, 0, p.code.toByte(), payload.size.toByte()) + payload
    }

    private fun can(tUs: Long): ByteArray {
        val out = ArrayList<Byte>()
        val frames = listOf(
            Triple(0x123L, false, byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte())),
            Triple(0x18FF50E5L, true, byteArrayOf(0x01, (n and 0xFF).toByte(), 0x00, 0x64, 0x00, 0x00, 0x00, 0x00)),
            Triple(0x7DFL, false, byteArrayOf(0x02, 0x01, 0x0C)),
            Triple(0x0C4L, false, ByteArray(8) { rnd.nextInt(256).toByte() })
        )
        frames.forEachIndexed { i, (id, ext, data) ->
            tlv(out, 0x40, le32(id))
            tlv(out, 0x41, byteArrayOf(data.size.toByte()))
            tlv(out, 0x42, data)
            tlv(out, 0x43, byteArrayOf(((if (ext) 0x80 else 0) or 0x18).toByte(), 0))
            tlv(out, 0x44, le32(tUs + i * 130))
        }
        return out.toByteArray()
    }

    private val uartRx = listOf("AT+STATUS?\r\n", "AT+TEMP?\r\n", "PING\r\n")
    private val uartTx = listOf("+STATUS: OK\r\n", "+TEMP: 23.4\r\n", "PONG\r\n")

    private fun uart(tUs: Long, lines: Int): ByteArray {
        val out = ArrayList<Byte>()
        val k = n % uartRx.size
        tlv(out, 0x52, byteArrayOf(0))
        tlv(out, 0x50, le32(115_200))
        tlv(out, 0x54, le32(tUs))
        tlv(out, 0x51, uartRx[k].toByteArray())
        if (lines == 2) {
            tlv(out, 0x52, byteArrayOf(1))
            tlv(out, 0x50, le32(115_200))
            tlv(out, 0x54, le32(tUs + 2_000))
            tlv(out, 0x51, uartTx[k].toByteArray())
        }
        if (n % 9 == 0) { // an occasional parity error on one byte
            tlv(out, 0x52, byteArrayOf(0))
            tlv(out, 0x54, le32(tUs + 4_000))
            tlv(out, 0x51, byteArrayOf(0x3F))
            tlv(out, 0x53, byteArrayOf(0x08))
        }
        return out.toByteArray()
    }

    private val dioBits = listOf(0, 2, 3, 4, 5, 6, 7)

    private fun dio(tUs: Long): ByteArray {
        val out = ArrayList<Byte>()
        if (!dioStarted) {
            dioStarted = true
            dioLevels = 0x01 or 0x08 or 0x80 // IDC1, IDC4, IDC8 high
            tlv(out, 0x30, byteArrayOf(dioLevels.toByte()))
            tlv(out, 0x31, byteArrayOf(0))
            tlv(out, 0x32, le32(0))
            return out.toByteArray()
        }
        // 1–2 edges per packet: IDC3 toggles like a clock, others like button presses
        val bit = if (n % 2 == 0) 2 else dioBits[rnd.nextInt(dioBits.size)]
        val mask = 1 shl bit
        dioLevels = dioLevels xor mask
        tlv(out, 0x30, byteArrayOf(dioLevels.toByte()))
        tlv(out, 0x31, byteArrayOf(mask.toByte()))
        tlv(out, 0x32, le32(tUs))
        return out.toByteArray()
    }

    private fun i2c(tUs: Long): ByteArray {
        val out = ArrayList<Byte>()
        // write register pointer 0x00 to a TMP102 at 0x48, then read 2 bytes (repeated START)
        group(out, 0x48, false, byteArrayOf(0x00), 0x1FF, 0x00, tUs)
        group(out, 0x48, true, byteArrayOf(0x17, (0x60 + n % 16).toByte()), 0x1FE, 0x40 or 0x20, tUs + 300)
        if (n % 5 == 0) group(out, 0x3C, false, byteArrayOf(), 0x0FF, 0x20, tUs + 900) // address NACK
        if (n % 7 == 0) { // a 12-byte write split in two records (CONT)
            group(out, 0x50, false, ByteArray(8) { it.toByte() }, 0x1FF, 0x00, tUs + 1500)
            group(out, 0x50, false, ByteArray(4) { (8 + it).toByte() }, 0x10F, 0x04 or 0x20, tUs + 1500)
        }
        return out.toByteArray()
    }

    private fun group(out: ArrayList<Byte>, addr: Int, read: Boolean, data: ByteArray, ack: Int, flags: Int, ts: Long) {
        tlv(out, 0x20, byteArrayOf(((addr shl 1) or (if (read) 1 else 0)).toByte()))
        tlv(out, 0x21, data)
        tlv(out, 0x22, byteArrayOf((ack and 0xFF).toByte(), (ack shr 8).toByte()))
        tlv(out, 0x23, byteArrayOf(((if (read) 0x80 else 0) or flags).toByte()))
        tlv(out, 0x24, le32(ts))
    }

    private fun spi(tUs: Long): ByteArray {
        val out = ArrayList<Byte>()
        // JEDEC ID read, then a status read, then a split 12-byte read (CONT)
        spiGroup(out, byteArrayOf(0x9F.toByte(), 0, 0, 0), byteArrayOf(0xFF.toByte(), 0xEF.toByte(), 0x40, 0x18), 0x80, tUs)
        spiGroup(out, byteArrayOf(0x05, 0), byteArrayOf(0xFF.toByte(), (n and 1).toByte()), 0x80, tUs + 40)
        if (n % 3 == 0) {
            spiGroup(out, byteArrayOf(0x03, 0x00, 0x10, 0x00, 0, 0, 0, 0), byteArrayOf(-1, -1, -1, -1, 0x48, 0x65, 0x6C, 0x6C), 0x00, tUs + 80)
            spiGroup(out, byteArrayOf(0, 0, 0, 0), byteArrayOf(0x6F, 0x20, 0x56, 0x35), 0x80 or 0x40, tUs + 80)
        }
        return out.toByteArray()
    }

    private fun spiGroup(out: ArrayList<Byte>, mosi: ByteArray, miso: ByteArray, flags: Int, ts: Long) {
        tlv(out, 0x60, mosi)
        tlv(out, 0x61, miso)
        tlv(out, 0x62, byteArrayOf(flags.toByte()))
        tlv(out, 0x63, le32(ts))
    }

    private fun tlv(out: ArrayList<Byte>, tag: Int, value: ByteArray) {
        out.add(tag.toByte()); out.add(value.size.toByte()); value.forEach { out.add(it) }
    }

    private fun le32(v: Long) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
}
