package com.example.myapplication3.data.ble

/**
 * Wire format of the SignalBench BLE control channel, protocol v1 (docs/BLE_CONTROL_PROTOCOL.md).
 *
 * Command (phone writes to characteristic 0x0012):
 *   0    opcode
 *   1    request_id, 1..255 chosen by the phone and echoed in the reply (0 is reserved)
 *   2..  arguments, fixed length per opcode
 * Reply (board notifies on characteristic 0x0013):
 *   0    opcode | 0x80
 *   1    request_id (0 for a legacy one-byte picker write)
 *   2    status
 *   3..  reply data, only when status = OK, fixed length per opcode
 *
 * Multi-byte values are little-endian.
 *
 * Pure Kotlin (no Android imports) so it can be unit-tested on the JVM. BenchController is the
 * friendly API on top of this; UI code should not normally need to call the encoders directly.
 */
object BenchControlProtocol {
    const val PROTOCOL_VERSION = 1

    // Opcodes
    const val OP_GET_INFO = 0x01
    const val OP_SET_MODE = 0x02
    const val OP_STREAM_ENABLE = 0x03
    const val OP_SET_BAUD = 0x04
    const val OP_GET_BAUD = 0x05
    const val OP_GET_STATUS = 0x06
    const val OP_POWER_OFF = 0x07
    const val OP_SET_SPI_CFG = 0x08     // protocol v3 (docs/PROTOCOL_V3_CONTRACT.md section 5)

    const val REPLY_FLAG = 0x80
    const val POWER_OFF_CONFIRM = 0xA5
    const val MAX_WRITE_LEN = 20

    // Transport numbers for SET_MODE (same values as the data stream's 0x01 TLV)
    const val TRANSPORT_I2C = 0x00
    const val TRANSPORT_SPI = 0x01
    const val TRANSPORT_DIO = 0x02
    const val TRANSPORT_CAN = 0x03
    const val TRANSPORT_UART = 0x04
    const val TRANSPORT_ALL = 0xFF

    // GET_INFO capability bits
    const val CAP_SET_MODE = 0x01
    const val CAP_STREAM_ENABLE = 0x02
    const val CAP_SET_BAUD = 0x04
    const val CAP_POWER_OFF = 0x08
    const val CAP_GET_STATUS = 0x10
    const val CAP_GET_BAUD = 0x20
    const val CAP_SET_SPI_CFG = 0x40

    // SET_SPI_CFG cfg bits (same as the FPGA config block spi_cfg, contract section 3)
    const val SPI_CFG_CPHA = 0x01
    const val SPI_CFG_CPOL = 0x02
    const val SPI_CFG_LSB_FIRST = 0x04
    const val SPI_CFG_MASK = 0x07

    const val PROBE_MODE_UNCONFIRMED = 0xFF

    // Reply data lengths when status = OK
    const val INFO_LEN = 8
    const val STATUS_LEN = 11           // v1/v2 firmware
    const val STATUS_LEN_V3 = 13        // v3: + cfg_gen, probe_mode_confirmed
    const val BAUD_LEN = 4
    const val POWER_OFF_LEN = 1

    /** Reply status byte, with a message that can be shown to the user as-is. */
    enum class Status(val code: Int, val message: String) {
        OK(0x00, "Done"),
        UNKNOWN_COMMAND(0x01, "This board's firmware doesn't know that command (firmware update needed)"),
        BAD_LENGTH(0x02, "The board rejected the command as malformed (app bug)"),
        BAD_ARGUMENT(0x03, "The board rejected that value as out of range"),
        NOT_SUPPORTED(0x04, "This board's firmware can't do that yet"),
        BUSY(0x05, "The board is busy (for example, already powering off)"),
        FAILED(0x06, "The board tried but failed (internal error)"),
        UNRECOGNIZED(-1, "The board sent a status this app doesn't recognise");

        companion object {
            fun fromCode(code: Int): Status = values().firstOrNull { it.code == code } ?: UNRECOGNIZED
        }
    }

