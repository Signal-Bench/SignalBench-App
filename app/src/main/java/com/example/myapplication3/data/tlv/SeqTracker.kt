package com.example.myapplication3.data.tlv

import com.example.myapplication3.data.model.ProtocolData

/**
 * Tracks the v3 notification sequence number (contract section 4): one u16 counter across all
 * protocols and the heartbeat, reset to 0 by the board on each connection. Call [reset] on every
 * (re)connect. For each received seq, gap = (seq - last - 1) & 0xFFFF:
 *   0           in order
 *   1..0x7FFF   that many notifications lost
 *   0xFFFF      duplicate (seq == last)
 *   otherwise   reordered (older than last); `last` is not moved backwards
 *
 * Plain counters, no UI. Not thread-safe; feed it from one coroutine.
 */
class SeqTracker {
    enum class Kind { FIRST, IN_ORDER, GAP, DUPLICATE, REORDERED }

    data class Observation(val kind: Kind, val lost: Int)

    data class Stats(
        val received: Long = 0,
        val lost: Long = 0,           // total notifications missing in gaps
        val gapEvents: Long = 0,      // number of gaps seen
        val duplicates: Long = 0,
        val reordered: Long = 0,
        val rejected: Long = 0,       // notifications the decoder rejected as malformed
        val overflowRecords: Long = 0, // sum of TLV 0x03 counts (records lost before framing)
        val heartbeats: Long = 0,
        val lastSeq: Int? = null
    )

    var stats = Stats()
        private set

    fun reset() { stats = Stats() }

    fun observe(seq: Int): Observation {
        val s = seq and 0xFFFF
        val last = stats.lastSeq
        val obs = if (last == null) {
            Observation(Kind.FIRST, 0)
        } else {
            val gap = (s - last - 1) and 0xFFFF
            when {
                gap == 0 -> Observation(Kind.IN_ORDER, 0)
                gap <= 0x7FFF -> Observation(Kind.GAP, gap)
                gap == 0xFFFF -> Observation(Kind.DUPLICATE, 0)
                else -> Observation(Kind.REORDERED, 0)
            }
        }
        val moves = obs.kind == Kind.FIRST || obs.kind == Kind.IN_ORDER || obs.kind == Kind.GAP
        stats = stats.copy(
            received = stats.received + 1,
            lost = stats.lost + obs.lost,
            gapEvents = stats.gapEvents + if (obs.kind == Kind.GAP) 1 else 0,
            duplicates = stats.duplicates + if (obs.kind == Kind.DUPLICATE) 1 else 0,
            reordered = stats.reordered + if (obs.kind == Kind.REORDERED) 1 else 0,
            lastSeq = if (moves) s else last
        )
        return obs
    }

    fun noteRejected() { stats = stats.copy(rejected = stats.rejected + 1) }
    fun noteOverflow(count: Int) { stats = stats.copy(overflowRecords = stats.overflowRecords + count) }
    fun noteHeartbeat() { stats = stats.copy(heartbeats = stats.heartbeats + 1) }
}

/**
 * Stateful wrapper around [SbPacketDecoder] for one BLE connection: feeds [SeqTracker] and fills
 * in the I2C address of a `cont_prev` segment (which carries no 0x10) from the open transaction it
 * continues, as long as no notification was lost, duplicated or reordered in between (notifications of
 * other protocols in between are fine). Call [reset] on connect.
 */
