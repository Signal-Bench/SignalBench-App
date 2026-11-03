package com.example.myapplication3.v5

/**
 * V5 protocol and line settings (notes/V5_MCU_APP_SPEC.md A2, M3; V5_FPGA_SPEC.md §5).
 *
 * Pure Kotlin (no Android imports) so it can be unit-tested on the JVM.
 *
 * Register addresses and value encodings follow the FPGA register map (§5); the app sends them
 * through SET_SETTING (op 08, setting id = register address) and SET_BAUD (op 04).
 */
enum class Protocol(val code: Int, val label: String) {
    I2C(0x00, "I2C"),
    SPI(0x01, "SPI"),
    DIO(0x02, "Digital IO"),
    CAN(0x03, "CAN"),
    UART(0x04, "UART");

    companion object {
        fun fromCode(code: Int): Protocol? = entries.firstOrNull { it.code == code }
        fun fromLabel(label: String): Protocol? = entries.firstOrNull { it.label == label }
    }
}

/** FPGA register addresses (V5_FPGA_SPEC §5). Used as SET_SETTING / GET_SETTING ids. */
object Reg {
    const val ID = 0x00
    const val VERSION = 0x01
    const val CTRL = 0x02
    const val STATUS = 0x03
    const val PROTO_SEL = 0x04
    const val ERR_CNT = 0x05
    const val REC_BYTES = 0x06
    const val UART_BAUD = 0x10
    const val UART_FORMAT = 0x11
    const val UART_SRC = 0x14
    const val CAN_BRP = 0x20
    const val SPI_MODE = 0x30
    const val SPI_RATE = 0x34
    const val I2C_RATE = 0x40
    const val TRIG = 0x50
    const val TRIG_LEN = 0x51
}

/** UART interface (`UART_SRC`): 0 RS-232, 1 RS-485, 2 TTL. RS-485 has one line; the others two (RX + TX). */
enum class UartInterface(val code: Int, val label: String, val minBaud: Int, val maxBaud: Int, val lines: Int) {
    RS232(0, "RS-232", 300, 250_000, 2),     // MAX3232E limit
    RS485(1, "RS-485", 300, 1_500_000, 1),   // FPGA limit at 24 MHz
    TTL(2, "TTL", 300, 1_500_000, 2);        // FPGA limit

    val hasLinePicker: Boolean get() = lines == 2

    fun baudAllowed(baud: Int): Boolean = baud in minBaud..maxBaud

    companion object {
        fun fromCode(code: Int): UartInterface? = entries.firstOrNull { it.code == code }
    }
}

/** Parity codes as in `UART_FORMAT` bits 6:4. */
enum class UartParity(val code: Int, val letter: Char, val bits: Int) {
    NONE(0, 'N', 0), EVEN(1, 'E', 1), ODD(2, 'O', 1), MARK(3, 'M', 1), SPACE(4, 'S', 1);

    companion object {
        fun fromCode(code: Int): UartParity? = entries.firstOrNull { it.code == code }
    }
}

/** UART or RS-485 line a record came from / a trigger watches (`TRIG_LEN` bit 4, UART TLV `52`). */
enum class Line(val code: Int) { RX_OR_MOSI(0), TX_OR_MISO(1) }

sealed class ProtocolSettings {
    abstract val protocol: Protocol
}

data class UartSettings(
    val iface: UartInterface = UartInterface.RS232,
    val baud: Int = 115_200,
    val dataBits: Int = 8,
    val parity: UartParity = UartParity.NONE,
    val stopBits: Int = 1
) : ProtocolSettings() {
    override val protocol get() = Protocol.UART

    /** 1 start + data + parity + stop. 8N1 = 10. */
    val frameBits: Int get() = 1 + dataBits + parity.bits + stopBits

    /** e.g. "8N1", "7E2". */
    val formatName: String get() = "$dataBits${parity.letter}$stopBits"

    /** `UART_FORMAT` register value: bits 3:0 data bits, 6:4 parity, bit 7 two stop bits. */
    val formatRegister: Int get() = (dataBits and 0x0F) or ((parity.code and 0x07) shl 4) or (if (stopBits == 2) 0x80 else 0)

    /** Null when valid; otherwise a one-line message for the user. */
    fun validate(): String? = when {
        dataBits !in 5..9 -> "Data bits must be 5 to 9"
        stopBits !in 1..2 -> "Stop bits must be 1 or 2"
        !iface.baudAllowed(baud) -> "${iface.label} baud must be ${iface.minBaud}–${"%,d".format(iface.maxBaud)}"
        else -> null
    }

    companion object {
        val DATA_BITS = 5..9
        val COMMON_BAUDS = listOf(9_600, 19_200, 38_400, 57_600, 115_200, 230_400, 250_000, 460_800, 921_600, 1_000_000, 1_500_000)

        fun decodeFormat(value: Int): Triple<Int, UartParity?, Int> =
            Triple(value and 0x0F, UartParity.fromCode((value shr 4) and 0x07), if (value and 0x80 != 0) 2 else 1)
    }
}

