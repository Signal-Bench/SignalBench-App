package com.example.myapplication3.adv

import com.example.myapplication3.adv.AdvBytes.P_I2C
import com.example.myapplication3.adv.AdvBytes.P_SPI
import com.example.myapplication3.adv.AdvBytes.cat
import com.example.myapplication3.adv.AdvBytes.hex
import com.example.myapplication3.adv.AdvBytes.le32
import com.example.myapplication3.adv.AdvBytes.packet
import com.example.myapplication3.adv.AdvBytes.tlv
import com.example.myapplication3.adv.AdvBytes.u8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * I2C 20-24 and SPI 60-63 (M7, nm accepted tags). The spec names the TLVs but not every value layout
 * (see status file "Spec problems" P2-P4). The open layouts live in [Enc] only, so one edit re-targets
 * every test once the MCU side documents them.
 */
class AdvI2cSpiTest {
    @get:Rule val bound = AdvBoundRule()
    private val app: AdvApp = AdvBindings

    /**
     * Value layouts the spec leaves open (status file P3/P4). Until mcu-builder documents them these follow
     * app-builder's A-tlv3/A-tlv4 (which mirror the FPGA §8 record fields), so failures here are about
     * decoding semantics, not the layout choice.
     */
    object Enc {
        /** 20: 1 byte `(addr << 1) | R/W`, 1 = read. */
        fun i2cAddr(addr: Int, read: Boolean): ByteArray = u8(((addr and 0x7F) shl 1) or (if (read) 1 else 0))
        /** 23: I2C record flags byte (bit7 R/W, bit6 repeated START, bit5 STOP, bit4 timeout, bit3 dropped, bit2 CONT). */
        fun i2cStatus(read: Boolean = false, rs: Boolean = false, stop: Boolean = false, timeout: Boolean = false, cont: Boolean = false): ByteArray =
            u8((if (read) 0x80 else 0) or (if (rs) 0x40 else 0) or (if (stop) 0x20 else 0) or (if (timeout) 0x10 else 0) or (if (cont) 0x04 else 0))
        /** 22: ACK bits, one per data byte, bit i = data byte i (1 = ACK). */
        fun i2cAck(mask: Int): ByteArray = u8(mask)
        /** 62: SPI record flags byte (bit7 CS ended, bit6 CONT, bit3 dropped). */
        fun spiStatus(csEnded: Boolean = false, cont: Boolean = false): ByteArray =
            u8((if (csEnded) 0x80 else 0) or (if (cont) 0x40 else 0))
    }

    private fun i2c(addr: Int, read: Boolean, data: ByteArray, ts: Long, ack: Int = 0xFF, rs: Boolean = false, stop: Boolean = true, timeout: Boolean = false, cont: Boolean = false) =
        cat(tlv(0x20, Enc.i2cAddr(addr, read)), tlv(0x21, data), tlv(0x22, Enc.i2cAck(ack)), tlv(0x23, Enc.i2cStatus(read, rs, stop, timeout, cont)), tlv(0x24, le32(ts)))

    private fun spi(mosi: ByteArray, miso: ByteArray, ts: Long, csEnded: Boolean = true, cont: Boolean = false) =
        cat(tlv(0x60, mosi), tlv(0x61, miso), tlv(0x62, Enc.spiStatus(csEnded, cont)), tlv(0x63, le32(ts)))

    private fun recs(p: ByteArray) = nn(app.decodeRecords(p), "rejected: ${AdvBytes.toHex(p)}")

    // ---------------- I2C ----------------
    @Test fun i2cWriteTransaction() {
        val r = recs(packet(60, 0, 0, P_I2C, i2c(0x50, false, hex("00 10 AB"), 1234)))
        val t = r.single() as AdvRec.I2c
        assertEquals("address, 7-bit", 0x50, t.address)
        assertFalse(t.read)
        assertEquals(ints(0x00, 0x10, 0xAB), t.data)
        assertEquals(1234L, t.tsUs)
        assertTrue(t.stop)
    }

    @Test fun i2cReadWithRepeatedStart() {
        val t = recs(packet(60, 0, 0, P_I2C, i2c(0x68, true, hex("12 34"), 99, rs = true))).single() as AdvRec.I2c
        assertEquals(0x68, t.address); assertTrue(t.read); assertTrue(t.repeatedStart)
    }

    @Test fun i2cAddressOnlyNoData() { // address probe, NACKed
        val t = recs(packet(60, 0, 0, P_I2C, i2c(0x3C, false, ByteArray(0), 5, ack = 0))).single() as AdvRec.I2c
        assertEquals(0x3C, t.address); assertTrue(t.data.isEmpty())
    }

    @Test fun i2cTimeoutFlag() {
        val t = recs(packet(60, 0, 0, P_I2C, i2c(0x20, false, hex("01"), 5, stop = false, timeout = true))).single() as AdvRec.I2c
        assertTrue(t.timeout); assertFalse(t.stop)
    }

