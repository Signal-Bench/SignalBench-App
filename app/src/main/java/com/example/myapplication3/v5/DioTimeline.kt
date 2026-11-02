package com.example.myapplication3.v5

import com.example.myapplication3.data.model.ProtocolData

/**
 * DIO traces against time (A6): 7 channels (IDC1, IDC3–IDC8) from V5 DIO groups.
 *
 * Each group carries all levels, an edge mask and an FPGA µs timestamp. The starting snapshot
 * (edge mask 0) gives the initial levels. Between groups the levels are constant, so a trace can be
 * drawn up to "now" ([nowUs]) instead of freezing at the last edge.
 *
 * The FPGA timestamp restarts at 0 when a capture starts or restarts; a timestamp that goes back
 * starts a new timeline (old points dropped). Pure Kotlin.
 */
class DioTimeline(private val maxPoints: Int = 2000) {
    /** One level change: time (µs since capture start) and the levels after it. */
    data class Point(val timeUs: Long, val levels: Int)

    private val pts = ArrayList<Point>()

    /** Phone time (ms) when [lastUs] arrived, to extend the traces to "now". */
    private var lastArrivalMs = 0L

    val points: List<Point> get() = pts.toList()
    val hasData: Boolean get() = pts.isNotEmpty()
    val firstUs: Long get() = pts.firstOrNull()?.timeUs ?: 0L
    val lastUs: Long get() = pts.lastOrNull()?.timeUs ?: 0L
    val currentLevels: Int get() = pts.lastOrNull()?.levels ?: 0

    fun clear() {
        pts.clear()
        lastArrivalMs = 0
    }

    fun add(r: ProtocolData.Dio, arrivalMs: Long = r.timestamp) {
        val t = r.fpgaTimestampUs ?: (lastUs + 1)
        if (pts.isNotEmpty() && (t < lastUs || r.isSnapshot && t == 0L)) pts.clear() // capture restarted
        pts.add(Point(t, r.levels and 0xFD))
        lastArrivalMs = arrivalMs
        while (pts.size > maxPoints) pts.removeAt(0)
    }

    /** Best estimate of the FPGA time now: last timestamp + phone time elapsed since it arrived. */
    fun nowUs(nowMs: Long): Long = if (pts.isEmpty()) 0 else lastUs + ((nowMs - lastArrivalMs).coerceAtLeast(0) * 1000)

    /**
     * Steps of one channel inside [fromUs, toUs]: list of (timeUs, high) starting at fromUs with the
     * level in force then, one entry per change, ending at toUs. Empty when there's no data.
     */
    fun trace(bit: Int, fromUs: Long, toUs: Long): List<Pair<Long, Boolean>> {
        if (pts.isEmpty() || toUs < fromUs) return emptyList()
        val out = ArrayList<Pair<Long, Boolean>>()
        var level = ((pts.lastOrNull { it.timeUs <= fromUs } ?: pts.first()).levels shr bit) and 1 == 1
        out.add(fromUs to level)
        for (p in pts) {
            if (p.timeUs <= fromUs) continue
            if (p.timeUs > toUs) break
            val l = (p.levels shr bit) and 1 == 1
            if (l != level) { out.add(p.timeUs to l); level = l }
        }
        out.add(toUs to level)
        return out
    }

    companion object {
        /** "12.5 ms", "3.20 s" style axis label. */
        fun formatUs(us: Long): String = when {
            us < 1_000 -> "$us µs"
            us < 1_000_000 -> "%.1f ms".format(us / 1000.0)
            else -> "%.2f s".format(us / 1_000_000.0)
        }
    }
}
