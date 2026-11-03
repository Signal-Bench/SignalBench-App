package com.example.myapplication3.adv

/**
 * app-adversary: the adversary's own view of what the app must do, in spec terms.
 * Tests talk only to [AdvApp]; [AdvBindings] maps it onto app-builder's classes.
 * That keeps the tests spec-first and keeps every reference to app code in one file.
 */

enum class Proto(val code: Int) { I2C(0), SPI(1), DIO(2), CAN(3), UART(4) }
enum class UartIf { RS232, RS485, TTL }
enum class Parity { NONE, EVEN, ODD, MARK, SPACE }
enum class DioEdge { OFF, RISING, FALLING, EITHER }

data class AdvSettings(
    val proto: Proto,
    val uartIf: UartIf = UartIf.RS232,
    val baud: Long = 115_200,
    val dataBits: Int = 8,
    val parity: Parity = Parity.NONE,
    val stopBits: Int = 1,
    val canBitrate: Long = 500_000,
    val spiHz: Long = 1_000_000,
    val i2cHz: Long = 100_000,
    val spiCpol: Boolean = false,
    val spiCpha: Boolean = false,
    val spiLsbFirst: Boolean = false,
    val spiCsActiveHigh: Boolean = false,
)

/** Decoded 5-byte header; null from [AdvApp.decodeHeader] means the packet was rejected. */
data class AdvHeader(
    /** null = unavailable (0xFF). */
    val batteryPercent: Int?,
    /** What the UI shows for the battery, e.g. "57%" or "—"; null = the app has no formatter bound yet. */
    val batteryText: String?,
    val fpgaErrors: Int,
    val mcuErrors: Int,
    /** MCU byte == 0xFF: "no protocol received"; MCU bits must not be decoded then. */
    val noProtocol: Boolean,
    /** MCU error bit names the app shows (empty when none). */
    val mcuErrorNames: List<String>,
    val protocol: Int,
    val payload: ByteArray,
)

sealed class AdvRec {
    data class Can(
        val id: Long, val extended: Boolean, val rtr: Boolean, val dlc: Int, val data: List<Int>,
        val tsUs: Long, val ackOk: Boolean, val crcOk: Boolean, val errCode: Int, val dropped: Boolean,
    ) : AdvRec()

    data class Uart(
        /** 0 = RX, 1 = TX. */
        val line: Int, val baud: Long, val tsUs: Long, val data: List<Int>,
        val framing: Boolean, val brk: Boolean, val parityErr: Boolean, val loss: Boolean,
    ) : AdvRec()

    /** channels: IDC number (1, 3..8) -> level as the app shows it. */
    data class Dio(val levels: Int, val edges: Int, val tsUs: Long, val channels: Map<Int, Boolean>) : AdvRec()

    data class I2c(
        val address: Int, val read: Boolean, val data: List<Int>, val tsUs: Long,
        val repeatedStart: Boolean, val stop: Boolean, val timeout: Boolean, val cont: Boolean,
    ) : AdvRec()

    data class Spi(val mosi: List<Int>, val miso: List<Int>, val tsUs: Long, val csEnded: Boolean, val cont: Boolean) : AdvRec()
}

sealed class AdvTrigger {
    object None : AdvTrigger()
    data class Can(val id: Long, val extended: Boolean) : AdvTrigger()
    data class I2c(val address: Int) : AdvTrigger()
    data class Spi(val bytes: List<Int>, val miso: Boolean) : AdvTrigger()
    /** tx is ignored for RS-485 (one line). */
    data class Uart(val bytes: List<Int>, val tx: Boolean) : AdvTrigger()
    data class Dio(val edges: Map<Int, DioEdge>) : AdvTrigger()
}

data class AdvCutoff(val streamAllowed: Boolean, val reason: String)

/** Capacity of 128 KB capture memory for a setting: records (frames/bytes/transactions/transfers) and seconds on a saturated bus. */
data class AdvCapacity(val records: Long, val seconds: Double?, val text: String)

/** Recording download as the app sees it (A4, M6). */
interface AdvDownload {
    /** App reads REC_BYTES (0D) before downloading. */
    fun setRecBytes(recBytes: Long)
    /** One data notification arrived during the download. */
    fun onNotification(bytes: ByteArray, nowMs: Long)
    /** Time passes with no frames; returns true once the app treats the download as ended. */
    fun tick(nowMs: Long): Boolean
    fun isEnded(): Boolean
    /** Ended and the record count matches REC_BYTES. */
    fun isComplete(): Boolean
    fun records(): List<AdvRec>
    /** A setting changed while the recording waited or downloaded (M6): partial download dropped. */
    fun onSettingChanged()
}

interface AdvApp {
    // ---- packets ----
    fun decodeHeader(bytes: ByteArray): AdvHeader?
    /** Full notification -> decoded records of the header's protocol. null = packet rejected. */
    fun decodeRecords(bytes: ByteArray): List<AdvRec>?
    fun fpgaErrorNames(mask: Int): List<String>

    // ---- commands (returns the bytes written to ...0012; null = the app refuses to build it) ----
    fun encGetInfo(req: Int): ByteArray
    fun encSetMode(req: Int, proto: Proto): ByteArray
    fun encStreamEnable(req: Int, on: Boolean): ByteArray
    fun encSetBaud(req: Int, uartIf: UartIf, baud: Long): ByteArray?
    fun encGetBaud(req: Int): ByteArray
    fun encGetStatus(req: Int): ByteArray
    fun encPowerOff(req: Int): ByteArray
    fun encSetTrigger(req: Int, settings: AdvSettings, trig: AdvTrigger): ByteArray?
    fun encArmRecord(req: Int): ByteArray
    fun encStop(req: Int): ByteArray
    fun encGetCaptureStatus(req: Int): ByteArray
    fun encDownload(req: Int): ByteArray
    /** All SET_SETTING (08) writes the app sends to apply these settings. */
    fun encSettings(req: Int, settings: AdvSettings): List<ByteArray>

    // ---- validation / cutoff / capacity ----
    fun baudAllowed(uartIf: UartIf, baud: Long): Boolean
    /** null = the app accepts these settings; else its error text. */
    fun settingsError(settings: AdvSettings): String?
    /** A4: does the UART trigger UI show an RX/TX picker for this interface? */
    fun uartLinePicker(uartIf: UartIf): Boolean
    fun cutoff(settings: AdvSettings): AdvCutoff
    fun capacity(settings: AdvSettings): AdvCapacity

    // ---- app-side trigger (stream mode) ----
    /**
     * Stream mode: feed these notifications in order to the app's trigger.
     * Returns the index (into all decoded records, in order) of the record that fires it, or -1.
     */
    fun appTriggerIndex(settings: AdvSettings, trig: AdvTrigger, packets: List<ByteArray>): Int

    // ---- record mode ----
    fun newDownload(settings: AdvSettings): AdvDownload
}

class NotBound(what: String) : RuntimeException("app API not bound yet: $what")

/** Turns NotBound into a skipped test (assumption failure) so unbound APIs show as skipped, not failed. */
class AdvBoundRule : org.junit.rules.TestRule {
    override fun apply(base: org.junit.runners.model.Statement, description: org.junit.runner.Description): org.junit.runners.model.Statement =
        object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                try {
                    base.evaluate()
                } catch (e: NotBound) {
                    throw org.junit.AssumptionViolatedException(e.message)
                }
            }
        }
}
