package com.example.myapplication3.v5.sim

import com.example.myapplication3.data.tlv.StatusPacketDecoder
import com.example.myapplication3.v5.Protocol

/**
 * Reader for `v5-vectors/mcu/ (.txt files)` (format owned by mcu-builder, v5-vectors/README.md):
 * one event per line; `# comment`, `D <hex>` data notification, `C <hex>` command, `R <hex>` reply.
 * A bare hex line is treated as `D`. Lines that don't parse are skipped. Pure Kotlin.
 */
object VectorFile {
    data class Event(val kind: Char, val bytes: ByteArray)

    fun parse(text: String): List<Event> = text.lineSequence().mapNotNull { raw ->
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) return@mapNotNull null
        val (kind, hex) = if (line.length > 2 && line[1] == ' ' && line[0].uppercaseChar() in "DCR")
            line[0].uppercaseChar() to line.substring(2) else 'D' to line
        hexToBytes(hex)?.let { Event(kind, it) }
    }.toList()

    /** Data packets only, grouped by the header's protocol byte (valid status packets only; FF dropped). */
    fun dataByProtocol(texts: List<String>): Map<Protocol, List<ByteArray>> =
        texts.flatMap { parse(it) }
            .filter { it.kind == 'D' }
            .mapNotNull { e -> StatusPacketDecoder.decode(e.bytes)?.let { Protocol.fromCode(it.transport) }?.let { it to e.bytes } }
            .groupBy({ it.first }, { it.second })

    fun hexToBytes(s: String): ByteArray? {
        val h = s.replace(Regex("\\s"), "")
        if (h.isEmpty() || h.length % 2 != 0 || !h.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        return ByteArray(h.length / 2) { h.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    }
}
