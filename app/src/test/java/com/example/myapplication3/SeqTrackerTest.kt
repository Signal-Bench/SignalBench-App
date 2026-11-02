package com.example.myapplication3

import com.example.myapplication3.SbPacketDecoderTest.Companion.pkt
import com.example.myapplication3.data.model.ProtocolData
import com.example.myapplication3.data.tlv.SbStreamDecoder
import com.example.myapplication3.data.tlv.SeqTracker
import com.example.myapplication3.data.tlv.SeqTracker.Kind
import org.junit.Assert.*
import org.junit.Test

class SeqTrackerTest {

    @Test
    fun `in order, gap, duplicate, reorder`() {
        val t = SeqTracker()
        assertEquals(Kind.FIRST, t.observe(10).kind)
        assertEquals(Kind.IN_ORDER, t.observe(11).kind)
        val gap = t.observe(15)
        assertEquals(Kind.GAP, gap.kind)
        assertEquals(3, gap.lost)
        assertEquals(Kind.DUPLICATE, t.observe(15).kind)
        assertEquals(Kind.REORDERED, t.observe(13).kind)  // late arrival, does not move last
        assertEquals(Kind.IN_ORDER, t.observe(16).kind)
        with(t.stats) {
            assertEquals(6L, received)
            assertEquals(3L, lost)
            assertEquals(1L, gapEvents)
            assertEquals(1L, duplicates)
            assertEquals(1L, reordered)
            assertEquals(16, lastSeq)
        }
    }

    @Test
    fun `wraps at 0xFFFF`() {
        val t = SeqTracker()
        t.observe(0xFFFE)
        assertEquals(Kind.IN_ORDER, t.observe(0xFFFF).kind)
        assertEquals(Kind.IN_ORDER, t.observe(0x0000).kind)
        val g = t.observe(0x0003)
        assertEquals(Kind.GAP, g.kind)
        assertEquals(2, g.lost)
        // gap across the wrap
        t.reset(); t.observe(0xFFFD)
        assertEquals(3, t.observe(0x0001).lost)
    }

    @Test
    fun `gap boundary - 0x7FFF lost is a gap, one further is reorder`() {
        val t = SeqTracker()
        t.observe(0)
        val g = t.observe(0x8000) // gap = 0x7FFF
        assertEquals(Kind.GAP, g.kind)
        assertEquals(0x7FFF, g.lost)
        val t2 = SeqTracker()
        t2.observe(0)
        assertEquals(Kind.REORDERED, t2.observe(0x8001).kind) // gap = 0x8000
    }

    @Test
    fun `reset on connect forgets the last seq and counters`() {
        val t = SeqTracker()
        t.observe(500); t.observe(510)
        t.reset()
        assertEquals(Kind.FIRST, t.observe(0).kind)
        assertEquals(0L, t.stats.lost)
    }

    @Test
    fun `stream decoder counts rejects, overflow and heartbeats`() {
        val s = SbStreamDecoder()
        assertNotNull(s.decode(pkt(0, 0xFF, "")))
        assertNull(s.decode(byteArrayOf(1, 2, 3)))
        assertNotNull(s.decode(pkt(1, 3, "03 02 05 00  40 04 01 00 00 00")))
        assertNotNull(s.decode(pkt(4, 3, "")))
        with(s.seqTracker.stats) {
            assertEquals(1L, heartbeats)
            assertEquals(1L, rejected)
            assertEquals(5L, overflowRecords)
            assertEquals(2L, lost)
            assertEquals(3L, received)
        }
        s.reset()
        assertEquals(SeqTracker.Stats(), s.seqTracker.stats)
    }

