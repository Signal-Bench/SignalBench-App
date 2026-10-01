package com.example.myapplication3.data.ble

import com.example.myapplication3.data.datastore.TranslationMode
import com.example.myapplication3.data.tlv.TlvDecoder
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

object MockBleEngine {

    private const val PREAMBLE = "We the People of the United States, in Order to form a more perfect Union, establish Justice, insure domestic Tranquility, provide for the common defence, promote the general Welfare, and secure the Blessings of Liberty to ourselves and our Posterity, do ordain and establish this Constitution for the United States of America."

    fun generateMockTraffic(
        preambleMode: Boolean = false,
        preambleEncoding: TranslationMode = TranslationMode.ASCII
    ): Flow<ByteArray> = flow {
        var preambleWordIndex = 0
        val preambleWords = PREAMBLE.split(" ")

        while (true) {
            if (preambleMode) {
                val word = preambleWords[preambleWordIndex]
                preambleWordIndex = (preambleWordIndex + 1) % preambleWords.size
                
                val rawPayload = word.toByteArray()
                val preambleData = if (preambleEncoding == TranslationMode.MODBUS) {
                    byteArrayOf(0x01.toByte(), 0x03.toByte()) + rawPayload
                } else {
                    byteArrayOf(0x01.toByte()) + rawPayload
                }
                
                val packet = byteArrayOf(TlvDecoder.TYPE_UART.toByte(), preambleData.size.toByte()) + preambleData
                emit(packet)
            }
            
            // Generate a burst of packets to make the UI feel more "live"
            val burstSize = Random.nextInt(2, 8)
            val burstBuffer = mutableListOf<Byte>()
            
            repeat(burstSize) {
                val protocolTypes = listOf(
                    TlvDecoder.TYPE_I2C,
                    TlvDecoder.TYPE_SPI,
                    TlvDecoder.TYPE_DIGITAL_IO,
                    TlvDecoder.TYPE_CAN,
                    TlvDecoder.TYPE_UART
                )
                val protocolType = protocolTypes.random()
                val mockData = when (protocolType) {
                    TlvDecoder.TYPE_I2C -> generateI2C()
                    TlvDecoder.TYPE_SPI -> generateSPI()
                    TlvDecoder.TYPE_DIGITAL_IO -> generateDigitalIO()
                    TlvDecoder.TYPE_CAN -> generateCAN()
                    TlvDecoder.TYPE_UART -> generateUART()
                    else -> byteArrayOf()
                }
                
                if (mockData.isNotEmpty()) {
                    burstBuffer.add(protocolType.toByte())
                    burstBuffer.add(mockData.size.toByte())
                    burstBuffer.addAll(mockData.toList())
                }
            }
            
            if (burstBuffer.isNotEmpty()) {
                emit(burstBuffer.toByteArray())
            }
            
            // High-speed updates for all protocols including Preamble for a consistent "Real-time" feel
            delay(Random.nextLong(30, 100))
        }
    }

    private fun generateI2C(): ByteArray {
        val address = Random.nextInt(0x08, 0x78).toByte()
        val op = Random.nextInt(0, 2).toByte()
        val dataLen = Random.nextInt(1, 8)
        val data = ByteArray(dataLen) { Random.nextInt(0, 256).toByte() }
        return byteArrayOf(address, op) + data
    }

    private fun generateSPI(): ByteArray {
        val csPin = Random.nextInt(0, 16).toByte()
        val dataLen = Random.nextInt(1, 12)
        val mosi = ByteArray(dataLen) { Random.nextInt(0, 256).toByte() }
        val miso = ByteArray(dataLen) { Random.nextInt(0, 256).toByte() }
        return byteArrayOf(csPin, dataLen.toByte()) + mosi + miso
    }

    private fun generateDigitalIO(): ByteArray {
        val pin = Random.nextInt(0, 16).toByte()
        val state = Random.nextInt(0, 2).toByte()
        return byteArrayOf(pin, state)
    }

    private fun generateCAN(): ByteArray {
        val id = Random.nextInt(0, 0x7FF)
        val dlc = Random.nextInt(1, 9)
        val data = ByteArray(dlc) { Random.nextInt(0, 256).toByte() }
        val buffer = ByteBuffer.allocate(5 + dlc).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(id)
        buffer.put(dlc.toByte())
        buffer.put(data)
        return buffer.array()
    }

    private fun generateUART(): ByteArray {
        val dir = Random.nextInt(0, 2).toByte()
        val phrases = listOf("IDLE", "BUSY", "READY", "TX_OK", "RX_OK", "ACK", "STATUS=0")
        val phrase = phrases.random().toByteArray()
        return byteArrayOf(dir) + phrase
    }
}
