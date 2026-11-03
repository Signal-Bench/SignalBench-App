package com.example.myapplication3.adv

import com.example.myapplication3.adv.AdvBytes.P_CAN
import com.example.myapplication3.adv.AdvBytes.P_DIO
import com.example.myapplication3.adv.AdvBytes.P_I2C
import com.example.myapplication3.adv.AdvBytes.P_SPI
import com.example.myapplication3.adv.AdvBytes.P_UART
import com.example.myapplication3.adv.AdvBytes.canFlags
import com.example.myapplication3.adv.AdvBytes.canGroup
import com.example.myapplication3.adv.AdvBytes.cat
import com.example.myapplication3.adv.AdvBytes.dioGroup
import com.example.myapplication3.adv.AdvBytes.hex
import com.example.myapplication3.adv.AdvBytes.le32
import com.example.myapplication3.adv.AdvBytes.packet
import com.example.myapplication3.adv.AdvBytes.tlv
import com.example.myapplication3.adv.AdvBytes.u8
import com.example.myapplication3.adv.AdvBytes.uartRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Second round: edge cases aimed at the places the first round didn't reach. */
class AdvEdgeCasesTest {
    @get:Rule val bound = AdvBoundRule()
    private val app: AdvApp = AdvBindings

    private fun i2c(addr: Int, read: Boolean, data: ByteArray, ts: Long, stop: Boolean = true, cont: Boolean = false) = cat(
        tlv(0x20, AdvI2cSpiTest.Enc.i2cAddr(addr, read)), tlv(0x21, data),
        tlv(0x23, AdvI2cSpiTest.Enc.i2cStatus(read = read, stop = stop, cont = cont)), tlv(0x24, le32(ts)),
    )

    private fun spi(mosi: ByteArray, miso: ByteArray, ts: Long, csEnded: Boolean = true, cont: Boolean = false) =
        cat(tlv(0x60, mosi), tlv(0x61, miso), tlv(0x62, AdvI2cSpiTest.Enc.spiStatus(csEnded, cont)), tlv(0x63, le32(ts)))

    // ---------- header ----------
    @Test fun unknownProtocolCodeDoesNotCrashOrDecodeAsSomethingElse() {
        for (code in listOf(0x05, 0x10, 0x7F, 0xFE)) {
            val p = packet(50, 0, 0, code, canGroup(0x123, 1, hex("01"), canFlags(false), tsUs = 1))
            app.decodeHeader(p)
            val r = app.decodeRecords(p)
            assertTrue("protocol $code is not CAN: $r", r == null || r.none { it is AdvRec.Can })
        }
    }

    // ---------- CAN ----------
    @Test fun canIdFieldIs29BitsRightJustified() { // STATUS_TLV: "29 bits right-justified"
        val r = app.decodeRecords(packet(50, 0, 0, P_CAN, canGroup(0xFFFFFFFFL, 0, ByteArray(0), canFlags(true), tsUs = 1)))
        r?.filterIsInstance<AdvRec.Can>()?.forEach { assertTrue("id ${"%X".format(it.id)} exceeds 29 bits", it.id in 0..0x1FFFFFFF) }
    }

    @Test fun canDataLongerThan8NeverShown() {
        val g = cat(tlv(0x40, le32(0x10)), tlv(0x41, u8(8)), tlv(0x42, ByteArray(12) { 1 }), tlv(0x43, hex("18 00")), tlv(0x44, le32(1)))
        app.decodeRecords(packet(50, 0, 0, P_CAN, g))?.filterIsInstance<AdvRec.Can>()?.forEach {
            assertTrue("classic CAN carries at most 8 data bytes, got ${it.data.size}", it.data.size <= 8)
        }
    }

