package com.example.myapplication3.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Battery5Bar
import androidx.compose.material.icons.filled.BatteryUnknown
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication3.data.tlv.StatusPacketDecoder
import com.example.myapplication3.v5.DioSettings
import com.example.myapplication3.v5.DioTimeline
import kotlinx.coroutines.delay

/** A1: battery % from byte 0 of every packet; null (0xFF or nothing yet) shows "—". */
@Composable
fun BatteryChip(percent: Int?, modifier: Modifier = Modifier) {
    Row(modifier.padding(horizontal = 8.dp).testTag("battery"), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (percent == null) Icons.Default.BatteryUnknown else Icons.Default.Battery5Bar, contentDescription = "Battery",
            modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(2.dp))
        Text(batteryText(percent), style = MaterialTheme.typography.labelLarge)
    }
}

fun batteryText(percent: Int?): String = if (percent == null || percent !in 0..100) "—" else "$percent%"

/**
 * A3/A8: FPGA error banner. RATE_ERR and DROPPED get advice; the other bits are listed.
 */
@Composable
fun FpgaErrorBanner(bits: Int, streaming: Boolean, recordMode: Boolean) {
    if (bits == 0) return
    val lines = ArrayList<String>()
    if (bits and StatusPacketDecoder.FPGA_ERR_RATE != 0)
        lines += "The bus is faster than the rate set in the app. Set the real bus clock in setup, or use Record mode."
    if (bits and StatusPacketDecoder.FPGA_ERR_DROPPED != 0 && streaming && !recordMode)
        lines += "Records were dropped: the traffic is heavier than the estimate. Try Record mode (raise the rate in setup)."
    if (bits and StatusPacketDecoder.FPGA_ERR_BUS_STUCK != 0)
        lines += "A line is stuck low (probe unplugged?)."
    val other = StatusPacketDecoder.fpgaErrorNames(bits and (StatusPacketDecoder.FPGA_ERR_RATE or StatusPacketDecoder.FPGA_ERR_BUS_STUCK).inv())
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth().testTag("fpga_errors")) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column {
                lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer) }
                if (other.isNotEmpty()) Text("FPGA: " + other.joinToString("; "), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

/**
 * A6: the 7 DIO channels against the FPGA µs time axis. IDC2 is drawn as unavailable. The window
 * follows "now" (levels are constant between edges), so the traces keep moving between packets.
 */
@Composable
fun DioTimeGraph(points: List<DioTimeline.Point>, modifier: Modifier = Modifier, windowUs: Long = 10_000_000) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(100); nowMs = System.currentTimeMillis() } }
    // Rebuild a timeline from the points so we can query traces; arrival = when the list last changed.
    val arrivalMs = remember(points) { System.currentTimeMillis() }
    val tl = remember(points) { DioTimeline().also { t -> points.forEach { p -> t.add(com.example.myapplication3.data.model.ProtocolData.Dio(p.levels, 1, p.timeUs), arrivalMs) } } }
    val end = if (points.isEmpty()) windowUs else maxOf(tl.nowUs(nowMs), tl.lastUs)
    val start = maxOf(0L, end - windowUs)
    val color = Color(0xFF4CAF50)
    val grey = Color(0xFF777777)
    val labelColor = MaterialTheme.colorScheme.onSurface

    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(6.dp).testTag("dio_graph")) {
        (0..7).forEach { bit ->
            Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(DioSettings.channelName(bit), color = if (bit == DioSettings.UNAVAILABLE_BIT) grey else color,
                    fontFamily = FontFamily.Monospace, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(44.dp))
                if (bit == DioSettings.UNAVAILABLE_BIT) {
                    Text("unavailable (PLL)", color = grey, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                } else {
                    Canvas(Modifier.weight(1f).fillMaxHeight()) {
                        val w = size.width
                        val hi = size.height * 0.15f
                        val lo = size.height * 0.85f
                        drawLine(color.copy(alpha = 0.12f), Offset(0f, lo), Offset(w, lo), 1f)
                        val steps = tl.trace(bit, start, end)
                        if (steps.isEmpty()) return@Canvas
                        fun x(t: Long) = ((t - start).toFloat() / (end - start).coerceAtLeast(1)) * w
                        val path = Path()
                        var level = steps.first().second
                        path.moveTo(x(steps.first().first), if (level) hi else lo)
                        for ((t, l) in steps.drop(1)) {
                            path.lineTo(x(t), if (level) hi else lo)
                            if (l != level) { path.lineTo(x(t), if (l) hi else lo); level = l }
                        }
                        drawPath(path, color, style = Stroke(width = 1.5.dp.toPx()))
                    }
                }
            }
        }
        // time axis
        Row(Modifier.fillMaxWidth().padding(start = 44.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(start, start + (end - start) / 2, end).forEach {
                Text(DioTimeline.formatUs(it), fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = labelColor)
            }
        }
        if (points.isEmpty()) Text("Waiting for the starting snapshot…", fontSize = 10.sp, color = grey, modifier = Modifier.padding(start = 44.dp))
    }
}
