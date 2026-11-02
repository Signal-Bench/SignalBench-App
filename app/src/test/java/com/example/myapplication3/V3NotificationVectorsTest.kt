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
 * a comment containing `reject` means the decoder must reject it; otherwise it must decode, and a
 * `seq=<n>` / `protocol=<n>` token in an `expect` comment is checked. Skipped when the fixture is absent.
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

    private fun intToken(comments: List<String>, key: String): Int? {
        val re = Regex("""\b$key\s*[=:]\s*(0x[0-9A-Fa-f]+|\d+)""")
        for (c in comments) {
            if (!c.contains("expect", ignoreCase = true)) continue
            val m = re.find(c) ?: continue
            val v = m.groupValues[1]
            return if (v.startsWith("0x")) v.substring(2).toInt(16) else v.toInt()
        }
        return null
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
                intToken(v.comments, "seq")?.let { assertEquals("line ${v.lineNo} seq", it, p.seq) }
                intToken(v.comments, "protocol")?.let { assertEquals("line ${v.lineNo} protocol", it, p.protocol) }
                accepted++
            }
        }
        assertTrue("fixture has no accepted notification", accepted > 0)
        assertEquals(rejects.toLong(), stream.seqTracker.stats.rejected)
        // Contract 6: the fixture contains at least one deliberate seq gap and one malformed notification.
        assertTrue("expected a seq gap in the fixture", stream.seqTracker.stats.gapEvents > 0)
        assertTrue("expected a # reject vector in the fixture", rejects > 0)
    }
}