    // ---------- settings validation (A2, FPGA §5/§7b) ----------
    @Test fun uartFormatLimits() {
        val ok = AdvSettings(Proto.UART)
        assertNull(app.settingsError(ok))
        for (d in 5..9) assertNull("data bits $d", app.settingsError(ok.copy(dataBits = d)))
        assertNotNull("4 data bits", app.settingsError(ok.copy(dataBits = 4)))
        assertNotNull("10 data bits", app.settingsError(ok.copy(dataBits = 10)))
        assertNotNull("3 stop bits", app.settingsError(ok.copy(stopBits = 3)))
        assertNotNull("0 stop bits", app.settingsError(ok.copy(stopBits = 0)))
        assertNotNull("RS-232 at 460800", app.settingsError(ok.copy(baud = 460_800)))
        assertNull("RS-485 at 1.5M", app.settingsError(ok.copy(uartIf = UartIf.RS485, baud = 1_500_000)))
    }

    @Test fun canOnlyFourBitrates() {
        for (r in listOf(125_000L, 250_000L, 500_000L, 1_000_000L)) assertNull(app.settingsError(AdvSettings(Proto.CAN, canBitrate = r)))
        for (r in listOf(100_000L, 800_000L, 2_000_000L, 0L)) assertNotNull("CAN $r", app.settingsError(AdvSettings(Proto.CAN, canBitrate = r)))
    }

    @Test fun rs485HasNoLinePicker() { // A4
        assertTrue(app.uartLinePicker(UartIf.RS232))
        assertTrue(app.uartLinePicker(UartIf.TTL))
        assertFalse(app.uartLinePicker(UartIf.RS485))
    }

    // ---------- SET_TRIGGER edges ----------
    @Test fun trigBytePatternValuesMustBeBytes() {
        assertNull(app.encSetTrigger(1, AdvSettings(Proto.SPI), AdvTrigger.Spi(listOf(0x1AA), miso = false)))
        assertNull(app.encSetTrigger(1, AdvSettings(Proto.UART), AdvTrigger.Uart(listOf(-1), tx = false)))
    }

    @Test fun trigEmptyPatternIsNotALengthZeroPatternWithLineBit() {
        val c = app.encSetTrigger(1, AdvSettings(Proto.UART), AdvTrigger.Uart(emptyList(), tx = true))
        if (c != null) assertEquals("empty pattern = record now", 0, c[2].toInt() and 0x07)
    }

    @Test fun trigProtocolMismatchRefused() { // a CAN trigger while SPI is selected makes no sense on the FPGA
        assertNull(app.encSetTrigger(1, AdvSettings(Proto.SPI), AdvTrigger.Can(0x123, false)))
        assertNull(app.encSetTrigger(1, AdvSettings(Proto.CAN), AdvTrigger.I2c(0x50)))
    }

    // ---------- app-side trigger, more protocols ----------
    @Test fun i2cAppTriggerIgnoresRw() { // M5: address only, R/W not compared
        val s = AdvSettings(Proto.I2C)
        val pkts = listOf(packet(50, 0, 0, P_I2C, cat(i2c(0x51, false, hex("50"), 1), i2c(0x50, true, hex("01"), 2))))
        assertEquals("data byte 0x50 must not fire; the read from 0x50 must", 1, app.appTriggerIndex(s, AdvTrigger.I2c(0x50), pkts))
    }

    @Test fun spiAppTriggerOnChosenLine() {
        val s = AdvSettings(Proto.SPI)
        val pkts = listOf(packet(50, 0, 0, P_SPI, cat(spi(hex("AA 55"), hex("00 00"), 1), spi(hex("00 00"), hex("AA 55"), 2))))
        assertEquals(0, app.appTriggerIndex(s, AdvTrigger.Spi(listOf(0xAA, 0x55), miso = false), pkts))
        assertEquals(1, app.appTriggerIndex(s, AdvTrigger.Spi(listOf(0xAA, 0x55), miso = true), pkts))
    }

    @Test fun uartPatternSkipsBytesOfTheOtherLine() { // RX: AA, (TX: 55), RX: 55 -> RX line reads AA 55
        val s = AdvSettings(Proto.UART, uartIf = UartIf.RS232)
        val pkts = listOf(packet(50, 0, 0, P_UART, cat(uartRun(0, 115200, 1, hex("AA")), uartRun(1, 115200, 2, hex("55")), uartRun(0, 115200, 3, hex("55")))))
        assertEquals(2, app.appTriggerIndex(s, AdvTrigger.Uart(listOf(0xAA, 0x55), tx = false), pkts))
        assertEquals(-1, app.appTriggerIndex(s, AdvTrigger.Uart(listOf(0xAA, 0x55), tx = true), pkts))
    }

