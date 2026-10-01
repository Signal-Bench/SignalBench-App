package com.example.myapplication3

import com.example.myapplication3.data.model.ProtocolData
import com.example.myapplication3.data.tlv.TlvDecoder
import com.example.myapplication3.data.tlv.TlvPacket
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class TlvDecoderTest {

    @Test
    fun `test decode multiple packets`() {
        val data = byteArrayOf(
            0x12, 0x03, 0x0A, 0x01, 0x0B, // I2C: Type 18, Len 3, Data [0x0A, 0x01, 0x0B]
            0x32, 0x02, 0x05, 0x01        // Digital IO: Type 50, Len 2, Data [0x05, 0x01]
        )
        val packets = TlvDecoder.decode(data)
        assertEquals(2, packets.size)

        assertEquals(0x12, packets[0].type)
        assertEquals(3, packets[0].length)
        assertArrayEquals(byteArrayOf(0x0A, 0x01, 0x0B), packets[0].value)

        assertEquals(0x32, packets[1].type)
        assertEquals(2, packets[1].length)
        assertArrayEquals(byteArrayOf(0x05, 0x01), packets[1].value)
    }

    @Test
    fun `test parse I2C packet`() {
        val value = byteArrayOf(0x50, 0x01, 0xDE.toByte(), 0xAD.toByte()) // Address 0x50, Op Write, Data [0xDE, 0xAD]
        val packet = TlvPacket(TlvDecoder.TYPE_I2C, value.size, value)
        val result = TlvDecoder.parseProtocolData(packet)

        assertTrue(result is ProtocolData.I2C)
        val i2c = result as ProtocolData.I2C
        assertEquals(0x50, i2c.address)
        assertEquals("Write", i2c.operation)
        assertArrayEquals(byteArrayOf(0xDE.toByte(), 0xAD.toByte()), i2c.data)
    }

    @Test
    fun `test parse Digital IO packet`() {
        val value = byteArrayOf(0x07, 0x01) // Pin 7, State High
        val packet = TlvPacket(TlvDecoder.TYPE_DIGITAL_IO, value.size, value)
        val result = TlvDecoder.parseProtocolData(packet)

        assertTrue(result is ProtocolData.DigitalIO)
        val dio = result as ProtocolData.DigitalIO
        assertEquals(7, dio.pin)
        assertTrue(dio.state)
    }

    @Test
    fun `test parse UART packet`() {
        val value = byteArrayOf(0x01, 'H'.code.toByte(), 'i'.code.toByte()) // TX, "Hi"
        val packet = TlvPacket(TlvDecoder.TYPE_UART, value.size, value)
        val result = TlvDecoder.parseProtocolData(packet)

        assertTrue(result is ProtocolData.UART)
        val uart = result as ProtocolData.UART
        assertEquals("TX", uart.direction)
        assertArrayEquals(byteArrayOf('H'.code.toByte(), 'i'.code.toByte()), uart.data)
    }

    @Test
    fun `test parse CAN packet`() {
        val id = 0x123
        val dlc = 4
        val data = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        
        val buffer = ByteBuffer.allocate(5 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(id)
        buffer.put(dlc.toByte())
        buffer.put(data)
        
        val value = buffer.array()
        val packet = TlvPacket(TlvDecoder.TYPE_CAN, value.size, value)
        val result = TlvDecoder.parseProtocolData(packet)

        assertTrue(result is ProtocolData.CAN)
        val can = result as ProtocolData.CAN
        assertEquals(0x123, can.id)
        assertEquals(4, can.dlc)
        assertArrayEquals(data, can.data)
    }

    @Test
    fun `test incomplete packet`() {
        val data = byteArrayOf(0x12, 0x05, 0x01, 0x02) // Type 18, Len 5, but only 2 bytes available
        val packets = TlvDecoder.decode(data)
        assertEquals(0, packets.size)
    }
}
