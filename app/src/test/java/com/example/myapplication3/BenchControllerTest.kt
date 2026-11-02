package com.example.myapplication3

import com.example.myapplication3.data.ble.BenchControlProtocol
import com.example.myapplication3.data.ble.BenchControlProtocol.PowerOffOutcome
import com.example.myapplication3.data.ble.BenchControlProtocol.Status
import com.example.myapplication3.data.ble.BenchController
import com.example.myapplication3.data.ble.CommandResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** BenchController against a fake board: no Android, virtual time for the 2 s timeout. */
@OptIn(ExperimentalCoroutinesApi::class)
class BenchControllerTest {

    private fun hex(s: String): ByteArray =
        s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** A fake link: records every write and replies through [answer] (null = stay silent). */
    private class FakeBoard(val answer: (ByteArray) -> List<ByteArray>?) {
        val replies = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
        val sent = mutableListOf<ByteArray>()
        var connected = true

        fun send(cmd: ByteArray): Boolean {
            if (!connected) return false
            sent.add(cmd)
            answer(cmd)?.forEach { check(replies.tryEmit(it)) }
            return true
        }
    }

    /** Echoes opcode|0x80, the request id, OK, then [data]. */
    private fun ok(cmd: ByteArray, data: String = "") =
        byteArrayOf((cmd[0].toInt() or 0x80).toByte(), cmd[1], 0) + hex(data)

    @Test
    fun `GET_STATUS returns decoded status with the request id sent`() = runTest {
        val board = FakeBoard { listOf(ok(it, "39 2C 0F B0 FF 00 00 00 00 00 00")) }
        val c = BenchController(board::send, board.replies)
        val r = c.getStatus()
        assertTrue(r is CommandResult.Ok)
        assertEquals(57, (r as CommandResult.Ok).value.batteryPercent)
        assertArrayEquals(hex("06 01"), board.sent.single())
    }

    @Test
    fun `replies with the wrong id or opcode are ignored`() = runTest {
        val board = FakeBoard { cmd ->
            listOf(
                hex("82 00 00"),                                            // legacy picker reply, id 0
                byteArrayOf(0x87.toByte(), (cmd[1] + 1).toByte(), 0, 0),          // stale id
                byteArrayOf(0x81.toByte(), cmd[1], 0) + ByteArray(8),       // right id, wrong opcode
                hex("86"),                                                  // garbage
                ok(cmd, "02")                                               // the real one
            )
        }
        val r = BenchController(board::send, board.replies).powerOff()
        assertEquals(PowerOffOutcome.ALREADY_OFF, (r as CommandResult.Ok).value)
    }

    @Test
    fun `non-OK status becomes Refused with a UI message`() = runTest {
        val board = FakeBoard { byteArrayOf((it[0].toInt() or 0x80).toByte(), it[1], 0x04).let(::listOf) }
        val r = BenchController(board::send, board.replies).setBaud(0, 115200)
        assertEquals(CommandResult.Refused(Status.NOT_SUPPORTED), r)
        assertEquals("This board's firmware can't do that yet", r.message)
        assertArrayEquals(hex("04 01 00 00 C2 01 00"), board.sent.single())
    }

    @Test
    fun `no reply times out after 2 s`() = runTest {
        val board = FakeBoard { null }
        val c = BenchController(board::send, board.replies)
        val start = currentTime
        val r = c.getInfo()
        assertTrue(r is CommandResult.NoReply)
        assertEquals("No answer from the board", r.message)
        assertEquals(BenchController.DEFAULT_TIMEOUT_MS, currentTime - start)
    }

    @Test
    fun `reply arriving later but within 2 s is accepted`() = runTest {
        val board = FakeBoard { null }
        val c = BenchController(board::send, board.replies)
        val call = async { c.setStreamEnabled(false) }
        runCurrent()
        val cmd = board.sent.single()
        assertArrayEquals(hex("03 01 00"), cmd)
        advanceTimeBy(1900)
        board.replies.emit(ok(cmd))
        assertEquals("Stream paused", call.await().message)
        assertTrue(call.await() is CommandResult.Ok)
    }

    @Test
    fun `not connected and no control channel give NoReply without waiting`() = runTest {
        val board = FakeBoard { listOf(ok(it)) }
        board.connected = false
        val start = currentTime
        assertEquals("Not connected to a board", BenchController(board::send, board.replies).setMode(3).message)
        val noChannel = BenchController(board::send, board.replies, channelAvailable = { false }).setMode(3)
        assertTrue(noChannel is CommandResult.NoReply)
        assertEquals(start, currentTime)
    }

