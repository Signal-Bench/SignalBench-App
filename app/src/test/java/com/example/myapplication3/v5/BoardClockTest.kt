package com.example.myapplication3.v5

import com.example.myapplication3.data.model.ProtocolData
import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class BoardClockTest {
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    @Test
    fun `records in one notification keep the board spacing`() {
        val c = BoardClock()
        // Three I2C transactions 350 µs apart, all arriving at phone time 10 000 ms.
        val recs = listOf(1_000_100L, 1_000_450L, 1_000_800L).map {
            c.stamp(ProtocolData.I2C(0x50, "Write", byteArrayOf(1), timestamp = 0, fpgaTimestampUs = it), 10_000)
        }
        assertEquals(listOf(10_000L, 10_000L, 10_000L), recs.map { it.timestamp })
        assertEquals(listOf("00:00:10.000100", "00:00:10.000450", "00:00:10.000800"), recs.map { BoardClock.timeText(it, fmt) })
        // Later packets follow board time, not arrival time.
        assertEquals(10_250L, c.wallMs(1_250_900L, 10_400))
    }

    @Test
    fun `counter restart re-pins and wrap continues`() {
        val c = BoardClock()
        assertEquals(5_000L, c.wallMs(3_000_000L, 5_000))
        assertEquals(7_000L, c.wallMs(5_000_000L, 7_100))
        assertEquals(9_000L, c.wallMs(200L, 9_000)) // new capture: counter back near 0
        val nearWrap = BoardClock.WRAP - 1_000L
        val c2 = BoardClock()
        val before = c2.wallMs(nearWrap, 100_000)
        val after = c2.wallMs(9_000L, 100_020) // wrapped: 10 ms of board time later
        assertEquals(10.0, (after - before).toDouble(), 1.0)
    }

    @Test
    fun `records without board time keep their phone time`() {
        val c = BoardClock()
        val raw = ProtocolData.I2C(0x50, "Write", byteArrayOf(1), timestamp = 1234)
        assertEquals(1234L, c.stamp(raw, 99_999).timestamp)
        assertEquals("00:00:01.234", BoardClock.timeText(raw, fmt))
    }
}
