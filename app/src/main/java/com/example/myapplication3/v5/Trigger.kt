package com.example.myapplication3.v5

import com.example.myapplication3.data.model.ProtocolData

/**
 * Trigger UI model, FPGA trigger encoding and the app-side matcher
 * (notes/V5_MCU_APP_SPEC.md A4, M5; V5_FPGA_SPEC.md §6).
 *
 * One trigger per protocol. The same trigger drives both modes:
 *  - stream mode: the app runs it on decoded records ([AppTriggerMatcher])
 *  - record mode: the app sends it to the FPGA ([TriggerEncoder] → SET_TRIGGER op 0A)
 * DIO is always app-side (no FPGA trigger).
 *
 * Pure Kotlin (no Android imports).
 */
sealed class TriggerConfig {
    /** No trigger: record starts now (TRIG_LEN = 0); stream mode records only when the user presses Record. */
    object None : TriggerConfig() {
        override fun toString() = "None"
    }

    /** Classic CAN ID, 11-bit (standard) or 29-bit (extended, IDE = 1). */
    data class Can(val id: Long, val extended: Boolean) : TriggerConfig()

    /** 7-bit I2C address; R/W is not compared. */
    data class I2c(val address: Int) : TriggerConfig()

    /**
     * SPI or UART: 1–4 bytes in wire order on one line. SPI: [Line.RX_OR_MOSI] = MOSI,
     * [Line.TX_OR_MISO] = MISO. UART: RX / TX (RS-485 has one line; the line is ignored).
     */
    data class Bytes(val pattern: List<Int>, val line: Line = Line.RX_OR_MOSI) : TriggerConfig()

    /** DIO: edge per channel bit (0, 2..7); channels not in the map are OFF. App-side only. */
    data class Dio(val edges: Map<Int, DioEdge>) : TriggerConfig()

    /** Text for the UI, e.g. "CAN ID 0x123 (std)" or "Triggered on 0xAA 0x55". */
    fun describe(protocol: Protocol, iface: UartInterface? = null): String = when (this) {
        None -> "No trigger (record starts immediately)"
        is Can -> "CAN ID 0x%X (%s)".format(id, if (extended) "ext 29-bit" else "std 11-bit")
        is I2c -> "I2C address 0x%02X".format(address)
        is Bytes -> {
            val bytes = pattern.joinToString(" ") { "0x%02X".format(it) }
            val lineName = when {
                protocol == Protocol.SPI -> if (line == Line.RX_OR_MOSI) "MOSI" else "MISO"
                iface == UartInterface.RS485 -> "RS-485"
                else -> if (line == Line.RX_OR_MOSI) "RX" else "TX"
            }
            "$bytes on $lineName"
        }
        is Dio -> {
            val on = edges.filterValues { it != DioEdge.OFF }
            if (on.isEmpty()) "No DIO edge selected"
            else on.entries.sortedBy { it.key }.joinToString(", ") { "${DioSettings.channelName(it.key)} ${it.value.label}" }
        }
    }
}

enum class DioEdge(val label: String) { OFF("off"), RISING("rising"), FALLING("falling"), EITHER("either") }

/** `TRIG` / `TRIG_LEN` register values for SET_TRIGGER. */
data class TriggerRegs(val trigLen: Int, val trigValue: Long)

object TriggerEncoder {
    const val TRIG_LEN_LINE_BIT = 0x10
    const val CAN_IDE_BIT = 1L shl 31
    const val CAN_STD_MAX = 0x7FFL
    const val CAN_EXT_MAX = 0x1FFF_FFFFL
    const val I2C_ADDR_MAX = 0x7F
    const val MAX_PATTERN = 4

    /** Null when valid; otherwise a one-line message for the user. */
    fun validate(protocol: Protocol, t: TriggerConfig): String? = when (t) {
        TriggerConfig.None -> null
        is TriggerConfig.Can -> when {
            protocol != Protocol.CAN -> "A CAN ID trigger needs CAN"
            t.id < 0 -> "CAN ID must be positive"
            !t.extended && t.id > CAN_STD_MAX -> "Standard CAN IDs are 0x000–0x7FF (use extended for larger IDs)"
            t.extended && t.id > CAN_EXT_MAX -> "Extended CAN IDs are 0x00000000–0x1FFFFFFF"
            else -> null
        }
        is TriggerConfig.I2c -> when {
            protocol != Protocol.I2C -> "An address trigger needs I2C"
            t.address !in 0..I2C_ADDR_MAX -> "I2C address must be 0x00–0x7F (7-bit, no R/W bit)"
            else -> null
        }
        is TriggerConfig.Bytes -> when {
            protocol != Protocol.SPI && protocol != Protocol.UART -> "A byte trigger needs SPI or UART"
            t.pattern.isEmpty() -> "Enter 1 to 4 bytes"
            t.pattern.size > MAX_PATTERN -> "At most 4 bytes"
            t.pattern.any { it !in 0..0xFF } -> "Each byte must be 00–FF"
            else -> null
        }
        is TriggerConfig.Dio -> if (protocol != Protocol.DIO) "An edge trigger needs Digital IO"
            else if (t.edges.keys.any { it == DioSettings.UNAVAILABLE_BIT || it !in 0..7 }) "IDC2 is unavailable" else null
    }

