package com.example.myapplication3.data.ble

/**
 * Wire format of the SignalBench BLE control channel (docs/BLE_CONTROL_PROTOCOL.md).
 * V5 (MCU byte-level decisions): protocol version byte 2, capability bit 0x40 = ops 08–0E.
 * A version-1 info reply is still 8 bytes and still decodes.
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
    const val PROTOCOL_VERSION = 2

    // Opcodes
    const val OP_GET_INFO = 0x01
    const val OP_SET_MODE = 0x02
    const val OP_STREAM_ENABLE = 0x03
    const val OP_SET_BAUD = 0x04
    const val OP_GET_BAUD = 0x05
    const val OP_GET_STATUS = 0x06
    const val OP_POWER_OFF = 0x07
    // V5 (V5_MCU_APP_SPEC.md M4)
    const val OP_SET_SETTING = 0x08
    const val OP_GET_SETTING = 0x09
    const val OP_SET_TRIGGER = 0x0A
    const val OP_ARM_RECORD = 0x0B
    const val OP_STOP = 0x0C
    const val OP_GET_CAPTURE_STATUS = 0x0D
    const val OP_DOWNLOAD = 0x0E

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
    const val CAP_V5_CAPTURE = 0x40 // ops 08–0E: settings, trigger, record, capture status, download

    // Reply data lengths when status = OK
    const val INFO_LEN = 8
    const val STATUS_LEN = 11
    const val BAUD_LEN = 4
    const val POWER_OFF_LEN = 1
    const val SETTING_LEN = 4
    const val CAPTURE_STATUS_LEN = 8

    // Capture states (FPGA STATUS bits 2:0)
    const val STATE_IDLE = 0
    const val STATE_STREAMING = 1
    const val STATE_ARMED = 2
    const val STATE_RECORDING = 3
    const val STATE_DONE = 4
    const val STATE_DOWNLOADING = 5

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
        val uartChannels: Int,      // V5: 2 (RX and TX); 0 when the build has no UART
        val firmwareBuildId: Int    // 0 if unknown
    ) {
        val isSnifferBuild: Boolean get() = payloadMode == 1
        val canSetMode: Boolean get() = capabilities and CAP_SET_MODE != 0
        val canPauseStream: Boolean get() = capabilities and CAP_STREAM_ENABLE != 0
        val canSetBaud: Boolean get() = capabilities and CAP_SET_BAUD != 0
        val canPowerOff: Boolean get() = capabilities and CAP_POWER_OFF != 0
        val canGetStatus: Boolean get() = capabilities and CAP_GET_STATUS != 0
        val canGetBaud: Boolean get() = capabilities and CAP_GET_BAUD != 0
        val canV5Capture: Boolean get() = capabilities and CAP_V5_CAPTURE != 0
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
        val mcuErrors: Int
    )

    /**
     * GET_CAPTURE_STATUS (0D) reply: STATUS LE32 · REC_BYTES LE32 · ERR_CNT LE32 (12 bytes).
     * An 8-byte reply (no ERR_CNT) is still accepted; [errCount] is then 0.
     * STATUS: bits 2:0 state · bit 3 RESTARTED · bit 4 RATE_ERR · bit 5 FRAME_ERR · bit 6 DROPPED ·
     * bit 7 BUS_STUCK · bits 15:8 active protocol.
     */
    data class CaptureStatus(val status: Long, val recBytes: Long, val errCount: Long = 0) {
        val state: Int get() = (status and 0x07).toInt()
        val restarted: Boolean get() = status and 0x08 != 0L
        val rateError: Boolean get() = status and 0x10 != 0L
        val frameError: Boolean get() = status and 0x20 != 0L
        val dropped: Boolean get() = status and 0x40 != 0L
        val busStuck: Boolean get() = status and 0x80 != 0L
        val protocol: Int get() = ((status shr 8) and 0xFF).toInt()
        val stateName: String get() = stateName(state)
    }

    fun stateName(state: Int): String = when (state) {
        STATE_IDLE -> "idle"
        STATE_STREAMING -> "streaming"
        STATE_ARMED -> "armed"
        STATE_RECORDING -> "recording"
        STATE_DONE -> "done"
        STATE_DOWNLOADING -> "downloading"
        else -> "state $state"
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

    // ---- V5 encoders (M4). Fixed argument lengths; multi-byte values little-endian. ----

    /** 08 SET_SETTING: [setting id = FPGA register address][value LE32]. */
    fun encodeSetSetting(requestId: Int, settingId: Int, value: Long): ByteArray {
        require(settingId in 0..0xFF) { "setting id $settingId" }
        require(value in 0..0xFFFFFFFFL) { "value $value" }
        return command(OP_SET_SETTING, requestId, settingId, *le32(value))
    }

    /** 09 GET_SETTING: [setting id]; reply data = value LE32. */
    fun encodeGetSetting(requestId: Int, settingId: Int): ByteArray {
        require(settingId in 0..0xFF) { "setting id $settingId" }
        return command(OP_GET_SETTING, requestId, settingId)
    }

    /**
     * 0A SET_TRIGGER: [TRIG_LEN][0–4 TRIG bytes, first wire byte = lowest].
     * The MCU accepts any of those lengths. This sends the full LE32 (high bytes 0) so a CAN IDE
     * in bit 31 is always on the wire; unused high bytes do not change the value.
     */
    fun encodeSetTrigger(requestId: Int, trigLen: Int, trigValue: Long): ByteArray {
        require(trigLen in 0..0xFF) { "trig_len $trigLen" }
        require(trigValue in 0..0xFFFFFFFFL) { "trig $trigValue" }
        return command(OP_SET_TRIGGER, requestId, trigLen, *le32(trigValue))
    }

    fun encodeArmRecord(requestId: Int): ByteArray = command(OP_ARM_RECORD, requestId)
    fun encodeStop(requestId: Int): ByteArray = command(OP_STOP, requestId)
    fun encodeGetCaptureStatus(requestId: Int): ByteArray = command(OP_GET_CAPTURE_STATUS, requestId)
    fun encodeDownload(requestId: Int): ByteArray = command(OP_DOWNLOAD, requestId)

    private fun le32(v: Long): IntArray =
        intArrayOf((v and 0xFF).toInt(), ((v shr 8) and 0xFF).toInt(), ((v shr 16) and 0xFF).toInt(), ((v shr 24) and 0xFF).toInt())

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
        if (data.size != STATUS_LEN) return null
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
            mcuErrors = u8(data, 10)
        )
    }

    fun decodeBaud(data: ByteArray): Long? = if (data.size != BAUD_LEN) null else u32le(data, 0)

    fun decodeSetting(data: ByteArray): Long? = if (data.size != SETTING_LEN) null else u32le(data, 0)

    /** [STATUS LE32][REC_BYTES LE32][ERR_CNT LE32]. 8 bytes is accepted (ERR_CNT = 0); shorter is not. */
    fun decodeCaptureStatus(data: ByteArray): CaptureStatus? =
        if (data.size < CAPTURE_STATUS_LEN) null
        else CaptureStatus(u32le(data, 0), u32le(data, 4), if (data.size >= 12) u32le(data, 8) else 0)

    fun decodePowerOff(data: ByteArray): PowerOffOutcome? =
        if (data.size != POWER_OFF_LEN) null else PowerOffOutcome.fromCode(u8(data, 0))

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun u16le(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun u32le(b: ByteArray, i: Int): Long =
        (u8(b, i).toLong()) or (u8(b, i + 1).toLong() shl 8) or
            (u8(b, i + 2).toLong() shl 16) or (u8(b, i + 3).toLong() shl 24)
}
