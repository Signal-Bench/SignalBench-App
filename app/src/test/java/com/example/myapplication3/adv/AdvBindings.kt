package com.example.myapplication3.adv

import com.example.myapplication3.data.ble.BenchControlProtocol
import com.example.myapplication3.data.model.ProtocolData
import com.example.myapplication3.data.tlv.StatusPacketDecoder
import com.example.myapplication3.v5.AppTriggerMatcher
import com.example.myapplication3.v5.CanSettings
import com.example.myapplication3.v5.DioEdge as AppDioEdge
import com.example.myapplication3.v5.DioSettings
import com.example.myapplication3.v5.I2cSettings
import com.example.myapplication3.v5.Line
import com.example.myapplication3.v5.Protocol
import com.example.myapplication3.v5.ProtocolSettings
import com.example.myapplication3.v5.RecordFlow
import com.example.myapplication3.v5.Reg
import com.example.myapplication3.v5.SpiSettings
import com.example.myapplication3.v5.StreamCutoff
import com.example.myapplication3.v5.TriggerConfig
import com.example.myapplication3.v5.TriggerEncoder
import com.example.myapplication3.v5.UartInterface
import com.example.myapplication3.v5.UartParity
import com.example.myapplication3.v5.UartSettings
import com.example.myapplication3.v5.V5PacketDecoder
import com.example.myapplication3.v5.registerWrites

/**
 * Maps the adversary's spec-level [AdvApp] onto the V5 app classes.
 * The only file in adv/ that names app types (V5_TEAM.md: binding changes are allowed).
 */
object AdvBindings : AdvApp {
    override fun decodeHeader(bytes: ByteArray): AdvHeader? {
        val p = StatusPacketDecoder.decode(bytes) ?: return null
        return AdvHeader(
            batteryPercent = p.batteryPercent,
            batteryText = if (p.batteryPercent == null) "—" else "${p.batteryPercent}%",
            fpgaErrors = p.fpgaErrorBits,
            mcuErrors = p.mcuErrorBits,
            noProtocol = p.mcuErrorBits == StatusPacketDecoder.MCU_NO_PROTOCOL,
            mcuErrorNames = p.mcuErrors,
            protocol = p.transport,
            payload = p.payload
        )
    }

    override fun decodeRecords(bytes: ByteArray): List<AdvRec>? {
        val pkt = V5PacketDecoder.decode(bytes) ?: return null
        if (pkt.protocol == null) return emptyList()
        return pkt.records.map { toRec(it) }
    }

    override fun fpgaErrorNames(mask: Int): List<String> = StatusPacketDecoder.fpgaErrorNames(mask)

    override fun encGetInfo(req: Int): ByteArray = BenchControlProtocol.encodeGetInfo(req)
    override fun encSetMode(req: Int, proto: Proto): ByteArray =
        BenchControlProtocol.encodeSetMode(req, proto.code)
    override fun encStreamEnable(req: Int, on: Boolean): ByteArray =
        BenchControlProtocol.encodeStreamEnable(req, on)
    override fun encSetBaud(req: Int, uartIf: UartIf, baud: Long): ByteArray? =
        if (!baudAllowed(uartIf, baud)) null else BenchControlProtocol.encodeSetBaud(req, 0, baud)
    override fun encGetBaud(req: Int): ByteArray = BenchControlProtocol.encodeGetBaud(req, 0)
    override fun encGetStatus(req: Int): ByteArray = BenchControlProtocol.encodeGetStatus(req)
    override fun encPowerOff(req: Int): ByteArray = BenchControlProtocol.encodePowerOff(req)
    override fun encSetTrigger(req: Int, settings: AdvSettings, trig: AdvTrigger): ByteArray? {
        val regs = TriggerEncoder.encode(protocol(settings.proto), toTrigger(trig), iface(settings.uartIf)) ?: return null
        return BenchControlProtocol.encodeSetTrigger(req, regs.trigLen, regs.trigValue)
    }
    override fun encArmRecord(req: Int): ByteArray = BenchControlProtocol.encodeArmRecord(req)
    override fun encStop(req: Int): ByteArray = BenchControlProtocol.encodeStop(req)
    override fun encGetCaptureStatus(req: Int): ByteArray = BenchControlProtocol.encodeGetCaptureStatus(req)
    override fun encDownload(req: Int): ByteArray = BenchControlProtocol.encodeDownload(req)
    override fun encSettings(req: Int, settings: AdvSettings): List<ByteArray> =
        toSettings(settings).registerWrites().map { (reg, value) ->
            if (reg == Reg.UART_BAUD) BenchControlProtocol.encodeSetBaud(req, 0, value)
            else BenchControlProtocol.encodeSetSetting(req, reg, value)
        }

