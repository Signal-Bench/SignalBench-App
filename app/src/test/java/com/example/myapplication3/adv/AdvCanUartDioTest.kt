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
import com.example.myapplication3.adv.AdvBytes.tlv
import com.example.myapplication3.adv.AdvBytes.u8
import com.example.myapplication3.adv.AdvBytes.uartRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * TLV groups. CAN 40-44 (STATUS_TLV doc + M7: 44 now us), UART 50-54 (M7: 52 = RX/TX),
 * DIO 30-32 (M7 round 14, A6).
 */
class AdvCanUartDioTest {
    @get:Rule val bound = AdvBoundRule()
    private val app: AdvApp = AdvBindings

    private fun recs(p: ByteArray): List<AdvRec> = nn(app.decodeRecords(p), "packet rejected: ${AdvBytes.toHex(p)}")
    private inline fun <reified T : AdvRec> only(p: ByteArray): T {
        val r = recs(p)
        assertEquals("records in ${AdvBytes.toHex(p)}: $r", 1, r.size)
        return r[0] as T
    }

    // ================= CAN =================
    @Test fun canSpecExampleExact() {
        val c = only<AdvRec.Can>(hex("5F 00 00 03 1D 40 04 23 01 00 00 41 01 08 42 08 11 22 33 44 55 66 77 88 43 02 18 00 44 04 45 23 01 00"))
        assertEquals(0x123L, c.id)
        assertFalse(c.extended)
        assertFalse(c.rtr)
        assertEquals(8, c.dlc)
        assertEquals(ints(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88), c.data)
        assertTrue(c.ackOk); assertTrue(c.crcOk)
        assertEquals(0, c.errCode)
        assertEquals("44 is us (M7)", 0x00012345L, c.tsUs)
    }

    @Test fun can11BitMaxId() {
        val g = canGroup(0x7FF, 2, hex("A5 5A"), canFlags(ide = false), tsUs = 1)
        val c = only<AdvRec.Can>(packet(80, 0, 0, P_CAN, g))
        assertEquals(0x7FFL, c.id); assertFalse(c.extended); assertEquals(ints(0xA5, 0x5A), c.data)
    }

    @Test fun can29BitMaxId() {
        val g = canGroup(0x1FFFFFFF, 1, hex("01"), canFlags(ide = true), tsUs = 2)
        val c = only<AdvRec.Can>(packet(80, 0, 0, P_CAN, g))
        assertEquals(0x1FFFFFFFL, c.id); assertTrue("IDE bit 7 of 43", c.extended)
    }

    @Test fun canShortIdButExtendedStaysExtended() { // 29-bit ID 0x123 != 11-bit ID 0x123
        val c = only<AdvRec.Can>(packet(80, 0, 0, P_CAN, canGroup(0x123, 0, ByteArray(0), canFlags(ide = true), tsUs = 3)))
        assertEquals(0x123L, c.id); assertTrue(c.extended)
    }

    @Test fun canDlc0HasNoDataTlvAndStillDecodes() {
        val g = canGroup(0x055, 0, ByteArray(0), canFlags(ide = false), tsUs = 777)
        assertEquals("no 42 TLV for DLC 0", 2 + 4 + 2 + 1 + 2 + 2 + 2 + 4, g.size)
        val c = only<AdvRec.Can>(packet(80, 0, 0, P_CAN, g))
        assertEquals(0x55L, c.id); assertEquals(0, c.dlc); assertTrue(c.data.isEmpty()); assertEquals(777L, c.tsUs)
    }

    @Test fun canRtrWithDlc4HasNoData() {
        val g = canGroup(0x321, 4, ByteArray(0), canFlags(ide = false, rtr = true), tsUs = 9)
        val c = only<AdvRec.Can>(packet(80, 0, 0, P_CAN, g))
        assertTrue(c.rtr); assertEquals(4, c.dlc); assertTrue(c.data.isEmpty())
    }

