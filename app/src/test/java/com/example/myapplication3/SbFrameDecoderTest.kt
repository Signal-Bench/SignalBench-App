package com.example.myapplication3

import com.example.myapplication3.data.model.ProtocolData
import com.example.myapplication3.data.tlv.SbFrameDecoder
import org.junit.Assert.*
import org.junit.Test

/**
 * Byte-exact vectors for SB frames. The "real" vectors are notifications from the SignalBench
 * board on 2026-10-11, reading a RoboMaster GM6020 CAN bus (1 Mbit/s); the others are the
 * firmware host-test examples and hand-built frames from the board contract.
 */
class SbFrameDecoderTest {

    private fun hex(s: String): ByteArray =
        s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun decode(s: String) = SbFrameDecoder.decode(hex(s), now = 1000L)

    @Test
    fun `firmware example - one standard CAN frame with status and timestamp`() {
        val f = decode("53 42 01 00 07 00 20 00  01 01 03  40 04 23 01 00 00  41 01 08 " +
            "42 08 11 22 33 44 55 66 77 88  43 02 18 00  44 04 45 23 01 00")!!
        assertEquals(1, f.version)
        assertEquals(7, f.sequence)
        assertEquals(SbFrameDecoder.TRANSPORT_CAN, f.transport)
        assertEquals(1, f.items.size)
        val c = f.items[0] as ProtocolData.CAN
        assertEquals(0x123, c.id)
        assertEquals(8, c.dlc)
        assertArrayEquals(bytes(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88), c.data)
        assertFalse(c.extended)
        assertFalse(c.rtr)
        assertTrue(c.crcOk)
        assertTrue(c.ackOk)
        assertEquals(0, c.errorCode)
        assertFalse(c.dropped)
        assertEquals(0x12345L, c.fpgaTimestamp)
        assertEquals(1000L, c.timestamp)
    }

    @Test
    fun `real - GM6020 feedback 0x206, two frames in one notification`() {
        val f = decode("53420100a6483d00010103400406020000410108420818f4000e02851700430218004404114b0f18" +
            "400406020000410108420818f6000e02751700430218004404f94e0f18")!!
        assertEquals(0x48A6, f.sequence)
        assertEquals(2, f.items.size)
        val a = f.items[0] as ProtocolData.CAN
        val b = f.items[1] as ProtocolData.CAN
        assertEquals(0x206, a.id)
        assertArrayEquals(hex("18f4000e02851700"), a.data)
        assertArrayEquals(hex("18f6000e02751700"), b.data)
        assertTrue(a.crcOk && a.ackOk && b.crcOk && b.ackOk)
        assertEquals(0x180F4B11L, a.fpgaTimestamp)
        assertEquals(0x180F4EF9L, b.fpgaTimestamp)
        // GM6020 feedback: angle 0x18F4 = 6388, rpm 0x000E = 14, current 0x0285 = 645, temp 0x17 = 23 C
        assertEquals(6388, ((a.data[0].toInt() and 0xFF) shl 8) or (a.data[1].toInt() and 0xFF))
        assertEquals(23, a.data[6].toInt())
    }

    @Test
    fun `real - mixed command 0x1FF and feedback 0x206 groups keep order`() {
        val f = decode("53420100c4485a000101034004ff01000041010842080000058a000000004302180044047493111840" +
            "040602000041010842081a3b001001d01700430218004404c694111840040602000041010842081a3d000f01d917004302180044" +
            "04ae981118")!!
        assertEquals(listOf(0x1FF, 0x206, 0x206), f.items.map { (it as ProtocolData.CAN).id })
        assertArrayEquals(hex("0000058a00000000"), (f.items[0] as ProtocolData.CAN).data)
    }

    @Test
    fun `real - stuff error records carry the error code and failed flags`() {
        val f = decode("534201000000290001010340041f0000004101004302010044049d347b10" +
            "40041f000000410100430201004404c93b7b10")!!
        assertEquals(2, f.items.size)
        val c = f.items[0] as ProtocolData.CAN
        assertEquals(0x1F, c.id)
        assertEquals(0, c.dlc)
        assertEquals(0, c.data.size)
        assertEquals(1, c.errorCode) // stuff error
        assertFalse(c.crcOk)
        assertFalse(c.ackOk)
    }

    @Test
    fun `real - battery frame from the fuel gauge`() {
        val f = decode("5342010029001500010110b010a02205004f10000064a904a904880203")!!
        assertEquals(SbFrameDecoder.TRANSPORT_SYSTEM, f.transport)
        val bat = f.items.single() as ProtocolData.Battery
        assertEquals(0x0522A0L, bat.uptimeMs)
        assertEquals(4175, bat.voltageMv)
        assertEquals(0, bat.currentMa)
        assertEquals(100, bat.socPercent)
        assertEquals(1193, bat.remainingMah)
        assertEquals(1193, bat.fullChargeMah)
        assertEquals(0x0288, bat.gaugeFlags)
        assertEquals(3, bat.state) // on USB
    }

    @Test
    fun `firmware example - battery frame with negative current`() {
        val f = decode("53 42 01 00 02 00 15 00  01 01 10  B0 10  45 23 01 00 80 0E 06 FF 39 80 02 7E 04 89 01 00")!!
        val bat = f.items.single() as ProtocolData.Battery
        assertEquals(3712, bat.voltageMv)
        assertEquals(-250, bat.currentMa)
        assertEquals(57, bat.socPercent)
        assertEquals(640, bat.remainingMah)
        assertEquals(1150, bat.fullChargeMah)
        assertEquals(0x0189, bat.gaugeFlags)
        assertEquals(0, bat.state)
    }

