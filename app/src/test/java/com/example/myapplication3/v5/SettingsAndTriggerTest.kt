package com.example.myapplication3.v5

import com.example.myapplication3.data.ble.BenchControlProtocol
import com.example.myapplication3.data.model.ProtocolData
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsAndTriggerTest {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun `UART format register packs data parity stop`() {
        assertEquals(0x08, UartSettings(dataBits = 8).formatRegister)                                   // 8N1
        assertEquals(0x17, UartSettings(dataBits = 7, parity = UartParity.EVEN).formatRegister)          // 7E1
        assertEquals(0xA9, UartSettings(dataBits = 9, parity = UartParity.ODD, stopBits = 2).formatRegister)
        assertEquals("7E1", UartSettings(dataBits = 7, parity = UartParity.EVEN).formatName)
    }

    @Test
    fun `baud limits per interface`() {
        assertNull(UartSettings(UartInterface.RS232, 250_000).validate())
        assertNotNull(UartSettings(UartInterface.RS232, 250_001).validate())
        assertNull(UartSettings(UartInterface.RS485, 1_500_000).validate())
        assertNotNull(UartSettings(UartInterface.TTL, 1_500_001).validate())
        assertNotNull(UartSettings(UartInterface.TTL, 299).validate())
        assertNotNull(UartSettings(dataBits = 4).validate())
    }

    @Test
    fun `CAN BRP at 24 MHz and SPI mode register`() {
        assertEquals(listOf(15, 7, 3, 1), CanSettings.BITRATES.map { CanSettings.brpFor(it) })
        assertNull(CanSettings.brpFor(800_000))
        assertEquals(0x00, SpiSettings(mode = 0).modeRegister)
        assertEquals(0x02, SpiSettings(mode = 1).modeRegister) // CPHA
        assertEquals(0x01, SpiSettings(mode = 2).modeRegister) // CPOL
        assertEquals(0x0F, SpiSettings(mode = 3, lsbFirst = true, csActiveHigh = true).modeRegister)
    }

    @Test
    fun `register writes per protocol`() {
        assertEquals(listOf(Reg.UART_SRC to 2L, Reg.UART_FORMAT to 8L, Reg.UART_BAUD to 9600L),
            UartSettings(UartInterface.TTL, 9600).registerWrites())
        assertEquals(listOf(Reg.CAN_BRP to 1L), CanSettings(1_000_000).registerWrites())
        assertEquals(listOf(Reg.I2C_RATE to 400_000L), I2cSettings(400_000).registerWrites())
        assertTrue(DioSettings.registerWrites().isEmpty())
    }

    @Test
    fun `trigger encoding per FPGA section 6`() {
        assertEquals(TriggerRegs(1, 0x123), TriggerEncoder.encode(Protocol.CAN, TriggerConfig.Can(0x123, false)))
        assertEquals(TriggerRegs(1, 0x8000_0000L or 0x1ABCDEF), TriggerEncoder.encode(Protocol.CAN, TriggerConfig.Can(0x1ABCDEF, true)))
        assertNull(TriggerEncoder.encode(Protocol.CAN, TriggerConfig.Can(0x800, false))) // std > 0x7FF
        assertEquals(TriggerRegs(1, 0x48), TriggerEncoder.encode(Protocol.I2C, TriggerConfig.I2c(0x48)))
        assertNull(TriggerEncoder.encode(Protocol.I2C, TriggerConfig.I2c(0x80)))
        assertEquals(TriggerRegs(0x12, 0x55AA), TriggerEncoder.encode(Protocol.SPI, TriggerConfig.Bytes(listOf(0xAA, 0x55), Line.TX_OR_MISO)))
        assertEquals(TriggerRegs(0x14, 0x04030201), TriggerEncoder.encode(Protocol.UART, TriggerConfig.Bytes(listOf(1, 2, 3, 4), Line.TX_OR_MISO), UartInterface.RS232))
        // RS-485: one line, line bit forced 0
        assertEquals(TriggerRegs(0x01, 0x41), TriggerEncoder.encode(Protocol.UART, TriggerConfig.Bytes(listOf(0x41), Line.TX_OR_MISO), UartInterface.RS485))
        assertNull(TriggerEncoder.encode(Protocol.UART, TriggerConfig.Bytes(listOf(1, 2, 3, 4, 5))))
        assertEquals(TriggerRegs(0, 0), TriggerEncoder.encode(Protocol.CAN, TriggerConfig.None))
        assertNull(TriggerEncoder.encode(Protocol.DIO, TriggerConfig.Dio(mapOf(0 to DioEdge.RISING))))
    }

    @Test
    fun `hex parsing`() {
        assertEquals(listOf(0xAA, 0x55), TriggerEncoder.parseHexBytes("AA 55"))
        assertEquals(listOf(0xAA, 0x55), TriggerEncoder.parseHexBytes("0xaa,0x55"))
        assertNull(TriggerEncoder.parseHexBytes("A"))
        assertNull(TriggerEncoder.parseHexBytes("ZZ"))
        assertEquals(0x1ABCDEFL, TriggerEncoder.parseHex("0x1ABCDEF"))
    }

    @Test
    fun `app-side byte trigger rolls across records on the chosen line`() {
        val m = AppTriggerMatcher(Protocol.UART, TriggerConfig.Bytes(listOf(0xAA, 0x55), Line.RX_OR_MOSI), UartInterface.RS232)
        assertFalse(m.offer(ProtocolData.UART("RX", b(0x01, 0xAA), channel = 0)))
        assertFalse(m.offer(ProtocolData.UART("TX", b(0x55), channel = 1))) // other line ignored
        assertTrue(m.offer(ProtocolData.UART("RX", b(0x55), channel = 0)))
        val spi = AppTriggerMatcher(Protocol.SPI, TriggerConfig.Bytes(listOf(0x9F), Line.TX_OR_MISO))
        assertFalse(spi.offer(ProtocolData.SPI(0, b(0x9F), b(0x00))))
        assertTrue(spi.offer(ProtocolData.SPI(0, b(0x00), b(0x9F))))
    }

    @Test
    fun `app-side CAN, I2C and DIO triggers`() {
        val can = AppTriggerMatcher(Protocol.CAN, TriggerConfig.Can(0x123, false))
        assertTrue(can.offer(ProtocolData.CAN(0x123, 0, ByteArray(0))))
        assertFalse(can.offer(ProtocolData.CAN(0x123, 0, ByteArray(0), extended = true)))
        val i2c = AppTriggerMatcher(Protocol.I2C, TriggerConfig.I2c(0x48))
        assertTrue(i2c.offer(ProtocolData.I2C(0x48, "Read", ByteArray(0))))
        val dio = AppTriggerMatcher(Protocol.DIO, TriggerConfig.Dio(mapOf(2 to DioEdge.FALLING)))
        assertFalse(dio.offer(ProtocolData.Dio(0x00, 0x00, 0)))  // snapshot never fires
        assertFalse(dio.offer(ProtocolData.Dio(0x04, 0x04, 10))) // rising on IDC3
        assertTrue(dio.offer(ProtocolData.Dio(0x00, 0x04, 20)))  // falling on IDC3
    }

    @Test
    fun `V5 command encodings`() {
        assertArrayEquals(b(0x08, 7, 0x11, 0x17, 0, 0, 0), BenchControlProtocol.encodeSetSetting(7, Reg.UART_FORMAT, 0x17))
        assertArrayEquals(b(0x09, 7, 0x20), BenchControlProtocol.encodeGetSetting(7, Reg.CAN_BRP))
        assertArrayEquals(b(0x0A, 1, 0x12, 0xAA, 0x55, 0, 0), BenchControlProtocol.encodeSetTrigger(1, 0x12, 0x55AA))
        assertArrayEquals(b(0x0B, 2), BenchControlProtocol.encodeArmRecord(2))
        assertArrayEquals(b(0x0C, 3), BenchControlProtocol.encodeStop(3))
        assertArrayEquals(b(0x0D, 4), BenchControlProtocol.encodeGetCaptureStatus(4))
        assertArrayEquals(b(0x0E, 5), BenchControlProtocol.encodeDownload(5))
        val st = BenchControlProtocol.decodeCaptureStatus(b(0x54, 0x03, 0, 0, 0x00, 0x10, 0, 0))!!
        assertEquals(BenchControlProtocol.STATE_DONE, st.state)
        assertTrue(st.rateError)
        assertTrue(st.dropped)
        assertEquals(3, st.protocol)
        assertEquals(4096L, st.recBytes)
        assertNull(BenchControlProtocol.decodeCaptureStatus(b(1, 2, 3)))
    }
}
