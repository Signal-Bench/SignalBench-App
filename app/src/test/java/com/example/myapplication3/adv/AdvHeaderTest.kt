package com.example.myapplication3.adv

import com.example.myapplication3.adv.AdvBytes.hex
import com.example.myapplication3.adv.AdvBytes.packet
import com.example.myapplication3.adv.AdvBytes.packetRawLen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

/**
 * 5-byte header: [battery %][FPGA errors][MCU errors][protocol][payload len][payload <= 239].
 * Spec: V5_SPEC "BLE packets", V5_MCU_APP_SPEC A1, M9; STATUS_TLV_PACKET_FORMAT.md.
 */
class AdvHeaderTest {
    @get:Rule val bound = AdvBoundRule()
    private val app: AdvApp = AdvBindings

    // Spec example (STATUS_TLV_PACKET_FORMAT.md, CAN payload)
    private val canExample = hex(
        "5F 00 00 03 1D 40 04 23 01 00 00 41 01 08 42 08 11 22 33 44 55 66 77 88 43 02 18 00 44 04 45 23 01 00"
    )

    @Test fun specExampleHeaderFields() {
        val h = nn(app.decodeHeader(canExample))
        assertEquals(95, h.batteryPercent)
        assertEquals(0, h.fpgaErrors)
        assertEquals(0, h.mcuErrors)
        assertFalse(h.noProtocol)
        assertEquals(3, h.protocol)
        assertEquals(29, h.payload.size)
        assertEquals(0x40, h.payload[0].toInt() and 0xFF)
    }

    @Test fun batteryFFIsUnavailableAndShownAsDash() { // A1
        val h = nn(app.decodeHeader(packet(0xFF, 0, 0, 0x03, ByteArray(0))))
        assertNull("0xFF must mean unavailable", h.batteryPercent)
        val t = h.batteryText ?: throw NotBound("battery text formatter")
        assertTrue("A1: show \"—\", got '$t'", t.contains("—"))
        assertFalse("A1: no number for unavailable battery, got '$t'", t.any { it.isDigit() })
    }

    @Test fun batteryBoundaries0And100() {
        assertEquals(0, nn(app.decodeHeader(packet(0, 0, 0, 3, ByteArray(0)))).batteryPercent)
        val h100 = nn(app.decodeHeader(packet(100, 0, 0, 3, ByteArray(0))))
        assertEquals(100, h100.batteryPercent)
        val h57 = nn(app.decodeHeader(packet(0x39, 0, 0, 4, ByteArray(0))))
        assertEquals(57, h57.batteryPercent)
    }

    @Test fun batteryTextShowsPercent() {
        val t100 = nn(app.decodeHeader(packet(100, 0, 0, 3, ByteArray(0)))).batteryText ?: throw NotBound("battery text formatter")
        assertTrue("battery text '$t100' should show 100", t100.contains("100"))
        val t57 = nn(app.decodeHeader(packet(0x39, 0, 0, 4, ByteArray(0)))).batteryText!!
        assertTrue(t57.contains("57"))
    }

    @Test fun batteryOutOfRangeIsNotShownAsAPercent() { // STATUS_TLV doc: battery 0-100, reject invalid
        for (b in listOf(101, 0x80, 0xFE)) {
            val h = app.decodeHeader(packet(b, 0, 0, 3, ByteArray(0)))
            if (h != null) {
                assertNull("battery byte $b is invalid; must not become ${h.batteryPercent}%", h.batteryPercent)
            }
        }
    }

    @Test fun mcuFFMeansNoProtocolNotAllBits() { // M9 / STATUS_TLV: whole-byte FF special
        val h = nn(app.decodeHeader(hex("5F 00 FF FF 04 DE AD BE EF")))
        assertTrue(h.noProtocol)
        assertEquals(0xFF, h.protocol)
        assertTrue("FF must not decode as 8 error bits: ${h.mcuErrorNames}", h.mcuErrorNames.size <= 1)
        assertEquals(4, h.payload.size)
    }

    @Test fun mcu7FIsSevenBitsNotNoProtocol() {
        val h = nn(app.decodeHeader(packet(50, 0, 0x7F, 3, ByteArray(0))))
        assertFalse(h.noProtocol)
        assertEquals(0x7F, h.mcuErrors)
        assertEquals("7 MCU bits set: ${h.mcuErrorNames}", 7, h.mcuErrorNames.size)
    }

    @Test fun headerOnlyHeartbeat() {
        val h = nn(app.decodeHeader(hex("5F 00 FF FF 00")))
        assertEquals(0, h.payload.size)
        assertTrue(h.noProtocol)
        val recs = app.decodeRecords(hex("5F 00 FF FF 00"))
        assertTrue("heartbeat has no records", recs == null || recs.isEmpty())
    }

    @Test fun unknownProtocolPayloadIsNeverDecodedAsCan() { // STATUS_TLV: don't pick CAN/UART decoder when FF
        val canPayload = canExample.copyOfRange(5, canExample.size)
        val p = packet(95, 0, 0xFF, 0xFF, canPayload)
        nn(app.decodeHeader(p))
        val recs = app.decodeRecords(p)
        assertTrue("protocol FF must stay opaque, got $recs", recs == null || recs.none { it is AdvRec.Can })
    }

