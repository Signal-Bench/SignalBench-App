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

    private val specSpi = "39 00 00   01 01 01   20 01 00   21 01 00   22 04 34 12 CD AB"

    @Test
    fun `spec SPI example`() {
        val p = StatusPacketDecoder.decode(hex(specSpi))!!
        assertEquals(57, p.batteryPercent)
        assertEquals(0, p.fpgaErrorBits)
        assertEquals(0, p.mcuErrorBits)
        assertTrue(p.fpgaErrors.isEmpty())
        assertTrue(p.mcuErrors.isEmpty())
        assertEquals(SbFrameDecoder.TRANSPORT_SPI, p.transport)
        assertEquals(
            listOf(
                SbFrameDecoder.Tlv(0x20, hex("00")),
                SbFrameDecoder.Tlv(0x21, hex("00")),
                SbFrameDecoder.Tlv(0x22, hex("34 12 CD AB"))
            ),
            p.tlvs
        )
    }

    @Test
    fun `battery FF is unknown, error bits become names`() {
        val p = StatusPacketDecoder.decode(hex("FF 41 90  01 01 03"))!!
        assertNull(p.batteryPercent)
        assertEquals(
            listOf("Bad SPI-link sync", "Capture error (CAN error, UART framing error or break)"),
            p.fpgaErrors
        )
        assertEquals(listOf("Battery gauge unavailable", "Reserved MCU error bit 7"), p.mcuErrors)
        assertTrue(p.tlvs.isEmpty())
        assertEquals(8, StatusPacketDecoder.fpgaErrorNames(0xFF).size)
        assertEquals(8, StatusPacketDecoder.mcuErrorNames(0xFF).toSet().size)
    }

    @Test
    fun `battery 0 and 100 accepted, 101 and FE rejected`() {
        assertEquals(0, StatusPacketDecoder.decode(hex("00 00 00 01 01 04"))!!.batteryPercent)
        assertEquals(100, StatusPacketDecoder.decode(hex("64 00 00 01 01 04"))!!.batteryPercent)
        assertNull(StatusPacketDecoder.decode(hex("65 00 00 01 01 04")))
        assertNull(StatusPacketDecoder.decode(hex("FE 00 00 01 01 04")))
    }

    @Test
    fun `missing, malformed or duplicate transport TLV rejected`() {
        assertNull(StatusPacketDecoder.decode(hex("39 00 00  20 01 00")))             // no transport TLV
        assertNull(StatusPacketDecoder.decode(hex("39 00 00  01 02 01 00")))          // wrong length
        assertNull(StatusPacketDecoder.decode(hex("39 00 00  01 01 05")))             // unknown transport
        assertNull(StatusPacketDecoder.decode(hex("39 00 00  01 01 01  01 01 03")))   // duplicate
        assertNull(StatusPacketDecoder.decode(hex("39 00 00  01 01")))                // too short
    }

    @Test
    fun `truncated TLV header or value rejected`() {
        val full = hex(specSpi)
        assertNull(StatusPacketDecoder.decode(full.copyOf(full.size - 1)))  // value cut
        assertNull(StatusPacketDecoder.decode(hex("39 00 00  01 01 01  20")))  // header cut
        assertNull(StatusPacketDecoder.decode(hex("39 00 00  01 01 01  22 05 34 12 CD AB")))
    }

    @Test
    fun `oversized packet rejected, 244 accepted`() {
        fun packet(dataLen: Int) = hex("39 00 00 01 01 01 22") + byteArrayOf(dataLen.toByte()) + ByteArray(dataLen)
        assertNotNull(StatusPacketDecoder.decode(packet(236)))  // 8 + 236 = 244
        assertNull(StatusPacketDecoder.decode(packet(237)))     // 245
    }

    @Test
    fun `unknown TLV types are kept and skipped by length`() {
        val p = StatusPacketDecoder.decode(hex("39 00 00  01 01 02  EE 03 01 02 03  31 01 05"))!!
        assertEquals(listOf(0xEE, 0x31), p.tlvs.map { it.type })
    }

    @Test
    fun `old SB frame is not mistaken for a status packet`() {
        assertNull(StatusPacketDecoder.decode(hex("53 42 01 00 07 00 0F 00  01 01 03  40 04 23 01 00 00  41 01 08")))
    }

    @Test
    fun `toSbFrame reuses SB CAN grouping`() {
        val bytes = hex("39 00 00  01 01 03  40 04 23 01 00 00  41 01 08  42 08 11 22 33 44 55 66 77 88  " +
            "43 02 18 00  44 04 45 23 01 00")
        val f = StatusPacketDecoder.toSbFrame(bytes, now = 1000L)!!
        assertEquals(SbFrameDecoder.TRANSPORT_CAN, f.transport)
        val c = f.items.single() as ProtocolData.CAN
        assertEquals(0x123, c.id)
        assertEquals(8, c.dlc)
        assertEquals(0x12345L, c.fpgaTimestamp)
        assertTrue(f.otherTlvs.isEmpty())
    }

    @Test
    fun `toSbFrame passes SPI TLVs through as otherTlvs, rejects invalid packets`() {
        val f = StatusPacketDecoder.toSbFrame(hex(specSpi))!!
        assertEquals(SbFrameDecoder.TRANSPORT_SPI, f.transport)
        assertTrue(f.items.isEmpty())
        assertEquals(listOf(0x20, 0x21, 0x22), f.otherTlvs.map { it.type })
        assertNull(StatusPacketDecoder.toSbFrame(hex("65 00 00 01 01 04")))
    }
}