    @Test
    fun `invalid argument is reported, not thrown`() = runTest {
        val board = FakeBoard { listOf(ok(it)) }
        val r = BenchController(board::send, board.replies).setMode(9)
        assertTrue(r is CommandResult.NoReply)
        assertTrue(board.sent.isEmpty())
    }

    @Test
    fun `malformed OK data gives NoReply`() = runTest {
        val board = FakeBoard { listOf(ok(it, "01 02")) } // GET_STATUS needs 11 bytes
        val r = BenchController(board::send, board.replies).getStatus()
        assertEquals(CommandResult.NoReply("The board's answer was malformed"), r)
    }

    @Test
    fun `request ids run 1 to 255 then wrap to 1, never 0`() = runTest {
        val board = FakeBoard { listOf(ok(it, "00 C2 01 00")) }
        val c = BenchController(board::send, board.replies)
        repeat(257) { assertTrue(c.getBaud(1) is CommandResult.Ok) }
        val ids = board.sent.map { it[1].toInt() and 0xFF }
        assertEquals((1..255).toList() + listOf(1, 2), ids)
        assertEquals(115200L, (c.getBaud(1) as CommandResult.Ok).value)
    }

    @Test
    fun `concurrent calls are serialized - second waits for first reply`() = runTest {
        val board = FakeBoard { null }
        val c = BenchController(board::send, board.replies)
        val first = async { c.getStatus() }
        val second = async { c.getInfo() }
        runCurrent()
        assertEquals(1, board.sent.size) // second is waiting on the mutex
        board.replies.emit(ok(board.sent[0], "39 2C 0F B0 FF 00 00 00 00 00 00"))
        runCurrent()
        assertTrue(first.await() is CommandResult.Ok)
        assertEquals(2, board.sent.size)
        assertEquals(BenchControlProtocol.OP_GET_INFO, board.sent[1][0].toInt())
        assertEquals(2, board.sent[1][1].toInt())
        board.replies.emit(ok(board.sent[1], "01 00 1B 01 01 00 00 00"))
        val info = (second.await() as CommandResult.Ok).value
        assertFalse(info.isSnifferBuild)
        assertFalse(info.canSetBaud)
    }

    @Test
    fun `a reply after timeout does not leak into the next call`() = runTest {
        val board = FakeBoard { null }
        val c = BenchController(board::send, board.replies)
        assertTrue(c.getStatus() is CommandResult.NoReply)
        val second = async { c.getStatus() }
        runCurrent() // call 2 is now subscribed and has sent id 2
        assertEquals(2, board.sent[1][1].toInt())
        board.replies.emit(ok(board.sent[0], "39 2C 0F B0 FF 00 00 00 00 00 00")) // late reply to id 1
        runCurrent()
        assertFalse(second.isCompleted)
        board.replies.emit(ok(board.sent[1], "0A 2C 0F B0 FF 00 00 00 00 00 00"))
        assertEquals(10, (second.await() as CommandResult.Ok).value.batteryPercent)
    }

    @Test
    fun `SET_SPI_CFG sends the cfg bits and accepts an empty OK`() = runTest {
        val board = FakeBoard { listOf(ok(it)) }
        val c = BenchController(board::send, board.replies)
        assertTrue(c.setSpiCfg(cpol = true, cpha = false, lsbFirst = true) is CommandResult.Ok)
        assertTrue(c.setSpiCfg(cpol = false, cpha = true, lsbFirst = false) is CommandResult.Ok)
        assertArrayEquals(hex("08 01 06"), board.sent[0])   // CPOL | LSB_FIRST
        assertArrayEquals(hex("08 02 01"), board.sent[1])   // CPHA
    }

    @Test
    fun `SET_SPI_CFG refused by old firmware is NOT_SUPPORTED`() = runTest {
        val board = FakeBoard { cmd -> listOf(byteArrayOf((cmd[0].toInt() or 0x80).toByte(), cmd[1], 0x04)) }
        val c = BenchController(board::send, board.replies)
        val r = c.setSpiCfg(cpol = false, cpha = false, lsbFirst = false)
        assertEquals(Status.NOT_SUPPORTED, (r as CommandResult.Refused).status)
    }
}