    @Test fun i2cGroupsInOrder() {
        val r = recs(packet(60, 0, 0, P_I2C, cat(i2c(0x10, false, hex("01"), 10), i2c(0x11, true, hex("02 03"), 20), i2c(0x12, false, hex("04"), 30))))
        assertEquals(listOf(0x10, 0x11, 0x12), r.map { (it as AdvRec.I2c).address })
        assertEquals(listOf(10L, 20L, 30L), r.map { (it as AdvRec.I2c).tsUs })
    }

    @Test fun i2cContSplitJoinedIntoOneTransaction() { // M7: >8 bytes arrive as several groups, later ones CONT
        val first = i2c(0x50, false, ByteArray(8) { it.toByte() }, 100, stop = false)
        val second = i2c(0x50, false, ByteArray(4) { (8 + it).toByte() }, 100, stop = true, cont = true)
        val r = recs(packet(60, 0, 0, P_I2C, cat(first, second)))
        assertEquals("CONT group must join its transaction: $r", 1, r.size)
        assertEquals((0 until 12).toList(), (r[0] as AdvRec.I2c).data)
    }

    @Test fun i2cTimestampUnsigned() {
        val t = recs(packet(60, 0, 0, P_I2C, i2c(0x01, false, hex("00"), 0xFFFFFFFFL))).single() as AdvRec.I2c
        assertEquals(4_294_967_295L, t.tsUs)
    }

    // ---------------- SPI ----------------
    @Test fun spiFullDuplexTransfer() {
        val t = recs(packet(60, 0, 0, P_SPI, spi(hex("9F 00 00 00"), hex("FF EF 40 18"), 777))).single() as AdvRec.Spi
        assertEquals(ints(0x9F, 0, 0, 0), t.mosi)
        assertEquals(ints(0xFF, 0xEF, 0x40, 0x18), t.miso)
        assertEquals(777L, t.tsUs); assertTrue(t.csEnded); assertFalse(t.cont)
    }

    @Test fun spiMosiAndMisoNotSwapped() {
        val t = recs(packet(60, 0, 0, P_SPI, spi(hex("01"), hex("02"), 1))).single() as AdvRec.Spi
        assertEquals("60 is MOSI", ints(1), t.mosi); assertEquals("61 is MISO", ints(2), t.miso)
    }

    @Test fun spiEightBytesAndGroupsInOrder() {
        val a = spi(ByteArray(8) { it.toByte() }, ByteArray(8) { (0x80 + it).toByte() }, 10)
        val b = spi(hex("AA"), hex("55"), 20)
        val r = recs(packet(60, 0, 0, P_SPI, cat(a, b))).map { it as AdvRec.Spi }
        assertEquals(2, r.size)
        assertEquals((0 until 8).toList(), r[0].mosi)
        assertEquals((0x80 until 0x88).toList(), r[0].miso)
        assertEquals(ints(0xAA), r[1].mosi)
    }

    @Test fun spiContSplitJoined() {
        val a = spi(ByteArray(8) { it.toByte() }, ByteArray(8), 50, csEnded = false)
        val b = spi(ByteArray(2) { (8 + it).toByte() }, ByteArray(2), 50, csEnded = true, cont = true)
        val r = recs(packet(60, 0, 0, P_SPI, cat(a, b)))
        assertEquals("CONT group must join its transfer: $r", 1, r.size)
        assertEquals((0 until 10).toList(), (r[0] as AdvRec.Spi).mosi)
        assertTrue((r[0] as AdvRec.Spi).csEnded)
    }

    @Test fun spiIsNotBareBytesAnymore() { // old format: SPI payload = bare sample bytes
        val r = recs(packet(60, 0, 0, P_SPI, spi(hex("01 02"), hex("03 04"), 5)))
        assertEquals("one group = one transfer", 1, r.size)
    }

    @Test fun i2cSpiTruncatedNoCrash() {
        val g1 = i2c(0x50, true, ByteArray(8) { 1 }, 7)
        val g2 = spi(ByteArray(8) { 1 }, ByteArray(8) { 2 }, 7)
        for (cut in 1 until g1.size) app.decodeRecords(packet(60, 0, 0, P_I2C, g1.copyOf(cut)))
        for (cut in 1 until g2.size) app.decodeRecords(packet(60, 0, 0, P_SPI, g2.copyOf(cut)))
        app.decodeRecords(packet(60, 0, 0, P_I2C, hex("21 03 01 02 03 24 04 00 00 00 00"))) // data before 20
        app.decodeRecords(packet(60, 0, 0, P_SPI, hex("61 02 01 02 63 04 00 00"))) // MISO before 60, short ts
        app.decodeRecords(packet(60, 0, 0, P_I2C, hex("20 00 21 00 22 00 23 00 24 00")))  // all zero-length
    }
}