    @Test fun canEveryDlc0To8() {
        for (dlc in 0..8) {
            val data = ByteArray(dlc) { (0xF0 + it).toByte() }
            val c = only<AdvRec.Can>(packet(80, 0, 0, P_CAN, canGroup(0x100L + dlc, dlc, data, canFlags(false), tsUs = dlc.toLong())))
            assertEquals("dlc $dlc", dlc, c.dlc)
            assertEquals("dlc $dlc", data.u(), c.data)
            assertEquals(0x100L + dlc, c.id)
        }
    }

    @Test fun canTimestampIsUnsigned32() {
        val c = only<AdvRec.Can>(packet(80, 0, 0, P_CAN, canGroup(1, 0, ByteArray(0), canFlags(false), tsUs = 0xFFFFFFFFL)))
        assertEquals(4_294_967_295L, c.tsUs)
        val c2 = only<AdvRec.Can>(packet(80, 0, 0, P_CAN, canGroup(1, 0, ByteArray(0), canFlags(false), tsUs = 0x80000000L)))
        assertEquals(2_147_483_648L, c2.tsUs)
    }

    @Test fun canEightDlc8GroupsInOnePacketInOrder() { // STATUS_TLV: eight DLC-8 groups fit in 237 bytes... (29 B each = 232)
        val groups = (0 until 8).map { i ->
            canGroup(0x200L + i, 8, ByteArray(8) { (i * 16 + it).toByte() }, canFlags(i % 2 == 1), tsUs = 1000L * i)
        }
        val payload = cat(*groups.toTypedArray())
        assertEquals(232, payload.size)
        val r = recs(packet(80, 0, 0, P_CAN, payload)).map { it as AdvRec.Can }
        assertEquals(8, r.size)
        r.forEachIndexed { i, c ->
            assertEquals(0x200L + i, c.id); assertEquals(i % 2 == 1, c.extended); assertEquals(1000L * i, c.tsUs)
            assertEquals(ByteArray(8) { (i * 16 + it).toByte() }.u(), c.data)
        }
    }

    @Test fun canOverflowTlvBeforeGroupsIsSkipped() { // STATUS_TLV: optional 03 02 <count LE16> precedes groups
        val p = packet(80, 0x10, 0x40, P_CAN, cat(hex("03 02 05 00"), canGroup(0x10, 1, hex("AB"), canFlags(false), tsUs = 4)))
        val c = only<AdvRec.Can>(p)
        assertEquals(0x10L, c.id); assertEquals(ints(0xAB), c.data)
    }

    @Test fun canErrorCodeAndFlags() {
        val g = canGroup(0x7, 0, ByteArray(0), canFlags(false, ackOk = false, crcOk = false, err = 3), flags1 = 0x01, tsUs = 5)
        val c = only<AdvRec.Can>(packet(80, 0x40, 0x40, P_CAN, g))
        assertFalse(c.ackOk); assertFalse(c.crcOk); assertEquals(3, c.errCode); assertTrue("43 byte1 bit0 dropped", c.dropped)
    }

    @Test fun canTruncatedGroupsDoNotCrash() {
        val full = canGroup(0x123, 8, ByteArray(8) { 1 }, canFlags(false), tsUs = 6)
        for (cut in 1 until full.size) {
            app.decodeRecords(packet(80, 0, 0, P_CAN, full.copyOf(cut)))
        }
        // TLV whose length runs past the payload end
        app.decodeRecords(packet(80, 0, 0, P_CAN, hex("40 04 23 01 00 00 41 01 08 42 20 11 22 33")))
        // ID TLV with the wrong length
        app.decodeRecords(packet(80, 0, 0, P_CAN, hex("40 02 23 01 41 01 00 44 04 00 00 00 00")))
    }

