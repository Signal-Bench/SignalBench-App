package com.example.myapplication3.v5

import com.example.myapplication3.data.model.ProtocolData
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * CSV export for app-side recordings (stream mode) and downloaded recordings (record mode); both
 * use this one format (A4, A5). Every protocol gets decoded columns, including CAN (ID, IDE, RTR,
 * DLC, data, status), which the old export lacked.
 *
 * The last two columns are the optional translation (ASCII / Modbus), filled by [translate] when
 * given. Pure Kotlin.
 */
object CsvExporter {
    private val COMMON = listOf("Timestamp", "Protocol", "FpgaTimeUs")
    private val TAIL = listOf("TranslationMode", "TranslatedData")

    fun header(protocol: String): List<String> = COMMON + when (protocol) {
        "CAN" -> listOf("ID", "IDE", "RTR", "DLC", "Data", "AckOk", "CrcOk", "ErrorCode", "Dropped")
        "UART" -> listOf("Line", "Data", "FramingError", "Break", "ParityError", "Dropped")
        "I2C" -> listOf("Address", "RW", "Data", "AddressAck", "DataAcks", "RepeatedStart", "Stop", "Timeout", "Dropped")
        "SPI" -> listOf("MOSI", "MISO", "CsEnded", "Dropped")
        "Digital IO" -> listOf("Levels", "EdgeMask") + DioSettings.CHANNEL_BITS.map { DioSettings.channelName(it) }
        else -> listOf("Details")
    } + TAIL

    /**
     * @param translate (bytes) → text, or null for no translation column values
     * @param modeName  translation mode name written next to the text
     */
    fun export(
        protocol: String,
        records: List<ProtocolData>,
        translate: ((ByteArray) -> String)? = null,
        modeName: String = "",
        dateFormat: SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    ): String {
        val sb = StringBuilder()
        sb.append(header(protocol).joinToString(",")).append('\n')
        for (r in records) {
            val cells = ArrayList<String>()
            cells += dateFormat.format(Date(r.timestamp))
            cells += protocol
            cells += fpgaTime(r)?.toString() ?: ""
            cells += columns(protocol, r)
            val bytes = payloadBytes(r)
            if (translate != null && bytes.isNotEmpty()) {
                cells += modeName
                cells += translate(bytes)
            } else {
                cells += ""
                cells += ""
            }
            sb.append(cells.joinToString(",") { quote(it) }).append('\n')
        }
        return sb.toString()
    }

    private fun columns(protocol: String, r: ProtocolData): List<String> = when {
        protocol == "CAN" && r is ProtocolData.CAN -> listOf(
            if (r.extended) "0x%08X".format(r.id) else "0x%03X".format(r.id),
            if (r.extended) "1" else "0", if (r.rtr) "1" else "0", r.dlc.toString(), hex(r.data),
            b(r.ackOk), b(r.crcOk), r.errorCode.toString(), b(r.dropped)
        )
        protocol == "UART" && r is ProtocolData.UART -> listOf(
            r.direction, hex(r.data), b(r.framingError), b(r.breakDetected), b(r.parityError), b(r.dropped)
        )
        protocol == "I2C" && r is ProtocolData.I2C -> listOf(
            if (r.address < 0) "" else "0x%02X".format(r.address), if (r.isRead) "R" else "W", hex(r.data),
            r.addressAck?.let { if (it) "ACK" else "NACK" } ?: "",
            r.dataAcks?.joinToString(" ") { if (it) "A" else "N" } ?: "",
            b(r.repeatedStart), b(r.stopSeen), b(r.timeout), b(r.dropped)
        )
        protocol == "SPI" && r is ProtocolData.SPI -> listOf(hex(r.mosi), hex(r.miso), b(r.csEnded), b(r.dropped))
        protocol == "Digital IO" && r is ProtocolData.Dio -> listOf("0x%02X".format(r.levels), "0x%02X".format(r.edgeMask)) +
            DioSettings.CHANNEL_BITS.map { if (r.level(it)) "1" else "0" }
        else -> listOf(details(r))
    }.let { cols -> // pad when a record of another type slipped in
        val want = header(protocol).size - COMMON.size - TAIL.size
        if (cols.size < want) cols + List(want - cols.size) { "" } else cols
    }

    private fun details(r: ProtocolData): String = when (r) {
        is ProtocolData.Raw -> hex(r.data)
        is ProtocolData.DigitalIO -> "Pin=${r.pin}, State=${if (r.state) "HIGH" else "LOW"}"
        else -> r.toString()
    }

    fun payloadBytes(r: ProtocolData): ByteArray = when (r) {
        is ProtocolData.I2C -> r.data
        is ProtocolData.SPI -> r.mosi
        is ProtocolData.CAN -> r.data
        is ProtocolData.UART -> r.data
        is ProtocolData.Raw -> r.data
        else -> ByteArray(0)
    }

    private fun fpgaTime(r: ProtocolData): Long? = when (r) {
        is ProtocolData.CAN -> r.fpgaTimestamp
        is ProtocolData.UART -> r.fpgaTimestampUs
        is ProtocolData.I2C -> r.fpgaTimestampUs
        is ProtocolData.SPI -> r.fpgaTimestampUs
        is ProtocolData.Dio -> r.fpgaTimestampUs
        else -> null
    }

    private fun b(v: Boolean) = if (v) "1" else "0"
    private fun hex(bytes: ByteArray) = bytes.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
    private fun quote(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