/** Classic CAN bit rate. Sample point fixed at 75 % (not a setting). */
data class CanSettings(val bitrate: Int = 500_000) : ProtocolSettings() {
    override val protocol get() = Protocol.CAN

    /** `CAN_BRP` at 24 MHz, 12 tq/bit: tq = (BRP+1) clocks. Null for an unsupported rate. */
    val brp: Int? get() = brpFor(bitrate)

    fun validate(): String? = if (brp == null) "Bit rate must be one of ${BITRATES.joinToString { "${it / 1000}k" }}" else null

    companion object {
        val BITRATES = listOf(125_000, 250_000, 500_000, 1_000_000)
        const val SAMPLE_POINT_PERCENT = 75
        const val CORE_HZ = 24_000_000
        const val TQ_PER_BIT = 12

        fun brpFor(bitrate: Int): Int? {
            if (bitrate !in BITRATES) return null
            return CORE_HZ / (TQ_PER_BIT * bitrate) - 1 // 1M -> 1, 500k -> 3, 250k -> 7, 125k -> 15
        }

        fun bitrateForBrp(brp: Int): Int? = BITRATES.firstOrNull { brpFor(it) == brp }
    }
}

/** SPI mode, bit order, CS level and the bus clock the user knows (for the cutoff and RATE_ERR). */
data class SpiSettings(
    val mode: Int = 0,               // 0..3 = CPOL<<1 | CPHA
    val lsbFirst: Boolean = false,
    val csActiveHigh: Boolean = false,
    val clockHz: Int = 1_000_000
) : ProtocolSettings() {
    override val protocol get() = Protocol.SPI
    val cpol: Boolean get() = mode and 0x02 != 0
    val cpha: Boolean get() = mode and 0x01 != 0

    /** `SPI_MODE` register: bit 0 CPOL, bit 1 CPHA, bit 2 LSB first, bit 3 CS active high. */
    val modeRegister: Int get() =
        (if (cpol) 0x01 else 0) or (if (cpha) 0x02 else 0) or (if (lsbFirst) 0x04 else 0) or (if (csActiveHigh) 0x08 else 0)

    fun validate(): String? = when {
        mode !in 0..3 -> "SPI mode must be 0 to 3"
        clockHz <= 0 -> "Enter the bus clock (Hz)"
        else -> null
    }

    companion object {
        val COMMON_CLOCKS = listOf(100_000, 250_000, 500_000, 1_000_000, 2_000_000, 4_000_000, 8_000_000)
    }
}

/** I2C: only the bus clock the user knows (for the cutoff and RATE_ERR); no line settings. */
data class I2cSettings(val clockHz: Int = 100_000) : ProtocolSettings() {
    override val protocol get() = Protocol.I2C
    fun validate(): String? = if (clockHz <= 0) "Enter the bus clock (Hz)" else null

    companion object {
        val COMMON_CLOCKS = listOf(100_000, 400_000, 1_000_000, 3_400_000)
    }
}

/** DIO: nothing settable (pins fixed, glitch filter preset). 7 channels; IDC2 unavailable. */
object DioSettings : ProtocolSettings() {
    override val protocol get() = Protocol.DIO

    /** Bit n of the levels/edge byte = IDC(n+1). Bit 1 (IDC2) is always 0: the PLL takes that pin. */
    const val UNAVAILABLE_BIT = 1
    val CHANNEL_BITS = listOf(0, 2, 3, 4, 5, 6, 7)
    fun channelName(bit: Int) = "IDC${bit + 1}"
}

/**
 * The register writes one settings object needs, in order: (register, value). UART baud is
 * included as `UART_BAUD` here; the controller sends it with SET_BAUD (op 04) instead.
 */
fun ProtocolSettings.registerWrites(): List<Pair<Int, Long>> = when (this) {
    is UartSettings -> listOf(
        Reg.UART_SRC to iface.code.toLong(),
        Reg.UART_FORMAT to formatRegister.toLong(),
        Reg.UART_BAUD to baud.toLong()
    )
    is CanSettings -> listOfNotNull(brp?.let { Reg.CAN_BRP to it.toLong() })
    is SpiSettings -> listOf(Reg.SPI_MODE to modeRegister.toLong(), Reg.SPI_RATE to clockHz.toLong())
    is I2cSettings -> listOf(Reg.I2C_RATE to clockHz.toLong())
    DioSettings -> emptyList()
}

/** Current settings of every protocol; the app keeps one of these. */
data class AllSettings(
    val uart: UartSettings = UartSettings(),
    val can: CanSettings = CanSettings(),
    val spi: SpiSettings = SpiSettings(),
    val i2c: I2cSettings = I2cSettings()
) {
    fun forProtocol(p: Protocol): ProtocolSettings = when (p) {
        Protocol.UART -> uart
        Protocol.CAN -> can
        Protocol.SPI -> spi
        Protocol.I2C -> i2c
        Protocol.DIO -> DioSettings
    }

    fun with(s: ProtocolSettings): AllSettings = when (s) {
        is UartSettings -> copy(uart = s)
        is CanSettings -> copy(can = s)
        is SpiSettings -> copy(spi = s)
        is I2cSettings -> copy(i2c = s)
        DioSettings -> this
    }
}
