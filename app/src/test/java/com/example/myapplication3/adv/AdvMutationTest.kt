package com.example.myapplication3.adv

import com.example.myapplication3.adv.AdvBytes.P_DIO
import com.example.myapplication3.adv.AdvBytes.dioGroup
import com.example.myapplication3.adv.AdvBytes.hex
import com.example.myapplication3.adv.AdvBytes.packet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Proves the key checks can fail: each case runs the same assertion as the real test against the live app,
 * but with a deliberately wrong (mutated) expectation, and requires that the assertion fails.
 */
class AdvMutationTest {
    @get:Rule val bound = AdvBoundRule()
    private val app: AdvApp = AdvBindings

    private val canEx = hex("5F 00 00 03 1D 40 04 23 01 00 00 41 01 08 42 08 11 22 33 44 55 66 77 88 43 02 18 00 44 04 45 23 01 00")

    @Test fun canIdMutationCaught() {
        val c = nn(app.decodeRecords(canEx)).single() as AdvRec.Can
        assertEquals(0x123L, c.id) // real check passes
        mustFail("id 0x124") { assertEquals(0x124L, c.id) }
        mustFail("ts in bit times x2") { assertEquals(0x00012345L * 2, c.tsUs) }
        mustFail("data byte 7 flipped") { assertEquals(ints(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x89), c.data) }
    }

    @Test fun batteryMutationCaught() {
        val h = nn(app.decodeHeader(hex("FF 00 00 03 00")))
        mustFail("battery FF shown as 255") { assertEquals(255, h.batteryPercent) }
        mustFail("battery FF shown as 0") { assertEquals(0, h.batteryPercent) }
    }

    @Test fun lengthMismatchMutationCaught() {
        // a correctly-sized packet is accepted, so "must be rejected" fails for it
        val ok = hex("5F 00 FF FF 04 DE AD BE EF")
        mustFail("valid packet treated as mismatched") { assertNull(app.decodeHeader(ok)) }
    }

    @Test fun cutoffBoundaryMutationCaught() {
        val at = app.cutoff(AdvSettings(Proto.UART, uartIf = UartIf.RS232, baud = 218_750))
        mustFail("218750 claimed to stream (<= instead of <)") { assertTrue(at.streamAllowed) }
        val can1m = app.cutoff(AdvSettings(Proto.CAN, canBitrate = 1_000_000))
        mustFail("CAN 1M claimed to stream") { assertTrue(can1m.streamAllowed) }
    }

    @Test fun triggerIdeMutationCaught() {
        val c = nn(app.encSetTrigger(1, AdvSettings(Proto.CAN), AdvTrigger.Can(0x123, true)))
        val v = (3 until c.size).fold(0L) { acc, i -> acc or ((c[i].toLong() and 0xFF) shl (8 * (i - 3))) }
        mustFail("extended ID without IDE bit 31") { assertEquals(0x123L, v) }
        mustFail("IDE in bit 29 instead of 31") { assertEquals(0x20000123L, v) }
    }

    @Test fun setBaudEndianMutationCaught() {
        val b = nn(app.encSetBaud(1, UartIf.RS232, 115_200))
        mustFail("baud big-endian") { assertEquals(hex("00 01 C2 00").u(), b.copyOfRange(3, 7).u()) }
    }

    @Test fun dioMappingMutationCaught() {
        val d = nn(app.decodeRecords(packet(70, 0, 0, P_DIO, dioGroup(0x04, 0x04, 1)))).single() as AdvRec.Dio
        mustFail("bit 2 read as IDC2 instead of IDC3") { assertEquals(true, d.channels[2]) }
        mustFail("bit 2 read as IDC4 (off by one the other way)") { assertEquals(true, d.channels[4]) }
    }
}
