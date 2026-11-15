package com.example.myapplication3.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication3.v5.DioTrace
import kotlin.math.abs

/**
 * One graph lane. Either [states] (one point per sample, evenly spaced: I2C/SPI) or [trace] + [bit]
 * (drawn against board time, so pulse widths are real time: DIO).
 */
data class SignalData(
    val name: String,
    val color: Color,
    val states: List<Boolean> = emptyList(), // true = High, false = Low
    val trace: DioTrace? = null,
    val bit: Int = 0
)

/** Default and limits of the time window for traced lanes, µs. */
private const val DEFAULT_WINDOW_US = 2_000_000f
private const val MIN_WINDOW_US = 200f
private const val MAX_WINDOW_US = 60_000_000f
private const val GRID_DIVISIONS = 10

/** Largest 1-2-5 step <= [rawUs], at least 1 µs. */
internal fun niceDivisionUs(rawUs: Double): Long {
    if (rawUs <= 1.0) return 1L
    var decade = 1L
    while (decade * 10 <= rawUs) decade *= 10
    return when {
        rawUs >= 5 * decade -> 5 * decade
        rawUs >= 2 * decade -> 2 * decade
        else -> decade
    }
}

internal fun formatUs(us: Long): String = when {
    us >= 1_000_000 && us % 1_000_000 == 0L -> "${us / 1_000_000} s"
    us >= 1_000_000 -> "%.1f s".format(us / 1e6)
    us >= 1_000 && us % 1_000 == 0L -> "${us / 1_000} ms"
    us >= 1_000 -> "%.1f ms".format(us / 1e3)
    else -> "$us µs"
}

