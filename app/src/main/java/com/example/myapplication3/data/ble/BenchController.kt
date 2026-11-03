package com.example.myapplication3.data.ble

import com.example.myapplication3.data.ble.BenchControlProtocol.BoardStatus
import com.example.myapplication3.data.ble.BenchControlProtocol.DeviceInfo
import com.example.myapplication3.data.ble.BenchControlProtocol.PowerOffOutcome
import com.example.myapplication3.data.ble.BenchControlProtocol.Status
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Result of one board command. Every case has a [message] that can go straight into a snackbar.
 *
 *   is CommandResult.Ok      -> the board did it; [Ok.value] holds any reply data
 *   is CommandResult.Refused -> the board answered "no"; check [Refused.status]
 *                               (NOT_SUPPORTED means grey the control out)
 *   is CommandResult.NoReply -> nothing usable came back (not connected, old firmware, timeout)
 */
sealed class CommandResult<out T> {
    abstract val message: String

    data class Ok<out T>(val value: T, override val message: String) : CommandResult<T>()
    data class Refused(val status: Status) : CommandResult<Nothing>() {
        override val message: String get() = status.message
    }
    data class NoReply(override val message: String) : CommandResult<Nothing>()
}

/**
 * The API the UI/ViewModel calls to send commands to the board (docs/BLE_CONTROL_APP_GUIDE.md).
 *
 * Each call picks a request id (1..255, wraps, skips 0), writes the command, and waits up to
 * [timeoutMs] for the reply with the same opcode and id. Calls are serialized: a second call
 * waits until the first has its reply or timed out, as the protocol asks.
 *
 * Pure Kotlin + coroutines (no Android imports). BleManager is plugged in through [send] and
 * [replies], so tests use a fake.
 *
 * @param send writes one command to the Command characteristic; returns false if it could not
 *        be sent (not connected / characteristic missing)
 * @param replies raw notifications from the Reply characteristic
 * @param channelAvailable false when the connected board has no Reply characteristic (old firmware)
 */
