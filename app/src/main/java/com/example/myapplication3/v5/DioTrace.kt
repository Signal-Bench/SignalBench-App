package com.example.myapplication3.v5

/**
 * Immutable snapshot of the DIO history for the logic graph: one entry per DIO record, in board time.
 *
 * The graph draws every lane against this one time axis, so a lane's pulse widths are the real
 * time between edges. (The old graph appended one point per event plus one per UI tick, so
 * pulse widths depended on how many unrelated events happened to arrive, and fast clocks turned
 * into a comb with random wide pulses.)
 *
 * Entries [0, count) are valid; the arrays may be longer and are shared between snapshots, so they
 * must never be written through a snapshot.
 */
class DioTrace(
    private val timesUs: LongArray,
    private val levels: IntArray,
    private val gapBefore: BooleanArray,
    val count: Int,
    /** Right edge of the live window, board µs. Levels hold from the last record up to here. */
    val endUs: Long
) {
    fun timeUs(i: Int): Long = timesUs[i]
    fun levels(i: Int): Int = levels[i]
    fun level(i: Int, bit: Int): Boolean = (levels[i] shr bit) and 1 == 1

    /** True when records may be missing between entry i-1 and entry i (board overflow). */
    fun gapBefore(i: Int): Boolean = gapBefore[i]

    val firstUs: Long? get() = if (count == 0) null else timesUs[0]
    val lastUs: Long? get() = if (count == 0) null else timesUs[count - 1]

    /** Index of the last entry with time <= [tUs], or -1 if every entry is later. */
    fun indexAtOrBefore(tUs: Long): Int {
        var lo = 0
        var hi = count - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (timesUs[mid] <= tUs) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }

    /**
     * Level changes of [bit] inside [startUs, endUs]: the first element is the level at the start
     * of the drawn span (the window start, or the first record if it is later), then one element
     * per change. Records where the bit did not change are skipped. Empty if there is no data.
     */
    fun transitions(bit: Int, startUs: Long, endUs: Long): List<Pair<Long, Boolean>> {
        if (count == 0 || endUs < startUs) return emptyList()
        val i0 = indexAtOrBefore(startUs)
        val first = if (i0 >= 0) i0 else 0
        if (timesUs[first] > endUs) return emptyList()
        val out = ArrayList<Pair<Long, Boolean>>()
        var level = level(first, bit)
        out.add(maxOf(startUs, timesUs[first]) to level)
        var i = first + 1
        while (i < count && timesUs[i] <= endUs) {
            val l = level(i, bit)
            if (l != level) {
                out.add(timesUs[i] to l)
                level = l
            }
            i++
        }
        return out
    }

    /** Spans [prev, this) where records may be missing, clipped to the window. */
    fun gaps(startUs: Long, endUs: Long): List<Pair<Long, Long>> {
        if (count < 2) return emptyList()
        val out = ArrayList<Pair<Long, Long>>()
        var i = maxOf(1, indexAtOrBefore(startUs))
        while (i < count && timesUs[i - 1] <= endUs) {
            if (gapBefore[i] && timesUs[i] >= startUs) {
                out.add(maxOf(startUs, timesUs[i - 1]) to minOf(endUs, timesUs[i]))
            }
            i++
        }
        return out
    }

    fun withEnd(endUs: Long) = DioTrace(timesUs, levels, gapBefore, count, endUs)

    companion object {
        val EMPTY = DioTrace(LongArray(0), IntArray(0), BooleanArray(0), 0, 0L)
    }
}

/**
 * Collects DIO records into a [DioTrace]. Board time is the FPGA µs counter, which wraps at 2^32
 * and restarts with each capture: a wrap is unwrapped, a restart clears the history (the old
 * records have no common time base with the new ones).
 *
 * Not thread-safe; the ViewModel calls it from the main dispatcher only.
 */
