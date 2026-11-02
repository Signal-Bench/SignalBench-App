package com.example.myapplication3

import com.example.myapplication3.data.tlv.SbPacketDecoder
import com.example.myapplication3.data.tlv.SbStreamDecoder
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Cross-layer golden vectors (contract section 6): `v3_notifications.txt`, written by the ESP host
 * test, copied into app/src/test/resources. Each `N <hex>` line is one notification. Comment lines
 * (`# ...`) since the previous N line, plus an inline `# ...` after the hex, belong to that N line:
 * a comment containing `reject` means the decoder must reject it; otherwise it must decode, and the
 * `# expect` header fields seq, batt, fpga_err, mcu_err (hex), proto= (or protocol=) and len are
 * compared with the decoded packet. Skipped when the fixture is absent.
 */
class V3NotificationVectorsTest {

    private data class Vector(val lineNo: Int, val bytes: ByteArray, val comments: List<String>)

    private fun load(): List<Vector>? {
        val text = javaClass.classLoader?.getResource("v3_notifications.txt")?.readText() ?: return null
        val out = ArrayList<Vector>()
        val pending = ArrayList<String>()
        text.lines().forEachIndexed { idx, raw ->
            val line = raw.trim()
            when {
                line.startsWith("#") -> pending.add(line)
                line.startsWith("N ") || line == "N" -> {
                    val body = line.removePrefix("N").trim()
                    val hash = body.indexOf('#')
                    val hexPart = if (hash >= 0) body.substring(0, hash) else body
                    val inline = if (hash >= 0) listOf(body.substring(hash)) else emptyList()
                    val clean = hexPart.replace(Regex("[^0-9A-Fa-f]"), "")
                    require(clean.length % 2 == 0) { "line ${idx + 1}: odd hex length" }
                    val bytes = clean.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                    out.add(Vector(idx + 1, bytes, pending.toList() + inline))
                    pending.clear()
                }
            }
        }
        return out
    }

    /**
     * key=value tokens of the `# expect` header (the part before `|`), e.g.
     * `seq=2 batt=85% fpga_err=10 mcu_err=40 proto=CAN len=48`. Keys are lower-cased.
     */
    private fun expectHeader(comments: List<String>): Map<String, String> {
        val c = comments.firstOrNull { it.removePrefix("#").trim().startsWith("expect", ignoreCase = true) }
            ?: return emptyMap()
        val head = c.substringBefore('|')
        return Regex("""([A-Za-z_]+)=(\S+)""").findAll(head)
            .associate { it.groupValues[1].lowercase() to it.groupValues[2] }
    }

    private fun num(v: String, defaultRadix: Int): Int =
        if (v.startsWith("0x", ignoreCase = true)) v.substring(2).toInt(16) else v.toInt(defaultRadix)

    /** `proto=` / `protocol=` value: a name (I2C, SPI, DIO, CAN, UART, none) or a number. */
    private fun protocolValue(v: String): Int = when (v.lowercase()) {
        "i2c" -> SbPacketDecoder.PROTOCOL_I2C
        "spi" -> SbPacketDecoder.PROTOCOL_SPI
        "dio" -> SbPacketDecoder.PROTOCOL_DIO
        "can" -> SbPacketDecoder.PROTOCOL_CAN
        "uart" -> SbPacketDecoder.PROTOCOL_UART
        "none", "ff", "0xff" -> SbPacketDecoder.PROTOCOL_NONE
        else -> num(v, 10)
    }

    /** `batt=85%` -> 85; `unknown` / `none` / `FF` -> null (decoder reports unknown as null). */
    private fun batteryValue(v: String): Int? {
        val t = v.removeSuffix("%")
        if (t.equals("unknown", true) || t.equals("none", true) || t.equals("ff", true) || t.equals("0xff", true)) return null
        return num(t, 10).takeIf { it <= 100 }
    }

    @Test
    fun `every golden notification decodes or rejects as annotated`() {
        val vectors = load()
        assumeTrue("v3_notifications.txt not in test resources; skipped", vectors != null)
        vectors!!
        assertTrue("fixture has no N lines", vectors.isNotEmpty())

        val stream = SbStreamDecoder()
        var rejects = 0
        var accepted = 0
        var protoChecked = 0
        var headerChecked = 0
        for (v in vectors) {
            val reject = v.comments.any { it.contains("reject", ignoreCase = true) }
            val result = SbPacketDecoder.decodeResult(v.bytes, 0L)
            stream.decode(v.bytes, 0L)
            if (reject) {
                assertTrue("line ${v.lineNo} should be rejected: ${v.comments}", result is SbPacketDecoder.Result.Rejected)
                rejects++
            } else {
                assertTrue("line ${v.lineNo} rejected: ${(result as? SbPacketDecoder.Result.Rejected)?.reason}",
                    result is SbPacketDecoder.Result.Ok)
                val p = (result as SbPacketDecoder.Result.Ok).packet
                val h = expectHeader(v.comments)
                val at = "line ${v.lineNo}"
                h["seq"]?.let { assertEquals("$at seq", num(it, 10), p.seq) }
                (h["proto"] ?: h["protocol"])?.let {
                    assertEquals("$at protocol", protocolValue(it), p.protocol); protoChecked++
                }
                h["batt"]?.let { assertEquals("$at battery", batteryValue(it), p.batteryPercent) }
                h["fpga_err"]?.let { assertEquals("$at fpga_err", num(it, 16), p.fpgaErrorBits) }
                h["mcu_err"]?.let { assertEquals("$at mcu_err", num(it, 16), p.mcuErrorBits) }
                h["len"]?.let { assertEquals("$at len", num(it, 10), p.payloadLen) }
                if (h.keys.containsAll(listOf("seq", "batt", "fpga_err", "mcu_err", "len"))) headerChecked++
                accepted++
            }
        }
        assertTrue("fixture has no accepted notification", accepted > 0)
        // Every accepted vector carries a full expect header; make sure the parser actually saw them.
        assertEquals("accepted vectors with a proto=/protocol= token", accepted, protoChecked)
        assertEquals("accepted vectors with a full expect header", accepted, headerChecked)
        assertEquals(rejects.toLong(), stream.seqTracker.stats.rejected)
        // Contract 6: the fixture contains at least one deliberate seq gap and one malformed notification.
        assertTrue("expected a seq gap in the fixture", stream.seqTracker.stats.gapEvents > 0)
        assertTrue("expected a # reject vector in the fixture", rejects > 0)
    }
}
