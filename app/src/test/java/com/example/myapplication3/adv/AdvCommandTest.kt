package com.example.myapplication3.adv

import com.example.myapplication3.adv.AdvBytes.hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Command channel ...0012: [op][req_id][args] (V5_SPEC commands, BLE_CONTROL_PROTOCOL.md, M4, M5, A3 baud limits).
 */
class AdvCommandTest {
    @get:Rule val bound = AdvBoundRule()
    private val app: AdvApp = AdvBindings

    private fun eq(expected: String, actual: ByteArray?) =
        assertEquals(expected, actual?.let { AdvBytes.toHex(it) })

    @Test fun simpleOpsExactBytes() {
        eq("01 21", app.encGetInfo(0x21))
        eq("01 01", app.encGetInfo(1))
    }

    @Test fun setModeEveryProtocol() {
        eq("02 08 00", app.encSetMode(8, Proto.I2C))
        eq("02 08 01", app.encSetMode(8, Proto.SPI))
        eq("02 08 02", app.encSetMode(8, Proto.DIO))
        eq("02 08 03", app.encSetMode(8, Proto.CAN)) // BLE_CONTROL_PROTOCOL example: write 02 08 03
        eq("02 08 04", app.encSetMode(8, Proto.UART))
    }

    @Test fun streamEnable() {
        eq("03 09 00", app.encStreamEnable(9, false)) // doc example: pause, request 9
        eq("03 09 01", app.encStreamEnable(9, true))
    }

    @Test fun statusPowerOffAndNewOps() {
        eq("06 0A", app.encGetStatus(0x0A))
        eq("07 11", app.encPowerOff(0x11).copyOf(2))
        eq("07 11 A5", app.encPowerOff(0x11))
        eq("0B 12", app.encArmRecord(0x12))
        eq("0C 13", app.encStop(0x13))
        eq("0D 14", app.encGetCaptureStatus(0x14))
        eq("0E 15", app.encDownload(0x15))
    }

    @Test fun getBaudShape() {
        val b = app.encGetBaud(0x0B)
        assertEquals(3, b.size)
        assertEquals(0x05, b[0].toInt() and 0xFF); assertEquals(0x0B, b[1].toInt() and 0xFF)
    }

    @Test fun requestIdPassesThrough() {
        for (req in listOf(1, 0x7F, 0x80, 0xFF)) {
            assertEquals(req, app.encGetInfo(req)[1].toInt() and 0xFF)
            assertEquals(req, app.encDownload(req)[1].toInt() and 0xFF)
        }
    }

    @Test fun allCommandsFitIn20Bytes() { // BLE_CONTROL_PROTOCOL: writes at most 20 bytes
        val s = AdvSettings(Proto.UART)
        val cmds = listOf(
            app.encGetInfo(1), app.encSetMode(1, Proto.CAN), app.encStreamEnable(1, true), app.encGetStatus(1),
            app.encPowerOff(1), app.encArmRecord(1), app.encStop(1), app.encGetCaptureStatus(1), app.encDownload(1),
            nn(app.encSetBaud(1, UartIf.TTL, 1_500_000)),
            nn(app.encSetTrigger(1, s, AdvTrigger.Uart(listOf(1, 2, 3, 4), tx = true))),
            nn(app.encSetTrigger(1, AdvSettings(Proto.CAN), AdvTrigger.Can(0x1FFFFFFF, true))),
        ) + app.encSettings(1, s)
        cmds.forEach { assertTrue("${AdvBytes.toHex(it)} > 20 B", it.size in 2..20) }
    }

    // ---------------- SET_BAUD (04) and per-interface limits (A3) ----------------
    @Test fun setBaudLe32() {
        val b = nn(app.encSetBaud(0x0C, UartIf.RS232, 115_200))
        assertEquals("04 0C ch LE32", 7, b.size)
        assertEquals(0x04, b[0].toInt() and 0xFF); assertEquals(0x0C, b[1].toInt() and 0xFF)
        assertEquals(hex("00 C2 01 00").u(), b.copyOfRange(3, 7).u())
        val b2 = nn(app.encSetBaud(1, UartIf.TTL, 1_500_000))
        assertEquals(hex("60 E3 16 00").u(), b2.copyOfRange(3, 7).u())
    }

