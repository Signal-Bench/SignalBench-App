package com.example.myapplication3.v5.sim

import kotlinx.coroutines.CoroutineScope
import com.example.myapplication3.v5.PacketCapture
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs a [SimulatedBoard] on a coroutine and exposes it like BleManager: data notifications
 * (...0011), command replies (...0013), connection state. Debug builds only (the UI offers it only
 * when BuildConfig.DEBUG). No Android imports.
 */
class SimulatedBoardLink(
    private val scope: CoroutineScope,
    private val boardFactory: () -> SimulatedBoard,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val pollMs: Long = 30
) {
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    private val _data = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val receivedData: SharedFlow<ByteArray> = _data

    /** Same role as BleManager.packetCapture. */
    val packetCapture = PacketCapture(clock)

    private val _replies = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val controlReplies: SharedFlow<ByteArray> = _replies

    private var board: SimulatedBoard? = null
    private var job: Job? = null
    private val lock = Mutex()

    val currentBoard: SimulatedBoard? get() = board

    fun connect() {
        if (_connected.value) return
        board = boardFactory()
        _connected.value = true
        job = scope.launch {
            while (isActive) {
                val b = board ?: break
                val packets = lock.withLock { b.poll(clock()) }
                packets.forEach { if (!packetCapture.offer(it)) _data.emit(it) }
                delay(pollMs)
            }
        }
    }

    fun disconnect() {
        job?.cancel()
        job = null
        board = null
        _connected.value = false
    }

    /** Same contract as BleManager.sendCommand: false when not connected. Reply arrives ~15 ms later. */
    fun sendCommand(bytes: ByteArray): Boolean {
        val b = board ?: return false
        scope.launch {
            delay(15)
            val reply = lock.withLock { b.onCommand(bytes, clock()) }
            if (reply != null) _replies.emit(reply)
        }
        return true
    }
}
