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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

data class SignalData(
    val name: String,
    val color: Color,
    val states: List<Boolean> // true = High, false = Low
)

@Composable
fun LogicGraph(
    signals: List<SignalData>,
    modifier: Modifier = Modifier,
    isMaximized: Boolean = false,
    onToggleMaximize: () -> Unit = {}
) {
    // Zoom/Scale State
    var horizontalPoints by remember { mutableFloatStateOf(200f) } 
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
                text = "Points: ${horizontalPoints.toInt()} | Scale: ${(verticalHeightScale * 100).toInt()}%",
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
                style = Stroke(width = (if (isMaximized) 2.dp.toPx() else 1.5.dp.toPx()) * heightScale.coerceAtMost(1.2f))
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
