package com.example.myapplication3

import com.example.myapplication3.data.model.ProtocolData
import com.example.myapplication3.data.tlv.SbFrameDecoder
import com.example.myapplication3.data.tlv.StatusPacketDecoder
import org.junit.Assert.*
import org.junit.Test

/** Status-prefix packets (firmware docs/STATUS_TLV_PACKET_FORMAT.md). */
class StatusPacketDecoderTest {

    private fun hex(s: String): ByteArray =
        s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // 5-byte header: 39 (battery 57%), 00, 00, 01 (SPI), 05 (length)
    private val specSpi = "39 00 00 01 05   20 01 00 21 00"

    @Test
    fun `spec SPI example`() {
        val p = StatusPacketDecoder.decode(hex(specSpi))!!
        assertEquals(57, p.batteryPercent)
        assertEquals(0, p.fpgaErrorBits)
        assertEquals(0, p.mcuErrorBits)
        assertTrue(p.fpgaErrors.isEmpty())
        assertTrue(p.mcuErrors.isEmpty())
        assertEquals(SbFrameDecoder.TRANSPORT_SPI, p.transport)
        assertArrayEquals(hex("20 01 00 21 00"), p.payload)
    }

    @Test
    fun `battery FF is unknown, error bits become names, FF is no protocol selected`() {
        // Battery FF, FPGA 41, MCU FF, Protocol 03 (CAN), Length 00
        val p = StatusPacketDecoder.decode(hex("FF 41 FF 03 00"))!!
        assertNull(p.batteryPercent)
        assertEquals(
            listOf("Bad SPI-link sync", "Capture error (CAN error, UART framing error or break)"),
            p.fpgaErrors
        )
        assertEquals(listOf("No protocol selected"), p.mcuErrors)
        assertArrayEquals(ByteArray(0), p.payload)
        assertEquals(8, StatusPacketDecoder.fpgaErrorNames(0xFF).size)
        // 0xFF mcuErrorNames should be exactly 1 ("No protocol selected")
        assertEquals(1, StatusPacketDecoder.mcuErrorNames(0xFF).size)
    }

    @Test
    fun `battery 0 and 100 accepted, 101 and FE rejected`() {
        assertEquals(0, StatusPacketDecoder.decode(hex("00 00 00 04 00"))!!.batteryPercent)
        assertEquals(100, StatusPacketDecoder.decode(hex("64 00 00 04 00"))!!.batteryPercent)
        assertNull(StatusPacketDecoder.decode(hex("65 00 00 04 00")))
        assertNull(StatusPacketDecoder.decode(hex("FE 00 00 04 00")))
    }

    @Test
    fun `invalid header rejected`() {
        assertNull(StatusPacketDecoder.decode(hex("39 00 00 01"))) // too short
        assertNull(StatusPacketDecoder.decode(hex("39 00 00 05 00"))) // unknown transport
        assertNull(StatusPacketDecoder.decode(hex("39 00 00 01 02   00"))) // length mismatch
    }

    @Test
    fun `oversized packet rejected, 244 accepted`() {
        // 5 byte header + 239 bytes payload = 244 bytes
        fun packet(dataLen: Int) = hex("39 00 00 01") + byteArrayOf(dataLen.toByte()) + ByteArray(dataLen)
        assertNotNull(StatusPacketDecoder.decode(packet(239)))  // 5 + 239 = 244
        assertNull(StatusPacketDecoder.decode(packet(240)))     // 245
    }

    @Test
    fun `old SB frame is not mistaken for a status packet`() {
        // 53 42 01 00 07... 
        // byte 3 is 00, length is 07... mismatch!
        assertNull(StatusPacketDecoder.decode(hex("53 42 01 00 07 00 0F 00  01 01 03  40 04 23 01 00 00  41 01 08")))
    }

    @Test
    fun `toSbFrame reuses SB CAN grouping`() {
        // 39 (batt), 00, 00, 03 (CAN), 1D (len = 29 bytes)
        val payload = "40 04 23 01 00 00  41 01 08  42 08 11 22 33 44 55 66 77 88  43 02 18 00  44 04 45 23 01 00"
        val bytes = hex("39 00 00 03 1D $payload")
        val f = StatusPacketDecoder.toSbFrame(bytes, now = 1000L)!!
        assertEquals(SbFrameDecoder.TRANSPORT_CAN, f.transport)
        val c = f.items.single() as ProtocolData.CAN
        assertEquals(0x123, c.id)
        assertEquals(8, c.dlc)
        assertEquals(0x12345L, c.fpgaTimestamp)
        assertTrue(f.otherTlvs.isEmpty())
    }

    @Test
    fun `toSbFrame passes SPI payload through as a single Tlv, rejects invalid packets`() {
        val f = StatusPacketDecoder.toSbFrame(hex(specSpi))!!
        assertEquals(SbFrameDecoder.TRANSPORT_SPI, f.transport)
        assertTrue(f.items.isEmpty())
        
        assertEquals(1, f.otherTlvs.size)
        assertEquals(0x22, f.otherTlvs[0].type) // TYPE_SPI mapped to 0x22
        assertArrayEquals(hex("20 01 00 21 00"), f.otherTlvs[0].value)
        
        assertNull(StatusPacketDecoder.toSbFrame(hex("65 00 00 04 00")))
    }
}
