package com.example.myapplication3.util

fun ByteArray.toHexString(): String = joinToString(" ") { "%02X".format(it) }

fun ByteArray.toAsciiString(): String = map {
    if (it in 32..126) it.toInt().toChar() else '.'
}.joinToString("")

fun Int.toHexString(padding: Int = 2): String = "0x%0${padding}X".format(this)

fun translateModbus(data: ByteArray): String {
    if (data.size < 3) return "Malformed"
    val slaveAddr = data[0].toInt() and 0xFF
    val funcCode = data[1].toInt() and 0xFF
    return "Slave: $slaveAddr, Func: $funcCode, Payload: ${data.copyOfRange(2, data.size).toHexString()}"
}