class SbStreamDecoder(
    /**
     * Id of the current BLE connection (BleManager.connectionGeneration). When it changes, the next
     * [decode] resets this decoder before decoding, so a new connection's first notification is
     * never compared with the previous connection's seq. Default: never changes.
     */
    private val connectionGeneration: () -> Long = { 0L }
) {
    val seqTracker = SeqTracker()
    private var seenGeneration: Long? = null

    /** Address byte of the I2C transaction left open by a cont_next segment, if any. */
    private var openI2cAddress: Int? = null

    /** FPGA us_ctr (I2C/SPI/DIO/UART share it) and the CAN bit-time counter, unwrapped separately. */
    private val usUnwrapper = TimestampUnwrapper()
    private val canUnwrapper = TimestampUnwrapper()

    fun reset() {
        seqTracker.reset()
        openI2cAddress = null
        usUnwrapper.reset()
        canUnwrapper.reset()
    }

    /** Decodes one notification; null if rejected (counted in [SeqTracker.Stats.rejected]). */
    fun decode(bytes: ByteArray, now: Long = System.currentTimeMillis()): SbPacketDecoder.Packet? =
        decodeTracked(bytes, now)?.let { p -> p.copy(items = p.items.map(::withUnwrappedTimestamp)) }

    private fun withUnwrappedTimestamp(item: ProtocolData): ProtocolData = when (item) {
        is ProtocolData.I2C -> item.fpgaTimestampUs?.let { item.copy(fpgaTimestampUnwrappedUs = usUnwrapper.unwrap(it)) }
        is ProtocolData.SPI -> item.fpgaTimestampUs?.let { item.copy(fpgaTimestampUnwrappedUs = usUnwrapper.unwrap(it)) }
        is ProtocolData.DigitalIO -> item.fpgaTimestampUs?.let { item.copy(fpgaTimestampUnwrappedUs = usUnwrapper.unwrap(it)) }
        is ProtocolData.UART -> item.fpgaTimestampUs?.let { item.copy(fpgaTimestampUnwrappedUs = usUnwrapper.unwrap(it)) }
        is ProtocolData.CAN -> item.fpgaTimestamp?.let { item.copy(fpgaTimestampUnwrapped = canUnwrapper.unwrap(it)) }
        else -> null
    } ?: item

    private fun decodeTracked(bytes: ByteArray, now: Long): SbPacketDecoder.Packet? {
        val generation = connectionGeneration()
        if (generation != seenGeneration) {
            if (seenGeneration != null) reset()
            seenGeneration = generation
        }
        val packet = SbPacketDecoder.decode(bytes, now)
        if (packet == null) {
            seqTracker.noteRejected()
            return null
        }
        val obs = seqTracker.observe(packet.seq)
        packet.overflowCount?.let { if (it > 0) seqTracker.noteOverflow(it) }
        if (packet.isHeartbeat) seqTracker.noteHeartbeat()
        if (obs.kind == SeqTracker.Kind.DUPLICATE || obs.kind == SeqTracker.Kind.REORDERED) {
            // Out-of-order data can't continue a segment safely; decode it as-is and forget the
            // open transaction.
            openI2cAddress = null
            return packet
        }
        if (obs.kind == SeqTracker.Kind.GAP) openI2cAddress = null
        // Other protocols' notifications interleave with I2C segments (one seq across all
        // protocols), so they leave the open I2C transaction alone.
        if (packet.protocol != SbPacketDecoder.PROTOCOL_I2C) return packet
        val items = packet.items.map { item ->
            if (item !is ProtocolData.I2C) return@map item
            val carried = if (item.contPrev && item.addressByte == null) openI2cAddress else null
            val out = if (carried != null) {
                item.copy(
                    address = carried ushr 1,
                    operation = if (carried and 1 != 0) "Read" else "Write"
                )
            } else item
            openI2cAddress = if (item.contNext) (item.addressByte ?: carried) else null
            out
        }
        return packet.copy(items = items)
    }
}

/**
 * Unwraps a free-running u32 counter (FPGA µs timestamps, contract section 1: wraps every ~71.6 min)
 * into a Long that keeps increasing across wraps. Each value is placed at the signed 32-bit
 * distance from the previous one, so in-order input is monotonic and a slightly older value
 * (interleaved records) lands just before it rather than one wrap later. The first value after
 * construction or [reset] is returned as-is. Not thread-safe.
 */
class TimestampUnwrapper {
    private var lastRaw: Long? = null
    private var last = 0L

    fun reset() { lastRaw = null; last = 0L }

    fun unwrap(raw: Long): Long {
        val r = raw and 0xFFFF_FFFFL
        val prev = lastRaw
        last = if (prev == null) r else last + (r - prev).toInt().toLong()
        lastRaw = r
        return last
    }
}