@Composable
fun LogicGraph(
    signals: List<SignalData>,
    modifier: Modifier = Modifier,
    isMaximized: Boolean = false,
    onToggleMaximize: () -> Unit = {}
) {
    // Zoom/Scale State
    var horizontalPoints by remember { mutableFloatStateOf(200f) } 
    var windowUs by remember { mutableFloatStateOf(DEFAULT_WINDOW_US) }
    val timed = signals.any { it.trace != null }
    var verticalHeightScale by remember { mutableFloatStateOf(1f) } 

    val backgroundColor = MaterialTheme.colorScheme.surface
    val labelColor = MaterialTheme.colorScheme.onSurface

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(backgroundColor)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    do {
                        val event = awaitPointerEvent()
                        val pointers = event.changes
                        if (pointers.size >= 2) {
                            val p1 = pointers[0]
                            val p2 = pointers[1]
                            
                            val prevPos1 = p1.previousPosition
                            val prevPos2 = p2.previousPosition
                            val currPos1 = p1.position
                            val currPos2 = p2.position

                            val prevDx = abs(prevPos1.x - prevPos2.x)
                            val prevDy = abs(prevPos1.y - prevPos2.y)
                            val currDx = abs(currPos1.x - currPos2.x)
                            val currDy = abs(currPos1.y - currPos2.y)

                            // Horizontal Zoom logic
                            if (prevDx > 10f && currDx > 10f) {
                                val hZoom = currDx / prevDx
                                horizontalPoints = (horizontalPoints / hZoom).coerceIn(50f, 1500f)
                                windowUs = (windowUs / hZoom).coerceIn(MIN_WINDOW_US, MAX_WINDOW_US)
                            }

                            // Vertical Zoom logic
                            if (prevDy > 10f && currDy > 10f) {
                                val vZoom = currDy / prevDy
                                verticalHeightScale = (verticalHeightScale * vZoom).coerceIn(0.5f, 5f)
                            }
                            
                            pointers.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 8.dp)
        ) {
            signals.forEach { signal ->
                SignalRow(
                    signal = signal, 
                    maxPoints = horizontalPoints.toInt(), 
                    windowUs = windowUs.toLong(),
                    heightScale = verticalHeightScale,
                    isMaximized = isMaximized,
                    labelColor = labelColor
                )
                Spacer(modifier = Modifier.height(2.dp))
            }
        }
        
        // Stats Overlay
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(8.dp)
                .background(backgroundColor.copy(alpha = 0.6f), MaterialTheme.shapes.extraSmall)
                .padding(horizontal = 6.dp, vertical = 3.dp)
        ) {
            Text(
                text = if (timed) {
                    val div = niceDivisionUs(windowUs.toDouble() / GRID_DIVISIONS)
                    "Window: ${formatUs(windowUs.toLong())} | ${formatUs(div)}/div | Scale: ${(verticalHeightScale * 100).toInt()}%"
                } else {
                    "Points: ${horizontalPoints.toInt()} | Scale: ${(verticalHeightScale * 100).toInt()}%"
                },
                color = MaterialTheme.colorScheme.primary,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }

        // Maximize/Minimize Button
        IconButton(
            onClick = onToggleMaximize,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp)
                .size(28.dp)
                .background(backgroundColor.copy(alpha = 0.6f), MaterialTheme.shapes.small)
        ) {
            Icon(
                imageVector = if (isMaximized) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                contentDescription = "Toggle Maximize",
                tint = labelColor,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun SignalRow(
    signal: SignalData, 
    maxPoints: Int, 
    windowUs: Long,
    heightScale: Float, 
    isMaximized: Boolean,
    labelColor: Color
) {
    val baseHeight = if (isMaximized) 80.dp else 36.dp
    val rowHeight = baseHeight * heightScale
    
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Signal Label
        Box(
            modifier = Modifier
                .width(56.dp)
                .fillMaxHeight()
                .padding(end = 4.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = signal.name,
                color = signal.color,
                fontFamily = FontFamily.Monospace,
                fontSize = (if (isMaximized) 12.sp else 10.sp) * heightScale.coerceAtMost(1.4f),
                fontWeight = FontWeight.Black,
                maxLines = 1
            )
        }
        
        Canvas(modifier = Modifier.weight(1f).fillMaxHeight()) {
            val width = size.width
            val height = size.height
            val strokePx = (if (isMaximized) 2.dp.toPx() else 1.5.dp.toPx()) * heightScale.coerceAtMost(1.2f)
            val trace = signal.trace
            if (trace != null) {
                drawTimedLane(trace, signal.bit, windowUs, signal.color, strokePx)
                return@Canvas
            }
            val points = signal.states.takeLast(maxPoints)
            if (points.isEmpty()) return@Canvas

            val numPoints = points.size
            val stepX = if (numPoints > 1) width / (numPoints - 1) else width
            val highY = height * 0.15f
            val lowY = height * 0.85f

            val path = Path()
            var currentX = 0f
            
            path.moveTo(0f, if (points.first()) highY else lowY)

            if (numPoints == 1) {
                path.lineTo(width, if (points.first()) highY else lowY)
            } else {
                for (i in 0 until numPoints - 1) {
                    val currentIsHigh = points[i]
                    val nextIsHigh = points[i + 1]
                    
                    val currentY = if (currentIsHigh) highY else lowY
                    val nextY = if (nextIsHigh) highY else lowY
                    
                    path.lineTo(currentX + stepX, currentY)
                    
                    if (currentIsHigh != nextIsHigh) {
                        path.lineTo(currentX + stepX, nextY)
                    }
                    
                    currentX += stepX
                }
            }

            drawPath(
                path = path,
                color = signal.color,
                style = Stroke(width = strokePx)
            )
            
            // Grid guides
            drawLine(
                color = signal.color.copy(alpha = 0.1f),
                start = Offset(0f, highY),
                end = Offset(width, highY),
                strokeWidth = 0.5.dp.toPx()
            )
            drawLine(
                color = signal.color.copy(alpha = 0.1f),
                start = Offset(0f, lowY),
                end = Offset(width, lowY),
                strokeWidth = 0.5.dp.toPx()
            )
        }
    }
}

/**
 * Draws one bit of [trace] over the last [windowUs] µs ending at the trace's live edge. x is board
 * time, so a 64 Hz clock has the same pulse width everywhere regardless of what else arrived.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTimedLane(
    trace: DioTrace,
    bit: Int,
    windowUs: Long,
    color: Color,
    strokePx: Float
) {
    val width = size.width
    val height = size.height
    val highY = height * 0.15f
    val lowY = height * 0.85f
    val endUs = trace.endUs
    val startUs = endUs - windowUs.coerceAtLeast(1L)
    val span = (endUs - startUs).toFloat()
    fun x(t: Long) = ((t - startUs).toFloat() / span) * width
    fun y(high: Boolean) = if (high) highY else lowY

    // Time grid, fixed to board time so it scrolls with the data.
    val div = niceDivisionUs(windowUs.toDouble() / GRID_DIVISIONS)
    var g = Math.floorDiv(startUs, div) * div + div
    while (g < endUs) {
        val gx = x(g)
        drawLine(color.copy(alpha = 0.12f), Offset(gx, 0f), Offset(gx, height), strokeWidth = 0.5f)
        g += div
    }
    drawLine(color.copy(alpha = 0.1f), Offset(0f, highY), Offset(width, highY), strokeWidth = 1f)
    drawLine(color.copy(alpha = 0.1f), Offset(0f, lowY), Offset(width, lowY), strokeWidth = 1f)

    // Records were lost here (board overflow): edges may be missing, so shade the span.
    trace.gaps(startUs, endUs).forEach { (a, b) ->
        val ax = x(a)
        drawRect(Color(0x55E53935), topLeft = Offset(ax, 0f), size = Size((x(b) - ax).coerceAtLeast(2f), height))
    }

    val tr = trace.transitions(bit, startUs, endUs)
    if (tr.isEmpty()) return
    val path = Path()
    path.moveTo(x(tr[0].first), y(tr[0].second))
    for (k in 1 until tr.size) {
        val (t, high) = tr[k]
        val tx = x(t)
        path.lineTo(tx, y(!high))
        path.lineTo(tx, y(high))
    }
    path.lineTo(x(endUs), y(tr.last().second))
    drawPath(path, color = color, style = Stroke(width = strokePx))
}