    @Test
    fun `I2C continuation - cont_prev segment takes the open transaction's address`() {
        val s = SbStreamDecoder()
        // seg 1: START, addr 0x50 read, 2 bytes, cont_next (notification full)
        val a = s.decode(pkt(0, 0, "14 04 00 00 00 00  10 01 A1  11 02 01 02  12 01 07  13 01 11"))!!
        val first = a.items.single() as ProtocolData.I2C
        assertTrue(first.contNext)
        // seg 2: cont_prev, 2 more bytes, cont_next
        val b = s.decode(pkt(1, 0, "14 04 10 00 00 00  11 02 03 04  12 01 01  13 01 90"))!!
        val mid = b.items.single() as ProtocolData.I2C
        assertTrue(mid.contPrev && mid.contNext)
        assertEquals(0x50, mid.address)
        assertEquals("Read", mid.operation)
        assertNull(mid.addressByte) // not on the wire in this segment
        assertEquals(listOf(true, false), mid.acks)
        // seg 3: cont_prev, last byte, STOP
        val c = s.decode(pkt(2, 0, "14 04 20 00 00 00  11 01 05  12 01 00  13 01 84"))!!
        val last = c.items.single() as ProtocolData.I2C
        assertEquals(0x50, last.address)
        assertTrue(last.stop)
        // after STOP nothing is open
        val d = s.decode(pkt(3, 0, "14 04 30 00 00 00  11 01 06  12 01 01  13 01 80"))!!
        assertEquals(-1, (d.items.single() as ProtocolData.I2C).address)
    }

    @Test
    fun `I2C continuation is not carried across a seq gap`() {
        val s = SbStreamDecoder()
        s.decode(pkt(0, 0, "14 04 00 00 00 00  10 01 A0  11 01 01  12 01 03  13 01 11"))
        val b = s.decode(pkt(2, 0, "14 04 10 00 00 00  11 01 02  12 01 01  13 01 84"))!!
        assertEquals(-1, (b.items.single() as ProtocolData.I2C).address)
        assertEquals(1L, s.seqTracker.stats.lost)
    }

    @Test
    fun `I2C continuation survives an interleaved CAN notification`() {
        val s = SbStreamDecoder()
        s.decode(pkt(0, 0, "14 04 00 00 00 00  10 01 A0  11 01 01  12 01 03  13 01 11"))   // 0x50 W, cont_next
        s.decode(pkt(1, 3, "40 04 23 01 00 00  41 01 00  43 02 18 00  44 04 05 00 00 00"))   // CAN in between
        val c = s.decode(pkt(2, 0, "14 04 10 00 00 00  11 01 02  12 01 01  13 01 84"))!!      // cont_prev, STOP
        val seg = c.items.single() as ProtocolData.I2C
        assertEquals(0x50, seg.address)
        assertEquals("Write", seg.operation)
    }

    @Test
    fun `I2C continuation is dropped on a duplicate notification`() {
        val s = SbStreamDecoder()
        s.decode(pkt(5, 0, "14 04 00 00 00 00  10 01 A0  11 01 01  12 01 03  13 01 11"))
        s.decode(pkt(5, 3, ""))                                                               // duplicate seq
        val c = s.decode(pkt(6, 0, "14 04 10 00 00 00  11 01 02  12 01 01  13 01 84"))!!
        assertEquals(-1, (c.items.single() as ProtocolData.I2C).address)
    }

    @Test
    fun `stream decoder resets itself when a new connection starts, before decoding its first notification`() {
        var connection = 1L
        val s = SbStreamDecoder(connectionGeneration = { connection })
        s.decode(pkt(500, 3, ""))
        s.decode(pkt(501, 0, "14 04 00 00 00 00  10 01 A0  11 01 01  12 01 03  13 01 11"))  // open I2C txn
        connection = 2L                                       // BleManager saw STATE_CONNECTED again
        val first = s.decode(pkt(0, 0, "14 04 10 00 00 00  11 01 02  12 01 01  13 01 84"))!!
        with(s.seqTracker.stats) {
            assertEquals(0, lastSeq)
            assertEquals(1L, received)                        // counters restarted
            assertEquals(0L, lost + reordered)                // seq 0 is FIRST, not a reorder after 501
        }
        assertEquals(-1, (first.items.single() as ProtocolData.I2C).address) // nothing carried over
    }

    @Test
    fun `SPI continuation flags survive across notifications`() {
        val s = SbStreamDecoder()
        val a = s.decode(pkt(0, 1, "23 04 00 00 00 00  20 02 01 02  21 02 11 12  22 01 14"))!!.items.single() as ProtocolData.SPI
        val b = s.decode(pkt(1, 1, "23 04 08 00 00 00  20 01 03  21 01 13  22 01 88"))!!.items.single() as ProtocolData.SPI
        assertTrue(a.csStart && a.contNext && !a.csEnd)
        assertTrue(b.contPrev && b.csEnd && !b.csStart)
        assertArrayEquals(byteArrayOf(1, 2, 3), a.mosi + b.mosi)
        assertArrayEquals(byteArrayOf(0x11, 0x12, 0x13), a.miso + b.miso)
    }
}
