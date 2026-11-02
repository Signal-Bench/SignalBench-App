package com.example.myapplication3.v5

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A3 table (V5_MCU_APP_SPEC). */
class StreamCutoffTest {
    private fun uart(baud: Int, iface: UartInterface = UartInterface.RS232, data: Int = 8, parity: UartParity = UartParity.NONE, stop: Int = 1) =
        UartSettings(iface, baud, data, parity, stop)

    @Test
    fun `UART 8N1 on RS-232 - 115200 streams, 230400 is record only, link limits`() {
        assertTrue(StreamCutoff.streamAllowed(uart(115_200)))
        val e = StreamCutoff.estimate(uart(230_400))
        assertFalse(e.streamAllowed)
        assertFalse(e.linkOk)
        assertTrue(e.bleOk)
        assertNotNull(e.reason)
        assertEquals(12.8 * 230_400, e.linkBps, 1e-6)
    }

    @Test
    fun `UART boundary at exactly the link limit is record only`() {
        // 218,750 × 12.8 = 2.8 Mbps exactly
        assertFalse(StreamCutoff.streamAllowed(uart(218_750)))
        assertTrue(StreamCutoff.streamAllowed(uart(218_749)))
        assertTrue(StreamCutoff.streamAllowed(uart(218_749, UartInterface.TTL)))
    }

    @Test
    fun `UART RS-485 has one line - limit about 437 kbaud`() {
        assertTrue(StreamCutoff.streamAllowed(uart(437_499, UartInterface.RS485)))
        assertFalse(StreamCutoff.streamAllowed(uart(437_500, UartInterface.RS485)))
    }

    @Test
    fun `UART other formats scale by 10 over frame bits`() {
        val e8n1 = StreamCutoff.estimate(uart(100_000))
        val e7e2 = StreamCutoff.estimate(uart(100_000, data = 7, parity = UartParity.EVEN, stop = 2)) // 11 bits
        assertEquals(e8n1.linkBps * 10 / 11, e7e2.linkBps, 1e-6)
        assertEquals(e8n1.bleBps * 10 / 11, e7e2.bleBps, 1e-6)
        assertEquals(1.7225, e8n1.bleBps / 100_000, 0.01) // spec: 1.73 × baud
    }

    @Test
    fun `CAN 500k streams, 1M is record only (BLE)`() {
        assertTrue(StreamCutoff.streamAllowed(CanSettings(500_000)))
        val e = StreamCutoff.estimate(CanSettings(1_000_000))
        assertFalse(e.streamAllowed)
        assertFalse(e.bleOk)
        assertTrue(e.linkOk)
        assertEquals(2.04, e.bleBps / 1e6, 0.01)
        assertEquals(1.40, e.linkBps / 1e6, 0.01)
    }

    @Test
    fun `I2C 100k and 400k stream, 1 MHz record only`() {
        assertTrue(StreamCutoff.streamAllowed(I2cSettings(100_000)))
        assertTrue(StreamCutoff.streamAllowed(I2cSettings(400_000)))
        assertFalse(StreamCutoff.streamAllowed(I2cSettings(1_000_000)))
        assertEquals(2.51, StreamCutoff.estimate(I2cSettings(1_000_000)).bleBps / 1e6, 0.01)
    }

    @Test
    fun `SPI limit about 550 kHz by BLE`() {
        assertTrue(StreamCutoff.streamAllowed(SpiSettings(clockHz = 550_000)))
        assertFalse(StreamCutoff.streamAllowed(SpiSettings(clockHz = 552_000)))
        val e = StreamCutoff.estimate(SpiSettings(clockHz = 1_000_000))
        assertEquals(3.63, e.bleBps / 1e6, 0.01)
        assertEquals(3.0, e.linkBps / 1e6, 0.01)
    }

    @Test
    fun `DIO always streams`() {
        val e = StreamCutoff.estimate(DioSettings)
        assertTrue(e.streamAllowed)
        assertNull(e.reason)
    }

    @Test
    fun `record capacity matches the spec examples`() {
        val can = StreamCutoff.recordCapacity(CanSettings(1_000_000))
        assertEquals(6553, can.units)
        assertEquals(0.75, can.seconds!!, 0.01)
        val u = StreamCutoff.recordCapacity(uart(230_400))
        assertEquals(16384, u.units)
        assertEquals(0.36, u.seconds!!, 0.01)
        assertEquals(6553, StreamCutoff.recordCapacity(I2cSettings(400_000)).units)
        assertEquals(5461, StreamCutoff.recordCapacity(SpiSettings()).units)
        assertNull(StreamCutoff.recordCapacity(DioSettings).seconds)
    }

    @Test
    fun `limits are the spec constants`() {
        assertEquals(2_000_000L, StreamCutoff.BLE_LIMIT_BPS)
        assertEquals(2_800_000L, StreamCutoff.LINK_LIMIT_BPS)
    }
}
