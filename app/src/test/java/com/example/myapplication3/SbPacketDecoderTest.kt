package com.example.myapplication3

import com.example.myapplication3.data.model.ProtocolData
import com.example.myapplication3.data.tlv.SbPacketDecoder
import com.example.myapplication3.data.tlv.SbPacketDecoder.Result
import org.junit.Assert.*
import org.junit.Test

/**
 * Protocol v3 notifications (docs/PROTOCOL_V3_CONTRACT.md section 4). The "real" CAN vectors are
 * the TLV bodies of notifications from the SignalBench board on 2026-10-11, reading a RoboMaster
 * GM6020 CAN bus (1 Mbit/s), moved from the old 8-byte SB header to the 7-byte v3 header.
 */
class SbPacketDecoderTest {

    companion object {
        fun hex(s: String): ByteArray =
            s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        /** Builds a notification: 7-byte header + [tlvs] (hex), len computed. */
        fun pkt(seq: Int, protocol: Int, tlvs: String, battery: Int = 0x39, fpga: Int = 0, mcu: Int = 0): ByteArray {
            val body = hex(tlvs)
            return byteArrayOf(
                (seq and 0xFF).toByte(), ((seq shr 8) and 0xFF).toByte(),
                battery.toByte(), fpga.toByte(), mcu.toByte(), protocol.toByte(), body.size.toByte()
            ) + body
        }
    }

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun decode(b: ByteArray) = SbPacketDecoder.decode(b, now = 1000L)
    private fun rejected(b: ByteArray): String =
        (SbPacketDecoder.decodeResult(b, 1000L) as Result.Rejected).reason

    // ---------------- header ----------------

    @Test
    fun `header fields - seq LE, battery, error bits, names`() {
        val p = decode(hex("34 12 39 41 04 03 00"))!!
        assertEquals(0x1234, p.seq)
        assertEquals(57, p.batteryPercent)
        assertEquals(0x41, p.fpgaErrorBits)
        assertEquals(0x04, p.mcuErrorBits)
        assertEquals(SbPacketDecoder.PROTOCOL_CAN, p.protocol)
        assertEquals(listOf("Bad SPI-link sync", "Capture error (CAN error, UART framing error or break)"), p.fpgaErrors)
        assertEquals(listOf("Records discarded by the ESP"), p.mcuErrors)
        assertTrue(p.items.isEmpty())
        assertFalse(p.isHeartbeat)
    }

    @Test
    fun `heartbeat - protocol FF len 0, battery FF unknown, MCU FF no protocol`() {
        val p = decode(hex("07 00 FF 00 FF FF 00"))!!
        assertTrue(p.isHeartbeat)
        assertEquals(7, p.seq)
        assertNull(p.batteryPercent)
        assertTrue(p.noProtocolSelected)
        assertEquals(listOf("No protocol selected"), p.mcuErrors)
        assertTrue(p.items.isEmpty())
    }

    @Test
    fun `battery 0 and 100 kept, 101 to FE reported as unknown and packet kept`() {
        assertEquals(0, decode(pkt(0, 4, "", battery = 0))!!.batteryPercent)
        assertEquals(100, decode(pkt(0, 4, "", battery = 100))!!.batteryPercent)
        val p101 = decode(pkt(7, 4, "52 01 00  51 01 41", battery = 101))!!
        assertNull(p101.batteryPercent)
        assertEquals(7, p101.seq)
        assertEquals(1, p101.items.size)
        assertNull(decode(pkt(0, 4, "", battery = 0xFE))!!.batteryPercent)
    }

    @Test
    fun `protocol 05 to FE - header decoded, every TLV unknown`() {
        for (proto in listOf(0x05, 0x10, 0xFE)) {
            val p = decode(pkt(3, proto, "03 02 02 00  40 04 01 00 00 00  7E 01 00"))!!
            assertEquals(3, p.seq)
            assertEquals(proto, p.protocol)
            assertEquals(57, p.batteryPercent)
            assertTrue(p.items.isEmpty())
            assertEquals(listOf(0x40, 0x7E), p.unknownTlvs.map { it.type })
            assertEquals(2, p.overflowCount) // TLV 0x03 is protocol-independent
        }
    }

