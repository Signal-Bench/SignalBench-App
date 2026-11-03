package com.example.myapplication3.adv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * A3 streaming cutoff: stream only if BLE estimate < 2 Mbps AND link estimate < 2.8 Mbps (strict <).
 * Expected boundaries derived by hand from the A3 table:
 *  UART 8N1 2 lines: link 12.8 x baud -> 2.8e6 / 12.8 = 218,750 baud (at/above = record-only)
 *  UART 8N1 RS-485:  link 6.4 x baud  -> 437,500
 *  other UART formats: x 10 / frameBits  (frameBits = 1 + data + parity + stop)
 *  CAN: 2.04 x R -> 500k streams, 1M record-only
 *  I2C: 2.51 x f -> ~797-798 kHz; SPI: 3.63 x f (BLE) -> ~551 kHz; DIO always streams
 * Record capacity: 128 KB = 131,072 B; CAN/I2C 20 B, UART 8 B, SPI 24 B records (FPGA §8).
 */
class AdvCutoffTest {
    @get:Rule val bound = AdvBoundRule()
    private val app: AdvApp = AdvBindings

    private fun uart(iface: UartIf, baud: Long, data: Int = 8, parity: Parity = Parity.NONE, stop: Int = 1) =
        AdvSettings(Proto.UART, uartIf = iface, baud = baud, dataBits = data, parity = parity, stopBits = stop)

    private fun streams(s: AdvSettings) = app.cutoff(s).streamAllowed
    private fun assertStreams(s: AdvSettings) = assertTrue("should stream: $s", streams(s))
    private fun assertRecordOnly(s: AdvSettings) {
        val c = app.cutoff(s)
        assertFalse("should be record-only: $s", c.streamAllowed)
        assertTrue("A3: record-only needs a one-line reason: '${c.reason}'", c.reason.isNotBlank() && !c.reason.contains('\n'))
    }

    // ---- UART ----
    @Test fun uartSpecExamples() { // "115200 streams; 230400 is record-only"
        assertStreams(uart(UartIf.RS232, 115_200))
        assertRecordOnly(uart(UartIf.RS232, 230_400))
        assertStreams(uart(UartIf.TTL, 115_200))
        assertRecordOnly(uart(UartIf.TTL, 230_400))
        assertStreams(uart(UartIf.RS485, 230_400))
        assertRecordOnly(uart(UartIf.RS485, 460_800))
    }

    @Test fun uart8n1TwoLineBoundary218750() {
        assertStreams(uart(UartIf.RS232, 218_749))
        assertRecordOnly(uart(UartIf.RS232, 218_750)) // exactly at the limit: strict <
        assertStreams(uart(UartIf.TTL, 218_749))
        assertRecordOnly(uart(UartIf.TTL, 218_750))
    }

    @Test fun uart8n1Rs485Boundary437500() {
        assertStreams(uart(UartIf.RS485, 437_499))
        assertRecordOnly(uart(UartIf.RS485, 437_500))
        assertRecordOnly(uart(UartIf.RS485, 1_500_000))
    }

    @Test fun uartOtherFormatsScaleBy10OverFrameBits() {
        // 8E1 = 11 bits: 218,750 x 11/10 = 240,625
        assertStreams(uart(UartIf.RS232, 240_000, parity = Parity.EVEN))
        assertRecordOnly(uart(UartIf.RS232, 241_000, parity = Parity.EVEN))
        // 8N2 = 11 bits too
        assertStreams(uart(UartIf.RS232, 240_000, stop = 2))
        assertRecordOnly(uart(UartIf.RS232, 241_000, stop = 2))
        // 7N1 = 9 bits: 196,875
        assertStreams(uart(UartIf.TTL, 196_000, data = 7))
        assertRecordOnly(uart(UartIf.TTL, 197_000, data = 7))
        // 9E2 = 13 bits: 284,375
        assertStreams(uart(UartIf.TTL, 284_000, data = 9, parity = Parity.EVEN, stop = 2))
        assertRecordOnly(uart(UartIf.TTL, 285_000, data = 9, parity = Parity.EVEN, stop = 2))
        // 5N1 RS-485 = 7 bits, one line: 437,500 x 7/10 = 306,250
        assertStreams(uart(UartIf.RS485, 306_000, data = 5))
        assertRecordOnly(uart(UartIf.RS485, 307_000, data = 5))
        // mark/space count as a parity bit
        assertStreams(uart(UartIf.TTL, 240_000, parity = Parity.MARK))
        assertRecordOnly(uart(UartIf.TTL, 241_000, parity = Parity.SPACE))
    }

