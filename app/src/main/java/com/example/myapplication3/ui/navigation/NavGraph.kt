package com.example.myapplication3.ui.navigation

import android.net.Uri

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
    object Help : Screen("help")
    object ProtocolSettings : Screen("protocol_settings/{title}") {
        const val ARG_TITLE = "title"
        // Encoded because "Digital IO" and "Raw Data" contain a space.
        fun createRoute(title: String) = "protocol_settings/${Uri.encode(title)}"
    }
}
