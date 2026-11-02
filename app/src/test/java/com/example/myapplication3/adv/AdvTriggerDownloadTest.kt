package com.example.myapplication3.adv

import com.example.myapplication3.adv.AdvBytes.P_CAN
import com.example.myapplication3.adv.AdvBytes.P_DIO
import com.example.myapplication3.adv.AdvBytes.P_UART
import com.example.myapplication3.adv.AdvBytes.canFlags
import com.example.myapplication3.adv.AdvBytes.canGroup
import com.example.myapplication3.adv.AdvBytes.cat
import com.example.myapplication3.adv.AdvBytes.dioGroup
import com.example.myapplication3.adv.AdvBytes.hex
import com.example.myapplication3.adv.AdvBytes.idcBit
import com.example.myapplication3.adv.AdvBytes.packet
import com.example.myapplication3.adv.AdvBytes.uartRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * A4/A5: app-side trigger on streamed data (one trigger UI per protocol; DIO edge per channel).
 * M6/A4/A7: download end = frames stopped arriving; REC_BYTES read first; a setting change drops the download.
 */
class AdvTriggerDownloadTest {
    @get:Rule val bound = AdvBoundRule()
    private val app: AdvApp = AdvBindings

    private fun can(id: Long, ext: Boolean, ts: Long, data: ByteArray = hex("01")) = canGroup(id, data.size, data, canFlags(ext), tsUs = ts)

    // ---------- CAN ----------
    @Test fun canTriggerMatchesIdAndIde() {
        val s = AdvSettings(Proto.CAN)
        val pkts = listOf(
            packet(90, 0, 0, P_CAN, cat(can(0x100, false, 1), can(0x123, true, 2))), // 0x123 but extended: no match
            packet(90, 0, 0, P_CAN, cat(can(0x124, false, 3), can(0x123, false, 4))), // record #3 matches
        )
        assertEquals(3, app.appTriggerIndex(s, AdvTrigger.Can(0x123, false), pkts))
        assertEquals(1, app.appTriggerIndex(s, AdvTrigger.Can(0x123, true), pkts))
        assertEquals(-1, app.appTriggerIndex(s, AdvTrigger.Can(0x7FF, false), pkts))
    }

    @Test fun canTriggerIsOnIdNotOnDataBytes() { // A4: "trigger on this CAN ID"; data 01 23 must not fire ID 0x123
        val s = AdvSettings(Proto.CAN)
        val pkts = listOf(packet(90, 0, 0, P_CAN, can(0x055, false, 1, hex("01 23 00 00"))))
        assertEquals(-1, app.appTriggerIndex(s, AdvTrigger.Can(0x123, false), pkts))
    }

    // ---------- UART ----------
    @Test fun uartTriggerOnChosenLineOnly() {
        val s = AdvSettings(Proto.UART, uartIf = UartIf.RS232)
        val pkts = listOf(packet(90, 0, 0, P_UART, cat(uartRun(0, 115200, 1, hex("0D 0A")), uartRun(1, 115200, 2, "OK\r\n".toByteArray()))))
        assertEquals("TX pattern must skip the RX run", 1, app.appTriggerIndex(s, AdvTrigger.Uart(listOf(0x0D, 0x0A), tx = true), pkts))
        assertEquals(0, app.appTriggerIndex(s, AdvTrigger.Uart(listOf(0x0D, 0x0A), tx = false), pkts))
        assertEquals(-1, app.appTriggerIndex(s, AdvTrigger.Uart(listOf(0x4F, 0x4B), tx = false), pkts))
    }

    @Test fun uartMultiBytePatternAcrossRuns() { // FPGA §6: comparator sees every byte on the line, in wire order
        val s = AdvSettings(Proto.UART, uartIf = UartIf.TTL)
        val pkts = listOf(
            packet(90, 0, 0, P_UART, uartRun(0, 115200, 1, hex("11 AA"))),
            packet(90, 0, 0, P_UART, uartRun(0, 115200, 9, hex("55 22"))),
        )
        assertEquals(1, app.appTriggerIndex(s, AdvTrigger.Uart(listOf(0xAA, 0x55), tx = false), pkts))
    }

    @Test fun uartRs485TriggersOnItsOneLine() {
        val s = AdvSettings(Proto.UART, uartIf = UartIf.RS485)
        val pkts = listOf(packet(90, 0, 0, P_UART, uartRun(0, 115200, 1, hex("7E"))))
        assertEquals(0, app.appTriggerIndex(s, AdvTrigger.Uart(listOf(0x7E), tx = true), pkts))
    }

