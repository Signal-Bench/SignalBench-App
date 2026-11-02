package com.example.myapplication3.adv

/**
 * app-adversary: STUB bindings used while app-builder's V5 sources are not in app-v5 yet.
 * Every call throws [NotBound], so the adv tests show as skipped and can't break the build.
 * The bound version (mapping onto com.example.myapplication3.v5.*) replaces this file once
 * those sources land.
 */
object AdvBindings : AdvApp {
    private fun nb(what: String): Nothing = throw NotBound(what)
    override fun decodeHeader(bytes: ByteArray): AdvHeader? = nb("decodeHeader")
    override fun decodeRecords(bytes: ByteArray): List<AdvRec>? = nb("decodeRecords")
    override fun fpgaErrorNames(mask: Int): List<String> = nb("fpgaErrorNames")
    override fun encGetInfo(req: Int): ByteArray = nb("encGetInfo")
    override fun encSetMode(req: Int, proto: Proto): ByteArray = nb("encSetMode")
    override fun encStreamEnable(req: Int, on: Boolean): ByteArray = nb("encStreamEnable")
    override fun encSetBaud(req: Int, uartIf: UartIf, baud: Long): ByteArray? = nb("encSetBaud")
    override fun encGetBaud(req: Int): ByteArray = nb("encGetBaud")
    override fun encGetStatus(req: Int): ByteArray = nb("encGetStatus")
    override fun encPowerOff(req: Int): ByteArray = nb("encPowerOff")
    override fun encSetTrigger(req: Int, settings: AdvSettings, trig: AdvTrigger): ByteArray? = nb("encSetTrigger")
    override fun encArmRecord(req: Int): ByteArray = nb("encArmRecord")
    override fun encStop(req: Int): ByteArray = nb("encStop")
    override fun encGetCaptureStatus(req: Int): ByteArray = nb("encGetCaptureStatus")
    override fun encDownload(req: Int): ByteArray = nb("encDownload")
    override fun encSettings(req: Int, settings: AdvSettings): List<ByteArray> = nb("encSettings")
    override fun baudAllowed(uartIf: UartIf, baud: Long): Boolean = nb("baudAllowed")
    override fun settingsError(settings: AdvSettings): String? = nb("settingsError")
    override fun uartLinePicker(uartIf: UartIf): Boolean = nb("uartLinePicker")
    override fun cutoff(settings: AdvSettings): AdvCutoff = nb("cutoff")
    override fun capacity(settings: AdvSettings): AdvCapacity = nb("capacity")
    override fun appTriggerIndex(settings: AdvSettings, trig: AdvTrigger, packets: List<ByteArray>): Int = nb("appTriggerIndex")
    override fun newDownload(settings: AdvSettings): AdvDownload = nb("newDownload")
}
