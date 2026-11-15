package com.example.myapplication3.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Vibrant, energetic Material 3 color scheme for the ESP32 Protocol Sniffer.
 * This palette emphasizes high-tech and diagnostic utility.
 */

// Light Scheme
val PrimaryLight = Color(0xFF006C4C)
val OnPrimaryLight = Color(0xFFFFFFFF)
val PrimaryContainerLight = Color(0xFF89F8C7)
val OnPrimaryContainerLight = Color(0xFF002114)

val SecondaryLight = Color(0xFF4D6357)
val OnSecondaryLight = Color(0xFFFFFFFF)
val SecondaryContainerLight = Color(0xFFCFE9D9)
val OnSecondaryContainerLight = Color(0xFF092016)

val TertiaryLight = Color(0xFF3D6373)
val OnTertiaryLight = Color(0xFFFFFFFF)
val TertiaryContainerLight = Color(0xFFC1E8FB)
val OnTertiaryContainerLight = Color(0xFF001F29)

val ErrorLight = Color(0xFFBA1A1A)
val OnErrorLight = Color(0xFFFFFFFF)
val ErrorContainerLight = Color(0xFFFFDAD6)
val OnErrorContainerLight = Color(0xFF410002)

val BackgroundLight = Color(0xFFFBFDF9)
val OnBackgroundLight = Color(0xFF191C1A)
val SurfaceLight = Color(0xFFFBFDF9)
val OnSurfaceLight = Color(0xFF191C1A)

val SurfaceVariantLight = Color(0xFFDBE5DE)
val OnSurfaceVariantLight = Color(0xFF404944)
val OutlineLight = Color(0xFF707974)

// Dark Scheme (High-tech energy)
val PrimaryDark = Color(0xFF6CDBAC)
val OnPrimaryDark = Color(0xFF003825)
val PrimaryContainerDark = Color(0xFF005138)
val OnPrimaryContainerDark = Color(0xFF89F8C7)

val SecondaryDark = Color(0xFFB3CCBD)
val OnSecondaryDark = Color(0xFF1F352A)
val SecondaryContainerDark = Color(0xFF354B40)
val OnSecondaryContainerDark = Color(0xFFCFE9D9)

val TertiaryDark = Color(0xFFA5CCE0)
val OnTertiaryDark = Color(0xFF073543)
val TertiaryContainerDark = Color(0xFF244B5B)
val OnTertiaryContainerDark = Color(0xFFC1E8FB)

val ErrorDark = Color(0xFFFFB4AB)
val OnErrorDark = Color(0xFF690005)
val ErrorContainerDark = Color(0xFF93000A)
val OnErrorContainerDark = Color(0xFFFFDAD6)

val BackgroundDark = Color(0xFF191C1A)
val OnBackgroundDark = Color(0xFFE1E3DF)
val SurfaceDark = Color(0xFF191C1A)
val OnSurfaceDark = Color(0xFFE1E3DF)

val SurfaceVariantDark = Color(0xFF404944)
val OnSurfaceVariantDark = Color(0xFFBFC9C2)
val OutlineDark = Color(0xFF89938D)

/**
 * Returns the distinctive theme color for a specific protocol by title label.
 */
@Composable
fun getProtocolColor(title: String): Color {
    return when (title) {
        "I2C" -> Color(0xFF7BA4C6)
        "SPI" -> MaterialTheme.colorScheme.secondary
        "Digital IO" -> MaterialTheme.colorScheme.tertiary
        "CAN" -> MaterialTheme.colorScheme.error
        "UART" -> Color(0xFF89B38D)
        "Raw Data" -> MaterialTheme.colorScheme.outline
        else -> MaterialTheme.colorScheme.primary
    }
}