class BenchController(
    private val send: (ByteArray) -> Boolean,
    private val replies: Flow<ByteArray>,
    private val channelAvailable: () -> Boolean = { true },
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS
) {
    private val mutex = Mutex()
    private var lastRequestId = 0

    /** Board firmware version, capability bits, current mode. Use the can* flags to hide controls. */
    suspend fun getInfo(): CommandResult<DeviceInfo> =
        request(BenchControlProtocol.OP_GET_INFO, { BenchControlProtocol.encodeGetInfo(it) }) { data ->
            BenchControlProtocol.decodeDeviceInfo(data)?.let { CommandResult.Ok(it, "Board info updated") }
        }

    /** Battery, charger and error state right now. */
    suspend fun getStatus(): CommandResult<BoardStatus> =
        request(BenchControlProtocol.OP_GET_STATUS, { BenchControlProtocol.encodeGetStatus(it) }) { data ->
            BenchControlProtocol.decodeBoardStatus(data)?.let { CommandResult.Ok(it, "Board status updated") }
        }

    /** [transport]: 0 I2C, 1 SPI, 2 DIO, 3 CAN, 4 UART, or 0xFF (BenchControlProtocol.TRANSPORT_ALL) for all. */
    suspend fun setMode(transport: Int): CommandResult<Unit> =
        request(BenchControlProtocol.OP_SET_MODE, { BenchControlProtocol.encodeSetMode(it, transport) }) { data ->
            if (data.isEmpty()) CommandResult.Ok(Unit, "Showing ${transportName(transport)}") else null
        }

    /** false pauses the data stream, true resumes it. */
    suspend fun setStreamEnabled(enabled: Boolean): CommandResult<Unit> =
        request(BenchControlProtocol.OP_STREAM_ENABLE, { BenchControlProtocol.encodeStreamEnable(it, enabled) }) { data ->
            if (data.isEmpty()) CommandResult.Ok(Unit, if (enabled) "Stream resumed" else "Stream paused") else null
        }

    /** UART sniffer [channel] 0..3, [baud] 300..1000000. Today's FPGA answers NOT_SUPPORTED. */
    suspend fun setBaud(channel: Int, baud: Long): CommandResult<Unit> =
        request(BenchControlProtocol.OP_SET_BAUD, { BenchControlProtocol.encodeSetBaud(it, channel, baud) }) { data ->
            if (data.isEmpty()) CommandResult.Ok(Unit, "UART $channel set to $baud baud") else null
        }

    suspend fun getBaud(channel: Int): CommandResult<Long> =
        request(BenchControlProtocol.OP_GET_BAUD, { BenchControlProtocol.encodeGetBaud(it, channel) }) { data ->
            BenchControlProtocol.decodeBaud(data)?.let { CommandResult.Ok(it, "UART $channel is $it baud") }
        }

    // ---- V5 (M4) ----

    /** 08: write one FPGA settings register (id = register address, see v5.Reg). */
    suspend fun setSetting(settingId: Int, value: Long): CommandResult<Unit> =
        request(BenchControlProtocol.OP_SET_SETTING, { BenchControlProtocol.encodeSetSetting(it, settingId, value) }) { data ->
            if (data.isEmpty()) CommandResult.Ok(Unit, "Setting 0x%02X = %d".format(settingId, value)) else null
        }

    suspend fun getSetting(settingId: Int): CommandResult<Long> =
        request(BenchControlProtocol.OP_GET_SETTING, { BenchControlProtocol.encodeGetSetting(it, settingId) }) { data ->
            BenchControlProtocol.decodeSetting(data)?.let { CommandResult.Ok(it, "Setting 0x%02X is %d".format(settingId, it)) }
        }

    suspend fun setTrigger(trigLen: Int, trigValue: Long): CommandResult<Unit> =
        request(BenchControlProtocol.OP_SET_TRIGGER, { BenchControlProtocol.encodeSetTrigger(it, trigLen, trigValue) }) { data ->
            if (data.isEmpty()) CommandResult.Ok(Unit, "Trigger set") else null
        }

    suspend fun armRecord(): CommandResult<Unit> =
        request(BenchControlProtocol.OP_ARM_RECORD, { BenchControlProtocol.encodeArmRecord(it) }) { data ->
            if (data.isEmpty()) CommandResult.Ok(Unit, "Armed: waiting for the trigger") else null
        }

    suspend fun stop(): CommandResult<Unit> =
        request(BenchControlProtocol.OP_STOP, { BenchControlProtocol.encodeStop(it) }) { data ->
            if (data.isEmpty()) CommandResult.Ok(Unit, "Stopped") else null
        }

    suspend fun getCaptureStatus(): CommandResult<BenchControlProtocol.CaptureStatus> =
        request(BenchControlProtocol.OP_GET_CAPTURE_STATUS, { BenchControlProtocol.encodeGetCaptureStatus(it) }) { data ->
            BenchControlProtocol.decodeCaptureStatus(data)?.let { CommandResult.Ok(it, "Capture ${it.stateName}") }
        }

    suspend fun download(): CommandResult<Unit> =
        request(BenchControlProtocol.OP_DOWNLOAD, { BenchControlProtocol.encodeDownload(it) }) { data ->
            if (data.isEmpty()) CommandResult.Ok(Unit, "Downloading the recording") else null
        }

    /**
     * Same as a short press of the power button. On battery the BLE link drops 1-2 s after an
     * Ok(TURNING_OFF); that disconnect is expected, not an error.
     */
    suspend fun powerOff(): CommandResult<PowerOffOutcome> =
        request(BenchControlProtocol.OP_POWER_OFF, { BenchControlProtocol.encodePowerOff(it) }) { data ->
            BenchControlProtocol.decodePowerOff(data)?.let { CommandResult.Ok(it, it.message) }
        }

    private suspend fun <T> request(
        opcode: Int,
        encode: (Int) -> ByteArray,
        decodeOk: (ByteArray) -> CommandResult.Ok<T>?
    ): CommandResult<T> = mutex.withLock {
        if (!channelAvailable()) {
            return@withLock CommandResult.NoReply("This board's firmware has no command channel (firmware update needed)")
        }
        val id = nextRequestId()
        val bytes = try {
            encode(id)
        } catch (e: IllegalArgumentException) {
            return@withLock CommandResult.NoReply("Invalid value: ${e.message}") // app passed an out-of-range argument
        }
        var sent = true
        val reply = coroutineScope {
            // Subscribe before writing so a fast reply cannot be missed.
            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                replies
                    .mapNotNull { BenchControlProtocol.parseReply(it) }
                    .first { it.opcode == opcode && it.requestId == id }
            }
            if (!send(bytes)) {
                sent = false
                pending.cancel()
                return@coroutineScope null
            }
            withTimeoutOrNull(timeoutMs) { pending.await() }.also { if (it == null) pending.cancel() }
        }
            ?: return@withLock CommandResult.NoReply(
                if (sent) "No answer from the board" else "Not connected to a board"
            )

        if (reply.status != Status.OK) return@withLock CommandResult.Refused(reply.status)
        decodeOk(reply.data) ?: CommandResult.NoReply("The board's answer was malformed")
    }

    /** 1..255, wrapping back to 1; 0 is reserved for legacy one-byte writes. */
    private fun nextRequestId(): Int {
        lastRequestId = if (lastRequestId >= 255) 1 else lastRequestId + 1
        return lastRequestId
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 2000L

        fun transportName(transport: Int): String = when (transport) {
            BenchControlProtocol.TRANSPORT_I2C -> "I2C"
            BenchControlProtocol.TRANSPORT_SPI -> "SPI"
            BenchControlProtocol.TRANSPORT_DIO -> "Digital IO"
            BenchControlProtocol.TRANSPORT_CAN -> "CAN"
            BenchControlProtocol.TRANSPORT_UART -> "UART"
            BenchControlProtocol.TRANSPORT_ALL -> "all transports"
            else -> "transport $transport"
        }
    }
}