    @Test fun dioTriggerOnIdc2NeverFires() { // IDC2 doesn't exist in V5
        val s = AdvSettings(Proto.DIO)
        val pkts = listOf(packet(50, 0, 0, P_DIO, cat(dioGroup(0x00, 0, 0), dioGroup(0x02, 0x02, 10), dioGroup(0x00, 0x02, 20))))
        assertEquals(-1, app.appTriggerIndex(s, AdvTrigger.Dio(mapOf(2 to DioEdge.EITHER)), pkts))
    }

    // ---------- download accounting for split I2C/SPI ----------
    @Test fun downloadI2cSplitCountsTwoRecords() { // 12-byte I2C write = 2 FPGA records = 40 REC_BYTES
        val d = app.newDownload(AdvSettings(Proto.I2C, i2cHz = 1_000_000))
        d.setRecBytes(40)
        d.onNotification(packet(50, 0, 0, P_I2C, cat(i2c(0x50, false, ByteArray(8) { 1 }, 5, stop = false), i2c(0x50, false, ByteArray(4) { 2 }, 5, cont = true))), 100)
        assertTrue(d.tick(20_000))
        assertTrue("8 + 4 bytes in 2 records = 40 B", d.isComplete())
    }

    @Test fun downloadSpiSplitCountsTwoRecords() { // 10-byte SPI transfer = 2 x 24 B
        val d = app.newDownload(AdvSettings(Proto.SPI, spiHz = 4_000_000))
        d.setRecBytes(48)
        d.onNotification(packet(50, 0, 0, P_SPI, cat(spi(ByteArray(8), ByteArray(8), 5, csEnded = false), spi(ByteArray(2), ByteArray(2), 5, cont = true))), 100)
        assertTrue(d.tick(20_000))
        assertTrue("10 bytes in 2 records = 48 B", d.isComplete())
    }

    @Test fun downloadI2cExactly8BytesIsOneRecord() {
        val d = app.newDownload(AdvSettings(Proto.I2C, i2cHz = 1_000_000))
        d.setRecBytes(40)
        d.onNotification(packet(50, 0, 0, P_I2C, i2c(0x50, false, ByteArray(8) { 1 }, 5)), 100)
        assertTrue(d.tick(20_000))
        assertFalse("one 8-byte transaction is one 20 B record, not 40", d.isComplete())
    }

    @Test fun downloadI2cAddressOnlyIsOneRecord() {
        val d = app.newDownload(AdvSettings(Proto.I2C, i2cHz = 1_000_000))
        d.setRecBytes(20)
        d.onNotification(packet(50, 0, 0, P_I2C, i2c(0x50, false, ByteArray(0), 5)), 100)
        assertTrue(d.tick(20_000))
        assertTrue("address-only transaction is one 20 B record", d.isComplete())
    }

    @Test fun downloadCanWithOverflowTlvStillCounts() {
        val d = app.newDownload(AdvSettings(Proto.CAN, canBitrate = 1_000_000))
        d.setRecBytes(20)
        d.onNotification(packet(50, 0x10, 0x40, P_CAN, cat(hex("03 02 01 00"), canGroup(1, 0, ByteArray(0), canFlags(false), tsUs = 1))), 100)
        assertTrue(d.tick(20_000))
        assertTrue(d.isComplete())
    }

    @Test fun downloadNothingArrivesIsNotComplete() {
        val d = app.newDownload(AdvSettings(Proto.CAN, canBitrate = 1_000_000))
        d.setRecBytes(200)
        d.onNotification(packet(50, 0, 0, P_CAN, ByteArray(0)), 100) // header-only packet, no records
        assertTrue(d.tick(20_000))
        assertFalse(d.isComplete())
    }

    @Test fun dioHasNoRecordCapacity() { // DIO is stream-only (M7)
        assertNull(app.capacity(AdvSettings(Proto.DIO)).seconds)
    }
}
