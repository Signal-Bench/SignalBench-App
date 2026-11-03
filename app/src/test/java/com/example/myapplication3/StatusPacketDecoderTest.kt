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
            // V5 merged bits (M9): 01 = bad link frame, 40 = capture error
            listOf("Bad link frame (sync, length or CRC)", "Capture error (CAN error, UART framing, break or parity)"),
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
    fun `toSbFrame gives SPI raw bytes as one SPI item, rejects invalid packets`() {
        val f = StatusPacketDecoder.toSbFrame(hex(specSpi), now = 1000L)!!
        assertEquals(SbFrameDecoder.TRANSPORT_SPI, f.transport)
        assertTrue(f.otherTlvs.isEmpty())
        val s = f.items.single() as ProtocolData.SPI
        assertArrayEquals(hex("20 01 00 21 00"), s.mosi)  // raw bytes, not parsed as cs/length
        assertEquals(0, s.miso.size)

        assertNull(StatusPacketDecoder.toSbFrame(hex("65 00 00 04 00")))
    }

    @Test
    fun `no-protocol FF heartbeat decodes for status but yields no frame`() {
        // Real heartbeat from board 2 (Pi capture 2026-10-22): 98%, no FPGA errors, FF FF 00.
        val p = StatusPacketDecoder.decode(hex("62 00 FF FF 00"))!!
        assertEquals(98, p.batteryPercent)
        assertEquals(StatusPacketDecoder.TRANSPORT_NONE, p.transport)
        assertEquals(listOf("No protocol selected"), p.mcuErrors)
        assertNull(StatusPacketDecoder.toSbFrame(hex("62 00 FF FF 00")))
    }

    @Test
    fun `FF packet with opaque payload keeps status, payload is not interpreted`() {
        // Before SET_MODE the sniffer build still sends CAN groups, labelled FF.
        val bytes = hex("5F 10 FF FF 06 40 04 06 02 00 00")
        val p = StatusPacketDecoder.decode(bytes)!!
        assertEquals(95, p.batteryPercent)
        assertEquals(listOf("FPGA dropped samples/records"), p.fpgaErrors)
        assertArrayEquals(hex("40 04 06 02 00 00"), p.payload)
        assertNull(StatusPacketDecoder.toSbFrame(bytes))
        assertNull(StatusPacketDecoder.decode(hex("5F 00 00 FE 00")))  // other unknown codes still rejected
    }

    @Test
    fun `DIO values are one sample per byte, all probes mapped`() {
        // payload = 03, 00, FF
        val f = StatusPacketDecoder.toSbFrame(hex("62 00 00 02 03  03 00 FF"), now = 5L)!!
        assertEquals(SbFrameDecoder.TRANSPORT_DIO, f.transport)
        val d = f.items.map { it as ProtocolData.DigitalIO }
        
        // Byte 0x03 maps to PROBE1 (0x01) and PROBE2 (0x02) being HIGH, rest LOW.
        // Byte 0x00 maps to all 8 probes being LOW.
        // Byte 0xFF maps to all 8 probes being HIGH.
        assertEquals(24, d.size)
        // Check a few:
        val firstSample = d.take(8)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8), firstSample.map { it.pin })
        assertEquals(listOf(true, true, false, false, false, false, false, false), firstSample.map { it.state })
        
        val secondSample = d.drop(8).take(8)
        assertEquals(listOf(false, false, false, false, false, false, false, false), secondSample.map { it.state })
        
        val thirdSample = d.drop(16)
        assertEquals(listOf(true, true, true, true, true, true, true, true), thirdSample.map { it.state })
        
        // A single-sample packet (what board 2 sends every 100 ms) is not "Unknown" any more.
        assertEquals(8, StatusPacketDecoder.toSbFrame(hex("62 00 00 02 01 00"))!!.items.size)
        assertTrue(StatusPacketDecoder.toSbFrame(hex("62 00 00 02 00"))!!.items.isEmpty())
    }

    @Test
    fun `I2C values are data only, address unknown`() {
        val f = StatusPacketDecoder.toSbFrame(hex("39 00 00 00 03 A1 B2 C3"))!!
        val i = f.items.single() as ProtocolData.I2C
        assertEquals(-1, i.address)
        assertArrayEquals(hex("A1 B2 C3"), i.data)
    }
}