    @Test
    fun `malformed notifications are rejected whole`() {
        assertTrue(rejected(hex("00 00 39 00 00 03")).contains("shorter"))           // 6 bytes
        assertTrue(rejected(hex("00 00 39 00 00 03 05  40 04 01")).contains("len"))  // len says 5, has 3
        assertTrue(rejected(hex("00 00 39 00 00 03 01  40")).contains("overruns"))   // TLV header cut off
        assertTrue(rejected(hex("00 00 39 00 00 03 04  40 04 01 00")).contains("overruns")) // TLV value cut off
        assertTrue(rejected(pkt(0, 3, "40 03 01 02 03")).contains("length"))         // fixed-length TLV wrong size
        assertTrue(rejected(pkt(0, 3, "41 01 08")).contains("outside"))              // group member before 0x40
        assertTrue(rejected(pkt(0, 4, "52 01 00  51 01 41  51 01 42")).contains("duplicate"))
        assertTrue(rejected(pkt(0, 3, "03 01 05")).contains("length"))               // overflow must be 2 bytes
    }

    @Test
    fun `old 8-byte SB frame and old 5-byte status packet are not accepted`() {
        assertNull(decode(hex("53 42 01 00 07 00 0F 00  01 01 03  40 04 23 01 00 00  41 01 08")))
        assertNull(decode(hex("39 00 00 01 05   20 01 00 21 00")))
    }

    @Test
    fun `oversized packet rejected, 244 accepted`() {
        // Unknown TLV 0x7F filled to the size: 7 header + 2 + n
        fun sized(total: Int): ByteArray {
            val n = total - 9
            return pkt(1, 2, "7F %02X".format(n) + "00".repeat(n))
        }
        assertNotNull(decode(sized(244)))
        // 245: len byte cannot express it anyway, but the size check must reject first
        val big = ByteArray(245); big[5] = 2; big[6] = (245 - 7).toByte()
        assertTrue(rejected(big).contains("longer"))
    }

    @Test
    fun `unknown TLVs are skipped and returned, overflow reported for any protocol`() {
        val p = decode(pkt(5, 3, "03 02 2A 00  99 01 07  40 04 01 00 00 00  41 01 00  E0 00"))!!
        assertEquals(42, p.overflowCount)
        assertEquals(1, p.items.size)
        assertEquals(listOf(SbPacketDecoder.Tlv(0x99, bytes(0x07)), SbPacketDecoder.Tlv(0xE0, ByteArray(0))), p.unknownTlvs)

        val hb = decode(pkt(6, 0xFF, "03 02 01 01"))!!
        assertEquals(0x101, hb.overflowCount)
        assertFalse(hb.isHeartbeat) // has a payload
    }

    @Test
    fun `TLVs of another protocol are skipped, not decoded`() {
        // UART run TLVs inside a CAN notification
        val p = decode(pkt(0, 3, "52 01 00  51 01 41"))!!
        assertTrue(p.items.isEmpty())
        assertEquals(listOf(0x52, 0x51), p.unknownTlvs.map { it.type })
    }

    @Test
    fun `random bytes never throw`() {
        val rnd = java.util.Random(1234)
        repeat(30000) {
            val n = rnd.nextInt(90)
            val b = ByteArray(n).also { rnd.nextBytes(it) }
            if (n >= 7 && rnd.nextBoolean()) { b[6] = (n - 7).toByte(); b[5] = rnd.nextInt(5).toByte(); b[2] = 50 }
            SbPacketDecoder.decodeResult(b) // Ok or Rejected, never an exception
        }
    }

    // ---------------- CAN ----------------

    @Test
    fun `CAN - one standard frame with status and timestamp, seq on item`() {
        val p = decode(pkt(7, 3, "40 04 23 01 00 00  41 01 08  42 08 11 22 33 44 55 66 77 88  43 02 18 00  44 04 45 23 01 00"))!!
        val c = p.items.single() as ProtocolData.CAN
        assertEquals(0x123, c.id)
        assertEquals(8, c.dlc)
        assertArrayEquals(bytes(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88), c.data)
        assertFalse(c.extended || c.rtr || c.dropped)
        assertTrue(c.crcOk && c.ackOk)
        assertEquals(0, c.errorCode)
        assertEquals(0x12345L, c.fpgaTimestamp)
        assertEquals(7, c.seq)
        assertEquals(1000L, c.timestamp)
    }

