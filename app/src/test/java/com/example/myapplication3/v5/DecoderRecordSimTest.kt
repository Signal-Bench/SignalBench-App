package com.example.myapplication3.v5

import com.example.myapplication3.data.ble.BenchControlProtocol
import com.example.myapplication3.data.model.ProtocolData
import com.example.myapplication3.data.tlv.StatusPacketDecoder
import com.example.myapplication3.v5.sim.SimPacketGenerator
import com.example.myapplication3.v5.sim.SimulatedBoard
import com.example.myapplication3.v5.sim.VectorFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecoderRecordSimTest {
    private fun hex(s: String) = if (s.isBlank()) ByteArray(0) else VectorFile.hexToBytes(s)!!
    private fun pkt(proto: Int, payload: String, battery: Int = 0x5F, fpga: Int = 0): ByteArray {
        val p = hex(payload)
        return byteArrayOf(battery.toByte(), fpga.toByte(), 0, proto.toByte(), p.size.toByte()) + p
    }

    @Test
    fun `CAN group with microsecond timestamp (spec example)`() {
        val p = V5PacketDecoder.decode(hex("5F 00 00 03 1D 40 04 23 01 00 00 41 01 08 42 08 11 22 33 44 55 66 77 88 43 02 18 00 44 04 45 23 01 00"))!!
        assertEquals(95, p.batteryPercent)
        val c = p.records.single() as ProtocolData.CAN
        assertEquals(0x123, c.id)
        assertEquals(8, c.dlc)
        assertEquals(0x00012345L, c.fpgaTimestamp)
        assertTrue(c.ackOk && c.crcOk && !c.extended)
    }

    @Test
    fun `UART lines, parity error, framing`() {
        val p = V5PacketDecoder.decode(pkt(4, "52 01 00 54 04 10 27 00 00 51 02 41 54  52 01 01 51 01 4F 53 01 09"))!!
        val (rx, tx) = p.records.map { it as ProtocolData.UART }
        assertEquals(0, rx.line); assertEquals("RX", rx.direction); assertEquals(10_000L, rx.fpgaTimestampUs)
        assertEquals(1, tx.line); assertTrue(tx.parityError); assertTrue(tx.framingError); assertFalse(tx.breakDetected)
    }

    @Test
    fun `DIO snapshot and edge, IDC2 masked`() {
        val p = V5PacketDecoder.decode(pkt(2, "30 01 8B 31 01 00 32 04 00 00 00 00  30 01 89 31 01 08 32 04 E8 03 00 00"))!!
        val (snap, edge) = p.records.map { it as ProtocolData.Dio }
        assertTrue(snap.isSnapshot); assertEquals(0x89, snap.levels) // bit 1 dropped
        assertEquals(0x08, edge.edgeMask); assertEquals(1000L, edge.fpgaTimestampUs)
    }

    @Test
    fun `I2C group, NACK, CONT join within a packet`() {
        val p = V5PacketDecoder.decode(pkt(0,
            "20 01 91 21 02 17 60 22 02 FE 01 23 01 E0 24 04 64 00 00 00" +       // read 0x48, last byte NACK, rep START + STOP
            " 20 01 A0 21 08 00 01 02 03 04 05 06 07 22 02 FF 01 23 01 00 24 04 00 01 00 00" +
            " 20 01 A0 21 02 08 09 22 02 03 01 23 01 24 24 04 00 01 00 00"))!!     // CONT + STOP
        assertEquals(2, p.records.size)
        val r = p.records[0] as ProtocolData.I2C
        assertEquals(0x48, r.address); assertTrue(r.isRead); assertEquals(true, r.addressAck)
        assertEquals(listOf(false, true), r.dataAcks); assertTrue(r.repeatedStart && r.stopSeen)
        val w = p.records[1] as ProtocolData.I2C
        assertEquals(0x50, w.address); assertEquals(10, w.data.size); assertTrue(w.stopSeen)
        assertEquals(40L, RecordFlow.ringBytes(w)) // 10 bytes = 2 FPGA records × 20 B
    }

    @Test
    fun `SPI MOSI MISO with CONT join`() {
        val p = V5PacketDecoder.decode(pkt(1, "60 02 9F 00 61 02 FF EF 62 01 40 63 04 01 00 00 00  60 01 00 61 01 40 62 01 C0 63 04 01 00 00 00"))!!
        val s = p.records.single() as ProtocolData.SPI
        assertEquals(3, s.mosi.size); assertEquals(0x40, s.miso[2].toInt()); assertTrue(s.csEnded)
    }

    @Test
    fun `truncated TLV rejects the packet, FF protocol gives no records, merged FPGA bits`() {
        assertNull(V5PacketDecoder.decode(pkt(3, "40 04 23 01")))
        val none = V5PacketDecoder.decode(hex("FF 00 FF FF 00"))!!
        assertNull(none.protocol); assertNull(none.batteryPercent); assertTrue(none.records.isEmpty())
        val e = V5PacketDecoder.decode(pkt(1, "", fpga = 0x16))!!
        assertEquals(listOf("Bus is faster than the rate set in the app", "Bus stuck low (probe unplugged?)", "FPGA dropped samples/records"), e.header.fpgaErrors)
    }

    @Test
    fun `record flow - done, download ends on REC_BYTES or silence, settings change discards`() {
        val f = RecordFlow(Protocol.CAN, idleTimeoutMs = 1000)
        f.onArmed()
        f.onStatus(BenchControlProtocol.CaptureStatus(BenchControlProtocol.STATE_DONE.toLong(), 40))
        assertEquals(RecordFlow.State.Done(40), f.state)
        f.onDownloadStarted(40, 0)
        f.onDataPacket(listOf(ProtocolData.CAN(1, 0, ByteArray(0))), 50)
        assertTrue(f.state is RecordFlow.State.Downloading)
        f.tick(500) // a normal gap is not the end
        assertTrue(f.state is RecordFlow.State.Downloading)
        f.onDataPacket(listOf(ProtocolData.CAN(2, 0, ByteArray(0))), 600)
        val done = (f.state as RecordFlow.State.Finished).result
        assertTrue(done.complete); assertEquals(2, done.records.size)

        val g = RecordFlow(Protocol.UART, idleTimeoutMs = 1000)
        g.onDownloadStarted(80, 0)
        g.onDataPacket(listOf(ProtocolData.UART("RX", ByteArray(3))), 10) // 24 of 80 bytes
        g.tick(1011)
        val cut = (g.state as RecordFlow.State.Finished).result
        assertFalse(cut.complete); assertEquals(24L, cut.receivedBytes)

        val h = RecordFlow(Protocol.SPI)
        h.onArmed(); h.onStatus(BenchControlProtocol.CaptureStatus(4, 24))
        assertTrue(h.onSettingsChanged())
        assertTrue(h.state is RecordFlow.State.Discarded)
        h.onDataPacket(listOf(ProtocolData.SPI(0, ByteArray(1), ByteArray(1))), 5) // ignored when not downloading
        assertTrue(h.state is RecordFlow.State.Discarded)
    }

    @Test
    fun `CSV export has decoded CAN columns`() {
        val csv = CsvExporter.export("CAN", listOf(ProtocolData.CAN(0x123, 2, byteArrayOf(0x11, 0x22), timestamp = 0, fpgaTimestamp = 42)))
        val lines = csv.trim().lines()
        assertTrue(lines[0].contains("ID,IDE,RTR,DLC,Data"))
        assertTrue(lines[1].contains(",42,0x123,0,0,2,11 22,"))
    }

    @Test
    fun `DIO timeline extends levels and restarts on time going back`() {
        val t = DioTimeline()
        t.add(ProtocolData.Dio(0x01, 0, 0), 0)
        t.add(ProtocolData.Dio(0x00, 0x01, 1000), 1)
        assertEquals(listOf(0L to true, 1000L to false, 5000L to false), t.trace(0, 0, 5000))
        assertEquals(1000L + 2_000_000L, t.nowUs(2001))
        t.add(ProtocolData.Dio(0x80, 0, 0), 5)
        assertEquals(1, t.points.size)
    }

    @Test
    fun `generated packets decode with the V5 decoder`() {
        val g = SimPacketGenerator()
        Protocol.entries.forEach { p ->
            repeat(10) { i ->
                val bytes = g.packet(p, 80, i * 1000L)
                assertNotNull("$p #$i", StatusPacketDecoder.decode(bytes))
                val d = V5PacketDecoder.decode(bytes)!!
                assertEquals(p, d.protocol)
                assertTrue("$p #$i has records", d.records.isNotEmpty())
            }
        }
    }

    @Test
    fun `simulated board answers commands and runs arm - done - download`() {
        val b = SimulatedBoard(armToRecordMs = 100, recordToDoneMs = 100, recordingPackets = 3)
        fun cmd(vararg v: Int) = b.onCommand(ByteArray(v.size) { v[it].toByte() }, now)!!
        now = 0
        assertEquals(0x00, cmd(0x02, 1, 0x03)[2].toInt()) // SET_MODE CAN
        assertEquals(0x03, cmd(0x04, 2, 0, 0x01, 0x00, 0x00, 0x01)[2].toInt()) // 16.7 Mbaud: BAD_ARGUMENT
        assertEquals(0x00, cmd(0x03, 3, 1)[2].toInt())
        now = 500
        assertTrue(b.poll(now).isNotEmpty())
        assertEquals(0x00, cmd(0x0A, 4, 0x01, 0x23, 0x01, 0, 0)[2].toInt())
        assertEquals(0x00, cmd(0x0B, 5)[2].toInt())
        now = 1000
        val st = BenchControlProtocol.decodeCaptureStatus(cmd(0x0D, 6).copyOfRange(3, 11))!!
        assertEquals(BenchControlProtocol.STATE_DONE, st.state)
        assertTrue(st.recBytes > 0)
        assertEquals(0x00, cmd(0x0E, 7)[2].toInt())
        val flow = RecordFlow(Protocol.CAN)
        flow.onDownloadStarted(st.recBytes, now)
        repeat(20) { now += 50; b.poll(now).forEach { flow.onDataPacket(V5PacketDecoder.decode(it)!!.records, now) } }
        assertTrue((flow.state as RecordFlow.State.Finished).result.complete)
        assertEquals(BenchControlProtocol.STATE_IDLE, b.state)
    }

    private var now = 0L
}
