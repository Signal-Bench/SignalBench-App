package com.example.myapplication3.v5

/**
 * Streaming cutoff (notes/V5_MCU_APP_SPEC.md A3, decided round 14).
 *
 * For the selected protocol and settings, estimate two rates for a saturated bus with full-size
 * frames. Stream is allowed only if BOTH are strictly below their limit; otherwise Record only.
 *
 * The two limits live here and only here, so replacing the 2 Mbps BLE placeholder after measuring
 * is a one-line change.
 *
 * Decisions use exact integer cross-multiplication (no floating point), so boundary values
 * (e.g. UART 218,750 baud on RS-232: link estimate exactly 2.8 Mbps) land on "record only".
 *
 * Pure Kotlin (no Android imports).
 */
object StreamCutoff {
    /** BLE payload rate limit, bits/s. nm's placeholder: replace after measuring BLE throughput. */
    const val BLE_LIMIT_BPS: Long = 2_000_000

    /** FPGA→MCU link rate limit, bits/s (3 MHz SCK × frame efficiency × 95 %). */
    const val LINK_LIMIT_BPS: Long = 2_800_000

    /** FPGA capture memory (SPRAM ring), bytes. */
    const val RECORD_MEMORY_BYTES: Long = 128 * 1024

    // ---- Record sizes in the FPGA ring / on the link (V5_FPGA_SPEC §8) ----
    const val CAN_RECORD_BYTES = 20
    const val UART_RECORD_BYTES = 8
    const val DIO_RECORD_BYTES = 8
    const val I2C_RECORD_BYTES = 20
    const val SPI_RECORD_BYTES = 24

    // ---- BLE bytes per full-size record (TLV groups, V5_MCU_APP_SPEC M7) ----
    /** CAN DLC-8 group: 40(6) + 41(3) + 42(10) + 43(4) + 44(6). */
    const val CAN_BLE_GROUP_BYTES = 29
    /** I2C 8-byte group: 20(3) + 21(10) + 22(4) + 23(3) + 24(6). */
    const val I2C_BLE_GROUP_BYTES = 26
    /** SPI 8-byte group: 60(10) + 61(10) + 62(3) + 63(6). */
    const val SPI_BLE_GROUP_BYTES = 29
    /** UART on BLE: 239 payload bytes carry 222 data bytes (measured in the MCU test). */
    const val UART_BLE_PAYLOAD = 239
    const val UART_BLE_DATA = 222

    // ---- Bus time of one full-size frame ----
    /** Classic CAN DLC-8 frame, minimum (no stuff bits), including 3-bit intermission. */
    const val CAN_DLC8_BITS = 114
    /** 8-byte I2C transaction ≈ START + 9 address clocks + 8 × 9 data clocks + STOP. */
    const val I2C_8BYTE_CLOCKS = 83
    /** 8-byte SPI transfer. */
    const val SPI_8BYTE_CLOCKS = 64

    /**
     * Rate estimate as an exact fraction numerator/denominator (bits per second).
     */
    data class Rate(val num: Long, val den: Long) {
        val bps: Double get() = num.toDouble() / den
        /** Strictly below [limit]. */
        fun below(limit: Long): Boolean = num < limit * den
    }

    data class Estimate(
        val protocol: Protocol,
        val ble: Rate?,              // null = DIO (slow, not estimated)
        val link: Rate?,
        val bleLimitBps: Long = BLE_LIMIT_BPS,
        val linkLimitBps: Long = LINK_LIMIT_BPS
    ) {
        val bleBps: Double get() = ble?.bps ?: 0.0
        val linkBps: Double get() = link?.bps ?: 0.0
        val bleOk: Boolean get() = ble?.below(bleLimitBps) ?: true
        val linkOk: Boolean get() = link?.below(linkLimitBps) ?: true
        val streamAllowed: Boolean get() = bleOk && linkOk

        /** One-line reason for Record only; null when streaming is allowed. */
        val reason: String? get() = when {
            streamAllowed -> null
            !linkOk && !bleOk -> "Record only: a full bus needs ${mbps(bleBps)} over Bluetooth (limit ${mbps(bleLimitBps.toDouble())}) and ${mbps(linkBps)} on the FPGA link (limit ${mbps(linkLimitBps.toDouble())})"
            !bleOk -> "Record only: a full bus needs ${mbps(bleBps)} over Bluetooth (limit ${mbps(bleLimitBps.toDouble())})"
            else -> "Record only: a full bus needs ${mbps(linkBps)} on the FPGA link (limit ${mbps(linkLimitBps.toDouble())})"
        }
    }

