package com.example.myapplication3

import com.example.myapplication3.SbPacketDecoderTest.Companion.pkt
import com.example.myapplication3.data.model.ProtocolData
import com.example.myapplication3.data.tlv.SbStreamDecoder
import com.example.myapplication3.data.tlv.TimestampUnwrapper
import org.junit.Assert.*
import org.junit.Test

class TimestampUnwrapperTest {

    @Test
    fun `u32 microseconds unwrap monotonically across a wrap`() {
        val u = TimestampUnwrapper()
        assertEquals(0xFFFF_FF00L, u.unwrap(0xFFFF_FF00L))
        assertEquals(0xFFFF_FFFFL, u.unwrap(0xFFFF_FFFFL))
        assertEquals(0x1_0000_0000L, u.unwrap(0L))
        assertEquals(0x1_0000_0100L, u.unwrap(0x100L))
        u.unwrap(0x8000_0000L); u.unwrap(0xFFFF_FFFFL)
        assertEquals(0x2_0000_0010L, u.unwrap(0x10L)) // second wrap
    }

    @Test
    fun `small step backwards stays in the same epoch, reset starts over`() {
        val u = TimestampUnwrapper()
        u.unwrap(10L); u.unwrap(0xFFFF_FFF0L) // treated as 26 us before 10 -> negative
        assertEquals(-16L, u.unwrap(0xFFFF_FFF0L))
        u.reset()
        assertEquals(5L, u.unwrap(5L))
    }

    @Test
    fun `stream decoder fills unwrapped timestamps across a wrap and resets with the tracker`() {
        val s = SbStreamDecoder()
        // UART runs: ts FFFFFF00 then 00000100 (wrapped)
        val a = s.decode(pkt(0, 4, "52 01 00  54 04 00 FF FF FF  51 01 41"))!!.items.single() as ProtocolData.UART
        val b = s.decode(pkt(1, 4, "52 01 00  54 04 00 01 00 00  51 01 42"))!!.items.single() as ProtocolData.UART
        assertEquals(0xFFFF_FF00L, a.fpgaTimestampUnwrappedUs)
        assertEquals(0x1_0000_0100L, b.fpgaTimestampUnwrappedUs)
        assertEquals(0x100L, b.fpgaTimestampUs) // raw value unchanged
        val i2c = s.decode(pkt(2, 0, "14 04 00 02 00 00  10 01 A0  11 01 01  12 01 03  13 01 05"))!!
            .items.single() as ProtocolData.I2C
        assertEquals(0x1_0000_0200L, i2c.fpgaTimestampUnwrappedUs)
        // CAN bit-times are a different counter: unwrapped on their own
        val can = s.decode(pkt(3, 3, "40 04 23 01 00 00  41 01 00  43 02 18 00  44 04 07 00 00 00"))!!
            .items.single() as ProtocolData.CAN
        assertEquals(7L, can.fpgaTimestampUnwrapped)
        s.reset()
        val c = s.decode(pkt(0, 4, "52 01 00  54 04 05 00 00 00  51 01 43"))!!.items.single() as ProtocolData.UART
        assertEquals(5L, c.fpgaTimestampUnwrappedUs)
    }
}