    /** One reply notification, split into its fields. [data] is empty unless status is OK. */
    data class Reply(
        val opcode: Int,        // with the 0x80 flag removed
        val requestId: Int,
        val statusCode: Int,
        val data: ByteArray
    ) {
        val status: Status get() = Status.fromCode(statusCode)

        override fun equals(other: Any?): Boolean =
            other is Reply && opcode == other.opcode && requestId == other.requestId &&
                statusCode == other.statusCode && data.contentEquals(other.data)
        override fun hashCode(): Int = ((opcode * 31 + requestId) * 31 + statusCode) * 31 + data.contentHashCode()
    }

    /** GET_INFO reply data. */
    data class DeviceInfo(
        val protocolVersion: Int,
        val payloadMode: Int,       // 0 = raw/simulated build, 1 = sniffer-records build
        val capabilities: Int,      // CAP_* bits
        val mode: Int,              // current SET_MODE value, 0xFF = all
        val streamEnabled: Boolean,
        val uartChannels: Int,      // 4 in the sniffer build, 0 otherwise
        val firmwareBuildId: Int    // 0 if unknown
    ) {
        val isSnifferBuild: Boolean get() = payloadMode == 1
        val canSetMode: Boolean get() = capabilities and CAP_SET_MODE != 0
        val canPauseStream: Boolean get() = capabilities and CAP_STREAM_ENABLE != 0
        val canSetBaud: Boolean get() = capabilities and CAP_SET_BAUD != 0
        val canPowerOff: Boolean get() = capabilities and CAP_POWER_OFF != 0
        val canGetStatus: Boolean get() = capabilities and CAP_GET_STATUS != 0
        val canGetBaud: Boolean get() = capabilities and CAP_GET_BAUD != 0
        val canSetSpiCfg: Boolean get() = capabilities and CAP_SET_SPI_CFG != 0
    }

    /** GET_STATUS reply data. Null fields mean the board reported "unknown". */
    data class BoardStatus(
        val batteryPercent: Int?,   // 0..100
        val batteryMv: Int?,
        val currentMa: Int?,        // + = charging
        val looksOff: Boolean,      // power_state 1: LEDs dark / charge display, data stopped
        val usbPresent: Boolean,
        val charging: Boolean,
        val chargeFull: Boolean,
        val fpgaErrors: Int,        // same bitmask as the data-packet prefix
        val mcuErrors: Int,
        // v3 firmware only (13-byte reply); null from 11-byte (older) firmware.
        val cfgGen: Int? = null,               // last FPGA config generation
        val probeModeConfirmed: Int? = null    // probe mode echoed by the FPGA; null also when FF (not confirmed)
    ) {
        /** True when the reply came from v3 firmware but the FPGA has not confirmed the probe mode yet. */
        val probeModeUnconfirmed: Boolean get() = cfgGen != null && probeModeConfirmed == null
    }

    /** POWER_OFF reply data. */
    enum class PowerOffOutcome(val code: Int, val message: String) {
        TURNING_OFF(0, "Board is turning off"),
        USB_KEEPS_ON(1, "USB is keeping the board powered; it will look off (LEDs dark, data keeps flowing)"),
        ALREADY_OFF(2, "Board already looks off");

        companion object {
            fun fromCode(code: Int): PowerOffOutcome? = values().firstOrNull { it.code == code }
        }
    }

    // ---- Encoders ----

    fun encodeGetInfo(requestId: Int): ByteArray = command(OP_GET_INFO, requestId)

    /** [transport] is TRANSPORT_I2C..TRANSPORT_UART or TRANSPORT_ALL. */
    fun encodeSetMode(requestId: Int, transport: Int): ByteArray {
        require(transport in TRANSPORT_I2C..TRANSPORT_UART || transport == TRANSPORT_ALL) { "transport $transport" }
        return command(OP_SET_MODE, requestId, transport)
    }

    fun encodeStreamEnable(requestId: Int, enable: Boolean): ByteArray =
        command(OP_STREAM_ENABLE, requestId, if (enable) 1 else 0)

    /** Range checks are left to the board (it answers BAD_ARGUMENT); only byte-size limits here. */
    fun encodeSetBaud(requestId: Int, channel: Int, baud: Long): ByteArray {
        require(channel in 0..0xFF) { "channel $channel" }
        require(baud in 0..0xFFFFFFFFL) { "baud $baud" }
        return command(
            OP_SET_BAUD, requestId, channel,
            (baud and 0xFF).toInt(), ((baud shr 8) and 0xFF).toInt(),
            ((baud shr 16) and 0xFF).toInt(), ((baud shr 24) and 0xFF).toInt()
        )
    }