    @Test
    fun `real - GM6020 feedback 0x206, two frames in one notification`() {
        val p = decode(pkt(0x48A6, 3, "400406020000410108420818f4000e02851700430218004404114b0f18" +
            "400406020000410108420818f6000e02751700430218004404f94e0f18"))!!
        assertEquals(0x48A6, p.seq)
        assertEquals(2, p.items.size)
        val a = p.items[0] as ProtocolData.CAN
        val b = p.items[1] as ProtocolData.CAN
        assertEquals(0x206, a.id)
        assertArrayEquals(hex("18f4000e02851700"), a.data)
        assertArrayEquals(hex("18f6000e02751700"), b.data)
        assertTrue(a.crcOk && a.ackOk && b.crcOk && b.ackOk)
        assertEquals(0x180F4B11L, a.fpgaTimestamp)
        assertEquals(0x180F4EF9L, b.fpgaTimestamp)
        // GM6020 feedback: angle 0x18F4 = 6388, temp 0x17 = 23 C
        assertEquals(6388, ((a.data[0].toInt() and 0xFF) shl 8) or (a.data[1].toInt() and 0xFF))
        assertEquals(23, a.data[6].toInt())
        assertTrue(p.items.all { (it as ProtocolData.CAN).seq == 0x48A6 })
    }

    @Test
    fun `real - mixed command 0x1FF and feedback 0x206 groups keep order`() {
        val p = decode(pkt(0x48C4, 3, "4004ff01000041010842080000058a000000004302180044047493111840" +
            "040602000041010842081a3b001001d01700430218004404c694111840040602000041010842081a3d000f01d917004302180044" +
            "04ae981118"))!!
        assertEquals(listOf(0x1FF, 0x206, 0x206), p.items.map { (it as ProtocolData.CAN).id })
        assertArrayEquals(hex("0000058a00000000"), (p.items[0] as ProtocolData.CAN).data)
    }

    @Test
    fun `real - stuff error records carry the error code and failed flags`() {
        val p = decode(pkt(0, 3, "40041f0000004101004302010044049d347b10" +
            "40041f000000410100430201004404c93b7b10"))!!
        assertEquals(2, p.items.size)
        val c = p.items[0] as ProtocolData.CAN
        assertEquals(0x1F, c.id)
        assertEquals(0, c.dlc)
        assertEquals(0, c.data.size)
        assertEquals(1, c.errorCode)
        assertFalse(c.crcOk || c.ackOk)
    }

    @Test
    fun `CAN - no-ACK, extended id, RTR and dropped flags`() {
        val noAck = decode(pkt(0, 3, "40 04 05 02 00 00  41 01 01  42 01 7F  43 02 0C 00"))!!.items.single() as ProtocolData.CAN
        assertTrue(noAck.crcOk); assertFalse(noAck.ackOk); assertEquals(4, noAck.errorCode)
        val ext = decode(pkt(0, 3, "40 04 78 56 34 12  41 01 00  43 02 D8 01"))!!.items.single() as ProtocolData.CAN
        assertEquals(0x12345678, ext.id)
        assertTrue(ext.extended && ext.rtr && ext.dropped)
        val linkDrop = decode(pkt(0, 3, "40 04 01 00 00 00  43 02 18 02"))!!.items.single() as ProtocolData.CAN
        assertTrue(linkDrop.dropped)
    }

    // ---------------- UART ----------------

    @Test
    fun `UART - runs on channels 0, 2, 1 and probe ch3 with baud, timestamp and status`() {
        val p = decode(pkt(9, 4,
            "52 01 00  50 04 80 25 00 00  54 04 10 00 00 00  51 02 48 69 " +
            "52 01 02  50 04 80 25 00 00  54 04 11 00 00 00  51 01 00  53 01 02 " +
            "52 01 01  50 04 80 25 00 00  54 04 20 00 00 00  51 01 41  53 01 05 " +
            "52 01 03  50 04 00 C2 01 00  54 04 30 00 00 00  51 02 4F 4B"))!!
        val u = p.items.map { it as ProtocolData.UART }
        assertEquals(listOf(0, 2, 1, 3), u.map { it.channel })
        assertEquals(listOf("RX", "RS485", "TX", "RX"), u.map { it.direction })
        assertEquals(listOf(9600, 9600, 9600, 115200), u.map { it.baud })
        assertEquals("Hi", String(u[0].data))
        assertEquals(0x10L, u[0].fpgaTimestampUs)
        assertFalse(u[0].framingError || u[0].breakDetected || u[0].dropped)
        assertTrue(u[1].breakDetected)
        assertTrue(u[2].framingError && u[2].dropped && !u[2].breakDetected)
        assertEquals("OK", String(u[3].data))
        assertTrue(u.all { it.seq == 9 })
    }

    @Test
    fun `UART - data before a 0x52 run and a run without data are rejected`() {
        assertTrue(rejected(pkt(0, 4, "51 02 4F 4B")).contains("outside"))
        assertTrue(rejected(pkt(0, 4, "52 01 00  50 04 80 25 00 00")).contains("without 0x51"))
    }