class DioTraceBuffer(
    private val maxRecords: Int = DEFAULT_MAX_RECORDS,
    private val maxSpanUs: Long = DEFAULT_MAX_SPAN_US
) {
    private var times = LongArray(INITIAL_CAPACITY)
    private var levels = IntArray(INITIAL_CAPACITY)
    private var gaps = BooleanArray(INITIAL_CAPACITY)
    private var count = 0

    private var lastRawUs: Long? = null
    private var wrapOffsetUs = 0L
    private var pendingGap = false

    /** Snapshot arrays are shared until the next write, which copies (copy-on-write). */
    private var shared = false

    val lastUs: Long? get() = if (count == 0) null else times[count - 1]

    fun reset() {
        count = 0
        lastRawUs = null
        wrapOffsetUs = 0L
        pendingGap = false
        if (shared) {
            times = LongArray(INITIAL_CAPACITY)
            levels = IntArray(INITIAL_CAPACITY)
            gaps = BooleanArray(INITIAL_CAPACITY)
            shared = false
        }
    }

    /** The next record added is marked as following lost records (board overflow count > 0). */
    fun markGap() {
        if (count > 0) pendingGap = true
    }

    /**
     * Adds one record: [rawUs] is the board µs counter as received (32-bit, may wrap), [levels]
     * bit n = channel n. Returns the unwrapped time it was stored at.
     */
    fun add(rawUs: Long, levels: Int): Long {
        val last = lastRawUs
        if (last != null && rawUs < last) {
            if (last - rawUs > WRAP / 2) {
                wrapOffsetUs += WRAP           // counter wrapped
            } else {
                reset()                        // counter restarted: new capture
            }
        }
        lastRawUs = rawUs
        var t = rawUs + wrapOffsetUs
        val prev = lastUs
        if (prev != null && t < prev) {
            // Behind the stored history (e.g. after phone-clock records): start over.
            reset()
            lastRawUs = rawUs
            t = rawUs
        }
        append(t, levels, pendingGap)
        pendingGap = false
        return t
    }

    /** Adds a record already on a monotonic µs time base (mock/legacy data, phone clock). */
    fun addAbsolute(tUs: Long, levels: Int) {
        val last = lastUs
        if (last != null && tUs < last) reset()
        lastRawUs = null
        wrapOffsetUs = 0L
        append(tUs, levels, pendingGap)
        pendingGap = false
    }

    fun snapshot(endUs: Long): DioTrace {
        shared = true
        return DioTrace(times, levels, gaps, count, endUs)
    }

    private fun append(t: Long, l: Int, gap: Boolean) {
        unshare()
        // Drop the oldest records past either limit (keeps memory and snapshot cost bounded).
        var drop = 0
        if (count >= maxRecords) drop = count - maxRecords + 1
        while (drop < count && t - times[drop] > maxSpanUs) drop++
        if (drop > 0) {
            System.arraycopy(times, drop, times, 0, count - drop)
            System.arraycopy(levels, drop, levels, 0, count - drop)
            System.arraycopy(gaps, drop, gaps, 0, count - drop)
            count -= drop
            if (count > 0) gaps[0] = false
        }
        if (count == times.size) grow()
        times[count] = t
        levels[count] = l
        gaps[count] = gap && count > 0
        count++
    }

    private fun unshare() {
        if (!shared) return
        times = times.copyOf()
        levels = levels.copyOf()
        gaps = gaps.copyOf()
        shared = false
    }

    private fun grow() {
        val n = minOf(maxOf(times.size * 2, INITIAL_CAPACITY), maxRecords)
        times = times.copyOf(n)
        levels = levels.copyOf(n)
        gaps = gaps.copyOf(n)
    }

    companion object {
        const val WRAP = 1L shl 32
        const val INITIAL_CAPACITY = 1024
        const val DEFAULT_MAX_RECORDS = 16_384
        const val DEFAULT_MAX_SPAN_US = 60_000_000L
    }
}