    private val baudTable = listOf(
        Triple(UartIf.RS232, 299L, false), Triple(UartIf.RS232, 300L, true), Triple(UartIf.RS232, 250_000L, true),
        Triple(UartIf.RS232, 250_001L, false), Triple(UartIf.RS232, 1_500_000L, false),
        Triple(UartIf.RS485, 299L, false), Triple(UartIf.RS485, 300L, true), Triple(UartIf.RS485, 250_001L, true),
        Triple(UartIf.RS485, 1_500_000L, true), Triple(UartIf.RS485, 1_500_001L, false),
        Triple(UartIf.TTL, 299L, false), Triple(UartIf.TTL, 300L, true), Triple(UartIf.TTL, 1_000_000L, true),
        Triple(UartIf.TTL, 1_500_000L, true), Triple(UartIf.TTL, 1_500_001L, false),
        Triple(UartIf.TTL, 0L, false), Triple(UartIf.RS232, -9600L, false), Triple(UartIf.RS485, 4_294_967_296L, false),
    )

    @Test fun baudAllowedPerInterface() {
        for ((iface, baud, ok) in baudTable) assertEquals("$iface $baud", ok, app.baudAllowed(iface, baud))
    }

    @Test fun setBaudRefusesOutOfRange() {
        for ((iface, baud, ok) in baudTable) {
            val b = app.encSetBaud(1, iface, baud)
            if (ok) nn(b, "$iface $baud should be sent") else assertNull("$iface $baud must not be sent", b)
        }
    }

    // ---------------- SET_TRIGGER (0A): [0A][req][TRIG_LEN][TRIG bytes LE, up to 4] ----------------
    /** Returns (TRIG_LEN byte, TRIG value) parsed from a SET_TRIGGER command. */
    private fun trig(b: ByteArray?): Pair<Int, Long> {
        val c = nn(b, "SET_TRIGGER not built")
        assertEquals("op", 0x0A, c[0].toInt() and 0xFF)
        assertTrue("SET_TRIGGER needs a length byte: ${AdvBytes.toHex(c)}", c.size >= 3)
        assertTrue("at most 4 TRIG bytes: ${AdvBytes.toHex(c)}", c.size <= 7)
        var v = 0L
        for (i in 3 until c.size) v = v or ((c[i].toLong() and 0xFF) shl (8 * (i - 3)))
        return Pair(c[2].toInt() and 0xFF, v)
    }

    private val can = AdvSettings(Proto.CAN)
    private val i2c = AdvSettings(Proto.I2C)
    private val spi = AdvSettings(Proto.SPI)
    private val rs232 = AdvSettings(Proto.UART, uartIf = UartIf.RS232)
    private val rs485 = AdvSettings(Proto.UART, uartIf = UartIf.RS485)
    private val ttl = AdvSettings(Proto.UART, uartIf = UartIf.TTL)

    @Test fun trigCan11Bit() { // M5 / FPGA §6: bits 28:0 ID, bit 31 IDE
        val (len, v) = trig(app.encSetTrigger(1, can, AdvTrigger.Can(0x123, false)))
        assertEquals("TRIG_LEN 1 = on for CAN", 1, len and 0x07)
        assertEquals(0x123L, v)
    }

    @Test fun trigCan29BitSetsIdeBit31() {
        assertEquals(0x9ABCDEF0L, trig(app.encSetTrigger(1, can, AdvTrigger.Can(0x1ABCDEF0, true))).second)
        assertEquals(0x80000123L, trig(app.encSetTrigger(1, can, AdvTrigger.Can(0x123, true))).second)
        assertEquals(0x9FFFFFFFL, trig(app.encSetTrigger(1, can, AdvTrigger.Can(0x1FFFFFFF, true))).second)
    }

    @Test fun trigCanRejectsOutOfRangeIds() {
        assertNull("0x800 is not an 11-bit ID", app.encSetTrigger(1, can, AdvTrigger.Can(0x800, false)))
        assertNull("0x20000000 is not a 29-bit ID", app.encSetTrigger(1, can, AdvTrigger.Can(0x20000000, true)))
        assertNull(app.encSetTrigger(1, can, AdvTrigger.Can(-1, false)))
    }