    @Test fun canTruncatedGroupIsNotReportedWithGarbageData() {
        // complete group followed by a group cut inside its data TLV
        val good = canGroup(0x111, 2, hex("01 02"), canFlags(false), tsUs = 10)
        val bad = canGroup(0x222, 8, ByteArray(8) { 7 }, canFlags(false), tsUs = 11).copyOf(14)
        val r = app.decodeRecords(packet(80, 0, 0, P_CAN, cat(good, bad)))
        if (r != null) {
            val first = r.filterIsInstance<AdvRec.Can>().firstOrNull { it.id == 0x111L }
            if (first != null) assertEquals(ints(1, 2), first.data)
            r.filterIsInstance<AdvRec.Can>().filter { it.id == 0x222L }.forEach {
                assertTrue("cut-off data must not be invented: ${it.data}", it.data.size <= 8)
            }
        }
    }

    // ================= UART =================
    @Test fun uartSpecExampleRx() {
        val u = only<AdvRec.Uart>(hex("39 00 00 04 13 52 01 00 50 04 00 C2 01 00 54 04 10 27 00 00 51 02 41 54"))
        assertEquals("52 value 0 = RX", 0, u.line)
        assertEquals(115_200L, u.baud)
        assertEquals(10_000L, u.tsUs)
        assertEquals(ints(0x41, 0x54), u.data)
        assertFalse(u.framing); assertFalse(u.brk); assertFalse(u.parityErr)
    }

    @Test fun uartTxLine() {
        val u = only<AdvRec.Uart>(packet(50, 0, 0, P_UART, uartRun(1, 9600, 123, "OK".toByteArray())))
        assertEquals("52 value 1 = TX", 1, u.line)
        assertEquals(9600L, u.baud); assertEquals(ints(0x4F, 0x4B), u.data)
    }

    @Test fun uartRxAndTxRunsStaySeparate() { // STATUS_TLV: receivers must not merge channels
        val p = packet(50, 0, 0, P_UART, cat(uartRun(0, 115200, 100, hex("41 42")), uartRun(1, 115200, 150, hex("43")), uartRun(0, 115200, 200, hex("44"))))
        val r = recs(p).map { it as AdvRec.Uart }
        assertEquals(3, r.size)
        assertEquals(listOf(0, 1, 0), r.map { it.line })
        assertEquals(listOf(ints(0x41, 0x42), ints(0x43), ints(0x44)), r.map { it.data })
        assertEquals(listOf(100L, 150L, 200L), r.map { it.tsUs })
    }

    @Test fun uartFramingErrorFlag() {
        val u = only<AdvRec.Uart>(packet(50, 0x40, 0, P_UART, uartRun(0, 115200, 1, hex("FF"), status = 0x01)))
        assertTrue(u.framing); assertFalse(u.brk)
    }

    @Test fun uartBreakCarriesZeroByte() {
        val u = only<AdvRec.Uart>(packet(50, 0x40, 0, P_UART, uartRun(0, 115200, 1, hex("00"), status = 0x02)))
        assertTrue(u.brk); assertEquals(ints(0x00), u.data)
    }

    @Test fun uartPriorLossFlag() {
        val u = only<AdvRec.Uart>(packet(50, 0x10, 0x40, P_UART, uartRun(0, 115200, 1, hex("55"), status = 0x04)))
        assertTrue(u.loss)
    }

    @Test fun uartMaxRun222BytesPreserved() { // STATUS_TLV capacity: 222 data bytes + 17 metadata = 239
        val data = ByteArray(222) { (it * 7).toByte() }
        val payload = uartRun(0, 1_500_000, 0xFFFFFFFFL, data)
        assertEquals(239, payload.size)
        val u = only<AdvRec.Uart>(packet(50, 0, 0, P_UART, payload))
        assertEquals(data.u(), u.data)
        assertEquals(1_500_000L, u.baud)
        assertEquals(4_294_967_295L, u.tsUs)
    }

    @Test fun uartTruncatedRunsDoNotCrash() {
        val full = uartRun(1, 115200, 5, ByteArray(20) { 0x30 }, status = 0x01)
        for (cut in 1 until full.size) app.decodeRecords(packet(50, 0, 0, P_UART, full.copyOf(cut)))
        app.decodeRecords(packet(50, 0, 0, P_UART, hex("51 05 41 42"))) // data before any channel tag
    }