    // ---- CAN ----
    @Test fun canBitrates() {
        assertStreams(AdvSettings(Proto.CAN, canBitrate = 125_000))
        assertStreams(AdvSettings(Proto.CAN, canBitrate = 250_000))
        assertStreams(AdvSettings(Proto.CAN, canBitrate = 500_000))
        assertRecordOnly(AdvSettings(Proto.CAN, canBitrate = 1_000_000))
    }

    // ---- I2C ----
    @Test fun i2cRates() {
        assertStreams(AdvSettings(Proto.I2C, i2cHz = 100_000))
        assertStreams(AdvSettings(Proto.I2C, i2cHz = 400_000))
        assertStreams(AdvSettings(Proto.I2C, i2cHz = 790_000))
        assertRecordOnly(AdvSettings(Proto.I2C, i2cHz = 800_000))
        assertRecordOnly(AdvSettings(Proto.I2C, i2cHz = 1_000_000))
        assertRecordOnly(AdvSettings(Proto.I2C, i2cHz = 3_400_000))
    }

    // ---- SPI ----
    @Test fun spiRates() {
        assertStreams(AdvSettings(Proto.SPI, spiHz = 100_000))
        assertStreams(AdvSettings(Proto.SPI, spiHz = 550_000))
        assertRecordOnly(AdvSettings(Proto.SPI, spiHz = 552_000))
        assertRecordOnly(AdvSettings(Proto.SPI, spiHz = 1_000_000))
        assertRecordOnly(AdvSettings(Proto.SPI, spiHz = 10_000_000))
    }

    @Test fun spiModeDoesNotChangeCutoff() {
        val base = AdvSettings(Proto.SPI, spiHz = 500_000)
        assertStreams(base.copy(spiCpol = true, spiCpha = true, spiLsbFirst = true, spiCsActiveHigh = true))
    }

    // ---- DIO ----
    @Test fun dioAlwaysStreams() {
        assertStreams(AdvSettings(Proto.DIO))
        assertStreams(AdvSettings(Proto.DIO, baud = 1_500_000, canBitrate = 1_000_000, spiHz = 50_000_000, i2cHz = 5_000_000))
    }

    // ---- record capacity (A3 "Record capacity in the UI") ----
    private fun numbers(text: String): List<Double> =
        Regex("""\d[\d,]*(\.\d+)?""").findAll(text).map { it.value.replace(",", "").toDouble() }.toList()

    private fun checkCap(s: AdvSettings, recMin: Long, recMax: Long, secMin: Double?, secMax: Double?) {
        val c = app.capacity(s)
        assertTrue("records ${c.records} not in $recMin..$recMax for $s", c.records in recMin..recMax)
        val n = numbers(c.text)
        assertTrue("text '${c.text}' lacks a count in $recMin..$recMax", n.any { it >= recMin && it <= recMax })
        if (secMin != null && secMax != null) {
            val sec = nn(c.seconds, "no duration for $s")
            assertTrue("seconds $sec not in $secMin..$secMax for $s", sec in secMin..secMax)
            assertTrue("text '${c.text}' lacks the duration", n.any { it in secMin - 0.006..secMax + 0.006 || it / 1000 in secMin..secMax })
        }
    }

    @Test fun capacityCan() { // ~6,500 frames, ~0.75 s at 1 Mbit/s
        checkCap(AdvSettings(Proto.CAN, canBitrate = 1_000_000), 6_500, 6_554, 0.74, 0.76)
        checkCap(AdvSettings(Proto.CAN, canBitrate = 500_000), 6_500, 6_554, 1.48, 1.51)
    }

    @Test fun capacityUart() { // ~16,000 bytes, ~0.36 s at 230400 with both lines full
        checkCap(uart(UartIf.RS232, 230_400), 16_000, 16_384, 0.35, 0.36)
        checkCap(uart(UartIf.RS485, 230_400), 16_000, 16_384, 0.70, 0.72) // one line: twice as long
    }

    @Test fun capacityI2c() { // ~6,500 transactions; 83 clocks each
        checkCap(AdvSettings(Proto.I2C, i2cHz = 1_000_000), 6_500, 6_554, 0.53, 0.56)
    }

    @Test fun capacitySpi() { // ~5,400 transfers of up to 8 bytes; 64 clocks each
        checkCap(AdvSettings(Proto.SPI, spiHz = 1_000_000), 5_400, 5_462, 0.34, 0.36)
    }

    @Test fun capacityRecordCountIndependentOfRate() {
        assertEquals(app.capacity(AdvSettings(Proto.CAN, canBitrate = 125_000)).records, app.capacity(AdvSettings(Proto.CAN, canBitrate = 1_000_000)).records)
    }
}