    override fun baudAllowed(uartIf: UartIf, baud: Long): Boolean {
        if (baud !in 0..0xFFFF_FFFFL || baud > Int.MAX_VALUE) return false
        return iface(uartIf).baudAllowed(baud.toInt())
    }

    override fun settingsError(settings: AdvSettings): String? = when (val s = toSettings(settings)) {
        is UartSettings -> s.validate()
        is CanSettings -> s.validate()
        is SpiSettings -> s.validate()
        is I2cSettings -> s.validate()
        else -> null
    }

    override fun uartLinePicker(uartIf: UartIf): Boolean = iface(uartIf).hasLinePicker

    override fun cutoff(settings: AdvSettings): AdvCutoff {
        val e = StreamCutoff.estimate(toSettings(settings))
        return AdvCutoff(e.streamAllowed, e.reason ?: "")
    }

    override fun capacity(settings: AdvSettings): AdvCapacity {
        val c = StreamCutoff.recordCapacity(toSettings(settings))
        return AdvCapacity(c.units, c.seconds, c.text)
    }

    override fun appTriggerIndex(settings: AdvSettings, trig: AdvTrigger, packets: List<ByteArray>): Int {
        val matcher = AppTriggerMatcher(protocol(settings.proto), toTrigger(trig), iface(settings.uartIf))
        var index = 0
        for (pkt in packets) {
            val recs = V5PacketDecoder.decode(pkt)?.records ?: continue
            for (r in recs) {
                if (matcher.offer(r)) return index
                index++
            }
        }
        return -1
    }

    override fun newDownload(settings: AdvSettings): AdvDownload = Download(protocol(settings.proto))

    private class Download(proto: Protocol) : AdvDownload {
        private val flow = RecordFlow(proto)
        private val packets = ArrayList<ByteArray>()

        override fun setRecBytes(recBytes: Long) {
            flow.onDownloadStarted(recBytes, 0)
        }

        override fun onNotification(bytes: ByteArray, nowMs: Long) {
            packets.add(bytes)
            flow.onPacketsStored(packets.size, nowMs)
        }

        override fun tick(nowMs: Long): Boolean {
            if (flow.isSilent(nowMs)) flow.finishDownload(RecordFlow.decodeDownload(packets).records)
            return isEnded()
        }

        override fun isEnded(): Boolean = flow.state is RecordFlow.State.Finished
        override fun isComplete(): Boolean =
            (flow.state as? RecordFlow.State.Finished)?.result?.complete == true
        override fun records(): List<AdvRec> =
            ((flow.state as? RecordFlow.State.Finished)?.result?.records ?: emptyList()).map { toRec(it) }
        override fun onSettingChanged() {
            flow.onSettingsChanged()
            packets.clear()
        }
    }

    private fun protocol(p: Proto): Protocol = when (p) {
        Proto.I2C -> Protocol.I2C
        Proto.SPI -> Protocol.SPI
        Proto.DIO -> Protocol.DIO
        Proto.CAN -> Protocol.CAN
        Proto.UART -> Protocol.UART
    }

    private fun iface(u: UartIf): UartInterface = when (u) {
        UartIf.RS232 -> UartInterface.RS232
        UartIf.RS485 -> UartInterface.RS485
        UartIf.TTL -> UartInterface.TTL
    }