    // ================= DIO =================
    @Test fun dioStartingSnapshotAllHigh() { // M7: edge mask 0, ts 0; bit 1 (IDC2) always 0
        val d = only<AdvRec.Dio>(packet(70, 0, 0, P_DIO, dioGroup(0xFD, 0x00, 0)))
        assertEquals(0xFD, d.levels); assertEquals(0, d.edges); assertEquals(0L, d.tsUs)
        assertEquals("7 channels: IDC1, IDC3-IDC8", setOf(1, 3, 4, 5, 6, 7, 8), d.channels.keys)
        assertTrue(d.channels.values.all { it })
    }

    @Test fun dioChannelBitMapping() { // bit n = IDC n+1
        for (idc in AdvBytes.DIO_CHANNELS) {
            val d = only<AdvRec.Dio>(packet(70, 0, 0, P_DIO, dioGroup(idcBit(idc), idcBit(idc), 1000L + idc)))
            assertEquals("IDC$idc", mapOf(1 to false, 3 to false, 4 to false, 5 to false, 6 to false, 7 to false, 8 to false) + (idc to true), d.channels)
            assertEquals(idcBit(idc), d.edges)
            assertEquals(1000L + idc, d.tsUs)
        }
    }

    @Test fun dioIdc2BitNeverShownAsAChannel() {
        val d = only<AdvRec.Dio>(packet(70, 0, 0, P_DIO, dioGroup(0x02, 0x02, 5)))
        assertFalse("IDC2 is unavailable (PLL), must not appear: ${d.channels}", d.channels.containsKey(2))
        assertEquals("decoded levels keep bit 1 (IDC2) at 0 (M7/A6)", 0, d.levels and 0x02)
        assertEquals("decoded edge mask keeps bit 1 at 0", 0, d.edges and 0x02)
        assertTrue(d.channels.values.none { it })
    }

    @Test fun dioSeveralGroupsInOrderWithUs() {
        val p = packet(70, 0, 0, P_DIO, cat(dioGroup(0x00, 0x00, 0), dioGroup(0x01, 0x01, 5_000), dioGroup(0x05, 0x04, 12_345_678), dioGroup(0x04, 0x01, 0xFFFFFFFFL)))
        val r = recs(p).map { it as AdvRec.Dio }
        assertEquals(4, r.size)
        assertEquals(listOf(0x00, 0x01, 0x05, 0x04), r.map { it.levels })
        assertEquals(listOf(0x00, 0x01, 0x04, 0x01), r.map { it.edges })
        assertEquals(listOf(0L, 5_000L, 12_345_678L, 4_294_967_295L), r.map { it.tsUs })
    }

    // Payload max is 239 B (5-byte header, notification ≤ 244). A DIO group is 12 B
    // (30=3, 31=3, 32=6), so floor(239/12) = 19 groups = 228 B. 234 counted the three
    // values only (1+1+4=6, dropping tag+length). 312 is 26×12 and does not fit in 239.
    @Test fun dioMaxGroupsPerPacket() {
        val payload = cat(*Array(19) { i -> dioGroup(if (i % 2 == 0) 0x80 else 0x00, if (i == 0) 0 else 0x80, i * 10L) })
        assertEquals(228, payload.size)
        assertEquals(19, recs(packet(70, 0, 0, P_DIO, payload)).size)
    }

    @Test fun dioIsNotOneSamplePerByte() { // old format: each payload byte = one sample. V5: groups.
        val r = recs(packet(70, 0, 0, P_DIO, dioGroup(0x81, 0x80, 42)))
        assertEquals("one group = one record, not ${r.size} samples", 1, r.size)
    }

    @Test fun dioTruncatedDoesNotCrash() {
        val g = dioGroup(0xFD, 0, 0)
        for (cut in 1 until g.size) app.decodeRecords(packet(70, 0, 0, P_DIO, g.copyOf(cut)))
        app.decodeRecords(packet(70, 0, 0, P_DIO, cat(tlv(0x31, u8(1)), tlv(0x32, hex("01 02"))))) // no 30 start, short ts
    }
}
