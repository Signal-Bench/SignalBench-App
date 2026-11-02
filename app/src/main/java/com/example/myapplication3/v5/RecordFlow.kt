package com.example.myapplication3.v5

import com.example.myapplication3.data.ble.BenchControlProtocol
import com.example.myapplication3.data.model.ProtocolData

/**
 * Record mode on the app side (notes/V5_MCU_APP_SPEC.md A4, A7, M6):
 * settings + trigger → ARM (0B) → poll GET_CAPTURE_STATUS (0D) → DONE with REC_BYTES →
 * DOWNLOAD (0E) → data packets are the recording → end when frames stop arriving, checked
 * against REC_BYTES → save.
 *
 * Pure state machine: the ViewModel sends the commands and feeds the results in. Time is passed in
 * (ms), so tests drive it without sleeping.
 *
 * Rules:
 *  - A settings change while DONE or DOWNLOADING discards the recording (no prompt) and drops any
 *    partial download (M6, round 12). Same for STOP.
 *  - End of download: no data packet for [idleTimeoutMs], or the received records add up to
 *    REC_BYTES (then it ends at once). Received < REC_BYTES at the end = cut short.
 *  - Data packets count only while DOWNLOADING (A7: the app knows from its own state).
 */
class RecordFlow(
    val protocol: Protocol,
    val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS
) {
    sealed class State {
        object Idle : State()
        object Armed : State()
        object Recording : State()
        data class Done(val recBytes: Long) : State()
        data class Downloading(val recBytes: Long, val receivedBytes: Long, val records: Int) : State()
        data class Finished(val result: DownloadResult) : State()
        data class Discarded(val reason: String) : State()
    }

    data class DownloadResult(
        val protocol: Protocol,
        val records: List<ProtocolData>,
        val expectedBytes: Long,
        val receivedBytes: Long
    ) {
        val complete: Boolean get() = receivedBytes >= expectedBytes
        val summary: String get() =
            if (complete) "Downloaded ${records.size} records (${"%,d".format(receivedBytes)} bytes)"
            else "Download cut short: ${"%,d".format(receivedBytes)} of ${"%,d".format(expectedBytes)} bytes"
    }

    var state: State = State.Idle
        private set

    private val downloaded = ArrayList<ProtocolData>()
    private var receivedBytes = 0L
    private var lastPacketMs = 0L

    /** ARM_RECORD was accepted. */
    fun onArmed() {
        reset()
        state = State.Armed
    }

    /** A GET_CAPTURE_STATUS reply while armed/recording/done. */
    fun onStatus(status: BenchControlProtocol.CaptureStatus) {
        when (state) {
            State.Armed, State.Recording, is State.Done -> when (status.state) {
                BenchControlProtocol.STATE_ARMED -> state = State.Armed
                BenchControlProtocol.STATE_RECORDING -> state = State.Recording
                BenchControlProtocol.STATE_DONE -> state = State.Done(status.recBytes)
                BenchControlProtocol.STATE_IDLE -> if (state != State.Idle) state = State.Discarded("The board went idle; the recording is gone")
            }
            else -> {}
        }
    }

    /** DOWNLOAD was accepted; [recBytes] is REC_BYTES read just before (via 0D). */
    fun onDownloadStarted(recBytes: Long, nowMs: Long) {
        downloaded.clear()
        receivedBytes = 0
        lastPacketMs = nowMs
        state = State.Downloading(recBytes, 0, 0)
        if (recBytes == 0L) finish()
    }

    /** Decoded records of one data packet. Ignored unless downloading. */
    fun onDataPacket(records: List<ProtocolData>, nowMs: Long) {
        val s = state as? State.Downloading ?: return
        lastPacketMs = nowMs
        downloaded.addAll(records)
        receivedBytes += records.sumOf { ringBytes(it) }
        state = s.copy(receivedBytes = receivedBytes, records = downloaded.size)
        if (receivedBytes >= s.recBytes) finish()
    }

    /** Call periodically while downloading; ends the download after [idleTimeoutMs] of silence. */
    fun tick(nowMs: Long) {
        if (state is State.Downloading && nowMs - lastPacketMs >= idleTimeoutMs) finish()
    }

    /** A settings change (or STOP): a waiting or downloading recording is discarded. Returns true if one was. */
    fun onSettingsChanged(): Boolean = discardIfHeld("Settings changed: the recording was discarded")

    fun onStop(): Boolean {
        val held = discardIfHeld("Stopped: the recording was discarded")
        if (state == State.Armed || state == State.Recording) state = State.Idle
        return held
    }

    private fun discardIfHeld(reason: String): Boolean {
        val held = state is State.Done || state is State.Downloading
        if (held) {
            downloaded.clear()
            receivedBytes = 0
            state = State.Discarded(reason)
        } else if (state == State.Armed || state == State.Recording) {
            // Re-arm happens on the FPGA (restart); the app stays armed.
        }
        return held
    }

    fun reset() {
        downloaded.clear()
        receivedBytes = 0
        state = State.Idle
    }

    private fun finish() {
        val s = state as? State.Downloading ?: return
        state = State.Finished(DownloadResult(protocol, downloaded.toList(), s.recBytes, receivedBytes))
    }

    val statusText: String get() = when (val s = state) {
        State.Idle -> "Idle"
        State.Armed -> "Armed: waiting for the trigger"
        State.Recording -> "Recording…"
        is State.Done -> "Recording done (${"%,d".format(s.recBytes)} bytes): ready to download"
        is State.Downloading -> "Downloading… ${"%,d".format(s.receivedBytes)} / ${"%,d".format(s.recBytes)} bytes"
        is State.Finished -> s.result.summary
        is State.Discarded -> s.reason
    }

    companion object {
        /** "Frames stopped arriving": silence longer than this ends the download. */
        const val DEFAULT_IDLE_TIMEOUT_MS = 1500L

        /**
         * FPGA ring bytes a decoded record stands for (V5_FPGA_SPEC §8), for the REC_BYTES check:
         * CAN 20 · UART 8 per byte · DIO 8 · I2C 20 per 8 data bytes (min 1 record) · SPI 24 per 8 bytes.
         */
        fun ringBytes(r: ProtocolData): Long = when (r) {
            is ProtocolData.CAN -> StreamCutoff.CAN_RECORD_BYTES.toLong()
            is ProtocolData.UART -> StreamCutoff.UART_RECORD_BYTES.toLong() * r.data.size
            is ProtocolData.Dio -> StreamCutoff.DIO_RECORD_BYTES.toLong()
            is ProtocolData.I2C -> StreamCutoff.I2C_RECORD_BYTES.toLong() * parts(r.data.size)
            is ProtocolData.SPI -> StreamCutoff.SPI_RECORD_BYTES.toLong() * parts(maxOf(r.mosi.size, r.miso.size))
            else -> 0L
        }

        private fun parts(n: Int): Int = if (n <= 8) 1 else (n + 7) / 8
    }
}