    @Test fun lengthLongerThanNotificationRejected() {
        assertNull(app.decodeHeader(packetRawLen(95, 0, 0, 3, 30, canExample.copyOfRange(5, canExample.size))))
    }

    @Test fun lengthShorterThanNotificationRejected() {
        assertNull(app.decodeHeader(packetRawLen(95, 0, 0, 3, 28, canExample.copyOfRange(5, canExample.size))))
    }

    @Test fun payload239Accepted240Rejected() {
        val ok = packet(95, 0, 0xFF, 0xFF, ByteArray(239) { it.toByte() })
        assertEquals(244, ok.size)
        assertEquals(239, nn(app.decodeHeader(ok)).payload.size)
        val tooBig = packetRawLen(95, 0, 0xFF, 0xFF, 240, ByteArray(240))
        assertNull("payload length 240 > 239 must be rejected", app.decodeHeader(tooBig))
    }

    @Test fun truncatedHeadersRejectedWithoutCrash() {
        for (n in 0..4) {
            val b = ByteArray(n) { 0x10 }
            assertNull("$n-byte notification", app.decodeHeader(b))
            val r = app.decodeRecords(b)
            assertTrue(r == null || r.isEmpty())
        }
    }

    @Test fun fuzzNeverThrows() {
        val rnd = Random(0x5B)
        repeat(20_000) {
            val n = rnd.nextInt(0, 250)
            val b = ByteArray(n) { rnd.nextInt(256).toByte() }
            if (n >= 5 && rnd.nextBoolean()) { // make the header self-consistent half the time
                b[4] = (n - 5).coerceAtMost(255).toByte()
                b[3] = rnd.nextInt(0, 5).toByte()
            }
            app.decodeHeader(b)
            app.decodeRecords(b)
        }
    }

    /** Random but well-formed TLV soup per protocol: tags from the protocol's own set, random lengths/values. */
    @Test fun fuzzTlvSoupPerProtocolNeverThrows() {
        val rnd = Random(0xC5)
        val tags = mapOf(
            0 to listOf(0x20, 0x21, 0x22, 0x23, 0x24), 1 to listOf(0x60, 0x61, 0x62, 0x63),
            2 to listOf(0x30, 0x31, 0x32), 3 to listOf(0x40, 0x41, 0x42, 0x43, 0x44, 0x03),
            4 to listOf(0x52, 0x50, 0x54, 0x51, 0x53, 0x03),
        )
        repeat(20_000) {
            val proto = rnd.nextInt(0, 5)
            val out = java.io.ByteArrayOutputStream()
            while (out.size() < 230) {
                val t = tags.getValue(proto).random(rnd)
                val l = rnd.nextInt(0, 12)
                out.write(t); out.write(l)
                repeat(l) { out.write(rnd.nextInt(256)) }
                if (rnd.nextInt(8) == 0) break
            }
            var payload = out.toByteArray()
            if (payload.size > 239) payload = payload.copyOf(239)
            if (rnd.nextInt(4) == 0 && payload.isNotEmpty()) payload = payload.copyOf(rnd.nextInt(payload.size))
            app.decodeRecords(packet(rnd.nextInt(0, 101), rnd.nextInt(256), rnd.nextInt(0, 0x80), proto, payload))
        }
    }

    // ---- M9 merged FPGA error bits ----
    @Test fun fpgaBit01IsOneBadLinkFrameFlag() {
        val n = app.fpgaErrorNames(0x01)
        assertEquals(n.toString(), 1, n.size)
        assertTrue("01 = bad link frame (sync/length/CRC): $n", n[0].lowercase().contains("frame") || n[0].lowercase().contains("link"))
    }

    @Test fun fpgaBit02IsRateErr() {
        val n = app.fpgaErrorNames(0x02)
        assertEquals(1, n.size)
        assertTrue("02 = RATE_ERR: $n", n[0].lowercase().contains("rate") || n[0].lowercase().contains("faster"))
        assertFalse("02 is no longer 'invalid length': $n", n[0].lowercase().contains("length"))
    }

    @Test fun fpgaBit04IsBusStuck() {
        val n = app.fpgaErrorNames(0x04)
        assertEquals(1, n.size)
        assertTrue("04 = BUS_STUCK: $n", n[0].lowercase().contains("stuck") || n[0].lowercase().contains("held low"))
        assertFalse("04 is no longer CRC: $n", n[0].lowercase().contains("crc"))
    }

    @Test fun fpgaAllEightDistinctAndZeroEmpty() {
        assertTrue(app.fpgaErrorNames(0).isEmpty())
        val all = app.fpgaErrorNames(0xFF)
        assertEquals(all.toString(), 8, all.size)
        assertEquals(8, all.toSet().size)
        assertTrue(app.fpgaErrorNames(0x10).single().lowercase().let { it.contains("drop") })
    }

    @Test fun fpgaErrorsCombineInHeader() {
        val h = nn(app.decodeHeader(packet(10, 0x06, 0, 1, ByteArray(0))))
        assertEquals(0x06, h.fpgaErrors)
    }
}
