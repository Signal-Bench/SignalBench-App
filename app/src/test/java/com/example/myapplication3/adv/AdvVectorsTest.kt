package com.example.myapplication3.adv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Replays ~/Documents/capstone/v5-vectors/mcu/ (format: v5-vectors/README.md, owner mcu-builder):
 * `D <hex>` = data notification (decoded here), `C`/`R` = command/reply context (ignored), `#` = comment.
 * Every D line must decode; a few per-file facts from the README's file table are checked too.
 * Override the folder with env SB_V5_VECTORS.
 */
class AdvVectorsTest {
    @get:Rule val bound = AdvBoundRule()
    private val app: AdvApp = AdvBindings

    private val dir = File(System.getenv("SB_V5_VECTORS") ?: (System.getProperty("user.home") + "/Documents/capstone/v5-vectors/mcu"))

    private fun dLines(f: File): List<Pair<Int, ByteArray>> = f.readLines().mapIndexedNotNull { i, raw ->
        val line = raw.trim()
        if (!line.startsWith("D ")) null else (i + 1) to AdvBytes.hex(line.substring(2).trim())
    }

    private fun file(name: String): File {
        val f = File(dir, name)
        assumeTrue("vector file $f not there yet", f.isFile)
        return f
    }

    private fun allRecords(name: String): List<AdvRec> = dLines(file(name)).flatMap { (ln, b) -> nn(app.decodeRecords(b), "$name:$ln rejected") }

    @Test fun everyMcuDataNotificationDecodes() {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }?.sortedBy { it.name }.orEmpty()
        assumeTrue("no vectors in $dir yet", files.isNotEmpty())
        var total = 0
        val bad = mutableListOf<String>()
        val perProto = IntArray(6)
        for (f in files) for ((ln, b) in dLines(f)) {
            total++
            val h = app.decodeHeader(b)
            if (h == null) { bad += "${f.name}:$ln header rejected: ${AdvBytes.toHex(b)}"; continue }
            perProto[if (h.protocol in 0..4) h.protocol else 5]++
            if (h.protocol in 0..4) {
                val r = try { app.decodeRecords(b) } catch (e: NotBound) { throw e } catch (e: Exception) { bad += "${f.name}:$ln threw $e"; continue }
                if (r == null) bad += "${f.name}:$ln records rejected: ${AdvBytes.toHex(b)}"
                else if (h.payload.isNotEmpty() && r.isEmpty()) bad += "${f.name}:$ln payload but no records: ${AdvBytes.toHex(b)}"
            }
        }
        println("adv vectors: $total D lines, per protocol I2C/SPI/DIO/CAN/UART/other = ${perProto.toList()}")
        assertTrue("no D lines parsed from ${files.map { it.name }}", total > 0)
        assertEquals(bad.size.toString() + " bad:\n" + bad.take(20).joinToString("\n"), 0, bad.size)
    }

    @Test fun batteryFileValues() { // README: 0 %, 57 %, 100 %, FF unavailable
        val seen = dLines(file("battery.txt")).map { (ln, b) -> nn(app.decodeHeader(b), "battery.txt:$ln").batteryPercent }.toSet()
        assertTrue("battery values seen: $seen", seen.containsAll(listOf(0, 57, 100, null)))
    }

    @Test fun noProtocolFileIsOpaque() {
        // Heartbeats before a protocol is selected are opaque (README: protocol FF, MCU FF).
        // gen_v5_vectors.c also appends the first packet after SET_MODE UART; that line is
        // protocol 04 and must decode, not stay opaque. Checked separately below.
        val lines = dLines(file("no_protocol.txt"))
        val hearts = lines.filter { (_, b) -> b.size >= 5 && (b[3].toInt() and 0xFF) == 0xFF }
        assertTrue("no_protocol.txt has no FF heartbeat", hearts.isNotEmpty())
        for ((ln, b) in hearts) {
            val h = nn(app.decodeHeader(b), "no_protocol.txt:$ln")
            assertTrue("no_protocol.txt:$ln", h.noProtocol)
            val r = app.decodeRecords(b)
            assertTrue(r == null || r.isEmpty())
        }
        val selected = lines.filter { (_, b) -> b.size >= 5 && (b[3].toInt() and 0xFF) != 0xFF }
        assertTrue("generator appends a packet after SET_MODE", selected.isNotEmpty())
        for ((ln, b) in selected) {
            val h = nn(app.decodeHeader(b), "no_protocol.txt:$ln")
            assertFalse("no_protocol.txt:$ln is a selected protocol", h.noProtocol)
            assertTrue(nn(app.decodeRecords(b), "no_protocol.txt:$ln").isNotEmpty())
        }
    }

    @Test fun errorsFileCoversMergedBits() {
        var all = 0
        for ((ln, b) in dLines(file("errors.txt"))) all = all or nn(app.decodeHeader(b), "errors.txt:$ln").fpgaErrors
        for (bit in listOf(0x01, 0x02, 0x04, 0x10, 0x40)) assertTrue("errors.txt never sets %02X".format(bit), all and bit != 0)
    }

    @Test fun canFileHasBothIdLengths() {
        val c = allRecords("can.txt").filterIsInstance<AdvRec.Can>()
        assertTrue(c.any { it.extended && it.id > 0x7FF })
        assertTrue(c.any { !it.extended && it.id <= 0x7FF })
        assertTrue("DLC 0 present", c.any { it.dlc == 0 && it.data.isEmpty() })
        assertTrue("RTR present", c.any { it.rtr })
        c.filter { !it.extended }.forEach { assertTrue("std id ${it.id} > 0x7FF", it.id <= 0x7FF) }
        c.forEach { assertTrue("id ${it.id} > 29 bits", it.id <= 0x1FFFFFFF); assertTrue(it.data.size <= 8) }
    }

    @Test fun dioFileStartsWithSnapshotAndNeverShowsIdc2() {
        val d = allRecords("dio.txt").filterIsInstance<AdvRec.Dio>()
        assertTrue(d.isNotEmpty())
        assertEquals("first DIO record is the starting snapshot (edge mask 0)", 0, d.first().edges)
        d.forEach {
            assertEquals("IDC2 bit always 0 (M7)", 0, it.levels and 0x02)
            assertTrue(!it.channels.containsKey(2))
        }
        val tss = d.map { it.tsUs }
        assertEquals("DIO timestamps should not go backwards within dio.txt", tss.sorted(), tss)
    }

    @Test fun uartFileHasBothLines() {
        val u = allRecords("uart.txt").filterIsInstance<AdvRec.Uart>()
        assertTrue(u.any { it.line == 0 }); assertTrue(u.any { it.line == 1 })
        assertTrue("framing error present", u.any { it.framing })
        assertTrue("break present", u.any { it.brk })
        assertTrue("parity error present", u.any { it.parityErr })
    }

    @Test fun i2cFileHasReadWriteAndJoinsCont() {
        val r = allRecords("i2c.txt").filterIsInstance<AdvRec.I2c>()
        assertTrue(r.any { it.read }); assertTrue(r.any { !it.read })
        r.forEach { assertTrue("address ${it.address} not 7-bit", it.address in 0..0x7F) }
        assertTrue("README: split transaction with CONT -> some joined transaction > 8 bytes", r.any { it.data.size > 8 })
    }

    @Test fun spiFileJoinsCont() {
        val r = allRecords("spi.txt").filterIsInstance<AdvRec.Spi>()
        assertTrue(r.any { it.csEnded })
        assertTrue("README: split transfer with CONT -> some joined transfer > 8 bytes", r.any { it.mosi.size > 8 })
    }
}
