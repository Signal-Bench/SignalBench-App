package com.example.myapplication3.v5.sim

import com.example.myapplication3.data.ble.BenchControlProtocol
import com.example.myapplication3.data.ble.BenchControlProtocol.Status
import com.example.myapplication3.v5.Protocol
import com.example.myapplication3.v5.RecordFlow
import com.example.myapplication3.v5.Reg
import com.example.myapplication3.v5.UartInterface
import com.example.myapplication3.v5.V5PacketDecoder

/**
 * Debug-only simulated SignalBench board (the emulator has no BLE).
 *
 * Feeds the app the BLE data notifications of the selected protocol from replay vectors.
 * The debug build copies txt files from ~/Documents/capstone/v5-vectors/mcu into assets when that
 * folder has files (see `syncV5Vectors` in the app module). Protocols with no vector file
 * come from [SimPacketGenerator]. Answers every command (ops 01–0E) plausibly:
 * settings are stored, ARM goes armed → recording → done after a few seconds, DOWNLOAD replays the
 * "recording" (the first packets of the protocol's loop) and then goes idle.
 *
 * Pure stepping core, no threads or Android: [onCommand] returns the reply, [poll] returns the data
 * notifications due at a time. [SimulatedBoardLink] runs it on a coroutine.
 */
class SimulatedBoard(
    private val vectors: Map<Protocol, List<ByteArray>> = emptyMap(),
    private val generator: SimPacketGenerator = SimPacketGenerator(),
    private val armToRecordMs: Long = 2000,
    private val recordToDoneMs: Long = 2500,
    private val recordingPackets: Int = 24
) {
    var protocol: Protocol? = null
        private set
    var state: Int = BenchControlProtocol.STATE_IDLE
        private set
    var batteryPercent: Int = 87
    val settings = mutableMapOf<Int, Long>(
        Reg.UART_BAUD to 115_200, Reg.UART_FORMAT to 0x08, Reg.UART_SRC to 0,
        Reg.CAN_BRP to 3, Reg.SPI_MODE to 0, Reg.SPI_RATE to 0, Reg.I2C_RATE to 0,
        Reg.TRIG to 0, Reg.TRIG_LEN to 0
    )

    private var streamEnabled = false
    private var loopIndex = 0
    private var nextDataMs = 0L
    private var nextHeartbeatMs = 0L
    private var captureStartMs = 0L
    private var stateSinceMs = 0L
    private var recording: List<ByteArray> = emptyList()
    private var recBytes = 0L
    private var downloadIndex = 0
    private var lastNowMs = 0L

    /** True when this protocol plays recorded vectors (false = generated packets). */
    fun usesVectors(p: Protocol): Boolean = !vectors[p].isNullOrEmpty()

    /** Handles one command written to ...0012; returns the reply for ...0013 (null = no reply). */
    fun onCommand(cmd: ByteArray, nowMs: Long): ByteArray? {
        lastNowMs = nowMs
        if (cmd.size < 2) return null
        val op = cmd[0].toInt() and 0xFF
        val id = cmd[1].toInt() and 0xFF
        val args = cmd.copyOfRange(2, cmd.size)
        fun ok(vararg data: Int) = reply(op, id, Status.OK, data.map { it.toByte() }.toByteArray())
        fun okBytes(data: ByteArray) = reply(op, id, Status.OK, data)
        fun err(s: Status) = reply(op, id, s, ByteArray(0))
        fun need(n: Int) = args.size == n

        return when (op) {
            BenchControlProtocol.OP_GET_INFO -> if (need(0)) okBytes(byteArrayOf(
                BenchControlProtocol.PROTOCOL_VERSION.toByte(), 1,
                (BenchControlProtocol.CAP_SET_MODE or BenchControlProtocol.CAP_STREAM_ENABLE or
                    BenchControlProtocol.CAP_SET_BAUD or BenchControlProtocol.CAP_POWER_OFF or
                    BenchControlProtocol.CAP_GET_STATUS or BenchControlProtocol.CAP_GET_BAUD or
                    BenchControlProtocol.CAP_V5_CAPTURE).toByte(),
                (protocol?.code ?: 0xFF).toByte(), if (streamEnabled) 1 else 0, 2, 0x05, 0x00
            )) else err(Status.BAD_LENGTH)
            BenchControlProtocol.OP_SET_MODE -> {
                if (!need(1)) return err(Status.BAD_LENGTH)
                val p = Protocol.fromCode(args[0].toInt() and 0xFF) ?: return err(Status.BAD_ARGUMENT)
                if (p != protocol) { protocol = p; restart(nowMs) }
                ok()
            }
            BenchControlProtocol.OP_STREAM_ENABLE -> {
                if (!need(1)) return err(Status.BAD_LENGTH)
                streamEnabled = args[0].toInt() != 0
                if (streamEnabled) {
                    discardRecording()
                    state = BenchControlProtocol.STATE_STREAMING
                    captureStartMs = nowMs
                    nextDataMs = nowMs
                    if (protocol == Protocol.DIO) generator.resetDio()
                } else if (state == BenchControlProtocol.STATE_STREAMING) state = BenchControlProtocol.STATE_IDLE
                ok()
            }
            BenchControlProtocol.OP_SET_BAUD -> {
                if (!need(5)) return err(Status.BAD_LENGTH)
                val baud = le32(args, 1)
                val iface = UartInterface.fromCode(settings[Reg.UART_SRC]?.toInt() ?: 0) ?: UartInterface.RS232
                if (!iface.baudAllowed(baud.toInt())) return err(Status.BAD_ARGUMENT)
                writeSetting(Reg.UART_BAUD, baud, nowMs)
                ok()
            }
            BenchControlProtocol.OP_GET_BAUD -> if (need(1)) okBytes(le32Bytes(settings[Reg.UART_BAUD] ?: 0)) else err(Status.BAD_LENGTH)
            BenchControlProtocol.OP_GET_STATUS -> if (need(0)) {
                val mv = 3700 + batteryPercent * 5
                okBytes(byteArrayOf(
                    batteryPercent.toByte(), (mv and 0xFF).toByte(), (mv shr 8).toByte(), 0x9C.toByte(), 0xFF.toByte(),
                    0, 1, 1, 0, 0, 0
                ))
            } else err(Status.BAD_LENGTH)
            BenchControlProtocol.OP_POWER_OFF -> if (need(1)) ok(1) else err(Status.BAD_LENGTH) // USB keeps it on
            BenchControlProtocol.OP_SET_SETTING -> {
                if (!need(5)) return err(Status.BAD_LENGTH)
                val reg = args[0].toInt() and 0xFF
                if (reg !in settings.keys || reg == Reg.TRIG || reg == Reg.TRIG_LEN) return err(Status.BAD_ARGUMENT)
                writeSetting(reg, le32(args, 1), nowMs)
                ok()
            }
            BenchControlProtocol.OP_GET_SETTING -> {
                if (!need(1)) return err(Status.BAD_LENGTH)
                val reg = args[0].toInt() and 0xFF
                val v = when (reg) {
                    Reg.ID -> 0x5B; Reg.VERSION -> 0x05; Reg.PROTO_SEL -> (protocol?.code ?: 0xFF).toLong()
                    Reg.REC_BYTES -> recBytes; Reg.STATUS -> statusWord()
                    else -> settings[reg] ?: return err(Status.BAD_ARGUMENT)
                }
                okBytes(le32Bytes(v.toLong()))
            }
            BenchControlProtocol.OP_SET_TRIGGER -> {
                if (args.isEmpty() || args.size > 5) return err(Status.BAD_LENGTH)
                val len = args[0].toInt() and 0xFF
                if (len and 0x07 > 4) return err(Status.BAD_ARGUMENT)
                var v = 0L
                for (i in 1 until args.size) v = v or ((args[i].toLong() and 0xFF) shl (8 * (i - 1)))
                settings[Reg.TRIG] = v
                settings[Reg.TRIG_LEN] = len.toLong()
                if (state == BenchControlProtocol.STATE_ARMED || state == BenchControlProtocol.STATE_RECORDING) arm(nowMs)
                ok()
            }
            BenchControlProtocol.OP_ARM_RECORD -> {
                if (!need(0)) return err(Status.BAD_LENGTH)
                if (protocol == null || protocol == Protocol.DIO) return err(Status.BAD_ARGUMENT)
                arm(nowMs)
                ok()
            }
            BenchControlProtocol.OP_STOP -> {
                if (!need(0)) return err(Status.BAD_LENGTH)
                streamEnabled = false
                discardRecording()
                state = BenchControlProtocol.STATE_IDLE
                ok()
            }
            BenchControlProtocol.OP_GET_CAPTURE_STATUS -> {
                if (!need(0)) return err(Status.BAD_LENGTH)
                advance(nowMs)
                okBytes(le32Bytes(statusWord()) + le32Bytes(recBytes) + le32Bytes(0))
            }
            BenchControlProtocol.OP_DOWNLOAD -> {
                if (!need(0)) return err(Status.BAD_LENGTH)
                advance(nowMs)
                if (state != BenchControlProtocol.STATE_DONE) return err(Status.BUSY)
                state = BenchControlProtocol.STATE_DOWNLOADING
                downloadIndex = 0
                nextDataMs = nowMs + 100
                ok()
            }
            else -> err(Status.UNKNOWN_COMMAND)
        }
    }

    /** Data notifications due by [nowMs] (call every ~20–50 ms). */
    fun poll(nowMs: Long): List<ByteArray> {
        lastNowMs = nowMs
        advance(nowMs)
        val out = ArrayList<ByteArray>()
        val p = protocol
        if (p == null) {
            if (nowMs >= nextHeartbeatMs) {
                out.add(byteArrayOf(batteryPercent.toByte(), 0, 0xFF.toByte(), 0xFF.toByte(), 0))
                nextHeartbeatMs = nowMs + 1000
            }
            return out
        }
        when (state) {
            BenchControlProtocol.STATE_STREAMING -> while (nowMs >= nextDataMs && out.size < 8) {
                out.add(nextLoopPacket(p, nowMs))
                nextDataMs += intervalMs(p)
            }
            BenchControlProtocol.STATE_DOWNLOADING -> while (nowMs >= nextDataMs && out.size < 8) {
                if (downloadIndex >= recording.size) {
                    state = BenchControlProtocol.STATE_IDLE
                    recording = emptyList()
                    recBytes = 0
                    break
                }
                out.add(recording[downloadIndex++])
                nextDataMs += 40
            }
        }
        return out
    }

    private fun intervalMs(p: Protocol): Long = when (p) {
        Protocol.DIO -> 350
        Protocol.UART -> 180
        else -> 120
    }

    private fun nextLoopPacket(p: Protocol, nowMs: Long): ByteArray {
        val list = vectors[p]
        if (!list.isNullOrEmpty()) {
            val pkt = list[loopIndex % list.size]
            loopIndex++
            return pkt
        }
        return generator.packet(p, batteryPercent, (nowMs - captureStartMs) * 1000, uartLines())
    }

    private fun uartLines(): Int = if ((settings[Reg.UART_SRC] ?: 0L) == 1L) 1 else 2

    private fun arm(nowMs: Long) {
        discardRecording()
        streamEnabled = false
        state = BenchControlProtocol.STATE_ARMED
        stateSinceMs = nowMs
        captureStartMs = nowMs
    }

    private fun advance(nowMs: Long) {
        if (state == BenchControlProtocol.STATE_ARMED && nowMs - stateSinceMs >= armToRecordMs) {
            state = BenchControlProtocol.STATE_RECORDING
            stateSinceMs += armToRecordMs // catch up when polled late
        }
        if (state == BenchControlProtocol.STATE_RECORDING && nowMs - stateSinceMs >= recordToDoneMs) {
            val p = protocol ?: return
            recording = List(recordingPackets) { i ->
                val list = vectors[p]
                if (!list.isNullOrEmpty()) list[i % list.size]
                else generator.packet(p, batteryPercent, i * 4_000L, uartLines())
            }
            recBytes = recording.sumOf { pkt ->
                V5PacketDecoder.decode(pkt)?.records?.sumOf { RecordFlow.ringBytes(it) } ?: 0L
            }
            state = BenchControlProtocol.STATE_DONE
            stateSinceMs = nowMs
        }
    }

    private fun writeSetting(reg: Int, value: Long, nowMs: Long) {
        val changed = settings[reg] != value
        settings[reg] = value
        if (!changed) return
        when (state) {
            BenchControlProtocol.STATE_DONE, BenchControlProtocol.STATE_DOWNLOADING -> {
                discardRecording(); state = BenchControlProtocol.STATE_IDLE
            }
            BenchControlProtocol.STATE_ARMED, BenchControlProtocol.STATE_RECORDING -> arm(nowMs)
            BenchControlProtocol.STATE_STREAMING -> restart(nowMs)
        }
    }

    private fun restart(nowMs: Long) {
        if (state == BenchControlProtocol.STATE_DONE || state == BenchControlProtocol.STATE_DOWNLOADING) {
            discardRecording(); state = BenchControlProtocol.STATE_IDLE
        }
        loopIndex = 0
        captureStartMs = nowMs
        nextDataMs = nowMs
        generator.resetDio()
    }

    private fun discardRecording() {
        recording = emptyList()
        recBytes = 0
    }

    private fun statusWord(): Long = (state.toLong() and 0x07) or (((protocol?.code ?: 0xFF).toLong()) shl 8)

    companion object {
        fun reply(op: Int, id: Int, status: Status, data: ByteArray): ByteArray =
            byteArrayOf((op or BenchControlProtocol.REPLY_FLAG).toByte(), id.toByte(), status.code.toByte()) +
                (if (status == Status.OK) data else ByteArray(0))

        private fun le32(b: ByteArray, i: Int): Long =
            (b[i].toLong() and 0xFF) or ((b[i + 1].toLong() and 0xFF) shl 8) or
                ((b[i + 2].toLong() and 0xFF) shl 16) or ((b[i + 3].toLong() and 0xFF) shl 24)

        private fun le32Bytes(v: Long) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
    }
}
