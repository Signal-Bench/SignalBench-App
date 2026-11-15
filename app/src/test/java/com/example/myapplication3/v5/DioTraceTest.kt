package com.example.myapplication3.v5

import com.example.myapplication3.ui.components.formatUs
import com.example.myapplication3.ui.components.niceDivisionUs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DioTraceTest {

    /**
     * The demo counter: a 7-bit binary counter (bit0 = 64 Hz ... bit6 = 1 Hz) counting down 127->0
     * once a second, one DIO record per count step (all changed bits share the edge).
     */
    private fun counterRecords(seconds: Int, startUs: Long = 0L): List<Pair<Long, Int>> {
        val stepUs = 1_000_000.0 / 128
        return (0 until seconds * 128).map { n ->
            val t = startUs + Math.round(n * stepUs)
            t to (127 - (n % 128))
        }
    }

    @Test
    fun `every counter bit has even pulse widths on the time axis`() {
        val buf = DioTraceBuffer()
        counterRecords(4).forEach { (t, v) -> buf.add(t, v) }
        val trace = buf.snapshot(buf.lastUs!!)
        val start = 1_000_000L
        val end = 3_000_000L
        for (bit in 0..6) {
            val tr = trace.transitions(bit, start, end)
            val halfPeriodUs = 1_000_000.0 / (64 shr bit) / 2
            val widths = tr.drop(1).zipWithNext { a, b -> b.first - a.first }
            assertTrue("bit $bit has edges", widths.isNotEmpty() || bit == 6)
            widths.forEach { w -> assertEquals("bit $bit half-period", halfPeriodUs, w.toDouble(), 2.0) }
            // Levels alternate: no repeated level, no extra points.
            tr.zipWithNext { a, b -> assertTrue(a.second != b.second) }
        }
    }

    @Test
    fun `the 64 Hz lane has exactly the edges in the window`() {
        val buf = DioTraceBuffer()
        counterRecords(3).forEach { (t, v) -> buf.add(t, v) }
        val trace = buf.snapshot(buf.lastUs!!)
        // Records at n = 128..255 fall in the window: the one at exactly 1 s gives the starting
        // level, the other 127 are all bit-0 edges.
        val tr = trace.transitions(0, 1_000_000L, 1_999_999L)
        assertEquals(128, tr.size)
        assertEquals(1_000_000L, tr.first().first)
    }

    @Test
    fun `level holds from the window start until the first change`() {
        val buf = DioTraceBuffer()
        buf.add(0, 0b1)
        buf.add(1_000, 0b0)
        buf.add(5_000, 0b1)
        val tr = buf.snapshot(10_000).transitions(0, 2_000, 10_000)
        assertEquals(listOf(2_000L to false, 5_000L to true), tr)
    }

    @Test
    fun `no data before the first record`() {
        val buf = DioTraceBuffer()
        buf.add(5_000, 0b1)
        val trace = buf.snapshot(6_000)
        assertEquals(listOf(5_000L to true), trace.transitions(0, 0, 6_000))
        assertTrue(trace.transitions(0, 0, 4_000).isEmpty())
        assertTrue(DioTrace.EMPTY.transitions(0, 0, 10).isEmpty())
    }

    @Test
    fun `32-bit counter wrap is unwrapped`() {
        val buf = DioTraceBuffer()
        val nearWrap = DioTraceBuffer.WRAP - 1_000
        buf.add(nearWrap, 0b1)
        val t = buf.add(500, 0b0)
        assertEquals(DioTraceBuffer.WRAP + 500, t)
        val trace = buf.snapshot(t)
        assertEquals(2, trace.count)
        assertEquals(listOf(nearWrap to true, (DioTraceBuffer.WRAP + 500) to false),
            trace.transitions(0, 0, Long.MAX_VALUE / 2))
    }

    @Test
    fun `a counter restart starts a new history`() {
        val buf = DioTraceBuffer()
        buf.add(10_000_000, 0b1)
        buf.add(10_001_000, 0b0)
        buf.add(2_000, 0b1) // new capture
        val trace = buf.snapshot(2_000)
        assertEquals(1, trace.count)
        assertEquals(2_000L, trace.firstUs)
    }

    @Test
    fun `board records after phone-clock records keep the history in time order`() {
        val buf = DioTraceBuffer()
        buf.addAbsolute(1_700_000_000_000_000L, 1)
        buf.add(5_000, 0)
        buf.add(6_000, 1)
        val trace = buf.snapshot(6_000)
        assertEquals(listOf(5_000L, 6_000L), (0 until trace.count).map { trace.timeUs(it) })
    }

    @Test
    fun `overflow marks a gap before the next record only`() {
        val buf = DioTraceBuffer()
        buf.add(0, 0)
        buf.add(1_000, 1)
        buf.markGap()
        buf.add(9_000, 0)
        buf.add(10_000, 1)
        val trace = buf.snapshot(10_000)
        assertFalse(trace.gapBefore(1))
        assertTrue(trace.gapBefore(2))
        assertFalse(trace.gapBefore(3))
        assertEquals(listOf(1_000L to 9_000L), trace.gaps(0, 10_000))
        assertEquals(listOf(5_000L to 9_000L), trace.gaps(5_000, 10_000))
        assertTrue(trace.gaps(9_500, 10_000).isEmpty())
    }

    @Test
    fun `oldest records drop past the record and span limits`() {
        val byCount = DioTraceBuffer(maxRecords = 100, maxSpanUs = Long.MAX_VALUE)
        (0 until 250).forEach { byCount.add(it * 10L, it and 1) }
        val a = byCount.snapshot(0)
        assertEquals(100, a.count)
        assertEquals(1_500L, a.firstUs)
        assertEquals(2_490L, a.lastUs)

        val bySpan = DioTraceBuffer(maxRecords = 10_000, maxSpanUs = 1_000)
        (0 until 300).forEach { bySpan.add(it * 10L, it and 1) }
        val b = bySpan.snapshot(0)
        assertEquals(2_990L - 1_000L, b.firstUs)
    }

    @Test
    fun `a snapshot does not change when more records arrive`() {
        val buf = DioTraceBuffer(maxRecords = 4)
        buf.add(0, 1); buf.add(10, 0); buf.add(20, 1)
        val snap = buf.snapshot(20)
        buf.add(30, 0); buf.add(40, 1); buf.add(50, 0) // forces drops + overwrites
        assertEquals(3, snap.count)
        assertEquals(listOf(0L, 10L, 20L), (0 until snap.count).map { snap.timeUs(it) })
        assertEquals(listOf(1, 0, 1), (0 until snap.count).map { snap.levels(it) })
        val next = buf.snapshot(50)
        assertEquals(listOf(20L, 30L, 40L, 50L), (0 until next.count).map { next.timeUs(it) })
        assertEquals(50L, next.withEnd(60).lastUs)
        assertEquals(60L, next.withEnd(60).endUs)
    }

    @Test
    fun `indexAtOrBefore matches a linear scan`() {
        val buf = DioTraceBuffer()
        listOf(5L, 7L, 7L, 20L, 33L).forEach { buf.add(it, 0) }
        val trace = buf.snapshot(33)
        for (q in 0L..40L) {
            val expected = (0 until trace.count).lastOrNull { trace.timeUs(it) <= q } ?: -1
            assertEquals("q=$q", expected, trace.indexAtOrBefore(q))
        }
    }

    @Test
    fun `grid divisions are 1-2-5 steps`() {
        assertEquals(200_000L, niceDivisionUs(200_000.0))
        assertEquals(200_000L, niceDivisionUs(250_000.0))
        assertEquals(500_000L, niceDivisionUs(700_000.0))
        assertEquals(1_000_000L, niceDivisionUs(1_000_000.0))
        assertEquals(10L, niceDivisionUs(19.0))
        assertEquals(1L, niceDivisionUs(0.3))
        assertEquals("2 s", formatUs(2_000_000))
        assertEquals("200 ms", formatUs(200_000))
        assertEquals("500 µs", formatUs(500))
    }
}
