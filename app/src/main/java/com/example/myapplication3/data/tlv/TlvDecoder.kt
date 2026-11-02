package com.example.myapplication3.data.tlv

import android.util.Log
import com.example.myapplication3.data.model.ProtocolData
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class TlvPacket(
    val type: Int,
    val length: Int,
    val value: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as TlvPacket
        if (type != other.type) return false
        if (length != other.length) return false
        if (!value.contentEquals(other.value)) return false
        return true
    }

    override fun hashCode(): Int {
        var result = type
        result = 31 * result + length
        result = 31 * result + value.contentHashCode()
        return result
    }
}

/**
 * Legacy app-invented bare TLVs. Since protocol v3 this is used ONLY for MockBleEngine traffic;
 * board notifications go through SbPacketDecoder.
 */
object TlvDecoder {
    const val TYPE_I2C = 0x12
    const val TYPE_SPI = 0x22
    const val TYPE_DIGITAL_IO = 0x32
    const val TYPE_CAN = 0x42
    const val TYPE_UART = 0x51

    /**
     * Decodes a byte array into a list of TLV packets and returns the unused bytes.
     */
    fun decodeWithRemainder(data: ByteArray): Pair<List<TlvPacket>, ByteArray> {
        val packets = mutableListOf<TlvPacket>()
        var index = 0
        while (index + 2 <= data.size) {
            val type = data[index].toInt() and 0xFF
            val length = data[index + 1].toInt() and 0xFF
            
            if (index + 2 + length <= data.size) {
                val value = data.copyOfRange(index + 2, index + 2 + length)
                packets.add(TlvPacket(type, length, value))
                index += 2 + length
            } else {
                // Not enough data for the full value, stop here
                break
            }
        }
        val remainder = if (index < data.size) data.copyOfRange(index, data.size) else byteArrayOf()
        return Pair(packets, remainder)
    }

    /**
     * Legacy decode for backward compatibility
     */
    fun decode(data: ByteArray): List<TlvPacket> = decodeWithRemainder(data).first

    /**
     * Maps a TlvPacket to a specific ProtocolData object.
     */
    fun parseProtocolData(packet: TlvPacket): ProtocolData {
        return try {
            when (packet.type) {
                TYPE_I2C -> parseI2C(packet.value)
                TYPE_SPI -> parseSPI(packet.value)
                TYPE_DIGITAL_IO -> parseDigitalIO(packet.value)
                TYPE_CAN -> parseCAN(packet.value)
                TYPE_UART -> parseUART(packet.value)
                else -> ProtocolData.Unknown(packet.type, packet.value)
            }
        } catch (e: Exception) {
            Log.e("TlvDecoder", "Error parsing packet type ${packet.type}: ${e.message}")
            ProtocolData.Unknown(packet.type, packet.value)
        }
    }

    private fun parseI2C(value: ByteArray): ProtocolData {
        if (value.size < 2) return ProtocolData.Unknown(TYPE_I2C, value)
        val address = value[0].toInt() and 0xFF
        val op = if (value[1].toInt() == 1) "Write" else "Read"
        val data = if (value.size > 2) value.copyOfRange(2, value.size) else byteArrayOf()
        return ProtocolData.I2C(address, op, data)
    }

    private fun parseSPI(value: ByteArray): ProtocolData {
        if (value.size < 2) return ProtocolData.Unknown(TYPE_SPI, value)
        val csPin = value[0].toInt() and 0xFF
        val mosiLen = value[1].toInt() and 0xFF
        if (value.size < 2 + mosiLen) return ProtocolData.Unknown(TYPE_SPI, value)
        val mosi = value.copyOfRange(2, 2 + mosiLen)
        val miso = if (value.size > 2 + mosiLen) value.copyOfRange(2 + mosiLen, value.size) else byteArrayOf()
        return ProtocolData.SPI(csPin, mosi, miso)
    }

    private fun parseDigitalIO(value: ByteArray): ProtocolData {
        if (value.size < 2) return ProtocolData.Unknown(TYPE_DIGITAL_IO, value)
        val pin = value[0].toInt() and 0xFF
        val state = value[1].toInt() != 0
        return ProtocolData.DigitalIO(pin, state)
    }

    private fun parseCAN(value: ByteArray): ProtocolData {
        if (value.size < 5) return ProtocolData.Unknown(TYPE_CAN, value)
        val buffer = ByteBuffer.wrap(value).order(ByteOrder.LITTLE_ENDIAN)
        val id = buffer.int
        val dlc = buffer.get().toInt() and 0xFF
        val data = if (value.size > 5) value.copyOfRange(5, value.size) else byteArrayOf()
        return ProtocolData.CAN(id, dlc, data)
    }

    private fun parseUART(value: ByteArray): ProtocolData {
        if (value.isEmpty()) return ProtocolData.Unknown(TYPE_UART, value)
        val direction = if (value[0].toInt() == 1) "TX" else "RX"
        val data = if (value.size > 1) value.copyOfRange(1, value.size) else byteArrayOf()
        return ProtocolData.UART(direction, data)
    }
}
