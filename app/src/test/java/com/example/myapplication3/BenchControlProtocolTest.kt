package com.example.myapplication3

import com.example.myapplication3.data.ble.BenchControlProtocol
import com.example.myapplication3.data.ble.BenchControlProtocol.PowerOffOutcome
import com.example.myapplication3.data.ble.BenchControlProtocol.Status
import org.junit.Assert.*
import org.junit.Test

/** Byte-exact vectors from docs/BLE_CONTROL_PROTOCOL.md section 5, plus edge cases. */
class BenchControlProtocolTest {

    private fun hex(s: String): ByteArray =
        s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // ---- Spec section 5 examples ----

    @Test
    fun `spec - GET_STATUS request 7`() {
        assertArrayEquals(hex("06 07"), BenchControlProtocol.encodeGetStatus(7))
        val r = BenchControlProtocol.parseReply(hex("86 07 00  39  2C 0F  B0 FF  00 00 00 00  00 00"))!!
        assertEquals(BenchControlProtocol.OP_GET_STATUS, r.opcode)
        assertEquals(7, r.requestId)
        assertEquals(Status.OK, r.status)
        val s = BenchControlProtocol.decodeBoardStatus(r.data)!!
        assertEquals(57, s.batteryPercent)
        assertEquals(3884, s.batteryMv)
        assertEquals(-80, s.currentMa)
        assertFalse(s.looksOff)
        assertFalse(s.usbPresent)
        assertFalse(s.charging)
        assertFalse(s.chargeFull)
        assertEquals(0, s.fpgaErrors)
        assertEquals(0, s.mcuErrors)
    }

    @Test
    fun `spec - SET_MODE CAN request 8`() {
        assertArrayEquals(hex("02 08 03"), BenchControlProtocol.encodeSetMode(8, BenchControlProtocol.TRANSPORT_CAN))
        val r = BenchControlProtocol.parseReply(hex("82 08 00"))!!
        assertEquals(BenchControlProtocol.OP_SET_MODE, r.opcode)
        assertEquals(8, r.requestId)
        assertEquals(Status.OK, r.status)
        assertEquals(0, r.data.size)
    }

    @Test
    fun `spec - SET_BAUD ch0 115200 request 9 is NOT_SUPPORTED`() {
        assertArrayEquals(hex("04 09 00 00 C2 01 00"), BenchControlProtocol.encodeSetBaud(9, 0, 115200))
        val r = BenchControlProtocol.parseReply(hex("84 09 04"))!!
        assertEquals(BenchControlProtocol.OP_SET_BAUD, r.opcode)
        assertEquals(9, r.requestId)
        assertEquals(Status.NOT_SUPPORTED, r.status)
        assertEquals("This board's firmware can't do that yet", r.status.message)
    }

    @Test
    fun `spec - POWER_OFF request 10 turning off`() {
        assertArrayEquals(hex("07 0A A5"), BenchControlProtocol.encodePowerOff(10))
        val r = BenchControlProtocol.parseReply(hex("87 0A 00 00"))!!
        assertEquals(BenchControlProtocol.OP_POWER_OFF, r.opcode)
        assertEquals(10, r.requestId)
        assertEquals(Status.OK, r.status)
        assertEquals(PowerOffOutcome.TURNING_OFF, BenchControlProtocol.decodePowerOff(r.data))
    }

    @Test
    fun `spec - legacy picker byte reply has request id 0`() {
        val r = BenchControlProtocol.parseReply(hex("82 00 00"))!!
        assertEquals(BenchControlProtocol.OP_SET_MODE, r.opcode)
        assertEquals(0, r.requestId)
        assertEquals(Status.OK, r.status)
    }

    @Test
    fun `spec - unknown opcode 0x30 reply`() {
        val r = BenchControlProtocol.parseReply(hex("B0 0B 01"))!!
        assertEquals(0x30, r.opcode)
        assertEquals(11, r.requestId)
        assertEquals(Status.UNKNOWN_COMMAND, r.status)
    }

    // ---- Other encoders ----

    @Test
    fun `encoders - remaining commands`() {
        assertArrayEquals(hex("01 01"), BenchControlProtocol.encodeGetInfo(1))
        assertArrayEquals(hex("02 05 FF"), BenchControlProtocol.encodeSetMode(5, BenchControlProtocol.TRANSPORT_ALL))
        assertArrayEquals(hex("03 02 00"), BenchControlProtocol.encodeStreamEnable(2, false))
        assertArrayEquals(hex("03 03 01"), BenchControlProtocol.encodeStreamEnable(3, true))
        assertArrayEquals(hex("05 FF 03"), BenchControlProtocol.encodeGetBaud(255, 3))
        assertArrayEquals(hex("04 04 03 40 42 0F 00"), BenchControlProtocol.encodeSetBaud(4, 3, 1_000_000))
    }

    @Test
    fun `encoders - request id 0 and 256 rejected, bad transport rejected`() {
        assertThrows(IllegalArgumentException::class.java) { BenchControlProtocol.encodeGetInfo(0) }
        assertThrows(IllegalArgumentException::class.java) { BenchControlProtocol.encodeGetInfo(256) }
        assertThrows(IllegalArgumentException::class.java) { BenchControlProtocol.encodeSetMode(1, 5) }
    }

    // ---- Other decoders ----