    fun mbps(bps: Double): String = "%.2f Mbps".format(bps / 1e6)

    /** Estimate for one protocol's settings. */
    fun estimate(settings: ProtocolSettings): Estimate = when (settings) {
        is UartSettings -> {
            // bytes/s on the bus = lines × baud / frameBits
            val lines = settings.iface.lines.toLong()
            val fb = settings.frameBits.toLong()
            val baud = settings.baud.toLong()
            Estimate(
                Protocol.UART,
                ble = Rate(lines * baud * 8 * UART_BLE_PAYLOAD, fb * UART_BLE_DATA),
                link = Rate(lines * baud * 8 * UART_RECORD_BYTES, fb)
            )
        }
        is CanSettings -> {
            val r = settings.bitrate.toLong()
            Estimate(
                Protocol.CAN,
                ble = Rate(r * 8 * CAN_BLE_GROUP_BYTES, CAN_DLC8_BITS.toLong()),
                link = Rate(r * 8 * CAN_RECORD_BYTES, CAN_DLC8_BITS.toLong())
            )
        }
        is I2cSettings -> {
            val f = settings.clockHz.toLong()
            Estimate(
                Protocol.I2C,
                ble = Rate(f * 8 * I2C_BLE_GROUP_BYTES, I2C_8BYTE_CLOCKS.toLong()),
                link = Rate(f * 8 * I2C_RECORD_BYTES, I2C_8BYTE_CLOCKS.toLong())
            )
        }
        is SpiSettings -> {
            val f = settings.clockHz.toLong()
            Estimate(
                Protocol.SPI,
                ble = Rate(f * 8 * SPI_BLE_GROUP_BYTES, SPI_8BYTE_CLOCKS.toLong()),
                link = Rate(f * 8 * SPI_RECORD_BYTES, SPI_8BYTE_CLOCKS.toLong())
            )
        }
        DioSettings -> Estimate(Protocol.DIO, ble = null, link = null)
    }

    fun streamAllowed(settings: ProtocolSettings): Boolean = estimate(settings).streamAllowed

    /** What 128 KB of capture memory holds for this setting, and how long it lasts on a saturated bus. */
    data class Capacity(
        val units: Long,          // frames / bytes / transactions / transfers
        val unitName: String,
        val seconds: Double?      // null for DIO (not recordable on the FPGA)
    ) {
        val text: String get() = if (seconds == null) "DIO is stream-only" else
            "Memory holds ~${"%,d".format(units)} $unitName (~${formatSeconds(seconds)} on a full bus)"
    }

    fun recordCapacity(settings: ProtocolSettings): Capacity = when (settings) {
        is CanSettings -> {
            val n = RECORD_MEMORY_BYTES / CAN_RECORD_BYTES
            Capacity(n, "frames", n.toDouble() * CAN_DLC8_BITS / settings.bitrate)
        }
        is UartSettings -> {
            val n = RECORD_MEMORY_BYTES / UART_RECORD_BYTES
            val bytesPerSec = settings.iface.lines.toDouble() * settings.baud / settings.frameBits
            Capacity(n, "bytes", n / bytesPerSec)
        }
        is I2cSettings -> {
            val n = RECORD_MEMORY_BYTES / I2C_RECORD_BYTES
            Capacity(n, "transactions", n.toDouble() * I2C_8BYTE_CLOCKS / settings.clockHz)
        }
        is SpiSettings -> {
            val n = RECORD_MEMORY_BYTES / SPI_RECORD_BYTES
            Capacity(n, "transfers of up to 8 bytes", n.toDouble() * SPI_8BYTE_CLOCKS / settings.clockHz)
        }
        DioSettings -> Capacity(0, "", null)
    }

    fun formatSeconds(s: Double): String = when {
        s < 1.0 -> "%.2f s".format(s)
        s < 60.0 -> "%.1f s".format(s)
        else -> "%.0f min".format(s / 60)
    }
}