    /**
     * Registers for the FPGA (record mode). Returns null for DIO (app-side only) or an invalid
     * trigger. [uartInterface] matters only for UART: RS-485 forces the line bit to 0.
     *
     *   CAN   TRIG = id | IDE<<31, TRIG_LEN = 1
     *   I2C   TRIG = address (bits 6:0), TRIG_LEN = 1
     *   SPI   TRIG = bytes, first wire byte in bits 7:0; TRIG_LEN = n | LINE<<4 (0 MOSI, 1 MISO)
     *   UART  same as SPI; LINE 0 RX, 1 TX
     *   None  TRIG = 0, TRIG_LEN = 0 (record now)
     */
    fun encode(protocol: Protocol, t: TriggerConfig, uartInterface: UartInterface? = null): TriggerRegs? {
        if (protocol == Protocol.DIO) return null
        if (validate(protocol, t) != null) return null
        return when (t) {
            TriggerConfig.None -> TriggerRegs(0, 0)
            is TriggerConfig.Can -> TriggerRegs(1, t.id or (if (t.extended) CAN_IDE_BIT else 0L))
            is TriggerConfig.I2c -> TriggerRegs(1, (t.address and I2C_ADDR_MAX).toLong())
            is TriggerConfig.Bytes -> {
                var v = 0L
                t.pattern.forEachIndexed { i, b -> v = v or ((b.toLong() and 0xFF) shl (8 * i)) }
                val line = if (protocol == Protocol.UART && uartInterface == UartInterface.RS485) 0 else t.line.code
                TriggerRegs(t.pattern.size or (line shl 4), v)
            }
            is TriggerConfig.Dio -> null
        }
    }

    // ---- Parsing helpers for the trigger text fields ----

    /** "AA 55", "aa55", "0xAA,0x55" → [0xAA, 0x55]. Null if not whole hex bytes. */
    fun parseHexBytes(text: String): List<Int>? {
        val cleaned = text.replace("0x", "", ignoreCase = true).replace(Regex("[\\s,:]"), "")
        if (cleaned.isEmpty() || cleaned.length % 2 != 0) return null
        if (!cleaned.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        return cleaned.chunked(2).map { it.toInt(16) }
    }

    /** "123", "0x1ABCDE" → value. Null if not hex. */
    fun parseHex(text: String): Long? {
        val cleaned = text.trim().removePrefix("0x").removePrefix("0X")
        if (cleaned.isEmpty() || cleaned.length > 8) return null
        return cleaned.toLongOrNull(16)
    }
}

/**
 * App-side trigger for stream mode. Feed every decoded record of the selected protocol in order;
 * [offer] returns true for the record that completes a match. Stateful for byte patterns (rolling
 * window across records, every byte on the chosen line in wire order, like the FPGA comparator).
 */
class AppTriggerMatcher(
    private val protocol: Protocol,
    private val trigger: TriggerConfig,
    private val uartInterface: UartInterface? = null
) {
    private val window = ArrayDeque<Int>()

    fun reset() = window.clear()

    fun offer(record: ProtocolData): Boolean = when (trigger) {
        TriggerConfig.None -> false
        is TriggerConfig.Can -> record is ProtocolData.CAN && protocol == Protocol.CAN &&
            record.id.toLong() == trigger.id && record.extended == trigger.extended
        is TriggerConfig.I2c -> record is ProtocolData.I2C && protocol == Protocol.I2C && record.address == trigger.address
        is TriggerConfig.Bytes -> when {
            protocol == Protocol.SPI && record is ProtocolData.SPI ->
                feed(if (trigger.line == Line.RX_OR_MOSI) record.mosi else record.miso, trigger.pattern)
            protocol == Protocol.UART && record is ProtocolData.UART -> {
                val lineOk = uartInterface == UartInterface.RS485 || record.line == trigger.line.code
                if (lineOk) feed(record.data, trigger.pattern) else false
            }
            else -> false
        }
        is TriggerConfig.Dio -> record is ProtocolData.Dio && protocol == Protocol.DIO && dioMatch(record, trigger)
    }

    private fun feed(bytes: ByteArray, pattern: List<Int>): Boolean {
        var hit = false
        for (b in bytes) {
            window.addLast(b.toInt() and 0xFF)
            while (window.size > pattern.size) window.removeFirst()
            if (window.size == pattern.size && window.toList() == pattern) hit = true
        }
        return hit
    }

    private fun dioMatch(r: ProtocolData.Dio, t: TriggerConfig.Dio): Boolean {
        if (r.edgeMask == 0) return false // starting snapshot: levels only, no edge
        return t.edges.any { (bit, edge) ->
            if (edge == DioEdge.OFF || bit == DioSettings.UNAVAILABLE_BIT) return@any false
            if ((r.edgeMask shr bit) and 1 == 0) return@any false
            val high = (r.levels shr bit) and 1 == 1
            when (edge) {
                DioEdge.RISING -> high
                DioEdge.FALLING -> !high
                DioEdge.EITHER -> true
                DioEdge.OFF -> false
            }
        }
    }
}