    // ---------- DIO ----------
    @Test fun dioRisingEdgeOnChosenChannel() {
        val s = AdvSettings(Proto.DIO)
        val pkts = listOf(
            packet(90, 0, 0, P_DIO, cat(
                dioGroup(idcBit(3), 0, 0), // snapshot: IDC3 already high - not an edge
                dioGroup(idcBit(3) or idcBit(4), idcBit(4), 100), // IDC4 rises - other channel
                dioGroup(idcBit(4), idcBit(3), 200), // IDC3 falls
                dioGroup(idcBit(3) or idcBit(4), idcBit(3), 300), // IDC3 rises -> fire (#3)
            )),
        )
        assertEquals(3, app.appTriggerIndex(s, AdvTrigger.Dio(mapOf(3 to DioEdge.RISING)), pkts))
        assertEquals(2, app.appTriggerIndex(s, AdvTrigger.Dio(mapOf(3 to DioEdge.FALLING)), pkts))
        assertEquals(2, app.appTriggerIndex(s, AdvTrigger.Dio(mapOf(3 to DioEdge.EITHER)), pkts))
        assertEquals(1, app.appTriggerIndex(s, AdvTrigger.Dio(mapOf(4 to DioEdge.RISING)), pkts))
        assertEquals(-1, app.appTriggerIndex(s, AdvTrigger.Dio(mapOf(4 to DioEdge.FALLING)), pkts))
        assertEquals(-1, app.appTriggerIndex(s, AdvTrigger.Dio(mapOf(3 to DioEdge.OFF, 8 to DioEdge.EITHER)), pkts))
    }

    @Test fun dioSnapshotNeverFires() { // starting snapshot has edge mask 0
        val s = AdvSettings(Proto.DIO)
        val pkts = listOf(packet(90, 0, 0, P_DIO, dioGroup(0xFD, 0x00, 0)))
        assertEquals(-1, app.appTriggerIndex(s, AdvTrigger.Dio(AdvBytes.DIO_CHANNELS.associateWith { DioEdge.EITHER }), pkts))
    }

    // ---------- download (record mode) ----------
    private fun canPackets(n: Int): List<ByteArray> =
        (0 until n).chunked(5).map { chunk -> packet(90, 0, 0, P_CAN, cat(*chunk.map { can(0x300L + it, false, it * 10L, hex("01 02 03 04 05 06 07 08")) }.toTypedArray())) }

    @Test fun downloadCompleteWhenRecordsMatchRecBytes() { // CAN 20 B per record in FPGA memory
        val d = app.newDownload(AdvSettings(Proto.CAN, canBitrate = 1_000_000))
        d.setRecBytes(10L * 20)
        var t = 1_000L
        canPackets(10).forEach { d.onNotification(it, t); t += 30 }
        assertTrue("frames stopped: download must end", d.tick(t + 10_000))
        assertTrue(d.isEnded())
        assertTrue("10 records x 20 B = REC_BYTES 200", d.isComplete())
        assertEquals(10, d.records().size)
        assertEquals((0 until 10).map { 0x300L + it }, d.records().map { (it as AdvRec.Can).id })
    }

    @Test fun downloadCutShortDetected() {
        val d = app.newDownload(AdvSettings(Proto.CAN, canBitrate = 1_000_000))
        d.setRecBytes(10L * 20)
        var t = 1_000L
        canPackets(9).forEach { d.onNotification(it, t); t += 30 }
        assertTrue(d.tick(t + 10_000))
        assertTrue(d.isEnded())
        assertFalse("9 of 10 records: cut short", d.isComplete())
    }

    @Test fun downloadUartCountsBytesTimes8() { // UART record 8 B per byte
        val d = app.newDownload(AdvSettings(Proto.UART, uartIf = UartIf.RS232, baud = 230_400))
        d.setRecBytes(30L * 8)
        d.onNotification(packet(90, 0, 0, P_UART, cat(uartRun(0, 230400, 0, ByteArray(20) { 0x41 }), uartRun(1, 230400, 5, ByteArray(10) { 0x42 }))), 100)
        assertTrue(d.tick(20_000))
        assertTrue("30 UART bytes = 240 REC_BYTES", d.isComplete())
    }

    @Test fun settingChangeDropsPartialDownload() { // M6 round 12: discarded, no prompt
        val d = app.newDownload(AdvSettings(Proto.CAN, canBitrate = 1_000_000))
        d.setRecBytes(10L * 20)
        canPackets(5).forEach { d.onNotification(it, 100) }
        d.onSettingChanged()
        assertTrue("partial download must be dropped: ${d.records().size} kept", d.records().isEmpty())
        assertFalse(d.isComplete())
    }

    @Test fun downloadDoesNotEndBeforeAnyTimeout() {
        val d = app.newDownload(AdvSettings(Proto.CAN, canBitrate = 1_000_000))
        d.setRecBytes(200)
        canPackets(5).forEach { d.onNotification(it, 1_000) }
        assertFalse(d.tick(1_040))
        assertFalse(d.isEnded())
    }
}