    @Test
    fun `GET_INFO reply data`() {
        // v1, sniffer build, caps SET_MODE|STREAM|POWER_OFF|GET_STATUS|GET_BAUD (no SET_BAUD), mode all,
        // streaming, 4 UART channels, build 0x1234
        val r = BenchControlProtocol.parseReply(hex("81 01 00  01 01 3B FF 01 04 34 12"))!!
        val info = BenchControlProtocol.decodeDeviceInfo(r.data)!!
        assertEquals(1, info.protocolVersion)
        assertTrue(info.isSnifferBuild)
        assertTrue(info.canSetMode)
        assertTrue(info.canPauseStream)
        assertFalse(info.canSetBaud)
        assertTrue(info.canPowerOff)
        assertTrue(info.canGetStatus)
        assertTrue(info.canGetBaud)
        assertEquals(0xFF, info.mode)
        assertTrue(info.streamEnabled)
        assertEquals(4, info.uartChannels)
        assertEquals(0x1234, info.firmwareBuildId)
    }

    @Test
    fun `GET_STATUS unknown values and flags`() {
        val s = BenchControlProtocol.decodeBoardStatus(hex("FF FF FF FF 7F 01 01 01 01 81 10"))!!
        assertNull(s.batteryPercent)
        assertNull(s.batteryMv)
        assertNull(s.currentMa)
        assertTrue(s.looksOff)
        assertTrue(s.usbPresent)
        assertTrue(s.charging)
        assertTrue(s.chargeFull)
        assertEquals(0x81, s.fpgaErrors)
        assertEquals(0x10, s.mcuErrors)
    }

    @Test
    fun `GET_BAUD and POWER_OFF outcomes`() {
        assertEquals(115200L, BenchControlProtocol.decodeBaud(hex("00 C2 01 00")))
        assertEquals(0xFFFFFFFFL, BenchControlProtocol.decodeBaud(hex("FF FF FF FF")))
        assertEquals(PowerOffOutcome.USB_KEEPS_ON, BenchControlProtocol.decodePowerOff(hex("01")))
        assertEquals(PowerOffOutcome.ALREADY_OFF, BenchControlProtocol.decodePowerOff(hex("02")))
        assertNull(BenchControlProtocol.decodePowerOff(hex("03")))
    }

    // ---- Protocol v3 additions (docs/PROTOCOL_V3_CONTRACT.md section 5) ----

    @Test
    fun `v3 - SET_SPI_CFG encoding and capability bit`() {
        assertArrayEquals(hex("08 05 00"), BenchControlProtocol.encodeSetSpiCfg(5, 0))
        assertArrayEquals(hex("08 06 03"), BenchControlProtocol.encodeSetSpiCfg(6,
            BenchControlProtocol.SPI_CFG_CPHA or BenchControlProtocol.SPI_CFG_CPOL))
        assertArrayEquals(hex("08 07 07"), BenchControlProtocol.encodeSetSpiCfg(7, 0x07))
        assertThrows(IllegalArgumentException::class.java) { BenchControlProtocol.encodeSetSpiCfg(1, 0x08) }
        assertThrows(IllegalArgumentException::class.java) { BenchControlProtocol.encodeSetSpiCfg(0, 0) }
        val info = BenchControlProtocol.decodeDeviceInfo(hex("01 01 7F FF 01 04 00 00"))!!
        assertTrue(info.canSetSpiCfg)
        assertFalse(BenchControlProtocol.decodeDeviceInfo(hex("01 01 3F FF 01 04 00 00"))!!.canSetSpiCfg)
        val r = BenchControlProtocol.parseReply(hex("88 07 00"))!!
        assertEquals(BenchControlProtocol.OP_SET_SPI_CFG, r.opcode)
        assertEquals(Status.OK, r.status)
    }

    @Test
    fun `v3 - GET_STATUS accepts 11 bytes (old firmware) and 13 bytes (cfg_gen, probe_mode_confirmed)`() {
        val old = BenchControlProtocol.decodeBoardStatus(hex("39 2C 0F B0 FF 00 00 00 00 00 00"))!!
        assertNull(old.cfgGen)
        assertNull(old.probeModeConfirmed)
        assertFalse(old.probeModeUnconfirmed)

        val v3 = BenchControlProtocol.decodeBoardStatus(hex("39 2C 0F B0 FF 00 00 00 00 08 00 2A 03"))!!
        assertEquals(57, v3.batteryPercent)
        assertEquals(0x08, v3.fpgaErrors)
        assertEquals(0x2A, v3.cfgGen)
        assertEquals(3, v3.probeModeConfirmed)
        assertFalse(v3.probeModeUnconfirmed)

        val unconfirmed = BenchControlProtocol.decodeBoardStatus(hex("39 2C 0F B0 FF 00 00 00 00 08 00 05 FF"))!!
        assertEquals(5, unconfirmed.cfgGen)
        assertNull(unconfirmed.probeModeConfirmed)
        assertTrue(unconfirmed.probeModeUnconfirmed)

        assertNull(BenchControlProtocol.decodeBoardStatus(ByteArray(12)))
        assertNull(BenchControlProtocol.decodeBoardStatus(ByteArray(14)))
    }

    @Test
    fun `malformed replies`() {
        assertNull(BenchControlProtocol.parseReply(hex("86 07")))          // too short
        assertNull(BenchControlProtocol.parseReply(hex("06 07 00")))       // no 0x80 reply flag
        assertNull(BenchControlProtocol.decodeBoardStatus(hex("39 2C 0F"))) // wrong length
        assertNull(BenchControlProtocol.decodeDeviceInfo(ByteArray(7)))
        assertNull(BenchControlProtocol.decodeBaud(ByteArray(3)))
        assertEquals(Status.UNRECOGNIZED, BenchControlProtocol.parseReply(hex("81 01 07"))!!.status)
        assertEquals(Status.BUSY, BenchControlProtocol.parseReply(hex("87 01 05"))!!.status)
    }
}