    private fun toSettings(s: AdvSettings): ProtocolSettings = when (s.proto) {
        Proto.UART -> UartSettings(
            iface = iface(s.uartIf),
            baud = s.baud.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt(),
            dataBits = s.dataBits,
            parity = when (s.parity) {
                Parity.NONE -> UartParity.NONE
                Parity.EVEN -> UartParity.EVEN
                Parity.ODD -> UartParity.ODD
                Parity.MARK -> UartParity.MARK
                Parity.SPACE -> UartParity.SPACE
            },
            stopBits = s.stopBits
        )
        Proto.CAN -> CanSettings(s.canBitrate.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt())
        Proto.SPI -> SpiSettings(
            mode = (if (s.spiCpol) 2 else 0) or (if (s.spiCpha) 1 else 0),
            lsbFirst = s.spiLsbFirst,
            csActiveHigh = s.spiCsActiveHigh,
            clockHz = s.spiHz.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        )
        Proto.I2C -> I2cSettings(s.i2cHz.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
        Proto.DIO -> DioSettings
    }

    /** Adversary DIO keys are IDC numbers (1, 3..8). The app's trigger map is keyed by bit (IDC - 1). */
    private fun toTrigger(t: AdvTrigger): TriggerConfig = when (t) {
        AdvTrigger.None -> TriggerConfig.None
        is AdvTrigger.Can -> TriggerConfig.Can(t.id, t.extended)
        is AdvTrigger.I2c -> TriggerConfig.I2c(t.address)
        is AdvTrigger.Spi -> TriggerConfig.Bytes(t.bytes, if (t.miso) Line.TX_OR_MISO else Line.RX_OR_MOSI)
        is AdvTrigger.Uart -> TriggerConfig.Bytes(t.bytes, if (t.tx) Line.TX_OR_MISO else Line.RX_OR_MOSI)
        is AdvTrigger.Dio -> TriggerConfig.Dio(t.edges.mapKeys { (idc, _) -> idc - 1 }.mapValues { (_, e) ->
            when (e) {
                DioEdge.OFF -> AppDioEdge.OFF
                DioEdge.RISING -> AppDioEdge.RISING
                DioEdge.FALLING -> AppDioEdge.FALLING
                DioEdge.EITHER -> AppDioEdge.EITHER
            }
        })
    }

    private fun bytes(b: ByteArray): List<Int> = b.map { it.toInt() and 0xFF }

    private fun toRec(r: ProtocolData): AdvRec = when (r) {
        is ProtocolData.CAN -> AdvRec.Can(
            id = r.id.toLong() and 0x1FFFFFFF, extended = r.extended, rtr = r.rtr, dlc = r.dlc,
            data = bytes(r.data), tsUs = r.fpgaTimestamp ?: 0L, ackOk = r.ackOk, crcOk = r.crcOk,
            errCode = r.errorCode, dropped = r.dropped
        )
        is ProtocolData.UART -> AdvRec.Uart(
            line = r.line, baud = r.baud.toLong(), tsUs = r.fpgaTimestampUs ?: 0L, data = bytes(r.data),
            framing = r.framingError, brk = r.breakDetected, parityErr = r.parityError, loss = r.dropped
        )
        is ProtocolData.Dio -> AdvRec.Dio(
            levels = r.levels, edges = r.edgeMask, tsUs = r.fpgaTimestampUs ?: 0L,
            channels = DioSettings.CHANNEL_BITS.associate { bit -> (bit + 1) to r.level(bit) }
        )
        is ProtocolData.I2C -> AdvRec.I2c(
            address = r.address, read = r.isRead, data = bytes(r.data), tsUs = r.fpgaTimestampUs ?: 0L,
            repeatedStart = r.repeatedStart, stop = r.stopSeen, timeout = r.timeout, cont = r.cont
        )
        is ProtocolData.SPI -> AdvRec.Spi(
            mosi = bytes(r.mosi), miso = bytes(r.miso), tsUs = r.fpgaTimestampUs ?: 0L,
            csEnded = r.csEnded, cont = r.cont
        )
        else -> error("V5 packet decoded a record the adversary does not describe: $r")
    }
}
