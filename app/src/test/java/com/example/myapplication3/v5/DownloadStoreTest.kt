package com.example.myapplication3.v5

import com.example.myapplication3.data.model.ProtocolData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class DownloadStoreTest {
    private fun can(id: Int, us: Long) = ProtocolData.CAN(id, 0, ByteArray(0)).copy(fpgaTimestamp = us)

    private fun spi(mark: Int, us: Long) =
        ProtocolData.SPI(0, byteArrayOf(mark.toByte()), ByteArray(1), fpgaTimestampUs = us)

    @Test
    fun `a burst bigger than the data buffer is all stored in arrival order`() {
        val capture = PacketCapture()
        assertFalse("not capturing", capture.offer(ByteArray(1)))
        capture.start()
        // A reader polls while the callback fills it, as downloadRecording does.
        val reading = AtomicBoolean(true)
        val reader = thread { while (reading.get()) capture.progress() }
        repeat(6553) { i -> assertTrue(capture.offer(byteArrayOf(i.toByte(), (i shr 8).toByte()))) }
        reading.set(false)
        reader.join()
        assertEquals(6553, capture.progress().packets)
        val got = capture.stop()
        assertEquals(6553, got.size)
        got.forEachIndexed { i, b ->
            assertEquals(i, (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8))
        }
        assertFalse("stopped", capture.offer(ByteArray(1)))
        assertTrue(capture.stop().isEmpty())
    }

    @Test
    fun `silence is measured from the last stored packet`() {
        var now = 1000L
        val capture = PacketCapture { now }
        capture.start()
        now = 1300
        capture.offer(ByteArray(1))
        now = 9000
        assertEquals(PacketCapture.Progress(1, 1300), capture.progress())
    }

    @Test
    fun `swapped packets sort back by board time`() {
        val sorted = RecordFlow.sortByBoardTime(listOf(can(3, 300), can(4, 400), can(1, 100), can(2, 200)))
        assertEquals(listOf(1, 2, 3, 4), sorted.map { (it as ProtocolData.CAN).id })
    }

    @Test
    fun `parts of a split transfer share a time and keep arrival order`() {
        val sorted = RecordFlow.sortByBoardTime(listOf(spi(9, 900), spi(1, 500), spi(2, 500), spi(3, 500)))
        assertEquals(listOf(1, 2, 3, 9), sorted.map { (it as ProtocolData.SPI).mosi[0].toInt() })
    }

    @Test
    fun `a record without a board time leaves the order alone`() {
        val noTime = ProtocolData.CAN(2, 0, ByteArray(0))
        val sorted = RecordFlow.sortByBoardTime(listOf(can(3, 300), noTime, can(1, 100)))
        assertEquals(listOf(3, 2, 1), sorted.map { (it as ProtocolData.CAN).id })
    }

    @Test
    fun `times from Arm never jump back, including past 2 s`() {
        val armMs = 1_700_000_000_000L
        val us = listOf(0L, 1_999_000L, 2_001_000L, 4_250_417L, 30_000_123L)
        val stamped = us.map { BoardClock.stampFromArm(can(1, it), armMs) as ProtocolData.CAN }
        assertEquals(us.map { armMs + it / 1000 }, stamped.map { it.timestamp })
    }

    @Test
    fun `a downloaded time keeps its microsecond digits`() {
        val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val r = BoardClock.stampFromArm(can(1, 4_250_417L), 0L)
        assertEquals("00:00:04.250417", BoardClock.timeText(r, fmt))
    }
}
