package com.example.myapplication3.v5

/**
 * Holds the data packets of a record download. The link adds each packet directly from its receive
 * callback, in arrival order, so a download skips the app's data buffer and per-packet work; the
 * packets are decoded after the download ends (RecordFlow.decodeDownload). No Android imports.
 */
class PacketCapture(private val clock: () -> Long = { System.currentTimeMillis() }) {
    data class Progress(val packets: Int, val lastPacketMs: Long)

    private val lock = Any()
    private var packets: ArrayList<ByteArray>? = null
    private var lastPacketMs = 0L

    fun start() {
        synchronized(lock) {
            packets = ArrayList(1024)
            lastPacketMs = clock()
        }
    }

    /** Stores [bytes] while capturing. False when not capturing: the caller handles the packet. */
    fun offer(bytes: ByteArray): Boolean = synchronized(lock) {
        val p = packets ?: return false
        p.add(bytes)
        lastPacketMs = clock()
        true
    }

    fun progress(): Progress = synchronized(lock) { Progress(packets?.size ?: 0, lastPacketMs) }

    /** Ends the capture and returns its packets in arrival order. Safe to call when not capturing. */
    fun stop(): List<ByteArray> = synchronized(lock) {
        val p = packets
        packets = null
        p ?: emptyList()
    }
}