    @Test fun trigI2cAddressOnlyNoRw() { // M5: 7-bit address, no R/W bit
        val (len, v) = trig(app.encSetTrigger(1, i2c, AdvTrigger.I2c(0x50)))
        assertEquals(1, len and 0x07)
        assertEquals("0x50, not 0xA0/0xA1", 0x50L, v)
        assertEquals(0x7FL, trig(app.encSetTrigger(1, i2c, AdvTrigger.I2c(0x7F))).second)
        assertNull("0x80 is not a 7-bit address", app.encSetTrigger(1, i2c, AdvTrigger.I2c(0x80)))
    }

    @Test fun trigSpiMosiMisoLineBit4() { // M5: TRIG_LEN bit 4 LINE (0 MOSI, 1 MISO), first byte lowest
        assertEquals(Pair(0x01, 0xAAL), trig(app.encSetTrigger(1, spi, AdvTrigger.Spi(listOf(0xAA), miso = false))))
        assertEquals(Pair(0x14, 0x020155AAL), trig(app.encSetTrigger(1, spi, AdvTrigger.Spi(listOf(0xAA, 0x55, 0x01, 0x02), miso = true))))
        assertEquals(Pair(0x13, 0x00FF00L), trig(app.encSetTrigger(1, spi, AdvTrigger.Spi(listOf(0x00, 0xFF, 0x00), miso = true))))
    }

    @Test fun trigSpiTooManyBytesRefused() {
        assertNull(app.encSetTrigger(1, spi, AdvTrigger.Spi(listOf(1, 2, 3, 4, 5), miso = false)))
    }

    @Test fun trigUartRxTxOnRs232AndTtl() {
        assertEquals(Pair(0x12, 0x0A0DL), trig(app.encSetTrigger(1, rs232, AdvTrigger.Uart(listOf(0x0D, 0x0A), tx = true))))
        assertEquals(Pair(0x02, 0x0A0DL), trig(app.encSetTrigger(1, rs232, AdvTrigger.Uart(listOf(0x0D, 0x0A), tx = false))))
        assertEquals(Pair(0x11, 0x41L), trig(app.encSetTrigger(1, ttl, AdvTrigger.Uart(listOf(0x41), tx = true))))
    }

    @Test fun trigUartRs485HasNoLinePicker() { // A4: RS-485 no picker; the tx choice must not change the bytes
        val a = trig(app.encSetTrigger(1, rs485, AdvTrigger.Uart(listOf(0x55), tx = false)))
        val b = trig(app.encSetTrigger(1, rs485, AdvTrigger.Uart(listOf(0x55), tx = true)))
        assertEquals("RS-485 trigger must ignore RX/TX", a, b)
        assertEquals(0x55L, a.second); assertEquals(1, a.first and 0x07)
    }

    @Test fun trigNoneIsRecordNow() { // TRIG_LEN 0 = record now
        assertEquals(0, trig(app.encSetTrigger(1, can, AdvTrigger.None)).first and 0x07)
        assertEquals(0, trig(app.encSetTrigger(1, rs232, AdvTrigger.None)).first and 0x07)
    }

    @Test fun trigDioNeverSentToFpga() { // M5: DIO has no FPGA trigger
        assertNull(app.encSetTrigger(1, AdvSettings(Proto.DIO), AdvTrigger.Dio(mapOf(1 to DioEdge.RISING))))
    }

    // ---------------- SET_SETTING (08) values: register packing from FPGA §5 ----------------
    /** Assumed setting IDs = FPGA register addresses (spec doesn't say; see status file "Spec problems"). */
    private object Id { const val UART_BAUD = 0x10; const val UART_FORMAT = 0x11; const val UART_SRC = 0x14; const val CAN_BRP = 0x20; const val SPI_MODE = 0x30; const val SPI_RATE = 0x34; const val I2C_RATE = 0x40 }