    @Test
    fun `UART runs on all three channels with baud, timestamp and status`() {
        // RS-232 RX "Hi" at 9600; RS-485 break (data 00, status bit1); RS-232 TX framing error + dropped
        val f = decode("53 42 01 00 01 00 3A 00  01 01 04 " +
            "52 01 00  50 04 80 25 00 00  54 04 10 00 00 00  51 02 48 69 " +
            "52 01 02  50 04 80 25 00 00  51 01 00  53 01 02 " +
            "52 01 01  50 04 80 25 00 00  54 04 20 00 00 00  51 01 41  53 01 05")!!
        assertEquals(SbFrameDecoder.TRANSPORT_UART, f.transport)
        val u = f.items.map { it as ProtocolData.UART }
        assertEquals(listOf(0, 2, 1), u.map { it.channel })
        assertEquals(listOf("RX", "RS485", "TX"), u.map { it.direction })
        assertTrue(u.all { it.baud == 9600 })
        assertEquals("Hi", String(u[0].data))
        assertEquals(0x10L, u[0].fpgaTimestampUs)
        assertFalse(u[0].framingError || u[0].breakDetected || u[0].dropped)
        assertTrue(u[1].breakDetected)
        assertNull(u[1].fpgaTimestampUs)
        assertTrue(u[2].framingError && u[2].dropped && !u[2].breakDetected)
    }

    @Test
    fun `older partner frames - CAN without status, UART with top-level baud and no channel`() {
        val can = decode("53 42 01 00 00 00 10 00  01 01 03  40 04 09 05 00 00  41 01 02  42 02 AA BB")!!
        val c = can.items.single() as ProtocolData.CAN
        assertEquals(0x509, c.id)
        assertTrue(c.crcOk && c.ackOk)
        assertNull(c.fpgaTimestamp)

        val uart = decode("53 42 01 00 00 00 0D 00  01 01 04  50 04 00 C2 01 00  51 02 4F 4B")!!
        val u = uart.items.single() as ProtocolData.UART
        assertEquals(-1, u.channel)
        assertEquals(115200, u.baud)
        assertEquals("OK", String(u.data))
    }

    @Test
    fun `no-ACK frame - CRC intact, nobody acknowledged`() {
        // status0 0x0C = crc_ok, ack_ok clear, err 4 (ACK)
        val f = decode("53 42 01 00 00 00 13 00  01 01 03  40 04 05 02 00 00  41 01 01  42 01 7F  43 02 0C 00")!!
        val c = f.items.single() as ProtocolData.CAN
        assertTrue(c.crcOk)
        assertFalse(c.ackOk)
        assertEquals(4, c.errorCode)
        assertArrayEquals(bytes(0x7F), c.data)
    }

    @Test
    fun `extended id and RTR flags`() {
        val f = decode("53 42 01 00 00 00 10 00  01 01 03  40 04 78 56 34 12  41 01 00  43 02 D8 01")!!
        val c = f.items.single() as ProtocolData.CAN
        assertEquals(0x12345678, c.id)
        assertTrue(c.extended)
        assertTrue(c.rtr)
        assertTrue(c.dropped)
    }

    @Test
    fun `unknown TLVs are skipped and returned, overflow is reported`() {
        val f = decode("53 42 01 01 00 00 13 00  99 01 07  01 01 03  03 02 2A 00  40 04 01 00 00 00  41 01 00")!!
        assertEquals(1, f.flags)
        assertEquals(42, f.overflowCount)
        assertEquals(1, f.items.size)
        assertEquals(listOf(SbFrameDecoder.Tlv(0x99, bytes(0x07))), f.otherTlvs)
    }

    @Test
    fun `transport TLV may come last`() {
        val f = decode("53 42 01 00 00 00 0C 00  40 04 01 00 00 00  41 01 00  01 01 03")!!
        assertEquals(SbFrameDecoder.TRANSPORT_CAN, f.transport)
        assertEquals(1, f.items.size)
    }

    @Test
    fun `rejects non-SB, bad length and truncated TLVs`() {
        assertFalse(SbFrameDecoder.isSbFrame(hex("12 03 0A 01 0B")))       // legacy app TLV
        assertFalse(SbFrameDecoder.isSbFrame(hex("53 42 01")))              // too short
        assertNull(decode("12 03 0A 01 0B 00 00 00"))
        assertNull(decode("53 42 01 00 00 00 05 00  01 01 03"))           // length says 5, has 3
        assertNull(decode("53 42 01 00 00 00 04 00  01 01 03 40"))        // TLV header cut off
        assertNull(decode("53 42 01 00 00 00 04 00  40 04 01 00"))        // TLV value cut off
        val empty = decode("53 42 01 00 00 00 00 00")!!
        assertTrue(empty.items.isEmpty())
    }

    @Test
    fun `random bytes never throw`() {
        val rnd = java.util.Random(1234)
        repeat(20000) {
            val n = rnd.nextInt(80)
            val b = ByteArray(n).also { rnd.nextBytes(it) }
            if (n >= 2 && rnd.nextBoolean()) { b[0] = 0x53; b[1] = 0x42 }
            if (n >= 8 && rnd.nextBoolean()) { b[6] = (n - 8).toByte(); b[7] = 0 }
            SbFrameDecoder.decode(b) // must return a Frame or null, never throw
        }
    }
}
