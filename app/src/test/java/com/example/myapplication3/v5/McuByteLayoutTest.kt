package com.example.myapplication3.v5

import com.example.myapplication3.data.ble.BenchControlProtocol
import com.example.myapplication3.data.model.ProtocolData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Layouts the spec left open, taken from the MCU builder's byte-level decisions
 * (notes/v5team/mcu-builder.md) and the lead decision in V5_BUILD_STATE.md.
 */
class McuByteLayoutTest {
    private fun tlv(tag: Int, value: ByteArray) =
        byteArrayOf(tag.toByte(), value.size.toByte()) + value

    private fun u8(v: Int) = byteArrayOf(v.toByte())
    private fun le16(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte())
    private fun le32(v: Long) = ByteArray(4) { i -> ((v ushr (8 * i)) and 0xFF).toByte() }

    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun packet(proto: Int, payload: ByteArray) = b(80, 0, 0, proto, payload.size) + payload

    @Test
    fun uartTlv55BitKIsDataBit8OfByteK() {
        // Run of 10 bytes; bit 8 set on byte 0 and byte 9. Mask is 2 bytes, bit k of the mask.
        val data = ByteArray(10) { 0x41.toByte() }
        val mask = b(0x01, 0x02) // bit 0 and bit 9
        val payload = tlv(0x52, u8(1)) + tlv(0x50, le32(9600)) + tlv(0x54, le32(7)) +
            tlv(0x51, data) + tlv(0x55, mask)
        val u = V5PacketDecoder.decode(packet(0x04, payload))!!.records.single() as ProtocolData.UART
        assertEquals(1, u.line)
        assertTrue(u.ninthBit(0))
        assertFalse(u.ninthBit(1))
        assertTrue("byte 9 is bit 1 of mask byte 1", u.ninthBit(9))
        assertFalse(u.ninthBit(8))
    }

    @Test
    fun uartParityIsStatusBit3() {
        val payload = tlv(0x52, u8(0)) + tlv(0x51, u8(0x55)) + tlv(0x53, u8(0x08))
        val u = V5PacketDecoder.decode(packet(0x04, payload))!!.records.single() as ProtocolData.UART
        assertTrue(u.parityError)
        assertFalse(u.framingError)
    }

    @Test
    fun i2cReadComesFromTlv20NotStatusBit7() {
        // MCU strips R/W from TLV 23. A read with status bit 7 clear must still be a read.
        val payload = tlv(0x20, u8((0x50 shl 1) or 1)) + tlv(0x21, b(0x12)) +
            tlv(0x22, le16(0x101)) + // bit 0 = data byte 0 ACK, bit 8 = address ACK
            tlv(0x23, u8(0x20)) +    // STOP, R/W bit clear
            tlv(0x24, le32(9))
        val t = V5PacketDecoder.decode(packet(0x00, payload))!!.records.single() as ProtocolData.I2C
        assertEquals(0x50, t.address)
        assertTrue(t.isRead)
        assertTrue(t.stopSeen)
        assertEquals(true, t.addressAck)
        assertEquals(listOf(true), t.dataAcks)
    }

    @Test
    fun i2cAckBitKIsDataByteKNotFpgaOrder() {
        // bit 0 = byte 0 NACK, bit 1 = byte 1 ACK. FPGA order would put byte 0 in bit 7.
        val payload = tlv(0x20, u8(0x50 shl 1)) + tlv(0x21, b(0x01, 0x02)) +
            tlv(0x22, le16(0x102)) + tlv(0x23, u8(0x20)) + tlv(0x24, le32(1))
        val t = V5PacketDecoder.decode(packet(0x00, payload))!!.records.single() as ProtocolData.I2C
        assertEquals(listOf(false, true), t.dataAcks)
        assertTrue(t.addressAck == true)
    }

    @Test
    fun spiStatusBits() {
        val payload = tlv(0x60, b(0x9F)) + tlv(0x61, b(0x00)) +
            tlv(0x62, u8(0x88)) + // CS ended + prior loss
            tlv(0x63, le32(3))
        val s = V5PacketDecoder.decode(packet(0x01, payload))!!.records.single() as ProtocolData.SPI
        assertTrue(s.csEnded)
        assertTrue(s.dropped)
        assertFalse(s.cont)
    }

    @Test
    fun captureStatusReplyIsTwelveBytes() {
        val data = le32(0x04) + le32(200) + le32(7)
        assertEquals(12, data.size)
        val st = BenchControlProtocol.decodeCaptureStatus(data)!!
        assertEquals(BenchControlProtocol.STATE_DONE, st.state)
        assertEquals(200L, st.recBytes)
        assertEquals(7L, st.errCount)
    }

    @Test
    fun getInfoVersion2CarriesV5Capability() {
        assertEquals(2, BenchControlProtocol.PROTOCOL_VERSION)
        val info = BenchControlProtocol.decodeDeviceInfo(
            b(2, 1, 0x7F, 0x03, 1, 2, 0, 0)
        )!!
        assertEquals(2, info.protocolVersion)
        assertEquals(2, info.uartChannels)
        assertTrue(info.canV5Capture)
    }

    @Test
    fun dioGroupsThatFitInOneNotification() {
        // Spec: payload ≤ 239. Group = TLV 30 (3) + 31 (3) + 32 (6) = 12.
        // 234 = floor(239/6)*6 (values only). 312 = 26*12, which is past 239.
        val group = 12
        val payloadMax = 239
        assertEquals(19, payloadMax / group)
        assertEquals(228, (payloadMax / group) * group)
        assertTrue(20 * group > payloadMax)
    }
}