    /** register -> value from the app's settings commands: `08 req id valueLE` or, for the baud, `04 req ch baudLE32` (M4: SET_BAUD writes UART_BAUD). */
    private fun settingsMap(s: AdvSettings): Map<Int, Long> = app.encSettings(1, s).associate { c ->
        val op = c[0].toInt() and 0xFF
        assertTrue("settings use 08 (or 04 for the baud): ${AdvBytes.toHex(c)}", op == 0x08 || op == 0x04)
        if (op == 0x04) {
            assertEquals(7, c.size)
            Id.UART_BAUD to (3 until 7).fold(0L) { acc, i -> acc or ((c[i].toLong() and 0xFF) shl (8 * (i - 3))) }
        } else {
            var v = 0L
            for (i in 3 until c.size) v = v or ((c[i].toLong() and 0xFF) shl (8 * (i - 3)))
            (c[2].toInt() and 0xFF) to v
        }
    }

    @Test fun uartFormatPacking() { // bits 3:0 data, 6:4 parity (0 N 1 E 2 O 3 M 4 S), bit 7 two stop bits
        val cases = listOf(
            Triple(8, Parity.NONE, 1) to 0x08L, Triple(7, Parity.EVEN, 1) to 0x17L, Triple(9, Parity.ODD, 2) to 0xA9L,
            Triple(5, Parity.MARK, 1) to 0x35L, Triple(8, Parity.SPACE, 2) to 0xC8L, Triple(6, Parity.NONE, 2) to 0x86L,
        )
        for ((f, want) in cases) {
            val m = settingsMap(AdvSettings(Proto.UART, dataBits = f.first, parity = f.second, stopBits = f.third))
            assertEquals("UART_FORMAT for $f", want, m[Id.UART_FORMAT])
        }
    }

    @Test fun uartSrcAndBaud() {
        assertEquals(0L, settingsMap(rs232)[Id.UART_SRC])
        assertEquals(1L, settingsMap(rs485)[Id.UART_SRC])
        assertEquals(2L, settingsMap(ttl)[Id.UART_SRC])
        assertEquals(921_600L, settingsMap(ttl.copy(baud = 921_600))[Id.UART_BAUD])
    }

    @Test fun canBitrateRegister() { // FPGA §5: BRP 1 -> 1M, 3 -> 500k, 7 -> 250k, 15 -> 125k (or the bit rate itself, see spec problems)
        for ((rate, brp) in listOf(1_000_000L to 1L, 500_000L to 3L, 250_000L to 7L, 125_000L to 15L)) {
            val m = settingsMap(AdvSettings(Proto.CAN, canBitrate = rate))
            val v = m[Id.CAN_BRP] ?: m.values.firstOrNull { it == brp || it == rate }
            assertTrue("CAN $rate: got $m", v == brp || v == rate)
        }
    }

    @Test fun spiModePacking() { // bit0 CPOL, bit1 CPHA, bit2 LSB first, bit3 CS active high
        fun mode(cpol: Boolean, cpha: Boolean, lsb: Boolean = false, csHigh: Boolean = false) =
            settingsMap(AdvSettings(Proto.SPI, spiCpol = cpol, spiCpha = cpha, spiLsbFirst = lsb, spiCsActiveHigh = csHigh))[Id.SPI_MODE]
        assertEquals("mode 0", 0x0L, mode(false, false))
        assertEquals("mode 1 = CPHA only -> bit 1", 0x2L, mode(false, true))
        assertEquals("mode 2 = CPOL only -> bit 0", 0x1L, mode(true, false))
        assertEquals("mode 3", 0x3L, mode(true, true))
        assertEquals(0x4L, mode(false, false, lsb = true))
        assertEquals(0xFL, mode(true, true, lsb = true, csHigh = true))
    }

    @Test fun spiAndI2cRates() {
        assertEquals(400_000L, settingsMap(AdvSettings(Proto.I2C, i2cHz = 400_000))[Id.I2C_RATE])
        assertEquals(2_000_000L, settingsMap(AdvSettings(Proto.SPI, spiHz = 2_000_000))[Id.SPI_RATE])
    }

    @Test fun settingsOnlyForTheSelectedProtocol() {
        val m = settingsMap(AdvSettings(Proto.CAN))
        assertFalse("CAN must not write UART_FORMAT: $m", m.containsKey(Id.UART_FORMAT))
        assertTrue("I2C has no line settings besides rate: ${settingsMap(i2c)}", settingsMap(i2c).keys.all { it == Id.I2C_RATE })
    }
}