    // ---------------- I2C ----------------

    @Test
    fun `I2C - write transaction with address, data, per-byte acks, start and stop`() {
        // START, addr 0x50 write (A0), data 00 10 (register pointer), all ACKed, STOP
        val p = decode(pkt(3, 0, "14 04 78 56 34 12  10 01 A0  11 02 00 10  12 01 07  13 01 05"))!!
        val i = p.items.single() as ProtocolData.I2C
        assertEquals(0x50, i.address)
        assertEquals("Write", i.operation)
        assertEquals(0xA0, i.addressByte)
        assertArrayEquals(bytes(0x00, 0x10), i.data)
        assertEquals(listOf(true, true, true), i.acks)
        assertTrue(i.ack)
        assertTrue(i.start && i.stop)
        assertFalse(i.repeatedStart || i.timeout || i.contNext || i.contPrev || i.dropped || i.partial)
        assertEquals(0x12345678L, i.fpgaTimestampUs)
        assertEquals(3, i.seq)
    }

    @Test
    fun `I2C - read after repeated START, master NACKs the last byte`() {
        // two segments in one notification: write pointer (ends at rSTART), then read 3 bytes
        val p = decode(pkt(4, 0,
            "14 04 00 01 00 00  10 01 A0  11 01 10  12 01 03  13 01 01 " +
            "14 04 40 01 00 00  10 01 A1  11 03 DE AD BE  12 01 07  13 01 06"))!!
        val (w, r) = p.items.map { it as ProtocolData.I2C }
        assertEquals("Write", w.operation)
        assertTrue(w.start && !w.stop)
        assertEquals("Read", r.operation)
        assertEquals(0x50, r.address)
        assertTrue(r.repeatedStart && r.stop)
        assertEquals(listOf(true, true, true, false), r.acks) // addr + DE AD ACKed, BE NACKed
        assertFalse(r.ack)
    }

    @Test
    fun `I2C - address NACK, more than 8 bytes uses a 2-byte bitmap`() {
        val nack = decode(pkt(0, 0, "14 04 00 00 00 00  10 01 E0  12 01 00  13 01 05"))!!.items.single() as ProtocolData.I2C
        assertEquals(0x70, nack.address)
        assertEquals(listOf(false), nack.acks)
        assertEquals(0, nack.data.size)

        val long = decode(pkt(0, 0, "14 04 00 00 00 00  10 01 A0  11 09 01 02 03 04 05 06 07 08 09  12 02 FF 02  13 01 05"))!!
            .items.single() as ProtocolData.I2C
        assertEquals(10, long.acks.size)
        assertEquals(List(8) { true } + listOf(false, true), long.acks)
    }

    @Test
    fun `I2C - stop-only, timeout and partial segments`() {
        val stopOnly = decode(pkt(0, 0, "14 04 05 00 00 00  13 01 84"))!!.items.single() as ProtocolData.I2C
        assertTrue(stopOnly.stop && stopOnly.contPrev)
        assertEquals(-1, stopOnly.address)
        assertTrue(stopOnly.acks.isEmpty())

        val to = decode(pkt(0, 0, "14 04 05 00 00 00  10 01 A0  11 01 C0  12 01 01  13 01 69"))!!.items.single() as ProtocolData.I2C
        assertTrue(to.start && to.timeout && to.partial && to.dropped)
        assertEquals(listOf(true, false), to.acks)
    }

    @Test
    fun `I2C - malformed segments rejected`() {
        assertTrue(rejected(pkt(0, 0, "11 01 00")).contains("outside"))                               // data before 0x14
        assertTrue(rejected(pkt(0, 0, "14 04 00 00 00 00  10 01 A0  11 01 00  13 01 05")).contains("ack bitmap"))
        assertTrue(rejected(pkt(0, 0, "14 04 00 00 00 00  10 01 A0  12 02 01 00  13 01 05")).contains("ack bitmap"))
        assertTrue(rejected(pkt(0, 0, "14 04 00 00 00 00  10 01 A0  12 01 01")).contains("status"))
    }

    // ---------------- SPI ----------------

