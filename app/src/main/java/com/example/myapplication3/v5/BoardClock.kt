package com.example.myapplication3.v5

import com.example.myapplication3.data.model.ProtocolData
import java.text.SimpleDateFormat
import java.util.Date

/**
 * Board time to phone clock. Every V5 record carries the FPGA µs counter, streaming included. The
 * counter restarts with each capture and wraps at 2^32 µs (about 71.6 min).
 *
 * The first record after a (re)start is pinned to the phone time it arrived at; later records keep
 * the board's spacing. Records that arrive together in one notification get their real µs apart
 * instead of the same arrival ms.
 *
 * The anchor is kept a whole number of ms, so the µs digits of a record's time are fpgaUs % 1000.
 */
class BoardClock {
    private var anchorUs: Long? = null // phone wall-clock µs at counter 0, a multiple of 1000
    private var lastUs = 0L

    fun reset() {
        anchorUs = null
    }

    /** Phone wall-clock ms for board time [fpgaUs]; [nowMs] is when the record arrived. */
    fun wallMs(fpgaUs: Long, nowMs: Long): Long {
        val a = anchorUs
        var anchor = when {
            a == null -> pin(fpgaUs, nowMs)
            fpgaUs < lastUs && lastUs - fpgaUs > WRAP / 2 -> (a + WRAP) / 1000 * 1000 // counter wrapped
            fpgaUs < lastUs -> pin(fpgaUs, nowMs)                                    // new capture
            else -> a
        }
        // A record can't be later than its arrival: the anchor is stale (e.g. the board restarted).
        if (anchor + fpgaUs > nowMs * 1000 + MAX_AHEAD_US) anchor = pin(fpgaUs, nowMs)
        anchorUs = anchor
        lastUs = fpgaUs
        return (anchor + fpgaUs) / 1000
    }

    /** [r] with its timestamp set from board time; unchanged when it has none. */
    fun stamp(r: ProtocolData, nowMs: Long): ProtocolData {
        val us = boardTimeUs(r) ?: return r
        return withTime(r, wallMs(us, nowMs))
    }

    private fun pin(fpgaUs: Long, nowMs: Long): Long = nowMs * 1000 - fpgaUs / 1000 * 1000

    companion object {
        const val WRAP = 1L shl 32
        private const val MAX_AHEAD_US = 2_000_000L

        /**
         * A downloaded record's time: the phone time of Arm plus its board time, which counts from
         * Arm. [armMs] is a whole number of ms, so the µs digits of the time are fpgaUs % 1000.
         */
        fun stampFromArm(r: ProtocolData, armMs: Long): ProtocolData {
            val us = boardTimeUs(r) ?: return r
            return withTime(r, armMs + us / 1000)
        }

        private fun withTime(r: ProtocolData, t: Long): ProtocolData = when (r) {
            is ProtocolData.I2C -> r.copy(timestamp = t)
            is ProtocolData.SPI -> r.copy(timestamp = t)
            is ProtocolData.CAN -> r.copy(timestamp = t)
            is ProtocolData.UART -> r.copy(timestamp = t)
            is ProtocolData.Dio -> r.copy(timestamp = t)
            is ProtocolData.DigitalIO -> r.copy(timestamp = t)
            else -> r
        }

        fun boardTimeUs(d: ProtocolData): Long? = when (d) {
            is ProtocolData.I2C -> d.fpgaTimestampUs
            is ProtocolData.SPI -> d.fpgaTimestampUs
            is ProtocolData.CAN -> d.fpgaTimestamp
            is ProtocolData.UART -> d.fpgaTimestampUs
            is ProtocolData.Dio -> d.fpgaTimestampUs
            is ProtocolData.DigitalIO -> d.fpgaTimestampUs
            else -> null
        }

        /** [fmt] of the record's time, plus the µs digits when it has board time ("12:00:01.250417"). */
        fun timeText(d: ProtocolData, fmt: SimpleDateFormat): String =
            fmt.format(Date(d.timestamp)) + (boardTimeUs(d)?.let { "%03d".format(it % 1000) } ?: "")
    }
}
