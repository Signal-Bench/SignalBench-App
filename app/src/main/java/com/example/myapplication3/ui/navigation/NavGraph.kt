package com.example.myapplication3.ui.navigation

sealed class Screen(val route: String) {
    object Splash : Screen("splash")
    object Scanner : Screen("scanner")
    object Dashboard : Screen("dashboard")
    object I2C : Screen("i2c")
    object SPI : Screen("spi")
    object DigitalIO : Screen("digital_io")
    object CAN : Screen("can")
    object UART : Screen("uart")
    object RawData : Screen("raw_data")
    object Settings : Screen("settings")
    object Setup : Screen("setup/{protocol}") {
        fun of(protocolCode: Int) = "setup/$protocolCode"
    }
}