    @Test
    fun `SPI - full CS segment with MOSI and MISO, mode 3`() {
        val p = decode(pkt(11, 1, "23 04 00 10 00 00  20 03 9F 00 00  21 03 FF EF 40  22 01 0F"))!!
        val s = p.items.single() as ProtocolData.SPI
        assertArrayEquals(bytes(0x9F, 0x00, 0x00), s.mosi)
        assertArrayEquals(bytes(0xFF, 0xEF, 0x40), s.miso)
        assertTrue(s.cpha && s.cpol)
        assertEquals(3, s.mode)
        assertTrue(s.csStart && s.csEnd)
        assertFalse(s.partial || s.dropped || s.contNext || s.contPrev)
        assertEquals(8, s.lastByteBits)
        assertEquals(0x1000L, s.fpgaTimestampUs)
        assertEquals(11, s.seq)
    }

    @Test
    fun `SPI - partial last byte carries nbits, end-only segment is empty`() {
        val part = decode(pkt(0, 1, "23 04 00 00 00 00  20 02 A5 C0  21 02 5A 80  22 01 4C  24 01 03"))!!.items.single() as ProtocolData.SPI
        assertTrue(part.partial && part.csStart && part.csEnd)
        assertEquals(3, part.lastByteBits)
        assertEquals(0, part.mode)

        val endOnly = decode(pkt(0, 1, "23 04 00 00 00 00  20 00  21 00  22 01 88"))!!.items.single() as ProtocolData.SPI
        assertTrue(endOnly.csEnd && endOnly.contPrev)
        assertEquals(0, endOnly.mosi.size)
    }

    @Test
    fun `SPI - malformed segments rejected`() {
        assertTrue(rejected(pkt(0, 1, "23 04 00 00 00 00  20 02 01 02  21 01 01  22 01 0C")).contains("MOSI"))
        assertTrue(rejected(pkt(0, 1, "23 04 00 00 00 00  20 01 01  21 01 01  22 01 4C")).contains("nbits"))  // partial, no 24
        assertTrue(rejected(pkt(0, 1, "23 04 00 00 00 00  20 01 01  21 01 01  22 01 0C  24 01 03")).contains("nbits"))
        assertTrue(rejected(pkt(0, 1, "20 01 01")).contains("outside"))
        assertTrue(rejected(pkt(0, 1, "23 04 00 00 00 00  20 01 01  21 01 01")).contains("status"))
    }

    // ---------------- DIO ----------------

    @Test
    fun `DIO mode 1 - change record gives one item per changed probe with the 8-bit snapshot`() {
        // levels 0b1000_0101, changed 0b1000_0001 (probes 1 and 8), ts 0x100
        val p = decode(pkt(12, 2, "30 07 00 85 81 00 01 00 00"))!!
        val d = p.items.map { it as ProtocolData.DigitalIO }
        assertEquals(listOf(1, 8), d.map { it.pin })
        assertEquals(listOf(true, true), d.map { it.state })
        assertTrue(d.all { it.levels == 0x85 && it.changed == 0x81 && !it.heartbeat && !it.dropped })
        assertTrue(d.all { it.fpgaTimestampUs == 0x100L && it.seq == 12 })
    }

    @Test
    fun `DIO mode 1 - heartbeat is a snapshot of all 8 probes, dropped flag`() {
        val p = decode(pkt(13, 2, "30 07 03 5A 00 10 00 00 00  30 07 00 5B 01 20 00 00 00"))!!
        val d = p.items.map { it as ProtocolData.DigitalIO }
        assertEquals(9, d.size)
        val hb = d.take(8)
        assertEquals((1..8).toList(), hb.map { it.pin })
        assertEquals(listOf(false, true, false, true, true, false, true, false), hb.map { it.state }) // 0x5A
        assertTrue(hb.all { it.heartbeat && it.dropped })
        assertEquals(1, d[8].pin)
        assertTrue(d[8].state)
    }

    @Test
    fun `DIO mode 0 - P1_10 edge counter record`() {
        val p = decode(pkt(14, 2, "31 0A 01 03 E8 03 00 00 40 42 0F 00"))!!
        val d = p.items.single() as ProtocolData.DigitalIO
        assertEquals(SbPacketDecoder.COUNTER_PROBE, d.pin)
        assertTrue(d.state)
        assertEquals(3, d.glitchCount)
        assertEquals(1000L, d.risingEdges)
        assertEquals(1_000_000L, d.fpgaTimestampUs)
        assertFalse(d.dropped)
        assertNull(d.levels)
    }

    @Test
    fun `DIO - wrong fixed lengths rejected`() {
        assertTrue(rejected(pkt(0, 2, "30 06 00 01 01 00 00 00")).contains("length"))
        assertTrue(rejected(pkt(0, 2, "31 09 00 00 00 00 00 00 00 00 00")).contains("length"))
    }
}