    fun encodeGetBaud(requestId: Int, channel: Int): ByteArray {
        require(channel in 0..0xFF) { "channel $channel" }
        return command(OP_GET_BAUD, requestId, channel)
    }

    fun encodeGetStatus(requestId: Int): ByteArray = command(OP_GET_STATUS, requestId)

    fun encodePowerOff(requestId: Int): ByteArray = command(OP_POWER_OFF, requestId, POWER_OFF_CONFIRM)

    /** [cfg] = SPI_CFG_* bits (CPHA, CPOL, LSB-first); other bits must be 0. */
    fun encodeSetSpiCfg(requestId: Int, cfg: Int): ByteArray {
        require(cfg and SPI_CFG_MASK.inv() == 0) { "spi cfg 0x${cfg.toString(16)}" }
        return command(OP_SET_SPI_CFG, requestId, cfg)
    }

    private fun command(opcode: Int, requestId: Int, vararg args: Int): ByteArray {
        require(requestId in 1..255) { "request_id must be 1..255 (0 is reserved), got $requestId" }
        val out = ByteArray(2 + args.size)
        out[0] = opcode.toByte()
        out[1] = requestId.toByte()
        args.forEachIndexed { i, a -> out[2 + i] = a.toByte() }
        return out
    }

    // ---- Decoders ----

    /**
     * Splits one reply notification. Returns null if it is shorter than 3 bytes or byte 0 lacks
     * the 0x80 reply flag. Data length is checked by the per-opcode decoders below.
     */
    fun parseReply(bytes: ByteArray): Reply? {
        if (bytes.size < 3) return null
        val op = u8(bytes, 0)
        if (op and REPLY_FLAG == 0) return null
        return Reply(op and 0x7F, u8(bytes, 1), u8(bytes, 2), bytes.copyOfRange(3, bytes.size))
    }

    /** Each returns null if the data is the wrong length (or the outcome code is unknown). */
    fun decodeDeviceInfo(data: ByteArray): DeviceInfo? {
        if (data.size != INFO_LEN) return null
        return DeviceInfo(
            protocolVersion = u8(data, 0),
            payloadMode = u8(data, 1),
            capabilities = u8(data, 2),
            mode = u8(data, 3),
            streamEnabled = u8(data, 4) != 0,
            uartChannels = u8(data, 5),
            firmwareBuildId = u16le(data, 6)
        )
    }

    fun decodeBoardStatus(data: ByteArray): BoardStatus? {
        if (data.size != STATUS_LEN && data.size != STATUS_LEN_V3) return null
        val pct = u8(data, 0)
        val mv = u16le(data, 1)
        val ma = u16le(data, 3)
        return BoardStatus(
            batteryPercent = if (pct == 0xFF) null else pct,
            batteryMv = if (mv == 0xFFFF) null else mv,
            currentMa = if (ma == 0x7FFF) null else ma.toShort().toInt(),
            looksOff = u8(data, 5) == 1,
            usbPresent = u8(data, 6) != 0,
            charging = u8(data, 7) != 0,
            chargeFull = u8(data, 8) != 0,
            fpgaErrors = u8(data, 9),
            mcuErrors = u8(data, 10),
            cfgGen = if (data.size == STATUS_LEN_V3) u8(data, 11) else null,
            probeModeConfirmed = if (data.size == STATUS_LEN_V3) u8(data, 12).takeIf { it != PROBE_MODE_UNCONFIRMED } else null
        )
    }

    fun decodeBaud(data: ByteArray): Long? = if (data.size != BAUD_LEN) null else u32le(data, 0)

    fun decodePowerOff(data: ByteArray): PowerOffOutcome? =
        if (data.size != POWER_OFF_LEN) null else PowerOffOutcome.fromCode(u8(data, 0))

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun u16le(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun u32le(b: ByteArray, i: Int): Long =
        (u8(b, i).toLong()) or (u8(b, i + 1).toLong() shl 8) or
            (u8(b, i + 2).toLong() shl 16) or (u8(b, i + 3).toLong() shl 24)
}
